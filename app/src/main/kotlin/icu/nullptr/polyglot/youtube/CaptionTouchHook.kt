package icu.nullptr.polyglot.youtube

import android.app.Activity
import android.os.SystemClock
import android.text.Editable
import android.text.Spanned
import android.text.StaticLayout
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import icu.nullptr.polyglot.captions.MaskedTranslationSpan
import icu.nullptr.polyglot.captions.OriginalSentenceSpan
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.util.hook
import icu.nullptr.polyglot.util.logD
import icu.nullptr.polyglot.youtube.ui.WordCardDialog
import org.luckypray.dexkit.DexKitBridge
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.hypot

object CaptionTouchHook : BaseHook {
    override val name = "CaptionTouchHook"
    override val totalHooks = 1

    private data class FieldCache(
        val editableField: Field?,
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
    private var lastSyncCheckMs = 0L

    override fun install(dexkit: DexKitBridge): Int {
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

            if (!PolyglotRuntime.config.enabled) {
                pendingTap = null
                return@hook chain.proceed()
            }

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val target = hitTestCaptions(event.rawX, event.rawY)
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
                        if (hypot(event.rawX - pending.downX, event.rawY - pending.downY) > slop * 1.4f) {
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
                        if (dt in 1..380L && dist <= slop * 1.5f) {
                            // Cancel underlying player gesture so player controls don't toggle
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

    private fun hitTestCaptions(rawX: Float, rawY: Float): TapTarget? {
        val views = CaptionHook.activeRendererViews()
        if (views.isEmpty()) return null

        val loc = IntArray(2)
        for (view in views) {
            view.getLocationOnScreen(loc)
            val vx = rawX - loc[0]
            val vy = rawY - loc[1]
            if (vx < -6f || vy < -6f || vx > view.width + 6f || vy > view.height + 6f) {
                continue
            }

            val cache = fieldsFor(view.javaClass)
            val editable = cache.editableField?.let { f ->
                runCatching { f.get(view) as? Editable }.getOrNull()
            } ?: continue
            if (editable.isEmpty()) continue

            val layout = cache.layoutFields.firstNotNullOfOrNull { f ->
                runCatching { f.get(view) as? StaticLayout }.getOrNull()
            } ?: continue
            if (layout.lineCount <= 0) continue

            // Compute coordinates inside StaticLayout (account for padding and centering)
            val contentWidth = (view.width - view.paddingLeft - view.paddingRight).coerceAtLeast(1)
            val contentHeight = (view.height - view.paddingTop - view.paddingBottom).coerceAtLeast(1)
            val dxOffset = ((contentWidth - layout.width) / 2f).coerceAtLeast(0f)
            val dyOffset = ((contentHeight - layout.height) / 2f).coerceAtLeast(0f)
            val lx = vx - view.paddingLeft - dxOffset
            val ly = (vy - view.paddingTop - dyOffset).toInt()

            if (ly < layout.getLineTop(0) - 12 || ly > layout.getLineBottom(layout.lineCount - 1) + 12) {
                continue
            }
            val line = layout.getLineForVertical(ly.coerceIn(0, (layout.height - 1).coerceAtLeast(0)))
            val lineLeft = layout.getLineLeft(line)
            val lineRight = layout.getLineRight(line)
            if (lx < lineLeft - 18f || lx > lineRight + 18f) {
                continue
            }

            val offset = layout.getOffsetForHorizontal(line, lx.coerceIn(lineLeft, lineRight))
            return resolveTapTargetAtOffset(editable, offset) ?: continue
        }
        return null
    }

    private fun resolveTapTargetAtOffset(editable: Spanned, rawOffset: Int): TapTarget? {
        if (editable.isEmpty()) return null
        val offset = rawOffset.coerceIn(0, editable.length - 1)

        // 1. Check if tapped on a masked translation placeholder line
        val maskSpans = editable.getSpans(offset, (offset + 1).coerceAtMost(editable.length), MaskedTranslationSpan::class.java)
        if (maskSpans.isNotEmpty()) {
            return TapTarget.MaskedLine(maskSpans[0].normalizedOriginal)
        }
        // Also check entire line in case tap landed at boundary of mask span
        val allMasks = editable.getSpans(0, editable.length, MaskedTranslationSpan::class.java)
        for (mask in allMasks) {
            val s = editable.getSpanStart(mask)
            val e = editable.getSpanEnd(mask)
            if (offset in (s - 1)..(e + 1)) {
                return TapTarget.MaskedLine(mask.normalizedOriginal)
            }
        }

        if (!PolyglotRuntime.config.tapLookupEnabled) return null

        // 2. Ignore taps inside inline "[中文释义]" brackets; shift left to the English word if right next to '['
        val text = editable.toString()
        var probe = offset
        val openBracket = text.lastIndexOf('[', probe)
        val closeBracket = text.indexOf(']', probe)
        if (openBracket >= 0 && closeBracket >= probe &&
            '\n' !in text.substring(openBracket, closeBracket + 1)
        ) {
            probe = (openBracket - 1).coerceAtLeast(0)
        }

        // Expand around probe to extract English word [A-Za-z'-]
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
            var editableField: Field? = null
            val layoutFields = ArrayList<Field>()
            var cur: Class<*>? = clazz
            while (cur != null && cur != View::class.java) {
                for (f in cur.declaredFields) {
                    if (Modifier.isStatic(f.modifiers)) continue
                    if (editableField == null && Editable::class.java.isAssignableFrom(f.type)) {
                        f.isAccessible = true
                        editableField = f
                    } else if (StaticLayout::class.java.isAssignableFrom(f.type)) {
                        f.isAccessible = true
                        layoutFields += f
                    }
                }
                cur = cur.superclass
            }
            FieldCache(editableField = editableField, layoutFields = layoutFields)
        }
}
