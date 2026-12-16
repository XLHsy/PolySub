package icu.nullptr.polyglot.captions

data class CaptionCue(
    val videoId: String,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val windowId: Int = UNKNOWN_WINDOW_ID,
) {
    fun cacheKey(): String = "${videoId}|${windowId}|${startMs}|${endMs}|${normalizedText()}"

    fun normalizedText(): String = normalize(text)

    companion object {
        const val UNKNOWN_TIME_MS = -1L
        const val UNKNOWN_WINDOW_ID = -1

        private val zeroWidthChars = Regex("[\\u200B-\\u200D\\uFEFF]")
        private val unicodeSpaces = Regex("[\\u00A0\\u2007\\u202F\\s]+")

        fun normalize(text: String): String {
            if (text.isEmpty()) return ""
            var s = text
                .replace(zeroWidthChars, "")
                .replace(unicodeSpaces, " ")
                .trim()
            if ('&' in s) {
                s = s
                    .replace("&nbsp;", " ")
                    .replace("&#39;", "'")
                    .replace("&apos;", "'")
                    .replace("&quot;", "\"")
                    .replace("&amp;", "&")
                    .replace(unicodeSpaces, " ")
                    .trim()
            }
            return s
        }
    }
}
