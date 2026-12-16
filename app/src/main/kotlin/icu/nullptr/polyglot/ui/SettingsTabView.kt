package icu.nullptr.polyglot.ui

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import icu.nullptr.polyglot.core.ConfigManager
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.settings.SettingsOptions
import icu.nullptr.polyglot.sync.CloudSyncManager
import icu.nullptr.polyglot.translate.ConnectivityTestResult
import icu.nullptr.polyglot.translate.ConnectivityTester
import icu.nullptr.polyglot.ui.UiKit.dp
import icu.nullptr.polyglot.ui.UiKit.setButtonLabel

/**
 * Unified Settings + Cloud Sync tab (3-tab architecture).
 * Follows system Day/Night theme cleanly with de-boxed hairline-divided rows.
 */
class SettingsTabView(
    private val activity: Activity,
    private val onSafCreateBackup: () -> Unit,
    private val onSafOpenBackup: (alsoWriteBack: Boolean) -> Unit,
) : ScrollView(activity) {
    private val p = UiKit.palette(activity)
    private val mainHandler = Handler(Looper.getMainLooper())

    // Translation section
    private val enabledSwitch: UiKit.PillSwitch
    private val providerValueView: TextView
    private val langValueView: TextView
    private val orderValueView: TextView
    private val testStatusView: TextView
    private val testRow: LinearLayout

    // Optional credentials
    private val msWrap: LinearLayout
    private val msBadge: TextView
    private val msChevron: ImageView
    private val msBody: LinearLayout
    private val msEndpointInput: EditText
    private val msKeyInput: EditText
    private val msRegionInput: EditText
    private var msExpanded = false

    private val openAiHeaderTitle: TextView
    private val openAiBadge: TextView
    private val openAiChevron: ImageView
    private val openAiBody: LinearLayout
    private val openAiEndpointInput: EditText
    private val openAiKeyInput: EditText
    private val openAiModelInput: EditText
    private var openAiExpanded = false

    // Cloud Sync section (merged cleanly from former 4th tab)
    private val syncSummaryText: TextView
    private val syncNowBtn: LinearLayout
    private val syncAccountSummary: TextView
    private val syncChevron: ImageView
    private val syncConfigBody: LinearLayout
    private val gdriveSeg: TextView
    private val webDavSeg: TextView
    private val gistSeg: TextView
    private val gdrivePanel: LinearLayout
    private val gdriveFileStatusView: TextView
    private val webDavPanel: LinearLayout
    private val gistPanel: LinearLayout
    private val webDavUrlInput: EditText
    private val webDavUserInput: EditText
    private val webDavPassInput: EditText
    private val webDavPathInput: EditText
    private val gistTokenInput: EditText
    private val gistIdInput: EditText
    private var syncConfigExpanded: Boolean

    init {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        val cfg = PolyglotRuntime.config

        // Expand sync credentials automatically only if not yet configured
        syncConfigExpanded = cfg.safBackupUri.isBlank() && cfg.webdavUsername.isBlank() && cfg.gistToken.isBlank()

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(20f), context.dp(8f), context.dp(20f), context.dp(28f))
        }

        // 1. Page Header
        container.addView(
            UiKit.pageHeader(
                context = context,
                title = "设置",
                subtitle = "翻译与云端同步自动生效于 YouTube",
                p = p,
            ),
        )

        // 2. Translation & Subtitle Section (Clean hairline-divided rows)
        val (swRow, sw) = UiKit.switchRow(
            context = context,
            title = "双语字幕",
            subtitle = "关闭后恢复 YouTube 原始单语字幕",
            initialChecked = cfg.enabled,
            p = p,
        ) { cfg.enabled = it }
        enabledSwitch = sw
        container.addView(swRow)
        container.addView(UiKit.divider(context, p = p))

        val (pRow, pVal) = selectorRow("翻译引擎", SettingsOptions.providerLabel(cfg.provider)) {
            val opts = SettingsOptions.providers
            val curIdx = opts.indexOfFirst { it.value == cfg.provider }
            UiKit.showOptionSheet(
                activity = activity,
                title = "选择翻译引擎",
                options = opts.map { it.label },
                selectedIndex = curIdx,
                p = p,
            ) { idx ->
                cfg.provider = opts[idx].value
                refreshState()
            }
        }
        providerValueView = pVal
        container.addView(pRow)
        container.addView(UiKit.divider(context, p = p))

        val (lRow, lVal) = selectorRow("目标语言", SettingsOptions.languageLabel(cfg.targetLanguage)) {
            val opts = SettingsOptions.targetLanguages
            val curIdx = opts.indexOfFirst { it.value == cfg.targetLanguage }
            UiKit.showOptionSheet(
                activity = activity,
                title = "选择目标语言",
                options = opts.map { it.label },
                selectedIndex = curIdx,
                p = p,
            ) { idx ->
                cfg.targetLanguage = opts[idx].value
                refreshState()
            }
        }
        langValueView = lVal
        container.addView(lRow)
        container.addView(UiKit.divider(context, p = p))

        val (oRow, oVal) = selectorRow("双语顺序", SettingsOptions.subtitleModeLabel(cfg.subtitleMode)) {
            val opts = SettingsOptions.subtitleMode
            val curIdx = opts.indexOfFirst { it.value == cfg.subtitleMode }
            UiKit.showOptionSheet(
                activity = activity,
                title = "选择双语顺序",
                options = opts.map { it.label },
                selectedIndex = curIdx,
                p = p,
            ) { idx ->
                cfg.subtitleMode = opts[idx].value
                refreshState()
            }
        }
        orderValueView = oVal
        container.addView(oRow)
        container.addView(UiKit.divider(context, p = p))

        val (tRow, tVal) = selectorRow("测试翻译连接", "立即测试") {
            saveAllInputs()
            runConnectivityTest()
        }
        testRow = tRow
        testStatusView = tVal
        testStatusView.setTextColor(p.accentText)
        testStatusView.typeface = Typeface.DEFAULT_BOLD
        container.addView(testRow)
        container.addView(UiKit.divider(context, p = p))

        // 3. Collapsible Microsoft Azure Optional Credentials (only when Microsoft selected)
        msWrap = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val (msHeader, msB, msCh) = collapsibleRow("Microsoft Azure 备用密钥", "免费 Edge 通道无需填写") {
            msExpanded = !msExpanded
            refreshState()
        }
        msBadge = msB
        msChevron = msCh
        msWrap.addView(msHeader)

        msBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, context.dp(12f))
        }
        msBody.addView(UiKit.fieldLabel(context, "Azure 端点", p))
        msEndpointInput = UiKit.inputField(context, "https://api.cognitive.microsofttranslator.com/translate", cfg.microsoftEndpoint, p = p)
        msBody.addView(msEndpointInput)

        msBody.addView(UiKit.fieldLabel(context, "API Key（可留空）", p))
        msKeyInput = UiKit.inputField(context, "留空使用免费通道", cfg.microsoftApiKey, isPassword = true, p = p)
        msBody.addView(msKeyInput)

        msBody.addView(UiKit.fieldLabel(context, "区域（可留空）", p))
        msRegionInput = UiKit.inputField(context, "例如 eastasia", cfg.microsoftRegion, p = p)
        msBody.addView(msRegionInput)
        msWrap.addView(msBody)
        msWrap.addView(UiKit.divider(context, p = p))
        container.addView(msWrap)

        // 4. Collapsible OpenAI / AI Context Analysis Credentials
        val (oaHeader, oaB, oaCh) = collapsibleRow("AI 语境解析接口", "配置后解锁词卡深度语法拆解") {
            if (PolyglotRuntime.config.provider != ConfigManager.PROVIDER_OPENAI) {
                openAiExpanded = !openAiExpanded
                refreshState()
            }
        }
        openAiHeaderTitle = oaHeader.findViewWithTag("col_title")
        openAiBadge = oaB
        openAiChevron = oaCh
        container.addView(oaHeader)

        openAiBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, context.dp(12f))
        }
        openAiBody.addView(UiKit.fieldLabel(context, "接口地址", p))
        openAiEndpointInput = UiKit.inputField(context, "https://api.openai.com/v1/chat/completions", cfg.openAiEndpoint, p = p)
        openAiBody.addView(openAiEndpointInput)

        openAiBody.addView(UiKit.fieldLabel(context, "API Key", p))
        openAiKeyInput = UiKit.inputField(context, "sk-...", cfg.openAiApiKey, isPassword = true, p = p)
        openAiBody.addView(openAiKeyInput)

        openAiBody.addView(UiKit.fieldLabel(context, "模型名称", p))
        openAiModelInput = UiKit.inputField(context, "gpt-4o-mini / deepseek-chat / gemini-2.5-flash", cfg.openAiModel, p = p)
        openAiBody.addView(openAiModelInput)
        container.addView(openAiBody)

        // 5. Cloud Sync Section (Unified into Tab 3!)
        container.addView(UiKit.sectionHeader(context, "云端同步", topMarginDp = 24f, p = p))

        syncSummaryText = TextView(context).apply {
            text = cfg.lastSyncSummary
            setTextColor(p.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(context.dp(2f), 0, context.dp(2f), context.dp(12f))
        }
        container.addView(syncSummaryText)

        syncNowBtn = UiKit.button(
            context = context,
            label = "立即双向同步",
            bgColor = p.accent,
            textColor = p.accentOnFill,
            icon = UiIcons.Icon.SYNC,
            rippleColor = p.ripple,
        ) { triggerSync(CloudSyncManager.SyncMode.BIDIRECTIONAL_MERGE) }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        container.addView(syncNowBtn)

        val secondarySyncRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = context.dp(8f)
                bottomMargin = context.dp(10f)
            }
        }
        secondarySyncRow.addView(
            UiKit.button(
                context = context,
                label = "从云端拉取",
                bgColor = p.bgElevated,
                textColor = p.textPrimary,
                icon = UiIcons.Icon.IMPORT,
                compact = true,
                rippleColor = p.ripple,
            ) { triggerSync(CloudSyncManager.SyncMode.PULL_MERGE) }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = context.dp(8f)
                }
            },
        )
        secondarySyncRow.addView(
            UiKit.button(
                context = context,
                label = "上传覆盖云端",
                bgColor = p.bgElevated,
                textColor = p.textSecondary,
                icon = UiIcons.Icon.EXPORT,
                compact = true,
                rippleColor = p.ripple,
            ) {
                UiKit.showConfirmSheet(
                    activity = activity,
                    title = "覆盖云端备份？",
                    message = "将以本机当前词库覆盖远程文件。多设备日常同步建议优先使用「立即双向同步」。",
                    confirmLabel = "覆盖上传",
                    p = p,
                ) {
                    triggerSync(CloudSyncManager.SyncMode.PUSH_OVERWRITE)
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        container.addView(secondarySyncRow)
        container.addView(UiKit.divider(context, p = p))

        // Collapsible Cloud Account Config
        val (syncAccHeader, syncAccBadge, syncAccCh) = collapsibleRow(
            "同步方式与账号",
            "支持 Google 云盘（零配置）、坚果云 WebDAV 与 GitHub Gist",
        ) {
            syncConfigExpanded = !syncConfigExpanded
            refreshSyncUI()
        }
        syncAccountSummary = syncAccBadge
        syncChevron = syncAccCh
        container.addView(syncAccHeader)

        syncConfigBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, context.dp(6f), 0, context.dp(8f))
        }

        val segTrack = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = UiKit.rounded(p.bgElevated, context.dp(12f))
            setPadding(context.dp(3f), context.dp(3f), context.dp(3f), context.dp(3f))
        }
        gdriveSeg = TextView(context).apply {
            text = "Google 云盘"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            gravity = Gravity.CENTER
            setPadding(context.dp(4f), context.dp(8.5f), context.dp(4f), context.dp(8.5f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                cfg.syncProvider = ConfigManager.SYNC_GDRIVE_SAF
                refreshSyncUI()
            }
        }
        webDavSeg = TextView(context).apply {
            text = "WebDAV"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            gravity = Gravity.CENTER
            setPadding(context.dp(4f), context.dp(8.5f), context.dp(4f), context.dp(8.5f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                cfg.syncProvider = ConfigManager.SYNC_WEBDAV
                refreshSyncUI()
            }
        }
        gistSeg = TextView(context).apply {
            text = "GitHub Gist"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            gravity = Gravity.CENTER
            setPadding(context.dp(4f), context.dp(8.5f), context.dp(4f), context.dp(8.5f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                cfg.syncProvider = ConfigManager.SYNC_GIST
                refreshSyncUI()
            }
        }
        segTrack.addView(gdriveSeg)
        segTrack.addView(webDavSeg)
        segTrack.addView(gistSeg)
        syncConfigBody.addView(segTrack)

        gdrivePanel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, context.dp(10f), 0, context.dp(4f))
        }
        gdriveFileStatusView = TextView(context).apply {
            setTextColor(p.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setLineSpacing(0f, 1.25f)
            background = UiKit.rounded(p.bgInput, context.dp(12f), p.strokeSubtle, context.dp(1f))
            setPadding(context.dp(13f), context.dp(10f), context.dp(13f), context.dp(10f))
        }
        gdrivePanel.addView(gdriveFileStatusView)

        val gdriveBtnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = context.dp(10f) }
        }
        gdriveBtnRow.addView(
            UiKit.button(
                context = context,
                label = "新建并备份",
                bgColor = p.bgElevated,
                textColor = p.textPrimary,
                icon = UiIcons.Icon.EXPORT,
                compact = true,
                rippleColor = p.ripple,
            ) { onSafCreateBackup() }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = context.dp(8f)
                }
            },
        )
        gdriveBtnRow.addView(
            UiKit.button(
                context = context,
                label = "选择已有备份",
                bgColor = p.bgElevated,
                textColor = p.accentText,
                icon = UiIcons.Icon.IMPORT,
                compact = true,
                rippleColor = p.ripple,
            ) { onSafOpenBackup(false) }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        gdrivePanel.addView(gdriveBtnRow)
        syncConfigBody.addView(gdrivePanel)

        webDavPanel = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        webDavPanel.addView(UiKit.fieldLabel(context, "服务器地址", p))
        webDavUrlInput = UiKit.inputField(context, "https://dav.jianguoyun.com/dav/", cfg.webdavUrl, p = p)
        webDavPanel.addView(webDavUrlInput)

        webDavPanel.addView(UiKit.fieldLabel(context, "账号邮箱", p))
        webDavUserInput = UiKit.inputField(context, "yourname@example.com", cfg.webdavUsername, p = p)
        webDavPanel.addView(webDavUserInput)

        webDavPanel.addView(UiKit.fieldLabel(context, "应用专用密码", p))
        webDavPassInput = UiKit.inputField(context, "在坚果云安全选项中生成", cfg.webdavPassword, isPassword = true, p = p)
        webDavPanel.addView(webDavPassInput)

        webDavPanel.addView(UiKit.fieldLabel(context, "远程文件路径", p))
        webDavPathInput = UiKit.inputField(context, "PolyglotYT/polyglot_sync.json", cfg.webdavPath, p = p)
        webDavPanel.addView(webDavPathInput)
        syncConfigBody.addView(webDavPanel)

        gistPanel = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        gistPanel.addView(UiKit.fieldLabel(context, "Personal Access Token（含 gist 权限）", p))
        gistTokenInput = UiKit.inputField(context, "ghp_...", cfg.gistToken, isPassword = true, p = p)
        gistPanel.addView(gistTokenInput)

        gistPanel.addView(UiKit.fieldLabel(context, "Gist ID（首次留空自动创建）", p))
        gistIdInput = UiKit.inputField(context, "多设备填同一个 ID", cfg.gistId, p = p)
        gistPanel.addView(gistIdInput)
        syncConfigBody.addView(gistPanel)

        container.addView(syncConfigBody)

        // Auto-save watcher on all inputs
        listOf(
            openAiEndpointInput,
            openAiKeyInput,
            openAiModelInput,
            msEndpointInput,
            msKeyInput,
            msRegionInput,
            webDavUrlInput,
            webDavUserInput,
            webDavPassInput,
            webDavPathInput,
            gistTokenInput,
            gistIdInput,
        ).forEach { field ->
            field.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    saveAllInputs()
                    updateBadges()
                }
            })
        }

        addView(container)
        refreshState()
    }

    private fun saveAllInputs() {
        val cfg = PolyglotRuntime.config
        cfg.openAiEndpoint = openAiEndpointInput.text?.toString()?.trim().orEmpty()
        cfg.openAiApiKey = openAiKeyInput.text?.toString()?.trim().orEmpty()
        cfg.openAiModel = openAiModelInput.text?.toString()?.trim().orEmpty()
        cfg.microsoftEndpoint = msEndpointInput.text?.toString()?.trim().orEmpty()
        cfg.microsoftApiKey = msKeyInput.text?.toString()?.trim().orEmpty()
        cfg.microsoftRegion = msRegionInput.text?.toString()?.trim().orEmpty()
        cfg.webdavUrl = webDavUrlInput.text?.toString()?.trim().orEmpty()
        cfg.webdavUsername = webDavUserInput.text?.toString()?.trim().orEmpty()
        cfg.webdavPassword = webDavPassInput.text?.toString().orEmpty()
        cfg.webdavPath = webDavPathInput.text?.toString()?.trim().orEmpty().ifBlank { "PolyglotYT/polyglot_sync.json" }
        cfg.gistToken = gistTokenInput.text?.toString()?.trim().orEmpty()
        cfg.gistId = gistIdInput.text?.toString()?.trim().orEmpty()
    }

    private fun runConnectivityTest() {
        testRow.isEnabled = false
        testStatusView.text = "测试中…"
        Thread {
            val res = ConnectivityTester.testCurrentProvider()
            mainHandler.post {
                testRow.isEnabled = true
                testStatusView.text = "立即测试"
                when (res) {
                    is ConnectivityTestResult.Success -> {
                        UiKit.showMessageSheet(
                            activity = activity,
                            title = "连接成功",
                            message = "原句：${ConnectivityTester.TEST_TEXT}\n译文：${res.response}",
                            accentColor = p.success,
                            p = p,
                        )
                    }
                    is ConnectivityTestResult.Failure -> {
                        UiKit.showMessageSheet(
                            activity = activity,
                            title = "连接失败",
                            message = res.message,
                            accentColor = p.danger,
                            p = p,
                        )
                    }
                }
            }
        }.start()
    }

    private fun triggerSync(mode: CloudSyncManager.SyncMode) {
        saveAllInputs()
        syncNowBtn.isEnabled = false
        syncNowBtn.setButtonLabel("同步中…")
        syncSummaryText.text = "正在连接云端…"

        CloudSyncManager.syncAsync(mode) { outcome ->
            syncNowBtn.isEnabled = true
            syncNowBtn.setButtonLabel("立即双向同步")
            gistIdInput.setText(PolyglotRuntime.config.gistId)
            refreshState()
            Toast.makeText(context, outcome.message, Toast.LENGTH_LONG).show()
            when (outcome.needsSafPicker) {
                CloudSyncManager.SafPickerAction.CREATE_FOR_WRITE -> onSafCreateBackup()
                CloudSyncManager.SafPickerAction.OPEN_FOR_READ ->
                    onSafOpenBackup(mode == CloudSyncManager.SyncMode.BIDIRECTIONAL_MERGE)
                CloudSyncManager.SafPickerAction.NONE -> Unit
            }
        }
    }

    private fun updateBadges() {
        val cfg = PolyglotRuntime.config
        val hasOaKey = cfg.openAiApiKey.isNotBlank()
        openAiBadge.text = if (hasOaKey) "已配置" else "未配置"
        openAiBadge.setTextColor(if (hasOaKey) p.success else p.textMuted)
        openAiBadge.background = UiKit.rounded(if (hasOaKey) p.successSoft else p.bgElevated, context.dp(8f))

        val hasMsKey = cfg.microsoftApiKey.isNotBlank()
        msBadge.text = if (hasMsKey) "已填密钥" else "免费通道"
        msBadge.setTextColor(if (hasMsKey) p.success else p.textSecondary)
        msBadge.background = UiKit.rounded(if (hasMsKey) p.successSoft else p.bgElevated, context.dp(8f))

        val provider = cfg.syncProvider
        val syncConfigured = when (provider) {
            ConfigManager.SYNC_GDRIVE_SAF -> cfg.safBackupUri.isNotBlank()
            ConfigManager.SYNC_GIST -> cfg.gistToken.isNotBlank()
            else -> cfg.webdavUsername.isNotBlank() && cfg.webdavPassword.isNotBlank()
        }
        syncAccountSummary.text = when {
            provider == ConfigManager.SYNC_GDRIVE_SAF && syncConfigured -> "Google 云盘"
            provider == ConfigManager.SYNC_GDRIVE_SAF -> "免配置"
            provider == ConfigManager.SYNC_GIST && syncConfigured -> "Gist"
            provider == ConfigManager.SYNC_WEBDAV && syncConfigured -> "WebDAV"
            else -> "未配置"
        }
        syncAccountSummary.setTextColor(
            when {
                syncConfigured -> p.success
                provider == ConfigManager.SYNC_GDRIVE_SAF -> p.accentText
                else -> p.textMuted
            },
        )
        syncAccountSummary.background = UiKit.rounded(
            when {
                syncConfigured -> p.successSoft
                provider == ConfigManager.SYNC_GDRIVE_SAF -> p.accentSoft
                else -> p.bgElevated
            },
            context.dp(8f),
        )
    }

    fun refreshState() {
        val cfg = PolyglotRuntime.config
        enabledSwitch.setChecked(cfg.enabled, animate = false)
        providerValueView.text = SettingsOptions.providerLabel(cfg.provider)
        langValueView.text = SettingsOptions.languageLabel(cfg.targetLanguage)
        orderValueView.text = SettingsOptions.subtitleModeLabel(cfg.subtitleMode)
        syncSummaryText.text = cfg.lastSyncSummary

        updateBadges()

        val isMs = cfg.provider == ConfigManager.PROVIDER_MICROSOFT
        msWrap.visibility = if (isMs) View.VISIBLE else View.GONE
        val showMs = msExpanded || cfg.microsoftApiKey.isNotBlank()
        msBody.visibility = if (showMs) View.VISIBLE else View.GONE
        msChevron.setImageDrawable(
            UiIcons.drawable(context, if (showMs) UiIcons.Icon.CHEVRON_DOWN else UiIcons.Icon.CHEVRON_RIGHT, p.textMuted, 16f, 2f),
        )

        val isOaPrimary = cfg.provider == ConfigManager.PROVIDER_OPENAI
        openAiHeaderTitle.text = if (isOaPrimary) "OpenAI 接口配置" else "AI 语境解析接口"
        val showOa = isOaPrimary || openAiExpanded
        openAiBody.visibility = if (showOa) View.VISIBLE else View.GONE
        openAiChevron.visibility = if (isOaPrimary) View.GONE else View.VISIBLE
        openAiChevron.setImageDrawable(
            UiIcons.drawable(context, if (showOa) UiIcons.Icon.CHEVRON_DOWN else UiIcons.Icon.CHEVRON_RIGHT, p.textMuted, 16f, 2f),
        )

        refreshSyncUI()
    }

    private fun refreshSyncUI() {
        val cfg = PolyglotRuntime.config
        val provider = cfg.syncProvider
        val isGdrive = provider == ConfigManager.SYNC_GDRIVE_SAF
        val isGist = provider == ConfigManager.SYNC_GIST
        val isWebDav = !isGdrive && !isGist

        syncConfigBody.visibility = if (syncConfigExpanded) View.VISIBLE else View.GONE
        syncChevron.setImageDrawable(
            UiIcons.drawable(context, if (syncConfigExpanded) UiIcons.Icon.CHEVRON_DOWN else UiIcons.Icon.CHEVRON_RIGHT, p.textMuted, 16f, 2f),
        )
        gdrivePanel.visibility = if (isGdrive) View.VISIBLE else View.GONE
        webDavPanel.visibility = if (isWebDav) View.VISIBLE else View.GONE
        gistPanel.visibility = if (isGist) View.VISIBLE else View.GONE

        gdriveFileStatusView.text = if (cfg.safBackupUri.isNotBlank()) {
            val name = cfg.safBackupName.ifBlank { CloudSyncManager.SAF_DEFAULT_FILENAME }
            "已绑定备份文件：$name\n点击上方「立即双向同步」即可合并词库与设置；若云端禁止静默覆写将自动拉起保存面板。"
        } else {
            "免配置同步：通过安卓系统文件选择器直接读写手机里的 Google 云端硬盘（亦支持 OneDrive / 本地存储）。点击下方「新建并备份」后，在左上角菜单选择「Google 云端硬盘」保存即可。"
        }

        val activeBg = if (p.isDark) 0xFF2B2B34.toInt() else Color.WHITE
        val activeStroke = if (p.isDark) 0x1AFFFFFF else 0x12000000

        fun styleSeg(tv: TextView, active: Boolean) {
            tv.background = if (active) UiKit.rounded(activeBg, context.dp(9f), activeStroke, context.dp(1f)) else null
            tv.setTextColor(if (active) p.textPrimary else p.textSecondary)
            tv.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        styleSeg(gdriveSeg, isGdrive)
        styleSeg(webDavSeg, isWebDav)
        styleSeg(gistSeg, isGist)

        updateBadges()
    }

    private fun selectorRow(title: String, value: String, onClick: () -> Unit): Pair<LinearLayout, TextView> {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.clearRipple(context.dp(10f), p.ripple)
            setPadding(context.dp(2f), context.dp(14f), context.dp(2f), context.dp(14f))
            setOnClickListener { onClick() }
        }
        val titleTv = TextView(context).apply {
            text = title
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val valTv = TextView(context).apply {
            text = value
            setTextColor(p.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(0, 0, context.dp(6f), 0)
        }
        val arrowIv = UiIcons.imageView(context, UiIcons.Icon.CHEVRON_RIGHT, p.textMuted, 15f, 2f).apply {
            layoutParams = LinearLayout.LayoutParams(context.dp(15f), context.dp(15f))
        }
        row.addView(titleTv)
        row.addView(valTv)
        row.addView(arrowIv)
        return row to valTv
    }

    private fun collapsibleRow(
        title: String,
        subtitle: String,
        onToggle: () -> Unit,
    ): Triple<LinearLayout, TextView, ImageView> {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.clearRipple(context.dp(10f), p.ripple)
            setPadding(context.dp(2f), context.dp(13f), context.dp(2f), context.dp(13f))
            setOnClickListener { onToggle() }
        }
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = context.dp(8f)
            }
            addView(TextView(context).apply {
                tag = "col_title"
                text = title
                setTextColor(p.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            })
            addView(TextView(context).apply {
                text = subtitle
                setTextColor(p.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, context.dp(2f), 0, 0)
            })
        }
        val badge = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(context.dp(8f), context.dp(3f), context.dp(8f), context.dp(3f))
        }
        val chevron = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(context.dp(16f), context.dp(16f)).apply {
                marginStart = context.dp(6f)
            }
        }
        row.addView(col)
        row.addView(badge)
        row.addView(chevron)
        return Triple(row, badge, chevron)
    }
}
