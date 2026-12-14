package icu.nullptr.polyglot.core.bridge

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import icu.nullptr.polyglot.core.PolyglotBridge
import icu.nullptr.polyglot.core.PolyglotRuntime

class PolyglotProvider : ContentProvider() {
    override fun onCreate(): Boolean {
        val ctx = context ?: return false
        PolyglotRuntime.initForApp(ctx)
        return true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = context ?: return Bundle.EMPTY
        PolyglotRuntime.initForApp(ctx)

        if (extras?.getBoolean(PolyglotBridge.KEY_HOST_CONNECTED, false) == true) {
            PolyglotRuntime.config.lastHostSeenMs = System.currentTimeMillis()
        }

        return when (method) {
            PolyglotBridge.METHOD_GET_STATE -> {
                val clientVocabVersion = extras?.getLong(PolyglotBridge.KEY_CLIENT_VOCAB_VERSION, -1L) ?: -1L
                val currentVocabVersion = PolyglotRuntime.vocab.version()
                Bundle().apply {
                    putString(PolyglotBridge.KEY_CONFIG_JSON, PolyglotRuntime.config.exportSharedJson())
                    putLong(PolyglotBridge.KEY_CONFIG_UPDATED_AT, PolyglotRuntime.config.configUpdatedAt)
                    putLong(PolyglotBridge.KEY_VOCAB_VERSION, currentVocabVersion)
                    if (clientVocabVersion != currentVocabVersion) {
                        putString(PolyglotBridge.KEY_VOCAB_JSON, PolyglotRuntime.vocab.exportJson(includeDeleted = true))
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

            else -> Bundle.EMPTY
        }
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
}
