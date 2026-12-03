package geiler.addons.client.carnival

import com.google.gson.JsonParser
import geiler.addons.client.utility.ModPaths
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

/**
 * Event token shop upgrade costs, from the NEU repository's `constants/carnivalshops.json` (the same data SkyHanni's
 * `CarnivalShopHelper` reads), and the remaining-cost arithmetic. The file is fetched once and cached on disk.
 */
object TokenShopProgress {
    class Upgrade(val name: String, val costs: List<Int>)
    class Shop(val name: String, val upgrades: List<Upgrade>)
    class UpgradeStatus(val name: String, val currentLevel: Int, val maxLevel: Int, val remainingCosts: List<Int>)
    class Progress(val upgrades: List<UpgradeStatus>) {
        val remainingSum: Int get() = upgrades.sumOf { it.remainingCosts.sum() }
    }

    class CacheRead(val shops: List<Shop>, val stale: Boolean, val unreadable: Boolean)

    private const val URL = "https://raw.githubusercontent.com/NotEnoughUpdates/NotEnoughUpdates-REPO/master/constants/carnivalshops.json"
    private const val MAX_BYTES = 262_144
    private const val RETRY_MS = 10 * 60_000L
    private const val MAX_CACHE_AGE_MS = 24L * 3_600_000L

    @Volatile private var shops: List<Shop> = emptyList()
    @Volatile private var fetching = false
    @Volatile private var lastAttempt = 0L
    @Volatile private var lastCacheRead = 0L
    @Volatile private var cacheStale = false

    @JvmStatic
    fun shops(): List<Shop> = shops

    /** Parses `carnivalTokenShops`; shop keys use underscores for spaces ("Fishing_Festival"). */
    @JvmStatic
    fun parse(json: String): List<Shop> {
        val root = try { JsonParser.parseString(json).asJsonObject } catch (_: Exception) { return emptyList() }
        val table = root.getAsJsonObject("carnivalTokenShops") ?: return emptyList()
        return table.entrySet().map { (key, value) ->
            Shop(key.replace('_', ' '), value.asJsonObject.entrySet().map { (_, upgrade) ->
                val obj = upgrade.asJsonObject
                Upgrade(obj.get("name").asString, obj.getAsJsonArray("costs").map { it.asInt })
            })
        }
    }

    @JvmStatic
    fun progress(shop: Shop, purchased: Map<String, Int>?): Progress = Progress(shop.upgrades.map {
        val bought = (purchased?.entries?.firstOrNull { e -> e.key.equals(it.name, true) }?.value ?: 0).coerceIn(0, it.costs.size)
        UpgradeStatus(it.name, bought, it.costs.size, it.costs.drop(bought))
    })

    /** Reads the on-disk cache without throwing; reports whether it is unreadable or older than [maxAgeMs]. */
    @JvmStatic
    fun loadCacheChecked(path: Path, nowMs: Long, maxAgeMs: Long): CacheRead = try {
        if (!Files.isRegularFile(path) || Files.size(path) > MAX_BYTES) {
            CacheRead(emptyList(), stale = false, unreadable = Files.exists(path))
        } else {
            val parsed = parse(Files.readString(path))
            if (parsed.isEmpty()) {
                CacheRead(emptyList(), stale = false, unreadable = true)
            } else {
                val ageMs = nowMs - Files.getLastModifiedTime(path).toMillis()
                CacheRead(parsed, stale = ageMs >= maxAgeMs, unreadable = false)
            }
        }
    } catch (_: Exception) {
        CacheRead(emptyList(), stale = false, unreadable = true)
    }

    /** Loads the cached copy, or fetches it off-thread; retried at most every ten minutes. */
    @JvmStatic
    fun requestShops() {
        if (fetching) return
        val now = System.currentTimeMillis()
        if (shops.isNotEmpty() && !cacheStale) return
        val cache = cachePath()
        if (shops.isEmpty() && cache != null && now - lastCacheRead >= RETRY_MS) {
            lastCacheRead = now
            val read = loadCacheChecked(cache, now, MAX_CACHE_AGE_MS)
            if (read.shops.isNotEmpty()) {
                shops = read.shops
                cacheStale = read.stale
                if (!read.stale) return
            }
        }
        if (now - lastAttempt < RETRY_MS) return
        lastAttempt = now
        fetching = true
        Thread({
            try {
                val text = geiler.addons.client.utility.HttpFetch.getString(URL, Duration.ofSeconds(20), MAX_BYTES)
                if (text != null) {
                    val parsed = parse(text)
                    if (parsed.isNotEmpty()) {
                        shops = parsed
                        cacheStale = false
                        cache?.let { Files.createDirectories(it.parent); Files.writeString(it, text) }
                    }
                }
            } catch (_: Exception) {
                // Retried on a later shop visit.
            } finally {
                fetching = false
            }
        }, "geileraddons-carnival-shops").also { it.isDaemon = true }.start()
    }

    private fun cachePath(): Path? = ModPaths.fileOrNull("carnival-shops.json")
}
