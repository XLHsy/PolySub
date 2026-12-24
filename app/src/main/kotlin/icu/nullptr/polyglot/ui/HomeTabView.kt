package icu.nullptr.polyglot.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
import android.widget.SeekBar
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

    private data class BgChipHolder(
        val key: String,
        val chipView: TextView,
    )

    private val p = UiKit.palette(context)

    private val statusDot: View
    private val statusText: TextView
    private val stageModeLabel: TextView
    private val stageHintLabel: TextView
    private val previewText: TextView
    private val modeSegments = ArrayList<Pair<String, TextView>>()
    private val modeDescView: TextView
    private val highlightSwatches = ArrayList<ColorSwatchHolder>()
    private val transSwatches = ArrayList<ColorSwatchHolder>()
    private val bgChips = ArrayList<BgChipHolder>()
    private val opacityValueView: TextView
    private val opacitySeekBar: SeekBar
    private var syncingSeekBar = false
    private var draggingOpacity: Int? = null
    private var draggingBgColor: String? = null

    private val inlineGlossSwitch: UiKit.PillSwitch
    private val tapLookupSwitch: UiKit.PillSwitch
    private val autoPauseSwitch: UiKit.PillSwitch
    private val floatingLrSwitch: UiKit.PillSwitch
    private val wordStatsSwitch: UiKit.PillSwitch

    private var previewMaskRevealed = false

    init {
        isFillViewport = true
        isVerticalScrollBarEnabled = false

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(20f), context.dp(8f), context.dp(20f), context.dp(28f))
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
                text = "PolySub"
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

        // 2. Hero Element: Interactive Cinema Screening Stage
        // Uses a rich cinematic gradient backdrop so subtitle background color & opacity changes
        // are immediately visible against a realistic video frame — and wraps content cleanly without clipping!
        val stageBg = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xFF1B273A.toInt(), 0xFF141824.toInt(), 0xFF281C18.toInt()),
        ).apply {
            cornerRadius = context.dp(20f).toFloat()
            setStroke(context.dp(1f), if (p.isDark) 0x22FFFFFF else 0x1E000000)
        }
        val cinemaStage = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = stageBg
            setPadding(context.dp(16f), context.dp(13f), context.dp(16f), context.dp(13f))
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
            setTextColor(0xCCFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        stageHintLabel = TextView(context).apply {
            text = "实时预览"
            setTextColor(0x80FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        }
        stageTopBar.addView(stageModeLabel)
        stageTopBar.addView(stageHintLabel)
        cinemaStage.addView(stageTopBar)

        val subtitleArea = FrameLayout(context).apply {
            minimumHeight = context.dp(98f)
            setPadding(0, context.dp(14f), 0, context.dp(14f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        previewText = TextView(context).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setLineSpacing(0f, 1.32f)
            setPadding(context.dp(12f), context.dp(7f), context.dp(12f), context.dp(7f))
            setShadowLayer(3.5f, 0f, 1.5f, 0xCC000000.toInt())
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            )
        }
        subtitleArea.addView(previewText)
        cinemaStage.addView(subtitleArea)

        // Subtle cinema scrub bar
        val scrubTrack = FrameLayout(context).apply {
            background = UiKit.rounded(0x30FFFFFF, context.dp(2f))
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
            ).apply { topMargin = context.dp(14f) }
        }

        val modeDefs = listOf(
            ConfigManager.LEARNING_BILINGUAL_HIGHLIGHT to "双语高亮",
            ConfigManager.LEARNING_SEMI_IMMERSIVE to "半沉浸",
            ConfigManager.LEARNING_MASKED_TRANSLATION to "盲听",
            ConfigManager.LEARNING_CLASSIC_TRANSLATE to "纯双语",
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
            setPadding(context.dp(2f), context.dp(8f), context.dp(2f), context.dp(12f))
        }
        container.addView(modeDescView)
        container.addView(UiKit.divider(context, p = p))

        // 4. Subtitle Appearance & Colors Section (Highlight, Translation Color, Background, Opacity)
        container.addView(sectionHeader("字幕样式"))

        // 4a. Highlight Color Row (6 curated high-contrast colors)
        val highlightRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(2f), context.dp(10f), context.dp(2f), context.dp(10f))
        }
        highlightRow.addView(TextView(context).apply {
            text = "生词高亮"
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val highlightDefs = listOf(
            ConfigManager.COLOR_GOLD to 0xFFFFD54F.toInt(),
            ConfigManager.COLOR_CYAN to 0xFF38BDF8.toInt(),
            ConfigManager.COLOR_GREEN to 0xFF4ADE80.toInt(),
            ConfigManager.COLOR_CORAL to 0xFFFB923C.toInt(),
            ConfigManager.COLOR_VIOLET to 0xFFC084FC.toInt(),
            ConfigManager.COLOR_ROSE to 0xFFFB7185.toInt(),
        )
        highlightDefs.forEachIndexed { idx, (cKey, cHex) ->
            val ring = createSwatchView(cHex, isLast = idx == highlightDefs.lastIndex) {
                PolyglotRuntime.config.highlightColor = cKey
                refreshState()
            }
            highlightSwatches += ColorSwatchHolder(cKey, cHex, ring)
            highlightRow.addView(ring)
        }
        container.addView(highlightRow)
        container.addView(UiKit.divider(context, p = p))

        // 4b. Translation Text Color Row (Auto + 6 curated legible shades)
        val transRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(2f), context.dp(10f), context.dp(2f), context.dp(10f))
        }
        transRow.addView(TextView(context).apply {
            text = "译文颜色"
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val transDefs = listOf(
            Triple(ConfigManager.TRANS_COLOR_AUTO, 0xFF64748B.toInt(), "自"),
            Triple(ConfigManager.TRANS_COLOR_WHITE, 0xFFF4F4F6.toInt(), null),
            Triple(ConfigManager.TRANS_COLOR_ICE, 0xFFBAE6FD.toInt(), null),
            Triple(ConfigManager.TRANS_COLOR_CREAM, 0xFFFDE68A.toInt(), null),
            Triple(ConfigManager.TRANS_COLOR_MINT, 0xFFA7F3D0.toInt(), null),
            Triple(ConfigManager.TRANS_COLOR_LAVENDER, 0xFFDDD6FE.toInt(), null),
            Triple(ConfigManager.TRANS_COLOR_ROSE, 0xFFFECDD3.toInt(), null),
        )
        transDefs.forEachIndexed { idx, (tKey, tHex, badgeText) ->
            val ring = createSwatchView(tHex, badgeText = badgeText, isLast = idx == transDefs.lastIndex) {
                PolyglotRuntime.config.translationColor = tKey
                refreshState()
            }
            transSwatches += ColorSwatchHolder(tKey, tHex, ring)
            transRow.addView(ring)
        }
        container.addView(transRow)
        container.addView(UiKit.divider(context, p = p))

        // 4c. Subtitle Background Color Chips (Not forced to black!)
        val bgSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(2f), context.dp(11f), context.dp(2f), context.dp(11f))
        }
        bgSection.addView(TextView(context).apply {
            text = "字幕底色"
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setPadding(0, 0, 0, context.dp(9f))
        })
        val bgChipRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val bgDefs = listOf(
            ConfigManager.BG_DEFAULT to "原版",
            ConfigManager.BG_BLACK to "纯黑",
            ConfigManager.BG_CHARCOAL to "深炭",
            ConfigManager.BG_NAVY to "夜蓝",
            ConfigManager.BG_WARM to "暖棕",
            ConfigManager.BG_NONE to "无底",
        )
        bgDefs.forEachIndexed { idx, (bKey, bLabel) ->
            val chip = TextView(context).apply {
                text = bLabel
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                setPadding(context.dp(4f), context.dp(7.5f), context.dp(4f), context.dp(7.5f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < bgDefs.lastIndex) marginEnd = context.dp(6f)
                }
                setOnClickListener {
                    PolyglotRuntime.config.subtitleBgColor = bKey
                    refreshState()
                }
            }
            bgChips += BgChipHolder(bKey, chip)
            bgChipRow.addView(chip)
        }
        bgSection.addView(bgChipRow)
        container.addView(bgSection)
        container.addView(UiKit.divider(context, p = p))

        // 4d. Background Opacity Slider (0% - 100%)
        val opacitySection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(2f), context.dp(11f), context.dp(2f), context.dp(10f))
        }
        val opacityHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        opacityHeader.addView(TextView(context).apply {
            text = "底色不透明度"
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        opacityValueView = TextView(context).apply {
            setTextColor(p.accentText)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
        }
        opacityHeader.addView(opacityValueView)
        opacitySection.addView(opacityHeader)

        opacitySeekBar = SeekBar(context).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(p.accent)
            thumbTintList = ColorStateList.valueOf(p.accent)
            progressBackgroundTintList = ColorStateList.valueOf(p.switchOffTrack)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(4f)
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser || syncingSeekBar) return
                    val cfg = PolyglotRuntime.config
                    val effectiveBg = if (cfg.subtitleBgColor == ConfigManager.BG_DEFAULT ||
                        (cfg.subtitleBgColor == ConfigManager.BG_NONE && progress > 0)
                    ) {
                        ConfigManager.BG_BLACK
                    } else {
                        cfg.subtitleBgColor
                    }
                    draggingBgColor = effectiveBg
                    draggingOpacity = progress
                    refreshBgChipStyles(effectiveBg)
                    updateOpacityLabel(effectiveBg, progress)
                    refreshPreview()
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    val finalOpacity = draggingOpacity ?: return
                    val finalBg = draggingBgColor
                    draggingOpacity = null
                    draggingBgColor = null
                    val cfg = PolyglotRuntime.config
                    if (finalBg != null && cfg.subtitleBgColor != finalBg) {
                        cfg.subtitleBgColor = finalBg
                    }
                    cfg.subtitleBgOpacity = finalOpacity
                    refreshState()
                }
            })
        }
        opacitySection.addView(opacitySeekBar)
        container.addView(opacitySection)
        container.addView(UiKit.divider(context, p = p))

        // 5. Clean Unboxed Switch List (Hairline dividers, plain human copy)
        container.addView(sectionHeader("交互与辅助"))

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
        container.addView(UiKit.divider(context, p = p))

        val (r5, sw5) = UiKit.switchRow(
            context = context,
            title = "视频全词频记录（默认关闭）",
            subtitle = "开启后统计看过视频里所有单词出现次数，关闭时不占额外内存",
            initialChecked = PolyglotRuntime.config.wordStatsRecordingEnabled,
            p = p,
        ) { PolyglotRuntime.config.wordStatsRecordingEnabled = it }
        wordStatsSwitch = sw5
        container.addView(r5)

        addView(container)
        refreshState()
    }

    private fun sectionHeader(title: String): TextView =
        TextView(context).apply {
            text = title
            setTextColor(p.textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.06f
            setPadding(context.dp(2f), context.dp(14f), context.dp(2f), context.dp(4f))
        }

    private fun createSwatchView(
        hex: Int,
        badgeText: String? = null,
        isLast: Boolean,
        onClick: () -> Unit,
    ): FrameLayout =
        FrameLayout(context).apply {
            val outerPx = context.dp(27f)
            layoutParams = LinearLayout.LayoutParams(outerPx, outerPx).apply {
                if (!isLast) marginEnd = context.dp(6f)
            }
            val dotPx = context.dp(17f)
            val stroke = if (!p.isDark && isLightColor(hex)) 0x33000000 else 0
            if (badgeText != null) {
                addView(
                    TextView(context).apply {
                        text = badgeText
                        gravity = Gravity.CENTER
                        setTextColor(Color.WHITE)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                        typeface = Typeface.DEFAULT_BOLD
                        layoutParams = FrameLayout.LayoutParams(dotPx, dotPx, Gravity.CENTER)
                        background = UiKit.rounded(hex, dotPx / 2)
                    },
                )
            } else {
                addView(
                    View(context).apply {
                        layoutParams = FrameLayout.LayoutParams(dotPx, dotPx, Gravity.CENTER)
                        background = UiKit.rounded(hex, dotPx / 2, stroke, if (stroke != 0) context.dp(1f) else 0)
                    },
                )
            }
            setOnClickListener { onClick() }
        }

    private fun isLightColor(color: Int): Boolean {
        val lum = 0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)
        return lum > 205.0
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
            ConfigManager.LEARNING_CLASSIC_TRANSLATE -> "纯双语"
            else -> "双语高亮"
        }

        for (sw in highlightSwatches) {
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

        for (sw in transSwatches) {
            val active = cfg.translationColor == sw.key
            sw.ringView.background = if (active) {
                UiKit.rounded(
                    fillColor = Color.TRANSPARENT,
                    radiusPx = context.dp(14f),
                    strokeColor = if (p.isDark) Color.WHITE else p.textPrimary,
                    strokeWidth = context.dp(1.8f),
                )
            } else {
                null
            }
        }

        val effectiveBg = draggingBgColor ?: cfg.subtitleBgColor
        val effectiveOpacity = draggingOpacity ?: cfg.subtitleBgOpacity.coerceIn(0, 100)
        refreshBgChipStyles(effectiveBg)

        if (draggingOpacity == null) {
            syncingSeekBar = true
            opacitySeekBar.progress = when (effectiveBg) {
                ConfigManager.BG_NONE -> 0
                else -> effectiveOpacity
            }
            syncingSeekBar = false
        }
        updateOpacityLabel(effectiveBg, effectiveOpacity)

        inlineGlossSwitch.setChecked(cfg.inlineGlossEnabled, animate = false)
        tapLookupSwitch.setChecked(cfg.tapLookupEnabled, animate = false)
        autoPauseSwitch.setChecked(cfg.autoPauseOnLookup, animate = false)
        floatingLrSwitch.setChecked(cfg.showFloatingLrBar, animate = false)
        wordStatsSwitch.setChecked(cfg.wordStatsRecordingEnabled, animate = false)

        refreshPreview()
    }

    private fun refreshBgChipStyles(selectedKey: String = PolyglotRuntime.config.subtitleBgColor) {
        for (item in bgChips) {
            val active = item.key == selectedKey
            item.chipView.background = UiKit.rounded(
                fillColor = if (active) p.accentSoft else p.bgElevated,
                radiusPx = context.dp(10f),
                strokeColor = if (active) p.accent else p.strokeSubtle,
                strokeWidth = context.dp(1f),
            )
            item.chipView.setTextColor(if (active) p.accentText else p.textSecondary)
            item.chipView.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }

    private fun updateOpacityLabel(bgColorKey: String, opacityPct: Int) {
        opacityValueView.text = when (bgColorKey) {
            ConfigManager.BG_DEFAULT -> "跟随 YouTube"
            ConfigManager.BG_NONE -> "0%（无底色）"
            else -> "${opacityPct.coerceIn(0, 100)}%"
        }
    }

    private fun previewBgArgbFor(bgColorKey: String, opacityPct: Int): Int {
        val baseRgb = when (bgColorKey) {
            ConfigManager.BG_DEFAULT -> return 0xBF000000.toInt()
            ConfigManager.BG_NONE -> return 0x00000000
            ConfigManager.BG_CHARCOAL -> 0x18181F
            ConfigManager.BG_NAVY -> 0x0F172A
            ConfigManager.BG_WARM -> 0x1C1612
            else -> 0x000000
        }
        val alpha = (opacityPct.coerceIn(0, 100) * 255 + 50) / 100
        return (alpha shl 24) or baseRgb
    }

    private fun refreshPreview() {
        val cfg = PolyglotRuntime.config
        val color = cfg.highlightColorInt()
        val transColor = BilingualFormatter.translationLineColor(cfg)
        val bgKey = draggingBgColor ?: cfg.subtitleBgColor
        val bgOpacity = draggingOpacity ?: cfg.subtitleBgOpacity.coerceIn(0, 100)

        // Apply real-time subtitle background pill to previewText
        val previewBgArgb = previewBgArgbFor(bgKey, bgOpacity)
        previewText.background = if (Color.alpha(previewBgArgb) == 0) {
            null
        } else {
            UiKit.rounded(previewBgArgb, context.dp(7f))
        }

        stageHintLabel.text = when (bgKey) {
            ConfigManager.BG_DEFAULT -> "实时预览 · 原版底色"
            ConfigManager.BG_NONE -> "实时预览 · 透明无底"
            else -> "实时预览 · 不透明度 $bgOpacity%"
        }

        val englishAnnotated = SpannableStringBuilder().apply {
            append("This represents an ")
            val s1 = length
            append("unprecedented")
            setSpan(ForegroundColorSpan(color), s1, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            append(" ")
            val s2 = length
            append("breakthrough")
            setSpan(ForegroundColorSpan(color), s2, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            append(".")
        }
        val plainEnglish = "This represents an unprecedented breakthrough."
        val chineseTrans = "这代表着一次史无前例的重大突破。"
        val glossText = "unprecedented 史无前例的  ·  breakthrough 重大突破"

        val sb = SpannableStringBuilder()
        when (cfg.learningMode) {
            ConfigManager.LEARNING_CLASSIC_TRANSLATE -> {
                when (cfg.subtitleMode) {
                    ConfigManager.SUBTITLE_TRANSLATION_ONLY -> {
                        sb.append(chineseTrans)
                        sb.setSpan(ForegroundColorSpan(transColor), 0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    ConfigManager.SUBTITLE_TRANSLATION_FIRST -> {
                        sb.append(chineseTrans)
                        sb.setSpan(ForegroundColorSpan(transColor), 0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        sb.append("\n").append(plainEnglish)
                    }
                    else -> {
                        sb.append(plainEnglish).append("\n")
                        val trStart = sb.length
                        sb.append(chineseTrans)
                        sb.setSpan(ForegroundColorSpan(transColor), trStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
            }
            ConfigManager.LEARNING_SEMI_IMMERSIVE -> {
                sb.append(englishAnnotated).append("\n")
                val gs = sb.length
                sb.append(glossText)
                sb.setSpan(ForegroundColorSpan(0xFFFFE082.toInt()), gs, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            ConfigManager.LEARNING_MASKED_TRANSLATION -> {
                sb.append(englishAnnotated)
                if (cfg.inlineGlossEnabled) {
                    sb.append("\n")
                    val gs = sb.length
                    sb.append(glossText)
                    sb.setSpan(ForegroundColorSpan(0xFFFFE082.toInt()), gs, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                sb.append("\n")
                val ms = sb.length
                if (previewMaskRevealed) {
                    sb.append(chineseTrans)
                    sb.setSpan(ForegroundColorSpan(transColor), ms, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                } else {
                    sb.append("· 轻点显示译文 ·")
                    sb.setSpan(ForegroundColorSpan(0xFF94A3B8.toInt()), ms, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            else -> {
                when (cfg.subtitleMode) {
                    ConfigManager.SUBTITLE_TRANSLATION_ONLY -> {
                        sb.append(chineseTrans)
                        sb.setSpan(ForegroundColorSpan(transColor), 0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    ConfigManager.SUBTITLE_TRANSLATION_FIRST -> {
                        sb.append(chineseTrans)
                        sb.setSpan(ForegroundColorSpan(transColor), 0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        sb.append("\n").append(englishAnnotated)
                        if (cfg.inlineGlossEnabled) {
                            sb.append("\n")
                            val gs = sb.length
                            sb.append(glossText)
                            sb.setSpan(ForegroundColorSpan(0xFFFFE082.toInt()), gs, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                    }
                    else -> {
                        sb.append(englishAnnotated)
                        if (cfg.inlineGlossEnabled) {
                            sb.append("\n")
                            val gs = sb.length
                            sb.append(glossText)
                            sb.setSpan(ForegroundColorSpan(0xFFFFE082.toInt()), gs, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                        sb.append("\n")
                        val trStart = sb.length
                        sb.append(chineseTrans)
                        sb.setSpan(ForegroundColorSpan(transColor), trStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
            }
        }
        previewText.text = sb
    }
}
