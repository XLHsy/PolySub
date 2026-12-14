package icu.nullptr.polyglot.vocab

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import com.google.gson.JsonParser
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.translate.TranslationManager
import icu.nullptr.polyglot.translate.TranslationRequest
import icu.nullptr.polyglot.translate.providers.OpenAICompatibleTranslator
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors

object DictionaryService {
    data class WordLookupResult(
        val tappedWord: String,
        val lemma: String,
        val phonetic: String,
        val audioUrl: String,
        val chineseMeaning: String,
        val englishDefinitions: List<String>,
        val contextSentence: String,
        val contextTranslation: String,
        val inVocab: Boolean,
        val mastered: Boolean,
    )

    private val lookupExecutor = Executors.newFixedThreadPool(3) { r ->
        Thread(r, "PolyglotYT-Dict").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var tts: TextToSpeech? = null
    @Volatile
    private var ttsReady = false
    @Volatile
    private var activePlayer: MediaPlayer? = null

    fun lookupWordAsync(
        rawWord: String,
        contextSentence: String = "",
        existingSentenceTranslation: String = "",
        onResult: (WordLookupResult) -> Unit,
    ) {
        val cleaned = VocabEntry.normalizeWord(rawWord)
        if (cleaned.isEmpty()) return

        lookupExecutor.execute {
            val candidateLemma = EnglishLemmatizer.primaryLemma(cleaned)
            val saved = PolyglotRuntime.vocab.findActive(cleaned)

            // Fetch Free Dictionary API (verify reduced lemma against real dictionary; snap back to cleaned if lemma 404s & cleaned 200s!)
            val lemmaDict = fetchFreeDictionaryInfo(candidateLemma)
            val rawDict = if (lemmaDict == null && candidateLemma != cleaned) fetchFreeDictionaryInfo(cleaned) else null
            val dictInfo = lemmaDict ?: rawDict
            val lemma = when {
                saved != null -> saved.word
                lemmaDict != null -> candidateLemma
                rawDict != null -> cleaned
                else -> candidateLemma
            }
            val builtIn = BuiltInLexicon.lookup(lemma) ?: BuiltInLexicon.lookup(cleaned)

            val phonetic = saved?.phonetic?.takeIf { it.isNotBlank() }
                ?: dictInfo?.phonetic?.takeIf { it.isNotBlank() }
                ?: builtIn?.phonetic.orEmpty()

            // Translate word to target language if not already known
            val chineseMeaning = saved?.meaning?.takeIf { it.isNotBlank() }
                ?: builtIn?.meaning?.takeIf { it.isNotBlank() }
                ?: runCatching {
                    TranslationManager.translateForConnectivityTest(
                        text = lemma,
                        context = "Vocabulary word lookup",
                        sourceLanguage = "en",
                        timeoutMs = 10_000,
                    )
                }.getOrDefault("")

            val sentenceTrans = existingSentenceTranslation.takeIf { it.isNotBlank() }
                ?: if (contextSentence.isNotBlank()) {
                    runCatching {
                        TranslationManager.translateForConnectivityTest(
                            text = contextSentence,
                            context = "YouTube subtitle sentence",
                            sourceLanguage = "en",
                            timeoutMs = 12_000,
                        )
                    }.getOrDefault("")
                } else {
                    ""
                }

            val finalSaved = PolyglotRuntime.vocab.findActive(cleaned)
            val result = WordLookupResult(
                tappedWord = cleaned,
                lemma = finalSaved?.word ?: lemma,
                phonetic = phonetic,
                audioUrl = dictInfo?.audioUrl.orEmpty(),
                chineseMeaning = chineseMeaning,
                englishDefinitions = dictInfo?.definitions.orEmpty(),
                contextSentence = contextSentence,
                contextTranslation = sentenceTrans,
                inVocab = finalSaved != null,
                mastered = finalSaved?.mastered == true,
            )

            mainHandler.post { onResult(result) }
        }
    }

    fun explainInContextAsync(
        word: String,
        sentence: String,
        onResult: (String) -> Unit,
    ) {
        lookupExecutor.execute {
            val explanation = runCatching {
                if (PolyglotRuntime.config.openAiApiKey.isNotBlank()) {
                    val prompt = "用简明中文（不超过80字）解释单词 \"$word\" 在下面这句英文台词中的具体含义、词性与地道用法：\n\"$sentence\""
                    OpenAICompatibleTranslator.translate(
                        TranslationRequest(
                            texts = listOf(prompt),
                            sourceLanguage = "en",
                            targetLanguage = PolyglotRuntime.config.targetLanguage,
                            context = "AI context word explanation",
                            timeoutMs = 20_000,
                        ),
                    ).texts.firstOrNull().orEmpty()
                } else {
                    val wordTrans = TranslationManager.translateForConnectivityTest(
                        text = word,
                        context = "word gloss",
                        sourceLanguage = "en",
                        timeoutMs = 10_000,
                    )
                    val sentTrans = if (sentence.isNotBlank()) {
                        TranslationManager.translateForConnectivityTest(
                            text = sentence,
                            context = "sentence gloss",
                            sourceLanguage = "en",
                            timeoutMs = 10_000,
                        )
                    } else ""
                    buildString {
                        append("【词义】").append(wordTrans)
                        if (sentTrans.isNotBlank()) {
                            append("\n【整句】").append(sentTrans)
                        }
                        append("\n（提示：在设置中填入 OpenAI 兼容 API Key 可解锁大模型深度语法与语境拆解）")
                    }
                }
            }.getOrElse { e ->
                "语境解析失败：${e.message ?: e.javaClass.simpleName}"
            }
            mainHandler.post { onResult(explanation) }
        }
    }

    fun autoFillMissingVocabAsync(
        maxBatch: Int = 100,
        onProgress: (done: Int, total: Int) -> Unit,
        onComplete: (filled: Int) -> Unit,
    ) {
        lookupExecutor.execute {
            val missing = PolyglotRuntime.vocab.activeEntries()
                .filter { it.meaning.isBlank() || it.phonetic.isBlank() }
                .take(maxBatch)
            if (missing.isEmpty()) {
                mainHandler.post { onComplete(0) }
                return@execute
            }

            var filled = 0
            missing.forEachIndexed { idx, entry ->
                val builtIn = BuiltInLexicon.lookup(entry.word)
                val dict = fetchFreeDictionaryInfo(entry.word)
                val newPhonetic = entry.phonetic.ifBlank {
                    dict?.phonetic?.takeIf { it.isNotBlank() } ?: builtIn?.phonetic.orEmpty()
                }
                val newMeaning = entry.meaning.ifBlank {
                    builtIn?.meaning?.takeIf { it.isNotBlank() }
                        ?: runCatching {
                            TranslationManager.translateForConnectivityTest(
                                text = entry.word,
                                context = "Vocabulary gloss",
                                sourceLanguage = "en",
                                timeoutMs = 10_000,
                            )
                        }.getOrNull()
                            ?.takeIf { it.isNotBlank() && !it.equals(entry.word, ignoreCase = true) }
                        ?: dict?.definitions?.firstOrNull().orEmpty()
                }
                if (newPhonetic != entry.phonetic || newMeaning != entry.meaning) {
                    PolyglotRuntime.vocab.upsert(
                        word = entry.word,
                        phonetic = newPhonetic,
                        meaning = newMeaning,
                    )
                    filled++
                }
                val current = idx + 1
                mainHandler.post { onProgress(current, missing.size) }
            }
            mainHandler.post { onComplete(filled) }
        }
    }

    fun speakWord(context: Context, word: String, audioUrl: String = "") {
        stopActiveAudio()
        if (audioUrl.isNotBlank()) {
            val playedMp3 = runCatching {
                val mp = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .build(),
                    )
                    setDataSource(audioUrl)
                    setOnPreparedListener { it.start() }
                    setOnCompletionListener { player ->
                        if (activePlayer === player) activePlayer = null
                        runCatching { player.release() }
                    }
                    setOnErrorListener { player, _, _ ->
                        if (activePlayer === player) activePlayer = null
                        runCatching { player.release() }
                        speakWithTts(context, word)
                        true
                    }
                    prepareAsync()
                }
                activePlayer = mp
                true
            }.getOrDefault(false)
            if (playedMp3) return
        }
        speakWithTts(context, word)
    }

    private fun stopActiveAudio() {
        val prev = activePlayer
        activePlayer = null
        if (prev != null) {
            runCatching {
                if (prev.isPlaying) prev.stop()
            }
            runCatching { prev.release() }
        }
        runCatching { tts?.stop() }
    }

    private fun speakWithTts(context: Context, word: String) {
        runCatching {
            val current = tts
            if (current != null && ttsReady) {
                current.speak(word, TextToSpeech.QUEUE_FLUSH, null, "polyglot_word")
                return
            }
            val appCtx = context.applicationContext ?: context
            var instance: TextToSpeech? = null
            instance = TextToSpeech(appCtx) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    instance?.language = Locale.US
                    ttsReady = true
                    instance?.speak(word, TextToSpeech.QUEUE_FLUSH, null, "polyglot_word")
                }
            }
            tts = instance
        }
    }

    private data class FreeDictInfo(
        val phonetic: String,
        val audioUrl: String,
        val definitions: List<String>,
    )

    private fun fetchFreeDictionaryInfo(word: String): FreeDictInfo? =
        runCatching {
            val encoded = URLEncoder.encode(word, Charsets.UTF_8.name())
            val conn = URL("https://api.dictionaryapi.dev/api/v2/entries/en/$encoded")
                .openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 5_000
            conn.readTimeout = 5_000
            try {
                if (conn.responseCode !in 200..299) return null
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val root = JsonParser.parseString(body).asJsonArray
                if (root.size() == 0) return null
                val first = root[0].asJsonObject

                var phonetic = first.get("phonetic")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                var audioUrl = ""
                first.getAsJsonArray("phonetics")?.forEach { pElem ->
                    val pObj = pElem.asJsonObject
                    if (phonetic.isBlank()) {
                        phonetic = pObj.get("text")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                    }
                    if (audioUrl.isBlank()) {
                        val url = pObj.get("audio")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        if (url.startsWith("http")) audioUrl = url
                    }
                }

                val defs = ArrayList<String>()
                first.getAsJsonArray("meanings")?.forEach { mElem ->
                    val mObj = mElem.asJsonObject
                    val pos = mObj.get("partOfSpeech")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                    mObj.getAsJsonArray("definitions")?.take(2)?.forEach { dElem ->
                        val def = dElem.asJsonObject.get("definition")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        if (def.isNotBlank() && defs.size < 4) {
                            defs += if (pos.isNotBlank()) "[$pos] $def" else def
                        }
                    }
                }
                FreeDictInfo(phonetic = phonetic, audioUrl = audioUrl, definitions = defs)
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
}
