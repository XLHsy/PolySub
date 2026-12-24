package icu.nullptr.polyglot.youtube

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.Spannable
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.SparseArray
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import java.util.Collections
import icu.nullptr.polyglot.captions.BilingualFormatter
import icu.nullptr.polyglot.captions.CaptionCue
import icu.nullptr.polyglot.captions.CaptionLanguageState
import icu.nullptr.polyglot.captions.CaptionSession
import icu.nullptr.polyglot.captions.MaskedTranslationSpan
import icu.nullptr.polyglot.captions.OriginalSentenceSpan
import icu.nullptr.polyglot.captions.SubtitleColorSpan
import icu.nullptr.polyglot.captions.VocabMatchSpan
import icu.nullptr.polyglot.core.ConfigManager
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.module
import icu.nullptr.polyglot.translate.TranslationManager
import icu.nullptr.polyglot.util.DexKitSession
import icu.nullptr.polyglot.util.hook
import icu.nullptr.polyglot.vocab.SubtitleCorpusAnalyzer
import icu.nullptr.polyglot.util.hookAfter
import icu.nullptr.polyglot.util.hookBefore
import icu.nullptr.polyglot.util.logD
import icu.nullptr.polyglot.util.logI
import icu.nullptr.polyglot.util.logV
import icu.nullptr.polyglot.util.logW
import icu.nullptr.polyglot.util.toMethod
import io.github.libxposed.api.XposedInterface
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.ClassData
import org.luckypray.dexkit.result.MethodData
import java.lang.ref.WeakReference
import java.lang.reflect.Executable
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

object CaptionHook : BaseHook {
    override val name = "CaptionHook"
    override val totalHooks = 4

    private val session = CaptionSession()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val rendererStates = WeakHashMap<Any, RendererState>()
    private val knownRendererViews = Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    private val pendingAsrRunnables = WeakHashMap<Any, Runnable>()
    private val lastAsrDispatchMs = WeakHashMap<Any, Long>()
    private val editableFieldsCache = ConcurrentHashMap<Class<*>, List<Field>>()
    private val listFieldsCache = ConcurrentHashMap<Class<*>, List<Field>>()
    private val drawGuardedClasses = ConcurrentHashMap.newKeySet<Class<*>>()
    private val customBgOverrideClasses = ConcurrentHashMap.newKeySet<Class<*>>()
    private val originalRendererBgColors = WeakHashMap<View, Int>()
    private val originalRendererBgDrawables = WeakHashMap<View, Drawable?>()
    private val appliedRendererBgArgb = WeakHashMap<View, Int>()
    private val originalWindowBgDrawables = WeakHashMap<View, Drawable?>()
    private val applyingCustomBg = ThreadLocal.withInitial { false }
    private val rendererSequence = AtomicLong(0L)
    private val applyingTranslatedText = ThreadLocal.withInitial { false }
    private val renderDiagnosticCount = AtomicLong(0L)

    @Volatile
    private var lastObservedProvider = ""
    @Volatile
    private var lastObservedTargetLanguage = ""
    @Volatile
    private var lastLookaheadScheduleMs = 0L

    override fun install(dexkit: DexKitSession): Int {
        var installed = 0

        lastObservedProvider = PolyglotRuntime.config.provider
        lastObservedTargetLanguage = PolyglotRuntime.config.targetLanguage

        if (installTimelineBuildHook(dexkit)) {
            installed++
        }

        if (installOverlayUpdateHooks(dexkit)) {
            installed++
        }

        if (installRenderTextHooks(dexkit)) {
            installed++
        }

        if (installCaptionLanguageHooks(dexkit)) {
            installed++
        }

        PolyglotRuntime.addStateChangeListener {
            val cfg = PolyglotRuntime.config
            val engineOrLangChanged = cfg.provider != lastObservedProvider ||
                cfg.targetLanguage != lastObservedTargetLanguage
            if (engineOrLangChanged) {
                lastObservedProvider = cfg.provider
                lastObservedTargetLanguage = cfg.targetLanguage
                TranslationManager.cancelPendingAndBumpGeneration()
                session.clear()
            }
            backfillUntranslatedIfNeeded()
            refreshAllVisibleRenderers(source = "state_change")
        }

        logI(name, "Installed $installed caption hook(s)")
        return installed
    }

    fun formatCaption(original: CharSequence?, forYouTubeOverlay: Boolean = true): CharSequence {
        if (!PolyglotRuntime.config.enabled) {
            return original ?: ""
        }
        val translated = session.translationFor(original?.toString())
        return BilingualFormatter.format(original, translated, session, forYouTubeOverlay = forYouTubeOverlay)
    }

    fun timelineCues(): List<CaptionCue> = session.timelineCuesSorted()

    fun currentCueIndex(cues: List<CaptionCue> = timelineCues()): Int =
        session.findCueIndexAt(MediaSessionHook.currentPositionMs(), cues)

    fun translationForCue(text: String): String? = session.translationFor(text)

    fun fullSentenceForFragment(fragment: String): String =
        session.fullCueContaining(fragment, MediaSessionHook.currentPositionMs())
            ?: CaptionCue.normalize(fragment)

    fun ensureCueTranslated(text: String, onDone: (() -> Unit)? = null) {
        val normalized = CaptionCue.normalize(text)
        if (normalized.isEmpty()) return
        if (session.translationFor(normalized) != null) {
            onDone?.invoke()
            return
        }
        val sourceLanguage = CaptionLanguageState.currentSourceLanguage()
        TranslationManager.translateAsync(
            text = normalized,
            context = "YouTube transcript",
            sourceLanguage = sourceLanguage,
            priority = TranslationManager.Priority.IMMEDIATE,
        ) { original, translated ->
            session.putTranslation(original, translated)
            refreshVisibleRenderers(original, "transcript")
            if (onDone != null) {
                mainHandler.post { onDone() }
            }
        }
    }

    fun onHostVideoChanged(source: String) {
        MediaSessionHook.setLoopCue(null)
        if (PolyglotRuntime.config.wordStatsRecordingEnabled) {
            PolyglotRuntime.wordStats.flushHostPendingAsync(clearVideoTitle = true)
        }
        if (source == "media_metadata" && session.wasTimelineSwitchedRecently()) {
            logD(name, "Skipping $source timeline reset because new video timeline already loaded")
            return
        }
        logI(name, "Resetting video caption timeline due to $source")
        TranslationManager.cancelPendingAndBumpGeneration()
        session.resetVideoTimeline()
        synchronized(rendererStates) {
            rendererStates.clear()
            pendingAsrRunnables.values.forEach { mainHandler.removeCallbacks(it) }
            pendingAsrRunnables.clear()
            lastAsrDispatchMs.clear()
        }
        rendererSequence.set(0L)
        renderDiagnosticCount.set(0L)
    }

    fun backfillUntranslatedIfNeeded() {
        val cfg = PolyglotRuntime.config
        if (!cfg.enabled || cfg.learningMode == ConfigManager.LEARNING_SEMI_IMMERSIVE) return

        val visibleTexts = synchronized(rendererStates) {
            rendererStates.values.map { it.normalizedText }.filter { it.isNotEmpty() }
        }
        for (txt in visibleTexts) {
            requestTranslation(txt, source = "mode_backfill", priority = TranslationManager.Priority.IMMEDIATE)
        }
        scheduleLookaheadWindow(force = true, source = "mode_backfill")
    }

    fun revealMaskAndRefresh(normalizedOriginal: String) {
        if (session.revealMask(normalizedOriginal)) {
            refreshAllVisibleRenderers(source = "mask_reveal")
        }
    }

    fun activeRendererViews(): List<View> =
        synchronized(rendererStates) {
            val ordered = LinkedHashSet<View>()
            for (k in rendererStates.keys) {
                val view = k as? View ?: continue
                if (view.isAttachedToWindow && view.isShown && view.width > 0 && view.height > 0) {
                    ordered += view
                }
            }
            for (view in knownRendererViews) {
                if (view.isAttachedToWindow && view.isShown && view.width > 0 && view.height > 0) {
                    ordered += view
                }
            }
            ordered.toList()
        }

    fun refreshAllVisibleRenderers(source: String = "manual") {
        mainHandler.post {
            val visibleViews = activeRendererViews()
            for (view in visibleViews) {
                applySubtitleBackgroundStyle(view)
                view.invalidate()
            }

            val snapshot = synchronized(rendererStates) {
                rendererStates.entries
                    .filter { (renderer, _) ->
                        val v = renderer as? View
                        v == null || (v.isAttachedToWindow && v.isShown)
                    }
                    .map { (renderer, state) -> renderer to state }
            }
            if (snapshot.isEmpty()) return@post

            val enabled = PolyglotRuntime.config.enabled
            for ((renderer, state) in snapshot) {
                if (state.normalizedText.isEmpty()) continue
                val replacement: CharSequence = if (enabled) {
                    formatCaption(state.normalizedText)
                } else {
                    state.normalizedText
                }
                invokeRenderer(renderer, state.method, replacement, source, state.normalizedText.length)
            }
        }
    }

    private fun installTimelineBuildHook(dexkit: DexKitSession): Boolean {
        val resolved = dexkit.resolveMethod("caption.timeline_build") { bridge ->
            bridge.findCaptionTimelineBuildMethod()
        } ?: run {
            logW(name, "Caption timeline builder not found")
            return false
        }
        val method = resolved.method

        tryHook(method, "caption timeline builder") { chain ->
            val result = chain.proceed()
            if (module.config.enabled) {
                val newCues = observeTimeline(result)
                // Only pre-translate a small lookahead window around current playback position (never dump 500+ cues!)
                scheduleLookaheadWindow(force = true, source = "timeline")
                logObservedCueCount(newCues.size, source = "timeline")
            }
            result
        } ?: return false

        val deoptimized = resolved.deoptimizeCallers(name)
        logD(name, "Hooked caption timeline builder: ${method.shortName()} (deoptimized $deoptimized caller(s))")
        return true
    }

    private fun installRenderTextHooks(dexkit: DexKitSession): Boolean {
        installSubtitleWindowHook(dexkit)

        val candidates = dexkit.resolveMethods(
            key = "caption.render_text",
            filter = { method ->
                View::class.java.isAssignableFrom(method.declaringClass) &&
                    method.declaringClass.hasInstanceFieldAssignableTo(Editable::class.java)
            },
        ) { bridge ->
            bridge.findCaptionRenderTextMethods()
        }

        var installed = 0
        for (resolved in candidates) {
            val method = resolved.method
            installDrawSpanGuardianIfNeeded(method.declaringClass)

            tryHook(method, "caption renderer") { chain ->
                if (applyingTranslatedText.get() == true) {
                    return@tryHook chain.proceed()
                }

                val thisObject = chain.thisObject ?: return@tryHook chain.proceed()
                if (!thisObject.javaClass.hasInstanceFieldAssignableTo(Editable::class.java)) {
                    return@tryHook chain.proceed()
                }

                val original = chain.getArg(0) as? CharSequence
                    ?: return@tryHook chain.proceed()
                val normalizedOriginal = CaptionCue.normalize(original.toString())

                // SubtitleWindowView uses a detached scratch `aucd` (`parent == null`) inside onMeasure()
                // to compute child widths/heights and window bounds. Format its text identically so the
                // window measures exact bilingual height/width, without polluting rendererStates or stats!
                val isDetachedScratch = (thisObject as? View)?.parent == null
                if (!module.config.enabled) {
                    if (!isDetachedScratch) {
                        if (normalizedOriginal.isEmpty()) {
                            clearRendererState(thisObject)
                        } else {
                            rememberRendererState(thisObject, method, normalizedOriginal, null)
                        }
                        (thisObject as? View)?.let { applySubtitleBackgroundStyle(it) }
                    }
                    return@tryHook chain.proceed()
                }
                if (isDetachedScratch) {
                    if (normalizedOriginal.isEmpty()) {
                        return@tryHook chain.proceed()
                    }
                    val formatted = formatCaption(normalizedOriginal, forYouTubeOverlay = false)
                    val hasRichSpans = formatted is Spanned &&
                        formatted.getSpans(0, formatted.length, Any::class.java).isNotEmpty()
                    return@tryHook if (!hasRichSpans && formatted.toString() == original.toString()) {
                        chain.proceed()
                    } else {
                        chain.proceed(arrayOf(formatted))
                    }
                }

                if (normalizedOriginal.isEmpty()) {
                    clearRendererState(thisObject)
                    return@tryHook chain.proceed()
                }

                if (session.observeRenderedText(original)) {
                    val count = renderDiagnosticCount.incrementAndGet()
                    if (count <= 5L || count % 25L == 0L) {
                        logI(
                            name,
                            "Render #$count len=${normalizedOriginal.length} known=${session.isKnownCueText(normalizedOriginal)} " +
                                "hasTrans=${session.translationFor(normalizedOriginal) != null} " +
                                "srcLang=${CaptionLanguageState.currentSourceLanguage()} " +
                                "mode=${PolyglotRuntime.config.learningMode}",
                        )
                    }
                }

                // Optional opt-in video word frequency tracking (default OFF to save RAM/IPC)
                if (PolyglotRuntime.config.wordStatsRecordingEnabled &&
                    !BilingualFormatter.isNonSpeechCue(normalizedOriginal)
                ) {
                    val deltaText = session.extractNewTextForWordStats(normalizedOriginal)
                    if (deltaText.isNotEmpty()) {
                        val lemmas = SubtitleCorpusAnalyzer.extractCueLemmas(deltaText)
                        if (lemmas.isNotEmpty()) {
                            PolyglotRuntime.wordStats.recordHostCueWords(
                                lemmas = lemmas,
                                videoTitle = MediaSessionHook.currentVideoTitle(),
                            )
                        }
                    }
                }

                // Trigger on-demand translation if missing + slide lookahead window forward
                ensureRenderedLineTranslationRequested(thisObject, normalizedOriginal)
                scheduleLookaheadWindow(force = false, source = "render_tick")

                val formatted = formatCaption(normalizedOriginal, forYouTubeOverlay = true)
                rememberRendererState(thisObject, method, normalizedOriginal, formatted)
                (thisObject as? View)?.let { applySubtitleBackgroundStyle(it) }

                val hasRichSpans = formatted is Spanned &&
                    formatted.getSpans(0, formatted.length, Any::class.java).isNotEmpty()
                if (!hasRichSpans && formatted.toString() == original.toString()) {
                    chain.proceed()
                } else {
                    val res = chain.proceed(arrayOf(formatted))
                    enforceSpansOnRenderer(thisObject, formatted)
                    res
                }
            } ?: continue

            val deoptimized = resolved.deoptimizeCallers(name)
            logD(name, "Hooked caption renderer: ${method.shortName()} (deoptimized $deoptimized caller(s))")
            installed++
        }

        if (installed == 0) {
            logW(name, "Caption renderer not found")
        }
        return installed > 0
    }

    /**
     * Hooks `SubtitleWindowView`'s snapshot update method (`j(SubtitleWindowSnapshot)`).
     *
     * YouTube splits multi-line cues into `visibleLines` (`e`) and `fullLayoutLines` (`d`), renders
     * each visible line in a separate `aucd`, and computes total window height strictly from its
     * detached scratch `aucd` measuring `fullLayoutLines`. By merging `visibleLines` into one unified
     * sentence and syncing `fullLayoutLines` to match:
     * 1. Multi-line English cues translate as ONE complete grammatical sentence (matching lookahead cache!).
     * 2. Only `f[0]` renders (zero duplicate lines or overlap between child[0] and child[1]).
     * 3. The scratch `aucd` measures the exact same bilingual string, eliminating bottom-line clipping
     *    on rolling/ASR/60-Minutes captions.
     */
    private fun installSubtitleWindowHook(dexkit: DexKitSession) {
        val resolved = dexkit.resolveMethod("caption.subtitle_window_update") { bridge ->
            runCatching {
                bridge.findMethod {
                    searchPackages("com.google.android.libraries.youtube.player.subtitles.ui")
                    matcher {
                        declaredClass(SUBTITLE_WINDOW_VIEW_CLASS)
                        returnType("void")
                        paramCount(1)
                    }
                }.firstOrNull { md ->
                    val pt = md.paramTypeNames.firstOrNull().orEmpty()
                    md.isMethod &&
                        !Modifier.isStatic(md.modifiers) &&
                        !Modifier.isAbstract(md.modifiers) &&
                        pt.isNotEmpty() &&
                        pt !in PRIMITIVE_TYPES &&
                        !pt.startsWith("android.") &&
                        !pt.startsWith("java.")
                }
            }.getOrNull()
        } ?: run {
            logW(name, "SubtitleWindowView snapshot update method not found")
            return
        }

        val method = resolved.method
        runCatching {
            hookAfter(method) { chain, _ ->
                if (!module.config.enabled) return@hookAfter
                val windowView = chain.thisObject ?: return@hookAfter
                unifySubtitleWindowLines(windowView)
            }
            val deopt = resolved.deoptimizeCallers(name)
            logI(name, "Hooked SubtitleWindowView snapshot updater: ${method.shortName()} (deoptimized $deopt caller(s))")
        }.onFailure { e ->
            logW(name, "Unable to hook SubtitleWindowView snapshot updater", e)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun unifySubtitleWindowLines(windowView: Any) {
        val listFields = listFieldsFor(windowView.javaClass)
        val charSeqLists = ArrayList<Pair<MutableList<Any?>, String>>(2)
        for (field in listFields) {
            val list = runCatching { field.get(windowView) as? MutableList<Any?> }.getOrNull() ?: continue
            if (list.isEmpty()) continue
            if (list.first() !is CharSequence) continue
            val joined = CaptionCue.normalize(
                list.mapNotNull { (it as? CharSequence)?.toString() }
                    .map { CaptionCue.normalize(it) }
                    .filter { it.isNotEmpty() }
                    .joinToString(" "),
            )
            if (joined.isNotEmpty()) {
                charSeqLists += list to joined
            }
        }

        // Only unify when BOTH visibleLines (e) and fullLayoutLines (d) are non-empty so we never
        // prematurely reveal hidden text when visibleLines is intentionally empty.
        if (charSeqLists.size < 2) return

        // On rolling/karaoke captions, visibleLines (e) is a prefix (shorter or equal) of fullLayoutLines (d).
        val sortedByLen = charSeqLists.sortedBy { it.second.length }
        val mergedVisible = sortedByLen.first().second
        val mergedFull = sortedByLen.last().second

        if (mergedFull.length > mergedVisible.length) {
            // Pre-translate the full upcoming rolling line so it's ready as soon as words finish appearing
            requestTranslation(mergedFull, source = "window_full", priority = TranslationManager.Priority.IMMEDIATE)
        }

        for ((list, _) in charSeqLists) {
            runCatching {
                list.clear()
                list.add(mergedVisible)
            }
        }
    }

    private fun listFieldsFor(clazz: Class<*>): List<Field> =
        listFieldsCache.getOrPut(clazz) {
            val out = ArrayList<Field>()
            var cur: Class<*>? = clazz
            while (cur != null && cur != ViewGroup::class.java && cur != View::class.java) {
                for (f in cur.declaredFields) {
                    if (!Modifier.isStatic(f.modifiers) && List::class.java.isAssignableFrom(f.type)) {
                        f.isAccessible = true
                        out += f
                    }
                }
                cur = cur.superclass
            }
            out
        }

    /**
     * Hooks `onDraw(Canvas)` on YouTube's custom `SubtitleLineView` (`aucd`) so that if any
     * host caption-style method (`setTextColor`, etc.) strips spans or attaches an overriding
     * full-line `ForegroundColorSpan` after `aucd.g(CharSequence)`, our `SubtitleColorSpan`s
     * are restored right before `StaticLayout.draw(canvas)` paints the text.
     */
    private fun installDrawSpanGuardianIfNeeded(rendererClass: Class<*>) {
        if (!drawGuardedClasses.add(rendererClass)) return

        // Hook renderer's own setBackgroundColor(int) if it overrides View.setBackgroundColor
        // (YouTube's SubtitleLineView `aucd` uses setBackgroundColor(int) to paint line-fitted backgrounds).
        var bgCur: Class<*>? = rendererClass
        var bgMethod: Method? = null
        while (bgCur != null && bgCur != View::class.java) {
            bgMethod = runCatching {
                bgCur.getDeclaredMethod("setBackgroundColor", Integer.TYPE).apply { isAccessible = true }
            }.getOrNull()
            if (bgMethod != null) break
            bgCur = bgCur.superclass
        }
        if (bgMethod != null) {
            customBgOverrideClasses.add(rendererClass)
            runCatching {
                hook(bgMethod) { chain ->
                    val view = chain.thisObject as? View ?: return@hook chain.proceed()
                    val incomingColor = chain.getArg(0) as? Int ?: return@hook chain.proceed()
                    if (applyingCustomBg.get() == true) {
                        return@hook chain.proceed()
                    }
                    synchronized(rendererStates) {
                        originalRendererBgColors[view] = incomingColor
                    }
                    val cfg = PolyglotRuntime.config
                    if (cfg.enabled && cfg.hasCustomSubtitleBg()) {
                        val customArgb = cfg.subtitleBgArgb()
                        if (customArgb != null) {
                            synchronized(rendererStates) {
                                appliedRendererBgArgb[view] = customArgb
                            }
                            return@hook chain.proceed(arrayOf(customArgb))
                        }
                    }
                    synchronized(rendererStates) {
                        appliedRendererBgArgb.remove(view)
                    }
                    chain.proceed()
                }
                logD(name, "Installed subtitle background guardian on ${bgMethod.shortName()}")
            }.onFailure { e ->
                customBgOverrideClasses.remove(rendererClass)
                logW(name, "Unable to hook setBackgroundColor on ${rendererClass.name}", e)
            }
        }

        var cur: Class<*>? = rendererClass
        var onDrawMethod: Method? = null
        while (cur != null && cur != View::class.java) {
            onDrawMethod = runCatching {
                cur.getDeclaredMethod("onDraw", Canvas::class.java).apply { isAccessible = true }
            }.getOrNull()
            if (onDrawMethod != null) break
            cur = cur.superclass
        }
        if (onDrawMethod == null) return

        runCatching {
            hookBefore(onDrawMethod) { chain ->
                val view = chain.thisObject as? View
                if (view != null && view.isAttachedToWindow && view.parent != null) {
                    synchronized(rendererStates) {
                        knownRendererViews.add(view)
                    }
                }
                if (!PolyglotRuntime.config.enabled) {
                    if (view != null) applySubtitleBackgroundStyle(view)
                    return@hookBefore
                }
                val renderer = chain.thisObject ?: return@hookBefore
                if (view != null) {
                    applySubtitleBackgroundStyle(view)
                }
                val formatted = synchronized(rendererStates) {
                    rendererStates[renderer]?.lastFormatted
                } ?: return@hookBefore
                enforceSpansOnRenderer(renderer, formatted)
            }
            logD(name, "Installed draw-time span guardian on ${onDrawMethod.shortName()}")
        }.onFailure { e ->
            logW(name, "Unable to install draw-time span guardian on ${rendererClass.name}", e)
        }
    }

    private fun applySubtitleBackgroundStyle(view: View) {
        if (view.parent == null) return
        val cfg = PolyglotRuntime.config
        val customArgb = if (cfg.enabled && cfg.hasCustomSubtitleBg()) cfg.subtitleBgArgb() else null
        val overridesBgMethod = customBgOverrideClasses.contains(view.javaClass)

        if (customArgb != null) {
            val prevApplied = synchronized(rendererStates) { appliedRendererBgArgb[view] }
            if (prevApplied != customArgb) {
                synchronized(rendererStates) {
                    if (!originalRendererBgDrawables.containsKey(view)) {
                        originalRendererBgDrawables[view] = view.background
                    }
                    appliedRendererBgArgb[view] = customArgb
                }
                if (overridesBgMethod) {
                    runCatching {
                        applyingCustomBg.set(true)
                        view.setBackgroundColor(customArgb)
                    }.also {
                        applyingCustomBg.set(false)
                    }
                } else {
                    if (Color.alpha(customArgb) == 0) {
                        view.background = null
                    } else {
                        val radius = TypedValue.applyDimension(
                            TypedValue.COMPLEX_UNIT_DIP,
                            6f,
                            view.resources.displayMetrics,
                        )
                        view.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = radius
                            setColor(customArgb)
                        }
                    }
                }
            }

            // Ensure parent SubtitleWindowView doesn't draw a duplicate opaque black box behind our custom line bg
            val parentView = view.parent as? View
            if (parentView != null && parentView.javaClass.name == SUBTITLE_WINDOW_VIEW_CLASS) {
                val pBg = parentView.background
                if (pBg != null && (pBg !is ColorDrawable || pBg.color != Color.TRANSPARENT)) {
                    synchronized(rendererStates) {
                        if (!originalWindowBgDrawables.containsKey(parentView)) {
                            originalWindowBgDrawables[parentView] = pBg
                        }
                    }
                    parentView.background = null
                }
            }
        } else {
            val hadCustom = synchronized(rendererStates) { appliedRendererBgArgb.remove(view) != null }
            if (hadCustom) {
                if (overridesBgMethod) {
                    val origColor = synchronized(rendererStates) { originalRendererBgColors[view] }
                    if (origColor != null) {
                        runCatching {
                            applyingCustomBg.set(true)
                            view.setBackgroundColor(origColor)
                        }.also {
                            applyingCustomBg.set(false)
                        }
                    }
                } else {
                    val hasOrig = synchronized(rendererStates) { originalRendererBgDrawables.containsKey(view) }
                    if (hasOrig) {
                        val origDrawable = synchronized(rendererStates) { originalRendererBgDrawables.remove(view) }
                        view.background = origDrawable
                    }
                }
            }
            val parentView = view.parent as? View
            if (parentView != null && parentView.javaClass.name == SUBTITLE_WINDOW_VIEW_CLASS) {
                val hasOrigParent = synchronized(rendererStates) { originalWindowBgDrawables.containsKey(parentView) }
                if (hasOrigParent) {
                    val origParentBg = synchronized(rendererStates) { originalWindowBgDrawables.remove(parentView) }
                    parentView.background = origParentBg
                }
            }
        }
    }

    private fun enforceSpansOnRenderer(renderer: Any, formatted: CharSequence) {
        val spanned = formatted as? Spanned ?: return
        if (spanned.isEmpty()) return
        val colorSpans = spanned.getSpans(0, spanned.length, SubtitleColorSpan::class.java)
        val origSpans = spanned.getSpans(0, spanned.length, OriginalSentenceSpan::class.java)
        val vocabSpans = spanned.getSpans(0, spanned.length, VocabMatchSpan::class.java)
        val maskSpans = spanned.getSpans(0, spanned.length, MaskedTranslationSpan::class.java)
        if (colorSpans.isEmpty() && origSpans.isEmpty() && vocabSpans.isEmpty() && maskSpans.isEmpty()) {
            return
        }

        val targetStr = spanned.toString()
        val fields = editableFieldsFor(renderer.javaClass)
        for (field in fields) {
            val editable = runCatching { field.get(renderer) as? Spannable }.getOrNull() ?: continue
            if (editable.length != spanned.length || editable.toString() != targetStr) continue

            // Remove any host-applied ForegroundColorSpan that would override our SubtitleColorSpans
            val hostFgSpans = editable.getSpans(0, editable.length, ForegroundColorSpan::class.java)
            if (hostFgSpans.isNotEmpty()) {
                for (fg in hostFgSpans) {
                    runCatching { editable.removeSpan(fg) }
                }
            }

            val existingColors = editable.getSpans(0, editable.length, SubtitleColorSpan::class.java)
            val colorsMatch = existingColors.size == colorSpans.size &&
                colorSpans.all { cs ->
                    val s = spanned.getSpanStart(cs)
                    val e = spanned.getSpanEnd(cs)
                    existingColors.any { ex ->
                        ex.color == cs.color &&
                            editable.getSpanStart(ex) == s &&
                            editable.getSpanEnd(ex) == e
                    }
                }
            if (!colorsMatch) {
                for (old in existingColors) {
                    runCatching { editable.removeSpan(old) }
                }
                for (cs in colorSpans) {
                    val s = spanned.getSpanStart(cs)
                    val e = spanned.getSpanEnd(cs)
                    if (s >= 0 && e > s && e <= editable.length) {
                        runCatching {
                            editable.setSpan(SubtitleColorSpan(cs.color), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                    }
                }
            }

            if (origSpans.isNotEmpty() && editable.getSpans(0, editable.length, OriginalSentenceSpan::class.java).isEmpty()) {
                for (os in origSpans) {
                    val s = spanned.getSpanStart(os)
                    val e = spanned.getSpanEnd(os)
                    if (s >= 0 && e > s && e <= editable.length) {
                        runCatching { editable.setSpan(os, s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
                    }
                }
            }

            if (vocabSpans.isNotEmpty() && editable.getSpans(0, editable.length, VocabMatchSpan::class.java).isEmpty()) {
                for (vs in vocabSpans) {
                    val s = spanned.getSpanStart(vs)
                    val e = spanned.getSpanEnd(vs)
                    if (s >= 0 && e > s && e <= editable.length) {
                        runCatching { editable.setSpan(vs, s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
                    }
                }
            }

            if (maskSpans.isNotEmpty() && editable.getSpans(0, editable.length, MaskedTranslationSpan::class.java).isEmpty()) {
                for (ms in maskSpans) {
                    val s = spanned.getSpanStart(ms)
                    val e = spanned.getSpanEnd(ms)
                    if (s >= 0 && e > s && e <= editable.length) {
                        runCatching { editable.setSpan(ms, s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
                    }
                }
            }
        }
    }

    private fun editableFieldsFor(clazz: Class<*>): List<Field> =
        editableFieldsCache.getOrPut(clazz) {
            val list = ArrayList<Field>()
            var cur: Class<*>? = clazz
            while (cur != null && cur != View::class.java) {
                for (f in cur.declaredFields) {
                    if (!Modifier.isStatic(f.modifiers) && Spannable::class.java.isAssignableFrom(f.type)) {
                        f.isAccessible = true
                        list += f
                    }
                }
                cur = cur.superclass
            }
            list
        }

    private fun ensureRenderedLineTranslationRequested(renderer: Any, normalizedText: String) {
        if (PolyglotRuntime.config.learningMode == ConfigManager.LEARNING_SEMI_IMMERSIVE) return
        if (BilingualFormatter.isNonSpeechCue(normalizedText)) return
        if (session.hasExactTranslation(normalizedText)) return

        // Known full cue from timeline or overlay: request immediately at highest priority!
        if (session.isKnownCueText(normalizedText)) {
            cancelPendingAsrDebounce(renderer)
            requestTranslation(
                text = normalizedText,
                source = "render_exact",
                priority = TranslationManager.Priority.IMMEDIATE,
            )
            return
        }

        // Rolling ASR / live streaming line:
        // Never starve rapid word-by-word updates! Fire immediately on leading edge when the
        // renderer has waited >= ASR_THROTTLE_MS (and has meaningful text), AND keep a short
        // trailing debounce so the completed final line is always translated cleanly.
        val now = SystemClock.uptimeMillis()
        val lastFired = synchronized(rendererStates) { lastAsrDispatchMs[renderer] ?: 0L }
        val wordCount = normalizedText.count { it == ' ' } + 1
        if (normalizedText.length >= 8 && wordCount >= 2 && now - lastFired >= ASR_THROTTLE_MS) {
            synchronized(rendererStates) { lastAsrDispatchMs[renderer] = now }
            requestTranslation(
                text = normalizedText,
                source = "render_asr_live",
                priority = TranslationManager.Priority.IMMEDIATE,
            )
        }

        cancelPendingAsrDebounce(renderer)
        val weakRenderer = WeakReference(renderer)
        val task = Runnable {
            val target = weakRenderer.get() ?: return@Runnable
            val stillCurrent = synchronized(rendererStates) {
                pendingAsrRunnables.remove(target)
                rendererStates[target]?.normalizedText == normalizedText
            }
            if (stillCurrent && !session.hasExactTranslation(normalizedText)) {
                synchronized(rendererStates) { lastAsrDispatchMs[target] = SystemClock.uptimeMillis() }
                requestTranslation(
                    text = normalizedText,
                    source = "render_asr",
                    priority = TranslationManager.Priority.IMMEDIATE,
                )
            }
        }
        synchronized(rendererStates) {
            pendingAsrRunnables[renderer] = task
        }
        mainHandler.postDelayed(task, ASR_DEBOUNCE_MS)
    }

    private fun cancelPendingAsrDebounce(renderer: Any) {
        val prev = synchronized(rendererStates) {
            pendingAsrRunnables.remove(renderer)
        }
        if (prev != null) {
            mainHandler.removeCallbacks(prev)
        }
    }

    private fun installCaptionLanguageHooks(dexkit: DexKitSession): Boolean {
        val candidates = dexkit.resolveMethods("caption.track_state") { bridge ->
            val trackClassName = bridge.findCaptionTrackClassName() ?: run {
                logW(name, "Caption track class not found")
                return@resolveMethods emptyList()
            }
            bridge.findCaptionTrackStateMethods(trackClassName)
        }

        if (candidates.isEmpty()) {
            logW(name, "Caption language methods not found")
            return false
        }

        var installed = 0
        for (resolved in candidates) {
            val method = resolved.method
            tryHook(method, "caption language tracker") { chain ->
                observeCaptionTrack(chain.getArg(0), "${method.shortName()} arg0")
                chain.proceed()
            } ?: continue

            resolved.deoptimizeCallers(name)
            installed++
        }

        logD(name, "Hooked caption language trackers: $installed")
        return installed > 0
    }

    private fun installOverlayUpdateHooks(dexkit: DexKitSession): Boolean {
        val candidates = dexkit.resolveMethods(
            key = "caption.overlay_update",
            filter = { method ->
                View::class.java.isAssignableFrom(method.declaringClass) &&
                    method.declaringClass.hasInstanceFieldAssignableTo(SparseArray::class.java)
            },
        ) { bridge ->
            bridge.findCaptionOverlayUpdateMethods()
        }

        var installed = 0
        for (resolved in candidates) {
            val method = resolved.method
            tryHook(method, "caption overlay update") { chain ->
                if (module.config.enabled) {
                    val activeCues = extractOverlayCueList(chain.getArg(0))
                    val newlyAdded = session.observeActiveOverlayCues(activeCues)
                    // Translate all currently active overlay cues at IMMEDIATE priority!
                    for (cue in activeCues) {
                        requestTranslation(
                            text = cue.text,
                            source = "overlay",
                            priority = TranslationManager.Priority.IMMEDIATE,
                        )
                    }
                    scheduleLookaheadWindow(force = false, source = "overlay")
                    logObservedCueCount(newlyAdded.size, source = "overlay")
                }
                chain.proceed()
            } ?: continue

            val deoptimized = resolved.deoptimizeCallers(name)
            logD(name, "Hooked caption overlay update: ${method.shortName()} (deoptimized $deoptimized caller(s))")
            installed++
        }

        if (installed == 0) {
            logW(name, "Caption overlay update methods not found")
        }
        return installed > 0
    }

    private fun observeTimeline(result: Any?): List<CaptionCue> {
        if (result == null) return emptyList()

        val lists = result.instanceFieldValues()
            .filterIsInstance<List<*>>()
            .filter { it.isNotEmpty() }
        val texts = lists.firstOrNull { list -> list.any { it is CharSequence } } ?: return emptyList()
        val timeLists = lists.filter { list -> list.all { it is Number } }
        if (timeLists.size < 2) return emptyList()

        val (starts, ends) = orderedTimelineTimeLists(timeLists[0], timeLists[1])

        val size = minOf(starts.size, ends.size, texts.size)
        if (size == 0) return emptyList()

        val cues = ArrayList<CaptionCue>(size)
        for (index in 0 until size) {
            val text = texts[index] as? CharSequence ?: continue
            val normalized = CaptionCue.normalize(text.toString())
            if (normalized.isEmpty()) continue

            cues.add(
                CaptionCue(
                    videoId = "",
                    startMs = (starts[index] as? Number)?.toLong() ?: CaptionCue.UNKNOWN_TIME_MS,
                    endMs = (ends[index] as? Number)?.toLong() ?: CaptionCue.UNKNOWN_TIME_MS,
                    text = normalized,
                ),
            )
        }
        return session.replaceOrObserveTimeline(cues)
    }

    private fun extractOverlayCueList(arg: Any?): List<CaptionCue> {
        val list = arg as? List<*> ?: return emptyList()
        val out = ArrayList<CaptionCue>(list.size * 2)
        for (item in list) {
            if (item == null) continue
            item.appendOverlayCues(out)
        }
        return out
    }

    private fun Any.appendOverlayCues(out: MutableList<CaptionCue>) {
        val rawText = instanceFieldValues()
            .filterIsInstance<CharSequence>()
            .map { it.toString() }
            .filter { CaptionCue.normalize(it).isNotEmpty() }
            .maxByOrNull { it.length }
            ?: return

        val startMs = firstInstanceFieldValue<Long>() ?: CaptionCue.UNKNOWN_TIME_MS
        val windowId = firstInstanceFieldValue<Int>() ?: CaptionCue.UNKNOWN_WINDOW_ID
        val fullNorm = CaptionCue.normalize(rawText)
        if (fullNorm.isNotEmpty()) {
            out += CaptionCue(
                videoId = "",
                startMs = startMs,
                endMs = CaptionCue.UNKNOWN_TIME_MS,
                text = fullNorm,
                windowId = windowId,
            )
        }

        // For multi-line rolling/CEA-608 snapshots ("line1\nline2"), also observe each individual
        // line so single-line `aucd.g(line)` hits an immediate cached translation without waiting.
        if ('\n' in rawText) {
            val lines = rawText.split('\n')
                .map { CaptionCue.normalize(it) }
                .filter { it.length >= 4 && it != fullNorm }
                .distinct()
            if (lines.size in 1..3) {
                for (line in lines) {
                    out += CaptionCue(
                        videoId = "",
                        startMs = startMs,
                        endMs = CaptionCue.UNKNOWN_TIME_MS,
                        text = line,
                        windowId = windowId,
                    )
                }
            }
        }
    }

    private fun orderedTimelineTimeLists(first: List<*>, second: List<*>): Pair<List<*>, List<*>> {
        val comparableSize = minOf(first.size, second.size)
        var firstBeforeSecond = 0
        var secondBeforeFirst = 0
        for (index in 0 until comparableSize) {
            val a = (first[index] as? Number)?.toLong() ?: continue
            val b = (second[index] as? Number)?.toLong() ?: continue
            if (a <= b) firstBeforeSecond++ else secondBeforeFirst++
        }
        return if (firstBeforeSecond >= secondBeforeFirst) {
            first to second
        } else {
            second to first
        }
    }

    private inline fun <reified T> Any.firstInstanceFieldValue(): T? =
        instanceFieldValues().firstNotNullOfOrNull { it as? T }

    private fun Any.instanceFieldValues(): List<Any?> {
        val values = ArrayList<Any?>()
        var clazz: Class<*>? = javaClass
        while (clazz != null) {
            for (field in clazz.declaredFields) {
                if (Modifier.isStatic(field.modifiers)) continue
                values += field.getValueOrNull(this)
            }
            clazz = clazz.superclass
        }
        return values
    }

    private fun Field.getValueOrNull(instance: Any): Any? =
        runCatching {
            isAccessible = true
            get(instance)
        }.getOrNull()

    private fun Class<*>.hasInstanceFieldAssignableTo(type: Class<*>): Boolean {
        var clazz: Class<*>? = this
        while (clazz != null) {
            for (field in clazz.declaredFields) {
                if (!Modifier.isStatic(field.modifiers) && type.isAssignableFrom(field.type)) {
                    return true
                }
            }
            clazz = clazz.superclass
        }
        return false
    }

    private fun logObservedCueCount(newCueCount: Int, source: String) {
        if (newCueCount <= 0) return

        val total = session.observedCueCount()
        if (total <= 3 || (source == "timeline" && newCueCount >= 5)) {
            logI(name, "Observed $newCueCount new caption cue(s) from $source, total=$total")
        }
    }

    private fun scheduleLookaheadWindow(force: Boolean, source: String) {
        val cfg = PolyglotRuntime.config
        if (!cfg.enabled || cfg.learningMode == ConfigManager.LEARNING_SEMI_IMMERSIVE) return
        val now = SystemClock.uptimeMillis()
        if (!force && now - lastLookaheadScheduleMs < 1_500L) return
        lastLookaheadScheduleMs = now

        val posMs = MediaSessionHook.currentPositionMs()
        val windowTexts = session.lookaheadUntranslatedCues(posMs, windowAhead = 12)
        for (txt in windowTexts) {
            requestTranslation(
                text = txt,
                source = source,
                priority = TranslationManager.Priority.LOOKAHEAD,
            )
        }
    }

    private fun requestTranslation(
        text: String,
        source: String,
        priority: TranslationManager.Priority,
    ) {
        if (PolyglotRuntime.config.learningMode == ConfigManager.LEARNING_SEMI_IMMERSIVE) return
        val normalized = CaptionCue.normalize(text)
        if (normalized.isEmpty() || BilingualFormatter.isNonSpeechCue(normalized)) return
        if (session.hasExactTranslation(normalized)) return

        val sourceLanguage = CaptionLanguageState.currentSourceLanguage()
        TranslationManager.translateAsync(
            text = normalized,
            context = "YouTube subtitle $source",
            sourceLanguage = sourceLanguage,
            priority = priority,
        ) { original, translated ->
            session.putTranslation(original, translated)
            logV(name, "Translated caption from $source, sourceLanguage=$sourceLanguage, length=${original.length}")
            refreshVisibleRenderers(original, source)
        }
    }

    private fun observeCaptionTrack(track: Any?, source: String) {
        val update = CaptionLanguageState.observeCaptionTrack(track, source)
        if (!update.languageChanged && !update.trackChanged) return

        if (PolyglotRuntime.config.wordStatsRecordingEnabled) {
            PolyglotRuntime.wordStats.flushHostPendingAsync(clearVideoTitle = false)
        }
        TranslationManager.cancelPendingAndBumpGeneration()
        if (update.languageChanged) {
            session.clear()
        } else {
            session.resetVideoTimeline()
        }
        MediaSessionHook.setLoopCue(null)
        synchronized(rendererStates) {
            rendererStates.clear()
            pendingAsrRunnables.values.forEach { mainHandler.removeCallbacks(it) }
            pendingAsrRunnables.clear()
            lastAsrDispatchMs.clear()
        }
        rendererSequence.set(0L)
        renderDiagnosticCount.set(0L)
    }

    private fun clearRendererState(renderer: Any) {
        cancelPendingAsrDebounce(renderer)
        synchronized(rendererStates) {
            rendererStates.remove(renderer)
        }
    }

    private fun rememberRendererState(
        renderer: Any,
        method: Method,
        normalizedText: String,
        lastFormatted: CharSequence?,
    ) {
        if (normalizedText.isEmpty()) return

        synchronized(rendererStates) {
            if (renderer is View && renderer.parent != null) {
                knownRendererViews.add(renderer)
            }
            rendererStates[renderer] = RendererState(
                method = method,
                normalizedText = normalizedText,
                lastFormatted = lastFormatted,
                sequence = rendererSequence.incrementAndGet(),
                updatedAtMs = System.currentTimeMillis(),
            )
        }
    }

    private fun refreshVisibleRenderers(original: String, source: String) {
        val normalized = CaptionCue.normalize(original)
        if (normalized.isEmpty()) return

        mainHandler.post {
            val now = System.currentTimeMillis()
            val snapshot = synchronized(rendererStates) {
                rendererStates.entries
                    .filter { (renderer, state) ->
                        val v = renderer as? View
                        val alive = v == null || (v.isAttachedToWindow && v.isShown)
                        alive && now - state.updatedAtMs <= RENDERER_STATE_TTL_MS
                    }
                    .map { (renderer, state) -> renderer to state }
            }
            if (snapshot.isEmpty()) return@post

            val formatted = formatCaption(normalized)
            val hasRichSpans = formatted is Spanned &&
                formatted.getSpans(0, formatted.length, Any::class.java).isNotEmpty()
            if (!hasRichSpans && formatted.toString() == normalized) return@post

            // 1. Exact single-renderer match (plus rolling ASR prefix match if line grew while HTTP was in flight)
            val exactTargets = snapshot.filter { (_, state) -> state.normalizedText == normalized }
            if (exactTargets.isNotEmpty()) {
                for ((renderer, state) in exactTargets) {
                    invokeRenderer(renderer, state.method, formatted, source, normalized.length)
                }
                return@post
            }

            val growingTargets = snapshot.filter { (_, state) ->
                state.normalizedText.length > normalized.length &&
                    state.normalizedText.startsWith(normalized, ignoreCase = true) &&
                    normalized.length * 100 >= state.normalizedText.length * 60
            }
            if (growingTargets.isNotEmpty()) {
                for ((renderer, state) in growingTargets) {
                    val liveFormatted = formatCaption(state.normalizedText)
                    invokeRenderer(renderer, state.method, liveFormatted, "${source}_prefix", state.normalizedText.length)
                }
            }
        }
    }

    private fun invokeRenderer(
        renderer: Any,
        method: Method,
        text: CharSequence,
        source: String,
        originalLength: Int,
    ) {
        synchronized(rendererStates) {
            val prev = rendererStates[renderer]
            if (prev != null) {
                rendererStates[renderer] = prev.copy(lastFormatted = text)
            }
        }
        runCatching {
            applyingTranslatedText.set(true)
            method.invoke(renderer, text)
            if (PolyglotRuntime.config.enabled) {
                enforceSpansOnRenderer(renderer, text)
            } else {
                clearCustomSpansOnRenderer(renderer)
            }
            // Trigger parent SubtitleWindowView.onMeasure() so the window expands to the new bilingual height/width
            (renderer as? View)?.parent?.let { p ->
                p.requestLayout()
                if (p is View) p.invalidate()
            }
        }.onSuccess {
            if (text.isNotEmpty()) {
                logV(name, "Refreshed visible caption from $source, length=$originalLength")
            }
        }.onFailure { e ->
            logW(name, "Unable to refresh visible caption", e)
        }.also {
            applyingTranslatedText.set(false)
        }
    }

    private fun clearCustomSpansOnRenderer(renderer: Any) {
        val fields = editableFieldsFor(renderer.javaClass)
        for (field in fields) {
            val editable = runCatching { field.get(renderer) as? Spannable }.getOrNull() ?: continue
            for (span in editable.getSpans(0, editable.length, SubtitleColorSpan::class.java)) {
                runCatching { editable.removeSpan(span) }
            }
            for (span in editable.getSpans(0, editable.length, OriginalSentenceSpan::class.java)) {
                runCatching { editable.removeSpan(span) }
            }
            for (span in editable.getSpans(0, editable.length, VocabMatchSpan::class.java)) {
                runCatching { editable.removeSpan(span) }
            }
            for (span in editable.getSpans(0, editable.length, MaskedTranslationSpan::class.java)) {
                runCatching { editable.removeSpan(span) }
            }
        }
    }

    private fun tryHook(
        method: Method,
        target: String,
        hooker: XposedInterface.Hooker,
    ): XposedInterface.HookHandle? =
        runCatching { hook(method, hooker) }
            .onFailure { e -> logW(name, "Unable to hook $target: ${method.shortName()}", e) }
            .getOrNull()

    private fun Executable.shortName(): String =
        "${declaringClass.name}#$name(${parameterTypes.joinToString { it.simpleName }})"

    private fun Executable.stableId(): String =
        "${declaringClass.name}#$name#${parameterTypes.joinToString { it.name }}"

    private fun DexKitBridge.findCaptionTimelineBuildMethod(): MethodData? {
        val addLineMethod = findMethod {
            matcher {
                returnType("void")
                paramTypes("java.lang.CharSequence", "long", "long")
                usingEqStrings(NON_DECREASING_SUBTITLE_TIME_ERROR)
            }
        }.singleOrNull()

        val builderClass = addLineMethod?.declaredClass ?: return null
        val candidates = builderClass.methods.filter { method ->
            method.isMethod &&
                method.paramCount == 0 &&
                method.returnTypeName != "void" &&
                method.returnType?.hasAtLeastListFields(count = 3) == true
        }

        return candidates.singleOrNull() ?: candidates.firstOrNull()
    }

    private fun ClassData.hasAtLeastListFields(count: Int): Boolean =
        fields.count { !Modifier.isStatic(it.modifiers) && it.typeName == "java.util.List" } >= count

    private fun ClassData.hasInstanceFieldTypeInHierarchy(typeName: String): Boolean {
        var clazz: ClassData? = this
        while (clazz != null) {
            if (clazz.fields.any { !Modifier.isStatic(it.modifiers) && it.typeName == typeName }) {
                return true
            }
            clazz = clazz.superClass
        }
        return false
    }

    private fun ClassData.hasSuperClass(className: String): Boolean {
        var clazz: ClassData? = this
        while (clazz != null) {
            if (clazz.name == className) {
                return true
            }
            clazz = clazz.superClass
        }
        return false
    }

    private fun DexKitBridge.findCaptionRenderTextMethods(): List<MethodData> =
        findMethod {
            matcher {
                returnType("void")
                paramTypes("java.lang.CharSequence")
            }
        }.filter { method ->
            method.isMethod &&
                !Modifier.isAbstract(method.modifiers) &&
                !Modifier.isNative(method.modifiers) &&
                method.declaredClass?.hasInstanceFieldTypeInHierarchy(EDITABLE_TYPE) == true
        }

    private fun DexKitBridge.findCaptionOverlayUpdateMethods(): List<MethodData> =
        findMethod {
            matcher {
                returnType("void")
                paramTypes("java.util.List")
            }
        }.filter { method ->
            val declaredClass = method.declaredClass
            method.isMethod &&
                !Modifier.isAbstract(method.modifiers) &&
                !Modifier.isNative(method.modifiers) &&
                declaredClass != null &&
                !declaredClass.hasSuperClass(LITHO_COMPONENT_HOST_TYPE) &&
                declaredClass.hasInstanceFieldTypeInHierarchy(SPARSE_ARRAY_TYPE)
        }

    private fun DexKitBridge.findCaptionTrackClassName(): String? =
        findMethod {
            matcher {
                returnType("boolean")
                usingEqStrings(AUTO_TRANSLATE_CAPTIONS_OPTION)
            }
        }.singleOrNull { method -> method.isMethod && method.paramCount == 0 }
            ?.let { runCatching { it.toMethod() }.getOrNull() }
            ?.declaringClass
            ?.name

    private fun DexKitBridge.findCaptionTrackStateMethods(trackClassName: String): List<MethodData> =
        findMethod {
            matcher {
                returnType("void")
                paramTypes(trackClassName)
                usingEqStrings(MENU_ITEM_CAPTIONS_KEY)
            }
        }.filter { method ->
            method.isMethod &&
                !Modifier.isAbstract(method.modifiers) &&
                !Modifier.isNative(method.modifiers)
        }

    private const val NON_DECREASING_SUBTITLE_TIME_ERROR =
        "subtitles are not given in non-decreasing start time order"
    private const val AUTO_TRANSLATE_CAPTIONS_OPTION = "AUTO_TRANSLATE_CAPTIONS_OPTION"
    private const val MENU_ITEM_CAPTIONS_KEY = "menu_item_captions"
    private const val EDITABLE_TYPE = "android.text.Editable"
    private const val SPARSE_ARRAY_TYPE = "android.util.SparseArray"
    private const val LITHO_COMPONENT_HOST_TYPE = "com.facebook.litho.ComponentHost"
    private const val RENDERER_STATE_TTL_MS = 10_000L
    private const val ASR_DEBOUNCE_MS = 160L
    private const val ASR_THROTTLE_MS = 380L
    private const val SUBTITLE_WINDOW_VIEW_CLASS =
        "com.google.android.libraries.youtube.player.subtitles.ui.SubtitleWindowView"
    private val PRIMITIVE_TYPES = setOf("boolean", "byte", "char", "short", "int", "long", "float", "double")

    private data class RendererState(
        val method: Method,
        val normalizedText: String,
        val lastFormatted: CharSequence?,
        val sequence: Long,
        val updatedAtMs: Long,
    )
}
