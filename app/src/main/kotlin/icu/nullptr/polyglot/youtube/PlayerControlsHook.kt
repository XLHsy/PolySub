package icu.nullptr.polyglot.youtube

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.Toast
import icu.nullptr.polyglot.R
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.module
import icu.nullptr.polyglot.ui.UiIcons
import icu.nullptr.polyglot.ui.UiKit
import icu.nullptr.polyglot.util.DexKitSession
import icu.nullptr.polyglot.util.findAndHookAfter
import icu.nullptr.polyglot.util.logD
import icu.nullptr.polyglot.util.logW
import icu.nullptr.polyglot.youtube.ui.TranscriptDialog
import icu.nullptr.polyglot.youtube.ui.WordCardDialog.dp
import icu.nullptr.polyglot.youtube.ui.WordCardDialog.roundedBg
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.hypot

object PlayerControlsHook : BaseHook {
    override val name = "PlayerControlsHook"
    override val totalHooks = 1

    private val translateButtons = WeakHashMap<View, View>()
    private val lrFloatingBars = WeakHashMap<View, View>()
    private val boundSubtitleButtons = WeakHashMap<View, Boolean>()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private var savedDragDx = 0f
    private var savedDragDy = 0f
    private var isCapsuleExpanded = false
    private var snappedToRightEdge = false

    @Volatile
    private var lastCapsuleTouchUptimeMs = 0L
    @Volatile
    private var cachedSubtitleBtnId = 0
    @Volatile
    private var subtitleBtnIdResolved = false

    private val keepAliveExpiryRunnable = Runnable {
        refreshAllCapsuleVisibilities()
    }

    override fun install(dexkit: DexKitSession): Int {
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

        PolyglotRuntime.addStateChangeListener {
            mainHandler.post { refreshAllCapsuleVisibilities() }
        }

        logD(name, "Hooked player controls addView")
        return 1
    }

    /**
     * Locates an active, visible Polyglot control (`lrFloatingBar` or `translateButton`) at
     * screen coordinates ([rawX], [rawY]) so `CaptionTouchHook` can route touches directly
     * without YouTube's double-tap-seek / hold-for-2x / scrubbar gesture layers stealing them.
     */
    fun findTouchableControlAt(decorView: View?, rawX: Float, rawY: Float): View? {
        if (decorView == null) return null
        val loc = IntArray(2)
        val slopPx = decorView.context.dp(4f)

        // Check floating LR capsules first
        val minHostHeight = decorView.context.dp(140f)
        val capsules = synchronized(lrFloatingBars) { lrFloatingBars.values.toList() }
        for (bar in capsules) {
            if (!bar.isAttachedToWindow || bar.rootView !== decorView) continue
            if (!bar.isShown || bar.visibility != View.VISIBLE || bar.alpha <= 0.08f) continue
            if (bar.width <= 0 || bar.height <= 0) continue
            val hostHeight = (bar.parent as? View)?.height ?: 0
            if (hostHeight in 1 until minHostHeight) continue
            bar.getLocationOnScreen(loc)
            if (rawX >= loc[0] - slopPx && rawX <= loc[0] + bar.width + slopPx &&
                rawY >= loc[1] - slopPx && rawY <= loc[1] + bar.height + slopPx
            ) {
                return bar
            }
        }

        // Check top-right player translate buttons
        val buttons = synchronized(translateButtons) { translateButtons.values.toList() }
        for (btn in buttons) {
            if (!btn.isAttachedToWindow || btn.rootView !== decorView) continue
            if (!btn.isShown || btn.visibility != View.VISIBLE || btn.alpha <= 0.1f || !btn.isEnabled) continue
            if (btn.width <= 0 || btn.height <= 0) continue
            btn.getLocationOnScreen(loc)
            if (rawX >= loc[0] - slopPx && rawX <= loc[0] + btn.width + slopPx &&
                rawY >= loc[1] - slopPx && rawY <= loc[1] + btn.height + slopPx
            ) {
                return btn
            }
        }
        return null
    }

    fun noteCapsuleInteraction() {
        lastCapsuleTouchUptimeMs = SystemClock.uptimeMillis()
        mainHandler.removeCallbacks(keepAliveExpiryRunnable)
        mainHandler.postDelayed(keepAliveExpiryRunnable, CAPSULE_KEEP_ALIVE_MS + 80L)
        refreshAllCapsuleVisibilities()
    }

    fun onHostPictureInPictureChanged(inPip: Boolean) {
        if (inPip) {
            lastCapsuleTouchUptimeMs = 0L
            mainHandler.removeCallbacks(keepAliveExpiryRunnable)
        }
        refreshAllCapsuleVisibilities()
    }

    private fun refreshAllCapsuleVisibilities() {
        val pairs = synchronized(translateButtons) {
            translateButtons.entries.map { it.key to it.value }
        }
        for ((subBtn, transBtn) in pairs) {
            if (subBtn.isAttachedToWindow) {
                syncTranslateButtonState(subBtn, transBtn)
            }
        }
    }

    private fun ViewGroup.ensureTranslateButtonAfter(subtitleButton: View) {
        runCatching {
            if (indexOfChild(subtitleButton) < 0) return

            val existingButtons = findTranslateButtons()
            val translateButton = synchronized(translateButtons) {
                translateButtons[subtitleButton]?.takeIf { indexOfChild(it) >= 0 }
            }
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
            synchronized(translateButtons) {
                translateButtons[subtitleButton] = translateButton
            }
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
        button.setOnTouchListener { v, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                v.parent?.requestDisallowInterceptTouchEvent(true)
            }
            false
        }
        button.setOnClickListener {
            context.findActivity()?.let { act ->
                TranscriptDialog.showQuickLearningPanel(act) {
                    syncTranslateButtonState(subtitleButton, button)
                }
            }
        }
        button.setOnLongClickListener {
            module.config.enabled = !module.config.enabled
            CaptionHook.refreshAllVisibleRenderers(source = "quick_toggle")
            syncTranslateButtonState(subtitleButton, button)
            Toast.makeText(
                context,
                if (module.config.enabled) "双语字幕已开启" else "双语字幕已暂停",
                Toast.LENGTH_SHORT,
            ).show()
            logD(name, "Player translate button toggled via long-press: enabled=${module.config.enabled}")
            true
        }
        return button
    }

    private fun ViewGroup.ensureFloatingLrBar(subtitleButton: View) {
        val overlayHost = findOverlayContainer() ?: return
        val existing = synchronized(lrFloatingBars) {
            lrFloatingBars[subtitleButton]?.takeIf { it.parent === overlayHost }
        } ?: overlayHost.findViewWithTag<View>(LR_BAR_TAG)?.also {
            synchronized(lrFloatingBars) { lrFloatingBars[subtitleButton] = it }
        }
        if (existing != null) return

        val bar = createFloatingLrBar(overlayHost, subtitleButton)
        // Place in upper-left below YouTube's top control bar so it never overlaps bottom subtitles
        // or the bottom seekbar scrub zone in either portrait or landscape.
        val lp = when (overlayHost) {
            is RelativeLayout -> RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                addRule(RelativeLayout.ALIGN_PARENT_START)
                addRule(RelativeLayout.ALIGN_PARENT_TOP)
                marginStart = overlayHost.context.dp(12f)
                topMargin = overlayHost.context.dp(54f)
            }
            is FrameLayout -> FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.START or Gravity.TOP,
            ).apply {
                marginStart = overlayHost.context.dp(12f)
                topMargin = overlayHost.context.dp(54f)
            }
            else -> return
        }
        bar.translationX = savedDragDx
        bar.translationY = savedDragDy
        overlayHost.addView(bar, lp)
        synchronized(lrFloatingBars) {
            lrFloatingBars[subtitleButton] = bar
        }
    }

    private fun ViewGroup.findOverlayContainer(): ViewGroup? {
        var cur: ViewGroup? = this
        var candidate: ViewGroup? = if (this is RelativeLayout || this is FrameLayout) this else null
        var depth = 0
        while (cur != null && depth < 4) {
            if ((cur is RelativeLayout || cur is FrameLayout) && cur.height >= context.dp(140f)) {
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
        val p = UiKit.DARK
        val edgeInsetPx = ctx.dp(12f)
        val capsule = object : LinearLayout(ctx) {
            // Parent-space pointer anchors (`ev.x + translationX` is invariant during translationX updates
            // and works identically for both normal View dispatch and direct Activity-level touch routing!)
            private var downParentX = 0f
            private var downParentY = 0f
            private var startTx = 0f
            private var startTy = 0f
            private var dragging = false
            private var lastWidth = 0
            private var lastHostWidth = 0
            private val slop = (ViewConfiguration.get(ctx).scaledTouchSlop * 1.15f).coerceAtLeast(ctx.dp(8f).toFloat())

            private fun horizontalBounds(): Pair<Float, Float> {
                val minLeft = (edgeInsetPx - left).toFloat().coerceAtMost(0f)
                val maxRight = (overlayHost.width - width - left - edgeInsetPx).toFloat().coerceAtLeast(minLeft)
                return minLeft to maxRight
            }

            private fun verticalBounds(): Pair<Float, Float> {
                val minTop = (ctx.dp(48f) - top).toFloat().coerceAtMost(0f)
                val maxBottom = (overlayHost.height - height - top - ctx.dp(14f)).toFloat().coerceAtLeast(minTop)
                return minTop to maxBottom
            }

            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
                super.onLayout(changed, l, t, r, b)
                // Re-clamp & maintain edge alignment whenever capsule width or host dimensions change
                // (e.g. expanding/collapsing on the right edge, or rotating Landscape <-> Portrait).
                if (!dragging && overlayHost.width > 0 && overlayHost.height > 0 && width > 0 && height > 0) {
                    val (minLeft, maxRight) = horizontalBounds()
                    val (minTop, maxBottom) = verticalBounds()
                    val sizeChanged = width != lastWidth || overlayHost.width != lastHostWidth
                    lastWidth = width
                    lastHostWidth = overlayHost.width

                    val targetX = if (sizeChanged) {
                        if (snappedToRightEdge) maxRight else minLeft
                    } else {
                        translationX.coerceIn(minLeft, maxRight)
                    }
                    val targetY = translationY.coerceIn(minTop, maxBottom)
                    if (targetX != translationX) {
                        animate().cancel()
                        translationX = targetX
                        savedDragDx = targetX
                    }
                    if (targetY != translationY) {
                        translationY = targetY
                        savedDragDy = targetY
                    }
                }
            }

            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        noteCapsuleInteraction()
                        animate().cancel()
                        parent?.requestDisallowInterceptTouchEvent(true)
                        downParentX = ev.x + translationX
                        downParentY = ev.y + translationY
                        startTx = translationX
                        startTy = translationY
                        dragging = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (ev.x + translationX) - downParentX
                        val dy = (ev.y + translationY) - downParentY
                        if (hypot(dx, dy) > slop) {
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
                    MotionEvent.ACTION_DOWN -> {
                        noteCapsuleInteraction()
                        animate().cancel()
                        parent?.requestDisallowInterceptTouchEvent(true)
                        downParentX = ev.x + translationX
                        downParentY = ev.y + translationY
                        startTx = translationX
                        startTy = translationY
                        dragging = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        noteCapsuleInteraction()
                        val dx = (ev.x + translationX) - downParentX
                        val dy = (ev.y + translationY) - downParentY
                        if (!dragging && hypot(dx, dy) > slop) {
                            dragging = true
                            parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        if (dragging) {
                            val dragMinLeft = (ctx.dp(4f) - left).toFloat().coerceAtMost(0f)
                            val dragMaxRight = (overlayHost.width - width - left - ctx.dp(4f)).toFloat().coerceAtLeast(dragMinLeft)
                            val (minTop, maxBottom) = verticalBounds()
                            translationX = (startTx + dx).coerceIn(dragMinLeft, dragMaxRight)
                            translationY = (startTy + dy).coerceIn(minTop, maxBottom)
                            savedDragDx = translationX
                            savedDragDy = translationY
                            return true
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        noteCapsuleInteraction()
                        if (dragging) {
                            dragging = false
                            if (overlayHost.width > 0 && width > 0) {
                                val (minLeft, maxRight) = horizontalBounds()
                                val centerX = left + translationX + width * 0.5f
                                snappedToRightEdge = centerX >= overlayHost.width * 0.5f
                                val snapX = if (snappedToRightEdge) maxRight else minLeft
                                savedDragDx = snapX
                                savedDragDy = translationY
                                animate().cancel()
                                animate()
                                    .translationX(snapX)
                                    .setDuration(190L)
                                    .setInterpolator(DecelerateInterpolator())
                                    .start()
                            }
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
            isClickable = true
            isFocusable = true
            background = roundedBg(0xE6121216.toInt(), ctx.dp(22f), strokeColor = 0x26FFFFFF, strokeWidth = ctx.dp(1f))
            setPadding(ctx.dp(5f), ctx.dp(4f), ctx.dp(5f), ctx.dp(4f))
            elevation = ctx.dp(6f).toFloat()
        }

        val expandedOnlyChildren = ArrayList<View>()

        fun miniIconBtn(
            icon: UiIcons.Icon,
            accentColor: Int = p.textPrimary,
            widthDp: Float = 40f,
            heightDp: Float = 38f,
            iconSizeDp: Float = 18.5f,
            onClick: (ImageView, UiIcons.VectorIconDrawable) -> Unit,
        ): Pair<ImageView, UiIcons.VectorIconDrawable> {
            val iconDrawable = UiIcons.drawable(ctx, icon, accentColor, iconSizeDp, 2.05f)
            val iv = ImageView(ctx).apply {
                val wPx = ctx.dp(widthDp)
                val hPx = ctx.dp(heightDp)
                layoutParams = LinearLayout.LayoutParams(wPx, hPx)
                val hPad = ((wPx - ctx.dp(iconSizeDp)) / 2).coerceAtLeast(0)
                val vPad = ((hPx - ctx.dp(iconSizeDp)) / 2).coerceAtLeast(0)
                setPadding(hPad, vPad, hPad, vPad)
                background = UiKit.clearRipple(ctx.dp(18f), p.ripple)
                setImageDrawable(iconDrawable)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    noteCapsuleInteraction()
                    onClick(this, iconDrawable)
                }
            }
            return iv to iconDrawable
        }

        // Core 2 always-visible quick playback keys: Previous sentence + Replay current sentence
        capsule.addView(miniIconBtn(UiIcons.Icon.SKIP_PREV) { _, _ ->
            if (MediaSessionHook.jumpRelativeCue(-1) == null) {
                Toast.makeText(ctx, "请先开启视频 CC 字幕", Toast.LENGTH_SHORT).show()
            }
        }.first)

        capsule.addView(miniIconBtn(UiIcons.Icon.REPLAY) { _, _ ->
            if (MediaSessionHook.jumpRelativeCue(0) == null) {
                Toast.makeText(ctx, "请先开启视频 CC 字幕", Toast.LENGTH_SHORT).show()
            }
        }.first)

        val isInitiallyLooping = MediaSessionHook.currentLoopCue() != null

        // Key #3 in compact mode: Expand button (lights up warm amber if single-sentence loop is active)
        lateinit var applyExpandedState: () -> Unit
        val (expandBtn, expandDrawable) = miniIconBtn(
            icon = UiIcons.Icon.MORE,
            accentColor = if (isInitiallyLooping) p.accentText else p.textSecondary,
            widthDp = 38f,
            heightDp = 38f,
            iconSizeDp = 18f,
        ) { _, _ ->
            isCapsuleExpanded = true
            applyExpandedState()
        }
        expandBtn.setOnLongClickListener {
            noteCapsuleInteraction()
            ctx.findActivity()?.let { act ->
                TranscriptDialog.showQuickLearningPanel(act) {
                    synchronized(translateButtons) { translateButtons[subtitleButton] }?.let { tb ->
                        syncTranslateButtonState(subtitleButton, tb)
                    }
                }
            }
            true
        }
        capsule.addView(expandBtn)

        fun addExpanded(view: View) {
            expandedOnlyChildren += view
            capsule.addView(view)
        }

        val (loopView, loopDrawable) = miniIconBtn(
            icon = UiIcons.Icon.REPEAT,
            accentColor = if (isInitiallyLooping) p.accentText else p.textPrimary,
        ) { self, drawable ->
            val looping = MediaSessionHook.toggleLoopCurrentCue() != null
            drawable.color = if (looping) p.accentText else p.textPrimary
            expandDrawable.color = if (looping) p.accentText else p.textSecondary
            self.background = if (looping) {
                UiKit.ripple(p.accentSoft, ctx.dp(18f), rippleColor = p.ripple)
            } else {
                UiKit.clearRipple(ctx.dp(18f), p.ripple)
            }
            Toast.makeText(ctx, if (looping) "单句循环：开" else "单句循环：关", Toast.LENGTH_SHORT).show()
        }
        if (isInitiallyLooping) {
            loopView.background = UiKit.ripple(p.accentSoft, ctx.dp(18f), rippleColor = p.ripple)
        }
        val weakLoopView = WeakReference(loopView)
        val weakLoopDrawable = WeakReference(loopDrawable)
        val weakExpandDrawable = WeakReference(expandDrawable)
        MediaSessionHook.addLoopListener { active ->
            val lv = weakLoopView.get() ?: return@addLoopListener false
            val ld = weakLoopDrawable.get() ?: return@addLoopListener false
            val on = active != null
            ld.color = if (on) p.accentText else p.textPrimary
            weakExpandDrawable.get()?.color = if (on) p.accentText else p.textSecondary
            lv.background = if (on) {
                UiKit.ripple(p.accentSoft, lv.context.dp(18f), rippleColor = p.ripple)
            } else {
                UiKit.clearRipple(lv.context.dp(18f), p.ripple)
            }
            true
        }
        addExpanded(loopView)

        addExpanded(miniIconBtn(UiIcons.Icon.SKIP_NEXT) { _, _ ->
            if (MediaSessionHook.jumpRelativeCue(+1) == null) {
                Toast.makeText(ctx, "请先开启视频 CC 字幕", Toast.LENGTH_SHORT).show()
            }
        }.first)

        addExpanded(
            View(ctx).apply {
                setBackgroundColor(0x22FFFFFF)
                layoutParams = LinearLayout.LayoutParams(ctx.dp(1f), ctx.dp(18f)).apply {
                    marginStart = ctx.dp(2f)
                    marginEnd = ctx.dp(2f)
                }
            },
        )

        addExpanded(miniIconBtn(UiIcons.Icon.TRANSCRIPT, accentColor = p.accentText) { _, _ ->
            ctx.findActivity()?.let { act -> TranscriptDialog.show(act) }
        }.first)

        addExpanded(miniIconBtn(UiIcons.Icon.LAYERS, accentColor = p.textPrimary) { _, _ ->
            ctx.findActivity()?.let { act ->
                TranscriptDialog.showQuickLearningPanel(act) {
                    synchronized(translateButtons) { translateButtons[subtitleButton] }?.let { tb ->
                        syncTranslateButtonState(subtitleButton, tb)
                    }
                }
            }
        }.first)

        addExpanded(
            miniIconBtn(
                icon = UiIcons.Icon.CHEVRON_LEFT,
                accentColor = p.textSecondary,
                widthDp = 34f,
                heightDp = 38f,
                iconSizeDp = 16.5f,
            ) { _, _ ->
                isCapsuleExpanded = false
                applyExpandedState()
            }.first,
        )

        applyExpandedState = {
            expandBtn.visibility = if (isCapsuleExpanded) View.GONE else View.VISIBLE
            for (v in expandedOnlyChildren) {
                v.visibility = if (isCapsuleExpanded) View.VISIBLE else View.GONE
            }
        }

        applyExpandedState()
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

        if (this !is RelativeLayout) {
            if (translateButton.layoutParams == null ||
                translateButton.layoutParams.width != subtitleParams.width ||
                translateButton.layoutParams.height != subtitleParams.height
            ) {
                translateButton.layoutParams = subtitleParams.copyForParent()
            }
            return
        }

        val sourceParams = subtitleButton.layoutParams as? RelativeLayout.LayoutParams ?: return
        val existingTransParams = translateButton.layoutParams as? RelativeLayout.LayoutParams

        // Guard against circular self-reference (`START_OF = translateButton.id`) on subsequent layout callbacks!
        val candidateFromSubtitle = sourceParams.firstRelativeTarget()?.takeIf { it != translateButton.id }
        val candidateFromTranslate = existingTransParams?.firstRelativeTarget()?.takeIf { it != translateButton.id }
        val targetId = candidateFromSubtitle
            ?: candidateFromTranslate
            ?: findViewIdByEntryName("player_overflow_button")
            ?: findViewIdByEntryName("player_overflow_button_container")
            ?: findViewIdByEntryName("new_player_overflow_button")
            ?: return

        val subAlreadyLinked = sourceParams.firstRelativeTarget() == translateButton.id
        val transAlreadyLinked = existingTransParams != null &&
            existingTransParams.firstRelativeTarget() == targetId &&
            existingTransParams.width == sourceParams.width &&
            existingTransParams.height == sourceParams.height

        if (subAlreadyLinked && transAlreadyLinked) {
            return
        }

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
                val button = synchronized(translateButtons) { translateButtons.remove(view) }
                val lrBar = synchronized(lrFloatingBars) { lrFloatingBars.remove(view) }
                boundSubtitleButtons.remove(view)
                lastCapsuleTouchUptimeMs = 0L
                lrBar?.visibility = View.GONE
                // Defer ViewGroup.removeView() past the current ViewGroup.dispatchDetachedFromWindow()
                // iteration; mutating mChildren[] synchronously inside detach nulls the trailing slot
                // and crashes YouTube when entering PiP (ViewGroup.java:4476 NPE).
                mainHandler.post {
                    if (view.isAttachedToWindow) return@post
                    runCatching {
                        (lrBar?.parent as? ViewGroup)?.removeView(lrBar)
                    }
                    runCatching {
                        val parent = button?.parent as? ViewGroup ?: return@runCatching
                        if (!parent.hasPlayerSubtitleButton()) {
                            parent.removeView(button)
                        }
                    }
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

        val bar = synchronized(lrFloatingBars) { lrFloatingBars[subtitleButton] } ?: return
        val inPip = subtitleButton.context.findActivity()?.isInPictureInPictureMode == true
        val hostHeight = (bar.parent as? View)?.height ?: 0
        val inMiniplayer = hostHeight in 1 until bar.context.dp(140f)
        if (!PolyglotRuntime.config.enabled || !PolyglotRuntime.config.showFloatingLrBar || inPip || inMiniplayer) {
            bar.visibility = View.GONE
            return
        }

        val inKeepAliveWindow = SystemClock.uptimeMillis() - lastCapsuleTouchUptimeMs < CAPSULE_KEEP_ALIVE_MS
        val hudVisible = subtitleButton.visibility == View.VISIBLE && subtitleButton.alpha > 0.05f
        if (inKeepAliveWindow) {
            bar.visibility = View.VISIBLE
            bar.alpha = 1f
        } else if (hudVisible) {
            bar.visibility = View.VISIBLE
            bar.alpha = subtitleButton.alpha.coerceIn(0.2f, 1f)
        } else {
            bar.visibility = View.GONE
        }
    }

    private fun copyButtonVisuals(source: View, target: ImageView) {
        val minTouchPx = source.context.dp(44f)
        target.minimumWidth = maxOf(source.minimumWidth, minTouchPx)
        target.minimumHeight = maxOf(source.minimumHeight, minTouchPx)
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

    private fun View.isPlayerSubtitleButton(): Boolean {
        val viewId = id
        if (viewId == View.NO_ID) return false
        var targetId = cachedSubtitleBtnId
        if (!subtitleBtnIdResolved) {
            val resolved = runCatching {
                resources.getIdentifier("player_subtitle_button", "id", context.packageName)
            }.getOrDefault(0)
            if (resolved != 0) {
                cachedSubtitleBtnId = resolved
                targetId = resolved
                subtitleBtnIdResolved = true
            } else if (context.packageName == "com.google.android.youtube") {
                subtitleBtnIdResolved = true
            }
        }
        if (targetId != 0) {
            return viewId == targetId
        }
        return runCatching {
            resources.getResourceEntryName(viewId) == "player_subtitle_button"
        }.getOrDefault(false)
    }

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

    private const val CAPSULE_KEEP_ALIVE_MS = 4_000L
    private const val TRANSLATE_BUTTON_TAG = "icu.nullptr.polyglot.player_translate_button"
    private const val LEGACY_TRANSLATE_BUTTON_TAG_BOUND = "icu.nullptr.polyglot.player_translate_button_bound"
    private const val LR_BAR_TAG = "icu.nullptr.polyglot.player_lr_floating_bar"
}
