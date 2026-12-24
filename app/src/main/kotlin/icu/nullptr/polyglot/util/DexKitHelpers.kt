package icu.nullptr.polyglot.util

import icu.nullptr.polyglot.dex.DexKitFileCache
import icu.nullptr.polyglot.module
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.result.MethodData
import org.luckypray.dexkit.wrap.DexMethod
import java.io.Closeable
import java.io.File
import java.lang.reflect.Constructor
import java.lang.reflect.Executable
import java.lang.reflect.Method
import java.lang.reflect.Modifier

object DexKitRuntime {
    private var libraryLoaded = false

    @Synchronized
    fun loadLibrary() {
        if (libraryLoaded) return

        System.loadLibrary("dexkit")
        libraryLoaded = true
    }

    fun <T> use(apkPath: String, block: (DexKitBridge) -> T): T {
        loadLibrary()
        return DexKitBridge.create(apkPath).use(block)
    }
}

data class ResolvedHookMethod(
    val method: Method,
    val callerDescriptors: List<String> = emptyList(),
) {
    fun deoptimizeCallers(tag: String): Int {
        var count = 0
        for (desc in callerDescriptors) {
            val dexMethod = runCatching { DexMethod.deserialize(desc) }.getOrNull() ?: continue
            val executable: Executable = runCatching {
                if (dexMethod.isConstructor) {
                    dexMethod.getConstructorInstance(module.hostClassLoader)
                } else {
                    dexMethod.getMethodInstance(module.hostClassLoader)
                }.apply { isAccessible = true }
            }.getOrNull() ?: continue
            if (deoptimize(executable)) {
                count++
                logD(
                    tag,
                    "Deoptimized caller ${dexMethod.declaredClassName}#${dexMethod.name} " +
                        "for ${method.declaringClass.name}#${method.name}",
                )
            }
        }
        return count
    }
}

class DexKitSession(
    private val apkPath: String,
    cacheTag: String,
    cacheDir: File,
) : Closeable {
    private val cache = DexKitFileCache(cacheDir)

    @Volatile
    private var bridge: DexKitBridge? = null
    private var cacheHits = 0
    private var cacheMisses = 0

    init {
        val storedTag = cache.getString(KEY_CACHE_TAG)
        if (storedTag != cacheTag) {
            cache.clearAll()
            cache.putString(KEY_CACHE_TAG, cacheTag)
        }
    }

    private fun ensureBridge(): DexKitBridge {
        bridge?.let { return it }
        synchronized(this) {
            bridge?.let { return it }
            DexKitRuntime.loadLibrary()
            return DexKitBridge.create(apkPath).also { bridge = it }
        }
    }

    fun resolveMethod(
        key: String,
        includeCallers: Boolean = true,
        finder: (DexKitBridge) -> MethodData?,
    ): ResolvedHookMethod? {
        val cachedDesc = cache.getString(key)
        if (!cachedDesc.isNullOrBlank()) {
            val resolved = resolveMethodDescriptor(cachedDesc)
            if (resolved != null) {
                cacheHits++
                val callers = if (includeCallers) {
                    cache.getStringList("$key.callers").orEmpty()
                } else {
                    emptyList()
                }
                return ResolvedHookMethod(method = resolved, callerDescriptors = callers)
            }
            cache.remove(key)
            cache.remove("$key.callers")
        }

        cacheMisses++
        val found = finder(ensureBridge()) ?: return null
        val method = runCatching { found.toMethod() }.getOrNull() ?: return null
        val callers = if (includeCallers) found.collectDeoptCallerDescriptors() else emptyList()
        cache.putString(key, found.toDexMethod().serialize())
        if (includeCallers) {
            cache.putStringList("$key.callers", callers)
        }
        return ResolvedHookMethod(method = method, callerDescriptors = callers)
    }

    fun resolveMethods(
        key: String,
        includeCallers: Boolean = true,
        filter: (Method) -> Boolean = { true },
        finder: (DexKitBridge) -> List<MethodData>,
    ): List<ResolvedHookMethod> {
        val cachedDescs = cache.getStringList(key)
        if (!cachedDescs.isNullOrEmpty()) {
            val resolvedList = ArrayList<ResolvedHookMethod>(cachedDescs.size)
            var allValid = true
            cachedDescs.forEachIndexed { idx, desc ->
                val method = resolveMethodDescriptor(desc)
                if (method == null || !filter(method)) {
                    allValid = false
                    return@forEachIndexed
                }
                val callers = if (includeCallers) {
                    cache.getStringList("$key.$idx.callers").orEmpty()
                } else {
                    emptyList()
                }
                resolvedList += ResolvedHookMethod(method = method, callerDescriptors = callers)
            }
            if (allValid && resolvedList.isNotEmpty()) {
                cacheHits++
                return resolvedList
            }
            cache.remove(key)
        }

        cacheMisses++
        val candidates = finder(ensureBridge())
            .mapNotNull { md -> runCatching { md to md.toMethod() }.getOrNull() }
            .filter { (_, method) -> filter(method) }
            .distinctBy { (_, method) -> method.stableSignature() }

        if (candidates.isEmpty()) return emptyList()

        val descs = ArrayList<String>(candidates.size)
        val results = ArrayList<ResolvedHookMethod>(candidates.size)
        candidates.forEachIndexed { idx, (md, method) ->
            val callers = if (includeCallers) md.collectDeoptCallerDescriptors() else emptyList()
            descs += md.toDexMethod().serialize()
            if (includeCallers) {
                cache.putStringList("$key.$idx.callers", callers)
            }
            results += ResolvedHookMethod(method = method, callerDescriptors = callers)
        }
        cache.putStringList(key, descs)
        return results
    }

    fun statsSummary(): String =
        "$cacheHits cached, $cacheMisses scanned, bridgeOpened=${bridge != null}"

    override fun close() {
        cache.flushIfDirty()
        runCatching { bridge?.close() }
        bridge = null
    }

    private fun resolveMethodDescriptor(desc: String): Method? =
        runCatching {
            DexMethod.deserialize(desc)
                .getMethodInstance(module.hostClassLoader)
                .apply { isAccessible = true }
        }.getOrNull()

    private fun Method.stableSignature(): String =
        "${declaringClass.name}#$name#${parameterTypes.joinToString { it.name }}"

    private companion object {
        const val KEY_CACHE_TAG = "__cache_tag__"
    }
}

fun MethodData.toMethod(): Method =
    getMethodInstance(module.hostClassLoader).apply { isAccessible = true }

fun MethodData.toConstructor(): Constructor<*> =
    getConstructorInstance(module.hostClassLoader).apply { isAccessible = true }

fun MethodData.toExecutable(): Executable =
    if (isConstructor) toConstructor() else toMethod()

fun MethodData.collectDeoptCallerDescriptors(): List<String> =
    callers
        .distinctBy { it.descriptor }
        .filter { caller ->
            !caller.isStaticInitializer &&
                !Modifier.isAbstract(caller.modifiers) &&
                !Modifier.isNative(caller.modifiers)
        }
        .map { it.toDexMethod().serialize() }

fun MethodData.deoptimizeCallers(tag: String): Int {
    var count = 0
    for (caller in callers.distinctBy { it.descriptor }) {
        if (caller.isStaticInitializer) continue
        if (Modifier.isAbstract(caller.modifiers) || Modifier.isNative(caller.modifiers)) continue
        val executable = runCatching { caller.toExecutable() }.getOrNull() ?: continue
        if (deoptimize(executable)) {
            count++
            logD(tag, "Deoptimized caller ${caller.declaredClassName}#${caller.name} for ${declaredClassName}#$name")
        }
    }
    return count
}
