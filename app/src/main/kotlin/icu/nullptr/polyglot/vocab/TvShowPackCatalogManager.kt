package icu.nullptr.polyglot.vocab

import android.os.Handler
import android.os.Looper
import com.google.gson.JsonParser
import icu.nullptr.polyglot.core.PolyglotRuntime
import icu.nullptr.polyglot.util.logW
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Manages popular English TV show word-frequency subscription packs.
 *
 * Supports fetching live remote JSON catalogs (defaulting to jsDelivr / GitHub Raw feeds or any
 * user-configured subscription URL) while seamlessly merging/falling back to the bundled real-script
 * mirror (`assets/tv_packs_builtin.json`) for instant offline & pre-release reliability.
 */
object TvShowPackCatalogManager {
    data class CatalogEntry(
        val id: String,
        val title: String,
        val subtitle: String,
        val difficulty: String,
        val episodeCount: Int,
        val totalTokens: Long,
        val uniqueWordCount: Int,
        val ieltsWordCount: Int,
        val topPreview: List<String>,
        val packUrl: String,
        val sourceBaseUrl: String = "",
        val fromOnline: Boolean = false,
    )

    data class ShowPackPayload(
        val id: String,
        val title: String,
        val subtitle: String,
        val difficulty: String,
        val episodeCount: Int,
        val totalTokens: Long,
        val uniqueWordCount: Int,
        val ieltsWordCount: Int,
        val topPreview: List<String>,
        val wordCounts: Map<String, Int>,
    )

    data class CatalogLoadResult(
        val entries: List<CatalogEntry>,
        val syncedOnline: Boolean,
        val statusText: String,
    )

    const val DEFAULT_CATALOG_URL =
        "https://cdn.jsdelivr.net/gh/XLHsy/PolySub@feat/language-reactor-v1/tv_packs/catalog.json"
    private val FALLBACK_CATALOG_URLS = listOf(
        "https://raw.githubusercontent.com/XLHsy/PolySub/feat/language-reactor-v1/tv_packs/catalog.json",
        "https://cdn.jsdelivr.net/gh/XLHsy/PolySub@main/tv_packs/catalog.json",
        "https://raw.githubusercontent.com/XLHsy/PolySub/main/tv_packs/catalog.json",
        "https://cdn.jsdelivr.net/gh/XLHsy/PolySub@master/tv_packs/catalog.json",
    )
    private const val BUILTIN_ASSET_NAME = "tv_packs_builtin.json"
    private const val TAG = "TvShowPackCatalog"

    private val executor by lazy {
        Executors.newCachedThreadPool { r ->
            Thread(r, "PolySub-TvPacks").apply { isDaemon = true }
        }
    }
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    @Volatile
    private var cachedBuiltinPacks: Map<String, ShowPackPayload>? = null

    fun subscriptionIdFor(showId: String): String = "sub:$showId"

    fun loadBuiltinPacks(): Map<String, ShowPackPayload> {
        cachedBuiltinPacks?.let { return it }
        if (!PolyglotRuntime.isReady()) return emptyMap()
        synchronized(this) {
            cachedBuiltinPacks?.let { return it }
            val loaded = runCatching {
                PolyglotRuntime.res.assets.open(BUILTIN_ASSET_NAME).bufferedReader(Charsets.UTF_8).use { reader ->
                    parseBundleJson(reader.readText())
                }
            }.onFailure { e ->
                logW(TAG, "Failed to load built-in TV show packs asset: $BUILTIN_ASSET_NAME", e)
            }.getOrDefault(emptyMap())
            if (loaded.isNotEmpty()) {
                cachedBuiltinPacks = loaded
            }
            return loaded
        }
    }

    private fun builtinEntriesMap(): LinkedHashMap<String, CatalogEntry> {
        val builtin = loadBuiltinPacks()
        val merged = LinkedHashMap<String, CatalogEntry>(builtin.size)
        for (pack in builtin.values) {
            merged[pack.id] = CatalogEntry(
                id = pack.id,
                title = pack.title,
                subtitle = pack.subtitle,
                difficulty = pack.difficulty,
                episodeCount = pack.episodeCount,
                totalTokens = pack.totalTokens,
                uniqueWordCount = pack.uniqueWordCount,
                ieltsWordCount = pack.ieltsWordCount,
                topPreview = pack.topPreview,
                packUrl = "",
                fromOnline = false,
            )
        }
        return merged
    }

    /**
     * Loads the bundled 34-show catalog from local assets (~15ms) so UI renders immediately
     * without waiting for GitHub / jsDelivr network round-trips.
     */
    fun loadBuiltinCatalogAsync(onLoaded: (List<CatalogEntry>) -> Unit) {
        val alreadyCached = cachedBuiltinPacks
        if (alreadyCached != null) {
            val entries = alreadyCached.values.map { pack ->
                CatalogEntry(
                    id = pack.id,
                    title = pack.title,
                    subtitle = pack.subtitle,
                    difficulty = pack.difficulty,
                    episodeCount = pack.episodeCount,
                    totalTokens = pack.totalTokens,
                    uniqueWordCount = pack.uniqueWordCount,
                    ieltsWordCount = pack.ieltsWordCount,
                    topPreview = pack.topPreview,
                    packUrl = "",
                    fromOnline = false,
                )
            }
            onLoaded(entries)
            return
        }
        executor.execute {
            val list = builtinEntriesMap().values.toList()
            mainHandler.post { onLoaded(list) }
        }
    }

    fun loadCatalogAsync(
        customCatalogUrl: String = "",
        onLoaded: (CatalogLoadResult) -> Unit,
    ) {
        executor.execute {
            val merged = builtinEntriesMap()

            val candidateUrls = buildList {
                val custom = customCatalogUrl.trim()
                if (custom.startsWith("http://") || custom.startsWith("https://")) {
                    add(custom)
                } else {
                    add(DEFAULT_CATALOG_URL)
                    addAll(FALLBACK_CATALOG_URLS)
                }
            }

            var syncedOnline = false
            var onlineCount = 0
            for (url in candidateUrls) {
                val remoteText = fetchTextOrNull(url, connectTimeoutMs = 3_200, readTimeoutMs = 4_800)
                if (!remoteText.isNullOrBlank()) {
                    val remoteEntries = parseCatalogJson(remoteText, sourceUrl = url)
                    if (remoteEntries.isNotEmpty()) {
                        for (e in remoteEntries) {
                            merged[e.id] = e
                        }
                        syncedOnline = true
                        onlineCount = remoteEntries.size
                        break
                    }
                }
            }

            val status = when {
                syncedOnline -> "已同步在线订阅目录（共 ${merged.size} 部剧集，其中在线 $onlineCount 部）"
                merged.isNotEmpty() -> "已就绪 ${merged.size} 部经典英美剧真实台词词频包（支持离线秒开与自定义在线源）"
                else -> "暂未获取到剧集词频包，请检查网络或配置订阅地址"
            }

            val result = CatalogLoadResult(
                entries = merged.values.toList(),
                syncedOnline = syncedOnline,
                statusText = status,
            )
            mainHandler.post { onLoaded(result) }
        }
    }

    fun subscribePackAsync(
        entry: CatalogEntry,
        onComplete: (Result<WordStatsRepository.TvShowCorpus>) -> Unit,
    ) {
        executor.execute {
            val res = runCatching {
                val localPack = loadBuiltinPacks()[entry.id]
                var payload: ShowPackPayload? = null
                if (entry.fromOnline && entry.packUrl.isNotBlank()) {
                    val resolvedUrl = resolveRelativeUrl(entry.sourceBaseUrl, entry.packUrl)
                    // Use shorter timeout when a local mirror already exists so GFW / slow networks never stall subscription
                    val connTimeout = if (localPack != null) 2_800 else 7_000
                    val readTimeout = if (localPack != null) 4_500 else 15_000
                    val remoteJson = fetchTextOrNull(resolvedUrl, connectTimeoutMs = connTimeout, readTimeoutMs = readTimeout)
                    if (!remoteJson.isNullOrBlank()) {
                        payload = parseSinglePackJson(remoteJson, fallbackEntry = entry)
                    }
                }
                if (payload == null) {
                    payload = localPack
                }
                val finalPack = payload ?: throw IllegalStateException("无法下载该剧集词频包，请稍后重试")
                require(finalPack.wordCounts.isNotEmpty()) { "剧集词频包内容为空" }

                PolyglotRuntime.wordStats.addOrUpdateSubscribedPack(
                    packId = subscriptionIdFor(finalPack.id),
                    title = finalPack.title,
                    episodeCount = finalPack.episodeCount,
                    totalTokens = finalPack.totalTokens,
                    uniqueWordCount = finalPack.uniqueWordCount,
                    wordCounts = finalPack.wordCounts,
                )
            }
            mainHandler.post { onComplete(res) }
        }
    }

    internal fun parseCatalogJson(jsonText: String, sourceUrl: String): List<CatalogEntry> =
        runCatching {
            val root = JsonParser.parseString(jsonText).asJsonObject
            val arr = root.getAsJsonArray("shows") ?: return emptyList()
            val out = ArrayList<CatalogEntry>(arr.size())
            for (elem in arr) {
                if (!elem.isJsonObject) continue
                val obj = elem.asJsonObject
                val id = obj.get("id")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                val title = obj.get("title")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                if (id.isEmpty() || title.isEmpty()) continue
                val preview = obj.getAsJsonArray("topPreview")
                    ?.mapNotNull { if (it.isJsonPrimitive) it.asString.trim() else null }
                    ?.filter { it.isNotEmpty() }
                    .orEmpty()
                out += CatalogEntry(
                    id = id,
                    title = title,
                    subtitle = obj.get("subtitle")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty(),
                    difficulty = obj.get("difficulty")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty(),
                    episodeCount = obj.get("episodeCount")?.takeIf { it.isJsonPrimitive }?.asInt ?: 1,
                    totalTokens = obj.get("totalTokens")?.takeIf { it.isJsonPrimitive }?.asLong ?: 0L,
                    uniqueWordCount = obj.get("uniqueWordCount")?.takeIf { it.isJsonPrimitive }?.asInt ?: 0,
                    ieltsWordCount = obj.get("ieltsWordCount")?.takeIf { it.isJsonPrimitive }?.asInt ?: 0,
                    topPreview = preview,
                    packUrl = obj.get("packUrl")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty(),
                    sourceBaseUrl = sourceUrl,
                    fromOnline = true,
                )
            }
            out
        }.getOrDefault(emptyList())

    internal fun parseBundleJson(jsonText: String): Map<String, ShowPackPayload> =
        runCatching {
            val root = JsonParser.parseString(jsonText).asJsonObject
            val arr = root.getAsJsonArray("shows") ?: return emptyMap()
            val map = LinkedHashMap<String, ShowPackPayload>(arr.size())
            for (elem in arr) {
                if (!elem.isJsonObject) continue
                parsePackObject(elem.asJsonObject, fallbackEntry = null)?.let { pack ->
                    map[pack.id] = pack
                }
            }
            map
        }.getOrDefault(emptyMap())

    internal fun parseSinglePackJson(jsonText: String, fallbackEntry: CatalogEntry?): ShowPackPayload? =
        runCatching {
            val obj = JsonParser.parseString(jsonText).asJsonObject
            parsePackObject(obj, fallbackEntry)
        }.getOrNull()

    private fun parsePackObject(
        obj: com.google.gson.JsonObject,
        fallbackEntry: CatalogEntry?,
    ): ShowPackPayload? {
        val id = obj.get("id")?.takeIf { !it.isJsonNull }?.asString?.trim()
            ?.takeIf { it.isNotEmpty() } ?: fallbackEntry?.id ?: return null
        val title = obj.get("title")?.takeIf { !it.isJsonNull }?.asString?.trim()
            ?.takeIf { it.isNotEmpty() } ?: fallbackEntry?.title ?: return null
        val countsObj = obj.getAsJsonObject("wordCounts") ?: return null
        val wordCounts = LinkedHashMap<String, Int>(countsObj.size())
        for ((k, v) in countsObj.entrySet()) {
            val c = runCatching { v.asInt }.getOrDefault(0)
            if (k.isNotBlank() && c > 0) {
                wordCounts[k] = c
            }
        }
        if (wordCounts.isEmpty()) return null
        val preview = obj.getAsJsonArray("topPreview")
            ?.mapNotNull { if (it.isJsonPrimitive) it.asString.trim() else null }
            ?.filter { it.isNotEmpty() }
            ?: fallbackEntry?.topPreview.orEmpty()
        return ShowPackPayload(
            id = id,
            title = title,
            subtitle = obj.get("subtitle")?.takeIf { !it.isJsonNull }?.asString?.trim()
                ?: fallbackEntry?.subtitle.orEmpty(),
            difficulty = obj.get("difficulty")?.takeIf { !it.isJsonNull }?.asString?.trim()
                ?: fallbackEntry?.difficulty.orEmpty(),
            episodeCount = obj.get("episodeCount")?.takeIf { it.isJsonPrimitive }?.asInt
                ?: fallbackEntry?.episodeCount ?: 1,
            totalTokens = obj.get("totalTokens")?.takeIf { it.isJsonPrimitive }?.asLong
                ?: fallbackEntry?.totalTokens ?: wordCounts.values.sum().toLong(),
            uniqueWordCount = obj.get("uniqueWordCount")?.takeIf { it.isJsonPrimitive }?.asInt
                ?: fallbackEntry?.uniqueWordCount ?: wordCounts.size,
            ieltsWordCount = obj.get("ieltsWordCount")?.takeIf { it.isJsonPrimitive }?.asInt
                ?: fallbackEntry?.ieltsWordCount ?: 0,
            topPreview = preview,
            wordCounts = wordCounts,
        )
    }

    internal fun resolveRelativeUrl(catalogUrl: String, packUrl: String): String {
        if (packUrl.startsWith("http://") || packUrl.startsWith("https://")) return packUrl
        return runCatching {
            URL(URL(catalogUrl), packUrl).toString()
        }.getOrDefault(packUrl)
    }

    private fun fetchTextOrNull(urlStr: String, connectTimeoutMs: Int, readTimeoutMs: Int): String? =
        runCatching {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "PolySub-Android")
            }
            try {
                if (conn.responseCode !in 200..299) return null
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
}
