package icu.nullptr.polyglot.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import icu.nullptr.polyglot.core.ConfigManager
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.sync.CloudSyncManager
import icu.nullptr.polyglot.ui.UiKit.dp

class SyncTabView(context: Context) : ScrollView(context) {
    private val lastSyncText: TextView
    private val webDavChip: TextView
    private val gistChip: TextView
    private val webDavPanel: LinearLayout
    private val gistPanel: LinearLayout

    private val urlInput: EditText
    private val userInput: EditText
    private val passInput: EditText
    private val pathInput: EditText

    private val gistTokenInput: EditText
    private val gistIdInput: EditText
    private val syncBtn: TextView

    init {
        isFillViewport = true
        val cfg = PolyglotRuntime.config
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(16f), context.dp(8f), context.dp(16f), context.dp(24f))
        }

        // Status Card
        val statusCard = UiKit.card(context, topMarginDp = 4f).apply {
            background = UiKit.rounded(0xFF1A2436.toInt(), context.dp(18f), 0x334FC3F7, context.dp(1f))
        }
        statusCard.addView(UiKit.sectionTitle(
            context,
            "☁️ 生词本与配置云端同步",
            "多设备双向增量合并：保留最新词义修改、删除记录与视频累计偶遇次数，绝不丢词",
        ))
        lastSyncText = TextView(context).apply {
            text = "同步状态：${cfg.lastSyncSummary}"
            setTextColor(UiKit.ACCENT_CYAN)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, context.dp(10f), 0, 0)
        }
        statusCard.addView(lastSyncText)
        container.addView(statusCard)

        // Provider Selector Card
        val configCard = UiKit.card(context)
        configCard.addView(UiKit.sectionTitle(context, "选择云同步方式"))

        val providerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = context.dp(10f) }
        }
        webDavChip = TextView(context).apply {
            text = "🗂 WebDAV (坚果云/Alist)"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(context.dp(10f), context.dp(10f), context.dp(10f), context.dp(10f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = context.dp(8f)
            }
            setOnClickListener {
                cfg.syncProvider = ConfigManager.SYNC_WEBDAV
                refreshProviderUI()
            }
        }
        gistChip = TextView(context).apply {
            text = "🐙 GitHub 私密 Gist"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(context.dp(10f), context.dp(10f), context.dp(10f), context.dp(10f))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                cfg.syncProvider = ConfigManager.SYNC_GIST
                refreshProviderUI()
            }
        }
        providerRow.addView(webDavChip)
        providerRow.addView(gistChip)
        configCard.addView(providerRow)

        // WebDAV Panel
        webDavPanel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = context.dp(12f) }
        }
        webDavPanel.addView(label(context, "WebDAV 服务器地址"))
        urlInput = UiKit.inputField(context, "https://dav.jianguoyun.com/dav/", cfg.webdavUrl)
        webDavPanel.addView(urlInput)

        webDavPanel.addView(label(context, "账号 / 邮箱"))
        userInput = UiKit.inputField(context, "例如 yourname@example.com", cfg.webdavUsername)
        webDavPanel.addView(userInput)

        webDavPanel.addView(label(context, "应用专用密码（非登录密码）"))
        passInput = UiKit.inputField(context, "坚果云请在「账户信息 -> 安全选项」生成应用密码", cfg.webdavPassword, isPassword = true)
        webDavPanel.addView(passInput)

        webDavPanel.addView(label(context, "远程同步文件路径"))
        pathInput = UiKit.inputField(context, "PolyglotYT/polyglot_sync.json", cfg.webdavPath)
        webDavPanel.addView(pathInput)
        configCard.addView(webDavPanel)

        // GitHub Gist Panel
        gistPanel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = context.dp(12f) }
        }
        gistPanel.addView(label(context, "GitHub Personal Access Token（需含 gist 权限）"))
        gistTokenInput = UiKit.inputField(context, "ghp_xxxxxxxxxxxxxxxxxxxx", cfg.gistToken, isPassword = true)
        gistPanel.addView(gistTokenInput)

        gistPanel.addView(label(context, "Gist ID（首次同步留空即可自动创建私密 Secret Gist）"))
        gistIdInput = UiKit.inputField(context, "首次留空自动创建，多设备填同一个 ID", cfg.gistId)
        gistPanel.addView(gistIdInput)
        configCard.addView(gistPanel)

        listOf(urlInput, userInput, passInput, pathInput, gistTokenInput, gistIdInput).forEach { field ->
            field.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    saveInputs()
                }
            })
        }

        container.addView(configCard)

        // Sync Action Buttons Card
        val actionCard = UiKit.card(context)
        actionCard.addView(UiKit.sectionTitle(context, "同步操作"))

        syncBtn = UiKit.button(
            context = context,
            label = "🔄 保存配置并立即双向合并同步（推荐）",
            bgColor = UiKit.ACCENT_GOLD,
            textColor = 0xFF12161F.toInt(),
        ) { triggerSync(CloudSyncManager.SyncMode.BIDIRECTIONAL_MERGE) }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = context.dp(10f) }
        }
        actionCard.addView(syncBtn)

        val subActions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = context.dp(8f) }
        }
        subActions.addView(
            UiKit.button(context, "⬆️ 仅上传覆盖云端", UiKit.BG_ELEVATED, UiKit.TEXT_PRIMARY) {
                triggerSync(CloudSyncManager.SyncMode.PUSH_OVERWRITE)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = context.dp(6f)
                }
            },
        )
        subActions.addView(
            UiKit.button(context, "⬇️ 从云端拉取合并", UiKit.BG_ELEVATED, UiKit.ACCENT_CYAN) {
                triggerSync(CloudSyncManager.SyncMode.PULL_MERGE)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        actionCard.addView(subActions)
        container.addView(actionCard)

        addView(container)
        refreshProviderUI()
    }

    private fun saveInputs() {
        val cfg = PolyglotRuntime.config
        cfg.webdavUrl = urlInput.text?.toString()?.trim().orEmpty()
        cfg.webdavUsername = userInput.text?.toString()?.trim().orEmpty()
        cfg.webdavPassword = passInput.text?.toString().orEmpty()
        cfg.webdavPath = pathInput.text?.toString()?.trim().orEmpty().ifBlank { "PolyglotYT/polyglot_sync.json" }
        cfg.gistToken = gistTokenInput.text?.toString()?.trim().orEmpty()
        cfg.gistId = gistIdInput.text?.toString()?.trim().orEmpty()
    }

    private fun triggerSync(mode: CloudSyncManager.SyncMode) {
        saveInputs()
        syncBtn.isEnabled = false
        syncBtn.text = "正在与云端同步…"
        lastSyncText.text = "同步状态：正在连接云端…"

        CloudSyncManager.syncAsync(mode) { outcome ->
            syncBtn.isEnabled = true
            syncBtn.text = "🔄 保存配置并立即双向合并同步（推荐）"
            gistIdInput.setText(PolyglotRuntime.config.gistId)
            refreshState()
            Toast.makeText(context, outcome.message, Toast.LENGTH_LONG).show()
        }
    }

    fun refreshState() {
        lastSyncText.text = "同步状态：${PolyglotRuntime.config.lastSyncSummary}"
        refreshProviderUI()
    }

    private fun refreshProviderUI() {
        val isGist = PolyglotRuntime.config.syncProvider == ConfigManager.SYNC_GIST
        webDavPanel.visibility = if (isGist) View.GONE else View.VISIBLE
        gistPanel.visibility = if (isGist) View.VISIBLE else View.GONE

        webDavChip.background = UiKit.rounded(
            if (!isGist) 0xFF253752.toInt() else UiKit.BG_INPUT,
            context.dp(12f),
            strokeColor = if (!isGist) UiKit.ACCENT_CYAN else 0,
            strokeWidth = if (!isGist) context.dp(1.3f) else 0,
        )
        webDavChip.setTextColor(if (!isGist) Color.WHITE else UiKit.TEXT_SECONDARY)

        gistChip.background = UiKit.rounded(
            if (isGist) 0xFF253752.toInt() else UiKit.BG_INPUT,
            context.dp(12f),
            strokeColor = if (isGist) UiKit.ACCENT_CYAN else 0,
            strokeWidth = if (isGist) context.dp(1.3f) else 0,
        )
        gistChip.setTextColor(if (isGist) Color.WHITE else UiKit.TEXT_SECONDARY)
    }

    private fun label(context: Context, text: String): TextView =
        TextView(context).apply {
            this.text = text
            setTextColor(UiKit.TEXT_SECONDARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, context.dp(8f), 0, context.dp(4f))
        }
}
