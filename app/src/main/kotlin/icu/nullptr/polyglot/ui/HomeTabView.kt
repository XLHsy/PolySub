package icu.nullptr.polyglot.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import icu.nullptr.polyglot.captions.BilingualFormatter
import icu.nullptr.polyglot.core.ConfigManager
import icu.nullptr.polyglot.core.PolyglotBridge
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.ui.UiKit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HomeTabView(context: Context) : ScrollView(context) {

    private data class ColorSwatchHolder(
        val key: String,
        val hex: Int,
        val ringView: FrameLayout,
    )

    private val p = UiKit.palette(context)

    private val statusDot: View
    private val statusText: TextView
    private val stageModeLabel: TextView
    private val previewText: TextView
    private val modeSegments = ArrayList<Pair<String, TextView>>()
    private val modeDescView: TextView
    private val colorSwatches = ArrayList<ColorSwatchHolder>()

    private val inlineGlossSwitch: UiKit.PillSwitch
    private val tapLookupSwitch: UiKit.PillSwitch
    private val autoPauseSwitch: UiKit.PillSwitch
    private val floatingLrSwitch: UiKit.PillSwitch

    private var previewMaskRevealed = false

    init {
        isFillViewport = true
        isVerticalScrollBarEnabled = false

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(20f), context.dp(8f), context.dp(20f), context.dp(24f))
        }

        // 1. Editorial Top Header
        val topHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, context.dp(6f), 0, context.dp(14f))
        }
        val brandCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = context.dp(12f)
            }
            addView(TextView(context).apply {
                text = "PolyglotYT Learner"
                setTextColor(p.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 23f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            })
        }
        val statusRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, context.dp(3f), 0, 0)
        }
        statusDot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(context.dp(6.5f), context.dp(6.5f)).apply {
                marginEnd = context.dp(6f)
            }
        }
        statusText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        statusRow.addView(statusDot)
        statusRow.addView(statusText)
        brandCol.addView(statusRow)

        val openYtBtn = UiKit.button(
            context = context,
            label = "打开 YouTube",
            bgColor = p.accent,
            textColor = p.accentOnFill,
            icon = UiIcons.Icon.PLAY,
            compact = true,
            rippleColor = p.ripple,
        ) {
            PolyglotBridge.grantUriToYouTube(context)
            val launch = context.packageManager.getLaunchIntentForPackage(PolyglotBridge.YOUTUBE_PACKAGE)
            if (launch != null) {
                context.startActivity(launch)
            } else {
                Toast.makeText(context, "未找到 YouTube 客户端", Toast.LENGTH_SHORT).show()
            }
        }

        topHeader.addView(brandCol)
        topHeader.addView(openYtBtn)
        container.addView(topHeader)

        // 2. Hero Element: Interactive Cinema Screening Stage (always dark like a real video frame!)
        val cinemaStage = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.rounded(0xFF0A0A0D.toInt(), context.dp(20f), if (p.isDark) 0x1AFFFFFF else 0x18000000, context.dp(1f))
            setPadding(context.dp(18f), context.dp(14f), context.dp(18f), context.dp(14f))
            minimumHeight = context.dp(158f)
            setOnClickListener {
                if (PolyglotRuntime.config.learningMode == ConfigManager.LEARNING_MASKED_TRANSLATION) {
                    previewMaskRevealed = !previewMaskRevealed
                    refreshPreview()
                }
            }
        }

        val stageTopBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        stageModeLabel = TextView(context).apply {
            setTextColor(0x99FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        stageTopBar.addView(stageModeLabel)
        stageTopBar.addView(TextView(context).apply {
            text = "实时预览"
            setTextColor(0x66FFFFFF)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        })
        cinemaStage.addView(stageTopBar)

        val subtitleArea = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ).apply {
                topMargin = context.dp(14f)
                bottomMargin = context.dp(14f)
            }
        }
        previewText = TextView(context).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setLineSpacing(0f, 1.32f)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            )
        }
        subtitleArea.addView(previewText)
        cinemaStage.addView(subtitleArea)

        // Subtle cinema scrub bar
        val scrubTrack = FrameLayout(context).apply {
            background = UiKit.rounded(0x28FFFFFF, context.dp(2f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(2.5f))
            addView(
                View(context).apply {
                    background = UiKit.rounded(0xFFE53935.toInt(), context.dp(2f))
                    layoutParams = FrameLayout.LayoutParams(context.dp(116f), ViewGroup.LayoutParams.MATCH_PARENT)
                },
            )
        }
        cinemaStage.addView(scrubTrack)
        container.addView(cinemaStage)

        // 3. Compact 4-Mode Segmented Control directly beneath the stage
        val segTrack = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = UiKit.rounded(p.bgElevated, context.dp(14f))
            setPadding(context.dp(3.5f), context.dp(3.5f), context.dp(3.5f), context.dp(3.5f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = context.dp(16f) }
        }

        val modeDefs = listOf(
            ConfigManager.LEARNING_BILINGUAL_HIGHLIGHT to "双语高亮",
            ConfigManager.LEARNING_SEMI_IMMERSIVE to "半沉浸",
            ConfigManager.LEARNING_MASKED_TRANSLATION to "盲听",
            ConfigManager.LEARNING_CLASSIC_TRANSLATE to "纯译文",
        )
        for ((key, label) in modeDefs) {
            val tv = TextView(context).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                gravity = Gravity.CENTER
                setPadding(context.dp(4f), context.dp(9f), context.dp(4f), context.dp(9f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    previewMaskRevealed = false
                    PolyglotRuntime.config.learningMode = key
                    refreshState()
                }
            }
            modeSegments += key to tv
            segTrack.addView(tv)
        }
        container.addView(segTrack)

        modeDescView = TextView(context).apply {
            setTextColor(p.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(context.dp(2f), context.dp(8f), context.dp(2f), context.dp(14f))
        }
        container.addView(modeDescView)
        container.addView(UiKit.divider(context, p = p))

        // 4. Inline Highlight Color Row (De-boxed editorial style)
        val colorRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(2f), context.dp(13f), context.dp(2f), context.dp(13f))
        }
        colorRow.addView(TextView(context).apply {
            text = "生词高亮色"
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })

        val swatchDefs = listOf(
            ConfigManager.COLOR_GOLD to 0xFFFFD54F.toInt(),
            ConfigManager.COLOR_CYAN to 0xFF38BDF8.toInt(),
            ConfigManager.COLOR_GREEN to 0xFF4ADE80.toInt(),
            ConfigManager.COLOR_CORAL to 0xFFFB923C.toInt(),
        )
        swatchDefs.forEachIndexed { idx, (cKey, cHex) ->
            val ring = FrameLayout(context).apply {
                val outerPx = context.dp(28f)
                layoutParams = LinearLayout.LayoutParams(outerPx, outerPx).apply {
                    if (idx < swatchDefs.lastIndex) marginEnd = context.dp(10f)
                }
                addView(
                    View(context).apply {
                        val dotPx = context.dp(16f)
                        layoutParams = FrameLayout.LayoutParams(dotPx, dotPx, Gravity.CENTER)
                        background = UiKit.rounded(cHex, dotPx / 2)
                    },
                )
                setOnClickListener {
                    PolyglotRuntime.config.highlightColor = cKey
                    refreshState()
                }
            }
            colorSwatches += ColorSwatchHolder(cKey, cHex, ring)
            colorRow.addView(ring)
        }
        container.addView(colorRow)
        container.addView(UiKit.divider(context, p = p))

        // 5. Clean Unboxed Switch List (Hairline dividers, plain human copy)
        val (r1, sw1) = UiKit.switchRow(
            context = context,
            title = "生词下方附简义",
            subtitle = "额外列出本句生词释义（半沉浸模式默认开启）",
            initialChecked = PolyglotRuntime.config.inlineGlossEnabled,
            p = p,
        ) {
            PolyglotRuntime.config.inlineGlossEnabled = it
            refreshPreview()
        }
        inlineGlossSwitch = sw1
        container.addView(r1)
        container.addView(UiKit.divider(context, p = p))

        val (r2, sw2) = UiKit.switchRow(
            context = context,
            title = "点词查词",
            subtitle = "轻点字幕中的英文单词弹出词典与发音",
            initialChecked = PolyglotRuntime.config.tapLookupEnabled,
            p = p,
        ) { PolyglotRuntime.config.tapLookupEnabled = it }
        tapLookupSwitch = sw2
        container.addView(r2)
        container.addView(UiKit.divider(context, p = p))

        val (r3, sw3) = UiKit.switchRow(
            context = context,
            title = "查词时自动暂停",
            subtitle = "关闭词卡后自动恢复播放",
            initialChecked = PolyglotRuntime.config.autoPauseOnLookup,
            p = p,
        ) { PolyglotRuntime.config.autoPauseOnLookup = it }
        autoPauseSwitch = sw3
        container.addView(r3)
        container.addView(UiKit.divider(context, p = p))

        val (r4, sw4) = UiKit.switchRow(
            context = context,
            title = "视频内精听胶囊",
            subtitle = "在播放器边缘显示单句重播、循环与台词本",
            initialChecked = PolyglotRuntime.config.showFloatingLrBar,
            p = p,
        ) { PolyglotRuntime.config.showFloatingLrBar = it }
        floatingLrSwitch = sw4
        container.addView(r4)

        addView(container)
        refreshState()
    }

    fun refreshState() {
        val cfg = PolyglotRuntime.config
        val lastSeen = cfg.lastHostSeenMs
        if (lastSeen > 0L) {
            val t = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(lastSeen))
            statusDot.background = UiKit.rounded(p.success, context.dp(4f))
            statusText.text = "已连接 YouTube ($t)"
            statusText.setTextColor(p.textSecondary)
        } else {
            statusDot.background = UiKit.rounded(p.textMuted, context.dp(4f))
            statusText.text = "打开 YouTube 后自动生效"
            statusText.setTextColor(p.textMuted)
        }

        for ((key, tv) in modeSegments) {
            val active = cfg.learningMode == key
            tv.background = if (active) {
                UiKit.rounded(
                    fillColor = if (p.isDark) 0xFF2B2B34.toInt() else Color.WHITE,
                    radiusPx = context.dp(11f),
                    strokeColor = if (p.isDark) 0x1AFFFFFF else 0x12000000,
                    strokeWidth = context.dp(1f),
                )
            } else {
                null
            }
            tv.setTextColor(if (active) p.textPrimary else p.textSecondary)
            tv.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }

        modeDescView.text = when (cfg.learningMode) {
            ConfigManager.LEARNING_SEMI_IMMERSIVE -> "隐藏整句中文翻译，仅高亮生词并在下方提示简义"
            ConfigManager.LEARNING_MASKED_TRANSLATION -> "默认遮挡中文译文练听力，轻点上方预览或视频字幕即可揭晓"
            ConfigManager.LEARNING_CLASSIC_TRANSLATE -> "纯净双语对照，不做生词高亮"
            else -> "中英双语对照，自动高亮生词本内的词汇及其变形"
        }

        stageModeLabel.text = when (cfg.learningMode) {
            ConfigManager.LEARNING_SEMI_IMMERSIVE -> "半沉浸"
            ConfigManager.LEARNING_MASKED_TRANSLATION -> if (previewMaskRevealed) "盲听（已揭晓）" else "盲听（点击预览试看）"
            ConfigManager.LEARNING_CLASSIC_TRANSLATE -> "纯译文"
            else -> "双语高亮"
        }

        for (sw in colorSwatches) {
            val active = cfg.highlightColor == sw.key
            sw.ringView.background = if (active) {
                UiKit.rounded(
                    fillColor = Color.TRANSPARENT,
                    radiusPx = context.dp(14f),
                    strokeColor = if (p.isDark) sw.hex else p.textPrimary,
                    strokeWidth = context.dp(1.8f),
                )
            } else {
                null
            }
        }

        inlineGlossSwitch.setChecked(cfg.inlineGlossEnabled, animate = false)
        tapLookupSwitch.setChecked(cfg.tapLookupEnabled, animate = false)
        autoPauseSwitch.setChecked(cfg.autoPauseOnLookup, animate = false)
        floatingLrSwitch.setChecked(cfg.showFloatingLrBar, animate = false)

        refreshPreview()
    }

    private fun refreshPreview() {
        val cfg = PolyglotRuntime.config
        val color = cfg.highlightColorInt()
        val transColor = BilingualFormatter.translationLineColor(cfg.highlightColor)
        val sb = SpannableStringBuilder()
        when (cfg.learningMode) {
            ConfigManager.LEARNING_CLASSIC_TRANSLATE -> {
                sb.append("This represents an unprecedented breakthrough.\n")
                val trStart = sb.length
                sb.append("这代表着一次史无前例的重大突破。")
                sb.setSpan(ForegroundColorSpan(transColor), trStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            else -> {
                sb.append("This represents an ")
                val s1 = sb.length
                sb.append("unprecedented")
                val e1 = sb.length
                sb.setSpan(ForegroundColorSpan(color), s1, e1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.append(" ")
                val s2 = sb.length
                sb.append("breakthrough")
                val e2 = sb.length
                sb.setSpan(ForegroundColorSpan(color), s2, e2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.append(".")

                val showGloss = cfg.learningMode == ConfigManager.LEARNING_SEMI_IMMERSIVE || cfg.inlineGlossEnabled
                if (showGloss) {
                    sb.append("\n")
                    val gs = sb.length
                    sb.append("unprecedented 史无前例的  ·  breakthrough 重大突破")
                    sb.setSpan(ForegroundColorSpan(0xFFFFE082.toInt()), gs, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }

                when (cfg.learningMode) {
                    ConfigManager.LEARNING_BILINGUAL_HIGHLIGHT -> {
                        sb.append("\n")
                        val trStart = sb.length
                        sb.append("这代表着一次史无前例的重大突破。")
                        sb.setSpan(ForegroundColorSpan(transColor), trStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    ConfigManager.LEARNING_MASKED_TRANSLATION -> {
                        sb.append("\n")
                        val ms = sb.length
                        if (previewMaskRevealed) {
                            sb.append("这代表着一次史无前例的重大突破。")
                            sb.setSpan(ForegroundColorSpan(transColor), ms, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        } else {
                            sb.append("· 轻点显示译文 ·")
                            sb.setSpan(ForegroundColorSpan(0xFF8E8E98.toInt()), ms, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                    }
                }
            }
        }
        previewText.text = sb
    }
}
