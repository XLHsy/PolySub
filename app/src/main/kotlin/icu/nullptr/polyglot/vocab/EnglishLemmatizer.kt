package icu.nullptr.polyglot.vocab

object EnglishLemmatizer {
    private val irregulars: Map<String, String> = buildMap {
        fun reg(lemma: String, vararg forms: String) {
            for (f in forms) put(f, lemma)
        }
        reg("be", "am", "is", "are", "was", "were", "been", "being")
        reg("have", "has", "had", "having")
        reg("do", "does", "did", "done", "doing")
        reg("go", "goes", "went", "gone", "going")
        reg("take", "took", "taken", "taking", "takes")
        reg("make", "made", "making", "makes")
        reg("get", "got", "gotten", "getting")
        reg("give", "gave", "given", "giving")
        reg("come", "came", "coming")
        reg("see", "saw", "seen", "seeing")
        reg("know", "knew", "known")
        reg("think", "thought")
        reg("find", "found")
        reg("tell", "told")
        reg("become", "became")
        reg("show", "showed", "shown")
        reg("leave", "left")
        reg("feel", "felt")
        reg("put", "putting")
        reg("bring", "brought")
        reg("begin", "began", "begun", "beginning")
        reg("keep", "kept")
        reg("hold", "held")
        reg("write", "wrote", "written", "writing")
        reg("stand", "stood")
        reg("hear", "heard")
        reg("mean", "meant")
        reg("meet", "met")
        reg("run", "ran", "running")
        reg("pay", "paid")
        reg("sit", "sat", "sitting")
        reg("speak", "spoke", "spoken")
        reg("lie", "lay", "lain", "lying")
        reg("lead", "led")
        reg("read", "reading")
        reg("grow", "grew", "grown")
        reg("lose", "lost", "losing")
        reg("fall", "fell", "fallen")
        reg("send", "sent")
        reg("build", "built")
        reg("understand", "understood")
        reg("draw", "drew", "drawn")
        reg("break", "broke", "broken")
        reg("spend", "spent")
        reg("cut", "cutting")
        reg("rise", "rose", "risen", "rising")
        reg("drive", "drove", "driven", "driving")
        reg("buy", "bought")
        reg("wear", "wore", "worn")
        reg("choose", "chose", "chosen", "choosing")
        reg("seek", "sought")
        reg("throw", "threw", "thrown")
        reg("catch", "caught")
        reg("deal", "dealt")
        reg("win", "won", "winning")
        reg("forget", "forgot", "forgotten", "forgetting")
        reg("sell", "sold")
        reg("fight", "fought")
        reg("bear", "bore", "borne", "born")
        reg("teach", "taught")
        reg("eat", "ate", "eaten")
        reg("sing", "sang", "sung")
        reg("strike", "struck", "stricken")
        reg("hang", "hung")
        reg("shake", "shook", "shaken", "shaking")
        reg("ride", "rode", "ridden", "riding")
        reg("feed", "fed")
        reg("shoot", "shot")
        reg("drink", "drank", "drunk")
        reg("fly", "flew", "flown")
        reg("sleep", "slept")
        reg("hide", "hid", "hidden", "hiding")
        reg("steal", "stole", "stolen")
        reg("blow", "blew", "blown")
        reg("sink", "sank", "sunk")
        reg("swim", "swam", "swum", "swimming")
        reg("freeze", "froze", "frozen", "freezing")
        reg("tear", "tore", "torn")
        reg("wake", "woke", "woken", "waking")
        reg("bite", "bit", "bitten", "biting")
        reg("lend", "lent")
        reg("dig", "dug", "digging")
        reg("spin", "spun", "spinning")
        reg("stick", "stuck")
        reg("shrink", "shrank", "shrunk")
        reg("forgive", "forgave", "forgiven")
        reg("overcome", "overcame")
        reg("undergo", "underwent", "undergone")
        reg("undertake", "undertook", "undertaken")
        reg("withdraw", "withdrew", "withdrawn")
        reg("withstand", "withstood")
        reg("arise", "arose", "arisen")

        // Irregular noun plurals, -ie -> -ies exceptions & comparatives
        reg("child", "children")
        reg("person", "people")
        reg("man", "men")
        reg("woman", "women")
        reg("foot", "feet")
        reg("tooth", "teeth")
        reg("mouse", "mice")
        reg("goose", "geese")
        reg("analysis", "analyses")
        reg("crisis", "crises")
        reg("thesis", "theses")
        reg("hypothesis", "hypotheses")
        reg("basis", "bases")
        reg("diagnosis", "diagnoses")
        reg("phenomenon", "phenomena")
        reg("criterion", "criterion", "criteria")
        reg("medium", "media")
        reg("datum", "data")
        reg("curriculum", "curricula")
        reg("stimulus", "stimuli")
        reg("index", "indices", "indexes")
        reg("matrix", "matrices")
        reg("vertex", "vertices")
        reg("appendix", "appendices")
        reg("life", "lives")
        reg("wife", "wives")
        reg("knife", "knives")
        reg("leaf", "leaves")
        reg("half", "halves")
        reg("self", "selves")
        reg("wolf", "wolves")
        reg("thief", "thieves")
        reg("shelf", "shelves")
        reg("movie", "movies")
        reg("cookie", "cookies")
        reg("rookie", "rookies")
        reg("calorie", "calories")
        reg("zombie", "zombies")
        reg("hoodie", "hoodies")
        reg("selfie", "selfies")
        reg("good", "better", "best")
        reg("bad", "worse", "worst")
        reg("far", "farther", "further", "farthest", "furthest")
    }

    // Words that naturally end in -s/-ed/-ing/-er and must NOT be stripped as inflections
    private val invariantBaseWords: Set<String> = setOf(
        "series", "species", "news", "always", "sometimes", "perhaps", "towards", "besides",
        "lens", "chaos", "status", "focus", "campus", "virus", "bonus", "corpus", "consensus",
        "bias", "atlas", "canvas", "gas", "bus", "plus", "thus", "ethics", "physics", "politics",
        "economics", "mathematics", "statistics", "analytics", "logistics", "dynamics",
        "morning", "evening", "ceiling", "nothing", "something", "anything", "everything",
        "during", "thing", "ring", "king", "wing", "spring", "string", "swing", "sibling",
        "offspring", "underdog", "water", "matter", "letter", "center", "member", "number",
        "order", "power", "paper", "server", "layer", "chapter", "character", "career", "corner",
        "danger", "dinner", "error", "factor", "father", "mother", "brother", "sister", "finger",
        "flower", "folder", "manner", "master", "meter", "mirror", "monster", "nature", "offer",
        "owner", "partner", "pattern", "quarter", "river", "shoulder", "silver", "summer",
        "winter", "theater", "thunder", "timber", "tower", "trigger", "weather", "wonder",
        "never", "ever", "over", "under", "after", "other", "another", "either", "neither",
        "rather", "together", "whether", "however", "whatever", "whenever", "wherever", "super",
        "proper", "clever", "eager", "sober", "tender", "bitter", "elder", "inner", "outer",
        "upper", "lower", "former", "latter", "major", "minor", "prior", "senior", "junior",
        "need", "seed", "weed", "speed", "bleed", "breed", "greed", "creed", "deed", "reed",
        "exceed", "proceed", "succeed", "indeed", "hundred", "sacred", "wicked", "naked",
        "beloved", "hatred", "kindred", "unprecedented",
    )

    /**
     * Returns the best reduced base headword (lemma) for saving/looking up a tapped word
     * (e.g. "took" -> "take", "movies" -> "movie", "studied" -> "study", "stopped" -> "stop").
     */
    fun primaryLemma(rawWord: String): String {
        val word = stripContraction(VocabEntry.normalizeWord(rawWord))
        if (word.isEmpty()) return ""
        if (' ' in word) return word

        irregulars[word]?.let { return it }
        if (word in invariantBaseWords || word.length <= 3) return word

        // Prefer reduced morphological candidates first!
        val reduced = morphologicalReductions(word)
        return reduced.firstOrNull() ?: word
    }

    /**
     * Returns all plausible candidate forms (including both reduced lemmas AND raw word)
     * for matching subtitle surface tokens against saved vocabulary entries.
     */
    fun candidates(rawWord: String): List<String> {
        val normalized = VocabEntry.normalizeWord(rawWord)
        if (normalized.isEmpty()) return emptyList()
        val stripped = stripContraction(normalized)

        val result = LinkedHashSet<String>()
        irregulars[stripped]?.let { result += it }
        irregulars[normalized]?.let { result += it }
        if (stripped !in invariantBaseWords && stripped.length > 3) {
            result.addAll(morphologicalReductions(stripped))
        }
        result += stripped
        result += normalized
        return result.filter { it.length >= 2 }.toList()
    }

    private fun stripContraction(word: String): String =
        when {
            word == "won't" -> "will"
            word == "can't" -> "can"
            word.endsWith("'s") -> word.removeSuffix("'s")
            word.endsWith("s'") -> word.removeSuffix("'")
            word.endsWith("n't") -> word.removeSuffix("n't")
            word.endsWith("'re") -> word.removeSuffix("'re")
            word.endsWith("'ve") -> word.removeSuffix("'ve")
            word.endsWith("'ll") -> word.removeSuffix("'ll")
            word.endsWith("'d") -> word.removeSuffix("'d")
            else -> word
        }

    private fun morphologicalReductions(word: String): List<String> {
        val out = LinkedHashSet<String>()

        // 1. Plurals / 3rd-person singular (-ies, -ves, -es, -s)
        if (word.endsWith("ies") && word.length > 4) {
            out += word.dropLast(3) + "y"
        } else if (word.endsWith("ves") && word.length > 4) {
            out += word.dropLast(3) + "f"
            out += word.dropLast(3) + "fe"
        } else if (word.endsWith("es") && word.length > 4) {
            val stem2 = word.dropLast(2)
            if (stem2.endsWith("s") || stem2.endsWith("x") || stem2.endsWith("z") ||
                stem2.endsWith("ch") || stem2.endsWith("sh") || stem2.endsWith("o")
            ) {
                out += stem2
                out += word.dropLast(1)
            } else {
                // Silent-e noun/verb + s (e.g. "changes" -> "change", "rates" -> "rate", "paradigms" doesn't end with es)
                out += word.dropLast(1)
                out += stem2
            }
        } else if (word.endsWith("s") && !word.endsWith("ss") && !word.endsWith("us") && !word.endsWith("is")) {
            val stem1 = word.dropLast(1)
            irregulars[stem1]?.let { out += it }
            out += stem1
        }

        // 2. Past / participle (-ied, -ed)
        if (word.endsWith("ied") && word.length > 4) {
            out += word.dropLast(3) + "y"
        } else if (word.endsWith("ed") && !word.endsWith("eed") && word.length > 4) {
            val stem = word.dropLast(2)
            when {
                hasDoubledConsonant(stem) -> {
                    out += stem.dropLast(1)
                    out += stem
                }
                prefersSilentE(stem) -> {
                    out += stem + "e"
                    out += stem
                }
                else -> {
                    out += stem
                    out += stem + "e"
                }
            }
        }

        // 3. Gerund / participle (-ying, -ing)
        if (word.endsWith("ying") && word.length > 5) {
            out += word.dropLast(4) + "ie"
        } else if (word.endsWith("ing") && word.length > 5) {
            val stem = word.dropLast(3)
            when {
                hasDoubledConsonant(stem) && stem.last() !in "lsz" -> {
                    out += stem.dropLast(1)
                    out += stem
                }
                prefersSilentE(stem) -> {
                    out += stem + "e"
                    out += stem
                }
                else -> {
                    out += stem
                    out += stem + "e"
                    if (hasDoubledConsonant(stem)) out += stem.dropLast(1)
                }
            }
        }

        // 4. Comparatives / superlatives (-ier, -iest)
        if (word.endsWith("ier") && word.length > 4) {
            out += word.dropLast(3) + "y"
        } else if (word.endsWith("iest") && word.length > 5) {
            out += word.dropLast(4) + "y"
        }

        return out.filter { it.length >= 2 }
    }

    private fun prefersSilentE(stem: String): Boolean {
        if (stem.length < 2) return false
        // Common suffixes whose base ends in silent 'e': -at (mitigat->mitigate), -iz (optimiz->optimize),
        // -is (compromis->compromise), -ut (contribut->contribute), -iv (achiev->achieve),
        // -uc (produc->produce), -ud (includ->include), -ir (requir->require), -ur (configur->configure),
        // -ag (manag->manage), -ng (chang->change), -rg (merg->merge), -lv (resolv->resolve), -rv (observ->observe)
        if (stem.endsWith("at") || stem.endsWith("iz") || stem.endsWith("is") ||
            stem.endsWith("ut") || stem.endsWith("iv") || stem.endsWith("uc") ||
            stem.endsWith("ud") || stem.endsWith("ir") || stem.endsWith("ur") ||
            stem.endsWith("ag") || stem.endsWith("ng") || stem.endsWith("rg") ||
            stem.endsWith("lv") || stem.endsWith("rv") || stem.endsWith("nc") ||
            stem.endsWith("rc") || stem.endsWith("bl") || stem.endsWith("pl") ||
            stem.endsWith("tl") || stem.endsWith("dl") || stem.endsWith("gl") ||
            stem.endsWith("kl") || stem.endsWith("eas") || stem.endsWith("os") ||
            stem.endsWith("as") || stem.endsWith("aus") || stem.endsWith("ais") ||
            stem.endsWith("fus") || stem.endsWith("mus") || stem.endsWith("bus")
        ) {
            return true
        }
        // Single vowel + single consonant pattern (e.g. "mak" -> "make", "tak" -> "take", "us" -> "use")
        val n = stem.length
        if (n >= 3 && stem[n - 1] !in "aeiouwxy" && stem[n - 2] in "aeiou" && stem[n - 3] !in "aeiou") {
            // Only for typical silent-e endings (c, g, k, m, p, s, t, v, z)
            if (stem[n - 1] in "cgkvz") return true
        }
        return false
    }

    private fun hasDoubledConsonant(stem: String): Boolean {
        if (stem.length < 3) return false
        val last = stem.last()
        val prev = stem[stem.length - 2]
        if (last != prev) return false
        return last !in "aeiouwxy"
    }
}
