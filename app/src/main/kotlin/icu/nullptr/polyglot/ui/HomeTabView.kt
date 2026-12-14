package icu.nullptr.polyglot.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import icu.nullptr.polyglot.core.ConfigManager
import icu.nullptr.polyglot.core.PolyglotBridge
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.ui.UiKit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HomeTabView(
    context: Context,
    private val onJumpToVocabTab: () -> Unit,
) : ScrollView(context) {

    private val statusText: TextView
    private val statVocabValue: TextView
    private val statMasteredValue: TextView
    private val statEncounterValue: TextView
    private val previewText: TextView
    private val modeCards = ArrayList<Pair<String, LinearLayout>>()
    private val colorChips = ArrayList<Pair<String, TextView>>()

    private val inlineGlossSwitch: Switch
    private val tapLookupSwitch: Switch
    private val autoPauseSwitch: Switch
    private val floatingLrSwitch: Switch

    init {
        isFillViewport = true
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(16f), context.dp(8f), context.dp(16f), context.dp(24f))
        }

        // 1. Hero Dashboard Card
        val heroCard = UiKit.card(context, topMarginDp = 4f).apply {
            background = UiKit.rounded(0xFF1A2436.toInt(), context.dp(20f), 0x334FC3F7, context.dp(1f))
        }
        val heroTop = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(context).apply {
                text = "PolyglotYT · 英语精听版"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
                typeface = Typeface.DEFAULT_BOLD
            })
        }
        statusText = TextView(context).apply {
            setTextColor(UiKit.ACCENT_CYAN)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, context.dp(3f), 0, 0)
        }
        titleCol.addView(statusText)

        val openYtBtn = UiKit.button(
            context = context,
            label = "▶ 打开 YouTube",
            bgColor = UiKit.ACCENT_GOLD,
            textColor = 0xFF12161F.toInt(),
        ) {
            PolyglotBridge.grantUriToYouTube(context)
            val launch = context.packageManager.getLaunchIntentForPackage(PolyglotBridge.YOUTUBE_PACKAGE)
            if (launch != null) {
                context.startActivity(launch)
            } else {
                Toast.makeText(context, "未找到已安装的 YouTube 客户端", Toast.LENGTH_SHORT).show()
            }
        }
        heroTop.addView(titleCol)
        heroTop.addView(openYtBtn)
        heroCard.addView(heroTop)

        // Stats Row
        val statsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = context.dp(14f) }
        }

        fun makeStatBox(label: String, accent: Int): Pair<LinearLayout, TextView> {
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = UiKit.rounded(0xFF131B29.toInt(), context.dp(14f))
                setPadding(context.dp(10f), context.dp(10f), context.dp(10f), context.dp(10f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = context.dp(8f)
                }
                setOnClickListener { onJumpToVocabTab() }
            }
            val valView = TextView(context).apply {
                text = "0"
                setTextColor(accent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                typeface = Typeface.DEFAULT_BOLD
            }
            val lblView = TextView(context).apply {
                text = label
                setTextColor(UiKit.TEXT_SECONDARY)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            }
            box.addView(valView)
            box.addView(lblView)
            return box to valView
        }

        val (b1, v1) = makeStatBox("词库总词数", UiKit.ACCENT_GOLD_TEXT)
        val (b2, v2) = makeStatBox("已掌握", UiKit.ACCENT_GREEN)
        val (b3, v3) = makeStatBox("视频偶遇次数", UiKit.ACCENT_CYAN)
        (b3.layoutParams as LinearLayout.LayoutParams).marginEnd = 0
        statVocabValue = v1
        statMasteredValue = v2
        statEncounterValue = v3
        statsRow.addView(b1)
        statsRow.addView(b2)
        statsRow.addView(b3)
        heroCard.addView(statsRow)
        container.addView(heroCard)

        // 2. Live Subtitle Preview Card
        val previewCard = UiKit.card(context)
        previewCard.addView(UiKit.sectionTitle(context, "字幕渲染实时预览", "修改下方模式或配色后，在 YouTube 内无需重启即时生效"))
        previewText = TextView(context).apply {
            gravity = Gravity.CENTER
            background = UiKit.rounded(0xFF0A0D12.toInt(), context.dp(14f), 0x22FFFFFF, context.dp(1f))
            setPadding(context.dp(14f), context.dp(14f), context.dp(14f), context.dp(14f))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = context.dp(10f) }
        }
        previewCard.addView(previewText)
        container.addView(previewCard)

        // 3. Learning Mode Selector Card
        val modeCard = UiKit.card(context)
        modeCard.addView(UiKit.sectionTitle(context, "字幕学习模式（类 Language Reactor / Relingo）"))

        val modeDefs = listOf(
            Triple(
                ConfigManager.LEARNING_BILINGUAL_HIGHLIGHT,
                "🌟 双语字幕 + 生词高亮（默认推荐）",
                "同时显示英文原句与中文翻译，自动把你生词本里的单词（含过去式/复数等变形）高亮标注。",
            ),
            Triple(
                ConfigManager.LEARNING_SEMI_IMMERSIVE,
                "🧠 半沉浸提示模式（隐藏整句译文）",
                "不显示整句中文翻译，只在原文字幕中给你的生词附上简明释义，训练直接听懂英文句子。",
            ),
            Triple(
                ConfigManager.LEARNING_MASKED_TRANSLATION,
                "👂 盲听遮罩模式（轻点揭晓译文）",
                "平时遮挡中文译文练听力，遇到没听懂的句子手指轻点一下字幕即可立即显示该句译文。",
            ),
            Triple(
                ConfigManager.LEARNING_CLASSIC_TRANSLATE,
                "💬 传统纯双语翻译",
                "原版纯净翻译体验，不做生词匹配与高亮。",
            ),
        )

        for ((key, title, desc) in modeDefs) {
            val item = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(context.dp(13f), context.dp(11f), context.dp(13f), context.dp(11f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = context.dp(9f) }
                addView(TextView(context).apply {
                    text = title
                    setTextColor(UiKit.TEXT_PRIMARY)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    typeface = Typeface.DEFAULT_BOLD
                })
                addView(TextView(context).apply {
                    text = desc
                    setTextColor(UiKit.TEXT_SECONDARY)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setPadding(0, context.dp(3f), 0, 0)
                })
                setOnClickListener {
                    PolyglotRuntime.config.learningMode = key
                    refreshState()
                }
            }
            modeCards += key to item
            modeCard.addView(item)
        }
        container.addView(modeCard)

        // 4. Highlight Color & Interactive Controls Card
        val interactCard = UiKit.card(context)
        interactCard.addView(UiKit.sectionTitle(context, "高亮配色与 Language Reactor 交互"))

        val colorRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(10f)
                bottomMargin = context.dp(6f)
            }
        }
        val colors = listOf(
            Triple(ConfigManager.COLOR_GOLD, "琥珀金", 0xFFFFD54F.toInt()),
            Triple(ConfigManager.COLOR_CYAN, "天空蓝", 0xFF4FC3F7.toInt()),
            Triple(ConfigManager.COLOR_GREEN, "薄荷绿", 0xFF81C784.toInt()),
            Triple(ConfigManager.COLOR_CORAL, "珊瑚橙", 0xFFFF8A65.toInt()),
        )
        for ((cKey, cName, cHex) in colors) {
            val chip = TextView(context).apply {
                text = "● $cName"
                setTextColor(cHex)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(context.dp(8f), context.dp(8f), context.dp(8f), context.dp(8f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = context.dp(6f)
                }
                setOnClickListener {
                    PolyglotRuntime.config.highlightColor = cKey
                    refreshState()
                }
            }
            colorChips += cKey to chip
            colorRow.addView(chip)
        }
        interactCard.addView(colorRow)
        interactCard.addView(UiKit.divider(context))

        val (r1, sw1) = UiKit.switchRow(
            context,
            "在生词旁附带[括号简明释义]",
            "例如显示 resilient[有韧性的]，无需暂停即可扫一眼词义",
            PolyglotRuntime.config.inlineGlossEnabled,
        ) {
            PolyglotRuntime.config.inlineGlossEnabled = it
            refreshPreview()
        }
        inlineGlossSwitch = sw1
        interactCard.addView(r1)

        val (r2, sw2) = UiKit.switchRow(
            context,
            "点词查词 & 一键加生词本",
            "看视频时手指轻点字幕任意英文单词，弹出音标发音与语境释义卡",
            PolyglotRuntime.config.tapLookupEnabled,
        ) { PolyglotRuntime.config.tapLookupEnabled = it }
        tapLookupSwitch = sw2
        interactCard.addView(r2)

        val (r3, sw3) = UiKit.switchRow(
            context,
            "查词时自动暂停视频",
            "打开词卡自动暂停，关闭词卡后自动继续播放",
            PolyglotRuntime.config.autoPauseOnLookup,
        ) { PolyglotRuntime.config.autoPauseOnLookup = it }
        autoPauseSwitch = sw3
        interactCard.addView(r3)

        val (r4, sw4) = UiKit.switchRow(
            context,
            "播放器显示精听悬浮控制条",
            "呼出播放器控制栏时同步显示 ⏮上句 · 🔄重播 · 🔁单句循环 · ⏭下句 · 📜台词本（也可长按播放器右上角翻译图标呼出）",
            PolyglotRuntime.config.showFloatingLrBar,
        ) { PolyglotRuntime.config.showFloatingLrBar = it }
        floatingLrSwitch = sw4
        interactCard.addView(r4)

        container.addView(interactCard)
        addView(container)
        refreshState()
    }

    fun refreshState() {
        val cfg = PolyglotRuntime.config
        val vocab = PolyglotRuntime.vocab

        val lastSeen = cfg.lastHostSeenMs
        statusText.text = if (lastSeen > 0L) {
            val t = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(lastSeen))
            "● 已与 YouTube 实时连通（最近同步 $t）"
        } else {
            "● 模块就绪 · 打开 YouTube 即可自动连通"
        }

        statVocabValue.text = vocab.activeCount().toString()
        statMasteredValue.text = vocab.masteredCount().toString()
        statEncounterValue.text = vocab.totalEncounters().toString()

        for ((key, cardView) in modeCards) {
            val active = cfg.learningMode == key
            cardView.background = UiKit.rounded(
                fillColor = if (active) 0xFF23324A.toInt() else UiKit.BG_ELEVATED,
                radiusPx = context.dp(14f),
                strokeColor = if (active) UiKit.ACCENT_CYAN else 0,
                strokeWidth = if (active) context.dp(1.5f) else 0,
            )
        }

        for ((cKey, chip) in colorChips) {
            val active = cfg.highlightColor == cKey
            chip.background = UiKit.rounded(
                fillColor = if (active) 0xFF263349.toInt() else UiKit.BG_INPUT,
                radiusPx = context.dp(11f),
                strokeColor = if (active) cfg.highlightColorInt() else 0,
                strokeWidth = if (active) context.dp(1.3f) else 0,
            )
        }

        if (inlineGlossSwitch.isChecked != cfg.inlineGlossEnabled) inlineGlossSwitch.isChecked = cfg.inlineGlossEnabled
        if (tapLookupSwitch.isChecked != cfg.tapLookupEnabled) tapLookupSwitch.isChecked = cfg.tapLookupEnabled
        if (autoPauseSwitch.isChecked != cfg.autoPauseOnLookup) autoPauseSwitch.isChecked = cfg.autoPauseOnLookup
        if (floatingLrSwitch.isChecked != cfg.showFloatingLrBar) floatingLrSwitch.isChecked = cfg.showFloatingLrBar

        refreshPreview()
    }

    private fun refreshPreview() {
        val cfg = PolyglotRuntime.config
        val color = cfg.highlightColorInt()
        val sb = SpannableStringBuilder()
        when (cfg.learningMode) {
            ConfigManager.LEARNING_CLASSIC_TRANSLATE -> {
                sb.append("This represents an unprecedented breakthrough.\n这代表着一次史无前例的重大突破。")
            }
            else -> {
                sb.append("This represents an ")
                val s1 = sb.length
                sb.append("unprecedented")
                val e1 = sb.length
                sb.setSpan(ForegroundColorSpan(color), s1, e1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(StyleSpan(Typeface.BOLD), s1, e1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(UnderlineSpan(), s1, e1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (cfg.learningMode == ConfigManager.LEARNING_SEMI_IMMERSIVE || cfg.inlineGlossEnabled) {
                    val gs = sb.length
                    sb.append("[史无前例的]")
                    sb.setSpan(ForegroundColorSpan(0xFFFFE082.toInt()), gs, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                sb.append(" ")
                val s2 = sb.length
                sb.append("breakthrough")
                val e2 = sb.length
                sb.setSpan(ForegroundColorSpan(color), s2, e2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(StyleSpan(Typeface.BOLD), s2, e2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(UnderlineSpan(), s2, e2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (cfg.learningMode == ConfigManager.LEARNING_SEMI_IMMERSIVE || cfg.inlineGlossEnabled) {
                    val gs = sb.length
                    sb.append("[重大突破]")
                    sb.setSpan(ForegroundColorSpan(0xFFFFE082.toInt()), gs, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                sb.append(".")
                when (cfg.learningMode) {
                    ConfigManager.LEARNING_BILINGUAL_HIGHLIGHT ->
                        sb.append("\n这代表着一次史无前例的重大突破。")
                    ConfigManager.LEARNING_MASKED_TRANSLATION -> {
                        val ms = sb.length
                        sb.append("\n🔒 点击显示中文译文")
                        sb.setSpan(ForegroundColorSpan(0xFFB0BEC5.toInt()), ms, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
            }
        }
        previewText.text = sb
    }
}
