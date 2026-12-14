package icu.nullptr.polyglot.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

object UiKit {
    const val BG_PAGE = 0xFF0E121A.toInt()
    const val BG_SURFACE = 0xFF171D28.toInt()
    const val BG_ELEVATED = 0xFF21293A.toInt()
    const val BG_INPUT = 0xFF121722.toInt()
    const val STROKE_SUBTLE = 0x24FFFFFF

    const val ACCENT_GOLD = 0xFFFFB300.toInt()
    const val ACCENT_GOLD_TEXT = 0xFFFFD54F.toInt()
    const val ACCENT_CYAN = 0xFF4FC3F7.toInt()
    const val ACCENT_GREEN = 0xFF81C784.toInt()
    const val ACCENT_CORAL = 0xFFFF8A65.toInt()

    const val TEXT_PRIMARY = 0xFFF5F7FA.toInt()
    const val TEXT_SECONDARY = 0xFF94A3B8.toInt()
    const val TEXT_MUTED = 0xFF64748B.toInt()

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

    fun card(context: Context, topMarginDp: Float = 12f): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(BG_SURFACE, context.dp(18f), STROKE_SUBTLE, context.dp(1f))
            setPadding(context.dp(16f), context.dp(15f), context.dp(16f), context.dp(15f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(topMarginDp)
            }
        }

    fun sectionTitle(context: Context, title: String, subtitle: String? = null): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply {
                text = title
                setTextColor(TEXT_PRIMARY)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                typeface = Typeface.DEFAULT_BOLD
            })
            if (!subtitle.isNullOrBlank()) {
                addView(TextView(context).apply {
                    text = subtitle
                    setTextColor(TEXT_SECONDARY)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setPadding(0, context.dp(2f), 0, 0)
                })
            }
        }

    fun button(
        context: Context,
        label: String,
        bgColor: Int = ACCENT_GOLD,
        textColor: Int = 0xFF12161F.toInt(),
        onClick: () -> Unit,
    ): TextView =
        TextView(context).apply {
            text = label
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = rounded(bgColor, context.dp(13f))
            setPadding(context.dp(14f), context.dp(10f), context.dp(14f), context.dp(10f))
            setOnClickListener { onClick() }
        }

    fun switchRow(
        context: Context,
        title: String,
        subtitle: String,
        initialChecked: Boolean,
        onChanged: (Boolean) -> Unit,
    ): Pair<LinearLayout, Switch> {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, context.dp(8f), 0, context.dp(8f))
        }
        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = context.dp(10f)
            }
            addView(TextView(context).apply {
                text = title
                setTextColor(TEXT_PRIMARY)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            })
            addView(TextView(context).apply {
                text = subtitle
                setTextColor(TEXT_SECONDARY)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, context.dp(2f), 0, 0)
            })
        }
        val sw = Switch(context).apply {
            isChecked = initialChecked
            setOnCheckedChangeListener { _, checked -> onChanged(checked) }
        }
        row.addView(textCol)
        row.addView(sw)
        row.setOnClickListener { sw.isChecked = !sw.isChecked }
        return row to sw
    }

    fun inputField(
        context: Context,
        hintText: String,
        initialValue: String = "",
        isPassword: Boolean = false,
        multiLine: Boolean = false,
    ): EditText =
        EditText(context).apply {
            hint = hintText
            setHintTextColor(TEXT_MUTED)
            setText(initialValue)
            setTextColor(TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            background = rounded(BG_INPUT, context.dp(12f), STROKE_SUBTLE, context.dp(1f))
            setPadding(context.dp(13f), context.dp(10f), context.dp(13f), context.dp(10f))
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

    fun divider(context: Context): View =
        View(context).apply {
            setBackgroundColor(0x18FFFFFF)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                context.dp(1f),
            ).apply {
                topMargin = context.dp(6f)
                bottomMargin = context.dp(6f)
            }
        }
}
