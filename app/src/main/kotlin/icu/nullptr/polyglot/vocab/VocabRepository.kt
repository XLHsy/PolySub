package icu.nullptr.polyglot.vocab

import android.content.Context
import android.os.Bundle
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import icu.nullptr.polyglot.core.PolyglotBridge
import icu.nullptr.polyglot.core.PolyglotRuntime
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class VocabRepository(
    private val context: Context,
    directory: File,
    private val isHostProcess: Boolean = false,
) {
    private val storeFile = directory.resolve("vocab_store.json")
    private val gson = GsonBuilder().disableHtmlEscaping().create()
    private val listType = object : TypeToken<List<VocabEntry>>() {}.type

    private val entries = ConcurrentHashMap<String, VocabEntry>()
    private val dirtyKeysForHostPush = ConcurrentHashMap.newKeySet<String>()
    private val pendingEncountersForHostPush = ConcurrentHashMap<String, Int>()
    private val versionCounter = AtomicLong(1L)
    private val saveScheduled = AtomicBoolean(false)
    private var lastSyncedProviderVersion = -1L

    @Volatile
    private var cachedPhrasesVersion = -1L
    @Volatile
    private var cachedActivePhrases: List<VocabEntry> = emptyList()

    init {
        loadFromDisk()
    }

    fun version(): Long = versionCounter.get()

    fun allEntriesIncludingDeleted(): List<VocabEntry> =
        entries.values.toList()

    fun activeEntries(): List<VocabEntry> =
        entries.values
            .filter { !it.deleted }
            .sortedWith(compareByDescending<VocabEntry> { it.updatedAt }.thenByDescending { it.addedAt })

    fun activeCount(): Int =
        entries.values.count { !it.deleted }

    fun learningCount(): Int =
        entries.values.count { !it.deleted && !it.mastered }

    fun masteredCount(): Int =
        entries.values.count { !it.deleted && it.mastered }

    fun dueReviewCount(nowMs: Long = System.currentTimeMillis()): Int =
        entries.values.count { SrsScheduler.isDue(it, nowMs) }

    fun totalEncounters(): Int =
        entries.values.filter { !it.deleted }.sumOf { it.encounters }

    fun recordReview(word: String, rating: SrsScheduler.Rating, nowMs: Long = System.currentTimeMillis()): VocabEntry? {
        val key = VocabEntry.normalizeWord(word)
        val existing = entries[key]?.takeIf { !it.deleted } ?: return null
        val updated = SrsScheduler.applyReview(existing, rating, nowMs)
        entries[key] = updated
        onEntriesMutated(listOf(key))
        return updated
    }

    fun findActive(rawWord: String): VocabEntry? {
        val normalized = VocabEntry.normalizeWord(rawWord)
        if (normalized.isEmpty()) return null
        entries[normalized]?.takeIf { !it.deleted }?.let { return it }
        for (lemma in EnglishLemmatizer.candidates(normalized)) {
            entries[lemma]?.takeIf { !it.deleted }?.let { return it }
        }
        return null
    }

    fun findHighlightTarget(rawToken: String, includeMastered: Boolean): VocabEntry? {
        val entry = findActive(rawToken) ?: return null
        if (entry.mastered && !includeMastered) return null
        return entry
    }

    fun activePhrases(includeMastered: Boolean): List<VocabEntry> {
        val ver = versionCounter.get()
        var phrases = cachedActivePhrases
        if (cachedPhrasesVersion != ver) {
            phrases = entries.values
                .filter { !it.deleted && ' ' in it.word }
                .sortedByDescending { it.word.length }
            cachedActivePhrases = phrases
            cachedPhrasesVersion = ver
        }
        return if (includeMastered) phrases else phrases.filter { !it.mastered }
    }

    fun upsert(
        word: String,
        phonetic: String? = null,
        meaning: String? = null,
        contextSentence: String? = null,
        contextTranslation: String? = null,
        tags: String? = null,
        mastered: Boolean? = null,
        videoId: String? = null,
        videoTitle: String? = null,
        videoTimestampMs: Long? = null,
        allowClearFields: Boolean = false,
    ): VocabEntry? {
        val key = VocabEntry.normalizeWord(word)
        if (key.isEmpty() || key.none { it.isLetter() }) return null
        val now = System.currentTimeMillis()
        val existing = entries[key]
        val defaultLex = BuiltInLexicon.lookup(key)
        val resolvedPhonetic = if (allowClearFields && phonetic != null) {
            phonetic
        } else {
            phonetic?.takeIf { it.isNotBlank() }
                ?: existing?.phonetic?.takeIf { it.isNotBlank() }
                ?: defaultLex?.phonetic.orEmpty()
        }
        val resolvedMeaning = if (allowClearFields && meaning != null) {
            meaning
        } else {
            meaning?.takeIf { it.isNotBlank() }
                ?: existing?.meaning?.takeIf { it.isNotBlank() }
                ?: defaultLex?.meaning.orEmpty()
        }
        val resolvedTags = if (allowClearFields && tags != null) {
            tags
        } else {
            tags?.takeIf { it.isNotBlank() }
                ?: existing?.tags.orEmpty()
        }
        val resolvedMastered = mastered ?: (if (existing?.deleted == true) false else existing?.mastered ?: false)
        val resolvedProficiency = when {
            resolvedMastered -> 100
            existing == null || existing.deleted -> 0
            existing.mastered && mastered == false -> existing.proficiency.coerceIn(0, 80).let { if (it >= 100) 60 else it }
            else -> existing.proficiency.coerceIn(0, 100)
        }
        val resolvedVideoId = videoId?.trim()?.takeIf { it.isNotEmpty() }
            ?: (if (existing?.deleted == true) "" else existing?.videoId.orEmpty())
        val resolvedVideoTitle = videoTitle?.trim()?.takeIf { it.isNotEmpty() }
            ?: (if (existing?.deleted == true) "" else existing?.videoTitle.orEmpty())
        val resolvedVideoTs = when {
            videoTimestampMs != null && videoTimestampMs > 0L -> videoTimestampMs
            !videoId.isNullOrBlank() -> videoTimestampMs?.coerceAtLeast(0L) ?: 0L
            existing?.deleted == true -> 0L
            else -> existing?.videoTimestampMs ?: 0L
        }
        val updated = VocabEntry(
            word = key,
            phonetic = resolvedPhonetic,
            meaning = resolvedMeaning,
            contextSentence = contextSentence?.takeIf { it.isNotBlank() }
                ?: existing?.contextSentence.orEmpty(),
            contextTranslation = contextTranslation?.takeIf { it.isNotBlank() }
                ?: existing?.contextTranslation.orEmpty(),
            tags = resolvedTags,
            mastered = resolvedMastered,
            encounters = if (existing?.deleted == true) 1 else (existing?.encounters ?: 0),
            proficiency = resolvedProficiency,
            reviewCount = if (existing?.deleted == true) 0 else (existing?.reviewCount ?: 0),
            lapseCount = if (existing?.deleted == true) 0 else (existing?.lapseCount ?: 0),
            easeFactor = if (existing?.deleted == true) 2.5f else (existing?.easeFactor?.takeIf { it in 1.3f..3.0f } ?: 2.5f),
            intervalDays = if (existing?.deleted == true) 0 else (existing?.intervalDays ?: 0),
            nextReviewAt = when {
                resolvedMastered -> 0L
                existing?.deleted == true -> 0L
                else -> existing?.nextReviewAt ?: 0L
            },
            lastReviewedAt = if (existing?.deleted == true) 0L else (existing?.lastReviewedAt ?: 0L),
            videoId = resolvedVideoId,
            videoTitle = resolvedVideoTitle,
            videoTimestampMs = resolvedVideoTs,
            addedAt = if (existing == null || existing.deleted) now else existing.addedAt,
            updatedAt = now,
            deleted = false,
        )
        entries[key] = updated
        onEntriesMutated(listOf(key))
        return updated
    }

    fun delete(word: String): Boolean {
        val key = VocabEntry.normalizeWord(word)
        val existing = entries[key] ?: return false
        if (existing.deleted) return false
        val now = System.currentTimeMillis()
        entries[key] = existing.copy(deleted = true, updatedAt = now)
        onEntriesMutated(listOf(key))
        return true
    }

    fun clearAllActive(): Int {
        val now = System.currentTimeMillis()
        val mutated = ArrayList<String>()
        for ((key, entry) in entries) {
            if (!entry.deleted) {
                entries[key] = entry.copy(deleted = true, updatedAt = now)
                mutated += key
            }
        }
        if (mutated.isNotEmpty()) {
            onEntriesMutated(mutated)
        }
        return mutated.size
    }

    fun recordEncounters(matchedHeadwords: Set<String>) {
        if (matchedHeadwords.isEmpty()) return
        var anyChanged = false
        for (raw in matchedHeadwords) {
            val key = VocabEntry.normalizeWord(raw)
            val existing = entries[key] ?: continue
            if (existing.deleted) continue
            entries[key] = existing.copy(encounters = existing.encounters + 1)
            if (isHostProcess) {
                pendingEncountersForHostPush.merge(key, 1, Int::plus)
            }
            anyChanged = true
        }
        if (!anyChanged) return
        versionCounter.incrementAndGet()
        saveToDiskAsync()
        if (isHostProcess) {
            pushPendingHostChangesAsync()
        } else {
            notifyProviderChanged()
        }
    }

    fun incrementLocalEncountersOnly(wordCounts: Map<String, Int>): Boolean {
        var changed = false
        for ((raw, delta) in wordCounts) {
            if (delta <= 0) continue
            val key = VocabEntry.normalizeWord(raw)
            val existing = entries[key] ?: continue
            if (existing.deleted) continue
            entries[key] = existing.copy(encounters = existing.encounters + delta)
            changed = true
        }
        if (changed) {
            versionCounter.incrementAndGet()
            saveToDiskAsync()
            notifyProviderChanged()
            if (PolyglotRuntime.isReady()) {
                PolyglotRuntime.notifyListeners()
            }
        }
        return changed
    }

    data class MergeStats(
        val added: Int,
        val updated: Int,
        val totalActive: Int,
    )

    fun mergeEntries(
        incoming: Collection<VocabEntry>,
        preferIncomingFieldsWhenBlankOnly: Boolean = false,
        notifyBridge: Boolean = true,
        fromRemoteSync: Boolean = false,
    ): MergeStats {
        var added = 0
        var updated = 0
        val mutatedKeys = ArrayList<String>()
        val mergeNow = System.currentTimeMillis()

        for (item in incoming) {
            val key = item.normalizedKey()
            if (key.isEmpty() || key.none { it.isLetter() }) continue
            val defaultLex = BuiltInLexicon.lookup(key)
            val normalizedItem = item.copy(
                word = key,
                phonetic = item.phonetic.ifBlank { defaultLex?.phonetic.orEmpty() },
                meaning = item.meaning.ifBlank { defaultLex?.meaning.orEmpty() },
            )
            val local = entries[key]
            if (local == null) {
                if (isExpiredTombstone(normalizedItem, mergeNow)) continue
                entries[key] = if (preferIncomingFieldsWhenBlankOnly && !normalizedItem.deleted) {
                    normalizedItem.copy(updatedAt = maxOf(mergeNow, normalizedItem.updatedAt))
                } else {
                    normalizedItem
                }
                if (!normalizedItem.deleted) added++
                mutatedKeys += key
                continue
            }

            if (preferIncomingFieldsWhenBlankOnly && !normalizedItem.deleted) {
                // Used when explicitly importing a user wordpack: resurrect if deleted, enrich blank fields,
                // and restore imported SRS/proficiency/video progress without clobbering richer local progress!
                val wasDeleted = local.deleted
                val importHasProgress = normalizedItem.reviewCount > local.reviewCount ||
                    normalizedItem.proficiency > local.proficiency ||
                    normalizedItem.mastered
                val resolvedMastered = if (wasDeleted) normalizedItem.mastered else (local.mastered || normalizedItem.mastered)
                val resolvedProficiency = when {
                    resolvedMastered -> 100
                    wasDeleted -> normalizedItem.proficiency.coerceIn(0, 100)
                    else -> maxOf(local.proficiency, normalizedItem.proficiency).coerceIn(0, 100)
                }
                val useImportedSrs = wasDeleted || importHasProgress
                val merged = local.copy(
                    phonetic = if (wasDeleted) normalizedItem.phonetic.ifBlank { local.phonetic } else local.phonetic.ifBlank { normalizedItem.phonetic },
                    meaning = if (wasDeleted) normalizedItem.meaning.ifBlank { local.meaning } else local.meaning.ifBlank { normalizedItem.meaning },
                    contextSentence = local.contextSentence.ifBlank { normalizedItem.contextSentence },
                    contextTranslation = local.contextTranslation.ifBlank { normalizedItem.contextTranslation },
                    tags = if (wasDeleted) normalizedItem.tags.ifBlank { local.tags } else mergeTags(local.tags, normalizedItem.tags),
                    mastered = resolvedMastered,
                    encounters = maxOf(local.encounters, normalizedItem.encounters),
                    proficiency = resolvedProficiency,
                    reviewCount = if (wasDeleted) normalizedItem.reviewCount else maxOf(local.reviewCount, normalizedItem.reviewCount),
                    lapseCount = if (wasDeleted) normalizedItem.lapseCount else maxOf(local.lapseCount, normalizedItem.lapseCount),
                    easeFactor = if (useImportedSrs) normalizedItem.easeFactor.takeIf { it in 1.3f..3.0f } ?: local.easeFactor else local.easeFactor,
                    intervalDays = if (useImportedSrs) maxOf(local.intervalDays, normalizedItem.intervalDays) else local.intervalDays,
                    nextReviewAt = when {
                        resolvedMastered -> 0L
                        useImportedSrs && normalizedItem.nextReviewAt > 0L -> normalizedItem.nextReviewAt
                        else -> local.nextReviewAt
                    },
                    lastReviewedAt = maxOf(local.lastReviewedAt, normalizedItem.lastReviewedAt),
                    videoId = local.videoId.ifBlank { normalizedItem.videoId },
                    videoTitle = local.videoTitle.ifBlank { normalizedItem.videoTitle },
                    videoTimestampMs = if (local.videoTimestampMs > 0L) local.videoTimestampMs else normalizedItem.videoTimestampMs,
                    addedAt = if (wasDeleted) normalizedItem.addedAt else local.addedAt,
                    updatedAt = if (wasDeleted) maxOf(mergeNow, normalizedItem.updatedAt) else maxOf(local.updatedAt, normalizedItem.updatedAt),
                    deleted = false,
                )
                if (merged != local) {
                    entries[key] = merged
                    if (wasDeleted) added++ else updated++
                    mutatedKeys += key
                }
                continue
            }

            val winner = if (normalizedItem.updatedAt >= local.updatedAt) normalizedItem else local
            val loser = if (winner === normalizedItem) local else normalizedItem
            val reviewWinner = when {
                normalizedItem.lastReviewedAt > local.lastReviewedAt -> normalizedItem
                local.lastReviewedAt > normalizedItem.lastReviewedAt -> local
                else -> winner
            }
            val merged = winner.copy(
                phonetic = winner.phonetic.ifBlank { loser.phonetic },
                meaning = winner.meaning.ifBlank { loser.meaning },
                contextSentence = winner.contextSentence.ifBlank { loser.contextSentence },
                contextTranslation = winner.contextTranslation.ifBlank { loser.contextTranslation },
                tags = mergeTags(winner.tags, loser.tags),
                encounters = maxOf(local.encounters, normalizedItem.encounters),
                proficiency = if (winner.mastered) 100 else reviewWinner.proficiency.coerceIn(0, 100),
                reviewCount = maxOf(local.reviewCount, normalizedItem.reviewCount),
                lapseCount = maxOf(local.lapseCount, normalizedItem.lapseCount),
                easeFactor = reviewWinner.easeFactor.takeIf { it in 1.3f..3.0f } ?: 2.5f,
                intervalDays = reviewWinner.intervalDays.coerceAtLeast(0),
                nextReviewAt = if (winner.mastered) 0L else reviewWinner.nextReviewAt.coerceAtLeast(0L),
                lastReviewedAt = maxOf(local.lastReviewedAt, normalizedItem.lastReviewedAt),
                videoId = winner.videoId.ifBlank { loser.videoId },
                videoTitle = winner.videoTitle.ifBlank { loser.videoTitle },
                videoTimestampMs = when {
                    winner.videoId.isNotBlank() && winner.videoTimestampMs > 0L -> winner.videoTimestampMs
                    winner.videoId.isBlank() || winner.videoId == loser.videoId -> loser.videoTimestampMs
                    else -> winner.videoTimestampMs
                },
            )
            if (merged != local) {
                val wasActive = !local.deleted
                entries[key] = merged
                if (!wasActive && !merged.deleted) added++ else updated++
                mutatedKeys += key
            }
        }

        if (mutatedKeys.isNotEmpty()) {
            if (notifyBridge) {
                onEntriesMutated(mutatedKeys, triggerAutoSync = !fromRemoteSync)
            } else {
                versionCounter.incrementAndGet()
                saveToDiskAsync()
                if (PolyglotRuntime.isReady()) {
                    PolyglotRuntime.notifyListeners()
                }
            }
        }
        return MergeStats(added = added, updated = updated, totalActive = activeCount())
    }

    fun exportJson(includeDeleted: Boolean = true): String {
        val list = if (includeDeleted) allEntriesIncludingDeleted() else activeEntries()
        return gson.toJson(list)
    }

    fun parseEntriesJson(json: String): List<VocabEntry> =
        runCatching {
            gson.fromJson<List<VocabEntry?>>(json, listType)
                .orEmpty()
                .mapNotNull { sanitizeEntry(it) }
        }.getOrDefault(emptyList())

    private fun onEntriesMutated(keys: List<String>, triggerAutoSync: Boolean = true) {
        versionCounter.incrementAndGet()
        saveToDiskAsync()
        if (isHostProcess) {
            dirtyKeysForHostPush.addAll(keys)
            pushPendingHostChangesAsync()
        } else {
            notifyProviderChanged()
            if (triggerAutoSync && PolyglotRuntime.isReady()) {
                icu.nullptr.polyglot.sync.CloudSyncManager.scheduleAutoSyncDebounced()
            }
        }
        if (PolyglotRuntime.isReady()) {
            PolyglotRuntime.notifyListeners()
        }
    }

    private fun notifyProviderChanged() {
        if (isHostProcess) return
        runCatching {
            context.contentResolver.notifyChange(PolyglotBridge.VOCAB_URI, null)
        }
    }

    private fun pushPendingHostChangesAsync() {
        if (!isHostProcess) return
        PolyglotRuntime.ioExecutor.execute {
            syncWithProvider()
        }
    }

    @Synchronized
    fun syncWithProvider(): Boolean {
        if (!isHostProcess) return false
        var changed = false

        // 1. Push dirty entries if any (chunked in batches of 250 to stay well below Binder 1MB limit)
        if (dirtyKeysForHostPush.isNotEmpty()) {
            val snapshotKeys = dirtyKeysForHostPush.toList()
            val dirtyEntries = snapshotKeys.mapNotNull { entries[it] }
            if (dirtyEntries.isNotEmpty()) {
                var allOk = true
                for (chunk in dirtyEntries.chunked(250)) {
                    val reply = runCatching {
                        context.contentResolver.call(
                            PolyglotBridge.BASE_URI,
                            PolyglotBridge.METHOD_MERGE_VOCAB,
                            null,
                            Bundle().apply {
                                putString(PolyglotBridge.KEY_VOCAB_JSON, gson.toJson(chunk))
                            },
                        )
                    }.getOrNull()
                    if (reply == null) {
                        allOk = false
                        break
                    }
                    val verAfter = reply.getLong(PolyglotBridge.KEY_VOCAB_VERSION, -1L)
                    if (lastSyncedProviderVersion >= 0L && verAfter in lastSyncedProviderVersion..(lastSyncedProviderVersion + 1L)) {
                        lastSyncedProviderVersion = verAfter
                    }
                }
                if (allOk) {
                    dirtyKeysForHostPush.removeAll(snapshotKeys.toSet())
                }
            }
        }

        // 2. Push encounter increments if any
        if (pendingEncountersForHostPush.isNotEmpty()) {
            val snapshot = HashMap<String, Int>()
            for (key in pendingEncountersForHostPush.keys.toList()) {
                val removed = pendingEncountersForHostPush.remove(key) ?: continue
                snapshot[key] = removed
            }
            if (snapshot.isNotEmpty()) {
                val encoded = snapshot.entries.map { "${it.key}\t${it.value}" }.toTypedArray()
                val reply = runCatching {
                    context.contentResolver.call(
                        PolyglotBridge.BASE_URI,
                        PolyglotBridge.METHOD_RECORD_ENCOUNTERS,
                        null,
                        Bundle().apply {
                            putStringArray(PolyglotBridge.KEY_WORDS_ARRAY, encoded)
                        },
                    )
                }.getOrNull()
                if (reply != null) {
                    val verAfter = reply.getLong(PolyglotBridge.KEY_VOCAB_VERSION, -1L)
                    if (lastSyncedProviderVersion >= 0L && verAfter in lastSyncedProviderVersion..(lastSyncedProviderVersion + 1L)) {
                        lastSyncedProviderVersion = verAfter
                    }
                } else {
                    for ((k, v) in snapshot) {
                        pendingEncountersForHostPush.merge(k, v, Int::plus)
                    }
                }
            }
        }

        // 3. Pull updated entries from Provider if version changed (or first sync)
        val reply = runCatching {
            context.contentResolver.call(
                PolyglotBridge.BASE_URI,
                PolyglotBridge.METHOD_GET_STATE,
                null,
                Bundle().apply {
                    putBoolean(PolyglotBridge.KEY_HOST_CONNECTED, true)
                    putLong(PolyglotBridge.KEY_CLIENT_VOCAB_VERSION, lastSyncedProviderVersion)
                },
            )
        }.getOrNull() ?: return false

        val remoteVersion = reply.getLong(PolyglotBridge.KEY_VOCAB_VERSION, -1L)
        val useStream = reply.getBoolean(PolyglotBridge.KEY_VOCAB_USE_STREAM, false)
        val remoteVocabJson = if (useStream) {
            runCatching {
                context.contentResolver.openInputStream(PolyglotBridge.VOCAB_URI)
                    ?.bufferedReader(Charsets.UTF_8)
                    ?.use { it.readText() }
                    .orEmpty()
            }.getOrDefault("")
        } else {
            reply.getString(PolyglotBridge.KEY_VOCAB_JSON).orEmpty()
        }
        if (remoteVocabJson.isNotBlank()) {
            val remoteList = parseEntriesJson(remoteVocabJson)
            // If local host had words before Provider ever synced, push any purely local words back up!
            val remoteKeySet = remoteList.mapTo(HashSet()) { it.normalizedKey() }
            val localOnly = entries.values.filter { it.normalizedKey() !in remoteKeySet }
            val stats = mergeEntries(remoteList, notifyBridge = false)
            if (stats.added > 0 || stats.updated > 0) {
                changed = true
            }
            if (localOnly.isNotEmpty()) {
                for (chunk in localOnly.chunked(250)) {
                    runCatching {
                        context.contentResolver.call(
                            PolyglotBridge.BASE_URI,
                            PolyglotBridge.METHOD_MERGE_VOCAB,
                            null,
                            Bundle().apply {
                                putString(PolyglotBridge.KEY_VOCAB_JSON, gson.toJson(chunk))
                            },
                        )
                    }
                }
            }
            lastSyncedProviderVersion = remoteVersion
        } else if (remoteVersion >= 0L) {
            lastSyncedProviderVersion = remoteVersion
        }

        return changed
    }

    private fun mergeTags(a: String, b: String): String {
        if (a.isBlank()) return b.trim()
        if (b.isBlank()) return a.trim()
        return (a.split(',', '，') + b.split(',', '，'))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .joinToString(", ")
    }

    fun pruneExpiredTombstones(): Int {
        val now = System.currentTimeMillis()
        var removed = 0
        for ((key, entry) in entries) {
            if (isExpiredTombstone(entry, now) && entries.remove(key, entry)) {
                removed++
            }
        }
        if (removed > 0) {
            versionCounter.incrementAndGet()
            saveToDiskAsync()
        }
        return removed
    }

    private fun isExpiredTombstone(entry: VocabEntry, nowMs: Long): Boolean =
        entry.deleted && entry.updatedAt > 0L && (nowMs - entry.updatedAt) > TOMBSTONE_RETENTION_MS

    private fun loadFromDisk() {
        if (!storeFile.exists()) return
        var pruned = false
        val now = System.currentTimeMillis()
        runCatching {
            val json = storeFile.readText(Charsets.UTF_8)
            val loaded = gson.fromJson<List<VocabEntry?>>(json, listType).orEmpty()
            for (rawEntry in loaded) {
                val entry = sanitizeEntry(rawEntry) ?: continue
                if (isExpiredTombstone(entry, now)) {
                    pruned = true
                    continue
                }
                val key = entry.normalizedKey()
                if (key.isNotEmpty()) {
                    entries[key] = entry.copy(word = key)
                }
            }
        }
        if (pruned) {
            saveToDiskAsync()
        }
    }

    /**
     * Guards against Gson bypassing Kotlin constructor defaults when fields are absent/null in JSON.
     */
    @Suppress("USELESS_ELVIS")
    private fun sanitizeEntry(raw: VocabEntry?): VocabEntry? {
        if (raw == null) return null
        val safeWord = (raw.word as String?)?.trim().orEmpty()
        if (safeWord.isEmpty()) return null
        val safeProficiency = if (raw.mastered) 100 else raw.proficiency.coerceIn(0, 100)
        val safeEase = if (raw.easeFactor in 1.3f..3.0f) raw.easeFactor else 2.5f
        return VocabEntry(
            word = safeWord,
            phonetic = (raw.phonetic as String?).orEmpty(),
            meaning = (raw.meaning as String?).orEmpty(),
            contextSentence = (raw.contextSentence as String?).orEmpty(),
            contextTranslation = (raw.contextTranslation as String?).orEmpty(),
            tags = (raw.tags as String?).orEmpty(),
            mastered = raw.mastered,
            encounters = raw.encounters.coerceAtLeast(0),
            proficiency = safeProficiency,
            reviewCount = raw.reviewCount.coerceAtLeast(0),
            lapseCount = raw.lapseCount.coerceAtLeast(0),
            easeFactor = safeEase,
            intervalDays = raw.intervalDays.coerceAtLeast(0),
            nextReviewAt = raw.nextReviewAt.coerceAtLeast(0L),
            lastReviewedAt = raw.lastReviewedAt.coerceAtLeast(0L),
            videoId = (raw.videoId as String?).orEmpty(),
            videoTitle = (raw.videoTitle as String?).orEmpty(),
            videoTimestampMs = raw.videoTimestampMs.coerceAtLeast(0L),
            addedAt = if (raw.addedAt > 0L) raw.addedAt else System.currentTimeMillis(),
            updatedAt = if (raw.updatedAt > 0L) raw.updatedAt else System.currentTimeMillis(),
            deleted = raw.deleted,
        )
    }

    private fun saveToDiskAsync() {
        if (!saveScheduled.compareAndSet(false, true)) return
        PolyglotRuntime.ioExecutor.execute {
            saveScheduled.set(false)
            saveSnapshotToDisk(entries.values.toList())
        }
    }

    @Synchronized
    private fun saveSnapshotToDisk(snapshot: List<VocabEntry>) {
        runCatching {
            val tmp = File(storeFile.parentFile, "${storeFile.name}.tmp")
            tmp.writeText(gson.toJson(snapshot), Charsets.UTF_8)
            if (!tmp.renameTo(storeFile)) {
                storeFile.writeText(gson.toJson(snapshot), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    private companion object {
        const val TOMBSTONE_RETENTION_MS = 90L * 24L * 60L * 60L * 1000L
    }
}
