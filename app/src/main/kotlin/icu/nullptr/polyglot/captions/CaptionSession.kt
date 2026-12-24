package icu.nullptr.polyglot.captions

import android.os.SystemClock
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class CaptionSession {
    // Bounded LRU translation cache (preserved across same-language video switches so common lines don't re-request)
    private val translations: MutableMap<String, String> = Collections.synchronizedMap(
        object : LinkedHashMap<String, String>(256, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
                size > MAX_TRANSLATION_CACHE_SIZE
        },
    )

    private val observedCues = ConcurrentHashMap<String, CaptionCue>()
    private val knownCueTexts = ConcurrentHashMap.newKeySet<String>()
    private val activeOverlayTexts = ConcurrentHashMap<String, Long>()
    private val renderedTexts = ConcurrentHashMap<String, Long>()
    private val recentTranslations = Collections.synchronizedList(ArrayList<RecentTranslation>())
    private val revealedMasks = ConcurrentHashMap.newKeySet<String>()
    private val recordedEncounterPairs = ConcurrentHashMap.newKeySet<String>()
    private val recordedStatsCues = ConcurrentHashMap.newKeySet<String>()
    private val observedCueCounter = AtomicInteger(0)

    @Volatile
    private var lastStatsCueText = ""

    private data class RecentTranslation(
        val original: String,
        val translated: String,
        val storedAtMs: Long,
    )

    @Volatile
    private var lastTimelineSignature = ""
    @Volatile
    private var lastTimelineSwitchUptimeMs = 0L

    fun translationFor(original: String?): String? {
        if (original == null) return null
        val norm = normalize(original)
        if (norm.isEmpty()) return null
        translations[norm]?.let { return it }

        // Rolling / karaoke ASR fallback: if the rendered line just grew by a few words while
        // the next translation is still in flight, reuse the freshest close-prefix translation
        // so Chinese subtitles stay visible continuously instead of flashing blank.
        val now = SystemClock.uptimeMillis()
        var best: RecentTranslation? = null
        synchronized(recentTranslations) {
            for (i in recentTranslations.lastIndex downTo 0) {
                val entry = recentTranslations[i]
                if (now - entry.storedAtMs > RECENT_ROLLING_TTL_MS) break
                val prev = entry.original
                if (prev.length >= 6 &&
                    norm.length > prev.length &&
                    norm.startsWith(prev, ignoreCase = true) &&
                    prev.length * 100 >= norm.length * 60
                ) {
                    if (best == null || prev.length > best.original.length) {
                        best = entry
                    }
                }
            }
        }
        return best?.translated
    }

    fun hasExactTranslation(original: String?): Boolean {
        if (original == null) return false
        val norm = normalize(original)
        return norm.isNotEmpty() && translations[norm] != null
    }

    fun isKnownCueText(text: String): Boolean {
        val norm = normalize(text)
        return norm.isNotEmpty() && norm in knownCueTexts
    }

    /**
     * Marks cues delivered via YouTube's live overlay update hook as currently active on screen.
     */
    fun observeActiveOverlayCues(cues: Iterable<CaptionCue>): List<CaptionCue> {
        val now = SystemClock.uptimeMillis()
        // Prune stale active overlay entries older than 12 seconds
        for ((k, ts) in activeOverlayTexts) {
            if (now - ts > 12_000L) {
                activeOverlayTexts.remove(k, ts)
            }
        }
        val fresh = ArrayList<CaptionCue>()
        for (cue in cues) {
            val norm = cue.normalizedText()
            if (norm.isEmpty()) continue
            activeOverlayTexts[norm] = now
            knownCueTexts.add(norm)
            if (observeCue(cue)) {
                fresh += cue
            }
        }
        return fresh
    }

    /**
     * Checks whether an ordered list of sibling renderer lines (e.g. line0 + line1 in the same
     * `SubtitleWindowView`) is an exact multi-line split of a single currently-active cue.
     *
     * Never performs arbitrary substring `.contains()` matching across the whole video timeline,
     * completely eliminating false blanking and wrong-timestamp subtitle flashes.
     */
    fun findExactCombinedCue(joinedText: String, currentPositionMs: Long): String? {
        val norm = normalize(joinedText)
        if (norm.isEmpty()) return null

        val now = SystemClock.uptimeMillis()
        val overlayTs = activeOverlayTexts[norm]
        if (overlayTs != null && now - overlayTs <= 6_000L) {
            return norm
        }

        if (norm in knownCueTexts) {
            if (currentPositionMs < 0L) return norm
            for (cue in observedCues.values) {
                if (cue.normalizedText() != norm) continue
                if (cue.startMs < 0L) return norm
                val end = if (cue.endMs > cue.startMs) cue.endMs else (cue.startMs + 5_000L)
                if (currentPositionMs in (cue.startMs - 2_000L)..(end + 2_000L)) {
                    return norm
                }
            }
        }
        return null
    }

    /**
     * Resolves the full sentence containing [fragment] near [currentPositionMs] for WordCardDialog context.
     */
    fun fullCueContaining(fragment: String?, currentPositionMs: Long = -1L): String? {
        val normalized = normalize(fragment.orEmpty())
        if (normalized.isEmpty()) return null
        if (normalized in knownCueTexts) return normalized

        val now = SystemClock.uptimeMillis()
        for ((overlayText, ts) in activeOverlayTexts) {
            if (now - ts <= 8_000L && overlayText.contains(normalized)) {
                return overlayText
            }
        }

        var bestMatch: String? = null
        for (cue in observedCues.values) {
            val cueText = cue.normalizedText()
            if (!cueText.contains(normalized)) continue
            if (currentPositionMs >= 0L && cue.startMs >= 0L) {
                val end = if (cue.endMs > cue.startMs) cue.endMs else (cue.startMs + 5_000L)
                if (currentPositionMs !in (cue.startMs - 4_000L)..(end + 4_000L)) {
                    continue
                }
            }
            if (bestMatch == null || cueText.length > bestMatch.length) {
                bestMatch = cueText
            }
        }
        return bestMatch ?: normalized
    }

    /**
     * Returns only a small sliding lookahead window of untranslated cues around [positionMs],
     * avoiding flooding the HTTP translation queue with hundreds of cues at video startup.
     */
    fun lookaheadUntranslatedCues(positionMs: Long, windowAhead: Int = 12): List<String> {
        val sorted = timelineCuesSorted()
        if (sorted.isEmpty()) return emptyList()

        val startIdx = if (positionMs >= 0L) {
            (findCueIndexAt(positionMs, sorted) - 1).coerceAtLeast(0)
        } else {
            0
        }
        val endIdx = (startIdx + windowAhead).coerceAtMost(sorted.lastIndex)
        val out = ArrayList<String>(windowAhead + 2)
        for (i in startIdx..endIdx) {
            val norm = sorted[i].normalizedText()
            if (norm.isNotEmpty() && !BilingualFormatter.isNonSpeechCue(norm) && translations[norm] == null) {
                out += norm
            }
        }
        return out
    }

    fun putTranslation(original: String?, translated: String?) {
        if (original == null || translated == null) return
        val norm = normalize(original)
        val cleanTrans = translated.trim()
        if (norm.isNotEmpty() && cleanTrans.isNotEmpty()) {
            translations[norm] = cleanTrans
            val now = SystemClock.uptimeMillis()
            synchronized(recentTranslations) {
                recentTranslations.add(RecentTranslation(norm, cleanTrans, now))
                if (recentTranslations.size > MAX_RECENT_ROLLING_ENTRIES) {
                    recentTranslations.removeAt(0)
                }
            }
        }
    }

    fun isMaskRevealed(original: String): Boolean =
        normalize(original) in revealedMasks

    fun revealMask(original: String): Boolean =
        revealedMasks.add(normalize(original))

    fun filterNewEncountersForCue(normalizedCue: String, matchedWords: Set<String>): Set<String> {
        if (matchedWords.isEmpty()) return emptySet()
        val fresh = HashSet<String>()
        for (word in matchedWords) {
            if (recordedEncounterPairs.add("$normalizedCue|$word")) {
                fresh += word
            }
        }
        return fresh
    }

    /**
     * Deduplicates cues for opt-in video word frequency stats and extracts only the newly grown
     * suffix on rolling/karaoke ASR captions so growing lines don't recount prefix words 4-5x.
     */
    fun extractNewTextForWordStats(normalizedCue: String): String {
        if (normalizedCue.isEmpty()) return ""
        if (!recordedStatsCues.add(normalizedCue)) return ""
        val prev = lastStatsCueText
        lastStatsCueText = normalizedCue
        if (prev.length >= 4 &&
            normalizedCue.length > prev.length &&
            normalizedCue.startsWith(prev, ignoreCase = true)
        ) {
            return normalizedCue.substring(prev.length).trim()
        }
        return normalizedCue
    }

    /** Clears everything (used when source language or translation provider/target changes). */
    fun clear() {
        translations.clear()
        synchronized(recentTranslations) { recentTranslations.clear() }
        resetVideoTimeline()
    }

    /** Clears only the current video's timeline & per-video masks/encounters, keeping LRU translations. */
    fun resetVideoTimeline() {
        observedCues.clear()
        knownCueTexts.clear()
        activeOverlayTexts.clear()
        renderedTexts.clear()
        revealedMasks.clear()
        recordedEncounterPairs.clear()
        recordedStatsCues.clear()
        lastStatsCueText = ""
        observedCueCounter.set(0)
        lastTimelineSignature = ""
        lastTimelineSwitchUptimeMs = 0L
    }

    fun wasTimelineSwitchedRecently(withinMs: Long = 3_000L): Boolean =
        lastTimelineSwitchUptimeMs > 0L && (SystemClock.uptimeMillis() - lastTimelineSwitchUptimeMs) <= withinMs

    /**
     * Called when YouTube builds a complete timeline object. If the timeline signature differs
     * from the current video's timeline, resets old video cues first so two videos never mix.
     */
    fun replaceOrObserveTimeline(cues: List<CaptionCue>): List<CaptionCue> {
        if (cues.isEmpty()) return emptyList()
        val headSig = cues.take(4).joinToString("|") { "${it.startMs}:${it.normalizedText()}" } + "#${cues.size}"
        var switchedTimeline = false
        if (lastTimelineSignature.isNotEmpty() && lastTimelineSignature != headSig) {
            observedCues.clear()
            knownCueTexts.clear()
            activeOverlayTexts.clear()
            revealedMasks.clear()
            recordedEncounterPairs.clear()
            recordedStatsCues.clear()
            lastStatsCueText = ""
            observedCueCounter.set(0)
            switchedTimeline = true
        } else if (lastTimelineSignature.isEmpty() && observedCues.isNotEmpty()) {
            val firstNewStart = cues.first().startMs
            val existingStarts = observedCues.values.map { it.startMs }.filter { it >= 0L }
            if (existingStarts.isNotEmpty() && existingStarts.max() > firstNewStart + 15_000L) {
                val sampleNewTexts = cues.take(5).mapTo(HashSet()) { it.normalizedText() }
                val overlap = observedCues.values.any { it.normalizedText() in sampleNewTexts }
                if (!overlap) {
                    observedCues.clear()
                    knownCueTexts.clear()
                    activeOverlayTexts.clear()
                    revealedMasks.clear()
                    recordedEncounterPairs.clear()
                    recordedStatsCues.clear()
                    lastStatsCueText = ""
                    observedCueCounter.set(0)
                    switchedTimeline = true
                }
            }
        }
        lastTimelineSignature = headSig
        if (switchedTimeline) {
            lastTimelineSwitchUptimeMs = SystemClock.uptimeMillis()
        }
        return observeNewCues(cues)
    }

    fun observeCue(cue: CaptionCue): Boolean {
        val norm = cue.normalizedText()
        if (norm.isEmpty()) return false
        knownCueTexts.add(norm)
        val previous = observedCues.putIfAbsent(cue.cacheKey(), cue)
        if (previous == null) {
            observedCueCounter.incrementAndGet()
            return true
        }
        return false
    }

    fun observeNewCues(cues: Iterable<CaptionCue>): List<CaptionCue> {
        val newCues = ArrayList<CaptionCue>()
        for (cue in cues) {
            if (observeCue(cue)) {
                newCues += cue
            }
        }
        return newCues
    }

    fun timelineCuesSorted(): List<CaptionCue> {
        val timed = observedCues.values
            .filter { it.startMs >= 0L && it.normalizedText().isNotEmpty() }
            .sortedBy { it.startMs }
        if (timed.isEmpty()) {
            return observedCues.values
                .filter { it.normalizedText().isNotEmpty() }
                .distinctBy { it.normalizedText() }
        }
        val result = ArrayList<CaptionCue>(timed.size)
        for (cue in timed) {
            val norm = cue.normalizedText()
            val last = result.lastOrNull()
            if (last != null) {
                val lastNorm = last.normalizedText()
                if (kotlin.math.abs(last.startMs - cue.startMs) < 180L && lastNorm == norm) {
                    continue
                }
                if (cue.startMs - last.startMs in 0L..3_200L &&
                    norm.length > lastNorm.length &&
                    norm.startsWith(lastNorm, ignoreCase = true)
                ) {
                    val resolvedEnd = if (cue.endMs > cue.startMs) cue.endMs else (cue.startMs + 3_500L)
                    result[result.lastIndex] = cue.copy(startMs = last.startMs, endMs = resolvedEnd)
                    continue
                }
            }
            val resolvedEnd = if (cue.endMs > cue.startMs) cue.endMs else (cue.startMs + 3_500L)
            result += cue.copy(endMs = resolvedEnd)
        }
        for (i in 0 until result.size - 1) {
            val cur = result[i]
            val next = result[i + 1]
            if (cur.endMs > next.startMs && next.startMs > cur.startMs + 250L) {
                result[i] = cur.copy(endMs = next.startMs)
            }
        }
        return result
    }

    fun findCueIndexAt(positionMs: Long, cues: List<CaptionCue> = timelineCuesSorted()): Int {
        if (cues.isEmpty()) return -1
        if (positionMs < 0L) return 0
        var bestIdx = 0
        for (i in cues.indices) {
            val c = cues[i]
            if (positionMs in c.startMs..c.endMs) return i
            if (c.startMs <= positionMs) {
                bestIdx = i
            } else {
                break
            }
        }
        return bestIdx
    }

    fun observeRenderedText(text: CharSequence?): Boolean {
        val normalized = normalize(text?.toString().orEmpty())
        if (normalized.isEmpty()) return false
        val now = System.currentTimeMillis()
        val previous = renderedTexts.put(normalized, now)
        return previous == null || now - previous > RENDERED_TEXT_LOG_INTERVAL_MS
    }

    fun observedCueCount(): Int = observedCueCounter.get()

    private fun normalize(text: String): String =
        CaptionCue.normalize(text)

    private companion object {
        const val RENDERED_TEXT_LOG_INTERVAL_MS = 30_000L
        const val MAX_TRANSLATION_CACHE_SIZE = 2_000
        const val MAX_RECENT_ROLLING_ENTRIES = 32
        const val RECENT_ROLLING_TTL_MS = 10_000L
    }
}
