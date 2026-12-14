package icu.nullptr.polyglot.vocab

data class VocabEntry(
    val word: String,
    val phonetic: String = "",
    val meaning: String = "",
    val contextSentence: String = "",
    val contextTranslation: String = "",
    val tags: String = "",
    val mastered: Boolean = false,
    val encounters: Int = 0,
    val addedAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val deleted: Boolean = false,
) {
    fun normalizedKey(): String = normalizeWord(word)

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
