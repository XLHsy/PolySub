package icu.nullptr.polyglot.core.bridge

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import icu.nullptr.polyglot.BuildConfig
import icu.nullptr.polyglot.core.PolyglotBridge
import icu.nullptr.polyglot.core.PolyglotRuntime
import java.io.FileOutputStream

class PolyglotProvider : ContentProvider() {
    override fun onCreate(): Boolean {
        val ctx = context ?: return false
        PolyglotRuntime.initForApp(ctx)
        return true
    }

    private fun enforceCallerAllowed() {
        val callingUid = Binder.getCallingUid()
        if (callingUid == Process.myUid() || callingUid == 0 || (BuildConfig.DEBUG && callingUid == Process.SHELL_UID)) {
            return
        }
        val ctx = context ?: throw SecurityException("Provider context unavailable")
        val pkgs = ctx.packageManager.getPackagesForUid(callingUid).orEmpty()
        val allowed = pkgs.any { pkg ->
            pkg == PolyglotBridge.MODULE_PACKAGE || pkg == PolyglotBridge.YOUTUBE_PACKAGE
        }
        if (!allowed) {
            throw SecurityException("Unauthorized caller UID $callingUid (${pkgs.joinToString()})")
        }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        enforceCallerAllowed()
        val ctx = context ?: return Bundle.EMPTY
        PolyglotRuntime.initForApp(ctx)

        if (extras?.getBoolean(PolyglotBridge.KEY_HOST_CONNECTED, false) == true) {
            PolyglotRuntime.config.lastHostSeenMs = System.currentTimeMillis()
        }

        return when (method) {
            PolyglotBridge.METHOD_GET_STATE -> {
                val configOnly = extras?.getBoolean(PolyglotBridge.KEY_CONFIG_ONLY, false) == true
                val clientVocabVersion = extras?.getLong(PolyglotBridge.KEY_CLIENT_VOCAB_VERSION, -1L) ?: -1L
                val currentVocabVersion = PolyglotRuntime.vocab.version()
                Bundle().apply {
                    putString(PolyglotBridge.KEY_CONFIG_JSON, PolyglotRuntime.config.exportSharedJson())
                    putLong(PolyglotBridge.KEY_CONFIG_UPDATED_AT, PolyglotRuntime.config.configUpdatedAt)
                    putLong(PolyglotBridge.KEY_VOCAB_VERSION, currentVocabVersion)
                    if (!configOnly && clientVocabVersion != currentVocabVersion) {
                        val vocabJson = PolyglotRuntime.vocab.exportJson(includeDeleted = true)
                        // Use inline Bundle string when <= 256 KB; stream via openFile(VOCAB_URI) when larger!
                        if (vocabJson.length <= MAX_INLINE_VOCAB_CHARS) {
                            putString(PolyglotBridge.KEY_VOCAB_JSON, vocabJson)
                        } else {
                            putBoolean(PolyglotBridge.KEY_VOCAB_USE_STREAM, true)
                        }
                    }
                }
            }

            PolyglotBridge.METHOD_PUT_CONFIG -> {
                val json = extras?.getString(PolyglotBridge.KEY_CONFIG_JSON).orEmpty()
                val updatedAt = extras?.getLong(PolyglotBridge.KEY_CONFIG_UPDATED_AT, 0L) ?: 0L
                val applied = PolyglotRuntime.config.applySharedJson(json, updatedAt)
                if (applied) {
                    PolyglotRuntime.notifyListeners()
                }
                Bundle().apply { putBoolean("applied", applied) }
            }

            PolyglotBridge.METHOD_MERGE_VOCAB -> {
                val json = extras?.getString(PolyglotBridge.KEY_VOCAB_JSON).orEmpty()
                val incoming = PolyglotRuntime.vocab.parseEntriesJson(json)
                val stats = PolyglotRuntime.vocab.mergeEntries(incoming, notifyBridge = true)
                Bundle().apply {
                    putInt("added", stats.added)
                    putInt("updated", stats.updated)
                    putLong(PolyglotBridge.KEY_VOCAB_VERSION, PolyglotRuntime.vocab.version())
                }
            }

            PolyglotBridge.METHOD_RECORD_ENCOUNTERS -> {
                val encoded = extras?.getStringArray(PolyglotBridge.KEY_WORDS_ARRAY).orEmpty()
                val map = HashMap<String, Int>()
                for (line in encoded) {
                    val idx = line.lastIndexOf('\t')
                    if (idx <= 0) continue
                    val word = line.substring(0, idx)
                    val delta = line.substring(idx + 1).toIntOrNull() ?: continue
                    map[word] = delta
                }
                PolyglotRuntime.vocab.incrementLocalEncountersOnly(map)
                Bundle().apply {
                    putLong(PolyglotBridge.KEY_VOCAB_VERSION, PolyglotRuntime.vocab.version())
                }
            }

            PolyglotBridge.METHOD_RECORD_WORD_STATS -> {
                val encoded = extras?.getStringArray(PolyglotBridge.KEY_WORD_COUNTS_ARRAY).orEmpty()
                val title = extras?.getString(PolyglotBridge.KEY_VIDEO_TITLE).orEmpty()
                val tokens = extras?.getLong(PolyglotBridge.KEY_TOTAL_TOKENS, 0L) ?: 0L
                val map = HashMap<String, Int>(encoded.size)
                for (line in encoded) {
                    val idx = line.lastIndexOf('\t')
                    if (idx <= 0) continue
                    val word = line.substring(0, idx)
                    val delta = line.substring(idx + 1).toIntOrNull() ?: continue
                    if (delta > 0) map[word] = delta
                }
                PolyglotRuntime.wordStats.ingestYoutubeBatch(map, tokens, title)
                Bundle.EMPTY
            }

            else -> Bundle.EMPTY
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        enforceCallerAllowed()
        val ctx = context ?: throw IllegalStateException("Provider context unavailable")
        PolyglotRuntime.initForApp(ctx)

        if (uri.path == "/vocab") {
            val payload = PolyglotRuntime.vocab.exportJson(includeDeleted = true)
            return openPipeHelper(uri, "application/json", null, payload) { output, _, _, _, data ->
                FileOutputStream(output.fileDescriptor).bufferedWriter(Charsets.UTF_8).use { writer ->
                    writer.write(data.orEmpty())
                }
            }
        }
        throw java.io.FileNotFoundException("Unsupported URI: $uri")
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    private companion object {
        const val MAX_INLINE_VOCAB_CHARS = 256 * 1024
    }
}
