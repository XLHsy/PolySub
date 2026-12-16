package icu.nullptr.polyglot.youtube

import android.app.Activity
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.SystemClock
import android.text.Editable
import android.text.Spanned
import android.text.StaticLayout
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ListView
import android.widget.ScrollView
import icu.nullptr.polyglot.captions.MaskedTranslationSpan
import icu.nullptr.polyglot.captions.OriginalSentenceSpan
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.util.hook
import icu.nullptr.polyglot.util.hookAfter
import icu.nullptr.polyglot.util.hookBefore
import icu.nullptr.polyglot.util.logD
import icu.nullptr.polyglot.youtube.ui.TranscriptDialog
import icu.nullptr.polyglot.youtube.ui.WordCardDialog
import org.luckypray.dexkit.DexKitBridge
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.hypot

object CaptionTouchHook : BaseHook {
    override val name = "CaptionTouchHook"
    override val totalHooks = 1

    private data class FieldCache(
        val editableFields: List<Field>,
        val layoutFields: List<Field>,
    )

    private sealed interface TapTarget {
        data class MaskedLine(val normalizedOriginal: String) : TapTarget
        data class EnglishWord(val word: String, val sentence: String) : TapTarget
    }

    private data class PendingTap(
        val downX: Float,
        val downY: Float,
        val downTimeMs: Long,
        val target: TapTarget,
    )

    private val fieldCacheByClass = ConcurrentHashMap<Class<*>, FieldCache>()
    private var pendingTap: PendingTap? = null
    private var activeInjectedControl: View? = null
    private var controlDownRawX = 0f
    private var controlDownRawY = 0f
    private var lastSyncCheckMs = 0L

    override fun install(dexkit: DexKitBridge): Int {
        runCatching {
            val resumeMethod = Activity::class.java.getDeclaredMethod("onResume").apply { isAccessible = true }
            hookAfter(resumeMethod) { _, _ ->
                PolyglotRuntime.syncHostWithProviderAsync()
            }
        }

        runCatching {
            val pipMethod = Activity::class.java.getDeclaredMethod(
                "onPictureInPictureModeChanged",
                java.lang.Boolean.TYPE,
                Configuration::class.java,
            ).apply { isAccessible = true }
            hookAfter(pipMethod) { chain, _ ->
                val inPip = chain.getArg(0) as? Boolean ?: false
                if (inPip) {
                    pendingTap = null
                    activeInjectedControl = null
                    WordCardDialog.dismissActive()
                    TranscriptDialog.dismissAll()
                }
                PlayerControlsHook.onHostPictureInPictureChanged(inPip)
            }
        }

        runCatching {
            val destroyMethod = Activity::class.java.getDeclaredMethod("onDestroy").apply { isAccessible = true }
            hookBefore(destroyMethod) { _ ->
                WordCardDialog.dismissActive()
                TranscriptDialog.dismissAll()
            }
        }

        val dispatchMethod = Activity::class.java.getDeclaredMethod(
            "dispatchTouchEvent",
            MotionEvent::class.java,
        ).apply { isAccessible = true }

        hook(dispatchMethod) { chain ->
            val activity = chain.thisObject as? Activity ?: return@hook chain.proceed()
            val event = chain.getArg(0) as? MotionEvent ?: return@hook chain.proceed()

            val now = SystemClock.uptimeMillis()
            if (now - lastSyncCheckMs > 8_000L && event.actionMasked == MotionEvent.ACTION_DOWN) {
                lastSyncCheckMs = now
                PolyglotRuntime.syncHostWithProviderAsync()
            }

            val decorView = activity.window?.decorView

            // Priority 1: Route touches on our injected player controls (Floating LR capsule & Translate button)
            // directly so YouTube's double-tap-seek / hold-for-2x / scrubbar / tap-to-hide gestures never steal them!
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    activeInjectedControl = null
                    val hitControl = PlayerControlsHook.findTouchableControlAt(decorView, event.rawX, event.rawY)
                    if (hitControl != null &&
                        (decorView !is ViewGroup || !isOccludedByOverlay(decorView, hitControl, event.rawX, event.rawY, IntArray(2), ignorePolyglotTagView = hitControl))
                    ) {
                        activeInjectedControl = hitControl
                        controlDownRawX = event.rawX
                        controlDownRawY = event.rawY
                        dispatchLocalizedTouch(hitControl, event, clampInside = true)
                        pendingTap = null
                        return@hook true
                    }
                }

                MotionEvent.ACTION_MOVE,
                MotionEvent.ACTION_POINTER_DOWN,
                MotionEvent.ACTION_POINTER_UP -> {
                    val ctrl = activeInjectedControl
                    if (ctrl != null) {
                        if (!ctrl.isAttachedToWindow) {
                            activeInjectedControl = null
                        } else {
                            dispatchLocalizedTouch(ctrl, event, clampInside = false)
                            return@hook true
                        }
                    }
                }

                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    val ctrl = activeInjectedControl
                    if (ctrl != null) {
                        activeInjectedControl = null
                        if (ctrl.isAttachedToWindow) {
                            val slop = ViewConfiguration.get(activity).scaledTouchSlop
                            val isTapRelease = event.actionMasked == MotionEvent.ACTION_UP &&
                                hypot(event.rawX - controlDownRawX, event.rawY - controlDownRawY) <= slop * 1.4f
                            dispatchLocalizedTouch(ctrl, event, clampInside = isTapRelease)
                            return@hook true
                        }
                    }
                }
            }

            if (!PolyglotRuntime.config.enabled) {
                pendingTap = null
                return@hook chain.proceed()
            }

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val target = hitTestCaptions(decorView, event.rawX, event.rawY)
                    pendingTap = if (target != null) {
                        PendingTap(event.rawX, event.rawY, event.eventTime, target)
                    } else {
                        null
                    }
                }

                MotionEvent.ACTION_MOVE -> {
                    val pending = pendingTap
                    if (pending != null) {
                        val slop = ViewConfiguration.get(activity).scaledTouchSlop
                        if (hypot(event.rawX - pending.downX, event.rawY - pending.downY) > slop * 1.8f) {
                            pendingTap = null
                        }
                    }
                }

                MotionEvent.ACTION_UP -> {
                    val pending = pendingTap
                    pendingTap = null
                    if (pending != null) {
                        val slop = ViewConfiguration.get(activity).scaledTouchSlop
                        val dt = event.eventTime - pending.downTimeMs
                        val dist = hypot(event.rawX - pending.downX, event.rawY - pending.downY)
                        if (dt in 0..550L && dist <= slop * 1.8f) {
                            val cancelEvent = MotionEvent.obtain(event).apply {
                                action = MotionEvent.ACTION_CANCEL
                            }
                            runCatching { chain.proceed(arrayOf(cancelEvent)) }
                            cancelEvent.recycle()

                            handleCaptionTap(activity, pending.target)
                            return@hook true
                        }
                    }
                }

                MotionEvent.ACTION_CANCEL -> {
                    pendingTap = null
                }
            }

            chain.proceed()
        }

        logD(name, "Hooked Activity.dispatchTouchEvent for interactive caption word tap")
        return 1
    }

    private fun dispatchLocalizedTouch(target: View, event: MotionEvent, clampInside: Boolean): Boolean {
        val loc = IntArray(2)
        target.getLocationOnScreen(loc)
        var lx = event.rawX - loc[0]
        var ly = event.rawY - loc[1]
        if (clampInside && target.width > 2 && target.height > 2) {
            lx = lx.coerceIn(1f, (target.width - 1).toFloat())
            ly = ly.coerceIn(1f, (target.height - 1).toFloat())
        }
        val localEv = MotionEvent.obtain(event)
        localEv.setLocation(lx, ly)
        val handled = runCatching { target.dispatchTouchEvent(localEv) }.getOrDefault(false)
        localEv.recycle()
        return handled
    }

    private fun handleCaptionTap(activity: Activity, target: TapTarget) {
        when (target) {
            is TapTarget.MaskedLine -> {
                CaptionHook.revealMaskAndRefresh(target.normalizedOriginal)
            }

            is TapTarget.EnglishWord -> {
                if (!PolyglotRuntime.config.tapLookupEnabled) return
                val wasPlaying = MediaSessionHook.isPlaying()
                val shouldAutoPause = PolyglotRuntime.config.autoPauseOnLookup && wasPlaying
                if (shouldAutoPause) {
                    MediaSessionHook.pause()
                }
                val fullSentence = CaptionHook.fullSentenceForFragment(target.sentence)
                val existingTrans = CaptionHook.translationForCue(fullSentence).orEmpty()
                WordCardDialog.show(
                    activity = activity,
                    rawWord = target.word,
                    contextSentence = fullSentence,
                    existingTranslation = existingTrans,
                    resumeOnDismiss = shouldAutoPause,
                )
            }
        }
    }

    private fun hitTestCaptions(decorView: View?, rawX: Float, rawY: Float): TapTarget? {
        val views = CaptionHook.activeRendererViews()
        if (views.isEmpty()) return null

        val screenWidth = decorView?.width ?: 0
        val loc = IntArray(2)
        for (view in views) {
            // Skip tiny miniplayer subtitles at bottom corner
            val parentWidth = (view.parent as? View)?.width ?: view.width
            if (screenWidth > 0 && parentWidth < screenWidth * 0.55f && view.width < screenWidth * 0.45f) {
                continue
            }

            view.getLocationOnScreen(loc)
            val vx = rawX - loc[0]
            val vy = rawY - loc[1]
            if (vx < -4f || vy < -4f || vx > view.width + 4f || vy > view.height + 4f) {
                continue
            }

            // Check if any overlay panel (comments, description, bottom sheet, floating LR bar) covers this point
            if (decorView is ViewGroup && isOccludedByOverlay(decorView, view, rawX, rawY, loc)) {
                continue
            }

            val cache = fieldsFor(view.javaClass)
            val editables = cache.editableFields.mapNotNull { f ->
                runCatching { f.get(view) as? Editable }.getOrNull()?.takeIf { it.isNotEmpty() }
            }
            val editable = editables.firstOrNull { ed ->
                ed.getSpans(0, ed.length, OriginalSentenceSpan::class.java).isNotEmpty() ||
                    ed.getSpans(0, ed.length, MaskedTranslationSpan::class.java).isNotEmpty()
            } ?: editables.firstOrNull() ?: continue

            val layouts = cache.layoutFields.mapNotNull { f ->
                runCatching { f.get(view) as? StaticLayout }.getOrNull()?.takeIf { it.lineCount > 0 }
            }
            val layout = layouts.firstOrNull { it.text.length == editable.length }
                ?: layouts.firstOrNull()
                ?: continue

            // StaticLayout with ALIGN_CENTER already positions glyphs via getLineLeft..getLineRight within layout.width
            val contentWidth = (view.width - view.paddingLeft - view.paddingRight).coerceAtLeast(1)
            val contentHeight = (view.height - view.paddingTop - view.paddingBottom).coerceAtLeast(1)
            val dxOffset = if (layout.width < contentWidth) (contentWidth - layout.width) / 2f else 0f
            val dyOffset = if (layout.height < contentHeight) (contentHeight - layout.height) / 2f else 0f
            val lx = vx - view.paddingLeft - dxOffset
            val ly = (vy - view.paddingTop - dyOffset).toInt()

            if (ly < layout.getLineTop(0) - 10 || ly > layout.getLineBottom(layout.lineCount - 1) + 10) {
                continue
            }
            val line = layout.getLineForVertical(ly.coerceIn(0, (layout.height - 1).coerceAtLeast(0)))
            val lineLeft = layout.getLineLeft(line)
            val lineRight = layout.getLineRight(line)
            if (lx < lineLeft - 14f || lx > lineRight + 14f) {
                continue
            }

            val offset = layout.getOffsetForHorizontal(line, lx.coerceIn(lineLeft, lineRight))
            return resolveTapTargetAtOffset(editable, offset) ?: continue
        }
        return null
    }

    /**
     * Walks the ancestor chain from [decorRoot] to [captionView] and checks whether any sibling
     * subtree drawn ABOVE [captionView]'s branch at ([rawX], [rawY]) is an active UI overlay
     * (e.g. YouTube Comments/Description engagement sheet, BottomSheet menu, or our Floating LR bar).
     */
    private fun isOccludedByOverlay(
        decorRoot: ViewGroup,
        captionView: View,
        rawX: Float,
        rawY: Float,
        tmpLoc: IntArray,
        ignorePolyglotTagView: View? = null,
    ): Boolean {
        val ancestors = Collections.newSetFromMap(IdentityHashMap<View, Boolean>())
        var cur: View? = captionView
        while (cur != null) {
            ancestors.add(cur)
            if (cur === decorRoot) break
            cur = cur.parent as? View
        }
        if (decorRoot !in ancestors) return false

        var group: ViewGroup = decorRoot
        while (true) {
            val captionBranchIndex = (0 until group.childCount).firstOrNull { idx ->
                group.getChildAt(idx) in ancestors
            } ?: return false

            val captionBranch = group.getChildAt(captionBranchIndex)
            val captionZ = captionBranch.z

            for (i in 0 until group.childCount) {
                if (i == captionBranchIndex) continue
                val sibling = group.getChildAt(i)
                if (!sibling.isShown || sibling.alpha <= 0.05f || sibling.width <= 0 || sibling.height <= 0) {
                    continue
                }
                val drawnAbove = sibling.z > captionZ || (sibling.z == captionZ && i > captionBranchIndex)
                if (!drawnAbove) continue
                if (!sibling.containsScreenPoint(rawX, rawY, tmpLoc)) continue

                if (subtreeHasBlockingOverlayAt(sibling, rawX, rawY, tmpLoc, depth = 0, ignoreView = ignorePolyglotTagView)) {
                    return true
                }
            }

            if (captionBranch === captionView || captionBranch !is ViewGroup) break
            group = captionBranch
        }
        return false
    }

    private fun subtreeHasBlockingOverlayAt(
        view: View,
        rawX: Float,
        rawY: Float,
        tmpLoc: IntArray,
        depth: Int,
        ignoreView: View? = null,
    ): Boolean {
        if (view === ignoreView) return false
        if (depth > 8 || !view.isShown || view.alpha <= 0.05f) return false
        if (!view.containsScreenPoint(rawX, rawY, tmpLoc)) return false

        val tagStr = view.tag as? String
        if (tagStr != null && tagStr.startsWith("icu.nullptr.polyglot.")) {
            return true
        }

        val clsName = view.javaClass.name
        // Scrollable panels, engagement panels, bottom sheets, text inputs, or recycler lists covering the player
        if (view is ScrollView || view is ListView || view is EditText ||
            clsName.contains("RecyclerView") ||
            clsName.contains("BottomSheet", ignoreCase = true) ||
            clsName.contains("EngagementPanel", ignoreCase = true)
        ) {
            return true
        }

        // Opaque background sheet covering this screen point (e.g. comments header / modal card)
        @Suppress("DEPRECATION")
        val hasOpaqueBg = view.background != null &&
            view.background.alpha >= 220 &&
            runCatching { view.background.opacity == PixelFormat.OPAQUE }.getOrDefault(false)
        if (hasOpaqueBg && (view.isClickable || view is ViewGroup)) {
            return true
        }

        // Directly clickable small button/control (e.g. visible player pause/play/scrub button at exact tap point)
        if (view.isClickable && view !is ViewGroup && view.width < dpApprox(view, 180) && view.height < dpApprox(view, 120)) {
            return true
        }

        if (view is ViewGroup) {
            for (i in view.childCount - 1 downTo 0) {
                if (subtreeHasBlockingOverlayAt(view.getChildAt(i), rawX, rawY, tmpLoc, depth + 1, ignoreView = ignoreView)) {
                    return true
                }
            }
        }
        return false
    }

    private fun View.containsScreenPoint(rawX: Float, rawY: Float, loc: IntArray): Boolean {
        getLocationOnScreen(loc)
        return rawX >= loc[0] && rawX <= loc[0] + width && rawY >= loc[1] && rawY <= loc[1] + height
    }

    private fun dpApprox(view: View, dp: Int): Int =
        (dp * view.resources.displayMetrics.density).toInt()

    private fun resolveTapTargetAtOffset(editable: Spanned, rawOffset: Int): TapTarget? {
        if (editable.isEmpty()) return null
        val offset = rawOffset.coerceIn(0, editable.length - 1)

        val maskSpans = editable.getSpans(offset, (offset + 1).coerceAtMost(editable.length), MaskedTranslationSpan::class.java)
        if (maskSpans.isNotEmpty()) {
            return TapTarget.MaskedLine(maskSpans[0].normalizedOriginal)
        }
        val allMasks = editable.getSpans(0, editable.length, MaskedTranslationSpan::class.java)
        for (mask in allMasks) {
            val s = editable.getSpanStart(mask)
            val e = editable.getSpanEnd(mask)
            if (offset in (s - 1)..(e + 1)) {
                return TapTarget.MaskedLine(mask.normalizedOriginal)
            }
        }

        if (!PolyglotRuntime.config.tapLookupEnabled) return null

        val text = editable.toString()
        var probe = offset
        val openBracket = text.lastIndexOf('[', probe)
        val closeBracket = text.indexOf(']', probe)
        if (openBracket >= 0 && closeBracket >= probe &&
            '\n' !in text.substring(openBracket, closeBracket + 1)
        ) {
            probe = (openBracket - 1).coerceAtLeast(0)
        }

        if (!text[probe].isEnglishWordChar()) {
            if (probe > 0 && text[probe - 1].isEnglishWordChar()) {
                probe -= 1
            } else if (probe + 1 < text.length && text[probe + 1].isEnglishWordChar()) {
                probe += 1
            } else {
                return null
            }
        }

        var start = probe
        while (start > 0 && text[start - 1].isEnglishWordChar()) {
            start--
        }
        var end = probe + 1
        while (end < text.length && text[end].isEnglishWordChar()) {
            end++
        }

        val word = text.substring(start, end).trim('\'', '-')
        if (word.length < 2 || word.none { it in 'a'..'z' || it in 'A'..'Z' }) {
            return null
        }

        val origSpan = editable.getSpans(start, end, OriginalSentenceSpan::class.java).firstOrNull()
        val sentence = origSpan?.sentence ?: extractLineAround(text, start, end)
        return TapTarget.EnglishWord(word = word, sentence = sentence)
    }

    private fun extractLineAround(text: String, start: Int, end: Int): String {
        val lineStart = text.lastIndexOf('\n', (start - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
        val lineEnd = text.indexOf('\n', end).let { if (it < 0) text.length else it }
        return text.substring(lineStart, lineEnd)
            .replace(Regex("\\[[^\\]\\n]{1,20}]"), "")
            .trim()
    }

    private fun Char.isEnglishWordChar(): Boolean =
        this in 'a'..'z' || this in 'A'..'Z' || this == '\'' || this == '-'

    private fun fieldsFor(clazz: Class<*>): FieldCache =
        fieldCacheByClass.getOrPut(clazz) {
            val editableFields = ArrayList<Field>()
            val layoutFields = ArrayList<Field>()
            var cur: Class<*>? = clazz
            while (cur != null && cur != View::class.java) {
                for (f in cur.declaredFields) {
                    if (Modifier.isStatic(f.modifiers)) continue
                    if (Editable::class.java.isAssignableFrom(f.type)) {
                        f.isAccessible = true
                        editableFields += f
                    } else if (StaticLayout::class.java.isAssignableFrom(f.type)) {
                        f.isAccessible = true
                        layoutFields += f
                    }
                }
                cur = cur.superclass
            }
            FieldCache(editableFields = editableFields, layoutFields = layoutFields)
        }
}
