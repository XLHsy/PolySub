package icu.nullptr.polyglot.core

import android.content.Context

class FileManager(context: Context) {
    val rootDir = context.filesDir.resolve("polyglotyt")

    val configDir = rootDir.resolve("config")
    val dexKitDir = rootDir.resolve("dexkit")
    val vocabDir = rootDir.resolve("vocab")

    init {
        configDir.mkdirs()
        dexKitDir.mkdirs()
        vocabDir.mkdirs()
    }
}
