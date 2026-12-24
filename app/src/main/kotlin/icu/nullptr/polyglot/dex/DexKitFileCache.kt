package icu.nullptr.polyglot.dex

import java.io.File
import java.util.Properties

class DexKitFileCache(directory: File) {
    private val file = File(directory, "dexkit-cache.properties")
    private val properties = Properties()
    private var dirty = false

    init {
        if (file.exists()) {
            runCatching {
                file.inputStream().use(properties::load)
            }.onFailure {
                properties.clear()
            }
        }
    }

    @Synchronized
    fun getString(key: String, default: String? = null): String? =
        properties.getProperty(STRING_PREFIX + key, default)

    @Synchronized
    fun putString(key: String, value: String) {
        val propKey = STRING_PREFIX + key
        if (properties.getProperty(propKey) == value) return
        properties.setProperty(propKey, value)
        dirty = true
    }

    @Synchronized
    fun getStringList(key: String, default: List<String>? = null): List<String>? {
        val propertyKey = LIST_PREFIX + key
        if (!properties.containsKey(propertyKey)) return default
        val raw = properties.getProperty(propertyKey, "")
        if (raw.isEmpty()) return emptyList()
        return raw.split(LIST_SEPARATOR)
    }

    @Synchronized
    fun putStringList(key: String, value: List<String>) {
        val propKey = LIST_PREFIX + key
        val encoded = value.joinToString(LIST_SEPARATOR)
        if (properties.getProperty(propKey) == encoded) return
        properties.setProperty(propKey, encoded)
        dirty = true
    }

    @Synchronized
    fun remove(key: String) {
        val removedStr = properties.remove(STRING_PREFIX + key) != null
        val removedList = properties.remove(LIST_PREFIX + key) != null
        if (removedStr || removedList) {
            dirty = true
        }
    }

    @Synchronized
    fun clearAll() {
        if (properties.isEmpty) return
        properties.clear()
        dirty = true
    }

    @Synchronized
    fun flushIfDirty() {
        if (!dirty) return
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.outputStream().use {
                properties.store(it, "PolySub DexKit cache")
            }
            if (!tmp.renameTo(file)) {
                file.outputStream().use {
                    properties.store(it, "PolySub DexKit cache")
                }
                tmp.delete()
            }
            dirty = false
        }
    }

    private companion object {
        const val STRING_PREFIX = "s."
        const val LIST_PREFIX = "l."
        const val LIST_SEPARATOR = "\u001f"
    }
}
