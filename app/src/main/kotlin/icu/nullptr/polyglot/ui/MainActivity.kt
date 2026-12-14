package icu.nullptr.polyglot.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import icu.nullptr.polyglot.core.PolyglotBridge
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.ui.UiKit.dp

class MainActivity : Activity() {
    private lateinit var homeTab: HomeTabView
    private lateinit var vocabTab: VocabTabView
    private lateinit var syncTab: SyncTabView
    private lateinit var settingsTab: SettingsTabView

    private val navItems = ArrayList<Pair<LinearLayout, TextView>>()
    private var currentTab = 0
    private var pendingExportContent: String? = null

    private val stateListener: () -> Unit = {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                refreshActiveTab()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PolyglotRuntime.initForApp(this)
        PolyglotBridge.grantUriToYouTube(this)

        configureWindowStyling()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(UiKit.BG_PAGE)
        }

        val contentFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }

        homeTab = HomeTabView(this, onJumpToVocabTab = { switchTab(1) })
        vocabTab = VocabTabView(
            activity = this,
            onPickImportFile = { launchImportFilePicker() },
            onExportToFile = { fileName, mime, content -> launchExportFileCreator(fileName, mime, content) },
        )
        syncTab = SyncTabView(this)
        settingsTab = SettingsTabView(this)

        contentFrame.addView(homeTab)
        contentFrame.addView(vocabTab)
        contentFrame.addView(syncTab)
        contentFrame.addView(settingsTab)
        root.addView(contentFrame)

        // Bottom Navigation Bar
        val bottomNav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(UiKit.BG_SURFACE)
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
        }

        val tabs = listOf(
            "🏠" to "精听模式",
            "📚" to "生词本",
            "☁️" to "云同步",
            "⚙️" to "翻译引擎",
        )
        tabs.forEachIndexed { index, (icon, label) ->
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4f), dp(6f), dp(4f), dp(6f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { switchTab(index) }
            }
            val iconView = TextView(this).apply {
                text = icon
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                gravity = Gravity.CENTER
            }
            val textView = TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(0, dp(2f), 0, 0)
            }
            cell.addView(iconView)
            cell.addView(textView)
            navItems += cell to textView
            bottomNav.addView(cell)
        }

        root.addView(
            View(this).apply {
                setBackgroundColor(0x18FFFFFF)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f))
            },
        )
        root.addView(bottomNav)

        // Edge-to-edge WindowInsets handling for Android 15-17 (targetSdk 37)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            root.setOnApplyWindowInsetsListener { _, insets ->
                val sysBars = insets.getInsets(WindowInsets.Type.systemBars())
                val ime = insets.getInsets(WindowInsets.Type.ime())
                contentFrame.setPadding(sysBars.left, sysBars.top, sysBars.right, 0)
                val bottomPad = maxOf(sysBars.bottom, ime.bottom)
                bottomNav.setPadding(dp(8f) + sysBars.left, dp(6f), dp(8f) + sysBars.right, dp(6f) + bottomPad)
                insets
            }
        }

        setContentView(root)
        PolyglotRuntime.addStateChangeListener(stateListener)
        switchTab(0)
        handleIncomingShareIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShareIntent(intent)
    }

    private fun handleIncomingShareIntent(incoming: Intent?) {
        if (incoming?.action != Intent.ACTION_SEND) return
        val sharedText = incoming.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        if (sharedText.isBlank()) return
        incoming.action = Intent.ACTION_MAIN
        switchTab(1)
        vocabTab.handleImportedContent(sharedText, tagHint = "系统分享导入")
    }

    override fun onResume() {
        super.onResume()
        PolyglotBridge.grantUriToYouTube(this)
        refreshActiveTab()
    }

    override fun onDestroy() {
        PolyglotRuntime.removeStateChangeListener(stateListener)
        super.onDestroy()
    }

    private fun switchTab(index: Int) {
        currentTab = index
        homeTab.visibility = if (index == 0) View.VISIBLE else View.GONE
        vocabTab.visibility = if (index == 1) View.VISIBLE else View.GONE
        syncTab.visibility = if (index == 2) View.VISIBLE else View.GONE
        settingsTab.visibility = if (index == 3) View.VISIBLE else View.GONE

        navItems.forEachIndexed { idx, (cell, labelTv) ->
            val selected = idx == index
            cell.background = if (selected) UiKit.rounded(0xFF232E42.toInt(), dp(14f)) else null
            labelTv.setTextColor(if (selected) UiKit.ACCENT_GOLD_TEXT else UiKit.TEXT_SECONDARY)
        }
        refreshActiveTab()
    }

    private fun refreshActiveTab() {
        when (currentTab) {
            0 -> homeTab.refreshState()
            1 -> vocabTab.refreshList()
            2 -> syncTab.refreshState()
            3 -> settingsTab.refreshState()
        }
    }

    @Suppress("DEPRECATION")
    private fun configureWindowStyling() {
        actionBar?.hide()
        window.statusBarColor = UiKit.BG_PAGE
        window.navigationBarColor = UiKit.BG_SURFACE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.setSystemBarsAppearance(
                0,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            )
        }
    }

    private fun launchImportFilePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_IMPORT_FILE)
    }

    private fun launchExportFileCreator(fileName: String, mimeType: String, content: String) {
        pendingExportContent = content
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mimeType
            putExtra(Intent.EXTRA_TITLE, fileName)
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_EXPORT_FILE)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return

        when (requestCode) {
            REQ_IMPORT_FILE -> {
                runCatching {
                    val fileName = resolveFileName(uri)
                    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("无法读取所选文件")
                    val text = decodeBestCharset(bytes)
                    vocabTab.handleImportedContent(text, fileNameHint = fileName)
                }.onFailure { e ->
                    Toast.makeText(this, "导入失败：${e.message}", Toast.LENGTH_LONG).show()
                }
            }

            REQ_EXPORT_FILE -> {
                val payload = pendingExportContent ?: return
                pendingExportContent = null
                runCatching {
                    contentResolver.openOutputStream(uri, "wt")?.use { out ->
                        out.write(payload.toByteArray(Charsets.UTF_8))
                    } ?: throw IllegalStateException("无法写入目标文件")
                    Toast.makeText(this, "✅ 导出成功！", Toast.LENGTH_SHORT).show()
                }.onFailure { e ->
                    Toast.makeText(this, "导出失败：${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun resolveFileName(uri: Uri): String =
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment.orEmpty()

    private fun decodeBestCharset(bytes: ByteArray): String {
        if (bytes.size >= 2) {
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
                return String(bytes, Charsets.UTF_16LE)
            }
            if (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
                return String(bytes, Charsets.UTF_16BE)
            }
        }
        val utf8 = String(bytes, Charsets.UTF_8)
        // Fallback to GB18030 / GBK if Windows Excel exported CSV in GBK (detect UTF-8 replacement char \uFFFD)
        if ('\uFFFD' in utf8) {
            return runCatching { String(bytes, java.nio.charset.Charset.forName("GB18030")) }.getOrDefault(utf8)
        }
        return utf8
    }

    companion object {
        private const val REQ_IMPORT_FILE = 1001
        private const val REQ_EXPORT_FILE = 1002
    }
}
