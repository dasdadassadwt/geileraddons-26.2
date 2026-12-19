package geiler.addons.client.hunting

import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.IOException
import java.io.InputStreamReader
import java.io.Reader
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reads the wanted products (shards, and any the Bazaar order alerts watch) out of Hypixel's bazaar response, streaming so the other ~2,000 products are
 * skipped without being built. Both prices come off the top of the order book, not `quick_status`: that is a
 * volume-weighted average over the whole book, so one huge junk order at one coin drags a shard's price to nothing.
 * Instant sell is the best standing buy order (`sell_summary[0]`); sell offer is the cheapest standing sell
 * offer (`buy_summary[0]`).
 */
object ShardPriceParsing {
    /** [deep]: every `SHARD_` product is read too, with its order levels and week volumes (Shard Fusion). */
    @JvmStatic
    @JvmOverloads
    /** [deepIds]: products read with their full books every fetch (Bazaar order alerts count the orders ahead). */
    fun parse(reader: Reader, wanted: Set<String>, deep: Boolean = false, deepIds: Set<String> = emptySet()): Map<String, ShardPrice>? = try {
        JsonReader(reader).use { json ->
            val out = HashMap<String, ShardPrice>()
            json.beginObject()
            while (json.hasNext()) {
                if (json.nextName() != "products") {
                    json.skipValue()
                    continue
                }
                json.beginObject()
                while (json.hasNext()) {
                    val id = json.nextName()
                    val deepHere = (deep && id.startsWith("SHARD_")) || id in deepIds
                    if (deepHere || id in wanted) out[id] = product(json, deepHere) else json.skipValue()
                }
                json.endObject()
            }
            json.endObject()
            out
        }
    } catch (_: IOException) {
        null
    } catch (_: IllegalStateException) {
        null
    } catch (_: NumberFormatException) {
        null
    }

    private fun product(json: JsonReader, deep: Boolean): ShardPrice {
        var orders: List<BookLevel> = emptyList()
        var offers: List<BookLevel> = emptyList()
        var buyWeek = 0L
        var sellWeek = 0L
        json.beginObject()
        while (json.hasNext()) {
            when (json.nextName()) {
                "sell_summary" -> orders = levels(json, deep)
                "buy_summary" -> offers = levels(json, deep)
                "quick_status" -> if (!deep) json.skipValue() else {
                    json.beginObject()
                    while (json.hasNext()) {
                        when (json.nextName()) {
                            "buyMovingWeek" -> buyWeek = json.nextLong()
                            "sellMovingWeek" -> sellWeek = json.nextLong()
                            else -> json.skipValue()
                        }
                    }
                    json.endObject()
                }
                else -> json.skipValue()
            }
        }
        json.endObject()
        val book = if (deep) ShardBook(offers, orders, buyWeek, sellWeek) else null
        return ShardPrice(top(orders), top(offers), book, orders.firstOrNull()?.orders ?: 0, offers.firstOrNull()?.orders ?: 0)
    }

    /** `pricePerUnit` of the first order, or 0 when the book is empty. */
    private fun top(levels: List<BookLevel>): Double = levels.firstOrNull()?.price ?: 0.0

    /**
     * The order levels; [all] false keeps only the first. A level with no units or a price that is not a positive
     * number is dropped (a bad first level reads as an empty book, as before).
     */
    private fun levels(json: JsonReader, all: Boolean): List<BookLevel> {
        if (json.peek() == JsonToken.NULL) {
            json.nextNull()
            return emptyList()
        }
        val out = ArrayList<BookLevel>()
        var first = true
        json.beginArray()
        while (json.hasNext()) {
            if (!first && !all) {
                json.skipValue()
                continue
            }
            var amount = 0L
            var price = 0.0
            var count = 0
            json.beginObject()
            while (json.hasNext()) {
                when (json.nextName()) {
                    "pricePerUnit" -> price = json.nextDouble()
                    "amount" -> amount = json.nextLong()
                    "orders" -> count = json.nextInt()
                    else -> json.skipValue()
                }
            }
            json.endObject()
            // The top-only read ignores amount, as the old parser did, so a 0-amount first level still prices.
            if (price.isFinite() && price > 0.0 && (amount > 0 || (first && !all))) out.add(BookLevel(amount, price, count))
            first = false
        }
        json.endArray()
        return out
    }
}

/**
 * What the shards are worth right now. The only outbound request this feature makes: a GET of Hypixel's public
 * bazaar endpoint, with no key, no account and nothing about the player in it. It runs off the client thread, is
 * rate limited (2 minutes between refreshes, a quick retry after a failure, a long back-off after repeated ones),
 * and only when the caller says a price is wanted.
 */
object ShardPriceFeed {
    private val ENDPOINT = URI.create("https://api.hypixel.net/v2/skyblock/bazaar")
    private const val REFRESH_MILLIS = 120_000L
    private const val RETRY_MILLIS = 15_000L
    private const val BACK_OFF_MILLIS = 900_000L
    private const val QUIET_FAILURES = 3
    private const val MAX_BYTES = 24L * 1024 * 1024

    private val critterIds: Set<String> = CritterSpecies.all().map { it.bazaarId() }.toSet()
    @Volatile private var wanted: Set<String> = critterIds

    /** Any bazaar products the Bazaar order alerts watch; kept apart from the shard ids so neither drops the other. */
    @Volatile private var products: Set<String> = emptySet()
    private val PRODUCT_ID = Regex("[A-Z0-9_:.-]{1,64}")

    /** Until this time refreshes run every [fastMillis] instead of [REFRESH_MILLIS]. */
    @Volatile private var fastUntil = 0L
    @Volatile private var fastMillis = REFRESH_MILLIS

    /**
     * The Bazaar order alerts watch [ids] (replacing their last set, bounded to 100) and want a refresh every
     * [refreshMillis] (20 s to 2 min) for the next minute. True when the set grew, so the caller can fetch at once.
     */
    @JvmStatic
    fun wantProducts(ids: Collection<String>, refreshMillis: Long, nowMillis: Long): Boolean {
        val next = ids.asSequence().filter { it.matches(PRODUCT_ID) }.take(100).toSet()
        val grew = !products.containsAll(next)
        products = next
        if (next.isEmpty()) return false
        fastMillis = refreshMillis.coerceIn(20_000L, REFRESH_MILLIS)
        fastUntil = nowMillis + 60_000L
        if (nowMillis + fastMillis < nextAt && failures == 0) nextAt = fetchedAt + fastMillis
        return grew
    }

    /** Clears the Bazaar order-alert product watch list when no open orders remain. */
    @JvmStatic
    fun clearProducts() {
        products = emptySet()
    }

    /** The bazaar product page open now (Bazaar Volume); read deep for a minute after the last ask. */
    @Volatile private var page: String? = null
    @Volatile private var pageUntil = 0L

    /**
     * Bazaar Volume wants [id]'s week volumes. A new id moves the next refresh to at most 20 s after the last one,
     * so paging through products does not fetch the whole bazaar every click.
     */
    @JvmStatic
    fun wantPage(id: String, nowMillis: Long) {
        if (!id.matches(PRODUCT_ID)) return
        pageUntil = nowMillis + 60_000L
        if (id == page) return
        page = id
        if (prices[id]?.book == null && failures == 0) nextAt = minOf(nextAt, fetchedAt + 20_000L)
    }

    private fun pageIds(): Set<String> = page?.takeIf { System.currentTimeMillis() < pageUntil }?.let { setOf(it) } ?: emptySet()

    /** When the prices in hand were fetched (0 before the first fetch). */
    @JvmStatic
    fun fetchedAt(): Long = fetchedAt

    /**
     * Hunting Methods and the Attribute Menu helper ask for their shards too; ids must look like bazaar shard products.
     * Requests add up (one caller never drops another's ids), bounded to 400 extra ids. True when the set grew.
     */
    @JvmStatic
    fun extraWanted(ids: Collection<String>): Boolean {
        if (ids.isEmpty() || wanted.containsAll(ids)) return false
        val extra = ids.asSequence().filter { it.matches(SHARD_ID) }.take(400).toSet()
        if (wanted.containsAll(extra)) return false
        wanted = critterIds + ((wanted - critterIds) + extra).take(400)
        return true
    }

    /** Until this time every fetch also reads the full books of all shards (Shard Fusion asks while it is open). */
    @Volatile private var deepUntil = 0L
    @Volatile private var deepFetched = false

    /**
     * Shard Fusion wants order depth and week volumes for every shard for the next minute. When the prices in hand
     * have no depth, the next [tick] refreshes at once.
     */
    @JvmStatic
    fun wantDeep(nowMillis: Long) {
        deepUntil = nowMillis + 60_000L
        if (!deepFetched && !fetching.get() && failures == 0) nextAt = 0L
    }

    /** True when the prices in hand carry the full books. */
    @JvmStatic
    fun hasDeep(): Boolean = deepFetched && prices.isNotEmpty()

    private val SHARD_ID = Regex("SHARD_[A-Z0-9_]{1,40}")
    private val worker = Executors.newSingleThreadExecutor { task -> Thread(task, "geileraddons-shard-prices").also { it.isDaemon = true } }
    private val fetching = AtomicBoolean()
    @Volatile private var pendingRefetch = false
    private val client: HttpClient get() = geiler.addons.client.utility.HttpFetch.client

    @Volatile private var prices: Map<String, ShardPrice> = emptyMap()
    @Volatile private var fetchedAt = 0L
    @Volatile private var nextAt = 0L
    @Volatile private var failures = 0
    @Volatile private var lastError: String? = null

    @JvmStatic
    fun prices(): Map<String, ShardPrice> = prices

    @JvmStatic
    fun hasPrices(): Boolean = prices.isNotEmpty()

    /** Bounded, player-free text for diagnostics and `/critters prices`. */
    @JvmStatic
    fun status(nowMillis: Long): String = when {
        fetching.get() -> "fetching"
        prices.isNotEmpty() -> "ok age=${(nowMillis - fetchedAt) / 1000}s products=${prices.size}" + if (deepFetched) " deep" else ""
        lastError != null -> "failed failures=$failures"
        else -> "idle"
    }

    /** Call from the client tick: starts a refresh when one is due and [wantedNow]; [force] ignores the schedule. */
    @JvmStatic
    fun tick(nowMillis: Long, wantedNow: Boolean, force: Boolean = false) {
        if (!wantedNow && !force) return
        if (!force && nowMillis < nextAt) return
        if (!fetching.compareAndSet(false, true)) {
            // A forced refresh arriving mid-fetch (e.g. new tracked product IDs) re-runs right after it finishes.
            if (force) pendingRefetch = true
            return
        }
        if (force) failures = 0
        worker.execute { fetch() }
    }

    private fun fetch() {
        try {
            val request = HttpRequest.newBuilder(ENDPOINT).timeout(Duration.ofSeconds(20)).header("User-Agent", "GeilerAddons").GET().build()
            val response = client.send(request, HttpResponse.BodyHandlers.ofInputStream())
            if (response.statusCode() != 200) throw IOException("HTTP ${response.statusCode()}")
            val deep = System.currentTimeMillis() < deepUntil
            val parsed = response.body().use { stream ->
                val deepIds = products + pageIds()
                ShardPriceParsing.parse(InputStreamReader(geiler.addons.client.utility.HttpFetch.CappedInputStream(stream, MAX_BYTES, throwOnLimit = false), Charsets.UTF_8), wanted + deepIds, deep, deepIds)
            } ?: throw IOException("unreadable response")
            prices = parsed
            deepFetched = deep
            fetchedAt = System.currentTimeMillis()
            failures = 0
            lastError = null
            nextAt = fetchedAt + if (fetchedAt < fastUntil) fastMillis else REFRESH_MILLIS
        } catch (e: Throwable) {
            // Throwable: an Error here used to leave the status at "idle" with no prices and no reason.
            failures++
            lastError = e.javaClass.simpleName
            nextAt = System.currentTimeMillis() + if (failures > QUIET_FAILURES) BACK_OFF_MILLIS else RETRY_MILLIS
        } finally {
            fetching.set(false)
            if (pendingRefetch && failures == 0) {
                pendingRefetch = false
                if (fetching.compareAndSet(false, true)) worker.execute { fetch() }
            }
        }
    }
}
