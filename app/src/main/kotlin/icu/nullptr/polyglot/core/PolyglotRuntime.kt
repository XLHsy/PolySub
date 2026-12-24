package icu.nullptr.polyglot.core

import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import icu.nullptr.polyglot.BuildConfig
import icu.nullptr.polyglot.util.logD
import icu.nullptr.polyglot.vocab.VocabRepository
import icu.nullptr.polyglot.vocab.WordStatsRepository
import java.util.concurrent.Executors

object PolyglotBridge {
    const val MODULE_PACKAGE = BuildConfig.APPLICATION_ID
    const val AUTHORITY = "${BuildConfig.APPLICATION_ID}.provider"
    const val YOUTUBE_PACKAGE = "com.google.android.youtube"

    val BASE_URI: Uri = Uri.parse("content://$AUTHORITY")
    val CONFIG_URI: Uri = Uri.parse("content://$AUTHORITY/config")
    val VOCAB_URI: Uri = Uri.parse("content://$AUTHORITY/vocab")

    const val METHOD_GET_STATE = "get_state"
    const val METHOD_PUT_CONFIG = "put_config"
    const val METHOD_MERGE_VOCAB = "merge_vocab"
    const val METHOD_RECORD_ENCOUNTERS = "record_encounters"
    const val METHOD_RECORD_WORD_STATS = "record_word_stats"

    const val KEY_CONFIG_JSON = "config_json"
    const val KEY_CONFIG_UPDATED_AT = "config_updated_at"
    const val KEY_CONFIG_ONLY = "config_only"
    const val KEY_VOCAB_JSON = "vocab_json"
    const val KEY_VOCAB_USE_STREAM = "vocab_use_stream"
    const val KEY_VOCAB_VERSION = "vocab_version"
    const val KEY_CLIENT_VOCAB_VERSION = "client_vocab_version"
    const val KEY_WORDS_ARRAY = "words_array"
    const val KEY_WORD_COUNTS_ARRAY = "word_counts_array"
    const val KEY_VIDEO_TITLE = "video_title"
    const val KEY_TOTAL_TOKENS = "total_tokens"
    const val KEY_HOST_CONNECTED = "host_connected"

    fun grantUriToYouTube(context: Context) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        runCatching {
            context.grantUriPermission(YOUTUBE_PACKAGE, BASE_URI, flags)
            context.grantUriPermission(YOUTUBE_PACKAGE, CONFIG_URI, flags)
            context.grantUriPermission(YOUTUBE_PACKAGE, VOCAB_URI, flags)
        }
    }
}

object PolyglotRuntime {
    private const val TAG = "PolyglotRuntime"
    private const val DEFAULT_YT_VERSION = "21.49.127"

    @Volatile
    private var initialized = false

    lateinit var appContext: Context
        private set
    lateinit var fileManager: FileManager
        private set
    lateinit var config: ConfigManager
        private set
    lateinit var vocab: VocabRepository
        private set
    lateinit var wordStats: WordStatsRepository
        private set
    lateinit var res: Resources
        private set

    var hostVersionName: String = DEFAULT_YT_VERSION
        private set
    var isHostProcess: Boolean = false
        private set

    val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "PolyglotYT-BridgeIO").apply { isDaemon = true }
    }

    private var observerRegistered = false
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    @Synchronized
    fun initForApp(context: Context) {
        val appCtx = context.applicationContext ?: context
        if (initialized && !isHostProcess) {
            PolyglotBridge.grantUriToYouTube(appCtx)
            return
        }
        appContext = appCtx
        isHostProcess = false
        fileManager = FileManager(appCtx)
        res = appCtx.resources
        hostVersionName = resolveInstalledYouTubeVersion(appCtx)
        config = ConfigManager(appCtx, fileManager.configDir, isHostProcess = false)
        vocab = VocabRepository(appCtx, fileManager.vocabDir, isHostProcess = false)
        wordStats = WordStatsRepository(appCtx, fileManager.vocabDir, isHostProcess = false)
        PolyglotBridge.grantUriToYouTube(appCtx)
        initialized = true
    }

    @Synchronized
    fun initForHost(
        context: Context,
        moduleResources: Resources,
        youtubeVersionName: String,
    ) {
        appContext = context
        isHostProcess = true
        fileManager = FileManager(context)
        res = moduleResources
        hostVersionName = youtubeVersionName.ifBlank { DEFAULT_YT_VERSION }
        config = ConfigManager(context, fileManager.configDir, isHostProcess = true)
        vocab = VocabRepository(context, fileManager.vocabDir, isHostProcess = true)
        wordStats = WordStatsRepository(context, fileManager.vocabDir, isHostProcess = true)
        initialized = true

        tryRegisterHostObserver()
        syncHostWithProviderAsync()
    }

    fun isReady(): Boolean = initialized

    fun addStateChangeListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeStateChangeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun notifyListeners() {
        for (listener in listeners) {
            runCatching { listener() }
        }
    }

    fun tryRegisterHostObserver() {
        if (!isHostProcess || observerRegistered) return
        val ok = runCatching {
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean, uri: Uri?) {
                    logD(TAG, "Received live update from PolyglotProvider: $uri")
                    syncHostWithProviderAsync()
                }
            }
            appContext.contentResolver.registerContentObserver(
                PolyglotBridge.BASE_URI,
                true,
                observer,
            )
            true
        }.getOrDefault(false)
        if (ok) {
            observerRegistered = true
            logD(TAG, "Registered ContentObserver on PolyglotProvider")
        }
    }

    fun syncHostWithProviderAsync(onSynced: (() -> Unit)? = null) {
        if (!initialized || !isHostProcess) return
        ioExecutor.execute {
            tryRegisterHostObserver()
            val configChanged = config.syncWithProvider()
            val vocabChanged = vocab.syncWithProvider()
            if (configChanged || vocabChanged) {
                notifyListeners()
            }
            onSynced?.invoke()
        }
    }

    private fun resolveInstalledYouTubeVersion(context: Context): String =
        runCatching {
            context.packageManager
                .getPackageInfo(PolyglotBridge.YOUTUBE_PACKAGE, 0)
                .versionName
                ?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: DEFAULT_YT_VERSION
}
