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
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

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

    const val SAF_DEFAULT_FILENAME = "polysub_backup.json"
    private const val GIST_FILENAME = "polysub_sync.json"
    private const val AUTO_SYNC_DEBOUNCE_MS = 15_000L
    private const val AUTO_SYNC_STARTUP_INTERVAL_MS = 5L * 60L * 1000L
    private val executor by lazy {
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "PolyglotYT-CloudSync").apply { isDaemon = true }
        }
    }
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val compactGson = GsonBuilder().disableHtmlEscaping().create()
    private val syncInFlight = AtomicBoolean(false)
    private val autoSyncRunnable = Runnable { runSilentAutoSync() }

    private class DriveUnauthorizedException : IllegalStateException("HTTP 401")
    private class DriveNotFoundException : IllegalStateException("HTTP 404")
    private class GistNotFoundException : IllegalStateException("Gist HTTP 404")

    fun isAutoSyncReady(): Boolean {
        if (!PolyglotRuntime.isReady()) return false
        val cfg = PolyglotRuntime.config
        if (!cfg.autoSyncEnabled) return false
        return when (cfg.syncProvider) {
            ConfigManager.SYNC_GDRIVE_OAUTH -> GoogleDriveAuthManager.isSignedIn()
            ConfigManager.SYNC_GIST -> cfg.gistToken.isNotBlank()
            ConfigManager.SYNC_WEBDAV -> cfg.webdavUsername.isNotBlank() && cfg.webdavPassword.isNotBlank()
            else -> false
        }
    }

    fun scheduleAutoSyncDebounced(delayMs: Long = AUTO_SYNC_DEBOUNCE_MS) {
        if (!isAutoSyncReady()) return
        mainHandler.removeCallbacks(autoSyncRunnable)
        mainHandler.postDelayed(autoSyncRunnable, delayMs)
    }

    fun triggerStartupAutoSyncIfDue(minIntervalMs: Long = AUTO_SYNC_STARTUP_INTERVAL_MS) {
        if (!isAutoSyncReady()) return
        val elapsed = System.currentTimeMillis() - PolyglotRuntime.config.lastSyncTimeMs
        if (elapsed < minIntervalMs) return
        runSilentAutoSync()
    }

    private fun runSilentAutoSync() {
        if (!isAutoSyncReady() || syncInFlight.get()) return
        syncAsync(SyncMode.BIDIRECTIONAL_MERGE, silentAuto = true) {}
    }

    fun syncAsync(
        mode: SyncMode,
        silentAuto: Boolean = false,
        onComplete: (SyncOutcome) -> Unit,
    ) {
        mainHandler.removeCallbacks(autoSyncRunnable)
        executor.execute {
            if (silentAuto && !isAutoSyncReady()) return@execute
            syncInFlight.set(true)
            val outcome = try {
                runCatching {
                    when (PolyglotRuntime.config.syncProvider) {
                        ConfigManager.SYNC_GDRIVE_OAUTH -> syncWithGoogleDriveOAuth(mode)
                        ConfigManager.SYNC_GDRIVE_SAF -> syncWithSafDocument(mode)
                        ConfigManager.SYNC_GIST -> syncWithGitHubGist(mode)
                        else -> syncWithWebDav(mode)
                    }
                }.getOrElse { e ->
                    SyncOutcome(false, "同步失败：${e.message ?: e.javaClass.simpleName}")
                }
            } finally {
                syncInFlight.set(false)
            }

            if (silentAuto && !outcome.success) {
                // Keep previous successful summary undisturbed on transient background network hiccups
                mainHandler.post { onComplete(outcome) }
            } else {
                recordAndDispatchOutcome(outcome, onComplete)
            }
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
                val (added, updated) = applyRemotePayload(remote, forceConfigOverwrite = !alsoTryWriteBack)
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

    private fun <T> withDriveTokenRetry(block: (accessToken: String) -> T): T {
        val token = GoogleDriveAuthManager.ensureValidAccessToken(forceRefresh = false)
        return try {
            block(token)
        } catch (_: DriveUnauthorizedException) {
            PolyglotRuntime.config.googleAccessToken = ""
            PolyglotRuntime.config.googleTokenExpiresAtMs = 0L
            val refreshed = GoogleDriveAuthManager.ensureValidAccessToken(forceRefresh = true)
            block(refreshed)
        }
    }

    private fun syncWithGoogleDriveOAuth(mode: SyncMode): SyncOutcome {
        // Always list newest-first across appDataFolder so concurrent first-time syncs on two devices
        // automatically self-heal into a single canonical polysub_sync.json file without split-brain.
        val remoteIds = withDriveTokenRetry { listAppDataFileIds(it) }
        var primaryId = remoteIds.firstOrNull().orEmpty()
        val duplicateIds = if (remoteIds.size > 1) remoteIds.drop(1) else emptyList()
        PolyglotRuntime.config.googleDriveFileId = primaryId

        var added = 0
        var updated = 0
        if (remoteIds.isNotEmpty() && mode != SyncMode.PUSH_OVERWRITE) {
            // Apply older duplicate copies first, then the freshest primary copy last so newest config wins
            for ((idx, id) in remoteIds.asReversed().withIndex()) {
                val remote = withDriveTokenRetry { downloadDriveFileOrNull(it, id) }
                if (!remote.isNullOrBlank()) {
                    val isNewest = idx == remoteIds.lastIndex
                    val res = applyRemotePayload(
                        remoteBody = remote,
                        forceConfigOverwrite = mode == SyncMode.PULL_MERGE && isNewest,
                    )
                    added += res.first
                    updated += res.second
                }
            }
        } else if (remoteIds.isEmpty() && mode == SyncMode.PULL_MERGE) {
            return SyncOutcome(false, "Google 云盘尚未找到备份文件，请先执行一次「立即双向同步」")
        }

        if (mode != SyncMode.PULL_MERGE) {
            val payload = buildSyncPayloadJson()
            if (primaryId.isBlank()) {
                primaryId = withDriveTokenRetry { createAppDataFile(it, payload) }
                PolyglotRuntime.config.googleDriveFileId = primaryId
            } else {
                try {
                    withDriveTokenRetry { updateDriveFile(it, primaryId, payload) }
                } catch (_: DriveNotFoundException) {
                    primaryId = withDriveTokenRetry { createAppDataFile(it, payload) }
                    PolyglotRuntime.config.googleDriveFileId = primaryId
                }
            }
            if (duplicateIds.isNotEmpty()) {
                for (dupId in duplicateIds) {
                    runCatching { withDriveTokenRetry { deleteDriveFileQuietly(it, dupId) } }
                }
            }
        }

        val total = PolyglotRuntime.vocab.activeCount()
        val acct = PolyglotRuntime.config.googleAccountEmail.ifBlank { "Google 云盘" }
        return when (mode) {
            SyncMode.BIDIRECTIONAL_MERGE ->
                SyncOutcome(true, "$acct 双向同步完成（新增 $added，更新 $updated，共 $total 词）")
            SyncMode.PUSH_OVERWRITE ->
                SyncOutcome(true, "已覆盖上传至 $acct（共 $total 词）")
            SyncMode.PULL_MERGE ->
                SyncOutcome(true, "已从 $acct 拉取合并（新增 $added，更新 $updated，共 $total 词）")
        }
    }

    internal fun extractAppDataFileIds(driveListJson: String): List<String> {
        val files = runCatching {
            JsonParser.parseString(driveListJson).asJsonObject.getAsJsonArray("files")
        }.getOrNull() ?: return emptyList()
        val out = ArrayList<String>(files.size())
        for (el in files) {
            val id = el.takeIf { it.isJsonObject }?.asJsonObject?.get("id")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
            if (id.isNotEmpty() && id !in out) out += id
        }
        return out
    }

    private fun listAppDataFileIds(accessToken: String): List<String> {
        val q = URLEncoder.encode("name='$GIST_FILENAME' and trashed=false", "UTF-8")
        val orderBy = URLEncoder.encode("modifiedTime desc", "UTF-8")
        val url = "https://www.googleapis.com/drive/v3/files?spaces=appDataFolder&q=$q&orderBy=$orderBy&fields=files(id,name,modifiedTime)&pageSize=10"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
        return try {
            if (conn.responseCode == 401) throw DriveUnauthorizedException()
            if (conn.responseCode !in 200..299) {
                val err = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                throw IllegalStateException("查询 Google 云盘失败 (HTTP ${conn.responseCode}): ${err.take(140)}")
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            extractAppDataFileIds(body)
        } finally {
            conn.disconnect()
        }
    }

    private fun deleteDriveFileQuietly(accessToken: String, fileId: String) {
        val url = "https://www.googleapis.com/drive/v3/files/${URLEncoder.encode(fileId, "UTF-8")}"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "DELETE"
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
        try {
            if (conn.responseCode == 401) throw DriveUnauthorizedException()
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadDriveFileOrNull(accessToken: String, fileId: String): String? {
        val url = "https://www.googleapis.com/drive/v3/files/${URLEncoder.encode(fileId, "UTF-8")}?alt=media"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 25_000
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
        return try {
            when (conn.responseCode) {
                in 200..299 -> conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                401 -> throw DriveUnauthorizedException()
                404 -> null
                else -> {
                    val err = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    throw IllegalStateException("下载 Google 云盘备份失败 (HTTP ${conn.responseCode}): ${err.take(140)}")
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun createAppDataFile(accessToken: String, payloadJson: String): String {
        val boundary = "polysub_boundary_${System.currentTimeMillis()}"
        val metadata = JsonObject().apply {
            addProperty("name", GIST_FILENAME)
            add("parents", com.google.gson.JsonArray().apply { add("appDataFolder") })
        }.toString()
        val multipart = buildString {
            append("--").append(boundary).append("\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(metadata).append("\r\n")
            append("--").append(boundary).append("\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(payloadJson).append("\r\n")
            append("--").append(boundary).append("--\r\n")
        }
        val conn = (URL("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 25_000
            setRequestProperty("Authorization", "Bearer $accessToken")
            setRequestProperty("Content-Type", "multipart/related; boundary=$boundary")
        }
        return try {
            conn.outputStream.use { it.write(multipart.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode == 401) throw DriveUnauthorizedException()
            if (conn.responseCode !in 200..299) {
                val err = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                throw IllegalStateException("创建 Google 云盘备份失败 (HTTP ${conn.responseCode}): ${err.take(140)}")
            }
            val resp = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            JsonParser.parseString(resp).asJsonObject.get("id").asString
        } finally {
            conn.disconnect()
        }
    }

    private fun updateDriveFile(accessToken: String, fileId: String, payloadJson: String) {
        val url = "https://www.googleapis.com/upload/drive/v3/files/${URLEncoder.encode(fileId, "UTF-8")}?uploadType=media"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            // Android HttpURLConnection rejects "PATCH" on older stacks; Google Drive v3 officially accepts POST + X-HTTP-Method-Override: PATCH
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 25_000
            setRequestProperty("Authorization", "Bearer $accessToken")
            setRequestProperty("X-HTTP-Method-Override", "PATCH")
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        try {
            conn.outputStream.use { it.write(payloadJson.toByteArray(Charsets.UTF_8)) }
            when (conn.responseCode) {
                in 200..299 -> Unit
                401 -> throw DriveUnauthorizedException()
                404 -> throw DriveNotFoundException()
                else -> {
                    val err = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    throw IllegalStateException("更新 Google 云盘备份失败 (HTTP ${conn.responseCode}): ${err.take(140)}")
                }
            }
        } finally {
            conn.disconnect()
        }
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
                val res = applyRemotePayload(remote, forceConfigOverwrite = mode == SyncMode.PULL_MERGE)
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
        PolyglotRuntime.vocab.pruneExpiredTombstones()
        val root = JsonObject().apply {
            addProperty("schemaVersion", 1)
            addProperty("exportedAt", System.currentTimeMillis())
            add("config", JsonParser.parseString(PolyglotRuntime.config.exportSharedJson(includeSecrets = false)))
            add("vocab", JsonParser.parseString(PolyglotRuntime.vocab.exportJson(includeDeleted = true)))
            add("vocabTestHistory", JsonParser.parseString(icu.nullptr.polyglot.vocab.VocabTestEngine.exportHistoryJson()))
            if (PolyglotRuntime.wordStats.youtubeUniqueWordCount() > 0 || PolyglotRuntime.wordStats.allTvShows().isNotEmpty()) {
                add("wordStats", JsonParser.parseString(PolyglotRuntime.wordStats.exportFullJson()))
            }
        }
        return compactGson.toJson(root)
    }

    private fun applyRemotePayload(
        remoteBody: String,
        forceConfigOverwrite: Boolean = false,
    ): Pair<Int, Int> {
        val root = JsonParser.parseString(remoteBody).asJsonObject
        root.getAsJsonObject("config")?.let { cfgObj ->
            val remoteUpdated = cfgObj.get("config_updated_at")?.takeIf { !it.isJsonNull }?.asLong ?: 0L
            PolyglotRuntime.config.applySharedJson(
                json = cfgObj.toString(),
                remoteUpdatedAt = remoteUpdated,
                fromRemoteSync = true,
                forceOverwrite = forceConfigOverwrite,
            )
        }
        val vocabArr = root.get("vocab")?.toString().orEmpty()
        val incoming = PolyglotRuntime.vocab.parseEntriesJson(vocabArr)
        val stats = PolyglotRuntime.vocab.mergeEntries(incoming, notifyBridge = true, fromRemoteSync = true)
        root.get("vocabTestHistory")?.takeIf { it.isJsonArray }?.let { hist ->
            icu.nullptr.polyglot.vocab.VocabTestEngine.importAndMergeHistoryJson(hist.toString())
        }
        root.get("wordStats")?.takeIf { it.isJsonObject }?.let { ws ->
            PolyglotRuntime.wordStats.importAndMergeFullJson(ws.toString())
        }
        return stats.added to stats.updated
    }

    private fun syncWithWebDav(mode: SyncMode): SyncOutcome {
        val baseUrl = PolyglotRuntime.config.webdavUrl.trim().trimEnd('/')
        val username = PolyglotRuntime.config.webdavUsername.trim()
        val password = PolyglotRuntime.config.webdavPassword
        val relPath = PolyglotRuntime.config.webdavPath.trim().trimStart('/').ifBlank { "PolySub/polysub_sync.json" }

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
                val res = applyRemotePayload(remote, forceConfigOverwrite = mode == SyncMode.PULL_MERGE)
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
            val remoteJson = try {
                fetchGistContent(token, gistId)
            } catch (_: GistNotFoundException) {
                if (mode == SyncMode.PULL_MERGE) {
                    return SyncOutcome(false, "未找到该 Gist (HTTP 404)，请检查 Gist ID 或先执行「立即双向同步」重新创建")
                }
                // Stale/deleted Gist ID: clear and recreate below during upload step
                PolyglotRuntime.config.gistId = ""
                gistId = ""
                null
            }
            if (!remoteJson.isNullOrBlank()) {
                val res = applyRemotePayload(remoteJson, forceConfigOverwrite = mode == SyncMode.PULL_MERGE)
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
                try {
                    updateGist(token, gistId, payload)
                } catch (_: GistNotFoundException) {
                    val createdId = createSecretGist(token, payload)
                    PolyglotRuntime.config.gistId = createdId
                    gistId = createdId
                }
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
            setRequestProperty("User-Agent", "PolySub-Android")
        }
        return try {
            if (conn.responseCode == 404) throw GistNotFoundException()
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("Gist 读取失败: HTTP ${conn.responseCode}")
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            extractGistFileContent(body) { rawUrl ->
                downloadRawGistUrl(token, rawUrl)
            }
        } finally {
            conn.disconnect()
        }
    }

    internal fun extractGistFileContent(
        gistApiBody: String,
        rawUrlFetcher: (String) -> String,
    ): String? {
        val files = JsonParser.parseString(gistApiBody).asJsonObject.getAsJsonObject("files") ?: return null
        val fileObj = files.getAsJsonObject(GIST_FILENAME)
            ?: files.entrySet().firstOrNull()?.value?.takeIf { it.isJsonObject }?.asJsonObject
            ?: return null
        val truncated = fileObj.get("truncated")?.takeIf { it.isJsonPrimitive }?.let {
            runCatching { it.asBoolean }.getOrDefault(false)
        } ?: false
        val inlineContent = fileObj.get("content")?.takeIf { !it.isJsonNull }?.asString
        val rawUrl = fileObj.get("raw_url")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
        if ((truncated || inlineContent == null) && rawUrl.startsWith("https://")) {
            return rawUrlFetcher(rawUrl)
        }
        return inlineContent
    }

    private fun downloadRawGistUrl(token: String, rawUrl: String): String {
        val conn = (URL(rawUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 25_000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("User-Agent", "PolySub-Android")
        }
        return try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("下载完整 Gist 备份失败: HTTP ${conn.responseCode}")
            }
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun createSecretGist(token: String, content: String): String {
        val bodyObj = JsonObject().apply {
            addProperty("description", "PolySub Vocabulary & Learning Settings Sync")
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
            setRequestProperty("User-Agent", "PolySub-Android")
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
            setRequestProperty("User-Agent", "PolySub-Android")
        }
        try {
            conn.outputStream.use { it.write(bodyObj.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode == 404) throw GistNotFoundException()
            if (conn.responseCode !in 200..299) {
                val err = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                throw IllegalStateException("更新 Gist 失败: HTTP ${conn.responseCode} ${err.take(120)}")
            }
        } finally {
            conn.disconnect()
        }
    }
}
