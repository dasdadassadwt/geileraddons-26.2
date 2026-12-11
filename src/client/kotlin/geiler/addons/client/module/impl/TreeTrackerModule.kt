package geiler.addons.client.module.impl

import geiler.addons.client.foraging.ForagingWhispers
import geiler.addons.client.location.Island
import geiler.addons.client.mining.MiningContext
import geiler.addons.client.module.Category
import geiler.addons.client.profit.ActivityRules
import geiler.addons.client.profit.ItemGainFeed
import geiler.addons.client.profit.ProfitItems
import geiler.addons.client.profit.ProfitRules
import geiler.addons.client.profit.ProfitSettings
import geiler.addons.client.profit.ProfitText
import geiler.addons.client.profit.ProfitTrackerModule
import geiler.addons.client.tree.TreeTracker
import geiler.addons.client.tree.TreeType
import net.minecraft.network.chat.Component
import java.util.Locale

/**
 * Foraging Profit Tracker (formerly Tree Tracker and Foraging Powder; the saved config name stays "Tree Tracker"):
 * tree gift loot, logs from the sacks, trees per hour and the Forest and Desert Whispers, one list per tree.
 * Detection after SkyHanni's Foraging Tracker.
 */
class TreeTrackerModule private constructor() : ProfitTrackerModule(
    "Foraging Profit Tracker",
    "Tree gift loot and logs with their value, trees per hour and your Whispers, per tree.",
    Category.FORAGING,
    "foraging",
    "tree_tracker",
    ProfitSettings(),
) {
    /** The old tracker's counts: still loaded and saved by ModConfig, and imported once. */
    private val legacy = TreeTracker()
    private val block = ProfitText.Block(ActivityRules.TREE_GIFT_HEADER)
    private val whispers = ForagingWhispers.Session()
    private var reading: ForagingWhispers.Reading? = null
    private var hover = ""
    private var tickCount = 0L
    private var gifts = 0
    private var unresolved = 0
    private var lastTree: String? = null

    /** When the last tree gift came in (0 = none): logs only count shortly after one, not while hunting Tikis. */
    private var lastGiftMs = 0L

    fun tracker(): TreeTracker = legacy

    /** Ends whatever session was restored from disk, crediting it to the totals. */
    fun rollOverLoadedSession() {
        legacy.rollOverLoadedSession()
    }

    override val fallbackTitle: String = "Foraging"

    override fun configName(): String = "Tree Tracker"

    override fun islands(): Set<Island> = setOf(Island.THE_PARK, Island.GALATEA, Island.TORRHUS_CANYON)

    override fun onEnable() {
        block.reset()
        whispers.reset()
        reading = null
        lastTree = null
        lastGiftMs = 0L
        super.onEnable()
    }

    override fun onWorldChanged() {
        lastTree = null
        lastGiftMs = 0L
        super.onWorldChanged()
    }

    override fun update(nowMs: Long) {
        if (++tickCount % WHISPER_TICKS != 0L || !onActivityIsland()) return
        val next = ForagingWhispers.read(MiningContext.tabLines()) ?: return
        reading = next
        whispers.observe(next, System.nanoTime())
    }

    private fun title(tree: String): String = "$tree Foraging"

    override fun onChat(plain: String, message: Component) {
        if (ActivityRules.REWARDS_GAINED.containsMatchIn(plain)) hover = ItemGainFeed.hoverText(message)
        if (ActivityRules.TREE_GIFT_HEADER.containsMatchIn(plain)) hover = ""
        val rows = block.offer(plain) ?: return
        val gift = ActivityRules.gift(rows, hover)
        if (gift == null) {
            diagnostics.event("GIFT_UNREAD rows=${rows.size}")
            return
        }
        gifts++
        lastGiftMs = System.currentTimeMillis()
        val key = gift.tree.uppercase(Locale.ROOT)
        val name = title(gift.tree)
        lastTree = gift.tree
        count(key, name, "gifts")
        for (reward in gift.rewards) {
            if (reward.name in ActivityRules.GIFT_CURRENCIES) {
                count(key, name, reward.name, reward.amount.toDouble())
                continue
            }
            val id = ProfitItems.id(reward.name)
            if (id == null) {
                unresolved++
                diagnostics.event("UNRESOLVED name=${reward.name.take(48)} amount=${reward.amount}")
            } else {
                record(key, name, id, reward.amount, "gift")
            }
        }
    }

    /**
     * Beyond the gift block: logs reported by the sacks, and Stretching Sticks picked up once a tree is known - both only
     * within [ActivityRules.GIFT_WINDOW_MS] of a tree gift, so logs gained while hunting Tikis are not foraging.
     */
    override fun onGain(gain: ItemGainFeed.Gain) {
        val tree = when (gain.source) {
            ItemGainFeed.Source.SACK -> ActivityRules.logTree(gain.id)
            ItemGainFeed.Source.INVENTORY -> lastTree.takeIf { gain.id == STRETCHING_STICKS }
            else -> null
        } ?: return
        if (!ActivityRules.inGiftWindow(System.currentTimeMillis(), lastGiftMs)) {
            diagnostics.event("SKIP id=${gain.id} amount=${gain.amount} reason=no_recent_gift")
            return
        }
        record(tree.uppercase(Locale.ROOT), title(tree), gain.id, gain.amount, gain.source.name)
    }

    override fun footer(bucket: ProfitRules.Bucket, summary: ProfitRules.Summary, activeMs: Long, total: Boolean): List<String> {
        val out = ArrayList<String>()
        for (currency in ActivityRules.GIFT_CURRENCIES) {
            val amount = bucket.counter(currency)
            if (amount > 0) out.add("§7$currency: §b${grouped(amount.toLong())}")
        }
        out.add("§7Trees: ${rated(bucket.counter("gifts"), activeMs)}")
        reading?.let { out.addAll(ForagingWhispers.lines(it, whispers, System.nanoTime(), true, true)) }
        return out
    }

    override fun importOld(data: ProfitRules.Data): Boolean {
        for (type in TreeType.values()) {
            val stats = legacy.stats(type)
            if (stats.totalCount() <= 0) continue
            val bucket = data.bucket(type.name, title(type.displayName()))
            bucket.counters.merge("gifts", stats.totalCount().toDouble(), Double::plus)
            bucket.activeMs += stats.totalMillis()
        }
        return true
    }

    override fun diagnosticState(): String = "gifts=$gifts unresolved=$unresolved whispers=${reading != null}"

    companion object {
        private const val WHISPER_TICKS = 10L
        private const val STRETCHING_STICKS = "STRETCHING_STICKS"

        @JvmField
        val INSTANCE = TreeTrackerModule()
    }
}
