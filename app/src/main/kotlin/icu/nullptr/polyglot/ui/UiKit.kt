package icu.nullptr.polyglot.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

data class UiPalette(
    val isDark: Boolean,
    val bgPage: Int,
    val bgNav: Int,
    val bgSurface: Int,
    val bgSheet: Int,
    val bgElevated: Int,
    val bgInput: Int,
    val strokeSubtle: Int,
    val divider: Int,
    val ripple: Int,
    val accent: Int,
    val accentOnFill: Int,
    val accentSoft: Int,
    val accentText: Int,
    val textPrimary: Int,
    val textBody: Int,
    val textSecondary: Int,
    val textMuted: Int,
    val switchOffTrack: Int,
    val switchOnTrack: Int,
    val switchThumb: Int,
    val success: Int,
    val successSoft: Int,
    val warning: Int,
    val warningSoft: Int,
    val warningText: Int,
    val danger: Int,
    val dangerSoft: Int,
    val sheetHandle: Int,
)

object UiKit {
    /**
     * Screening Room Dark: True neutral charcoal + Cinema Projector Amber.
     * Always used for YouTube video overlays, and for the Manager App in system dark mode.
     */
    val DARK = UiPalette(
        isDark = true,
        bgPage = 0xFF0A0A0C.toInt(),
        bgNav = 0xFF0E0E11.toInt(),
        bgSurface = 0xFF141418.toInt(),
        bgSheet = 0xFF16161B.toInt(),
        bgElevated = 0xFF1F1F26.toInt(),
        bgInput = 0xFF141419.toInt(),
        strokeSubtle = 0x16FFFFFF,
        divider = 0x14FFFFFF,
        ripple = 0x20FFFFFF,
        accent = 0xFFE5A93B.toInt(),
        accentOnFill = 0xFF141008.toInt(),
        accentSoft = 0x24E5A93B,
        accentText = 0xFFF2C464.toInt(),
        textPrimary = 0xFFF4F4F5.toInt(),
        textBody = 0xFFD4D4D8.toInt(),
        textSecondary = 0xFF8E8E98.toInt(),
        textMuted = 0xFF5C5C66.toInt(),
        switchOffTrack = 0xFF2B2B33.toInt(),
        switchOnTrack = 0xFFE5A93B.toInt(),
        switchThumb = 0xFFFFFFFF.toInt(),
        success = 0xFF4ADE80.toInt(),
        successSoft = 0x1E4ADE80,
        warning = 0xFFE5A93B.toInt(),
        warningSoft = 0x22E5A93B,
        warningText = 0xFFF2C464.toInt(),
        danger = 0xFFF87171.toInt(),
        dangerSoft = 0x1EF87171,
        sheetHandle = 0x33FFFFFF,
    )

    /**
     * Editorial Pocket Dictionary Light: Crisp archival paper + deep editorial ink + warm ochre highlight.
     * Used automatically when system is in Light Mode.
     */
    val LIGHT = UiPalette(
        isDark = false,
        bgPage = 0xFFFAFAFB.toInt(),
        bgNav = 0xFFFFFFFF.toInt(),
        bgSurface = 0xFFFFFFFF.toInt(),
        bgSheet = 0xFFFFFFFF.toInt(),
        bgElevated = 0xFFF0F1F4.toInt(),
        bgInput = 0xFFF1F2F5.toInt(),
        strokeSubtle = 0x14000000,
        divider = 0x12000000,
        ripple = 0x14000000,
        accent = 0xFF18181B.toInt(),
        accentOnFill = 0xFFFFFFFF.toInt(),
        accentSoft = 0x1AB8730B,
        accentText = 0xFF9A5B06.toInt(),
        textPrimary = 0xFF111114.toInt(),
        textBody = 0xFF2C2C33.toInt(),
        textSecondary = 0xFF63636E.toInt(),
        textMuted = 0xFF9696A2.toInt(),
        switchOffTrack = 0xFFD4D6DD.toInt(),
        switchOnTrack = 0xFF18181B.toInt(),
        switchThumb = 0xFFFFFFFF.toInt(),
        success = 0xFF15803D.toInt(),
        successSoft = 0x1615803D,
        warning = 0xFFB8730B.toInt(),
        warningSoft = 0x18B8730B,
        warningText = 0xFF925505.toInt(),
        danger = 0xFFDC2626.toInt(),
        dangerSoft = 0x14DC2626,
        sheetHandle = 0x22000000,
    )

    fun isSystemDark(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    fun palette(context: Context): UiPalette =
        if (isSystemDark(context)) DARK else LIGHT

    // Convenient dark-cinema aliases for YouTube in-app video overlays
    const val BG_SURFACE = 0xFF141418.toInt()
    const val BG_SHEET = 0xFF16161B.toInt()
    const val BG_ELEVATED = 0xFF1F1F26.toInt()
    const val BG_INPUT = 0xFF141419.toInt()
    const val STROKE_SUBTLE = 0x16FFFFFF
    const val DIVIDER_COLOR = 0x14FFFFFF
    const val ACCENT_PRIMARY = 0xFFE5A93B.toInt()
    const val ACCENT_PRIMARY_TEXT = 0xFFF2C464.toInt()
    const val ACCENT_PRIMARY_SOFT = 0x24E5A93B
    const val ACCENT_GOLD_TEXT = 0xFFF2C464.toInt()
    const val ACCENT_GOLD_SOFT = 0x24E5A93B
    const val ACCENT_GREEN = 0xFF4ADE80.toInt()
    const val ACCENT_GREEN_SOFT = 0x1E4ADE80
    const val ACCENT_CORAL = 0xFFF87171.toInt()
    const val ACCENT_CORAL_SOFT = 0x1EF87171
    const val TEXT_PRIMARY = 0xFFF4F4F5.toInt()
    const val TEXT_BODY = 0xFFD4D4D8.toInt()
    const val TEXT_SECONDARY = 0xFF8E8E98.toInt()
    const val TEXT_MUTED = 0xFF5C5C66.toInt()

    fun Context.dp(value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics).toInt()

    fun rounded(
        fillColor: Int,
        radiusPx: Int,
        strokeColor: Int = 0,
        strokeWidth: Int = 0,
    ): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx.toFloat()
            setColor(fillColor)
            if (strokeWidth > 0) setStroke(strokeWidth, strokeColor)
        }

    fun ripple(
        fillColor: Int,
        radiusPx: Int,
        strokeColor: Int = 0,
        strokeWidth: Int = 0,
        rippleColor: Int = 0x1E808080,
    ): Drawable {
        val content = rounded(fillColor, radiusPx, strokeColor, strokeWidth)
        val mask = rounded(Color.WHITE, radiusPx)
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
    }

    fun clearRipple(radiusPx: Int, rippleColor: Int = 0x1E808080): Drawable {
        val mask = rounded(Color.WHITE, radiusPx)
        return RippleDrawable(ColorStateList.valueOf(rippleColor), null, mask)
    }

    fun pageHeader(
        context: Context,
        title: String,
        subtitle: String? = null,
        trailingView: View? = null,
        p: UiPalette = palette(context),
    ): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, context.dp(10f), 0, context.dp(10f))

            val col = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (trailingView != null) marginEnd = context.dp(12f)
                }
                addView(TextView(context).apply {
                    text = title
                    setTextColor(p.textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 23f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                })
                if (!subtitle.isNullOrBlank()) {
                    addView(TextView(context).apply {
                        text = subtitle
                        setTextColor(p.textSecondary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        setPadding(0, context.dp(2f), 0, 0)
                    })
                }
            }
            addView(col)
            if (trailingView != null) {
                addView(trailingView)
            }
        }

    fun sectionHeader(
        context: Context,
        title: String,
        topMarginDp: Float = 20f,
        trailingView: View? = null,
        p: UiPalette = palette(context),
    ): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(topMarginDp)
                bottomMargin = context.dp(8f)
            }
            addView(TextView(context).apply {
                text = title
                setTextColor(p.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (trailingView != null) {
                addView(trailingView)
            }
        }

    fun button(
        context: Context,
        label: String,
        bgColor: Int = palette(context).accent,
        textColor: Int = palette(context).accentOnFill,
        icon: UiIcons.Icon? = null,
        strokeColor: Int = 0,
        compact: Boolean = false,
        rippleColor: Int = palette(context).ripple,
        onClick: () -> Unit,
    ): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            val radius = context.dp(if (compact) 11f else 13f)
            background = ripple(
                fillColor = bgColor,
                radiusPx = radius,
                strokeColor = strokeColor,
                strokeWidth = if (strokeColor != 0) context.dp(1f) else 0,
                rippleColor = rippleColor,
            )
            val hPad = context.dp(if (compact) 12f else 15f)
            val vPad = context.dp(if (compact) 7.5f else 11f)
            setPadding(hPad, vPad, hPad, vPad)
            isClickable = true
            isFocusable = true

            if (icon != null) {
                addView(
                    UiIcons.imageView(
                        context = context,
                        icon = icon,
                        color = textColor,
                        sizeDp = if (compact) 15f else 16.5f,
                        strokeDp = 2.0f,
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            context.dp(if (compact) 15f else 17f),
                            context.dp(if (compact) 15f else 17f),
                        ).apply {
                            marginEnd = context.dp(6f)
                        }
                    },
                )
            }

            addView(TextView(context).apply {
                tag = "btn_label"
                text = label
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 12.5f else 13.5f)
                typeface = Typeface.DEFAULT_BOLD
                isSingleLine = true
            })
            setOnClickListener { onClick() }
        }

    fun LinearLayout.setButtonLabel(newText: String) {
        findViewWithTag<TextView>("btn_label")?.text = newText
    }

    fun iconCircleButton(
        context: Context,
        icon: UiIcons.Icon,
        iconColor: Int = palette(context).textPrimary,
        bgColor: Int = palette(context).bgElevated,
        sizeDp: Float = 36f,
        iconSizeDp: Float = 17f,
        rippleColor: Int = palette(context).ripple,
        onClick: () -> Unit,
    ): ImageView =
        ImageView(context).apply {
            val px = context.dp(sizeDp)
            layoutParams = LinearLayout.LayoutParams(px, px)
            background = ripple(bgColor, px / 2, rippleColor = rippleColor)
            val pad = ((px - context.dp(iconSizeDp)) / 2).coerceAtLeast(0)
            setPadding(pad, pad, pad, pad)
            setImageDrawable(UiIcons.drawable(context, icon, iconColor, iconSizeDp, 2.0f))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    class PillSwitch(
        context: Context,
        private val palette: UiPalette = palette(context),
    ) : View(context) {
        private var progress: Float = 0f
        private var animator: ValueAnimator? = null
        private var listener: ((Boolean) -> Unit)? = null

        var isChecked: Boolean = false
            private set

        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.switchThumb
        }
        private val trackRect = RectF()

        init {
            layoutParams = LinearLayout.LayoutParams(context.dp(44f), context.dp(25f))
            isClickable = true
            isFocusable = true
            setOnClickListener { setChecked(!isChecked, animate = true, notify = true) }
        }

        fun setChecked(checked: Boolean, animate: Boolean = true, notify: Boolean = false) {
            if (isChecked == checked) {
                progress = if (checked) 1f else 0f
                invalidate()
                return
            }
            isChecked = checked
            animator?.cancel()
            val target = if (checked) 1f else 0f
            if (animate && isAttachedToWindow) {
                animator = ValueAnimator.ofFloat(progress, target).apply {
                    duration = 160L
                    interpolator = DecelerateInterpolator()
                    addUpdateListener {
                        progress = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            } else {
                progress = target
                invalidate()
            }
            if (notify) {
                listener?.invoke(checked)
            }
        }

        fun setOnCheckedChangeListener(cb: ((Boolean) -> Unit)?) {
            listener = cb
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(context.dp(44f), context.dp(25f))
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            trackRect.set(0f, 0f, w, h)
            trackPaint.color = blendColor(palette.switchOffTrack, palette.switchOnTrack, progress)
            canvas.drawRoundRect(trackRect, h / 2f, h / 2f, trackPaint)

            val pad = context.dp(3f).toFloat()
            val thumbR = (h - pad * 2f) / 2f
            val minCx = pad + thumbR
            val maxCx = w - pad - thumbR
            val cx = minCx + (maxCx - minCx) * progress
            thumbPaint.alpha = if (isEnabled) 255 else 150
            canvas.drawCircle(cx, h / 2f, thumbR, thumbPaint)
        }

        private fun blendColor(from: Int, to: Int, ratio: Float): Int {
            val r = (Color.red(from) + (Color.red(to) - Color.red(from)) * ratio).toInt()
            val g = (Color.green(from) + (Color.green(to) - Color.green(from)) * ratio).toInt()
            val b = (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * ratio).toInt()
            return Color.argb(255, r, g, b)
        }
    }

    fun switchRow(
        context: Context,
        title: String,
        subtitle: String? = null,
        initialChecked: Boolean,
        p: UiPalette = palette(context),
        onChanged: (Boolean) -> Unit,
    ): Pair<LinearLayout, PillSwitch> {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = clearRipple(context.dp(10f), p.ripple)
            setPadding(context.dp(2f), context.dp(13f), context.dp(2f), context.dp(13f))
        }
        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = context.dp(14f)
            }
            addView(TextView(context).apply {
                text = title
                setTextColor(p.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            })
            if (!subtitle.isNullOrBlank()) {
                addView(TextView(context).apply {
                    text = subtitle
                    setTextColor(p.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setLineSpacing(0f, 1.15f)
                    setPadding(0, context.dp(2f), 0, 0)
                })
            }
        }
        val sw = PillSwitch(context, p).apply {
            setChecked(initialChecked, animate = false, notify = false)
            setOnCheckedChangeListener(onChanged)
        }
        row.addView(textCol)
        row.addView(sw)
        row.setOnClickListener { sw.setChecked(!sw.isChecked, animate = true, notify = true) }
        return row to sw
    }

    fun inputField(
        context: Context,
        hintText: String,
        initialValue: String = "",
        isPassword: Boolean = false,
        multiLine: Boolean = false,
        p: UiPalette = palette(context),
    ): EditText =
        EditText(context).apply {
            hint = hintText
            setHintTextColor(p.textMuted)
            setText(initialValue)
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = rounded(p.bgInput, context.dp(12f), p.strokeSubtle, context.dp(1f))
            setPadding(context.dp(13f), context.dp(11f), context.dp(13f), context.dp(11f))
            inputType = when {
                isPassword -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                multiLine -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
            if (!multiLine) {
                isSingleLine = true
            } else {
                minLines = 4
                gravity = Gravity.TOP or Gravity.START
            }
        }

    fun fieldLabel(context: Context, text: String, p: UiPalette = palette(context)): TextView =
        TextView(context).apply {
            this.text = text
            setTextColor(p.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(context.dp(2f), context.dp(11f), 0, context.dp(5f))
        }

    fun divider(
        context: Context,
        verticalMarginDp: Float = 0f,
        p: UiPalette = palette(context),
    ): View =
        View(context).apply {
            setBackgroundColor(p.divider)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                context.dp(1f),
            ).apply {
                if (verticalMarginDp > 0f) {
                    topMargin = context.dp(verticalMarginDp)
                    bottomMargin = context.dp(verticalMarginDp)
                }
            }
        }

    fun sheetHandle(context: Context, p: UiPalette = DARK): View =
        View(context).apply {
            background = rounded(p.sheetHandle, context.dp(3f))
            layoutParams = LinearLayout.LayoutParams(context.dp(36f), context.dp(4f)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = context.dp(14f)
            }
        }

    fun showBottomSheet(
        activity: Activity,
        maxWidthDp: Float = 500f,
        p: UiPalette = palette(activity),
        buildContent: (dialog: Dialog, sheetContainer: LinearLayout) -> Unit,
    ): Dialog {
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val outer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(
                fillColor = p.bgSheet,
                radiusPx = activity.dp(24f),
                strokeColor = p.strokeSubtle,
                strokeWidth = activity.dp(1f),
            )
            setPadding(activity.dp(20f), activity.dp(12f), activity.dp(20f), activity.dp(20f))
        }
        outer.addView(sheetHandle(activity, p))
        buildContent(dialog, outer)

        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(outer)
        }

        dialog.setContentView(scroll)
        val dm = activity.resources.displayMetrics
        val width = (dm.widthPixels * 0.94f).toInt().coerceAtMost(activity.dp(maxWidthDp))
        dialog.window?.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
        dialog.window?.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        dialog.window?.setDimAmount(if (p.isDark) 0.62f else 0.42f)
        dialog.window?.attributes = dialog.window?.attributes?.apply {
            y = activity.dp(14f)
        }
        if (!activity.isFinishing && !activity.isDestroyed) {
            dialog.show()
        }
        return dialog
    }

    fun showOptionSheet(
        activity: Activity,
        title: String,
        options: List<String>,
        selectedIndex: Int = -1,
        destructiveIndices: Set<Int> = emptySet(),
        p: UiPalette = palette(activity),
        onSelect: (Int) -> Unit,
    ) {
        showBottomSheet(activity, p = p) { dialog, box ->
            val header = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, activity.dp(10f))
                addView(TextView(activity).apply {
                    text = title
                    setTextColor(p.textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                    typeface = Typeface.DEFAULT_BOLD
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                addView(iconCircleButton(activity, UiIcons.Icon.CLOSE, p.textSecondary, p.bgElevated, 34f, 15f, p.ripple) {
                    dialog.dismiss()
                })
            }
            box.addView(header)

            options.forEachIndexed { idx, label ->
                val isSelected = idx == selectedIndex
                val isDanger = idx in destructiveIndices
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = ripple(
                        fillColor = if (isSelected) p.accentSoft else Color.TRANSPARENT,
                        radiusPx = activity.dp(12f),
                        rippleColor = p.ripple,
                    )
                    setPadding(activity.dp(14f), activity.dp(13f), activity.dp(14f), activity.dp(13f))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = activity.dp(2f)
                    }
                    setOnClickListener {
                        dialog.dismiss()
                        onSelect(idx)
                    }
                }
                row.addView(TextView(activity).apply {
                    text = label
                    setTextColor(
                        when {
                            isDanger -> p.danger
                            isSelected -> p.accentText
                            else -> p.textPrimary
                        },
                    )
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    typeface = if (isSelected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                if (isSelected) {
                    row.addView(
                        UiIcons.imageView(activity, UiIcons.Icon.CHECK, p.accentText, 18f, 2.2f).apply {
                            layoutParams = LinearLayout.LayoutParams(activity.dp(18f), activity.dp(18f))
                        },
                    )
                }
                box.addView(row)
                if (idx < options.lastIndex && !isSelected) {
                    box.addView(divider(activity, p = p))
                }
            }
        }
    }

    fun showConfirmSheet(
        activity: Activity,
        title: String,
        message: String,
        confirmLabel: String,
        isDanger: Boolean = false,
        p: UiPalette = palette(activity),
        onConfirm: () -> Unit,
    ) {
        showBottomSheet(activity, p = p) { dialog, box ->
            box.addView(TextView(activity).apply {
                text = title
                setTextColor(p.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f)
                typeface = Typeface.DEFAULT_BOLD
            })
            box.addView(TextView(activity).apply {
                text = message
                setTextColor(p.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setLineSpacing(0f, 1.25f)
                setPadding(0, activity.dp(8f), 0, activity.dp(18f))
            })
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            row.addView(
                button(activity, "取消", p.bgElevated, p.textSecondary, rippleColor = p.ripple) {
                    dialog.dismiss()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = activity.dp(10f)
                    }
                },
            )
            row.addView(
                button(
                    context = activity,
                    label = confirmLabel,
                    bgColor = if (isDanger) p.danger else p.accent,
                    textColor = if (isDanger) Color.WHITE else p.accentOnFill,
                    rippleColor = p.ripple,
                ) {
                    dialog.dismiss()
                    onConfirm()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f)
                },
            )
            box.addView(row)
        }
    }

    fun showMessageSheet(
        activity: Activity,
        title: String,
        message: String,
        accentColor: Int = palette(activity).textPrimary,
        p: UiPalette = palette(activity),
    ) {
        showBottomSheet(activity, p = p) { dialog, box ->
            box.addView(TextView(activity).apply {
                text = title
                setTextColor(accentColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f)
                typeface = Typeface.DEFAULT_BOLD
            })
            box.addView(TextView(activity).apply {
                text = message
                setTextColor(p.textBody)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setLineSpacing(0f, 1.28f)
                background = rounded(p.bgInput, activity.dp(12f), p.strokeSubtle, activity.dp(1f))
                setPadding(activity.dp(14f), activity.dp(12f), activity.dp(14f), activity.dp(12f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = activity.dp(12f)
                    bottomMargin = activity.dp(16f)
                }
            })
            box.addView(
                button(activity, "好的", p.bgElevated, p.textPrimary, rippleColor = p.ripple) {
                    dialog.dismiss()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                },
            )
        }
    }
}
