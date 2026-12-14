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

        // Irregular noun plurals & comparatives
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
        reg("criterion", "criteria")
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
        reg("good", "better", "best")
        reg("bad", "worse", "worst")
        reg("far", "farther", "further", "farthest", "furthest")
    }

    fun primaryLemma(rawWord: String): String =
        candidates(rawWord).firstOrNull() ?: VocabEntry.normalizeWord(rawWord)

    fun candidates(rawWord: String): List<String> {
        var word = VocabEntry.normalizeWord(rawWord)
        if (word.isEmpty()) return emptyList()

        val result = LinkedHashSet<String>()
        result += word

        // Strip trailing possessive or contractions
        when {
            word.endsWith("'s") -> word = word.removeSuffix("'s")
            word.endsWith("n't") -> {
                when (word) {
                    "won't" -> word = "will"
                    "can't" -> word = "can"
                    else -> word = word.removeSuffix("n't")
                }
            }
            word.endsWith("'re") -> word = word.removeSuffix("'re")
            word.endsWith("'ve") -> word = word.removeSuffix("'ve")
            word.endsWith("'ll") -> word = word.removeSuffix("'ll")
            word.endsWith("'d") -> word = word.removeSuffix("'d")
        }
        if (word.isNotEmpty()) result += word

        irregulars[word]?.let { result += it }

        if (word.length <= 3) return result.toList()

        // -ies -> -y
        if (word.endsWith("ies") && word.length > 4) {
            result += word.dropLast(3) + "y"
        }
        // -ves -> -f / -fe
        if (word.endsWith("ves") && word.length > 4) {
            result += word.dropLast(3) + "f"
            result += word.dropLast(3) + "fe"
        }
        // -es / -s
        if (word.endsWith("es") && word.length > 4) {
            val stem2 = word.dropLast(2)
            if (stem2.endsWith("s") || stem2.endsWith("x") || stem2.endsWith("z") ||
                stem2.endsWith("ch") || stem2.endsWith("sh") || stem2.endsWith("o")
            ) {
                result += stem2
            }
            result += word.dropLast(1)
            result += stem2
        } else if (word.endsWith("s") && !word.endsWith("ss") && !word.endsWith("us") && !word.endsWith("is")) {
            val stem1 = word.dropLast(1)
            result += stem1
            irregulars[stem1]?.let { result += it }
        }

        // -ied -> -y
        if (word.endsWith("ied") && word.length > 4) {
            result += word.dropLast(3) + "y"
        }
        // -ed
        if (word.endsWith("ed") && word.length > 4) {
            val stem = word.dropLast(2)
            result += stem
            result += stem + "e"
            if (hasDoubledConsonant(stem)) {
                result += stem.dropLast(1)
            }
        }

        // -ying -> -ie
        if (word.endsWith("ying") && word.length > 5) {
            result += word.dropLast(4) + "ie"
        }
        // -ing
        if (word.endsWith("ing") && word.length > 5) {
            val stem = word.dropLast(3)
            result += stem
            result += stem + "e"
            if (hasDoubledConsonant(stem)) {
                result += stem.dropLast(1)
            }
        }

        // -ier / -iest -> -y
        if (word.endsWith("ier") && word.length > 4) {
            result += word.dropLast(3) + "y"
        }
        if (word.endsWith("iest") && word.length > 5) {
            result += word.dropLast(4) + "y"
        }
        // -er / -est
        if (word.endsWith("er") && word.length > 4) {
            val stem = word.dropLast(2)
            result += stem
            result += stem + "e"
            if (hasDoubledConsonant(stem)) result += stem.dropLast(1)
        }
        if (word.endsWith("est") && word.length > 5) {
            val stem = word.dropLast(3)
            result += stem
            result += stem + "e"
            if (hasDoubledConsonant(stem)) result += stem.dropLast(1)
        }

        // -ily -> -y, -ally -> -ic, -ly
        if (word.endsWith("ily") && word.length > 5) {
            result += word.dropLast(3) + "y"
        } else if (word.endsWith("ally") && word.length > 6) {
            result += word.dropLast(4)
            result += word.dropLast(2)
        } else if (word.endsWith("ly") && word.length > 4) {
            result += word.dropLast(2)
            if (word.endsWith("lely")) result += word.dropLast(2)
        }

        return result.filter { it.length >= 2 }.toList()
    }

    private fun hasDoubledConsonant(stem: String): Boolean {
        if (stem.length < 3) return false
        val last = stem.last()
        val prev = stem[stem.length - 2]
        if (last != prev) return false
        return last !in "aeiouwxy"
    }
}
