package icu.nullptr.polyglot.vocab

import icu.nullptr.polyglot.core.PolyglotRuntime

/**
 * Curated IELTS Band 7–8.5 Academic Writing & Speaking synonym upgrade bank.
 * Lazily reads `assets/ielts_synonyms.tsv` via [PolyglotRuntime.res], so it works inside
 * both the YouTube WordCardDialog and the PolySub Manager App with zero network latency.
 */
object IeltsSynonymBank {
    data class UpgradeItem(
        val word: String,
        val meaning: String,
        val bandTag: String,
    )

    data class UpgradeGroup(
        val baseWord: String,
        val category: String,
        val upgrades: List<UpgradeItem>,
    )

    internal data class BankIndex(
        val forward: Map<String, UpgradeGroup>,
        val reverse: Map<String, List<String>>,
    )

    private const val ASSET_NAME = "ielts_synonyms.tsv"

    @Volatile
    private var cachedIndex: BankIndex? = null

    private fun index(): BankIndex {
        cachedIndex?.let { return it }
        if (!PolyglotRuntime.isReady()) return BankIndex(emptyMap(), emptyMap())
        synchronized(this) {
            cachedIndex?.let { return it }
            val loaded = runCatching {
                PolyglotRuntime.res.assets.open(ASSET_NAME)
                    .bufferedReader(Charsets.UTF_8)
                    .use { parseTsv(it.readText()) }
            }.getOrDefault(BankIndex(emptyMap(), emptyMap()))
            if (loaded.forward.isNotEmpty()) {
                cachedIndex = loaded
            }
            return loaded
        }
    }

    fun lookupUpgrades(rawWord: String): UpgradeGroup? {
        val idx = index().forward
        if (idx.isEmpty()) return null
        return lookupInMap(rawWord, idx)
    }

    /**
     * Reverse check: if the user taps a word that is already an IELTS Band 7+ upgrade
     * (e.g. "pivotal", "mitigate"), returns the common Band 5–6 words it upgrades.
     */
    fun lookupUpgradedFrom(rawWord: String): List<String> {
        val rev = index().reverse
        if (rev.isEmpty()) return emptyList()
        for (cand in EnglishLemmatizer.candidates(rawWord)) {
            rev[cand]?.let { return it }
        }
        return emptyList()
    }

    internal fun parseTsv(rawText: String): BankIndex {
        val forward = LinkedHashMap<String, UpgradeGroup>(200)
        val reverse = LinkedHashMap<String, MutableList<String>>(400)
        for (rawLine in rawText.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val cols = line.split('\t')
            if (cols.size < 3) continue
            val base = VocabEntry.normalizeWord(cols[0])
            if (base.isEmpty()) continue
            val category = cols[1].trim().ifBlank { "写作/口语" }
            val parts = cols[2].split('|')
            val items = ArrayList<UpgradeItem>(4)
            var i = 0
            while (i + 2 < parts.size) {
                val w = VocabEntry.normalizeWord(parts[i])
                val meaning = parts[i + 1].trim()
                val band = parts[i + 2].trim()
                if (w.isNotEmpty() && meaning.isNotEmpty()) {
                    items += UpgradeItem(word = w, meaning = meaning, bandTag = band.ifBlank { "Band 7.5" })
                    val list = reverse.getOrPut(w) { ArrayList(2) }
                    if (base !in list) list += base
                }
                i += 3
            }
            if (items.isNotEmpty()) {
                forward[base] = UpgradeGroup(baseWord = base, category = category, upgrades = items)
            }
        }
        return BankIndex(forward = forward, reverse = reverse)
    }

    internal fun lookupInMap(rawWord: String, map: Map<String, UpgradeGroup>): UpgradeGroup? {
        for (cand in EnglishLemmatizer.candidates(rawWord)) {
            map[cand]?.let { return it }
        }
        return null
    }
}
