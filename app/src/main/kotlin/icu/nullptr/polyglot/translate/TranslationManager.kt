package icu.nullptr.polyglot.translate

import icu.nullptr.polyglot.captions.BilingualFormatter
import icu.nullptr.polyglot.captions.CaptionCue
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.translate.providers.MicrosoftTranslator
import icu.nullptr.polyglot.translate.providers.OpenAICompatibleTranslator
import icu.nullptr.polyglot.translate.providers.YouTubeCommentTranslator
import icu.nullptr.polyglot.util.logW
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.PriorityBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

object TranslationManager {
    const val TAG = "TranslationManager"
    const val MIN_TIMEOUT_MS = 4_000
    const val LIVE_SUBTITLE_MAX_TIMEOUT_MS = 9_000
    const val BASE_RETRY_DELAY_MS = 550L

    enum class Priority(val rank: Int) {
        /** Immediate on-screen caption or user-tapped transcript / word lookup. */
        IMMEDIATE(0),
        /** Sliding lookahead pre-translation window ahead of playback position. */
        LOOKAHEAD(1),
    }

    private val generationCounter = AtomicLong(1L)
    private val sequenceCounter = AtomicLong(0L)
    private val inFlight = ConcurrentHashMap<String, PrioritizedTask>()

    private val taskQueue = PriorityBlockingQueue<Runnable>(64)
    private val executor = ThreadPoolExecutor(
        4,
        4,
        30L,
        TimeUnit.SECONDS,
        taskQueue,
        ThreadFactory,
    )

    private class PrioritizedTask(
        val generation: Long,
        val priority: Priority,
        val sequence: Long,
        val requestKey: String,
        private val action: () -> Unit,
    ) : Runnable, Comparable<PrioritizedTask> {
        @Volatile
        var cancelled = false

        override fun compareTo(other: PrioritizedTask): Int {
            val pCmp = priority.rank.compareTo(other.priority.rank)
            if (pCmp != 0) return pCmp
            // Within IMMEDIATE priority, newest visible subtitle wins; within LOOKAHEAD, chronological order wins
            return if (priority == Priority.IMMEDIATE) {
                other.sequence.compareTo(sequence)
            } else {
                sequence.compareTo(other.sequence)
            }
        }

        override fun run() {
            if (cancelled || generation != generationCounter.get()) {
                inFlight.remove(requestKey, this)
                return
            }
            action()
        }
    }

    /**
     * Cancels all queued pending subtitle tasks from the previous video or stale language config
     * so newly opened or scrubbed videos translate immediately with zero queue backlog.
     */
    fun cancelPendingAndBumpGeneration(): Long {
        val nextGen = generationCounter.incrementAndGet()
        val queued = ArrayList<Runnable>()
        taskQueue.drainTo(queued)
        for (r in queued) {
            if (r is PrioritizedTask) {
                r.cancelled = true
                inFlight.remove(r.requestKey, r)
            }
        }
        return nextGen
    }

    fun isSameLanguage(
        sourceLanguage: String,
        targetLanguage: String = PolyglotRuntime.config.targetLanguage,
        sampleText: String = "",
    ): Boolean {
        val src = sourceLanguage.trim().lowercase(Locale.ROOT)
        val tgt = targetLanguage.trim().lowercase(Locale.ROOT)
        if (src.isEmpty() || src == "auto" || tgt.isEmpty()) return false
        if (sampleText.isNotBlank() && scriptClearlyDiffersFromTarget(sampleText, tgt)) {
            return false
        }
        if (src == tgt) return true
        val srcPrimary = src.substringBefore('-').substringBefore('_')
        val tgtPrimary = tgt.substringBefore('-').substringBefore('_')
        if (srcPrimary != tgtPrimary) return false
        if (srcPrimary != "zh") return true
        // For Chinese, distinguish Simplified vs Traditional
        val srcTrad = "hant" in src || "tw" in src || "hk" in src
        val tgtTrad = "hant" in tgt || "tw" in tgt || "hk" in tgt
        return srcTrad == tgtTrad
    }

    /**
     * Guards against misdetected caption track metadata silently disabling translation:
     * e.g. if target is Chinese (`zh-*`) but the actual subtitle is clearly Latin/English text,
     * never treat them as the same language.
     */
    private fun scriptClearlyDiffersFromTarget(text: String, targetLower: String): Boolean {
        val tgtPrimary = targetLower.substringBefore('-').substringBefore('_')
        if (tgtPrimary == "zh" || tgtPrimary == "ja" || tgtPrimary == "ko") {
            var latin = 0
            var cjk = 0
            for (ch in text) {
                when {
                    ch in 'A'..'Z' || ch in 'a'..'z' -> latin++
                    ch in '\u4E00'..'\u9FFF' || ch in '\u3040'..'\u30FF' || ch in '\uAC00'..'\uD7AF' -> cjk++
                }
            }
            if (latin >= 4 && cjk == 0) return true
        }
        return false
    }

    fun translateAsync(
        text: String,
        context: String,
        sourceLanguage: String,
        priority: Priority = Priority.IMMEDIATE,
        onTranslated: (original: String, translated: String) -> Unit,
    ): Boolean {
        val original = CaptionCue.normalize(text)
        if (original.isEmpty() || BilingualFormatter.isNonSpeechCue(original)) {
            return false
        }
        if (isSameLanguage(sourceLanguage, sampleText = original)) {
            return false
        }

        val currentGen = generationCounter.get()
        val requestKey = requestKey(original, sourceLanguage)
        val existing = inFlight[requestKey]
        if (existing != null && !existing.cancelled && existing.generation == currentGen) {
            // If an existing LOOKAHEAD task is still sitting in queue and the line just became IMMEDIATE on screen,
            // promote it by cancelling the queued lookahead entry and enqueuing an IMMEDIATE task!
            if (priority == Priority.IMMEDIATE && existing.priority == Priority.LOOKAHEAD && taskQueue.remove(existing)) {
                existing.cancelled = true
                inFlight.remove(requestKey, existing)
            } else {
                return false
            }
        }

        lateinit var task: PrioritizedTask
        task = PrioritizedTask(
            generation = currentGen,
            priority = priority,
            sequence = sequenceCounter.incrementAndGet(),
            requestKey = requestKey,
        ) {
            try {
                if (currentGen != generationCounter.get()) return@PrioritizedTask
                val translated = translateWithRetry(original, context, sourceLanguage, isLiveSubtitle = true)
                if (translated.isNotBlank() && currentGen == generationCounter.get()) {
                    onTranslated(original, translated)
                }
            } catch (e: Throwable) {
                logW(TAG, "Caption translation failed, length=${original.length}", e)
            } finally {
                inFlight.remove(requestKey, task)
            }
        }

        inFlight[requestKey] = task
        return try {
            executor.execute(task)
            true
        } catch (_: RejectedExecutionException) {
            inFlight.remove(requestKey, task)
            false
        }
    }

    private fun translateWithRetry(
        text: String,
        context: String,
        sourceLanguage: String,
        isLiveSubtitle: Boolean,
    ): String {
        var attempt = 0
        var lastError: Throwable? = null
        val maxRetries = PolyglotRuntime.config.maxRetries.coerceIn(0, 2)
        val configuredTimeout = PolyglotRuntime.config.requestTimeoutMs.coerceAtLeast(MIN_TIMEOUT_MS)
        // Cap live subtitle timeout so stalled mobile sockets fail fast instead of hanging all threads for 45s
        val effectiveTimeout = if (isLiveSubtitle && !isOpenAiProvider()) {
            configuredTimeout.coerceAtMost(LIVE_SUBTITLE_MAX_TIMEOUT_MS)
        } else {
            configuredTimeout.coerceAtMost(20_000)
        }

        while (attempt <= maxRetries) {
            runCatching {
                return translateOnce(
                    text = text,
                    context = context,
                    sourceLanguage = sourceLanguage,
                    timeoutMs = effectiveTimeout,
                )
            }.onFailure { error ->
                lastError = error
                if (attempt < maxRetries) {
                    Thread.sleep(retryDelayMs(attempt))
                }
            }
            attempt++
        }

        throw lastError ?: IllegalStateException("Translation cancelled")
    }

    fun translateForConnectivityTest(
        text: String,
        context: String,
        sourceLanguage: String,
        timeoutMs: Int,
    ): String =
        translateOnce(
            text = CaptionCue.normalize(text),
            context = context,
            sourceLanguage = sourceLanguage,
            timeoutMs = timeoutMs.coerceAtLeast(MIN_TIMEOUT_MS),
        )

    private fun translateOnce(
        text: String,
        context: String,
        sourceLanguage: String,
        timeoutMs: Int,
    ): String {
        if (text.isBlank()) {
            return ""
        }

        val request = TranslationRequest(
            texts = listOf(text),
            sourceLanguage = normalizedSourceLanguage(sourceLanguage),
            targetLanguage = PolyglotRuntime.config.targetLanguage,
            context = context,
            timeoutMs = timeoutMs,
        )
        return translator().translate(request).texts.firstOrNull().orEmpty()
    }

    private fun isOpenAiProvider(): Boolean =
        PolyglotRuntime.config.provider.lowercase(Locale.ROOT) in setOf("openai", "openai-compatible", "custom")

    private fun translator(): Translator =
        when (PolyglotRuntime.config.provider.lowercase(Locale.ROOT)) {
            "openai", "openai-compatible", "custom" -> OpenAICompatibleTranslator
            "microsoft" -> MicrosoftTranslator
            else -> YouTubeCommentTranslator
        }

    private fun retryDelayMs(attempt: Int): Long =
        BASE_RETRY_DELAY_MS * (attempt + 1)

    private fun requestKey(text: String, sourceLanguage: String): String =
        listOf(
            PolyglotRuntime.config.provider,
            normalizedSourceLanguage(sourceLanguage),
            PolyglotRuntime.config.targetLanguage,
            text,
        ).joinToString(separator = "\n")

    private fun normalizedSourceLanguage(language: String): String =
        language.trim().ifEmpty { "auto" }

    private object ThreadFactory : java.util.concurrent.ThreadFactory {
        private val counter = AtomicInteger(0)

        override fun newThread(runnable: Runnable): Thread =
            Thread(runnable, "PolyglotYT-Translator-${counter.incrementAndGet()}").apply {
                isDaemon = true
            }
    }
}
