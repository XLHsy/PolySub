package icu.nullptr.polyglot.vocab

import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

object UniversalVocabImporter {
    data class ParseReport(
        val detectedFormat: String,
        val entries: List<VocabEntry>,
    )

    data class ArchiveExtrasPayload(
        val wordStatsJson: String? = null,
        val vocabTestHistoryJson: String? = null,
    )

    data class ArchiveRestoreSummary(
        val mergedYoutubeWords: Int = 0,
        val mergedTvShows: Int = 0,
        val mergedTestHistory: Int = 0,
    ) {
        fun hasAnyRestored(): Boolean =
            mergedYoutubeWords > 0 || mergedTvShows > 0 || mergedTestHistory > 0

        fun formatSuffix(): String {
            val parts = buildList {
                if (mergedTvShows > 0) add("剧集词频 $mergedTvShows 部")
                if (mergedYoutubeWords > 0) add("视频词频 $mergedYoutubeWords 词")
                if (mergedTestHistory > 0) add("测验记录 $mergedTestHistory 条")
            }
            return if (parts.isEmpty()) "" else "（另恢复：${parts.joinToString("、")}）"
        }
    }

    private val YT_URL_ID_REGEX = Regex(
        "(?:[?&]v=|youtu\\.be/|youtube\\.com/(?:shorts|live|embed)/)([A-Za-z0-9_-]{11})",
        RegexOption.IGNORE_CASE,
    )
    private val YT_URL_TIME_REGEX = Regex(
        "[?&](?:t|start)=(?:(\\d+)h)?(?:(\\d+)m)?(\\d+)s?\\b",
        RegexOption.IGNORE_CASE,
    )

    private val HTML_TAG_REGEX = Regex("<[^>]+>")
    private val ANKI_SOUND_REGEX = Regex("\\[sound:[^\\]]+]")
    private val LEADING_BULLET_REGEX = Regex("^\\s*(?:[-*•]|\\d+[.)、])\\s*")
    private val PHONETIC_INLINE_REGEX = Regex("(/[^/\\n]{1,35}/|\\[[^\\]\\n]{1,35}])")
    private val WORD_TOKEN_REGEX = Regex("[A-Za-z][A-Za-z'-]{1,35}")
    private val ENGLISH_HEADWORD_REGEX = Regex("^[A-Za-z][A-Za-z0-9' -]{0,45}$")

    fun parse(rawContent: String, fileNameHint: String = "", defaultTag: String = ""): ParseReport {
        val trimmed = rawContent.removePrefix("\uFEFF").trim()
        if (trimmed.isEmpty()) {
            return ParseReport("空内容", emptyList())
        }

        val lowerHint = fileNameHint.lowercase()

        // 1. JSON (PolyglotYT backup, Relingo, Trancy, Language Reactor, generic JSON list/object)
        if (trimmed.startsWith("[") || trimmed.startsWith("{") || lowerHint.endsWith(".json")) {
            parseJsonFormat(trimmed, defaultTag)?.let { if (it.entries.isNotEmpty()) return it }
        }

        // 2. XML (有道词典 Youdao XML / 欧路词典 Eudic XML)
        if (trimmed.startsWith("<?xml", ignoreCase = true) ||
            trimmed.contains("<wordbook", ignoreCase = true) ||
            trimmed.contains("<CustomizeList", ignoreCase = true) ||
            (trimmed.startsWith("<") && (trimmed.contains("<item", ignoreCase = true) || trimmed.contains("<word", ignoreCase = true))) ||
            lowerHint.endsWith(".xml")
        ) {
            parseXmlFormat(trimmed, defaultTag)?.let { if (it.entries.isNotEmpty()) return it }
        }

        // 3. Anki Deck Export (#separator:... or HTML TSV)
        if (trimmed.startsWith("#separator:", ignoreCase = true) ||
            trimmed.lineSequence().take(8).any { it.startsWith("#html:", ignoreCase = true) || it.startsWith("#columns:", ignoreCase = true) }
        ) {
            val anki = parseAnkiText(trimmed, defaultTag)
            if (anki.entries.isNotEmpty()) return anki
        }

        val nonBlankLines = trimmed.lines().map { it.trim() }.filter { it.isNotEmpty() }

        // 4. Markdown Table (| Word | Meaning |)
        if (nonBlankLines.count { it.startsWith("|") && it.endsWith("|") && it.count { c -> c == '|' } >= 3 } >= 2) {
            val md = parseMarkdownTable(nonBlankLines, defaultTag)
            if (md.entries.isNotEmpty()) return md
        }

        // 5. Tab-separated (TSV / Anki plain tab / Eudic TXT tab export / Excel copy-paste)
        val tabLines = nonBlankLines.count { '\t' in it }
        if (tabLines >= maxOf(1, nonBlankLines.size / 2) || lowerHint.endsWith(".tsv")) {
            val tsv = parseDelimited(trimmed, '\t', "TSV / 制表符词表 (Anki/欧路/Excel)", defaultTag)
            if (tsv.entries.isNotEmpty()) return tsv
        }

        // 6. CSV (墨墨 / 扇贝 / 百词斩 / Excel CSV)
        if (lowerHint.endsWith(".csv") || looksLikeStructuredCsv(nonBlankLines)) {
            val csv = parseDelimited(trimmed, ',', "CSV 表格词库 (墨墨/扇贝/通用 CSV)", defaultTag)
            if (csv.entries.isNotEmpty()) return csv
        }

        // 7. Line-by-line key-value / dictionary text / plain word list
        val lineEntries = parseFlexibleLines(nonBlankLines, defaultTag)
        if (lineEntries != null && lineEntries.entries.isNotEmpty()) {
            return lineEntries
        }

        // 8. Free-form English paragraph / subtitle / article extraction
        val extracted = extractVocabFromFreeText(trimmed, defaultTag)
        return ParseReport("英文段落智能提词", extracted)
    }

    private fun parseJsonFormat(jsonText: String, defaultTag: String): ParseReport? =
        runCatching {
            val root = JsonParser.parseString(jsonText)
            val array = when {
                root.isJsonArray -> root.asJsonArray
                root.isJsonObject -> {
                    val obj = root.asJsonObject
                    listOf("words", "vocab", "vocabulary", "entries", "data", "items", "list")
                        .firstNotNullOfOrNull { key -> obj.get(key)?.takeIf { it.isJsonArray }?.asJsonArray }
                }
                else -> null
            } ?: return null

            val now = System.currentTimeMillis()
            val results = ArrayList<VocabEntry>()
            for (elem in array) {
                if (elem.isJsonPrimitive && elem.asJsonPrimitive.isString) {
                    val w = VocabEntry.normalizeWord(elem.asString)
                    if (isValidEnglishEntry(w)) {
                        results += VocabEntry(word = w, tags = defaultTag, addedAt = now, updatedAt = now)
                    }
                } else if (elem.isJsonObject) {
                    val obj = elem.asJsonObject
                    val word = obj.firstString("word", "term", "text", "spell", "headword", "english", "front", "name")
                        .let { VocabEntry.normalizeWord(it) }
                    if (!isValidEnglishEntry(word)) continue

                    val meaning = cleanCell(
                        obj.firstString(
                            "meaning", "translation", "trans", "definition", "def",
                            "explain", "explanation", "chinese", "zh", "back", "gloss",
                        ),
                    )
                    val phonetic = cleanCell(
                        obj.firstString("phonetic", "ipa", "pronunciation", "phon", "ukphone", "usphone", "symbol"),
                    )
                    val sentence = cleanCell(
                        obj.firstString("contextSentence", "sentence", "context", "example", "orig", "subtitle"),
                    )
                    val sentenceTrans = cleanCell(
                        obj.firstString("contextTranslation", "sentenceTranslation", "exampleTrans", "contextTrans"),
                    )
                    val tags = obj.firstString("tags", "tag", "category", "book").ifBlank { defaultTag }
                    val mastered = obj.get("mastered")?.takeIf { it.isJsonPrimitive }?.let {
                        runCatching { it.asBoolean }.getOrDefault(false)
                    } ?: false
                    val encounters = obj.get("encounters")?.takeIf { it.isJsonPrimitive }?.let {
                        runCatching { it.asInt }.getOrDefault(0)
                    } ?: 0
                    val proficiency = obj.get("proficiency")?.takeIf { it.isJsonPrimitive }?.let {
                        runCatching { it.asInt }.getOrDefault(if (mastered) 100 else 0)
                    } ?: if (mastered) 100 else 0
                    val reviewCount = obj.get("reviewCount")?.takeIf { it.isJsonPrimitive }?.let {
                        runCatching { it.asInt }.getOrDefault(0)
                    } ?: 0
                    val lapseCount = obj.get("lapseCount")?.takeIf { it.isJsonPrimitive }?.let {
                        runCatching { it.asInt }.getOrDefault(0)
                    } ?: 0
                    val easeFactor = obj.get("easeFactor")?.takeIf { it.isJsonPrimitive }?.let {
                        runCatching { it.asFloat }.getOrDefault(2.5f)
                    } ?: 2.5f
                    val intervalDays = obj.get("intervalDays")?.takeIf { it.isJsonPrimitive }?.let {
                        runCatching { it.asInt }.getOrDefault(0)
                    } ?: 0
                    val nextReviewAt = obj.get("nextReviewAt")?.takeIf { it.isJsonPrimitive }?.let {
                        runCatching { it.asLong }.getOrDefault(0L)
                    } ?: 0L
                    val lastReviewedAt = obj.get("lastReviewedAt")?.takeIf { it.isJsonPrimitive }?.let {
                        runCatching { it.asLong }.getOrDefault(0L)
                    } ?: 0L
                    var videoId = obj.firstString("videoId", "video_id")
                    val videoTitle = cleanCell(obj.firstString("videoTitle", "video_title"))
                    var videoTimestampMs = obj.get("videoTimestampMs")?.takeIf { it.isJsonPrimitive }?.let {
                        runCatching { it.asLong }.getOrDefault(0L)
                    } ?: obj.get("video_timestamp_ms")?.takeIf { it.isJsonPrimitive }?.let {
                        runCatching { it.asLong }.getOrDefault(0L)
                    } ?: 0L
                    if (videoId.isBlank()) {
                        val rawJumpUrl = obj.firstString("videoUrl", "video_url", "url")
                        if (rawJumpUrl.isNotBlank()) {
                            val (parsedVid, parsedTs) = parseYouTubeJumpUrl(rawJumpUrl)
                            if (parsedVid.isNotBlank()) videoId = parsedVid
                            if (videoTimestampMs <= 0L && parsedTs > 0L) videoTimestampMs = parsedTs
                        }
                    }
                    val deleted = obj.get("deleted")?.takeIf { it.isJsonPrimitive }?.let {
                        runCatching { it.asBoolean }.getOrDefault(false)
                    } ?: false
                    if (deleted) continue

                    results += VocabEntry(
                        word = word,
                        phonetic = phonetic,
                        meaning = meaning,
                        contextSentence = sentence,
                        contextTranslation = sentenceTrans,
                        tags = tags,
                        mastered = mastered,
                        encounters = encounters,
                        proficiency = if (mastered) 100 else proficiency.coerceIn(0, 100),
                        reviewCount = reviewCount.coerceAtLeast(0),
                        lapseCount = lapseCount.coerceAtLeast(0),
                        easeFactor = if (easeFactor in 1.3f..3.0f) easeFactor else 2.5f,
                        intervalDays = intervalDays.coerceAtLeast(0),
                        nextReviewAt = nextReviewAt.coerceAtLeast(0L),
                        lastReviewedAt = lastReviewedAt.coerceAtLeast(0L),
                        videoId = videoId,
                        videoTitle = videoTitle,
                        videoTimestampMs = videoTimestampMs.coerceAtLeast(0L),
                        addedAt = obj.get("addedAt")?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asLong }.getOrNull() } ?: now,
                        updatedAt = now,
                    )
                }
            }
            ParseReport("JSON 词库 (Polyglot/Relingo/Trancy)", deduplicate(results))
        }.getOrNull()

    private fun parseXmlFormat(xml: String, defaultTag: String): ParseReport? {
        val now = System.currentTimeMillis()
        val results = ArrayList<VocabEntry>()

        // Case A: Youdao / generic <item> blocks (<word>...</word><trans>...</trans><phonetic>...</phonetic>)
        val itemRegex = Regex("<item\\b[^>]*>([\\s\\S]*?)</item>", RegexOption.IGNORE_CASE)
        val itemMatches = itemRegex.findAll(xml).toList()
        if (itemMatches.isNotEmpty()) {
            for (m in itemMatches) {
                val block = m.groupValues[1]
                val word = VocabEntry.normalizeWord(extractXmlTag(block, "word").ifBlank { extractXmlAttr(m.value, "word") })
                if (!isValidEnglishEntry(word)) continue
                val meaning = cleanCell(extractXmlTag(block, "trans").ifBlank { extractXmlTag(block, "exp") })
                val phonetic = cleanCell(extractXmlTag(block, "phonetic").ifBlank { extractXmlTag(block, "phon") })
                val tags = cleanCell(extractXmlTag(block, "tags")).ifBlank { defaultTag.ifBlank { "有道/XML导入" } }
                results += VocabEntry(
                    word = word,
                    phonetic = phonetic,
                    meaning = meaning,
                    tags = tags,
                    addedAt = now,
                    updatedAt = now,
                )
            }
            if (results.isNotEmpty()) {
                return ParseReport("XML 生词本 (有道词典格式)", deduplicate(results))
            }
        }

        // Case B: Eudic XML (<word value="..." exp="..." phon="..."> or <Words><Word>...)
        val wordTagRegex = Regex("<word\\b([^>]*)(?:/>|>([\\s\\S]*?)</word>)", RegexOption.IGNORE_CASE)
        for (m in wordTagRegex.findAll(xml)) {
            val attrs = m.groupValues[1]
            val inner = m.groupValues[2]
            val rawWord = extractXmlAttr(attrs, "value")
                .ifBlank { extractXmlAttr(attrs, "word") }
                .ifBlank { extractXmlTag(inner, "headword") }
                .ifBlank { if ('<' !in inner) inner else "" }
            val word = VocabEntry.normalizeWord(cleanCell(rawWord))
            if (!isValidEnglishEntry(word)) continue
            val meaning = cleanCell(
                extractXmlAttr(attrs, "exp")
                    .ifBlank { extractXmlTag(inner, "exp") }
                    .ifBlank { extractXmlTag(inner, "trans") },
            )
            val phonetic = cleanCell(
                extractXmlAttr(attrs, "phon")
                    .ifBlank { extractXmlTag(inner, "phon") }
                    .ifBlank { extractXmlTag(inner, "phonetic") },
            )
            val sentence = cleanCell(extractXmlAttr(attrs, "note").ifBlank { extractXmlTag(inner, "sentence") })
            results += VocabEntry(
                word = word,
                phonetic = phonetic,
                meaning = meaning,
                contextSentence = sentence,
                tags = defaultTag.ifBlank { "欧路词典导入" },
                addedAt = now,
                updatedAt = now,
            )
        }
        return if (results.isNotEmpty()) {
            ParseReport("XML 生词本 (欧路词典格式)", deduplicate(results))
        } else {
            null
        }
    }

    private fun parseAnkiText(content: String, defaultTag: String): ParseReport {
        var separator = '\t'
        val bodyLines = ArrayList<String>()
        for (line in content.lines()) {
            if (line.startsWith("#")) {
                val lower = line.lowercase()
                if (lower.startsWith("#separator:")) {
                    val spec = lower.removePrefix("#separator:").trim()
                    separator = when (spec) {
                        "comma", "," -> ','
                        "semicolon", ";" -> ';'
                        "pipe", "|" -> '|'
                        else -> '\t'
                    }
                }
                continue
            }
            if (line.isNotBlank()) bodyLines += line
        }
        val parsed = parseDelimited(
            content = bodyLines.joinToString("\n"),
            delimiter = separator,
            formatLabel = "Anki 导出词库",
            defaultTag = defaultTag.ifBlank { "Anki" },
        )
        return parsed
    }

    private fun parseMarkdownTable(lines: List<String>, defaultTag: String): ParseReport {
        val rows = lines
            .filter { it.startsWith("|") && it.endsWith("|") }
            .map { row ->
                row.trim('|').split('|').map { cleanCell(it.replace("**", "").replace("__", "")) }
            }
            .filter { cols -> cols.any { it.isNotBlank() } && !cols.all { it.all { c -> c == '-' || c == ':' || c == ' ' } } }
        return buildEntriesFromRows(rows, "Markdown 表格词表", defaultTag)
    }

    private fun parseDelimited(
        content: String,
        delimiter: Char,
        formatLabel: String,
        defaultTag: String,
    ): ParseReport {
        val rows = parseCsvRows(content, delimiter)
            .map { row -> row.map { cleanCell(it) } }
            .filter { row -> row.any { it.isNotEmpty() } }
        return buildEntriesFromRows(rows, formatLabel, defaultTag)
    }

    private fun buildEntriesFromRows(
        rows: List<List<String>>,
        formatLabel: String,
        defaultTag: String,
    ): ParseReport {
        if (rows.isEmpty()) return ParseReport(formatLabel, emptyList())
        val firstRow = rows.first()
        var wordCol = -1
        var meaningCol = -1
        var phoneticCol = -1
        var sentenceCol = -1
        var sentenceTransCol = -1
        var tagCol = -1
        var proficiencyCol = -1
        var masteredCol = -1
        var encountersCol = -1
        var reviewCountCol = -1
        var intervalDaysCol = -1
        var nextReviewAtCol = -1
        var videoIdCol = -1
        var videoTitleCol = -1
        var videoTsCol = -1
        var videoUrlCol = -1

        val hasHeader = firstRow.any { cell ->
            val lower = cell.lowercase()
            lower in setOf(
                "word", "term", "vocabulary", "front", "english", "spell", "headword", "单词", "词汇", "拼写", "英文",
                "meaning", "translation", "trans", "definition", "back", "chinese", "释义", "词义", "翻译", "解释", "中文",
            )
        }

        if (hasHeader) {
            firstRow.forEachIndexed { index, raw ->
                when (raw.lowercase()) {
                    "word", "term", "vocabulary", "front", "english", "spell", "headword", "单词", "词汇", "拼写", "英文" ->
                        if (wordCol < 0) wordCol = index
                    "meaning", "translation", "trans", "definition", "back", "chinese", "explain", "释义", "词义", "翻译", "解释", "中文" ->
                        if (meaningCol < 0) meaningCol = index
                    "phonetic", "ipa", "pronunciation", "symbol", "音标", "发音" ->
                        if (phoneticCol < 0) phoneticCol = index
                    "example", "sentence", "context", "context_sentence", "例句", "原句", "语境" ->
                        if (sentenceCol < 0) sentenceCol = index
                    "context_translation", "sentence_translation", "例句翻译", "原句翻译" ->
                        if (sentenceTransCol < 0) sentenceTransCol = index
                    "tag", "tags", "group", "book", "标签", "分组", "词书" ->
                        if (tagCol < 0) tagCol = index
                    "proficiency", "熟练度" ->
                        if (proficiencyCol < 0) proficiencyCol = index
                    "mastered", "已掌握" ->
                        if (masteredCol < 0) masteredCol = index
                    "encounters", "count", "出现次数" ->
                        if (encountersCol < 0) encountersCol = index
                    "review_count", "reviews", "复习次数" ->
                        if (reviewCountCol < 0) reviewCountCol = index
                    "interval_days", "interval", "间隔天数" ->
                        if (intervalDaysCol < 0) intervalDaysCol = index
                    "next_review_at", "下次复习" ->
                        if (nextReviewAtCol < 0) nextReviewAtCol = index
                    "video_id", "videoid" ->
                        if (videoIdCol < 0) videoIdCol = index
                    "video_title", "videotitle", "视频标题" ->
                        if (videoTitleCol < 0) videoTitleCol = index
                    "video_timestamp_ms", "timestamp_ms" ->
                        if (videoTsCol < 0) videoTsCol = index
                    "video_url", "url", "原片链接" ->
                        if (videoUrlCol < 0) videoUrlCol = index
                }
            }
        }

        val dataRows = if (hasHeader) rows.drop(1) else rows
        if (dataRows.isEmpty()) return ParseReport(formatLabel, emptyList())

        if (wordCol < 0) {
            // Auto-detect which column contains clean English headwords (e.g. Eudic puts index in col 0, word in col 1!)
            val maxCols = dataRows.take(15).maxOf { it.size }
            wordCol = (0 until maxCols).maxByOrNull { col ->
                dataRows.take(15).count { row ->
                    val v = row.getOrNull(col)?.let { VocabEntry.normalizeWord(it) }.orEmpty()
                    isValidEnglishEntry(v)
                }
            } ?: 0
        }

        val reservedCols = setOf(
            sentenceCol,
            sentenceTransCol,
            tagCol,
            proficiencyCol,
            masteredCol,
            encountersCol,
            reviewCountCol,
            intervalDaysCol,
            nextReviewAtCol,
            videoIdCol,
            videoTitleCol,
            videoTsCol,
            videoUrlCol,
        )
        val now = System.currentTimeMillis()
        val entries = ArrayList<VocabEntry>()
        for (row in dataRows) {
            val rawWordCell = row.getOrNull(wordCol).orEmpty()
            val (extractedWord, inlinePhon, inlineRest) = splitWordCell(rawWordCell)
            val word = VocabEntry.normalizeWord(extractedWord)
            if (!isValidEnglishEntry(word)) continue

            val otherCols = row.mapIndexedNotNull { idx, value ->
                if (idx == wordCol || value.isBlank()) null else idx to value
            }

            var phonetic = if (phoneticCol >= 0) row.getOrNull(phoneticCol).orEmpty() else inlinePhon
            var meaning = if (meaningCol >= 0) row.getOrNull(meaningCol).orEmpty() else inlineRest
            val sentence = if (sentenceCol >= 0) row.getOrNull(sentenceCol).orEmpty() else ""
            val sentenceTrans = if (sentenceTransCol >= 0) row.getOrNull(sentenceTransCol).orEmpty() else ""
            val tag = (if (tagCol >= 0) row.getOrNull(tagCol).orEmpty() else "").ifBlank { defaultTag }
            val masteredRaw = if (masteredCol >= 0) row.getOrNull(masteredCol).orEmpty().trim().lowercase() else ""
            val mastered = masteredRaw in setOf("true", "1", "yes", "是", "已掌握")
            val rawProficiency = if (proficiencyCol >= 0) {
                row.getOrNull(proficiencyCol).orEmpty().trim().removeSuffix("%").toIntOrNull()
            } else {
                null
            }
            val proficiency = if (mastered) 100 else (rawProficiency ?: 0).coerceIn(0, 100)
            val encounters = if (encountersCol >= 0) {
                (row.getOrNull(encountersCol).orEmpty().trim().toIntOrNull() ?: 1).coerceAtLeast(1)
            } else {
                1
            }
            val reviewCount = if (reviewCountCol >= 0) {
                (row.getOrNull(reviewCountCol).orEmpty().trim().toIntOrNull() ?: 0).coerceAtLeast(0)
            } else {
                0
            }
            val intervalDays = if (intervalDaysCol >= 0) {
                (row.getOrNull(intervalDaysCol).orEmpty().trim().toIntOrNull() ?: 0).coerceAtLeast(0)
            } else {
                0
            }
            val nextReviewAt = if (nextReviewAtCol >= 0) {
                (row.getOrNull(nextReviewAtCol).orEmpty().trim().toLongOrNull() ?: 0L).coerceAtLeast(0L)
            } else {
                0L
            }
            var videoId = if (videoIdCol >= 0) row.getOrNull(videoIdCol).orEmpty().trim() else ""
            val videoTitle = if (videoTitleCol >= 0) row.getOrNull(videoTitleCol).orEmpty().trim() else ""
            var videoTimestampMs = if (videoTsCol >= 0) {
                (row.getOrNull(videoTsCol).orEmpty().trim().toLongOrNull() ?: 0L).coerceAtLeast(0L)
            } else {
                0L
            }
            if (videoId.isBlank() && videoUrlCol >= 0) {
                val rawJumpUrl = row.getOrNull(videoUrlCol).orEmpty().trim()
                if (rawJumpUrl.isNotBlank()) {
                    val (parsedVid, parsedTs) = parseYouTubeJumpUrl(rawJumpUrl)
                    if (parsedVid.isNotBlank()) videoId = parsedVid
                    if (videoTimestampMs <= 0L && parsedTs > 0L) videoTimestampMs = parsedTs
                }
            }

            if (phonetic.isBlank() || meaning.isBlank()) {
                for ((idx, cell) in otherCols) {
                    if (idx in reservedCols) continue
                    if (phonetic.isBlank() && looksLikePhonetic(cell)) {
                        phonetic = cell
                    } else if (meaning.isBlank() && !cell.all { it.isDigit() }) {
                        meaning = cell
                    }
                }
            }

            entries += VocabEntry(
                word = word,
                phonetic = phonetic.trim(),
                meaning = meaning.trim(),
                contextSentence = sentence.trim(),
                contextTranslation = sentenceTrans.trim(),
                tags = tag,
                mastered = mastered,
                encounters = encounters,
                proficiency = proficiency,
                reviewCount = reviewCount,
                intervalDays = intervalDays,
                nextReviewAt = nextReviewAt,
                videoId = videoId,
                videoTitle = videoTitle,
                videoTimestampMs = videoTimestampMs,
                addedAt = now,
                updatedAt = now,
            )
        }

        return ParseReport(formatLabel, deduplicate(entries))
    }

    private fun parseFlexibleLines(lines: List<String>, defaultTag: String): ParseReport? {
        val now = System.currentTimeMillis()
        val entries = ArrayList<VocabEntry>()

        // Check comma/semicolon-separated pure word list on few lines: "apple, resilient, ubiquitous, paradigm"
        if (lines.size <= 5 && lines.all { line ->
                val parts = line.split(',', '，', ';', '；').map { it.trim() }.filter { it.isNotEmpty() }
                parts.size >= 2 && parts.all { isValidEnglishEntry(VocabEntry.normalizeWord(it)) }
            }
        ) {
            for (line in lines) {
                for (part in line.split(',', '，', ';', '；')) {
                    val w = VocabEntry.normalizeWord(part)
                    if (isValidEnglishEntry(w)) {
                        entries += VocabEntry(word = w, tags = defaultTag, addedAt = now, updatedAt = now)
                    }
                }
            }
            return ParseReport("分隔符单词列表", deduplicate(entries))
        }

        var nonMatchingLongSentences = 0
        for (rawLine in lines) {
            val cleanedLine = cleanCell(rawLine.replace(LEADING_BULLET_REGEX, "").replace("**", ""))
            if (cleanedLine.isEmpty() || cleanedLine.startsWith("#") || cleanedLine.startsWith("//")) continue

            // Pattern A: Pure single word or 2-word phrase on its own line
            if (isValidEnglishEntry(VocabEntry.normalizeWord(cleanedLine)) && cleanedLine.count { it == ' ' } <= 2) {
                entries += VocabEntry(
                    word = VocabEntry.normalizeWord(cleanedLine),
                    tags = defaultTag,
                    addedAt = now,
                    updatedAt = now,
                )
                continue
            }

            // Pattern B: "word /phonetic/ meaning" or "word - meaning" or "word : meaning" or "word 中文释义"
            val parsedLine = parseWordAndMeaningLine(cleanedLine, defaultTag, now)
            if (parsedLine != null) {
                entries += parsedLine
            } else if (cleanedLine.count { it == ' ' } >= 5) {
                nonMatchingLongSentences++
            }
        }

        if (nonMatchingLongSentences > entries.size && nonMatchingLongSentences >= 2) {
            return null // Looks like an English article/paragraph rather than a structured vocab list
        }
        if (entries.isEmpty()) return null
        val hasMeanings = entries.any { it.meaning.isNotBlank() }
        val label = if (hasMeanings) "文本对照词表 (单词 + 释义)" else "纯单词列表"
        return ParseReport(label, deduplicate(entries))
    }

    private fun parseWordAndMeaningLine(line: String, defaultTag: String, now: Long): VocabEntry? {
        // Explicit separators: " - ", " — ", " : ", " ：", " = "
        val sepRegex = Regex("^([A-Za-z][A-Za-z0-9' -]{0,38}?)\\s*(?:[-–—:=：｜|]|\\s{2,})\\s*(.+)$")
        sepRegex.matchEntire(line)?.let { m ->
            val rawLeft = m.groupValues[1].trim()
            var rest = m.groupValues[2].trim()
            var phonetic = ""
            PHONETIC_INLINE_REGEX.find(rest)?.let { pm ->
                if (pm.range.first <= 2) {
                    phonetic = pm.value
                    rest = rest.removeRange(pm.range).trim()
                }
            }
            val word = VocabEntry.normalizeWord(rawLeft)
            if (isValidEnglishEntry(word)) {
                return VocabEntry(
                    word = word,
                    phonetic = phonetic,
                    meaning = rest,
                    tags = defaultTag,
                    addedAt = now,
                    updatedAt = now,
                )
            }
        }

        // Phonetic in middle: "resilient /rɪˈzɪliənt/ adj. 有韧性的"
        PHONETIC_INLINE_REGEX.find(line)?.let { pm ->
            val left = VocabEntry.normalizeWord(line.substring(0, pm.range.first))
            val right = line.substring(pm.range.last + 1).trim()
            if (isValidEnglishEntry(left) && left.count { it == ' ' } <= 2) {
                return VocabEntry(
                    word = left,
                    phonetic = pm.value,
                    meaning = right,
                    tags = defaultTag,
                    addedAt = now,
                    updatedAt = now,
                )
            }
        }

        // English word followed by POS or Chinese characters: "ubiquitous adj. 无处不在的" or "ubiquitous 无处不在"
        val posOrCjkRegex = Regex("^([A-Za-z][A-Za-z'-]{1,35})\\s+((?:(?:n|v|vt|vi|adj|adv|prep|conj)\\.\\s*)?.*[\\u4e00-\\u9fff].*)$")
        posOrCjkRegex.matchEntire(line)?.let { m ->
            val word = VocabEntry.normalizeWord(m.groupValues[1])
            val meaning = m.groupValues[2].trim()
            if (isValidEnglishEntry(word)) {
                return VocabEntry(
                    word = word,
                    meaning = meaning,
                    tags = defaultTag,
                    addedAt = now,
                    updatedAt = now,
                )
            }
        }

        return null
    }

    private fun extractVocabFromFreeText(text: String, defaultTag: String): List<VocabEntry> {
        val now = System.currentTimeMillis()
        val seen = LinkedHashSet<String>()
        val results = ArrayList<VocabEntry>()
        for (match in WORD_TOKEN_REGEX.findAll(text)) {
            val lemma = EnglishLemmatizer.primaryLemma(match.value)
            if (lemma.length < 4) continue
            if (lemma in BuiltInLexicon.stopWords) continue
            if (!seen.add(lemma)) continue
            results += VocabEntry(
                word = lemma,
                tags = defaultTag.ifBlank { "文本提词" },
                addedAt = now,
                updatedAt = now,
            )
        }
        return results
    }

    private fun splitWordCell(raw: String): Triple<String, String, String> {
        var text = raw.trim()
        var phonetic = ""
        PHONETIC_INLINE_REGEX.find(text)?.let { pm ->
            phonetic = pm.value
            val before = text.substring(0, pm.range.first).trim()
            val after = text.substring(pm.range.last + 1).trim()
            if (before.isNotBlank()) {
                return Triple(before, phonetic, after)
            }
        }
        if ('\n' in text) {
            val firstLine = text.substringBefore('\n').trim()
            val rest = text.substringAfter('\n').trim()
            return Triple(firstLine, phonetic, rest)
        }
        return Triple(text, phonetic, "")
    }

    private fun looksLikePhonetic(cell: String): Boolean {
        val t = cell.trim()
        return (t.startsWith("/") && t.endsWith("/") && t.length <= 40) ||
            (t.startsWith("[") && t.endsWith("]") && t.length <= 40 && t.none { it in '\u4e00'..'\u9fff' })
    }

    private fun looksLikeStructuredCsv(lines: List<String>): Boolean {
        if (lines.isEmpty()) return false
        val sample = lines.take(10)
        val withCommas = sample.count { ',' in it }
        if (withCommas < maxOf(1, sample.size * 2 / 3)) return false
        // Distinguish "word, meaning" CSV from "word1, word2, word3, word4" list:
        return sample.any { line ->
            line.any { it in '\u4e00'..'\u9fff' } || '"' in line ||
                line.lowercase().startsWith("word,") || line.lowercase().startsWith("单词,")
        }
    }

    private fun parseCsvRows(text: String, delimiter: Char): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var currentRow = ArrayList<String>()
        val currentField = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < text.length && text[i + 1] == '"') {
                        currentField.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == delimiter && !inQuotes -> {
                    currentRow.add(currentField.toString())
                    currentField.setLength(0)
                }
                (ch == '\n' || ch == '\r') && !inQuotes -> {
                    if (ch == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    currentRow.add(currentField.toString())
                    currentField.setLength(0)
                    rows.add(currentRow)
                    currentRow = ArrayList()
                }
                else -> currentField.append(ch)
            }
            i++
        }
        if (currentField.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(currentField.toString())
            rows.add(currentRow)
        }
        return rows
    }

    private fun extractXmlTag(xmlBlock: String, tagName: String): String {
        val regex = Regex("<$tagName\\b[^>]*>([\\s\\S]*?)</$tagName>", RegexOption.IGNORE_CASE)
        val raw = regex.find(xmlBlock)?.groupValues?.get(1) ?: return ""
        return raw.replace(Regex("<!\\[CDATA\\[([\\s\\S]*?)]]>"), "$1").trim()
    }

    private fun extractXmlAttr(tagText: String, attrName: String): String {
        val regex = Regex("\\b$attrName\\s*=\\s*[\"']([^\"']*)[\"']", RegexOption.IGNORE_CASE)
        return regex.find(tagText)?.groupValues?.get(1).orEmpty()
    }

    private fun cleanCell(raw: String): String {
        if (raw.isBlank()) return ""
        return raw
            .replace(ANKI_SOUND_REGEX, "")
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "；")
            .replace(Regex("</?(?:div|p|li)>", RegexOption.IGNORE_CASE), " ")
            .replace(HTML_TAG_REGEX, "")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun JsonObject.firstString(vararg keys: String): String {
        for (key in keys) {
            val el: JsonElement = get(key) ?: continue
            if (el.isJsonNull) continue
            if (el.isJsonPrimitive) {
                val str = el.asString.trim()
                if (str.isNotBlank()) return str
            } else if (el.isJsonArray && el.asJsonArray.size() > 0) {
                val joined = el.asJsonArray
                    .mapNotNull { if (it.isJsonPrimitive) it.asString.trim() else null }
                    .filter { it.isNotEmpty() }
                    .joinToString("；")
                if (joined.isNotBlank()) return joined
            }
        }
        return ""
    }

    private fun isValidEnglishEntry(word: String): Boolean {
        if (word.length < 2 || word.length > 45) return false
        if (!ENGLISH_HEADWORD_REGEX.matches(word)) return false
        return word.any { it in 'a'..'z' || it in 'A'..'Z' }
    }

    private fun deduplicate(list: List<VocabEntry>): List<VocabEntry> {
        val map = LinkedHashMap<String, VocabEntry>()
        for (item in list) {
            val k = item.normalizedKey()
            val prev = map[k]
            if (prev == null) {
                map[k] = item
            } else {
                map[k] = prev.copy(
                    phonetic = prev.phonetic.ifBlank { item.phonetic },
                    meaning = prev.meaning.ifBlank { item.meaning },
                    contextSentence = prev.contextSentence.ifBlank { item.contextSentence },
                    tags = prev.tags.ifBlank { item.tags },
                )
            }
        }
        return map.values.toList()
    }

    fun exportAsCsv(entries: List<VocabEntry>): String {
        fun esc(v: String): String =
            if (',' in v || '"' in v || '\n' in v) "\"${v.replace("\"", "\"\"")}\"" else v

        val sb = StringBuilder()
        sb.appendLine("word,phonetic,meaning,context_sentence,context_translation,tags,proficiency,mastered,encounters,review_count,interval_days,next_review_at,video_id,video_title,video_timestamp_ms,video_url")
        for (e in entries) {
            sb.append(esc(e.word)).append(',')
                .append(esc(e.phonetic)).append(',')
                .append(esc(e.meaning)).append(',')
                .append(esc(e.contextSentence)).append(',')
                .append(esc(e.contextTranslation)).append(',')
                .append(esc(e.tags)).append(',')
                .append(e.effectiveProficiency()).append(',')
                .append(e.mastered).append(',')
                .append(e.encounters).append(',')
                .append(e.reviewCount).append(',')
                .append(e.intervalDays).append(',')
                .append(e.nextReviewAt).append(',')
                .append(esc(e.videoId)).append(',')
                .append(esc(e.videoTitle)).append(',')
                .append(e.videoTimestampMs).append(',')
                .append(esc(e.videoJumpUrl())).appendLine()
        }
        return sb.toString()
    }

    fun exportAsAnkiTsv(entries: List<VocabEntry>): String {
        val sb = StringBuilder()
        sb.appendLine("#separator:tab")
        sb.appendLine("#html:false")
        for (e in entries) {
            val clean = { s: String -> s.replace('\t', ' ').replace('\n', ' ') }
            val extraTag = buildString {
                if (e.tags.isNotBlank()) append(clean(e.tags))
                if (e.mastered) {
                    if (isNotEmpty()) append(", ")
                    append("已掌握")
                } else if (e.effectiveProficiency() > 0) {
                    if (isNotEmpty()) append(", ")
                    append("熟练度${e.effectiveProficiency()}%")
                }
            }
            sb.append(clean(e.word)).append('\t')
                .append(clean(e.phonetic)).append('\t')
                .append(clean(e.meaning)).append('\t')
                .append(clean(e.contextSentence)).append('\t')
                .append(extraTag).appendLine()
        }
        return sb.toString()
    }

    fun exportAsJson(entries: List<VocabEntry>): String =
        GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(entries)

    /**
     * Parses YouTube video ID and optional timestamp (`&t=222s`, `&t=3m42s`, `&start=90`) from a URL.
     */
    internal fun parseYouTubeJumpUrl(rawUrl: String): Pair<String, Long> {
        val url = rawUrl.trim()
        if (url.isEmpty()) return "" to 0L
        val vid = YT_URL_ID_REGEX.find(url)?.groupValues?.getOrNull(1).orEmpty()
        if (vid.isEmpty()) return "" to 0L
        val tm = YT_URL_TIME_REGEX.find(url)
        val totalSec = if (tm != null) {
            val h = tm.groupValues[1].toLongOrNull() ?: 0L
            val m = tm.groupValues[2].toLongOrNull() ?: 0L
            val s = tm.groupValues[3].toLongOrNull() ?: 0L
            h * 3600L + m * 60L + s
        } else {
            0L
        }
        return vid to (totalSec * 1000L).coerceAtLeast(0L)
    }

    /**
     * Extracts optional `wordStats` and `vocabTestHistory` sections from a PolySub full study archive JSON.
     */
    internal fun extractStudyArchiveExtras(rawContent: String): ArchiveExtrasPayload? {
        val trimmed = rawContent.removePrefix("\uFEFF").trim()
        if (!trimmed.startsWith("{")) return null
        return runCatching {
            val obj = JsonParser.parseString(trimmed).takeIf { it.isJsonObject }?.asJsonObject ?: return null
            val ws = obj.get("wordStats")?.takeIf { it.isJsonObject }?.toString()
            val th = obj.get("vocabTestHistory")?.takeIf { it.isJsonArray }?.toString()
            if (ws == null && th == null) null else ArchiveExtrasPayload(ws, th)
        }.getOrNull()
    }

    /**
     * Restores `wordStats` (YouTube word counts + TV show packs) and `vocabTestHistory` if [rawContent]
     * is a PolySub full study archive (`polysub_full_archive.json`).
     */
    fun restoreStudyArchiveExtrasIfPresent(rawContent: String): ArchiveRestoreSummary {
        if (!icu.nullptr.polyglot.core.PolyglotRuntime.isReady()) return ArchiveRestoreSummary()
        val extras = extractStudyArchiveExtras(rawContent) ?: return ArchiveRestoreSummary()
        val (ytWords, tvShows) = if (!extras.wordStatsJson.isNullOrBlank()) {
            icu.nullptr.polyglot.core.PolyglotRuntime.wordStats.importAndMergeFullJson(extras.wordStatsJson)
        } else {
            0 to 0
        }
        val historyAdded = if (!extras.vocabTestHistoryJson.isNullOrBlank()) {
            VocabTestEngine.importAndMergeHistoryJson(extras.vocabTestHistoryJson)
        } else {
            0
        }
        return ArchiveRestoreSummary(
            mergedYoutubeWords = ytWords,
            mergedTvShows = tvShows,
            mergedTestHistory = historyAdded,
        )
    }
}
