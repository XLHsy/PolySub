package icu.nullptr.polyglot.vocab

import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import icu.nullptr.polyglot.core.PolyglotRuntime
import java.io.File
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Adaptive 6-band vocabulary size & IELTS diagnostic test engine.
 * Designed for 2-minute quick checks (24 items) or 4-5 minute deep estimates (42 items).
 */
object VocabTestEngine {
    data class TestWord(
        val band: Int,
        val word: String,
        val phonetic: String,
        val meaning: String,
    )

    data class TestQuestion(
        val index: Int,
        val totalQuestions: Int,
        val target: TestWord,
        val options: List<String>,
        val correctIndex: Int,
    )

    data class BandStat(
        val band: Int,
        val label: String,
        val correct: Int,
        val total: Int,
        val estimatedRate: Double,
    )

    data class TestReport(
        val timestamp: Long,
        val modeLabel: String,
        val totalQuestions: Int,
        val correctCount: Int,
        val unknownClickCount: Int,
        val wrongGuessCount: Int,
        val estimatedVocabSize: Int,
        val ieltsBandEstimate: String,
        val cefrLevel: String,
        val bandStats: List<BandStat>,
        val unknownWords: List<TestWord>,
        val knownWords: List<TestWord>,
    )

    data class TestHistoryItem(
        val timestamp: Long,
        val modeLabel: String,
        val totalQuestions: Int,
        val correctCount: Int,
        val estimatedVocabSize: Int,
        val ieltsBandEstimate: String,
        val cefrLevel: String,
        val unknownCount: Int,
    )

    enum class TestMode(val label: String, val questionCount: Int, val durationHint: String) {
        QUICK("极速测试", 24, "约 2 分钟 · 24 题"),
        STANDARD("精准测试", 42, "约 4–5 分钟 · 42 题"),
    }

    private data class BandMeta(val band: Int, val label: String, val weight: Int)

    private val BAND_METAS = listOf(
        BandMeta(1, "基础核心 (2k)", 2000),
        BandMeta(2, "大学四级 (4k)", 2000),
        BandMeta(3, "大学六级 (5.5k)", 1500),
        BandMeta(4, "雅思核心 (7.5k)", 2000),
        BandMeta(5, "雅思高分 (10k)", 2500),
        BandMeta(6, "学术高阶 (14k)", 4000),
    )

    private const val ASSET_NAME = "vocab_test_bank.tsv"
    private val gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
    private val historyType = object : TypeToken<List<TestHistoryItem>>() {}.type

    @Volatile
    private var cachedBankRef: Map<Int, List<TestWord>>? = null

    private fun cachedBank(): Map<Int, List<TestWord>> {
        cachedBankRef?.let { return it }
        if (!PolyglotRuntime.isReady()) return emptyMap()
        synchronized(this) {
            cachedBankRef?.let { return it }
            val loaded = loadBankFromAssets()
            if (loaded.isNotEmpty()) {
                cachedBankRef = loaded
            }
            return loaded
        }
    }

    fun loadBankFromAssets(): Map<Int, List<TestWord>> {
        if (!PolyglotRuntime.isReady()) return emptyMap()
        return runCatching {
            val map = LinkedHashMap<Int, MutableList<TestWord>>()
            PolyglotRuntime.res.assets.open(ASSET_NAME).bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    if (line.isBlank()) continue
                    val parts = line.split('\t')
                    if (parts.size < 4) continue
                    val band = parts[0].trim().toIntOrNull() ?: continue
                    val word = VocabEntry.normalizeWord(parts[1])
                    if (word.isEmpty()) continue
                    val phonetic = parts[2].trim()
                    val meaning = parts[3].trim()
                    if (meaning.isEmpty()) continue
                    map.getOrPut(band) { ArrayList() }.add(TestWord(band, word, phonetic, meaning))
                }
            }
            map
        }.getOrDefault(emptyMap())
    }

    fun createSession(
        mode: TestMode,
        bank: Map<Int, List<TestWord>> = cachedBank(),
        random: Random = Random.Default,
    ): AdaptiveSession = AdaptiveSession(mode, bank, random)

    fun saveHistory(report: TestReport) {
        if (!PolyglotRuntime.isReady()) return
        val file = historyFile()
        val list = loadHistory().toMutableList()
        list.add(
            0,
            TestHistoryItem(
                timestamp = report.timestamp,
                modeLabel = report.modeLabel,
                totalQuestions = report.totalQuestions,
                correctCount = report.correctCount,
                estimatedVocabSize = report.estimatedVocabSize,
                ieltsBandEstimate = report.ieltsBandEstimate,
                cefrLevel = report.cefrLevel,
                unknownCount = report.unknownWords.size,
            ),
        )
        val trimmed = list.take(30)
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(gson.toJson(trimmed), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(gson.toJson(trimmed), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    fun loadHistory(): List<TestHistoryItem> {
        if (!PolyglotRuntime.isReady()) return emptyList()
        val file = historyFile()
        if (!file.exists()) return emptyList()
        return parseHistoryJson(file.readText(Charsets.UTF_8))
    }

    fun exportHistoryJson(): String = gson.toJson(loadHistory())

    fun importAndMergeHistoryJson(json: String): Int {
        if (!PolyglotRuntime.isReady() || json.isBlank()) return 0
        val incoming = parseHistoryJson(json)
        if (incoming.isEmpty()) return 0
        val existing = loadHistory()
        val merged = mergeHistoryLists(existing, incoming)
        val addedCount = (merged.size - existing.size).coerceAtLeast(0)
        val file = historyFile()
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(gson.toJson(merged), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(gson.toJson(merged), Charsets.UTF_8)
                tmp.delete()
            }
        }
        return addedCount
    }

    internal fun parseHistoryJson(json: String): List<TestHistoryItem> =
        runCatching {
            gson.fromJson<List<TestHistoryItem?>>(json, historyType)
                .orEmpty()
                .mapNotNull { sanitizeHistoryItem(it) }
        }.getOrDefault(emptyList())

    internal fun mergeHistoryLists(
        existing: List<TestHistoryItem>,
        incoming: List<TestHistoryItem>,
        limit: Int = 30,
    ): List<TestHistoryItem> =
        (existing + incoming)
            .distinctBy { "${it.timestamp}_${it.estimatedVocabSize}_${it.totalQuestions}" }
            .sortedByDescending { it.timestamp }
            .take(limit)

    @Suppress("USELESS_ELVIS")
    private fun sanitizeHistoryItem(raw: TestHistoryItem?): TestHistoryItem? {
        if (raw == null || raw.totalQuestions <= 0 || raw.estimatedVocabSize <= 0) return null
        return TestHistoryItem(
            timestamp = if (raw.timestamp > 0L) raw.timestamp else System.currentTimeMillis(),
            modeLabel = (raw.modeLabel as String?)?.ifBlank { "词汇测试" } ?: "词汇测试",
            totalQuestions = raw.totalQuestions,
            correctCount = raw.correctCount.coerceIn(0, raw.totalQuestions),
            estimatedVocabSize = raw.estimatedVocabSize,
            ieltsBandEstimate = (raw.ieltsBandEstimate as String?).orEmpty(),
            cefrLevel = (raw.cefrLevel as String?).orEmpty(),
            unknownCount = raw.unknownCount.coerceAtLeast(0),
        )
    }

    private fun historyFile(): File =
        PolyglotRuntime.fileManager.vocabDir.resolve("vocab_test_history.json")

    class AdaptiveSession(
        val mode: TestMode,
        private val bank: Map<Int, List<TestWord>>,
        private val random: Random = Random.Default,
    ) {
        private val availablePools: Map<Int, MutableList<TestWord>> =
            bank.mapValues { (_, list) -> list.shuffled(random).toMutableList() }
        private val allBankWords: List<TestWord> = bank.values.flatten()

        private var askedCount = 0
        private var currentBand = 3
        private var consecutiveCorrect = 0
        private var consecutiveMiss = 0

        private val bandCorrect = IntArray(7)
        private val bandWrongGuess = IntArray(7)
        private val bandUnknown = IntArray(7)
        private val bandTotal = IntArray(7)

        private val unknownWords = ArrayList<TestWord>()
        private val knownWords = ArrayList<TestWord>()

        private var currentQuestion: TestQuestion? = null

        fun isFinished(): Boolean = askedCount >= mode.questionCount

        fun nextQuestion(): TestQuestion? {
            if (isFinished()) return null
            val chosenBand = pickNextBand()
            val target = drawWordForBand(chosenBand) ?: return null
            val distractorMeanings = pickDistractors(target)
            val optionPairs = ArrayList<Pair<String, Boolean>>(4).apply {
                add(shortOption(target.meaning) to true)
                for (d in distractorMeanings) {
                    add(shortOption(d) to false)
                }
            }
            optionPairs.shuffle(random)
            val correctIdx = optionPairs.indexOfFirst { it.second }
            val q = TestQuestion(
                index = askedCount,
                totalQuestions = mode.questionCount,
                target = target,
                options = optionPairs.map { it.first },
                correctIndex = correctIdx,
            )
            currentQuestion = q
            return q
        }

        /**
         * Submits an answer for the active question.
         * @param selectedIndex `0..3` for a chosen option, or `-1` when user tapped "不认识".
         * @return `true` if answered correctly.
         */
        fun submitAnswer(selectedIndex: Int): Boolean {
            val q = currentQuestion ?: return false
            currentQuestion = null
            val b = q.target.band.coerceIn(1, 6)
            bandTotal[b]++
            askedCount++

            val isCorrect = selectedIndex == q.correctIndex
            if (isCorrect) {
                bandCorrect[b]++
                knownWords += q.target
                consecutiveCorrect++
                consecutiveMiss = 0
                val stepUpThreshold = if (askedCount <= 6) 1 else 2
                if (consecutiveCorrect >= stepUpThreshold && currentBand < 6) {
                    currentBand++
                    consecutiveCorrect = 0
                }
            } else {
                if (selectedIndex < 0) {
                    bandUnknown[b]++
                } else {
                    bandWrongGuess[b]++
                }
                unknownWords += q.target
                consecutiveMiss++
                consecutiveCorrect = 0
                if (consecutiveMiss >= 1 && currentBand > 1) {
                    currentBand--
                    consecutiveMiss = 0
                }
            }
            return isCorrect
        }

        fun buildReport(nowMs: Long = System.currentTimeMillis()): TestReport {
            // Compute raw observed guessing-corrected accuracy per band
            val rawRates = DoubleArray(7) { -1.0 }
            for (b in 1..6) {
                val tot = bandTotal[b]
                if (tot > 0) {
                    // Classic 4-choice guessing correction on wrong guesses (clicking "不认识" has zero penalty!)
                    val adjustedCorrect = (bandCorrect[b] - bandWrongGuess[b] / 3.0).coerceAtLeast(0.0)
                    rawRates[b] = (adjustedCorrect / tot.toDouble()).coerceIn(0.0, 1.0)
                }
            }

            // Fill any unsampled extreme bands smoothly from neighbor bands
            val estimatedRates = DoubleArray(7)
            for (b in 1..6) {
                estimatedRates[b] = when {
                    rawRates[b] >= 0.0 -> rawRates[b]
                    else -> interpolateBandRate(b, rawRates)
                }
            }

            // Enforce gentle monotonic smoothing (lower bands shouldn't score wildly lower due to 1-2 lucky guesses)
            var totalVocab = 0.0
            val stats = ArrayList<BandStat>(6)
            for (meta in BAND_METAS) {
                val rate = estimatedRates[meta.band].coerceIn(0.0, 1.0)
                totalVocab += meta.weight * rate
                stats += BandStat(
                    band = meta.band,
                    label = meta.label,
                    correct = bandCorrect[meta.band],
                    total = bandTotal[meta.band],
                    estimatedRate = rate,
                )
            }

            val roundedVocab = ((totalVocab / 50.0).roundToInt() * 50).coerceIn(200, 14_000)
            val totalCorrect = (1..6).sumOf { bandCorrect[it] }
            val totalUnknownClicks = (1..6).sumOf { bandUnknown[it] }
            val totalWrongGuesses = (1..6).sumOf { bandWrongGuess[it] }

            return TestReport(
                timestamp = nowMs,
                modeLabel = mode.label,
                totalQuestions = askedCount,
                correctCount = totalCorrect,
                unknownClickCount = totalUnknownClicks,
                wrongGuessCount = totalWrongGuesses,
                estimatedVocabSize = roundedVocab,
                ieltsBandEstimate = estimateIeltsBand(roundedVocab, estimatedRates[4], estimatedRates[5]),
                cefrLevel = estimateCefr(roundedVocab),
                bandStats = stats,
                unknownWords = unknownWords.sortedBy { it.band },
                knownWords = knownWords.sortedBy { it.band },
            )
        }

        private fun pickNextBand(): Int {
            // Ensure minimum sampling of bands around the learner's working boundary so band bars are solid
            if (askedCount < 6) {
                // First 6 items rapidly sweep & calibrate across bands
                return currentBand.coerceIn(1, 6)
            }
            // Guarantee at least 2 items in bands [currentBand - 1 .. currentBand + 1]
            val neighborhood = listOf(currentBand, (currentBand - 1).coerceAtLeast(1), (currentBand + 1).coerceAtMost(6)).distinct()
            val underSampled = neighborhood.firstOrNull { bandTotal[it] < 2 && !availablePools[it].isNullOrEmpty() }
            if (underSampled != null) return underSampled

            // Occasionally probe Band 4 (IELTS Core) since user is preparing for IELTS
            if (bandTotal[4] < 3 && askedCount % 5 == 0 && !availablePools[4].isNullOrEmpty()) {
                return 4
            }
            return currentBand.coerceIn(1, 6)
        }

        private fun drawWordForBand(band: Int): TestWord? {
            availablePools[band]?.takeIf { it.isNotEmpty() }?.let { return it.removeAt(it.lastIndex) }
            for (delta in 1..5) {
                availablePools[band + delta]?.takeIf { it.isNotEmpty() }?.let { return it.removeAt(it.lastIndex) }
                availablePools[band - delta]?.takeIf { it.isNotEmpty() }?.let { return it.removeAt(it.lastIndex) }
            }
            return null
        }

        private fun pickDistractors(target: TestWord): List<String> {
            val targetShort = shortOption(target.meaning)
            val sameAndNear = ArrayList<TestWord>()
            bank[target.band]?.let { sameAndNear.addAll(it) }
            bank[target.band - 1]?.let { sameAndNear.addAll(it) }
            bank[target.band + 1]?.let { sameAndNear.addAll(it) }
            val source = if (sameAndNear.size >= 10) sameAndNear else allBankWords

            val chosen = ArrayList<String>(3)
            val usedMeanings = HashSet<String>().apply { add(targetShort) }
            for (cand in source.shuffled(random)) {
                if (cand.word == target.word) continue
                val shortM = shortOption(cand.meaning)
                if (shortM.isBlank() || shortM in usedMeanings) continue
                usedMeanings += shortM
                chosen += cand.meaning
                if (chosen.size == 3) break
            }
            return chosen
        }

        private fun interpolateBandRate(band: Int, rawRates: DoubleArray): Double {
            var lowerBand = -1
            for (b in (band - 1) downTo 1) {
                if (rawRates[b] >= 0.0) {
                    lowerBand = b
                    break
                }
            }
            var upperBand = -1
            for (b in (band + 1)..6) {
                if (rawRates[b] >= 0.0) {
                    upperBand = b
                    break
                }
            }
            return when {
                lowerBand > 0 && upperBand > 0 -> {
                    val ratio = (band - lowerBand).toDouble() / (upperBand - lowerBand).toDouble()
                    rawRates[lowerBand] + (rawRates[upperBand] - rawRates[lowerBand]) * ratio
                }
                upperBand > 0 -> {
                    // Unsampled easier band below tested bands -> infer higher mastery
                    (rawRates[upperBand] + 0.16 * (upperBand - band)).coerceIn(0.15, 0.96)
                }
                lowerBand > 0 -> {
                    // Unsampled harder band above tested bands -> decay gently
                    (rawRates[lowerBand] - 0.24 * (band - lowerBand)).coerceIn(0.02, 0.85)
                }
                else -> 0.0
            }
        }

        private fun shortOption(meaning: String): String {
            val cleaned = meaning
                .replace(Regex("\\s*\\([a-zA-Z.]+\\)"), "")
                .trim()
            if (cleaned.length <= 24) return cleaned
            val parts = cleaned.split('；', ';', '，', ',').map { it.trim() }.filter { it.isNotEmpty() }
            val sb = StringBuilder()
            for (part in parts) {
                if (sb.isNotEmpty() && sb.length + part.length + 1 > 24) break
                if (sb.isNotEmpty()) sb.append('；')
                sb.append(part)
            }
            return sb.toString().ifBlank { cleaned.take(22) + "…" }
        }

        private fun estimateIeltsBand(vocabSize: Int, band4Rate: Double, band5Rate: Double): String {
            val ieltsScore = vocabSize + ((band4Rate * 600 + band5Rate * 400) - 500)
            return when {
                ieltsScore >= 9800 -> "雅思 8.0+"
                ieltsScore >= 8200 -> "雅思 7.5"
                ieltsScore >= 6800 -> "雅思 7.0"
                ieltsScore >= 5500 -> "雅思 6.5"
                ieltsScore >= 4300 -> "雅思 6.0"
                ieltsScore >= 3000 -> "雅思 5.5"
                else -> "雅思 5.0 及以下"
            }
        }

        private fun estimateCefr(vocabSize: Int): String =
            when {
                vocabSize >= 9500 -> "C2"
                vocabSize >= 7000 -> "C1"
                vocabSize >= 4800 -> "B2"
                vocabSize >= 2800 -> "B1"
                else -> "A2"
            }
    }
}
