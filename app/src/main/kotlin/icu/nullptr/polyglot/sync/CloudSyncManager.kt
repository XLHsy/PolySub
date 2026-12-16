package icu.nullptr.polyglot.sync

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import icu.nullptr.polyglot.core.ConfigManager
import icu.nullptr.polyglot.core.PolyglotRuntime
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

object CloudSyncManager {
    enum class SyncMode {
        BIDIRECTIONAL_MERGE,
        PUSH_OVERWRITE,
        PULL_MERGE,
    }

    enum class SafPickerAction {
        NONE,
        CREATE_FOR_WRITE,
        OPEN_FOR_READ,
    }

    data class SyncOutcome(
        val success: Boolean,
        val message: String,
        val needsSafPicker: SafPickerAction = SafPickerAction.NONE,
    )

    const val SAF_DEFAULT_FILENAME = "polyglot_learner_backup.json"
    private const val GIST_FILENAME = "polyglot_yt_sync.json"
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "PolyglotYT-CloudSync").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()

    fun syncAsync(
        mode: SyncMode,
        onComplete: (SyncOutcome) -> Unit,
    ) {
        executor.execute {
            val outcome = runCatching {
                when (PolyglotRuntime.config.syncProvider) {
                    ConfigManager.SYNC_GDRIVE_SAF -> syncWithSafDocument(mode)
                    ConfigManager.SYNC_GIST -> syncWithGitHubGist(mode)
                    else -> syncWithWebDav(mode)
                }
            }.getOrElse { e ->
                SyncOutcome(false, "同步失败：${e.message ?: e.javaClass.simpleName}")
            }

            recordAndDispatchOutcome(outcome, onComplete)
        }
    }

    fun completeSafCreateAndWriteAsync(
        context: Context,
        uri: Uri,
        displayName: String,
        onComplete: (SyncOutcome) -> Unit,
    ) {
        executor.execute {
            val outcome = runCatching {
                tryPersistSafPermissions(context, uri)
                val cleanName = displayName.ifBlank { SAF_DEFAULT_FILENAME }
                PolyglotRuntime.config.safBackupUri = uri.toString()
                PolyglotRuntime.config.safBackupName = cleanName
                writeSafText(context, uri, buildSyncPayloadJson())
                val total = PolyglotRuntime.vocab.activeCount()
                SyncOutcome(true, "已备份至云盘文件：$cleanName（共 $total 词）")
            }.getOrElse { e ->
                SyncOutcome(false, "写入备份文件失败：${e.message ?: e.javaClass.simpleName}")
            }
            recordAndDispatchOutcome(outcome, onComplete)
        }
    }

    fun completeSafOpenAndMergeAsync(
        context: Context,
        uri: Uri,
        displayName: String,
        alsoTryWriteBack: Boolean,
        onComplete: (SyncOutcome) -> Unit,
    ) {
        executor.execute {
            val outcome = runCatching {
                tryPersistSafPermissions(context, uri)
                val cleanName = displayName.ifBlank { SAF_DEFAULT_FILENAME }
                PolyglotRuntime.config.safBackupUri = uri.toString()
                PolyglotRuntime.config.safBackupName = cleanName

                val remote = readSafText(context, uri)
                require(remote.isNotBlank()) { "所选备份文件为空" }
                val (added, updated) = applyRemotePayload(remote)
                val total = PolyglotRuntime.vocab.activeCount()

                if (alsoTryWriteBack) {
                    val wroteBack = runCatching {
                        writeSafText(context, uri, buildSyncPayloadJson())
                        true
                    }.getOrDefault(false)
                    if (wroteBack) {
                        SyncOutcome(true, "云盘双向同步完成（新增 $added，更新 $updated，共 $total 词）")
                    } else {
                        SyncOutcome(
                            true,
                            "已合并云盘数据（新增 $added，更新 $updated，共 $total 词）；如需回写请点击「新建并备份」",
                        )
                    }
                } else {
                    SyncOutcome(true, "已从 $cleanName 恢复合并（新增 $added，更新 $updated，共 $total 词）")
                }
            }.getOrElse { e ->
                SyncOutcome(false, "读取备份文件失败：${e.message ?: e.javaClass.simpleName}")
            }
            recordAndDispatchOutcome(outcome, onComplete)
        }
    }

    private fun recordAndDispatchOutcome(outcome: SyncOutcome, onComplete: (SyncOutcome) -> Unit) {
        if (outcome.needsSafPicker == SafPickerAction.NONE) {
            if (outcome.success) {
                val now = System.currentTimeMillis()
                val timeStr = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(now))
                PolyglotRuntime.config.lastSyncTimeMs = now
                PolyglotRuntime.config.lastSyncSummary = "$timeStr · ${outcome.message}"
            } else {
                PolyglotRuntime.config.lastSyncSummary = outcome.message
            }
            PolyglotRuntime.notifyListeners()
        }
        mainHandler.post { onComplete(outcome) }
    }

    private fun syncWithSafDocument(mode: SyncMode): SyncOutcome {
        val ctx = PolyglotRuntime.appContext
        val uriStr = PolyglotRuntime.config.safBackupUri.trim()
        val fileName = PolyglotRuntime.config.safBackupName.ifBlank { SAF_DEFAULT_FILENAME }

        if (uriStr.isBlank()) {
            return when (mode) {
                SyncMode.PULL_MERGE -> SyncOutcome(
                    false,
                    "请在系统面板选择 Google 云端硬盘里的备份文件",
                    SafPickerAction.OPEN_FOR_READ,
                )
                else -> SyncOutcome(
                    false,
                    "请在系统面板选择保存位置（侧栏可选 Google 云端硬盘）",
                    SafPickerAction.CREATE_FOR_WRITE,
                )
            }
        }

        val uri = Uri.parse(uriStr)
        var added = 0
        var updated = 0

        if (mode != SyncMode.PUSH_OVERWRITE) {
            val readResult = runCatching { readSafText(ctx, uri) }
            if (readResult.isFailure) {
                return SyncOutcome(
                    false,
                    "无法访问已绑定的云盘文件，请重新选择备份文件",
                    SafPickerAction.OPEN_FOR_READ,
                )
            }
            val remote = readResult.getOrNull().orEmpty()
            if (remote.isNotBlank()) {
                val res = applyRemotePayload(remote)
                added = res.first
                updated = res.second
            } else if (mode == SyncMode.PULL_MERGE) {
                return SyncOutcome(false, "所选云盘文件为空：$fileName")
            }
        }

        if (mode != SyncMode.PULL_MERGE) {
            val writeResult = runCatching { writeSafText(ctx, uri, buildSyncPayloadJson()) }
            if (writeResult.isFailure) {
                // Google Drive's DocumentsProvider on Android occasionally disallows silent in-place overwrite
                // on older persisted URIs; seamlessly fall back to Android's CREATE_DOCUMENT picker so the
                // already-merged backup saves to Google Drive in one tap.
                val mergePrefix = if (mode == SyncMode.BIDIRECTIONAL_MERGE && (added > 0 || updated > 0)) {
                    "已合并云盘数据（新增 $added，更新 $updated），"
                } else {
                    ""
                }
                return SyncOutcome(
                    false,
                    "${mergePrefix}请在系统面板保存到 Google 云端硬盘",
                    SafPickerAction.CREATE_FOR_WRITE,
                )
            }
        }

        val total = PolyglotRuntime.vocab.activeCount()
        return when (mode) {
            SyncMode.BIDIRECTIONAL_MERGE ->
                SyncOutcome(true, "云盘双向同步完成（新增 $added，更新 $updated，共 $total 词）")
            SyncMode.PUSH_OVERWRITE ->
                SyncOutcome(true, "已保存至 $fileName（共 $total 词）")
            SyncMode.PULL_MERGE ->
                SyncOutcome(true, "已从 $fileName 恢复合并（新增 $added，更新 $updated，共 $total 词）")
        }
    }

    private fun tryPersistSafPermissions(context: Context, uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
            .onFailure {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
    }

    private fun readSafText(context: Context, uri: Uri): String =
        context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            ?: throw IllegalStateException("无法打开云盘文件流")

    private fun writeSafText(context: Context, uri: Uri, content: String) {
        val bytes = content.toByteArray(Charsets.UTF_8)
        val out = runCatching { context.contentResolver.openOutputStream(uri, "wt") }.getOrNull()
            ?: context.contentResolver.openOutputStream(uri, "w")
            ?: throw IllegalStateException("该云盘文件暂不支持静默覆写")
        out.use { it.write(bytes) }
    }

    private fun buildSyncPayloadJson(): String {
        val root = JsonObject().apply {
            addProperty("schemaVersion", 1)
            addProperty("exportedAt", System.currentTimeMillis())
            add("config", JsonParser.parseString(PolyglotRuntime.config.exportSharedJson(includeSecrets = false)))
            add("vocab", JsonParser.parseString(PolyglotRuntime.vocab.exportJson(includeDeleted = true)))
        }
        return gson.toJson(root)
    }

    private fun applyRemotePayload(remoteBody: String): Pair<Int, Int> {
        val root = JsonParser.parseString(remoteBody).asJsonObject
        root.getAsJsonObject("config")?.let { cfgObj ->
            val remoteUpdated = cfgObj.get("config_updated_at")?.takeIf { !it.isJsonNull }?.asLong ?: 0L
            PolyglotRuntime.config.applySharedJson(cfgObj.toString(), remoteUpdated, fromRemoteSync = true)
        }
        val vocabArr = root.get("vocab")?.toString().orEmpty()
        val incoming = PolyglotRuntime.vocab.parseEntriesJson(vocabArr)
        val stats = PolyglotRuntime.vocab.mergeEntries(incoming, notifyBridge = true)
        return stats.added to stats.updated
    }

    private fun syncWithWebDav(mode: SyncMode): SyncOutcome {
        val baseUrl = PolyglotRuntime.config.webdavUrl.trim().trimEnd('/')
        val username = PolyglotRuntime.config.webdavUsername.trim()
        val password = PolyglotRuntime.config.webdavPassword
        val relPath = PolyglotRuntime.config.webdavPath.trim().trimStart('/').ifBlank { "PolyglotYT/polyglot_sync.json" }

        require(baseUrl.startsWith("http://") || baseUrl.startsWith("https://")) {
            "请先填写有效的 WebDAV 服务器地址（如 https://dav.jianguoyun.com/dav/）"
        }
        require(username.isNotBlank() && password.isNotBlank()) {
            "请先填写 WebDAV 用户名与应用密码"
        }

        val authHeader = "Basic " + Base64.getEncoder()
            .encodeToString("$username:$password".toByteArray(Charsets.UTF_8))
        val targetUrl = "$baseUrl/$relPath"

        var added = 0
        var updated = 0

        if (mode != SyncMode.PUSH_OVERWRITE) {
            val remote = webDavGetOrNull(targetUrl, authHeader)
            if (remote != null && remote.isNotBlank()) {
                val res = applyRemotePayload(remote)
                added = res.first
                updated = res.second
            } else if (mode == SyncMode.PULL_MERGE) {
                return SyncOutcome(false, "云端尚未找到备份文件：$relPath")
            }
        }

        if (mode != SyncMode.PULL_MERGE) {
            // Ensure parent folders exist via MKCOL
            val segments = relPath.split('/').dropLast(1).filter { it.isNotBlank() }
            var currentDirUrl = baseUrl
            for (seg in segments) {
                currentDirUrl = "$currentDirUrl/$seg"
                webDavMkcolIgnoreExisting(currentDirUrl, authHeader)
            }
            webDavPut(targetUrl, authHeader, buildSyncPayloadJson())
        }

        val total = PolyglotRuntime.vocab.activeCount()
        return when (mode) {
            SyncMode.BIDIRECTIONAL_MERGE ->
                SyncOutcome(true, "WebDAV 双向同步完成（新增 $added，更新 $updated，共 $total 词）")
            SyncMode.PUSH_OVERWRITE ->
                SyncOutcome(true, "已上传至 WebDAV（共 $total 词）")
            SyncMode.PULL_MERGE ->
                SyncOutcome(true, "已从 WebDAV 拉取合并（新增 $added，更新 $updated，共 $total 词）")
        }
    }

    private fun webDavGetOrNull(url: String, authHeader: String): String? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Authorization", authHeader)
        }
        return try {
            when (conn.responseCode) {
                in 200..299 -> conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                404 -> null
                401, 403 -> throw IllegalStateException("WebDAV 认证失败 (HTTP ${conn.responseCode})，请检查账号或应用专用密码")
                else -> throw IllegalStateException("WebDAV 读取失败: HTTP ${conn.responseCode}")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun webDavMkcolIgnoreExisting(dirUrl: String, authHeader: String) {
        runCatching {
            val conn = (URL(dirUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "MKCOL"
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Authorization", authHeader)
            }
            try {
                conn.responseCode // 201 Created or 405 Already Exists
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun webDavPut(url: String, authHeader: String, payload: String) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Authorization", authHeader)
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        try {
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) {
                val err = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                throw IllegalStateException("WebDAV 写入失败: HTTP ${conn.responseCode} ${err.take(120)}")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun syncWithGitHubGist(mode: SyncMode): SyncOutcome {
        val token = PolyglotRuntime.config.gistToken.trim()
        require(token.isNotBlank()) { "请先填写 GitHub Personal Access Token（需勾选 gist 权限）" }

        var gistId = PolyglotRuntime.config.gistId.trim()
        var added = 0
        var updated = 0

        if (gistId.isNotBlank() && mode != SyncMode.PUSH_OVERWRITE) {
            val remoteJson = fetchGistContent(token, gistId)
            if (!remoteJson.isNullOrBlank()) {
                val res = applyRemotePayload(remoteJson)
                added = res.first
                updated = res.second
            }
        } else if (gistId.isBlank() && mode == SyncMode.PULL_MERGE) {
            return SyncOutcome(false, "请先填写已有的 Gist ID，或先执行一次“双向同步 / 上传”自动创建私密 Gist")
        }

        if (mode != SyncMode.PULL_MERGE) {
            val payload = buildSyncPayloadJson()
            if (gistId.isBlank()) {
                val createdId = createSecretGist(token, payload)
                PolyglotRuntime.config.gistId = createdId
                gistId = createdId
            } else {
                updateGist(token, gistId, payload)
            }
        }

        val total = PolyglotRuntime.vocab.activeCount()
        return SyncOutcome(
            true,
            "GitHub Gist 同步成功 (ID: ${gistId.take(8)}…，新增 $added，更新 $updated，共 $total 词)",
        )
    }

    private fun fetchGistContent(token: String, gistId: String): String? {
        val conn = (URL("https://api.github.com/gists/$gistId").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "PolyglotYT-Learner-Android")
        }
        return try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("Gist 读取失败: HTTP ${conn.responseCode}")
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val files = JsonParser.parseString(body).asJsonObject.getAsJsonObject("files") ?: return null
            val fileObj = files.getAsJsonObject(GIST_FILENAME)
                ?: files.entrySet().firstOrNull()?.value?.asJsonObject
                ?: return null
            fileObj.get("content")?.takeIf { !it.isJsonNull }?.asString
        } finally {
            conn.disconnect()
        }
    }

    private fun createSecretGist(token: String, content: String): String {
        val bodyObj = JsonObject().apply {
            addProperty("description", "PolyglotYT Learner Vocabulary & Learning Settings Sync")
            addProperty("public", false)
            add(
                "files",
                JsonObject().apply {
                    add(
                        GIST_FILENAME,
                        JsonObject().apply { addProperty("content", content) },
                    )
                },
            )
        }
        val conn = (URL("https://api.github.com/gists").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("User-Agent", "PolyglotYT-Learner-Android")
        }
        return try {
            conn.outputStream.use { it.write(bodyObj.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) {
                val err = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                throw IllegalStateException("创建 Gist 失败: HTTP ${conn.responseCode} ${err.take(120)}")
            }
            val resp = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            JsonParser.parseString(resp).asJsonObject.get("id").asString
        } finally {
            conn.disconnect()
        }
    }

    private fun updateGist(token: String, gistId: String, content: String) {
        val bodyObj = JsonObject().apply {
            add(
                "files",
                JsonObject().apply {
                    add(
                        GIST_FILENAME,
                        JsonObject().apply { addProperty("content", content) },
                    )
                },
            )
        }
        val conn = (URL("https://api.github.com/gists/$gistId").openConnection() as HttpURLConnection).apply {
            // GitHub REST API supports POST /gists/{gist_id} for updating gists (compatible with Android HttpURLConnection)
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("User-Agent", "PolyglotYT-Learner-Android")
        }
        try {
            conn.outputStream.use { it.write(bodyObj.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) {
                val err = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                throw IllegalStateException("更新 Gist 失败: HTTP ${conn.responseCode} ${err.take(120)}")
            }
        } finally {
            conn.disconnect()
        }
    }
}
