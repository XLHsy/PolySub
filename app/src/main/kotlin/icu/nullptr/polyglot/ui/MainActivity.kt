package icu.nullptr.polyglot.ui

import android.app.Activity
import android.content.Intent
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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import icu.nullptr.polyglot.core.PolyglotBridge
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.sync.CloudSyncManager
import icu.nullptr.polyglot.sync.GoogleDriveAuthManager
import icu.nullptr.polyglot.ui.UiKit.dp
import icu.nullptr.polyglot.vocab.SubtitleCorpusAnalyzer

class MainActivity : Activity() {
    private lateinit var palette: UiPalette
    private lateinit var homeTab: HomeTabView
    private lateinit var vocabTab: VocabTabView
    private lateinit var settingsTab: SettingsTabView

    private data class NavHolder(
        val pill: FrameLayout,
        val iconDrawable: UiIcons.VectorIconDrawable,
        val labelView: TextView,
    )

    private val navItems = ArrayList<NavHolder>()
    private var currentTab = 0
    private var pendingExportContent: String? = null
    private var pendingSafOpenWriteBack = false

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

        palette = UiKit.palette(this)
        currentTab = savedInstanceState?.getInt(STATE_CURRENT_TAB, 0)?.coerceIn(0, 2) ?: 0
        configureWindowStyling(palette)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bgPage)
        }

        val contentFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }

        homeTab = HomeTabView(this)
        vocabTab = VocabTabView(
            activity = this,
            onPickImportFile = { launchImportFilePicker() },
            onPickSubtitleCorpus = { launchCorpusFilePicker() },
            onExportToFile = { fileName, mime, content -> launchExportFileCreator(fileName, mime, content) },
        )
        settingsTab = SettingsTabView(
            activity = this,
            onSafCreateBackup = { launchSafBackupCreator() },
            onSafOpenBackup = { alsoWriteBack -> launchSafBackupOpener(alsoWriteBack) },
        )

        contentFrame.addView(homeTab)
        contentFrame.addView(vocabTab)
        contentFrame.addView(settingsTab)
        root.addView(contentFrame)

        // Clean 3-Tab Bottom Navigation Bar
        val bottomNav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(palette.bgNav)
            setPadding(dp(16f), dp(6f), dp(16f), dp(6f))
        }

        val tabs = listOf(
            UiIcons.Icon.HEADPHONES to "放映室",
            UiIcons.Icon.BOOK to "生词本",
            UiIcons.Icon.SLIDERS to "设置",
        )
        tabs.forEachIndexed { index, (icon, label) ->
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = UiKit.clearRipple(dp(14f), palette.ripple)
                setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { switchTab(index) }
            }

            val iconDrawable = UiIcons.drawable(this, icon, palette.textMuted, sizeDp = 20f, strokeDp = 1.95f)
            val pill = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(56f), dp(28f))
                addView(
                    ImageView(this@MainActivity).apply {
                        setImageDrawable(iconDrawable)
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                        layoutParams = FrameLayout.LayoutParams(dp(20f), dp(20f), Gravity.CENTER)
                    },
                )
            }

            val textView = TextView(this).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                gravity = Gravity.CENTER
                setPadding(0, dp(3f), 0, 0)
            }

            cell.addView(pill)
            cell.addView(textView)
            navItems += NavHolder(pill, iconDrawable, textView)
            bottomNav.addView(cell)
        }

        root.addView(
            View(this).apply {
                setBackgroundColor(palette.divider)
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
                bottomNav.setPadding(dp(16f) + sysBars.left, dp(6f), dp(16f) + sysBars.right, dp(6f) + bottomPad)
                insets
            }
        }

        setContentView(root)
        PolyglotRuntime.addStateChangeListener(stateListener)
        switchTab(currentTab)
        handleIncomingShareIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_CURRENT_TAB, currentTab)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShareIntent(intent)
    }

    private fun handleIncomingShareIntent(incoming: Intent?) {
        if (incoming?.action == Intent.ACTION_VIEW && incoming.data?.scheme == "polysub") {
            incoming.action = Intent.ACTION_MAIN
            switchTab(2)
            settingsTab.refreshState()
            return
        }
        if (incoming?.action != Intent.ACTION_SEND) return
        val sharedText = incoming.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        if (sharedText.isBlank()) return
        incoming.action = Intent.ACTION_MAIN
        switchTab(1)
        vocabTab.handleImportedContent(sharedText, tagHint = "系统分享")
    }

    override fun onResume() {
        super.onResume()
        PolyglotBridge.grantUriToYouTube(this)
        refreshActiveTab()
        CloudSyncManager.triggerStartupAutoSyncIfDue()
    }

    override fun onDestroy() {
        GoogleDriveAuthManager.cancelPendingSignIn()
        PolyglotRuntime.removeStateChangeListener(stateListener)
        super.onDestroy()
    }

    private fun switchTab(index: Int) {
        currentTab = index
        homeTab.visibility = if (index == 0) View.VISIBLE else View.GONE
        vocabTab.visibility = if (index == 1) View.VISIBLE else View.GONE
        settingsTab.visibility = if (index == 2) View.VISIBLE else View.GONE

        navItems.forEachIndexed { idx, holder ->
            val selected = idx == index
            holder.pill.background = if (selected) {
                UiKit.rounded(palette.accentSoft, dp(14f))
            } else {
                null
            }
            holder.iconDrawable.color = if (selected) palette.accentText else palette.textMuted
            holder.labelView.setTextColor(if (selected) palette.textPrimary else palette.textMuted)
            holder.labelView.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        refreshActiveTab()
    }

    private fun refreshActiveTab() {
        when (currentTab) {
            0 -> homeTab.refreshState()
            1 -> vocabTab.refreshList()
            2 -> settingsTab.refreshState()
        }
    }

    @Suppress("DEPRECATION")
    private fun configureWindowStyling(p: UiPalette) {
        actionBar?.hide()
        window.statusBarColor = p.bgPage
        window.navigationBarColor = p.bgNav
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val lightFlags = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(
                if (p.isDark) 0 else lightFlags,
                lightFlags,
            )
        } else if (!p.isDark) {
            window.decorView.systemUiVisibility =
                window.decorView.systemUiVisibility or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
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

    private fun launchCorpusFilePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_IMPORT_CORPUS)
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

    private fun launchSafBackupCreator() {
        val suggestedName = PolyglotRuntime.config.safBackupName.ifBlank { CloudSyncManager.SAF_DEFAULT_FILENAME }
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, suggestedName)
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
            )
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_SAF_BACKUP_CREATE)
    }

    private fun launchSafBackupOpener(alsoWriteBack: Boolean) {
        pendingSafOpenWriteBack = alsoWriteBack
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain"))
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
            )
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_SAF_BACKUP_OPEN)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (GoogleDriveAuthManager.handleActivityResult(this, requestCode, resultCode, data)) {
            return
        }
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return

        when (requestCode) {
            REQ_IMPORT_FILE -> {
                val fileName = resolveFileName(uri)
                Toast.makeText(this, "正在导入词库：$fileName…", Toast.LENGTH_SHORT).show()
                Thread {
                    val result = runCatching {
                        val bytes = contentResolver.openInputStream(uri)?.use { readBytesBounded(it, MAX_IMPORT_TEXT_BYTES) }
                            ?: throw IllegalStateException("无法读取所选文件")
                        val text = decodeBestCharset(bytes)
                        val report = icu.nullptr.polyglot.vocab.UniversalVocabImporter.parse(text, fileNameHint = fileName)
                        val archiveExtras = icu.nullptr.polyglot.vocab.UniversalVocabImporter.restoreStudyArchiveExtrasIfPresent(text)
                        val stats = if (report.entries.isEmpty()) {
                            null
                        } else {
                            PolyglotRuntime.vocab.mergeEntries(
                                report.entries,
                                preferIncomingFieldsWhenBlankOnly = true,
                            )
                        }
                        Triple(report, stats, archiveExtras)
                    }
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        result.onFailure { e ->
                            Toast.makeText(this, "导入失败：${e.message}", Toast.LENGTH_LONG).show()
                        }.onSuccess { (report, stats, archiveExtras) ->
                            if (stats == null && !archiveExtras.hasAnyRestored()) {
                                Toast.makeText(this, "未能识别出有效英文单词", Toast.LENGTH_LONG).show()
                            } else {
                                vocabTab.refreshList()
                                val msg = if (stats != null) {
                                    "已导入（${report.detectedFormat}）：新增 ${stats.added} 词，更新 ${stats.updated} 词${archiveExtras.formatSuffix()}"
                                } else {
                                    "已恢复学习档案${archiveExtras.formatSuffix()}"
                                }
                                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }.apply { isDaemon = true }.start()
            }

            REQ_EXPORT_FILE -> {
                val payload = pendingExportContent ?: return
                pendingExportContent = null
                Thread {
                    val res = runCatching {
                        val out = runCatching { contentResolver.openOutputStream(uri, "wt") }.getOrNull()
                            ?: contentResolver.openOutputStream(uri, "w")
                            ?: throw IllegalStateException("无法写入目标文件")
                        out.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                    }
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        res.onSuccess {
                            Toast.makeText(this, "已导出文件", Toast.LENGTH_SHORT).show()
                        }.onFailure { e ->
                            Toast.makeText(this, "导出失败：${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                }.apply { isDaemon = true }.start()
            }

            REQ_SAF_BACKUP_CREATE -> {
                val name = resolveFileName(uri)
                CloudSyncManager.completeSafCreateAndWriteAsync(this, uri, name) { outcome ->
                    settingsTab.refreshState()
                    Toast.makeText(this, outcome.message, Toast.LENGTH_LONG).show()
                }
            }

            REQ_SAF_BACKUP_OPEN -> {
                val name = resolveFileName(uri)
                val writeBack = pendingSafOpenWriteBack
                pendingSafOpenWriteBack = false
                CloudSyncManager.completeSafOpenAndMergeAsync(this, uri, name, writeBack) { outcome ->
                    settingsTab.refreshState()
                    Toast.makeText(this, outcome.message, Toast.LENGTH_LONG).show()
                }
            }

            REQ_IMPORT_CORPUS -> {
                val fileName = resolveFileName(uri)
                val mimeType = runCatching { contentResolver.getType(uri).orEmpty() }.getOrDefault("")
                Toast.makeText(this, "正在解析字幕词频：$fileName…", Toast.LENGTH_SHORT).show()
                Thread {
                    val parsed = runCatching {
                        val rawStream = contentResolver.openInputStream(uri)
                            ?: throw IllegalStateException("无法读取所选字幕文件")
                        java.io.BufferedInputStream(rawStream, 16 * 1024).use { bis ->
                            bis.mark(4)
                            val head = ByteArray(4)
                            val readHead = bis.read(head)
                            bis.reset()
                            val hasZipMagic = readHead >= 4 &&
                                head[0] == 0x50.toByte() &&
                                head[1] == 0x4B.toByte() &&
                                (head[2] == 0x03.toByte() || head[2] == 0x05.toByte())
                            val isZip = hasZipMagic ||
                                fileName.lowercase().endsWith(".zip") ||
                                mimeType.contains("zip", ignoreCase = true)
                            if (isZip) {
                                SubtitleCorpusAnalyzer.analyzeSubtitleZip(bis)
                            } else {
                                val bytes = readBytesBounded(bis, MAX_IMPORT_TEXT_BYTES)
                                SubtitleCorpusAnalyzer.analyzeSubtitleText(decodeBestCharset(bytes), fileName)
                            }
                        }
                    }
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        parsed.onFailure { e ->
                            Toast.makeText(this, "字幕解析失败：${e.message}", Toast.LENGTH_LONG).show()
                        }.onSuccess { corpus ->
                            if (corpus.wordCounts.isEmpty()) {
                                Toast.makeText(this, "未在所选文件中识别到英文台词（支持 .srt/.vtt/.ass/.txt/.zip）", Toast.LENGTH_LONG).show()
                            } else {
                                promptSaveTvShowCorpus(SubtitleCorpusAnalyzer.inferShowTitle(fileName), corpus)
                            }
                        }
                    }
                }.apply { isDaemon = true }.start()
            }
        }
    }

    private fun promptSaveTvShowCorpus(defaultTitle: String, corpus: SubtitleCorpusAnalyzer.CorpusResult) {
        UiKit.showBottomSheet(this, p = palette) { dialog, box ->
            box.addView(TextView(this).apply {
                text = "保存剧集词频统计"
                setTextColor(palette.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f)
                typeface = Typeface.DEFAULT_BOLD
            })
            box.addView(TextView(this).apply {
                text = "已解析 ${corpus.episodeCount} 集 · 识别 ${corpus.wordCounts.size} 个不重复单词（共 ${corpus.totalTokens} 词次）。"
                setTextColor(palette.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(0, dp(6f), 0, dp(10f))
            })
            box.addView(UiKit.fieldLabel(this, "剧集 / 影片名称", palette))
            val nameInput = UiKit.inputField(this, "例如 Friends / Sherlock", defaultTitle, p = palette)
            box.addView(nameInput)

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(16f)
                }
            }
            row.addView(
                UiKit.button(this, "取消", palette.bgElevated, palette.textSecondary, rippleColor = palette.ripple) {
                    dialog.dismiss()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f).apply {
                        marginEnd = dp(8f)
                    }
                },
            )
            row.addView(
                UiKit.button(this, "保存并查看词频", palette.accent, palette.accentOnFill, rippleColor = palette.ripple) {
                    val showName = nameInput.text?.toString()?.trim().orEmpty().ifBlank { defaultTitle }
                    PolyglotRuntime.wordStats.addOrUpdateTvShow(showName, corpus)
                    dialog.dismiss()
                    Toast.makeText(this, "已添加剧集：$showName", Toast.LENGTH_SHORT).show()
                    switchTab(1)
                    vocabTab.openStatsDialog()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f)
                },
            )
            box.addView(row)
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
        if ('\uFFFD' in utf8) {
            return runCatching { String(bytes, java.nio.charset.Charset.forName("GB18030")) }.getOrDefault(utf8)
        }
        return utf8
    }

    private fun readBytesBounded(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (total <= maxBytes) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) {
                throw IllegalStateException("文件过大（超过 ${maxBytes / (1024 * 1024)} MB），请分批导入或压缩为字幕 ZIP")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    companion object {
        private const val MAX_IMPORT_TEXT_BYTES = 25 * 1024 * 1024
        private const val STATE_CURRENT_TAB = "polyglot_current_tab"
        private const val REQ_IMPORT_FILE = 1001
        private const val REQ_EXPORT_FILE = 1002
        private const val REQ_SAF_BACKUP_CREATE = 1003
        private const val REQ_SAF_BACKUP_OPEN = 1004
        private const val REQ_IMPORT_CORPUS = 1005
    }
}
