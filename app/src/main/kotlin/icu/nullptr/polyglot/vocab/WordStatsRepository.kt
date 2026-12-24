package icu.nullptr.polyglot.vocab

import android.content.Context
import android.os.Bundle
import com.google.gson.GsonBuilder
import icu.nullptr.polyglot.core.PolyglotBridge
import icu.nullptr.polyglot.core.PolyglotRuntime
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Tracks optional word occurrence frequencies from watched YouTube videos (opt-in, default OFF)
 * and user-imported English TV show subtitle corpora (.srt/.vtt/.ass/.zip).
 *
 * In YouTube's host process, nothing is loaded from disk into RAM; only transient batched deltas
 * are sent to the Manager App when [icu.nullptr.polyglot.core.ConfigManager.wordStatsRecordingEnabled] is true.
 */
class WordStatsRepository(
    private val context: Context,
    directory: File,
    private val isHostProcess: Boolean = false,
) {
    data class WatchedVideoStat(
        val title: String,
        val totalTokens: Long,
        val uniqueWords: Int,
        val lastWatchedAt: Long,
    )

    data class TvShowCorpus(
        val id: String = UUID.randomUUID().toString(),
        val title: String,
        val episodeCount: Int,
        val totalTokens: Long,
        val uniqueWordCount: Int,
        val wordCounts: Map<String, Int>,
        val enabled: Boolean = true,
        val addedAt: Long = System.currentTimeMillis(),
    )

    data class WordFrequencyItem(
        val word: String,
        val count: Int,
        val ratePerThousand: Double,
        val isIelts: Boolean,
        val ieltsTier: String?,
        val inVocab: Boolean,
        val mastered: Boolean,
        val proficiency: Int,
        val meaning: String,
        val phonetic: String,
    )

    private data class StoredSnapshot(
        val youtubeTotalTokens: Long = 0L,
        val youtubeWordCounts: Map<String, Int> = emptyMap(),
        val watchedVideos: List<WatchedVideoStat> = emptyList(),
        val tvShows: List<TvShowCorpus> = emptyList(),
    )

    private val storeFile = directory.resolve("word_stats.json")
    private val gson = GsonBuilder().disableHtmlEscaping().create()
    private val prettyGson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()

    // Manager-app persistent state (never populated on YouTube host process!)
    private val youtubeWordCounts = ConcurrentHashMap<String, Int>()
    private val youtubeTotalTokens = AtomicLong(0L)
    private val watchedVideos = CopyOnWriteArrayList<WatchedVideoStat>()
    private val tvShows = CopyOnWriteArrayList<TvShowCorpus>()
    private val saveScheduled = AtomicBoolean(false)

    // Lightweight host-only transient buffer (empty & zero overhead when recording is OFF)
    private val hostPendingCounts = ConcurrentHashMap<String, Int>()
    private val hostPendingTokens = AtomicLong(0L)
    @Volatile
    private var hostPendingVideoTitle: String = ""
    @Volatile
    private var lastHostFlushUptimeMs: Long = 0L

    init {
        if (!isHostProcess) {
            loadFromDisk()
        }
    }

    /**
     * Called on YouTube host when a caption cue is observed and `wordStatsRecordingEnabled == true`.
     */
    fun recordHostCueWords(lemmas: List<String>, videoTitle: String) {
        if (!isHostProcess || lemmas.isEmpty()) return
        if (videoTitle.isNotBlank()) {
            hostPendingVideoTitle = videoTitle
        }
        for (lemma in lemmas) {
            if (hostPendingCounts.size >= MAX_HOST_PENDING_WORDS && !hostPendingCounts.containsKey(lemma)) {
                continue
            }
            hostPendingCounts.merge(lemma, 1, Int::plus)
        }
        hostPendingTokens.addAndGet(lemmas.size.toLong())

        val now = android.os.SystemClock.uptimeMillis()
        if (hostPendingCounts.size >= HOST_FLUSH_WORD_THRESHOLD || now - lastHostFlushUptimeMs >= HOST_FLUSH_INTERVAL_MS) {
            lastHostFlushUptimeMs = now
            flushHostPendingAsync(clearVideoTitle = false)
        }
    }

    fun flushHostPendingAsync(clearVideoTitle: Boolean = false) {
        if (!isHostProcess) return
        val title = hostPendingVideoTitle
        if (clearVideoTitle) {
            hostPendingVideoTitle = ""
        }
        if (hostPendingCounts.isEmpty()) return
        val snapshot = HashMap<String, Int>()
        for (key in hostPendingCounts.keys.toList()) {
            val v = hostPendingCounts.remove(key) ?: continue
            if (v > 0) snapshot[key] = v
        }
        val tokens = hostPendingTokens.getAndSet(0L)
        if (snapshot.isEmpty()) return

        PolyglotRuntime.ioExecutor.execute {
            val chunks = snapshot.entries.toList().chunked(HOST_IPC_CHUNK_SIZE)
            var remainingTokens = tokens
            for ((idx, chunk) in chunks.withIndex()) {
                val chunkTokens = if (idx == chunks.lastIndex) remainingTokens else chunk.sumOf { it.value }.toLong()
                remainingTokens = (remainingTokens - chunkTokens).coerceAtLeast(0L)
                val encoded = chunk.map { "${it.key}\t${it.value}" }.toTypedArray()
                val ok = runCatching {
                    context.contentResolver.call(
                        PolyglotBridge.BASE_URI,
                        PolyglotBridge.METHOD_RECORD_WORD_STATS,
                        null,
                        Bundle().apply {
                            putString(PolyglotBridge.KEY_VIDEO_TITLE, title)
                            putLong(PolyglotBridge.KEY_TOTAL_TOKENS, chunkTokens)
                            putStringArray(PolyglotBridge.KEY_WORD_COUNTS_ARRAY, encoded)
                        },
                    ) != null
                }.getOrDefault(false)
                if (!ok) {
                    if (hostPendingCounts.size < MAX_HOST_PENDING_WORDS) {
                        for ((k, v) in chunk) {
                            hostPendingCounts.merge(k, v, Int::plus)
                        }
                        hostPendingTokens.addAndGet(chunkTokens)
                    }
                }
            }
        }
    }

    /**
     * Called inside Manager App / ContentProvider when YouTube host pushes a batch of observed words.
     */
    @Synchronized
    fun ingestYoutubeBatch(wordCounts: Map<String, Int>, totalTokens: Long, videoTitle: String) {
        if (wordCounts.isEmpty()) return
        for ((raw, delta) in wordCounts) {
            if (delta <= 0) continue
            val key = VocabEntry.normalizeWord(raw)
            if (key.length < 3) continue
            youtubeWordCounts.merge(key, delta, Int::plus)
        }
        val addedTokens = if (totalTokens > 0L) totalTokens else wordCounts.values.sum().toLong()
        youtubeTotalTokens.addAndGet(addedTokens)

        val cleanTitle = videoTitle.trim()
        if (cleanTitle.isNotEmpty()) {
            val now = System.currentTimeMillis()
            val existingIdx = watchedVideos.indexOfFirst { it.title == cleanTitle }
            if (existingIdx >= 0) {
                val prev = watchedVideos[existingIdx]
                watchedVideos[existingIdx] = prev.copy(
                    totalTokens = prev.totalTokens + addedTokens,
                    uniqueWords = maxOf(prev.uniqueWords, wordCounts.size),
                    lastWatchedAt = now,
                )
            } else {
                watchedVideos.add(
                    0,
                    WatchedVideoStat(
                        title = cleanTitle,
                        totalTokens = addedTokens,
                        uniqueWords = wordCounts.size,
                        lastWatchedAt = now,
                    ),
                )
                while (watchedVideos.size > MAX_RECENT_VIDEOS) {
                    watchedVideos.removeAt(watchedVideos.lastIndex)
                }
            }
        }
        saveToDiskAsync()
    }

    fun addOrUpdateTvShow(title: String, corpus: SubtitleCorpusAnalyzer.CorpusResult): TvShowCorpus {
        val cleanTitle = title.trim().ifBlank { "英文剧集" }
        val show = TvShowCorpus(
            id = UUID.randomUUID().toString(),
            title = cleanTitle,
            episodeCount = corpus.episodeCount.coerceAtLeast(1),
            totalTokens = corpus.totalTokens,
            uniqueWordCount = corpus.wordCounts.size,
            wordCounts = corpus.wordCounts,
            enabled = true,
            addedAt = System.currentTimeMillis(),
        )
        tvShows.add(0, show)
        saveToDiskAsync()
        return show
    }

    @Synchronized
    fun addOrUpdateSubscribedPack(
        packId: String,
        title: String,
        episodeCount: Int,
        totalTokens: Long,
        uniqueWordCount: Int,
        wordCounts: Map<String, Int>,
    ): TvShowCorpus {
        val existingIdx = tvShows.indexOfFirst { it.id == packId }
        val show = TvShowCorpus(
            id = packId,
            title = title.trim().ifBlank { "英文剧集" },
            episodeCount = episodeCount.coerceAtLeast(1),
            totalTokens = totalTokens.coerceAtLeast(1L),
            uniqueWordCount = uniqueWordCount.coerceAtLeast(wordCounts.size),
            wordCounts = wordCounts,
            enabled = true,
            addedAt = System.currentTimeMillis(),
        )
        if (existingIdx >= 0) {
            tvShows[existingIdx] = show
        } else {
            tvShows.add(0, show)
        }
        saveToDiskAsync()
        return show
    }

    fun isShowSubscribed(packId: String): Boolean =
        tvShows.any { it.id == packId }

    fun toggleTvShow(showId: String): Boolean {
        val idx = tvShows.indexOfFirst { it.id == showId }
        if (idx < 0) return false
        val cur = tvShows[idx]
        tvShows[idx] = cur.copy(enabled = !cur.enabled)
        saveToDiskAsync()
        return true
    }

    fun removeTvShow(showId: String): Boolean {
        val removed = tvShows.removeAll { it.id == showId }
        if (removed) saveToDiskAsync()
        return removed
    }

    fun clearYoutubeStats() {
        youtubeWordCounts.clear()
        youtubeTotalTokens.set(0L)
        watchedVideos.clear()
        saveToDiskAsync()
    }

    fun allTvShows(): List<TvShowCorpus> = tvShows.toList()

    fun recentVideos(): List<WatchedVideoStat> = watchedVideos.sortedByDescending { it.lastWatchedAt }

    fun youtubeUniqueWordCount(): Int = youtubeWordCounts.size

    fun youtubeTotalTokenCount(): Long = youtubeTotalTokens.get()

    fun storageSizeBytes(): Long = if (storeFile.exists()) storeFile.length() else 0L

    /**
     * Builds a sorted word frequency leaderboard across selected sources.
     * @param sourceKey `"all"`, `"youtube"`, `"shows"`, or a specific `showId`.
     */
    fun buildFrequencyList(
        sourceKey: String = SOURCE_ALL,
        onlyUnmastered: Boolean = false,
        onlyIelts: Boolean = false,
        limit: Int = 300,
    ): Pair<Long, List<WordFrequencyItem>> {
        val merged = HashMap<String, Int>(2048)
        var totalTokens = 0L

        if (sourceKey == SOURCE_ALL || sourceKey == SOURCE_YOUTUBE) {
            totalTokens += youtubeTotalTokens.get()
            for ((w, c) in youtubeWordCounts) {
                merged[w] = (merged[w] ?: 0) + c
            }
        }

        if (sourceKey == SOURCE_ALL || sourceKey == SOURCE_SHOWS) {
            for (show in tvShows) {
                if (!show.enabled) continue
                totalTokens += show.totalTokens
                for ((w, c) in show.wordCounts) {
                    merged[w] = (merged[w] ?: 0) + c
                }
            }
        } else if (sourceKey != SOURCE_YOUTUBE) {
            val show = tvShows.firstOrNull { it.id == sourceKey }
            if (show != null) {
                totalTokens += show.totalTokens
                for ((w, c) in show.wordCounts) {
                    merged[w] = (merged[w] ?: 0) + c
                }
            }
        }

        if (merged.isEmpty()) return 0L to emptyList()
        val denom = totalTokens.coerceAtLeast(1L).toDouble()

        val sorted = merged.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })

        val result = ArrayList<WordFrequencyItem>(minOf(limit, sorted.size))
        for ((word, count) in sorted) {
            val ieltsTier = BuiltInLexicon.ieltsTier(word)
            val isIelts = ieltsTier != null
            if (onlyIelts && !isIelts) continue

            val vocabEntry = if (PolyglotRuntime.isReady()) PolyglotRuntime.vocab.findActive(word) else null
            val mastered = vocabEntry?.mastered == true
            if (onlyUnmastered && mastered) continue

            val lex = BuiltInLexicon.lookup(word)
            result += WordFrequencyItem(
                word = word,
                count = count,
                ratePerThousand = count * 1000.0 / denom,
                isIelts = isIelts,
                ieltsTier = ieltsTier,
                inVocab = vocabEntry != null,
                mastered = mastered,
                proficiency = vocabEntry?.effectiveProficiency() ?: 0,
                meaning = vocabEntry?.meaning?.ifBlank { lex?.meaning.orEmpty() } ?: lex?.meaning.orEmpty(),
                phonetic = vocabEntry?.phonetic?.ifBlank { lex?.phonetic.orEmpty() } ?: lex?.phonetic.orEmpty(),
            )
            if (result.size >= limit) break
        }
        return totalTokens to result
    }

    fun exportFrequencyCsv(sourceKey: String = SOURCE_ALL): String {
        fun esc(v: String): String =
            if (',' in v || '"' in v || '\n' in v) "\"${v.replace("\"", "\"\"")}\"" else v

        val (_, list) = buildFrequencyList(sourceKey = sourceKey, limit = 10_000)
        val sb = StringBuilder()
        sb.appendLine("word,count,rate_per_1000,ielts_tier,in_vocab,mastered,proficiency,phonetic,meaning")
        for (item in list) {
            sb.append(esc(item.word)).append(',')
                .append(item.count).append(',')
                .append(String.format(java.util.Locale.US, "%.3f", item.ratePerThousand)).append(',')
                .append(esc(item.ieltsTier.orEmpty())).append(',')
                .append(item.inVocab).append(',')
                .append(item.mastered).append(',')
                .append(item.proficiency).append(',')
                .append(esc(item.phonetic)).append(',')
                .append(esc(item.meaning)).appendLine()
        }
        return sb.toString()
    }

    fun exportFullJson(): String {
        val snap = StoredSnapshot(
            youtubeTotalTokens = youtubeTotalTokens.get(),
            youtubeWordCounts = HashMap(youtubeWordCounts),
            watchedVideos = watchedVideos.toList(),
            tvShows = tvShows.toList(),
        )
        return prettyGson.toJson(snap)
    }

    /**
     * Merges an exported `wordStats` JSON snapshot (e.g. from `polysub_full_archive.json`) into
     * local stats without losing existing local data.
     * @return Pair of `(mergedYoutubeWordCount, mergedTvShowCount)`.
     */
    @Synchronized
    fun importAndMergeFullJson(json: String): Pair<Int, Int> {
        if (isHostProcess || json.isBlank()) return 0 to 0
        val snap = runCatching { gson.fromJson(json, StoredSnapshot::class.java) }.getOrNull() ?: return 0 to 0
        var ytMerged = 0
        var showsMerged = 0

        @Suppress("USELESS_ELVIS")
        val incomingYtCounts = snap.youtubeWordCounts ?: emptyMap()
        val hadLocalYt = youtubeWordCounts.isNotEmpty()
        for ((k, v) in incomingYtCounts) {
            val key = VocabEntry.normalizeWord(k)
            if (key.length < 3 || v <= 0) continue
            val prev = youtubeWordCounts[key] ?: 0
            val next = maxOf(prev, v)
            if (next != prev) {
                youtubeWordCounts[key] = next
                ytMerged++
            }
        }
        val incomingTokens = snap.youtubeTotalTokens.coerceAtLeast(0L)
        if (!hadLocalYt && incomingTokens > 0L) {
            youtubeTotalTokens.set(incomingTokens)
        } else if (incomingTokens > youtubeTotalTokens.get()) {
            youtubeTotalTokens.set(incomingTokens)
        }

        @Suppress("USELESS_ELVIS")
        for (rawVideo in (snap.watchedVideos ?: emptyList())) {
            val video = sanitizeWatchedVideo(rawVideo) ?: continue
            val idx = watchedVideos.indexOfFirst { it.title == video.title }
            if (idx >= 0) {
                val cur = watchedVideos[idx]
                watchedVideos[idx] = cur.copy(
                    totalTokens = maxOf(cur.totalTokens, video.totalTokens),
                    uniqueWords = maxOf(cur.uniqueWords, video.uniqueWords),
                    lastWatchedAt = maxOf(cur.lastWatchedAt, video.lastWatchedAt),
                )
            } else {
                watchedVideos.add(video)
            }
        }
        if (watchedVideos.size > MAX_RECENT_VIDEOS) {
            val trimmed = watchedVideos.sortedByDescending { it.lastWatchedAt }.take(MAX_RECENT_VIDEOS)
            watchedVideos.clear()
            watchedVideos.addAll(trimmed)
        }

        @Suppress("USELESS_ELVIS")
        for (rawShow in (snap.tvShows ?: emptyList())) {
            val show = sanitizeTvShow(rawShow) ?: continue
            val idx = tvShows.indexOfFirst { it.id == show.id || (!it.id.startsWith("sub:") && it.title.equals(show.title, ignoreCase = true)) }
            if (idx >= 0) {
                tvShows[idx] = show
            } else {
                tvShows.add(show)
            }
            showsMerged++
        }

        if (ytMerged > 0 || showsMerged > 0 || incomingTokens > 0L) {
            saveToDiskAsync()
        }
        return ytMerged to showsMerged
    }

    private fun loadFromDisk() {
        if (!storeFile.exists()) return
        runCatching {
            val snap = gson.fromJson(storeFile.readText(Charsets.UTF_8), StoredSnapshot::class.java) ?: return
            youtubeTotalTokens.set(snap.youtubeTotalTokens.coerceAtLeast(0L))
            @Suppress("USELESS_ELVIS")
            (snap.youtubeWordCounts ?: emptyMap()).forEach { (k, v) ->
                if (k.isNotBlank() && v > 0) youtubeWordCounts[k] = v
            }
            @Suppress("USELESS_ELVIS")
            watchedVideos.addAll((snap.watchedVideos ?: emptyList()).mapNotNull { sanitizeWatchedVideo(it) })
            @Suppress("USELESS_ELVIS")
            tvShows.addAll((snap.tvShows ?: emptyList()).mapNotNull { sanitizeTvShow(it) })
        }
    }

    @Suppress("USELESS_ELVIS")
    private fun sanitizeWatchedVideo(raw: WatchedVideoStat?): WatchedVideoStat? {
        if (raw == null) return null
        val safeTitle = (raw.title as String?)?.trim().orEmpty()
        if (safeTitle.isEmpty()) return null
        return WatchedVideoStat(
            title = safeTitle,
            totalTokens = raw.totalTokens.coerceAtLeast(0L),
            uniqueWords = raw.uniqueWords.coerceAtLeast(0),
            lastWatchedAt = raw.lastWatchedAt.coerceAtLeast(0L),
        )
    }

    @Suppress("USELESS_ELVIS", "UNCHECKED_CAST")
    private fun sanitizeTvShow(raw: TvShowCorpus?): TvShowCorpus? {
        if (raw == null) return null
        val safeTitle = (raw.title as String?)?.trim().orEmpty()
        if (safeTitle.isEmpty()) return null
        val rawMap = (raw.wordCounts as? Map<*, *>) ?: return null
        val cleanCounts = LinkedHashMap<String, Int>(rawMap.size)
        for ((k, v) in rawMap) {
            val cleanKey = (k as? String)?.trim().orEmpty()
            val cleanVal = (v as? Number)?.toInt() ?: 0
            if (cleanKey.isNotEmpty() && cleanVal > 0) {
                cleanCounts[cleanKey] = cleanVal
            }
        }
        if (cleanCounts.isEmpty()) return null
        val safeId = (raw.id as String?)?.trim().orEmpty().ifBlank { UUID.randomUUID().toString() }
        val computedTokens = raw.totalTokens.takeIf { it > 0L } ?: cleanCounts.values.sumOf { it.toLong() }
        return TvShowCorpus(
            id = safeId,
            title = safeTitle,
            episodeCount = raw.episodeCount.coerceAtLeast(1),
            totalTokens = computedTokens.coerceAtLeast(1L),
            uniqueWordCount = raw.uniqueWordCount.coerceAtLeast(cleanCounts.size),
            wordCounts = cleanCounts,
            enabled = raw.enabled,
            addedAt = if (raw.addedAt > 0L) raw.addedAt else System.currentTimeMillis(),
        )
    }

    private fun saveToDiskAsync() {
        if (isHostProcess) return
        if (!saveScheduled.compareAndSet(false, true)) return
        PolyglotRuntime.ioExecutor.execute {
            saveScheduled.set(false)
            saveSnapshotToDisk()
        }
    }

    @Synchronized
    private fun saveSnapshotToDisk() {
        runCatching {
            val snap = StoredSnapshot(
                youtubeTotalTokens = youtubeTotalTokens.get(),
                youtubeWordCounts = HashMap(youtubeWordCounts),
                watchedVideos = watchedVideos.toList(),
                tvShows = tvShows.toList(),
            )
            val tmp = File(storeFile.parentFile, "${storeFile.name}.tmp")
            tmp.writeText(gson.toJson(snap), Charsets.UTF_8)
            if (!tmp.renameTo(storeFile)) {
                storeFile.writeText(gson.toJson(snap), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    companion object {
        const val SOURCE_ALL = "all"
        const val SOURCE_YOUTUBE = "youtube"
        const val SOURCE_SHOWS = "shows"
        private const val HOST_FLUSH_INTERVAL_MS = 15_000L
        private const val HOST_FLUSH_WORD_THRESHOLD = 40
        private const val HOST_IPC_CHUNK_SIZE = 500
        private const val MAX_HOST_PENDING_WORDS = 4_000
        private const val MAX_RECENT_VIDEOS = 100
    }
}
