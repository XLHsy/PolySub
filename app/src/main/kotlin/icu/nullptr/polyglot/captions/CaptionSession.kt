package icu.nullptr.polyglot.captions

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
    private val renderedTexts = ConcurrentHashMap<String, Long>()
    private val revealedMasks = ConcurrentHashMap.newKeySet<String>()
    private val recordedEncounterPairs = ConcurrentHashMap.newKeySet<String>()
    private val observedCueCounter = AtomicInteger(0)

    @Volatile
    private var lastTimelineSignature = ""

    fun translationFor(original: String?): String? {
        if (original == null) return null
        return translations[normalize(original)]
    }

    fun translatedCueContaining(fragment: String?): CaptionTranslation? {
        val normalized = normalize(fragment.orEmpty())
        if (normalized.isEmpty()) return null

        for (cue in observedCues.values) {
            val cueText = cue.normalizedText()
            if (cueText == normalized || !cueText.contains(normalized)) continue

            val translated = translations[cueText] ?: continue
            return CaptionTranslation(cueText, translated)
        }
        return null
    }

    fun fullCueContaining(fragment: String?): String? {
        val normalized = normalize(fragment.orEmpty())
        if (normalized.isEmpty()) return null
        var bestMatch: String? = null
        for (cue in observedCues.values) {
            val cueText = cue.normalizedText()
            if (cueText == normalized) return cueText
            if (cueText.contains(normalized)) {
                if (bestMatch == null || cueText.length > bestMatch.length) {
                    bestMatch = cueText
                }
            }
        }
        return bestMatch ?: normalized
    }

    fun putTranslation(original: String?, translated: String?) {
        if (original == null || translated == null) return
        translations[normalize(original)] = translated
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

    /** Clears everything (used when source language itself changes). */
    fun clear() {
        translations.clear()
        resetVideoTimeline()
    }

    /** Clears only the current video's timeline & per-video masks/encounters, keeping LRU translations. */
    fun resetVideoTimeline() {
        observedCues.clear()
        renderedTexts.clear()
        revealedMasks.clear()
        recordedEncounterPairs.clear()
        observedCueCounter.set(0)
        lastTimelineSignature = ""
    }

    /**
     * Called when YouTube builds a complete timeline object. If the timeline signature differs
     * from the current video's timeline, resets old video cues first so two videos never mix!
     */
    fun replaceOrObserveTimeline(cues: List<CaptionCue>): List<CaptionCue> {
        if (cues.isEmpty()) return emptyList()
        val headSig = cues.take(4).joinToString("|") { "${it.startMs}:${it.normalizedText()}" } + "#${cues.size}"
        if (lastTimelineSignature.isNotEmpty() && lastTimelineSignature != headSig) {
            observedCues.clear()
            revealedMasks.clear()
            recordedEncounterPairs.clear()
            observedCueCounter.set(0)
        } else if (lastTimelineSignature.isEmpty() && observedCues.isNotEmpty()) {
            // Transitioning from partial overlay cues of previous video to a fresh full timeline
            val firstNewStart = cues.first().startMs
            val existingStarts = observedCues.values.map { it.startMs }.filter { it >= 0L }
            if (existingStarts.isNotEmpty() && existingStarts.max() > firstNewStart + 15_000L) {
                val sampleNewTexts = cues.take(5).mapTo(HashSet()) { it.normalizedText() }
                val overlap = observedCues.values.any { it.normalizedText() in sampleNewTexts }
                if (!overlap) {
                    observedCues.clear()
                    revealedMasks.clear()
                    recordedEncounterPairs.clear()
                    observedCueCounter.set(0)
                }
            }
        }
        lastTimelineSignature = headSig
        return observeNewCues(cues)
    }

    fun observeCue(cue: CaptionCue): Boolean {
        if (cue.normalizedText().isEmpty()) return false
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

    fun untranslatedCues(limit: Int = 60): List<CaptionCue> =
        timelineCuesSorted()
            .filter { translations[it.normalizedText()] == null }
            .take(limit)

    fun timelineCuesSorted(): List<CaptionCue> {
        val timed = observedCues.values
            .filter { it.startMs >= 0L && it.normalizedText().isNotEmpty() }
            .sortedBy { it.startMs }
        if (timed.isEmpty()) {
            return observedCues.values
                .filter { it.normalizedText().isNotEmpty() }
                .distinctBy { it.normalizedText() }
        }
        // Deduplicate & collapse rolling ASR prefix fragments (e.g. "we are" -> "we are building")
        val result = ArrayList<CaptionCue>(timed.size)
        for (cue in timed) {
            val norm = cue.normalizedText()
            val last = result.lastOrNull()
            if (last != null) {
                val lastNorm = last.normalizedText()
                if (kotlin.math.abs(last.startMs - cue.startMs) < 180L && lastNorm == norm) {
                    continue
                }
                // Collapse rolling ASR prefix fragment into the fuller line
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
        // Clamp overlapping endMs to next cue's startMs when needed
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
    }

    data class CaptionTranslation(
        val original: String,
        val translated: String,
    )
}
