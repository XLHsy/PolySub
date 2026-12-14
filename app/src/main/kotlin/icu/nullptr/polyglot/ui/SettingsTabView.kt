package icu.nullptr.polyglot.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import icu.nullptr.polyglot.core.ConfigManager
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.settings.SettingsOptions
import icu.nullptr.polyglot.translate.ConnectivityTestResult
import icu.nullptr.polyglot.translate.ConnectivityTester
import icu.nullptr.polyglot.ui.UiKit.dp

class SettingsTabView(private val activity: Activity) : ScrollView(activity) {
    private val enabledSwitch: Switch
    private val providerValueView: TextView
    private val langValueView: TextView
    private val orderValueView: TextView

    private val openAiBox: LinearLayout
    private val openAiEndpointInput: EditText
    private val openAiKeyInput: EditText
    private val openAiModelInput: EditText

    private val msBox: LinearLayout
    private val msEndpointInput: EditText
    private val msKeyInput: EditText
    private val msRegionInput: EditText

    private val testBtn: TextView
    private val mainHandler = Handler(Looper.getMainLooper())

    init {
        isFillViewport = true
        val cfg = PolyglotRuntime.config
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(16f), context.dp(8f), context.dp(16f), context.dp(24f))
        }

        // General Switch & Language Card
        val generalCard = UiKit.card(context, topMarginDp = 4f)
        generalCard.addView(UiKit.sectionTitle(context, "⚙️ 模块总开关与翻译引擎", "此处的修改会实时同步至 YouTube 客户端"))

        val (swRow, sw) = UiKit.switchRow(
            context,
            "启用 PolyglotYT 双语与英语学习模块",
            "关闭后将完全恢复 YouTube 原始单语字幕",
            cfg.enabled,
        ) { cfg.enabled = it }
        enabledSwitch = sw
        generalCard.addView(swRow)
        generalCard.addView(UiKit.divider(context))

        val (pRow, pVal) = selectorRow("翻译服务引擎", SettingsOptions.providerLabel(cfg.provider)) {
            val opts = SettingsOptions.providers
            AlertDialog.Builder(activity)
                .setTitle("选择翻译服务")
                .setItems(opts.map { it.label }.toTypedArray()) { _, idx ->
                    cfg.provider = opts[idx].value
                    refreshState()
                }
                .show()
        }
        providerValueView = pVal
        generalCard.addView(pRow)

        val (lRow, lVal) = selectorRow("翻译目标母语", SettingsOptions.languageLabel(cfg.targetLanguage)) {
            val opts = SettingsOptions.targetLanguages
            AlertDialog.Builder(activity)
                .setTitle("选择目标语言")
                .setItems(opts.map { it.label }.toTypedArray()) { _, idx ->
                    cfg.targetLanguage = opts[idx].value
                    refreshState()
                }
                .show()
        }
        langValueView = lVal
        generalCard.addView(lRow)

        val (oRow, oVal) = selectorRow("双语排版顺序", SettingsOptions.subtitleModeLabel(cfg.subtitleMode)) {
            val opts = SettingsOptions.subtitleMode
            AlertDialog.Builder(activity)
                .setTitle("选择双语排版顺序")
                .setItems(opts.map { it.label }.toTypedArray()) { _, idx ->
                    cfg.subtitleMode = opts[idx].value
                    refreshState()
                }
                .show()
        }
        orderValueView = oVal
        generalCard.addView(oRow)
        container.addView(generalCard)

        // OpenAI Compatible Config Box
        openAiBox = UiKit.card(context)
        openAiBox.addView(UiKit.sectionTitle(
            context,
            "🤖 OpenAI 兼容大模型 API 配置",
            "配置后不仅可用于高自然度字幕翻译，还能在视频查词卡中解锁深度 AI 语法语境拆解",
        ))
        openAiBox.addView(fieldLabel("API 端点 (Endpoint)"))
        openAiEndpointInput = UiKit.inputField(context, "https://api.openai.com/v1/chat/completions", cfg.openAiEndpoint)
        openAiBox.addView(openAiEndpointInput)

        openAiBox.addView(fieldLabel("API Key"))
        openAiKeyInput = UiKit.inputField(context, "sk-...", cfg.openAiApiKey, isPassword = true)
        openAiBox.addView(openAiKeyInput)

        openAiBox.addView(fieldLabel("模型名称 (Model)"))
        openAiModelInput = UiKit.inputField(context, "gpt-4o-mini / deepseek-chat / gemini-2.5-flash", cfg.openAiModel)
        openAiBox.addView(openAiModelInput)

        openAiBox.addView(
            UiKit.button(context, "保存大模型 API 配置", UiKit.ACCENT_GOLD, 0xFF12161F.toInt()) {
                saveApiInputs()
                Toast.makeText(context, "已保存并同步到 YouTube", Toast.LENGTH_SHORT).show()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = context.dp(12f) }
            },
        )
        container.addView(openAiBox)

        // Microsoft Translator Config Box
        msBox = UiKit.card(context)
        msBox.addView(UiKit.sectionTitle(
            context,
            "🌐 Microsoft 翻译配置",
            "默认免费使用 Edge 内置通道；可选填写 Azure API Key 作为备用降级通道",
        ))
        msBox.addView(fieldLabel("Azure 备用端点"))
        msEndpointInput = UiKit.inputField(context, "https://api.cognitive.microsofttranslator.com/translate", cfg.microsoftEndpoint)
        msBox.addView(msEndpointInput)

        msBox.addView(fieldLabel("Azure 备用 API Key（可留空）"))
        msKeyInput = UiKit.inputField(context, "可留空直接使用免费 Edge 翻译", cfg.microsoftApiKey, isPassword = true)
        msBox.addView(msKeyInput)

        msBox.addView(fieldLabel("Azure 区域（可留空）"))
        msRegionInput = UiKit.inputField(context, "例如 eastasia", cfg.microsoftRegion)
        msBox.addView(msRegionInput)

        msBox.addView(
            UiKit.button(context, "保存 Microsoft 配置", UiKit.ACCENT_GOLD, 0xFF12161F.toInt()) {
                saveApiInputs()
                Toast.makeText(context, "已保存并同步到 YouTube", Toast.LENGTH_SHORT).show()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = context.dp(12f) }
            },
        )
        container.addView(msBox)

        listOf(
            openAiEndpointInput,
            openAiKeyInput,
            openAiModelInput,
            msEndpointInput,
            msKeyInput,
            msRegionInput,
        ).forEach { field ->
            field.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    saveApiInputs()
                }
            })
        }

        // Connectivity Test Card
        val testCard = UiKit.card(context)
        testCard.addView(UiKit.sectionTitle(context, "⚡ 连通性测试", "使用当前选择的翻译服务发送一次真实翻译请求"))
        testBtn = UiKit.button(
            context = context,
            label = "⚡ 立即测试翻译服务连通性",
            bgColor = UiKit.BG_ELEVATED,
            textColor = UiKit.ACCENT_CYAN,
        ) {
            saveApiInputs()
            runConnectivityTest()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = context.dp(10f) }
        }
        testCard.addView(testBtn)
        container.addView(testCard)

        addView(container)
        refreshState()
    }

    private fun saveApiInputs() {
        val cfg = PolyglotRuntime.config
        cfg.openAiEndpoint = openAiEndpointInput.text?.toString()?.trim().orEmpty()
        cfg.openAiApiKey = openAiKeyInput.text?.toString()?.trim().orEmpty()
        cfg.openAiModel = openAiModelInput.text?.toString()?.trim().orEmpty()
        cfg.microsoftEndpoint = msEndpointInput.text?.toString()?.trim().orEmpty()
        cfg.microsoftApiKey = msKeyInput.text?.toString()?.trim().orEmpty()
        cfg.microsoftRegion = msRegionInput.text?.toString()?.trim().orEmpty()
    }

    private fun runConnectivityTest() {
        testBtn.isEnabled = false
        testBtn.text = "正在测试连通性…"
        Thread {
            val res = ConnectivityTester.testCurrentProvider()
            mainHandler.post {
                testBtn.isEnabled = true
                testBtn.text = "⚡ 立即测试翻译服务连通性"
                when (res) {
                    is ConnectivityTestResult.Success -> {
                        AlertDialog.Builder(activity)
                            .setTitle("✅ 连接成功")
                            .setMessage("测试原句：\n${ConnectivityTester.TEST_TEXT}\n\n翻译返回：\n${res.response}")
                            .setPositiveButton("太棒了", null)
                            .show()
                    }
                    is ConnectivityTestResult.Failure -> {
                        AlertDialog.Builder(activity)
                            .setTitle("❌ 连接失败")
                            .setMessage(res.message)
                            .setPositiveButton("确定", null)
                            .show()
                    }
                }
            }
        }.start()
    }

    fun refreshState() {
        val cfg = PolyglotRuntime.config
        if (enabledSwitch.isChecked != cfg.enabled) enabledSwitch.isChecked = cfg.enabled
        providerValueView.text = SettingsOptions.providerLabel(cfg.provider) + "  ›"
        langValueView.text = SettingsOptions.languageLabel(cfg.targetLanguage) + "  ›"
        orderValueView.text = SettingsOptions.subtitleModeLabel(cfg.subtitleMode) + "  ›"

        // Always keep OpenAI box accessible if provider == openai (or show as optional AI dictionary helper!)
        openAiBox.visibility = View.VISIBLE
        msBox.visibility = if (cfg.provider == ConfigManager.PROVIDER_MICROSOFT) View.VISIBLE else View.GONE
    }

    private fun selectorRow(title: String, value: String, onClick: () -> Unit): Pair<LinearLayout, TextView> {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, context.dp(11f), 0, context.dp(11f))
            setOnClickListener { onClick() }
        }
        val titleTv = TextView(context).apply {
            text = title
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val valTv = TextView(context).apply {
            text = "$value  ›"
            setTextColor(UiKit.ACCENT_CYAN)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        row.addView(titleTv)
        row.addView(valTv)
        return row to valTv
    }

    private fun fieldLabel(text: String): TextView =
        TextView(context).apply {
            this.text = text
            setTextColor(UiKit.TEXT_SECONDARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, context.dp(8f), 0, context.dp(4f))
        }
}
