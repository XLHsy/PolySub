package icu.nullptr.polyglot.youtube

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import android.widget.Toast
import icu.nullptr.polyglot.R
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.module
import icu.nullptr.polyglot.util.findAndHookAfter
import icu.nullptr.polyglot.util.logD
import icu.nullptr.polyglot.util.logW
import icu.nullptr.polyglot.youtube.ui.TranscriptDialog
import icu.nullptr.polyglot.youtube.ui.WordCardDialog.dp
import icu.nullptr.polyglot.youtube.ui.WordCardDialog.roundedBg
import org.luckypray.dexkit.DexKitBridge
import java.util.WeakHashMap

object PlayerControlsHook : BaseHook {
    override val name = "PlayerControlsHook"
    override val totalHooks = 1

    private val translateButtons = WeakHashMap<View, View>()
    private val lrFloatingBars = WeakHashMap<View, View>()
    private val boundSubtitleButtons = WeakHashMap<View, Boolean>()
    private var savedDragDx = 0f
    private var savedDragDy = 0f
    private var isCapsuleCollapsed = false

    override fun install(dexkit: DexKitBridge): Int {
        findAndHookAfter(
            clazz = ViewGroup::class.java,
            methodName = "addView",
            View::class.java,
            Integer.TYPE,
            ViewGroup.LayoutParams::class.java,
        ) { chain, _ ->
            val parent = chain.thisObject as? ViewGroup ?: return@findAndHookAfter
            val child = chain.getArg(0) as? View ?: return@findAndHookAfter
            if (child.isPlayerSubtitleButton()) {
                parent.post { parent.ensureTranslateButtonAfter(child) }
            }
        }

        logD(name, "Hooked player controls addView")
        return 1
    }

    private fun ViewGroup.ensureTranslateButtonAfter(subtitleButton: View) {
        runCatching {
            if (indexOfChild(subtitleButton) < 0) return

            val existingButtons = findTranslateButtons()
            val translateButton = translateButtons[subtitleButton]?.takeIf { indexOfChild(it) >= 0 }
                ?: existingButtons.firstOrNull()
                ?: createTranslateButton(subtitleButton)?.also { _ ->
                    logD(
                        name,
                        "Inserted player translate button: parent=${javaClass.name} " +
                            "subtitleParams=${subtitleButton.layoutParams?.javaClass?.name}",
                    )
                }
                ?: return

            translateButton.tag = TRANSLATE_BUTTON_TAG
            translateButtons[subtitleButton] = translateButton
            existingButtons.filter { it !== translateButton }.forEach(::removeView)
            moveTranslateButtonAfter(subtitleButton, translateButton)

            applyTranslateButtonLayout(subtitleButton, translateButton)
            ensureFloatingLrBar(subtitleButton)
            syncTranslateButtonState(subtitleButton, translateButton)
            bindTranslateButton(subtitleButton, translateButton)
        }.onFailure { e ->
            logW(name, "Unable to insert player translate button", e)
        }
    }

    private fun ViewGroup.createTranslateButton(subtitleButton: View): ImageView? {
        val layoutId = context.resourceId("youtube_controls_overlay_subtitle_button", "layout")
        val button = if (layoutId != 0) {
            LayoutInflater.from(context).inflate(layoutId, this, false) as? ImageView
        } else {
            runCatching {
                subtitleButton.javaClass
                    .getConstructor(Context::class.java)
                    .newInstance(context) as? ImageView
            }.getOrNull()
        } ?: return null

        button.id = View.generateViewId()
        button.tag = TRANSLATE_BUTTON_TAG
        button.contentDescription = translateContentDescription()
        button.isClickable = true
        button.isLongClickable = true
        button.isFocusable = true
        button.scaleType = ImageView.ScaleType.CENTER_INSIDE

        copyButtonVisuals(subtitleButton, button)
        button.setImageDrawable(module.res.getDrawable(R.drawable.outline_translate_24, null))
        button.setOnClickListener {
            module.config.enabled = !module.config.enabled
            CaptionHook.refreshAllVisibleRenderers(source = "quick_toggle")
            syncTranslateButtonState(subtitleButton, button)
            Toast.makeText(
                context,
                "${translateContentDescription()}（长按打开英语精听/台词本菜单）",
                Toast.LENGTH_SHORT,
            ).show()
            logD(name, "Player translate button changed: enabled=${module.config.enabled}")
        }
        button.setOnLongClickListener {
            context.findActivity()?.let { act ->
                TranscriptDialog.showQuickLearningPanel(act) {
                    syncTranslateButtonState(subtitleButton, button)
                }
            }
            true
        }
        return button
    }

    private fun ViewGroup.ensureFloatingLrBar(subtitleButton: View) {
        val overlayHost = findOverlayContainer() ?: return
        val existing = lrFloatingBars[subtitleButton]?.takeIf { it.parent === overlayHost }
            ?: overlayHost.findViewWithTag<View>(LR_BAR_TAG)?.also { lrFloatingBars[subtitleButton] = it }
        if (existing != null) return

        val bar = createFloatingLrBar(overlayHost, subtitleButton)
        val lp = when (overlayHost) {
            is RelativeLayout -> RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                addRule(RelativeLayout.ALIGN_PARENT_START)
                addRule(RelativeLayout.ALIGN_PARENT_BOTTOM)
                marginStart = overlayHost.context.dp(12f)
                bottomMargin = overlayHost.context.dp(46f)
            }
            is FrameLayout -> FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.START or Gravity.BOTTOM,
            ).apply {
                marginStart = overlayHost.context.dp(12f)
                bottomMargin = overlayHost.context.dp(46f)
            }
            else -> return
        }
        bar.translationX = savedDragDx
        bar.translationY = savedDragDy
        overlayHost.addView(bar, lp)
        lrFloatingBars[subtitleButton] = bar
    }

    private fun ViewGroup.findOverlayContainer(): ViewGroup? {
        var cur: ViewGroup? = this
        var candidate: ViewGroup? = if (this is RelativeLayout || this is FrameLayout) this else null
        var depth = 0
        while (cur != null && depth < 3) {
            if ((cur is RelativeLayout || cur is FrameLayout) && cur.height >= context.dp(120f)) {
                return cur
            }
            if (cur is RelativeLayout || cur is FrameLayout) {
                candidate = cur
            }
            cur = cur.parent as? ViewGroup
            depth++
        }
        return candidate
    }

    private fun createFloatingLrBar(overlayHost: ViewGroup, subtitleButton: View): View {
        val ctx = overlayHost.context
        val capsule = object : LinearLayout(ctx) {
            private var downRawX = 0f
            private var downRawY = 0f
            private var startTx = 0f
            private var startTy = 0f
            private var dragging = false
            private val slop = ViewConfiguration.get(ctx).scaledTouchSlop

            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = ev.rawX
                        downRawY = ev.rawY
                        startTx = translationX
                        startTy = translationY
                        dragging = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (kotlin.math.hypot(ev.rawX - downRawX, ev.rawY - downRawY) > slop) {
                            dragging = true
                            parent?.requestDisallowInterceptTouchEvent(true)
                            return true
                        }
                    }
                }
                return super.onInterceptTouchEvent(ev)
            }

            override fun onTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_MOVE -> {
                        val dx = ev.rawX - downRawX
                        val dy = ev.rawY - downRawY
                        if (!dragging && kotlin.math.hypot(dx, dy) > slop) {
                            dragging = true
                            parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        if (dragging) {
                            val maxRight = (overlayHost.width - width - left).toFloat().coerceAtLeast(0f)
                            val minLeft = (-left).toFloat().coerceAtMost(0f)
                            val maxBottom = (overlayHost.height - height - top).toFloat().coerceAtLeast(0f)
                            val minTop = (-top).toFloat().coerceAtMost(0f)
                            translationX = (startTx + dx).coerceIn(minLeft, maxRight)
                            translationY = (startTy + dy).coerceIn(minTop, maxBottom)
                            savedDragDx = translationX
                            savedDragDy = translationY
                            return true
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (dragging) {
                            dragging = false
                            return true
                        }
                    }
                }
                return super.onTouchEvent(ev)
            }
        }.apply {
            tag = LR_BAR_TAG
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(0xD4141822.toInt(), ctx.dp(18f), strokeColor = 0x38FFFFFF, strokeWidth = ctx.dp(1f))
            setPadding(ctx.dp(6f), ctx.dp(3f), ctx.dp(6f), ctx.dp(3f))
            elevation = ctx.dp(4f).toFloat()
        }

        val expandableChildren = ArrayList<View>()

        fun miniBtn(iconText: String, accentColor: Int = Color.WHITE, onClick: (TextView) -> Unit): TextView =
            TextView(ctx).apply {
                text = iconText
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(ctx.dp(6f), ctx.dp(4f), ctx.dp(6f), ctx.dp(4f))
                setOnClickListener { onClick(this) }
            }

        fun applyCollapsedState() {
            for (v in expandableChildren) {
                v.visibility = if (isCapsuleCollapsed) View.GONE else View.VISIBLE
            }
        }

        val mainBadge = miniBtn("🎓", accentColor = 0xFFFFD54F.toInt()) {
            if (isCapsuleCollapsed) {
                isCapsuleCollapsed = false
                applyCollapsedState()
            } else {
                ctx.findActivity()?.let { act ->
                    TranscriptDialog.showQuickLearningPanel(act) {
                        translateButtons[subtitleButton]?.let { tb ->
                            syncTranslateButtonState(subtitleButton, tb)
                        }
                    }
                }
            }
        }.apply {
            setOnLongClickListener {
                ctx.findActivity()?.let { act ->
                    TranscriptDialog.showQuickLearningPanel(act) {
                        translateButtons[subtitleButton]?.let { tb ->
                            syncTranslateButtonState(subtitleButton, tb)
                        }
                    }
                }
                true
            }
        }
        capsule.addView(mainBadge)

        fun addExpandable(view: View) {
            expandableChildren += view
            capsule.addView(view)
        }

        addExpandable(miniBtn("⏮") {
            if (MediaSessionHook.jumpRelativeCue(-1) == null) {
                Toast.makeText(ctx, "请先开启视频 CC 字幕", Toast.LENGTH_SHORT).show()
            }
        })
        addExpandable(miniBtn("🔄") {
            if (MediaSessionHook.jumpRelativeCue(0) == null) {
                Toast.makeText(ctx, "请先开启视频 CC 字幕", Toast.LENGTH_SHORT).show()
            }
        })
        val loopChip = miniBtn(
            iconText = "🔁",
            accentColor = if (MediaSessionHook.currentLoopCue() != null) 0xFFFFD54F.toInt() else Color.WHITE,
        ) { self ->
            val looping = MediaSessionHook.toggleLoopCurrentCue() != null
            self.setTextColor(if (looping) 0xFFFFD54F.toInt() else Color.WHITE)
            Toast.makeText(ctx, if (looping) "单句循环: 已开启" else "单句循环: 已关闭", Toast.LENGTH_SHORT).show()
        }
        MediaSessionHook.addLoopListener { active ->
            loopChip.setTextColor(if (active != null) 0xFFFFD54F.toInt() else Color.WHITE)
        }
        addExpandable(loopChip)

        addExpandable(miniBtn("⏭") {
            if (MediaSessionHook.jumpRelativeCue(+1) == null) {
                Toast.makeText(ctx, "请先开启视频 CC 字幕", Toast.LENGTH_SHORT).show()
            }
        })
        addExpandable(miniBtn("📜", accentColor = 0xFF81D4FA.toInt()) {
            ctx.findActivity()?.let { act -> TranscriptDialog.show(act) }
        })
        addExpandable(miniBtn("‹", accentColor = 0xFF90A4AE.toInt()) {
            isCapsuleCollapsed = true
            applyCollapsedState()
        })

        applyCollapsedState()
        return capsule
    }

    private fun ViewGroup.moveTranslateButtonAfter(subtitleButton: View, translateButton: View) {
        if (indexOfChild(translateButton) == indexOfChild(subtitleButton) + 1) return
        if (indexOfChild(translateButton) >= 0) {
            removeView(translateButton)
        }

        val insertIndex = (indexOfChild(subtitleButton) + 1).coerceIn(0, childCount)
        addView(translateButton, insertIndex)
    }

    private fun ViewGroup.applyTranslateButtonLayout(subtitleButton: View, translateButton: View) {
        val subtitleParams = subtitleButton.layoutParams ?: return
        translateButton.layoutParams = subtitleParams.copyForParent()

        if (this !is RelativeLayout) {
            return
        }

        val sourceParams = subtitleButton.layoutParams as? RelativeLayout.LayoutParams ?: return
        val targetId = sourceParams.firstRelativeTarget()
            ?: findViewIdByEntryName("player_overflow_button")
            ?: findViewIdByEntryName("player_overflow_button_container")
            ?: findViewIdByEntryName("new_player_overflow_button")
            ?: return

        val subtitleRelativeParams = RelativeLayout.LayoutParams(sourceParams).apply {
            replaceHorizontalTarget(translateButton.id)
        }
        val translateRelativeParams = RelativeLayout.LayoutParams(sourceParams).apply {
            replaceHorizontalTarget(targetId)
        }

        subtitleButton.layoutParams = subtitleRelativeParams
        translateButton.layoutParams = translateRelativeParams
    }

    private fun bindTranslateButton(subtitleButton: View, translateButton: View) {
        if (boundSubtitleButtons[subtitleButton] == true) return
        boundSubtitleButtons[subtitleButton] = true

        subtitleButton.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            (subtitleButton.parent as? ViewGroup)?.let { parent ->
                parent.applyTranslateButtonLayout(subtitleButton, translateButton)
                parent.ensureFloatingLrBar(subtitleButton)
                syncTranslateButtonState(subtitleButton, translateButton)
            }
        }

        subtitleButton.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                (view.parent as? ViewGroup)?.post {
                    (view.parent as? ViewGroup)?.ensureTranslateButtonAfter(view)
                }
            }

            override fun onViewDetachedFromWindow(view: View) {
                val button = translateButtons.remove(view)
                val lrBar = lrFloatingBars.remove(view)
                boundSubtitleButtons.remove(view)
                (lrBar?.parent as? ViewGroup)?.removeView(lrBar)
                val parent = button?.parent as? ViewGroup ?: return
                if (!parent.hasPlayerSubtitleButton()) {
                    parent.removeView(button)
                }
            }
        })
    }

    private fun syncTranslateButtonState(subtitleButton: View, translateButton: View) {
        translateButton.visibility = subtitleButton.visibility
        translateButton.isEnabled = subtitleButton.isEnabled
        translateButton.alpha = subtitleButton.alpha
        translateButton.contentDescription = translateContentDescription()
        (translateButton as? ImageView)?.imageAlpha = if (module.config.enabled) 255 else 120

        lrFloatingBars[subtitleButton]?.let { bar ->
            val shouldShow = PolyglotRuntime.config.enabled &&
                PolyglotRuntime.config.showFloatingLrBar &&
                subtitleButton.visibility == View.VISIBLE &&
                subtitleButton.alpha > 0.05f
            bar.visibility = if (shouldShow) View.VISIBLE else View.GONE
            bar.alpha = subtitleButton.alpha
        }
    }

    private fun copyButtonVisuals(source: View, target: ImageView) {
        target.minimumWidth = source.minimumWidth
        target.minimumHeight = source.minimumHeight
        target.setPaddingRelative(
            source.paddingStart,
            source.paddingTop,
            source.paddingEnd,
            source.paddingBottom,
        )
        target.background = source.background?.constantState?.newDrawable()?.mutate()

        val sourceImage = source as? ImageView
        target.imageTintList = sourceImage?.imageTintList ?: ColorStateList.valueOf(Color.WHITE)
    }

    private fun Context.findActivity(): Activity? {
        var cur: Context? = this
        while (cur is ContextWrapper) {
            if (cur is Activity) return cur
            cur = cur.baseContext
        }
        return cur as? Activity
    }

    private fun View.isPlayerSubtitleButton(): Boolean =
        id != View.NO_ID && runCatching {
            resources.getResourceEntryName(id) == "player_subtitle_button"
        }.getOrDefault(false)

    private fun View.isTranslateButton(): Boolean =
        tag == TRANSLATE_BUTTON_TAG || tag == LEGACY_TRANSLATE_BUTTON_TAG_BOUND

    private fun ViewGroup.findTranslateButtons(): List<View> =
        (0 until childCount).mapNotNull { index ->
            getChildAt(index).takeIf { it.isTranslateButton() }
        }

    private fun ViewGroup.hasPlayerSubtitleButton(): Boolean =
        (0 until childCount).any { index ->
            getChildAt(index).isPlayerSubtitleButton()
        }

    private fun ViewGroup.findViewIdByEntryName(entryName: String): Int? {
        val directId = context.resourceId(entryName, "id").takeIf { it != 0 }
        if (directId != null && findViewById<View>(directId) != null) return directId

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            val childEntryName = runCatching { child.resources.getResourceEntryName(child.id) }.getOrNull()
            if (childEntryName == entryName) return child.id
        }
        return null
    }

    private fun Context.resourceId(name: String, type: String): Int =
        resources.getIdentifier(name, type, packageName)

    private fun ViewGroup.LayoutParams.copyForParent(): ViewGroup.LayoutParams =
        runCatching {
            javaClass.getConstructor(javaClass).newInstance(this) as ViewGroup.LayoutParams
        }.getOrNull() ?: when (this) {
            is RelativeLayout.LayoutParams -> RelativeLayout.LayoutParams(this)
            is ViewGroup.MarginLayoutParams -> ViewGroup.MarginLayoutParams(this)
            else -> ViewGroup.LayoutParams(this)
        }

    private fun RelativeLayout.LayoutParams.firstRelativeTarget(): Int? =
        listOf(RelativeLayout.START_OF, RelativeLayout.LEFT_OF).firstNotNullOfOrNull { rule ->
            getRule(rule).takeIf { it > 0 }
        }

    private fun RelativeLayout.LayoutParams.replaceHorizontalTarget(targetId: Int) {
        removeRule(RelativeLayout.START_OF)
        removeRule(RelativeLayout.LEFT_OF)
        addRule(RelativeLayout.START_OF, targetId)
    }

    private fun translateContentDescription(): String {
        val state = module.res.getString(if (module.config.enabled) R.string.enabled else R.string.disabled)
        return "${module.res.getString(R.string.subtitle_quick_switch_title)} $state"
    }

    private const val TRANSLATE_BUTTON_TAG = "icu.nullptr.polyglot.player_translate_button"
    private const val LEGACY_TRANSLATE_BUTTON_TAG_BOUND = "icu.nullptr.polyglot.player_translate_button_bound"
    private const val LR_BAR_TAG = "icu.nullptr.polyglot.player_lr_floating_bar"
}
