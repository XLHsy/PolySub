package icu.nullptr.polyglot.vocab

import java.net.URLEncoder
import java.util.Locale

data class VocabEntry(
    val word: String,
    val phonetic: String = "",
    val meaning: String = "",
    val contextSentence: String = "",
    val contextTranslation: String = "",
    val tags: String = "",
    val mastered: Boolean = false,
    val encounters: Int = 0,
    val proficiency: Int = 0,
    val reviewCount: Int = 0,
    val lapseCount: Int = 0,
    val easeFactor: Float = 2.5f,
    val intervalDays: Int = 0,
    val nextReviewAt: Long = 0L,
    val lastReviewedAt: Long = 0L,
    val videoId: String = "",
    val videoTitle: String = "",
    val videoTimestampMs: Long = 0L,
    val addedAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val deleted: Boolean = false,
) {
    fun normalizedKey(): String = normalizeWord(word)

    fun hasVideoSource(): Boolean = videoId.isNotBlank() || videoTitle.isNotBlank()

    fun videoJumpUrl(): String {
        val cleanId = videoId.trim()
        if (cleanId.isNotEmpty()) {
            val sec = (videoTimestampMs / 1000L).coerceAtLeast(0L)
            return if (sec > 0L) {
                "https://www.youtube.com/watch?v=$cleanId&t=${sec}s"
            } else {
                "https://www.youtube.com/watch?v=$cleanId"
            }
        }
        val cleanTitle = videoTitle.trim()
        if (cleanTitle.isNotEmpty()) {
            return "https://www.youtube.com/results?search_query=${URLEncoder.encode(cleanTitle, "UTF-8")}"
        }
        return ""
    }

    fun formattedTimestamp(): String {
        if (videoTimestampMs <= 0L) return ""
        val totalSec = videoTimestampMs / 1000L
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }

    fun effectiveProficiency(): Int =
        if (mastered) 100 else proficiency.coerceIn(0, 100)

    fun proficiencyLabel(): String {
        val score = effectiveProficiency()
        return when {
            mastered || score >= 100 -> "已掌握"
            score >= 75 -> "熟悉 $score%"
            score >= 40 -> "印象 $score%"
            score > 0 -> "初学 $score%"
            else -> "新词"
        }
    }

    fun isIeltsTagged(): Boolean =
        tags.contains("雅思", ignoreCase = true) || tags.contains("IELTS", ignoreCase = true)

    /** Multi-word English phrases naturally lack single-word IPA phonetics; only flag missing meanings for them. */
    fun needsAutoFill(): Boolean =
        meaning.isBlank() || (phonetic.isBlank() && ' ' !in word)

    fun shortMeaning(maxLen: Int = 12): String {
        if (meaning.isBlank()) return ""
        val firstPart = meaning
            .replace(POS_PREFIX_REGEX, "")
            .split('；', ';', '，', ',', '\n', '｜', '|')
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()
        if (firstPart.length <= maxLen) return firstPart
        return firstPart.take(maxLen) + "…"
    }

    companion object {
        private val POS_PREFIX_REGEX = Regex("^(?:[a-zA-Z]{1,5}\\.\\s*)+")
        private val MULTI_SPACE_REGEX = Regex("\\s+")

        fun normalizeWord(raw: String): String =
            raw.trim()
                .lowercase()
                .replace("’", "'")
                .replace(MULTI_SPACE_REGEX, " ")
                .trim('\'', '"', '.', ',', ';', ':', '!', '?', '(', ')', '[', ']', '{', '}')
    }
}
