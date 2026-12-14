package icu.nullptr.polyglot.captions

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class CaptionSession {
    private val translations = ConcurrentHashMap<String, String>()
    private val observedCues = ConcurrentHashMap<String, CaptionCue>()
    private val renderedTexts = ConcurrentHashMap<String, Long>()
    private val revealedMasks = ConcurrentHashMap.newKeySet<String>()
    private val recordedEncounterPairs = ConcurrentHashMap.newKeySet<String>()
    private val observedCueCounter = AtomicInteger(0)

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
        for (cue in observedCues.values) {
            val cueText = cue.normalizedText()
            if (cueText == normalized || cueText.contains(normalized)) {
                return cueText
            }
        }
        return normalized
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

    fun clear() {
        translations.clear()
        observedCues.clear()
        renderedTexts.clear()
        revealedMasks.clear()
        recordedEncounterPairs.clear()
        observedCueCounter.set(0)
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

    fun timelineCuesSorted(): List<CaptionCue> {
        val timed = observedCues.values
            .filter { it.startMs >= 0L && it.normalizedText().isNotEmpty() }
            .sortedBy { it.startMs }
        if (timed.isEmpty()) {
            return observedCues.values
                .filter { it.normalizedText().isNotEmpty() }
                .distinctBy { it.normalizedText() }
        }
        // Deduplicate cues with identical startMs & text
        val result = ArrayList<CaptionCue>(timed.size)
        for (cue in timed) {
            val last = result.lastOrNull()
            if (last != null && kotlin.math.abs(last.startMs - cue.startMs) < 150L &&
                last.normalizedText() == cue.normalizedText()
            ) {
                continue
            }
            val resolvedEnd = if (cue.endMs > cue.startMs) cue.endMs else (cue.startMs + 3_500L)
            result += cue.copy(endMs = resolvedEnd)
        }
        // Clamp overlapping endMs to next cue's startMs when needed
        for (i in 0 until result.size - 1) {
            val cur = result[i]
            val next = result[i + 1]
            if (cur.endMs > next.startMs && next.startMs > cur.startMs + 300L) {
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
    }

    data class CaptionTranslation(
        val original: String,
        val translated: String,
    )
}
