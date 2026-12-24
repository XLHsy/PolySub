package icu.nullptr.polyglot.youtube

import icu.nullptr.polyglot.util.DexKitSession

interface BaseHook {
    val name: String
    val totalHooks: Int

    fun install(dexkit: DexKitSession): Int
}
