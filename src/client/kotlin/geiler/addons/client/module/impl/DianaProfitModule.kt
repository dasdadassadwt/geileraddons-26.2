package geiler.addons.client.module.impl

import geiler.addons.client.gui.DianaEventsScreen
import geiler.addons.client.location.Island
import geiler.addons.client.module.Category
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.profit.ActivityRules
import geiler.addons.client.profit.DianaMessages
import geiler.addons.client.profit.DianaRules
import geiler.addons.client.profit.ItemGainFeed
import geiler.addons.client.profit.ProfitItems
import geiler.addons.client.profit.ProfitRules
import geiler.addons.client.profit.ProfitStore
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import java.util.Locale

private val dianaSpec = ModuleSettingsSpec.of("Diana Profit Tracker")

/**
 * Diana: listed drops while a spade is in your hotbar on the Hub, dug-out coins, burrows and mobs, in a Session, a
 * Mayor (the running mayor term) and a Total view. A term goes to the past events when the next election ends.
 */
object DianaProfitModule : ListedProfitTracker(
    "Diana Profit Tracker",
    "Value of your Mythological Ritual drops and dug-out coins, with burrows and mobs per hour and since stats.",
    Category.MISCELLANEOUS,
    "diana",
    "DianaDrops",
    "diana_drops",
    dianaSpec.settings,
    listOf(ProfitRules.SESSION, ProfitRules.MAYOR, ProfitRules.TOTAL),
) {
    private const val BUCKET = DianaRules.BUCKET
    private const val NAME = DianaRules.NAME

    private val showCreatures = dianaSpec.toggle("showCreatures")
    private val showSince = dianaSpec.toggle("showSince")
    private val mergeLootshare = dianaSpec.toggle("mergeLootshare")
    private val excludedItems = dianaSpec.text("excludedItems")
    private val resetSessionOnRestart = dianaSpec.toggle("resetSessionOnRestart")

    private val eventStore = ProfitStore("diana-events.json", DianaRules.Events::class.java, DianaRules::Events)
    private var events: DianaRules.Events? = null
    private var spade = false
    private var lootshareUntilMs = 0L
    /** The last gain of each rare drop: when, how many and its since stat before the restart, for the announcer. */
    private val recentDrops = HashMap<String, Triple<Long, Long, Long?>>()

    override val fallbackTitle: String get() = "Diana"

    override fun islands(): Set<Island> = setOf(Island.HUB)

    /** Loads the terms once, hands the running one to the ledger and starts a new one after an election. */
    private fun events(nowMs: Long): DianaRules.Events {
        val loaded = events ?: eventStore.load().also { data ->
            events = data
            if (!resetSessionOnRestart.value()) data.session?.let { ledger.session.buckets.putAll(it.buckets) }
        }
        if (eventStore.failed) return loaded
        if (DianaRules.rollover(loaded, nowMs)) {
            diagnostics.event("TERM year=${loaded.current?.year} past=${loaded.past.size}")
            ledger.markChanged()
        }
        ledger.term = loaded.current?.data
        return loaded
    }

    override fun onWorldChanged() {
        spade = false
        lootshareUntilMs = 0L
        recentDrops.clear()
        super.onWorldChanged()
        saveEvents(true)
    }

    override fun persistNow() {
        super.persistNow()
        saveEvents(true)
    }

    override fun tick() {
        super.tick()
        if (isEnabled()) saveEvents(false)
    }

    private fun saveEvents(force: Boolean) {
        val data = events ?: return
        data.session = if (resetSessionOnRestart.value()) null else ledger.session
        eventStore.save(data, ledger.changes, System.currentTimeMillis(), force)
    }

    override fun update(nowMs: Long) {
        super.update(nowMs)
        events(nowMs)
        spade = geiler.addons.client.diana.DianaCore.doingDiana
    }

    override fun onGain(gain: ItemGainFeed.Gain) {
        if (!spade || gain.source == ItemGainFeed.Source.COINS) return
        if (!listed(gain.id) || DianaRules.excluded(gain.id, excludedItems.value())) return ignore(gain)
        val now = System.currentTimeMillis()
        events(now)
        record(BUCKET, NAME, gain.id, gain.amount, gain.source.name)
        recentDrops[gain.id] = Triple(now, gain.amount, sinceOfDrop(gain.id))
        if (DianaRules.isLootshareItem(gain.id) && now < lootshareUntilMs) {
            count(BUCKET, NAME, DianaRules.LOOTSHARE + gain.id, gain.amount.toDouble())
        } else {
            for (key in DianaRules.sinceOnDrop(gain.id)) ledger.zero(BUCKET, DianaRules.SINCE_PREFIX + key)
        }
    }

    override fun onChat(plain: String, message: Component) {
        val line = plain.trim()
        if (ActivityRules.BURROW_DUG.containsMatchIn(line)) return onBurrowDug()
        DianaRules.dugMob(line)?.let { return onMobDug(it) }
        if (DianaRules.isLootShare(line)) {
            lootshareUntilMs = System.currentTimeMillis() + DianaRules.LOOTSHARE_MS
            return
        }
        val coins = ActivityRules.DUG_COINS.find(line)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull() ?: return
        events(System.currentTimeMillis())
        record(BUCKET, NAME, ProfitRules.COINS, coins.toLong(), "dug_coins")
    }

    /** A burrow was dug; the chat line calls it today, the Diana core may later. */
    fun onBurrowDug() {
        events(System.currentTimeMillis())
        count(BUCKET, NAME, DianaRules.BURROWS)
    }

    /** [mob] (`Minos Inquisitor`) was dug out: its count and the since stats. */
    fun onMobDug(mob: String) {
        events(System.currentTimeMillis())
        count(BUCKET, NAME, DianaRules.MOB + mob)
        for ((key, add) in DianaRules.sinceOnMob(mob)) {
            if (add) count(BUCKET, NAME, DianaRules.SINCE_PREFIX + key) else ledger.zero(BUCKET, DianaRules.SINCE_PREFIX + key)
        }
    }

    private fun sinceCount(key: String): Long =
        ledger.total.buckets[BUCKET]?.counter(DianaRules.SINCE_PREFIX + key)?.toLong() ?: 0L

    private fun sinceOfDrop(id: String): Long? = DianaRules.sinceOnDrop(id).firstOrNull()?.let(::sinceCount)

    /** Since stat [key] (`mobsSinceInq`) from the total; null while the tracker is off. */
    fun since(key: String): Long? = if (isEnabled()) sinceCount(key) else null

    /**
     * For a drop of [id] seen in chat: how many the mayor term had before it and its since stat, or null while the
     * tracker is off. The inventory gain may come before or after the chat line, so a gain this soon is taken out.
     */
    fun beforeDrop(id: String, nowMs: Long): Pair<Long, Long?>? {
        if (!isEnabled()) return null
        events(nowMs)
        val seen = recentDrops.remove(id)?.takeIf { nowMs - it.first < DianaRules.LOOTSHARE_MS }
        val had = (ledger.term?.buckets?.get(BUCKET)?.items?.get(id) ?: 0L) - (seen?.second ?: 0L)
        return had.coerceAtLeast(0L) to if (seen != null) seen.third else sinceOfDrop(id)
    }

    /** A Diana party command's answer from the mayor term; null while the tracker is off. */
    fun partyReply(command: String, argument: String): String? {
        if (!isEnabled()) return null
        events(System.currentTimeMillis())
        return DianaMessages.reply(command, argument, ledger.term?.buckets?.get(BUCKET), ledger.total.buckets[BUCKET])
    }

    override fun panelBucket(view: String): ProfitRules.Bucket =
        DianaRules.lootshareRows(super.panelBucket(view), mergeLootshare.value())

    override fun removeItem(view: String, id: String) {
        super.removeItem(view, id.removeSuffix(ProfitRules.LOOTSHARE_SUFFIX))
    }

    override fun footer(bucket: ProfitRules.Bucket, summary: ProfitRules.Summary, activeMs: Long, total: Boolean): List<String> {
        val out = arrayListOf("§7Burrows: ${rated(bucket.counter(DianaRules.BURROWS), activeMs)}")
        val creatures = DianaRules.creatures(bucket)
        if (creatures.isNotEmpty()) {
            out.add("§7Mobs: ${rated(creatures.sumOf { it.count }.toDouble(), activeMs)}")
            if (showCreatures.value()) for (share in creatures) {
                out.add("§8 - §7${share.name}: §a${grouped(share.count)} §8(${String.format(Locale.ROOT, "%.1f", share.percent)}%)")
            }
        }
        if (showSince.value()) {
            val all = ledger.total.buckets[BUCKET]
            for (since in DianaRules.SINCE) {
                out.add("§7${since.label}: §b${grouped(all?.counter(DianaRules.SINCE_PREFIX + since.key)?.toLong() ?: 0L)}")
            }
        }
        return out + listLines()
    }

    /** `/ga diana events`: every mayor term with what it brought, priced now. */
    fun openEvents(): Int {
        val minecraft = Minecraft.getInstance()
        minecraft.execute {
            val data = events(System.currentTimeMillis())
            val mode = common.price.value()
            val hidden = ledger.total.hidden
            val terms = (data.past + listOfNotNull(data.current)).asReversed()
                .map { DianaRules.stats(it, hidden) { id -> ProfitItems.price(id, mode) } }
            minecraft.gui.setScreen(DianaEventsScreen(terms, data.current?.year, eventStore.failed))
        }
        return 1
    }

    override fun diagnosticState(): String =
        "spade=$spade term=${events?.current?.year} past=${events?.past?.size} eventsFailed=${eventStore.failed} ${super.diagnosticState()}"
}
