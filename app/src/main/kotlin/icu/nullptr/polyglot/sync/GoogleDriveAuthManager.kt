package icu.nullptr.polyglot.sync

import android.accounts.Account
import android.accounts.AccountManager
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import com.google.gson.JsonParser
import icu.nullptr.polyglot.BuildConfig
import icu.nullptr.polyglot.core.ConfigManager
import icu.nullptr.polyglot.core.PolyglotRuntime
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Google Account sign-in & Drive `appDataFolder` authorization manager.
 *
 * Primary flow (normal Android app UX):
 * - Native Google Play Services [Identity.getAuthorizationClient] one-tap bottom sheet,
 *   authenticated purely by Android package name + APK SHA-1 certificate fingerprint
 *   (no Client ID / Client Secret input, no Chrome redirect, silent background token renewal).
 *
 * Fallback flow (non-GMS / China ROM devices):
 * - Standard OAuth 2.0 Authorization Code + PKCE S256 via system browser loopback.
 */
object GoogleDriveAuthManager {
    data class AuthOutcome(
        val success: Boolean,
        val message: String,
        val needsSha1Setup: Boolean = false,
        val canceled: Boolean = false,
    )

    const val REQ_GOOGLE_GMS_AUTH = 1091
    const val REQ_GOOGLE_ACCOUNT_PICK = 1092

    private const val SCOPE_DRIVE_APPDATA = "https://www.googleapis.com/auth/drive.appdata"
    private const val SCOPE_EMAIL = "email"
    private const val SCOPE_PROFILE = "profile"
    private val gmsScopes: List<Scope> by lazy {
        listOf(
            Scope(SCOPE_DRIVE_APPDATA),
            Scope(SCOPE_EMAIL),
            Scope(SCOPE_PROFILE),
        )
    }

    private const val AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
    private const val TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
    private const val USERINFO_ENDPOINT = "https://www.googleapis.com/oauth2/v3/userinfo"
    private const val REVOKE_ENDPOINT = "https://oauth2.googleapis.com/revoke"
    private const val BROWSER_SCOPES = "$SCOPE_DRIVE_APPDATA openid email profile"
    private const val LOOPBACK_TIMEOUT_MS = 180_000
    private const val GMS_TOKEN_TTL_MS = 50L * 60L * 1000L

    private val executor by lazy {
        Executors.newCachedThreadPool { r ->
            Thread(r, "PolySub-GoogleAuth").apply { isDaemon = true }
        }
    }
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val secureRandom = SecureRandom()
    private val sessionSeq = AtomicLong(0L)

    @Volatile
    private var activeServerSocket: ServerSocket? = null
    @Volatile
    private var activeSessionId: Long = 0L

    @Volatile
    private var gmsSignInInProgress = false
    @Volatile
    private var pendingGmsCallback: ((AuthOutcome) -> Unit)? = null
    @Volatile
    private var pendingGmsSelectedEmail: String? = null

    fun isSignInInProgress(): Boolean =
        gmsSignInInProgress || (activeServerSocket != null && activeSessionId != 0L)

    fun isBrowserSignInInProgress(): Boolean =
        activeServerSocket != null && activeSessionId != 0L

    fun isGmsAvailable(context: Context): Boolean =
        runCatching {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
        }.getOrDefault(false)

    fun currentApkSha1(context: Context): String =
        runCatching {
            val info = context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_SIGNING_CERTIFICATES,
            )
            val signingInfo = info.signingInfo ?: return@runCatching ""
            val cert = if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners.firstOrNull()
            } else {
                signingInfo.signingCertificateHistory.firstOrNull()
            } ?: return@runCatching ""
            val digest = MessageDigest.getInstance("SHA-1").digest(cert.toByteArray())
            digest.joinToString(":") { b -> String.format(Locale.US, "%02X", b.toInt() and 0xFF) }
        }.getOrDefault("")

    fun effectiveClientId(): String =
        PolyglotRuntime.config.googleOAuthClientId.trim()
            .ifBlank { BuildConfig.GOOGLE_OAUTH_CLIENT_ID.trim() }

    fun effectiveClientSecret(): String =
        PolyglotRuntime.config.googleOAuthClientSecret.trim()
            .ifBlank { BuildConfig.GOOGLE_OAUTH_CLIENT_SECRET.trim() }

    fun isSignedIn(): Boolean {
        val cfg = PolyglotRuntime.config
        if (cfg.googleAuthMethod == ConfigManager.GOOGLE_AUTH_GMS &&
            (cfg.googleAccountEmail.isNotBlank() || cfg.googleAccessToken.isNotBlank())
        ) {
            return true
        }
        if (cfg.googleRefreshToken.isNotBlank()) return true
        return cfg.googleAccessToken.isNotBlank() && cfg.googleTokenExpiresAtMs > System.currentTimeMillis() + 30_000L
    }

    fun isUsingNativeGms(): Boolean =
        PolyglotRuntime.config.googleAuthMethod == ConfigManager.GOOGLE_AUTH_GMS

    fun signedInLabel(): String {
        val cfg = PolyglotRuntime.config
        val email = cfg.googleAccountEmail.trim()
        val name = cfg.googleAccountName.trim()
        return when {
            name.isNotBlank() && email.isNotBlank() -> "$name ($email)"
            email.isNotBlank() -> email
            isSignedIn() -> "已登录 Google 账号"
            else -> "未登录"
        }
    }

    fun cancelPendingSignIn() {
        gmsSignInInProgress = false
        pendingGmsCallback = null
        pendingGmsSelectedEmail = null
        activeSessionId = 0L
        val prev = activeServerSocket
        activeServerSocket = null
        runCatching { prev?.close() }
    }

    /**
     * Native Android one-tap Google Account sign-in & Drive authorization via Google Play Services.
     * Pops up the system Google account / consent bottom sheet directly inside the app.
     */
    fun startNativeSignIn(
        activity: Activity,
        switchAccount: Boolean = false,
        onComplete: (AuthOutcome) -> Unit,
    ) {
        if (!isGmsAvailable(activity)) {
            if (effectiveClientId().isNotBlank()) {
                startBrowserSignIn(activity, onComplete)
            } else {
                onComplete(
                    AuthOutcome(
                        success = false,
                        message = "当前设备未检测到 Google Play 服务，可点击下方「更多选项」使用浏览器登录",
                    ),
                )
            }
            return
        }

        cancelPendingSignIn()
        gmsSignInInProgress = true
        pendingGmsCallback = onComplete
        pendingGmsSelectedEmail = null

        if (switchAccount) {
            val currentEmail = PolyglotRuntime.config.googleAccountEmail.trim()
            val currentAcc = currentEmail.takeIf { it.isNotEmpty() }?.let { Account(it, "com.google") }
            val pickIntent = AccountManager.newChooseAccountIntent(
                currentAcc,
                null,
                arrayOf("com.google"),
                null,
                null,
                null,
                null,
            )
            runCatching {
                @Suppress("DEPRECATION")
                activity.startActivityForResult(pickIntent, REQ_GOOGLE_ACCOUNT_PICK)
            }.onFailure {
                // Fallback directly to AuthorizationClient if OEM stripped AccountManager chooser
                authorizeGms(activity, accountEmail = null)
            }
        } else {
            authorizeGms(activity, accountEmail = null)
        }
    }

    private fun buildGmsRequest(accountEmail: String?): AuthorizationRequest {
        val builder = AuthorizationRequest.builder().setRequestedScopes(gmsScopes)
        if (!accountEmail.isNullOrBlank()) {
            builder.setAccount(Account(accountEmail, "com.google"))
        }
        return builder.build()
    }

    private fun authorizeGms(activity: Activity, accountEmail: String?) {
        pendingGmsSelectedEmail = accountEmail
        val req = buildGmsRequest(accountEmail)
        Identity.getAuthorizationClient(activity)
            .authorize(req)
            .addOnSuccessListener { result ->
                if (!gmsSignInInProgress) return@addOnSuccessListener
                if (result.hasResolution()) {
                    val pendingIntent = result.pendingIntent
                    if (pendingIntent == null) {
                        finishGms(AuthOutcome(false, "Google 授权弹窗启动失败，请重试"))
                        return@addOnSuccessListener
                    }
                    runCatching {
                        @Suppress("DEPRECATION")
                        activity.startIntentSenderForResult(
                            pendingIntent.intentSender,
                            REQ_GOOGLE_GMS_AUTH,
                            null,
                            0,
                            0,
                            0,
                        )
                    }.onFailure { e ->
                        finishGms(AuthOutcome(false, "无法打开 Google 授权弹窗：${e.message}"))
                    }
                } else {
                    completeGmsAccessToken(result.accessToken, accountEmail)
                }
            }
            .addOnFailureListener { e ->
                if (!gmsSignInInProgress) return@addOnFailureListener
                finishGms(classifyGmsException(e))
            }
    }

    /**
     * Must be called from [Activity.onActivityResult] BEFORE checking `resultCode != RESULT_OK`
     * so cancelled Google sheets properly clear the in-progress state.
     */
    fun handleActivityResult(
        activity: Activity,
        requestCode: Int,
        resultCode: Int,
        data: Intent?,
    ): Boolean {
        when (requestCode) {
            REQ_GOOGLE_ACCOUNT_PICK -> {
                if (!gmsSignInInProgress) return true
                if (resultCode != Activity.RESULT_OK) {
                    finishGms(AuthOutcome(false, "已取消选择 Google 账号", canceled = true))
                    return true
                }
                val chosenEmail = data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)?.trim().orEmpty()
                if (chosenEmail.isBlank()) {
                    finishGms(AuthOutcome(false, "未选择 Google 账号", canceled = true))
                    return true
                }
                authorizeGms(activity, chosenEmail)
                return true
            }

            REQ_GOOGLE_GMS_AUTH -> {
                if (!gmsSignInInProgress) return true
                if (data == null && resultCode != Activity.RESULT_OK) {
                    finishGms(AuthOutcome(false, "已取消 Google 登录", canceled = true))
                    return true
                }
                val parseRes = runCatching {
                    Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data)
                }
                parseRes.fold(
                    onSuccess = { authResult ->
                        if (resultCode != Activity.RESULT_OK && authResult.accessToken.isNullOrBlank()) {
                            finishGms(AuthOutcome(false, "已取消 Google 登录", canceled = true))
                        } else {
                            completeGmsAccessToken(authResult.accessToken, pendingGmsSelectedEmail)
                        }
                    },
                    onFailure = { e ->
                        if (resultCode != Activity.RESULT_OK && e !is ApiException) {
                            finishGms(AuthOutcome(false, "已取消 Google 登录", canceled = true))
                        } else {
                            finishGms(classifyGmsException(e))
                        }
                    },
                )
                return true
            }

            else -> return false
        }
    }

    private fun completeGmsAccessToken(accessToken: String?, fallbackEmail: String?) {
        if (accessToken.isNullOrBlank()) {
            finishGms(AuthOutcome(false, "未获取到 Google 访问令牌，请重试"))
            return
        }
        executor.execute {
            val profile = fetchUserInfo(accessToken)
            val cfg = PolyglotRuntime.config
            val prevEmail = cfg.googleAccountEmail.trim()
            val resolvedEmail = profile.first.ifBlank { fallbackEmail.orEmpty() }.trim()
            val resolvedName = profile.second.trim()

            cfg.googleAuthMethod = ConfigManager.GOOGLE_AUTH_GMS
            cfg.googleAccessToken = accessToken
            cfg.googleRefreshToken = ""
            cfg.googleTokenExpiresAtMs = System.currentTimeMillis() + GMS_TOKEN_TTL_MS
            if (resolvedEmail.isNotBlank()) cfg.googleAccountEmail = resolvedEmail
            if (resolvedName.isNotBlank()) {
                cfg.googleAccountName = resolvedName
            } else if (!resolvedEmail.equals(prevEmail, ignoreCase = true)) {
                cfg.googleAccountName = ""
            }
            if (!resolvedEmail.equals(prevEmail, ignoreCase = true)) {
                cfg.googleDriveFileId = ""
            }

            val label = signedInLabel()
            finishGms(AuthOutcome(true, "已登录 Google 账号：$label"))
        }
    }

    private fun classifyGmsException(e: Throwable): AuthOutcome {
        if (e is ApiException) {
            val code = e.statusCode
            val rawMsg = e.message.orEmpty()
            if (code == CommonStatusCodes.CANCELED || code == 12501) {
                return AuthOutcome(false, "已取消 Google 登录", canceled = true)
            }
            val isUnregistered = code == CommonStatusCodes.DEVELOPER_ERROR ||
                code == 28444 ||
                code == 12500 ||
                rawMsg.contains("28444") ||
                rawMsg.contains("UNREGISTERED", ignoreCase = true) ||
                rawMsg.contains("not registered", ignoreCase = true) ||
                rawMsg.contains("DEVELOPER_ERROR", ignoreCase = true) ||
                rawMsg.contains("Caller has been temporarily blocked", ignoreCase = true) ||
                rawMsg.contains("not configured", ignoreCase = true)
            if (isUnregistered) {
                return AuthOutcome(
                    success = false,
                    message = "需先在 Google Cloud 登记当前安装包的 SHA-1 签名指纹（一次性 1 分钟配置，无需在 App 填密钥）",
                    needsSha1Setup = true,
                )
            }
            if (code == CommonStatusCodes.NETWORK_ERROR) {
                return AuthOutcome(false, "网络连接失败，请检查代理或网络后重试")
            }
            return AuthOutcome(false, "Google 登录失败 (代码 $code)：${rawMsg.take(120)}")
        }
        return AuthOutcome(false, "Google 登录失败：${e.message ?: e.javaClass.simpleName}")
    }

    private fun finishGms(outcome: AuthOutcome) {
        val cb = pendingGmsCallback
        gmsSignInInProgress = false
        pendingGmsCallback = null
        pendingGmsSelectedEmail = null
        if (cb != null) {
            mainHandler.post { cb(outcome) }
        }
    }

    /**
     * Fallback browser OAuth 2.0 + PKCE S256 loopback login for devices without Google Play Services.
     */
    fun startBrowserSignIn(activity: Activity, onComplete: (AuthOutcome) -> Unit) {
        val clientId = effectiveClientId()
        val clientSecret = effectiveClientSecret()
        if (clientId.isBlank()) {
            onComplete(
                AuthOutcome(
                    false,
                    "请先填写 Google OAuth Client ID（桌面应用类型）",
                ),
            )
            return
        }

        cancelPendingSignIn()
        val mySessionId = sessionSeq.incrementAndGet()
        val codeVerifier = generateRandomBase64Url(48)
        val codeChallenge = sha256Base64Url(codeVerifier)
        val state = generateRandomBase64Url(20)

        val serverSocket = runCatching {
            ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).apply {
                soTimeout = LOOPBACK_TIMEOUT_MS
            }
        }.getOrElse { e ->
            onComplete(AuthOutcome(false, "无法启动本地 OAuth 回调监听：${e.message}"))
            return
        }
        activeSessionId = mySessionId
        activeServerSocket = serverSocket
        val port = serverSocket.localPort
        val redirectUri = "http://127.0.0.1:$port"

        val authUrl = Uri.parse(AUTH_ENDPOINT).buildUpon()
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("redirect_uri", redirectUri)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", BROWSER_SCOPES)
            .appendQueryParameter("access_type", "offline")
            .appendQueryParameter("prompt", "consent")
            .appendQueryParameter("code_challenge", codeChallenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", state)
            .build()

        executor.execute {
            val deadlineMs = System.currentTimeMillis() + LOOPBACK_TIMEOUT_MS
            val outcome = runCatching {
                serverSocket.use { ss ->
                    while (activeSessionId == mySessionId) {
                        val remaining = (deadlineMs - System.currentTimeMillis()).toInt()
                        if (remaining <= 0) {
                            return@runCatching AuthOutcome(false, "等待 Google 授权超时，请重新点击登录")
                        }
                        ss.soTimeout = remaining
                        val client = ss.accept()
                        val handled = client.use { sock ->
                            sock.soTimeout = 10_000
                            val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
                            val requestLine = reader.readLine().orEmpty()
                            if (requestLine.isBlank()) return@use null
                            var headerLine = reader.readLine()
                            var guard = 0
                            while (!headerLine.isNullOrEmpty() && guard++ < 64) {
                                headerLine = reader.readLine()
                            }

                            val pathAndQuery = requestLine.split(' ').getOrNull(1).orEmpty()
                            val pathOnly = pathAndQuery.substringBefore('?')
                            val params = parseQueryParams(pathAndQuery.substringAfter('?', ""))
                            val isOAuthCallback = pathOnly.isEmpty() || pathOnly == "/" ||
                                params.containsKey("code") || params.containsKey("error")
                            if (!isOAuthCallback) {
                                writeEmptyNoContent(sock)
                                return@use null
                            }

                            val err = params["error"]
                            if (!err.isNullOrBlank()) {
                                writeBrowserHtml(sock, success = false, message = "授权已取消或失败：$err")
                                return@use AuthOutcome(false, "Google 授权失败：$err", canceled = err == "access_denied")
                            }
                            if (params["state"] != state) {
                                writeBrowserHtml(sock, success = false, message = "安全校验失败（state 不匹配）")
                                return@use AuthOutcome(false, "OAuth state 校验失败，请重试")
                            }
                            val code = params["code"].orEmpty()
                            if (code.isBlank()) {
                                writeBrowserHtml(sock, success = false, message = "未收到授权码")
                                return@use AuthOutcome(false, "未收到 Google 授权码")
                            }

                            val exchangeRes = runCatching {
                                val tokenResp = exchangeCodeForTokens(
                                    code = code,
                                    codeVerifier = codeVerifier,
                                    redirectUri = redirectUri,
                                    clientId = clientId,
                                    clientSecret = clientSecret,
                                )
                                val profile = fetchUserInfo(tokenResp.accessToken)
                                tokenResp to profile
                            }
                            exchangeRes.fold(
                                onSuccess = { (tokenResp, profile) ->
                                    val cfg = PolyglotRuntime.config
                                    cfg.googleAuthMethod = ConfigManager.GOOGLE_AUTH_BROWSER
                                    cfg.googleAccessToken = tokenResp.accessToken
                                    if (tokenResp.refreshToken.isNotBlank()) {
                                        cfg.googleRefreshToken = tokenResp.refreshToken
                                    }
                                    cfg.googleTokenExpiresAtMs = System.currentTimeMillis() + tokenResp.expiresInSec * 1000L
                                    if (profile.first.isNotBlank()) cfg.googleAccountEmail = profile.first
                                    if (profile.second.isNotBlank()) cfg.googleAccountName = profile.second
                                    cfg.googleDriveFileId = ""

                                    val label = signedInLabel()
                                    writeBrowserHtml(sock, success = true, message = "已登录 $label，正在返回 PolySub…")
                                    AuthOutcome(true, "Google 账号登录成功：$label")
                                },
                                onFailure = { e ->
                                    val msg = e.message ?: e.javaClass.simpleName
                                    writeBrowserHtml(sock, success = false, message = "令牌交换失败：$msg")
                                    AuthOutcome(false, "Google 登录失败：$msg")
                                },
                            )
                        }
                        if (handled != null) {
                            return@runCatching handled
                        }
                    }
                    AuthOutcome(false, "已取消 Google 登录", canceled = true)
                }
            }.getOrElse { e ->
                AuthOutcome(false, "登录未完成：${e.message ?: e.javaClass.simpleName}")
            }

            val stillCurrent = activeSessionId == mySessionId
            if (activeServerSocket === serverSocket) {
                activeServerSocket = null
            }
            if (stillCurrent) {
                activeSessionId = 0L
                mainHandler.post { onComplete(outcome) }
            }
        }

        runCatching {
            val browserIntent = Intent(Intent.ACTION_VIEW, authUrl).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
            }
            activity.startActivity(browserIntent)
        }.onFailure { e ->
            cancelPendingSignIn()
            onComplete(AuthOutcome(false, "无法打开浏览器完成 Google 登录：${e.message}"))
        }
    }

    @Synchronized
    fun ensureValidAccessToken(forceRefresh: Boolean = false): String {
        val cfg = PolyglotRuntime.config
        val now = System.currentTimeMillis()
        if (!forceRefresh && cfg.googleAccessToken.isNotBlank() && cfg.googleTokenExpiresAtMs > now + 60_000L) {
            return cfg.googleAccessToken
        }

        val useGms = cfg.googleAuthMethod == ConfigManager.GOOGLE_AUTH_GMS ||
            (cfg.googleRefreshToken.isBlank() && cfg.googleAccountEmail.isNotBlank() && isGmsAvailable(PolyglotRuntime.appContext))
        if (useGms) {
            return refreshGmsTokenBlocking(forceRefresh)
        }

        val refreshToken = cfg.googleRefreshToken.trim()
        require(refreshToken.isNotBlank()) { "请先点击「使用 Google 账号一键登录」" }
        val clientId = effectiveClientId()
        require(clientId.isNotBlank()) { "缺少 Google OAuth Client ID" }
        val clientSecret = effectiveClientSecret()

        val form = buildFormBody(
            buildList {
                add("client_id" to clientId)
                if (clientSecret.isNotBlank()) add("client_secret" to clientSecret)
                add("refresh_token" to refreshToken)
                add("grant_type" to "refresh_token")
            },
        )
        val json = try {
            postForm(TOKEN_ENDPOINT, form, "刷新 Google 登录令牌")
        } catch (e: IllegalStateException) {
            if (e.message?.contains("invalid_grant", ignoreCase = true) == true) {
                cfg.googleAccessToken = ""
                cfg.googleRefreshToken = ""
                cfg.googleTokenExpiresAtMs = 0L
                throw IllegalStateException("Google 授权已过期或被撤销，请重新点击登录")
            }
            throw e
        }
        val obj = JsonParser.parseString(json).asJsonObject
        val newToken = obj.get("access_token")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
        val expiresIn = obj.get("expires_in")?.takeIf { !it.isJsonNull }?.asLong ?: 3600L
        require(newToken.isNotBlank()) { "Google 令牌刷新返回空 token，请重新登录" }

        cfg.googleAccessToken = newToken
        cfg.googleTokenExpiresAtMs = System.currentTimeMillis() + expiresIn * 1000L
        return newToken
    }

    private fun refreshGmsTokenBlocking(forceRefresh: Boolean): String {
        val ctx = PolyglotRuntime.appContext
        val cfg = PolyglotRuntime.config
        val client = Identity.getAuthorizationClient(ctx)

        if (forceRefresh && cfg.googleAccessToken.isNotBlank()) {
            val stale = cfg.googleAccessToken
            cfg.googleAccessToken = ""
            cfg.googleTokenExpiresAtMs = 0L
            runCatching {
                Tasks.await(
                    client.clearToken(ClearTokenRequest.builder().setToken(stale).build()),
                    10L,
                    TimeUnit.SECONDS,
                )
            }
        }

        val req = buildGmsRequest(cfg.googleAccountEmail.takeIf { it.isNotBlank() })
        val result = try {
            Tasks.await(client.authorize(req), 20L, TimeUnit.SECONDS)
        } catch (e: Exception) {
            val cause = e.cause ?: e
            val classified = classifyGmsException(cause)
            throw IllegalStateException(classified.message)
        }

        if (result.hasResolution()) {
            throw IllegalStateException("Google 授权已失效或需重新确认，请点「使用 Google 账号一键登录」")
        }
        val freshToken = result.accessToken.orEmpty()
        require(freshToken.isNotBlank()) { "未能静默获取 Google 令牌，请重新登录" }

        cfg.googleAuthMethod = ConfigManager.GOOGLE_AUTH_GMS
        cfg.googleAccessToken = freshToken
        cfg.googleTokenExpiresAtMs = System.currentTimeMillis() + GMS_TOKEN_TTL_MS
        return freshToken
    }

    fun signOutAsync(onComplete: () -> Unit) {
        cancelPendingSignIn()
        val cfg = PolyglotRuntime.config
        val prevMethod = cfg.googleAuthMethod
        val prevEmail = cfg.googleAccountEmail.trim()
        val prevAccess = cfg.googleAccessToken
        val prevRefresh = cfg.googleRefreshToken

        cfg.googleAuthMethod = ""
        cfg.googleAccessToken = ""
        cfg.googleRefreshToken = ""
        cfg.googleTokenExpiresAtMs = 0L
        cfg.googleAccountEmail = ""
        cfg.googleAccountName = ""
        cfg.googleDriveFileId = ""

        executor.execute {
            if (prevMethod == ConfigManager.GOOGLE_AUTH_GMS) {
                runCatching {
                    val client = Identity.getAuthorizationClient(PolyglotRuntime.appContext)
                    if (prevAccess.isNotBlank()) {
                        runCatching {
                            Tasks.await(
                                client.clearToken(ClearTokenRequest.builder().setToken(prevAccess).build()),
                                8L,
                                TimeUnit.SECONDS,
                            )
                        }
                    }
                    if (prevEmail.isNotBlank()) {
                        val revokeReq = RevokeAccessRequest.builder()
                            .setAccount(Account(prevEmail, "com.google"))
                            .setScopes(gmsScopes)
                            .build()
                        runCatching {
                            Tasks.await(client.revokeAccess(revokeReq), 8L, TimeUnit.SECONDS)
                        }
                    }
                }
            } else {
                val tokenToRevoke = prevRefresh.ifBlank { prevAccess }
                if (tokenToRevoke.isNotBlank()) {
                    runCatching {
                        postForm(REVOKE_ENDPOINT, buildFormBody(listOf("token" to tokenToRevoke)), "revoke")
                    }
                }
            }
            mainHandler.post { onComplete() }
        }
    }

    private data class TokenResponse(
        val accessToken: String,
        val refreshToken: String,
        val expiresInSec: Long,
    )

    private fun exchangeCodeForTokens(
        code: String,
        codeVerifier: String,
        redirectUri: String,
        clientId: String,
        clientSecret: String,
    ): TokenResponse {
        val form = buildFormBody(
            buildList {
                add("code" to code)
                add("client_id" to clientId)
                if (clientSecret.isNotBlank()) add("client_secret" to clientSecret)
                add("redirect_uri" to redirectUri)
                add("grant_type" to "authorization_code")
                add("code_verifier" to codeVerifier)
            },
        )
        val body = postForm(TOKEN_ENDPOINT, form, "换取 Google 访问令牌")
        val obj = JsonParser.parseString(body).asJsonObject
        val access = obj.get("access_token")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
        val refresh = obj.get("refresh_token")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
        val expires = obj.get("expires_in")?.takeIf { !it.isJsonNull }?.asLong ?: 3600L
        require(access.isNotBlank()) { "未获取到 access_token" }
        return TokenResponse(accessToken = access, refreshToken = refresh, expiresInSec = expires)
    }

    private fun fetchUserInfo(accessToken: String): Pair<String, String> =
        runCatching {
            val conn = (URL(USERINFO_ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 12_000
                setRequestProperty("Authorization", "Bearer $accessToken")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching "" to ""
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val obj = JsonParser.parseString(body).asJsonObject
                val email = obj.get("email")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                val name = obj.get("name")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                email to name
            } finally {
                conn.disconnect()
            }
        }.getOrDefault("" to "")

    private fun postForm(url: String, formBody: String, label: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
        }
        return try {
            conn.outputStream.use { it.write(formBody.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                val err = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                throw IllegalStateException("$label 失败 (HTTP ${conn.responseCode}): ${err.take(180)}")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun buildFormBody(pairs: List<Pair<String, String>>): String =
        pairs.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }

    internal fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (pair in query.split('&')) {
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            val k = runCatching { URLDecoder.decode(pair.substring(0, idx), "UTF-8") }.getOrElse { pair.substring(0, idx) }
            val v = runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrElse { pair.substring(idx + 1) }
            map[k] = v
        }
        return map
    }

    private fun writeEmptyNoContent(sock: java.net.Socket) {
        runCatching {
            val resp = "HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n"
            sock.getOutputStream().apply {
                write(resp.toByteArray(Charsets.US_ASCII))
                flush()
            }
        }
    }

    private fun writeBrowserHtml(sock: java.net.Socket, success: Boolean, message: String) {
        runCatching {
            val safeMsg = message.replace("<", "&lt;").replace(">", "&gt;")
            val accent = if (success) "#15803D" else "#DC2626"
            val html = """
                <!doctype html>
                <html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
                <title>PolySub</title>
                <style>
                body{font-family:-apple-system,sans-serif;background:#0a0a0c;color:#f4f4f5;display:flex;align-items:center;justify-content:center;min-height:100vh;margin:0;padding:24px;box-sizing:border-box}
                .card{background:#16161b;border:1px solid rgba(255,255,255,.1);border-radius:20px;padding:28px 24px;max-width:400px;text-align:center}
                h2{margin:0 0 10px;color:$accent;font-size:20px}
                p{margin:0 0 20px;color:#a1a1aa;font-size:14px;line-height:1.5}
                a{display:inline-block;background:#e5a93b;color:#141008;text-decoration:none;font-weight:700;padding:11px 22px;border-radius:12px;font-size:14px}
                </style></head><body><div class="card">
                <h2>${if (success) "登录成功" else "登录未完成"}</h2>
                <p>$safeMsg</p>
                <a href="polysub://oauth-done">返回 PolySub</a>
                </div>
                <script>setTimeout(function(){window.location.href='polysub://oauth-done';},500);</script>
                </body></html>
            """.trimIndent()
            val bodyBytes = html.toByteArray(Charsets.UTF_8)
            val headers = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: text/html; charset=UTF-8\r\n" +
                "Content-Length: ${bodyBytes.size}\r\n" +
                "Connection: close\r\n\r\n"
            sock.getOutputStream().apply {
                write(headers.toByteArray(Charsets.US_ASCII))
                write(bodyBytes)
                flush()
            }
        }
    }

    internal fun generateRandomBase64Url(numBytes: Int): String {
        val bytes = ByteArray(numBytes)
        secureRandom.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    internal fun sha256Base64Url(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }
}
