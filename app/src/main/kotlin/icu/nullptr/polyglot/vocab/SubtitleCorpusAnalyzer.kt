package icu.nullptr.polyglot.vocab

import java.io.InputStream
import java.nio.charset.Charset
import java.util.zip.ZipInputStream

/**
 * Parses English subtitle corpora (.srt, .vtt, .ass/.ssa, .txt, and multi-episode .zip packs)
 * and YouTube live caption cues into lemmatized word frequency counts.
 */
object SubtitleCorpusAnalyzer {
    data class CorpusResult(
        val episodeCount: Int,
        val totalTokens: Long,
        val wordCounts: Map<String, Int>,
    )

    private val WORD_REGEX = Regex("[A-Za-z][A-Za-z'-]{1,30}")
    private val SRT_INDEX_REGEX = Regex("^\\d+$")
    private val TIMESTAMP_REGEX = Regex(".*\\d{1,2}:\\d{2}:\\d{2}[.,]\\d{2,3}\\s*-->\\s*\\d{1,2}:\\d{2}:\\d{2}[.,]\\d{2,3}.*")
    private val HTML_TAG_REGEX = Regex("<[^>]+>")
    private val ASS_TAG_REGEX = Regex("\\{[^}]*}")
    private val SDH_BRACKET_REGEX = Regex("\\[[^\\]]{1,40}]|\\([^)]{1,40}\\)")
    private val URL_REGEX = Regex("https?://\\S+|www\\.\\S+", RegexOption.IGNORE_CASE)

    /**
     * Extracts normalized English lemmas from a single YouTube subtitle line (excluding stop-words).
     */
    fun extractCueLemmas(rawCue: String): List<String> {
        if (rawCue.isBlank()) return emptyList()
        val cleaned = rawCue
            .replace(URL_REGEX, " ")
            .replace(HTML_TAG_REGEX, " ")
            .replace(SDH_BRACKET_REGEX, " ")
        val out = ArrayList<String>()
        for (m in WORD_REGEX.findAll(cleaned)) {
            val raw = m.value.trim('\'', '-')
            if (raw.length < 3 || raw.any { !it.isLetter() && it != '\'' && it != '-' }) continue
            val lemma = EnglishLemmatizer.primaryLemma(raw)
            if (lemma.length < 3 || !lemma.all { it in 'a'..'z' || it == '-' }) continue
            if (lemma in BuiltInLexicon.stopWords) continue
            out += lemma
        }
        return out
    }

    /**
     * Analyzes a single subtitle or transcript text file (.srt, .vtt, .ass, .ssa, .txt).
     */
    fun analyzeSubtitleText(rawText: String, fileNameHint: String = ""): CorpusResult {
        val counts = HashMap<String, Int>(2048)
        var tokens = 0L
        val dialogueLines = extractDialogueLines(rawText, fileNameHint)
        for (line in dialogueLines) {
            val lemmas = extractCueLemmas(line)
            for (lemma in lemmas) {
                counts[lemma] = (counts[lemma] ?: 0) + 1
                tokens++
            }
        }
        return CorpusResult(
            episodeCount = if (tokens > 0L) 1 else 0,
            totalTokens = tokens,
            wordCounts = counts,
        )
    }

    /**
     * Analyzes a ZIP archive containing multiple .srt / .vtt / .ass / .ssa / .txt subtitle files
     * (e.g., an entire TV show season subtitle pack).
     */
    fun analyzeSubtitleZip(inputStream: InputStream): CorpusResult {
        val counts = HashMap<String, Int>(4096)
        var tokens = 0L
        var episodes = 0
        ZipInputStream(inputStream).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                try {
                    if (entry.isDirectory) continue
                    val name = entry.name.lowercase()
                    if (name.startsWith("__macosx/") || name.contains("/._")) continue
                    val supported = name.endsWith(".srt") ||
                        name.endsWith(".vtt") ||
                        name.endsWith(".ass") ||
                        name.endsWith(".ssa") ||
                        name.endsWith(".txt")
                    if (!supported) continue
                    if (episodes >= MAX_ZIP_EPISODES) break

                    val bytes = readBoundedBytes(zis, MAX_ZIP_ENTRY_BYTES)
                    if (bytes.isEmpty()) continue
                    val text = decodeBestCharset(bytes)
                    val epRes = analyzeSubtitleText(text, fileNameHint = entry.name)
                    if (epRes.totalTokens > 0L) {
                        episodes++
                        tokens += epRes.totalTokens
                        for ((w, c) in epRes.wordCounts) {
                            counts[w] = (counts[w] ?: 0) + c
                        }
                    }
                } finally {
                    zis.closeEntry()
                }
            }
        }
        return CorpusResult(
            episodeCount = episodes,
            totalTokens = tokens,
            wordCounts = counts,
        )
    }

    fun extractDialogueLines(rawText: String, fileNameHint: String = ""): List<String> {
        val lowerName = fileNameHint.lowercase()
        val isAss = lowerName.endsWith(".ass") || lowerName.endsWith(".ssa") ||
            rawText.contains("[Events]", ignoreCase = true)
        if (isAss) {
            return extractAssDialogueLines(rawText)
        }
        val out = ArrayList<String>()
        for (rawLine in rawText.removePrefix("\uFEFF").lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.equals("WEBVTT", ignoreCase = true) ||
                line.startsWith("NOTE", ignoreCase = true) ||
                line.startsWith("STYLE", ignoreCase = true) ||
                line.startsWith("Kind:", ignoreCase = true) ||
                line.startsWith("Language:", ignoreCase = true)
            ) {
                continue
            }
            if (SRT_INDEX_REGEX.matches(line)) continue
            if (TIMESTAMP_REGEX.matches(line)) continue
            val cleaned = line
                .replace(HTML_TAG_REGEX, " ")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&#39;", "'")
                .replace("&quot;", "\"")
                .trim()
            if (cleaned.isNotEmpty() && cleaned.any { it in 'a'..'z' || it in 'A'..'Z' }) {
                out += cleaned
            }
        }
        return out
    }

    private fun extractAssDialogueLines(rawText: String): List<String> {
        val out = ArrayList<String>()
        for (rawLine in rawText.removePrefix("\uFEFF").lineSequence()) {
            val line = rawLine.trim()
            if (!line.startsWith("Dialogue:", ignoreCase = true)) continue
            // Standard ASS format has 9 commas before the Text field
            var commaCount = 0
            var textStart = -1
            for (i in line.indices) {
                if (line[i] == ',') {
                    commaCount++
                    if (commaCount == 9) {
                        textStart = i + 1
                        break
                    }
                }
            }
            if (textStart < 0 || textStart >= line.length) continue
            val dialogue = line.substring(textStart)
                .replace(ASS_TAG_REGEX, " ")
                .replace("\\N", " ")
                .replace("\\n", " ")
                .replace("\\h", " ")
                .trim()
            if (dialogue.isNotEmpty() && dialogue.any { it in 'a'..'z' || it in 'A'..'Z' }) {
                out += dialogue
            }
        }
        return out
    }

    fun inferShowTitle(fileName: String): String {
        val base = fileName.substringAfterLast('/').substringAfterLast('\\')
            .substringBeforeLast('.')
            .replace(Regex("[._]+"), " ")
            .replace(Regex("\\b(?:S\\d{1,2}E\\d{1,2}|S\\d{1,2}|Season\\s*\\d+|1080p|720p|WEB-?DL|BluRay|HDTV|x264|x265|en|eng|english)\\b", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim(' ', '-', '[', ']', '(', ')')
        return base.ifBlank { "英文剧集" }
    }

    private fun decodeBestCharset(bytes: ByteArray): String {
        if (bytes.size >= 2) {
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
                return String(bytes, Charsets.UTF_16LE)
            }
            if (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
                return String(bytes, Charsets.UTF_16BE)
            }
        }
        val utf8 = String(bytes, Charsets.UTF_8)
        if ('\uFFFD' in utf8) {
            return runCatching { String(bytes, Charset.forName("GB18030")) }.getOrDefault(utf8)
        }
        return utf8
    }

    private fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (total < maxBytes) {
            val n = input.read(buf, 0, minOf(buf.size, maxBytes - total))
            if (n <= 0) break
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray()
    }

    private const val MAX_ZIP_ENTRY_BYTES = 8 * 1024 * 1024
    private const val MAX_ZIP_EPISODES = 600
}
