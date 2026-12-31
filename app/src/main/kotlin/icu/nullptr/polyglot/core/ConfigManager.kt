package icu.nullptr.polyglot.core

import android.content.Context
import android.os.Bundle
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.tencent.mmkv.MMKV
import icu.nullptr.polyglot.BuildConfig
import java.io.File
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

class ConfigManager(
    private val context: Context,
    directory: File,
    private val isHostProcess: Boolean = false,
) {
    @Volatile
    private var suppressSyncPush = false

    var enabled: Boolean by Pref("enabled", true)
    var provider: String by Pref("translator_provider", PROVIDER_GOOGLE)
    var targetLanguage: String by Pref("target_language", "zh-Hans")
    var subtitleMode: String by Pref("bilingual_order", SUBTITLE_ORIGINAL_FIRST)
    var requestTimeoutMs: Int by Pref("request_timeout_ms", 45000)
    var maxRetries: Int by Pref("max_retries", 2)

    var microsoftEndpoint: String by Pref(
        "microsoft_endpoint",
        "https://api.cognitive.microsofttranslator.com/translate",
    )
    var microsoftApiKey: String by Pref("microsoft_api_key", "")
    var microsoftRegion: String by Pref("microsoft_region", "")

    var openAiEndpoint: String by Pref(
        "openai_endpoint",
        "https://api.openai.com/v1/chat/completions",
    )
    var openAiApiKey: String by Pref("openai_api_key", "")
    var openAiModel: String by Pref("openai_model", "gpt-4o-mini")
    var openAiSystemPrompt: String by Pref(
        "openai_system_prompt",
        "You are a professional, authentic machine translation engine.",
    )
    var openAiUserPrompt: String by Pref(
        "openai_user_prompt",
        "Translate the following subtitle text into {{to}}. " +
            "If translation is unnecessary, return the original text. " +
            "NO explanations. NO notes:\n\n{{origin}}",
    )

    // Language Reactor & Vocabulary Learning settings
    var learningMode: String by Pref("learning_mode", LEARNING_BILINGUAL_HIGHLIGHT)
    var highlightColor: String by Pref("highlight_color", COLOR_GOLD)
    var translationColor: String by Pref("translation_color", TRANS_COLOR_AUTO)
    var subtitleBgColor: String by Pref("subtitle_bg_color", BG_DEFAULT)
    var subtitleBgOpacity: Int by Pref("subtitle_bg_opacity", 75)
    var inlineGlossEnabled: Boolean by Pref("inline_gloss_enabled", false)
    var tapLookupEnabled: Boolean by Pref("tap_lookup_enabled", true)
    var autoPauseOnLookup: Boolean by Pref("auto_pause_on_lookup", true)
    var showFloatingLrBar: Boolean by Pref("show_floating_lr_bar", true)
    var includeMasteredHighlights: Boolean by Pref("include_mastered_highlights", false)
    var wordStatsRecordingEnabled: Boolean by Pref("word_stats_recording_enabled", false)

    // Cloud Sync settings (local + synced)
    var syncProvider: String by Pref("sync_provider", SYNC_GDRIVE_OAUTH, syncAcrossProcesses = false)
    var autoSyncEnabled: Boolean by Pref("auto_sync_enabled", true, syncAcrossProcesses = false)
    var googleAuthMethod: String by Pref("google_auth_method", "", syncAcrossProcesses = false)
    var googleOAuthClientId: String by Pref("google_oauth_client_id", BuildConfig.GOOGLE_OAUTH_CLIENT_ID, syncAcrossProcesses = false)
    var googleOAuthClientSecret: String by Pref("google_oauth_client_secret", BuildConfig.GOOGLE_OAUTH_CLIENT_SECRET, syncAcrossProcesses = false)
    var googleAccessToken: String by Pref("google_access_token", "", syncAcrossProcesses = false)
    var googleRefreshToken: String by Pref("google_refresh_token", "", syncAcrossProcesses = false)
    var googleTokenExpiresAtMs: Long by Pref("google_token_expires_at_ms", 0L, syncAcrossProcesses = false)
    var googleAccountEmail: String by Pref("google_account_email", "", syncAcrossProcesses = false)
    var googleAccountName: String by Pref("google_account_name", "", syncAcrossProcesses = false)
    var googleDriveFileId: String by Pref("google_drive_file_id", "", syncAcrossProcesses = false)
    var webdavUrl: String by Pref("webdav_url", "https://dav.jianguoyun.com/dav/", syncAcrossProcesses = false)
    var webdavUsername: String by Pref("webdav_username", "", syncAcrossProcesses = false)
    var webdavPassword: String by Pref("webdav_password", "", syncAcrossProcesses = false)
    var webdavPath: String by Pref("webdav_path", "PolySub/polysub_sync.json", syncAcrossProcesses = false)
    var gistToken: String by Pref("gist_token", "", syncAcrossProcesses = false)
    var gistId: String by Pref("gist_id", "", syncAcrossProcesses = false)
    var safBackupUri: String by Pref("saf_backup_uri", "", syncAcrossProcesses = false)
    var safBackupName: String by Pref("saf_backup_name", "", syncAcrossProcesses = false)
    var lastSyncTimeMs: Long by Pref("last_sync_time_ms", 0L, syncAcrossProcesses = false)
    var lastSyncSummary: String by Pref("last_sync_summary", "尚未同步", syncAcrossProcesses = false)
    var tvPackCatalogUrl: String by Pref("tv_pack_catalog_url", "", syncAcrossProcesses = false)

    var lastHostSeenMs: Long
        get() = kv.getLong("last_host_seen_ms", 0L)
        set(value) {
            kv.putLong("last_host_seen_ms", value)
        }

    var configUpdatedAt: Long
        get() = kv.getLong(KEY_UPDATED_AT, 0L)
        private set(value) {
            kv.putLong(KEY_UPDATED_AT, value)
        }

    private inner class Pref<T>(
        private val key: String,
        private val defaultValue: T,
        private val syncAcrossProcesses: Boolean = true,
    ) : ReadWriteProperty<ConfigManager, T> {
        @Suppress("UNCHECKED_CAST")
        override fun getValue(thisRef: ConfigManager, property: KProperty<*>): T {
            return when (defaultValue) {
                is String -> kv.getString(key, defaultValue) as T
                is Int -> kv.getInt(key, defaultValue) as T
                is Long -> kv.getLong(key, defaultValue) as T
                is Float -> kv.getFloat(key, defaultValue) as T
                is Boolean -> kv.getBoolean(key, defaultValue) as T
                else -> throw IllegalArgumentException("Unsupported type")
            }
        }

        override fun setValue(thisRef: ConfigManager, property: KProperty<*>, value: T) {
            if (getValue(thisRef, property) == value) return
            when (value) {
                is String -> kv.putString(key, value)
                is Int -> kv.putInt(key, value)
                is Long -> kv.putLong(key, value)
                is Float -> kv.putFloat(key, value)
                is Boolean -> kv.putBoolean(key, value)
                else -> throw IllegalArgumentException("Unsupported type")
            }
            if (syncAcrossProcesses && !suppressSyncPush) {
                configUpdatedAt = System.currentTimeMillis()
                onLocalConfigChanged()
            }
        }
    }

    private val kv: MMKV

    init {
        MMKV.initialize(context, directory.absolutePath)
        kv = MMKV.defaultMMKV()
    }

    private fun onLocalConfigChanged() {
        if (isHostProcess) {
            val payload = exportSharedJson()
            val updated = configUpdatedAt
            PolyglotRuntime.ioExecutor.execute {
                runCatching {
                    val extras = Bundle().apply {
                        putString(PolyglotBridge.KEY_CONFIG_JSON, payload)
                        putLong(PolyglotBridge.KEY_CONFIG_UPDATED_AT, updated)
                    }
                    context.contentResolver.call(
                        PolyglotBridge.BASE_URI,
                        PolyglotBridge.METHOD_PUT_CONFIG,
                        null,
                        extras,
                    )
                }
            }
        } else {
            runCatching {
                context.contentResolver.notifyChange(PolyglotBridge.CONFIG_URI, null)
            }
        }
        if (PolyglotRuntime.isReady()) {
            PolyglotRuntime.notifyListeners()
        }
    }

    fun exportSharedJson(includeSecrets: Boolean = true): String {
        val obj = JsonObject().apply {
            addProperty("enabled", enabled)
            addProperty("translator_provider", provider)
            addProperty("target_language", targetLanguage)
            addProperty("bilingual_order", subtitleMode)
            addProperty("request_timeout_ms", requestTimeoutMs)
            addProperty("max_retries", maxRetries)
            addProperty("microsoft_endpoint", microsoftEndpoint)
            addProperty("microsoft_region", microsoftRegion)
            addProperty("openai_endpoint", openAiEndpoint)
            addProperty("openai_model", openAiModel)
            addProperty("openai_system_prompt", openAiSystemPrompt)
            addProperty("openai_user_prompt", openAiUserPrompt)
            addProperty("learning_mode", learningMode)
            addProperty("highlight_color", highlightColor)
            addProperty("translation_color", translationColor)
            addProperty("subtitle_bg_color", subtitleBgColor)
            addProperty("subtitle_bg_opacity", subtitleBgOpacity)
            addProperty("inline_gloss_enabled", inlineGlossEnabled)
            addProperty("tap_lookup_enabled", tapLookupEnabled)
            addProperty("auto_pause_on_lookup", autoPauseOnLookup)
            addProperty("show_floating_lr_bar", showFloatingLrBar)
            addProperty("include_mastered_highlights", includeMasteredHighlights)
            addProperty("word_stats_recording_enabled", wordStatsRecordingEnabled)
            addProperty(KEY_UPDATED_AT, configUpdatedAt)
            if (includeSecrets) {
                addProperty("microsoft_api_key", microsoftApiKey)
                addProperty("openai_api_key", openAiApiKey)
            }
        }
        return obj.toString()
    }

    fun applySharedJson(
        json: String,
        remoteUpdatedAt: Long,
        fromRemoteSync: Boolean = false,
        forceOverwrite: Boolean = false,
    ): Boolean {
        if (json.isBlank()) return false
        if (!forceOverwrite && remoteUpdatedAt <= configUpdatedAt && configUpdatedAt > 0L) {
            return false
        }
        val obj = runCatching { JsonParser.parseString(json).asJsonObject }.getOrNull() ?: return false
        suppressSyncPush = true
        try {
            obj.get("enabled")?.takeIf { !it.isJsonNull }?.let { enabled = it.asBoolean }
            obj.get("translator_provider")?.takeIf { !it.isJsonNull }?.let { provider = it.asString }
            obj.get("target_language")?.takeIf { !it.isJsonNull }?.let { targetLanguage = it.asString }
            obj.get("bilingual_order")?.takeIf { !it.isJsonNull }?.let { subtitleMode = it.asString }
            obj.get("request_timeout_ms")?.takeIf { !it.isJsonNull }?.let { requestTimeoutMs = it.asInt }
            obj.get("max_retries")?.takeIf { !it.isJsonNull }?.let { maxRetries = it.asInt }
            obj.get("microsoft_endpoint")?.takeIf { !it.isJsonNull }?.let { microsoftEndpoint = it.asString }
            obj.get("microsoft_api_key")?.takeIf { !it.isJsonNull }?.let {
                if (it.asString.isNotBlank() || !fromRemoteSync) microsoftApiKey = it.asString
            }
            obj.get("microsoft_region")?.takeIf { !it.isJsonNull }?.let { microsoftRegion = it.asString }
            obj.get("openai_endpoint")?.takeIf { !it.isJsonNull }?.let { openAiEndpoint = it.asString }
            obj.get("openai_api_key")?.takeIf { !it.isJsonNull }?.let {
                if (it.asString.isNotBlank() || !fromRemoteSync) openAiApiKey = it.asString
            }
            obj.get("openai_model")?.takeIf { !it.isJsonNull }?.let { openAiModel = it.asString }
            obj.get("openai_system_prompt")?.takeIf { !it.isJsonNull }?.let { openAiSystemPrompt = it.asString }
            obj.get("openai_user_prompt")?.takeIf { !it.isJsonNull }?.let { openAiUserPrompt = it.asString }
            obj.get("learning_mode")?.takeIf { !it.isJsonNull }?.let { learningMode = it.asString }
            obj.get("highlight_color")?.takeIf { !it.isJsonNull }?.let { highlightColor = it.asString }
            obj.get("translation_color")?.takeIf { !it.isJsonNull }?.let { translationColor = it.asString }
            obj.get("subtitle_bg_color")?.takeIf { !it.isJsonNull }?.let { subtitleBgColor = it.asString }
            obj.get("subtitle_bg_opacity")?.takeIf { !it.isJsonNull }?.let { subtitleBgOpacity = it.asInt.coerceIn(0, 100) }
            obj.get("inline_gloss_enabled")?.takeIf { !it.isJsonNull }?.let { inlineGlossEnabled = it.asBoolean }
            obj.get("tap_lookup_enabled")?.takeIf { !it.isJsonNull }?.let { tapLookupEnabled = it.asBoolean }
            obj.get("auto_pause_on_lookup")?.takeIf { !it.isJsonNull }?.let { autoPauseOnLookup = it.asBoolean }
            obj.get("show_floating_lr_bar")?.takeIf { !it.isJsonNull }?.let { showFloatingLrBar = it.asBoolean }
            obj.get("include_mastered_highlights")?.takeIf { !it.isJsonNull }?.let { includeMasteredHighlights = it.asBoolean }
            obj.get("word_stats_recording_enabled")?.takeIf { !it.isJsonNull }?.let { wordStatsRecordingEnabled = it.asBoolean }
            configUpdatedAt = if (forceOverwrite || remoteUpdatedAt <= 0L) {
                maxOf(remoteUpdatedAt, System.currentTimeMillis())
            } else {
                remoteUpdatedAt
            }
        } finally {
            suppressSyncPush = false
        }
        if (!isHostProcess) {
            runCatching {
                context.contentResolver.notifyChange(PolyglotBridge.CONFIG_URI, null)
            }
        }
        return true
    }

    fun syncWithProvider(): Boolean {
        if (!isHostProcess) return false
        val reply = runCatching {
            context.contentResolver.call(
                PolyglotBridge.BASE_URI,
                PolyglotBridge.METHOD_GET_STATE,
                null,
                Bundle().apply {
                    putBoolean(PolyglotBridge.KEY_HOST_CONNECTED, true)
                    putBoolean(PolyglotBridge.KEY_CONFIG_ONLY, true)
                },
            )
        }.getOrNull() ?: return false

        val remoteUpdated = reply.getLong(PolyglotBridge.KEY_CONFIG_UPDATED_AT, 0L)
        val remoteJson = reply.getString(PolyglotBridge.KEY_CONFIG_JSON).orEmpty()

        return if (remoteUpdated > configUpdatedAt && remoteJson.isNotBlank()) {
            applySharedJson(remoteJson, remoteUpdated)
        } else if (configUpdatedAt > remoteUpdated) {
            runCatching {
                context.contentResolver.call(
                    PolyglotBridge.BASE_URI,
                    PolyglotBridge.METHOD_PUT_CONFIG,
                    null,
                    Bundle().apply {
                        putString(PolyglotBridge.KEY_CONFIG_JSON, exportSharedJson())
                        putLong(PolyglotBridge.KEY_CONFIG_UPDATED_AT, configUpdatedAt)
                    },
                )
            }
            false
        } else {
            false
        }
    }

    fun highlightColorInt(): Int =
        when (highlightColor) {
            COLOR_CYAN -> 0xFF38BDF8.toInt()
            COLOR_GREEN -> 0xFF4ADE80.toInt()
            COLOR_CORAL -> 0xFFFB923C.toInt()
            COLOR_VIOLET -> 0xFFC084FC.toInt()
            COLOR_ROSE -> 0xFFFB7185.toInt()
            else -> 0xFFFFD54F.toInt()
        }

    fun translationColorInt(): Int =
        when (translationColor) {
            TRANS_COLOR_WHITE -> 0xFFF4F4F6.toInt()
            TRANS_COLOR_ICE -> 0xFFBAE6FD.toInt()
            TRANS_COLOR_CREAM -> 0xFFFDE68A.toInt()
            TRANS_COLOR_MINT -> 0xFFA7F3D0.toInt()
            TRANS_COLOR_LAVENDER -> 0xFFDDD6FE.toInt()
            TRANS_COLOR_ROSE -> 0xFFFECDD3.toInt()
            else -> when (highlightColor) {
                COLOR_CYAN, COLOR_GREEN -> 0xFFFDE68A.toInt()
                else -> 0xFFBAE6FD.toInt()
            }
        }

    fun hasCustomSubtitleBg(): Boolean = subtitleBgColor != BG_DEFAULT

    /**
     * Returns the custom ARGB background color for subtitle lines, or `null` when set to follow YouTube default.
     */
    fun subtitleBgArgb(): Int? {
        val baseRgb = when (subtitleBgColor) {
            BG_DEFAULT -> return null
            BG_NONE -> return 0x00000000
            BG_CHARCOAL -> 0x18181F
            BG_NAVY -> 0x0F172A
            BG_WARM -> 0x1C1612
            else -> 0x000000
        }
        val alpha = (subtitleBgOpacity.coerceIn(0, 100) * 255 + 50) / 100
        return (alpha shl 24) or baseRgb
    }

    companion object {
        private const val KEY_UPDATED_AT = "config_updated_at"

        const val PROVIDER_GOOGLE = "google"
        const val PROVIDER_MICROSOFT = "microsoft"
        const val PROVIDER_OPENAI = "openai"

        const val SUBTITLE_ORIGINAL_FIRST = "original_first"
        const val SUBTITLE_TRANSLATION_FIRST = "translation_first"
        const val SUBTITLE_TRANSLATION_ONLY = "translation_only"

        const val LEARNING_BILINGUAL_HIGHLIGHT = "bilingual_highlight"
        const val LEARNING_SEMI_IMMERSIVE = "semi_immersive"
        const val LEARNING_MASKED_TRANSLATION = "masked_translation"
        const val LEARNING_CLASSIC_TRANSLATE = "classic_translate"

        const val COLOR_GOLD = "gold"
        const val COLOR_CYAN = "cyan"
        const val COLOR_GREEN = "green"
        const val COLOR_CORAL = "coral"
        const val COLOR_VIOLET = "violet"
        const val COLOR_ROSE = "rose"

        const val TRANS_COLOR_AUTO = "auto"
        const val TRANS_COLOR_WHITE = "white"
        const val TRANS_COLOR_ICE = "ice"
        const val TRANS_COLOR_CREAM = "cream"
        const val TRANS_COLOR_MINT = "mint"
        const val TRANS_COLOR_LAVENDER = "lavender"
        const val TRANS_COLOR_ROSE = "rose"

        const val BG_DEFAULT = "default"
        const val BG_BLACK = "black"
        const val BG_CHARCOAL = "charcoal"
        const val BG_NAVY = "navy"
        const val BG_WARM = "warm"
        const val BG_NONE = "none"

        const val SYNC_GDRIVE_OAUTH = "gdrive_oauth"
        const val SYNC_GDRIVE_SAF = "gdrive_saf"
        const val SYNC_WEBDAV = "webdav"
        const val SYNC_GIST = "gist"

        const val GOOGLE_AUTH_GMS = "gms"
        const val GOOGLE_AUTH_BROWSER = "browser"
    }
}
