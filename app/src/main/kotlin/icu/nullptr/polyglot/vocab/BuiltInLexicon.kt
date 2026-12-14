package icu.nullptr.polyglot.vocab

object BuiltInLexicon {
    data class LexEntry(
        val word: String,
        val phonetic: String,
        val meaning: String,
        val tag: String = "核心高频",
    )

    private val entries: Map<String, LexEntry> by lazy {
        starterLexList.associateBy { it.word }
    }

    fun lookup(rawWord: String): LexEntry? {
        for (candidate in EnglishLemmatizer.candidates(rawWord)) {
            entries[candidate]?.let { return it }
        }
        return null
    }

    fun starterPackVocabEntries(): List<VocabEntry> {
        val now = System.currentTimeMillis()
        return starterLexList.mapIndexed { idx, item ->
            VocabEntry(
                word = item.word,
                phonetic = item.phonetic,
                meaning = item.meaning,
                tags = item.tag,
                addedAt = now - idx,
                updatedAt = now,
            )
        }
    }

    val stopWords: Set<String> = setOf(
        "a", "an", "the", "and", "or", "but", "if", "so", "as", "at", "by", "for", "from", "in",
        "into", "of", "on", "onto", "out", "over", "to", "up", "with", "about", "after", "before",
        "between", "under", "again", "there", "here", "when", "where", "why", "how", "all", "any",
        "both", "each", "few", "more", "most", "other", "some", "such", "no", "nor", "not", "only",
        "own", "same", "than", "too", "very", "can", "will", "just", "should", "now", "i", "you",
        "he", "she", "it", "we", "they", "me", "him", "her", "us", "them", "my", "your", "his",
        "its", "our", "their", "this", "that", "these", "those", "am", "is", "are", "was", "were",
        "be", "been", "being", "have", "has", "had", "do", "does", "did", "done", "would", "could",
        "might", "must", "shall", "may", "what", "which", "who", "whom", "whose", "because", "while",
        "until", "also", "back", "even", "still", "way", "well", "new", "good", "first", "last",
        "long", "great", "little", "old", "right", "big", "high", "small", "large", "next", "early",
        "young", "work", "know", "take", "see", "come", "think", "look", "want", "give", "use",
        "find", "tell", "ask", "seem", "feel", "try", "leave", "call", "make", "go", "get", "say",
        "time", "year", "people", "day", "man", "thing", "woman", "life", "child", "world", "hand",
        "part", "place", "week", "case", "point", "number", "group", "home", "water", "room", "area",
        "money", "story", "fact", "month", "lot", "study", "book", "eye", "job", "word", "side",
        "kind", "head", "house", "friend", "hour", "game", "line", "end", "city", "name", "team",
        "minute", "idea", "kid", "body", "back", "parent", "face", "level", "door", "health",
        "person", "art", "war", "party", "result", "change", "morning", "reason", "girl", "guy",
        "moment", "air", "teacher", "force", "really", "actually", "literally", "basically",
        "like", "going", "gonna", "wanna", "gotta", "yeah", "okay", "something", "nothing",
        "everything", "anything", "someone", "everyone", "anyone", "today", "video", "youtube",
    )

    private val starterLexList = listOf(
        LexEntry("unprecedented", "/ʌnˈpresɪdentɪd/", "adj. 史无前例的；空前的", "雅思高频"),
        LexEntry("resilient", "/rɪˈzɪliənt/", "adj. 有韧性的；能迅速恢复的", "雅思高频"),
        LexEntry("ubiquitous", "/juːˈbɪkwɪtəs/", "adj. 无处不在的；普遍存在的", "学术科技"),
        LexEntry("paradigm", "/ˈpærədaɪm/", "n. 范式；典范；思维模式", "学术科技"),
        LexEntry("mitigate", "/ˈmɪtɪɡeɪt/", "v. 缓解；减轻；缓和", "雅思高频"),
        LexEntry("inevitable", "/ɪnˈevɪtəbl/", "adj. 不可避免的；必然发生的", "核心高频"),
        LexEntry("subtle", "/ˈsʌtl/", "adj. 微妙的；精细的；不易察觉的", "核心高频"),
        LexEntry("compelling", "/kəmˈpelɪŋ/", "adj. 引人入胜的；极具说服力的", "核心高频"),
        LexEntry("ambiguous", "/æmˈbɪɡjuəs/", "adj. 模棱两可的；含糊不清的", "雅思高频"),
        LexEntry("pragmatic", "/præɡˈmætɪk/", "adj. 务实的；实用主义的", "雅思高频"),
        LexEntry("leverage", "/ˈlevərɪdʒ/", "v./n. 充分利用；杠杆作用", "商业科技"),
        LexEntry("bottleneck", "/ˈbɒtlnek/", "n. 瓶颈；阻碍进展的环节", "商业科技"),
        LexEntry("trade-off", "/ˈtreɪd ɒf/", "n. 权衡；取舍；折中", "商业科技"),
        LexEntry("intuitive", "/ɪnˈtjuːɪtɪv/", "adj. 直观的；凭直觉的；易上手的", "商业科技"),
        LexEntry("scalable", "/ˈskeɪləbl/", "adj. 可扩展的；可规模化的", "商业科技"),
        LexEntry("obsolete", "/ˈɒbsəliːt/", "adj. 过时的；被淘汰的", "学术科技"),
        LexEntry("profound", "/prəˈfaʊnd/", "adj. 深远的；深刻的", "核心高频"),
        LexEntry("crucial", "/ˈkruːʃl/", "adj. 至关重要的；决定性的", "核心高频"),
        LexEntry("skeptical", "/ˈskeptɪkl/", "adj. 持怀疑态度的", "核心高频"),
        LexEntry("nuance", "/ˈnjuːɑːns/", "n. 细微差别；微妙之处", "雅思高频"),
        LexEntry("elaborate", "/ɪˈlæbərət/", "v. 详细阐述；adj. 精心制作的", "雅思高频"),
        LexEntry("counterintuitive", "/ˌkaʊntərɪnˈtjuːɪtɪv/", "adj. 反直觉的；与常理相悖的", "学术科技"),
        LexEntry("deteriorate", "/dɪˈtɪəriəreɪt/", "v. 恶化；退化；变坏", "雅思高频"),
        LexEntry("fluctuate", "/ˈflʌktʃueɪt/", "v. 波动；起伏不定", "雅思高频"),
        LexEntry("incentive", "/ɪnˈsentɪv/", "n. 激励；诱因；动机", "商业科技"),
        LexEntry("controversial", "/ˌkɒntrəˈvɜːʃl/", "adj. 有争议的；引起争论的", "核心高频"),
        LexEntry("vulnerable", "/ˈvʌlnərəbl/", "adj. 脆弱的；易受攻击的", "核心高频"),
        LexEntry("cognitive", "/ˈkɒɡnətɪv/", "adj. 认知的；认识能力的", "学术科技"),
        LexEntry("empirical", "/ɪmˈpɪrɪkl/", "adj. 实证的；以经验为依据的", "学术科技"),
        LexEntry("arbitrary", "/ˈɑːbɪtrəri/", "adj. 任意的；武断的", "学术科技"),
        LexEntry("substantiate", "/səbˈstænʃieɪt/", "v. 证实；用事实支持", "雅思高频"),
        LexEntry("exacerbate", "/ɪɡˈzæsəbeɪt/", "v. 加剧；使恶化", "雅思高频"),
        LexEntry("alleviate", "/əˈliːvieɪt/", "v. 减轻；缓和（痛苦或问题）", "雅思高频"),
        LexEntry("scrutiny", "/ˈskruːtəni/", "n. 仔细审查；严密监督", "雅思高频"),
        LexEntry("feasible", "/ˈfiːzəbl/", "adj. 可行的；行得通的", "商业科技"),
        LexEntry("redundant", "/rɪˈdʌndənt/", "adj. 多余的；冗余的", "商业科技"),
        LexEntry("seamless", "/ˈsiːmləs/", "adj. 无缝衔接的；流畅的", "商业科技"),
        LexEntry("breakthrough", "/ˈbreɪkθruː/", "n. 重大突破；进展", "商业科技"),
        LexEntry("disruptive", "/dɪsˈrʌptɪv/", "adj. 颠覆性的；创新变革的", "商业科技"),
        LexEntry("meticulous", "/məˈtɪkjələs/", "adj. 一丝不苟的；极为严谨的", "雅思高频"),
        LexEntry("intriguing", "/ɪnˈtriːɡɪŋ/", "adj. 非常有趣的；引人好奇的", "核心高频"),
        LexEntry("overwhelming", "/ˌəʊvəˈwelmɪŋ/", "adj. 压倒性的；令人不知所措的", "核心高频"),
        LexEntry("versatile", "/ˈvɜːsətaɪl/", "adj. 多功能的；多才多艺的", "核心高频"),
        LexEntry("authentic", "/ɔːˈθentɪk/", "adj. 真实的；正宗的；可靠的", "核心高频"),
        LexEntry("immerse", "/ɪˈmɜːs/", "v. 使沉浸；专心于", "核心高频"),
        LexEntry("articulate", "/ɑːˈtɪkjuleɪt/", "v. 清晰表达；adj. 表达流利的", "雅思高频"),
        LexEntry("comprehend", "/ˌkɒmprɪˈhend/", "v. 理解；领悟", "核心高频"),
        LexEntry("phenomenal", "/fəˈnɒmɪnl/", "adj. 非凡的；惊人的", "核心高频"),
        LexEntry("trajectory", "/trəˈdʒektəri/", "n. 轨迹；发展道路", "学术科技"),
        LexEntry("catalyst", "/ˈkætəlɪst/", "n. 催化剂；促进因素", "雅思高频"),
    )
}
