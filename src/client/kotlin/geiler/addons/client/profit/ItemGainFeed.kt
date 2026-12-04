package geiler.addons.client.profit

import geiler.addons.client.collection.InventoryGains
import geiler.addons.client.collection.SackChangeParser
import geiler.addons.client.hunting.HuntingProfitRules
import geiler.addons.client.itemlist.ItemListRepository
import geiler.addons.client.pricing.SkyblockItemIds
import geiler.addons.client.slayer.SlayerProfitRules
import geiler.addons.client.slayer.SlayerSidebar
import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.world.entity.EquipmentSlot

/**
 * The one place items and coins the player gained are noticed, for the profit trackers and the Collection Tracker:
 * inventory increases, the `[Sacks]` summary, shard chat lines and purse rises. Rules after SkyHanni's
 * `ItemAddManager` and `PurseApi` (LGPL-2.1, behavior only). Client thread.
 */
object ItemGainFeed {
    enum class Source { INVENTORY, SACK, SHARD, COINS }

    /** [sack] is the sack named in the summary row; [shard] the parsed shard line. */
    class Gain(val id: String, val amount: Long, val source: Source, val sack: String = "", val shard: HuntingProfitRules.Gain? = null)

    interface Consumer {
        fun wantsGains(): Boolean
        fun onGain(gain: Gain)
        /** The purse went down by [coins] with no menu to explain it otherwise. */
        fun onPurseDrop(coins: Long) {}
        /** A raw chat line, after the feed's own gains from it were handed out. */
        fun onChat(plain: String, message: Component) {}
        /** What one sack summary line held and why rows were left out, for diagnostics. */
        fun onSackReport(report: String) {}
    }

    private const val SLOTS = 36
    private const val POLL_TICKS = 5L
    private const val SACK_MENU_GRACE_MS = 10_000L
    private const val WORLD_GRACE_MS = 3_000L
    private const val SACK_WITHDRAW_GRACE_MS = 500L
    private val SACK_WITHDRAW = Regex("""^Moved [\d,]+ .+ from your Sacks to your inventory\.$""")
    private const val COIN_MENU_GRACE_MS = 2_000L
    private const val SUPERCRAFT_MS = 30_000L
    private val SUPERCRAFT = Regex("""^You Supercrafted (.+?)(?: x[\d,]+)?!$""")
    private val DICE_COINS = setOf(15_000_000L, 100_000_000L)

    private val WORN = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND)

    private val consumers = ArrayList<Consumer>()
    private val gains = InventoryGains()
    private val superCrafted = HashMap<String, Long>()
    private var tickCount = 0L
    private var wasWanted = false
    private var level: Any? = null
    private var purse: Long? = null
    private var lastMenuMs = 0L
    private var lastSackScreenMs = 0L

    var unresolved = 0
        private set

    fun add(consumer: Consumer) {
        if (consumer !in consumers) consumers.add(consumer)
    }

    fun tick() {
        val mc = Minecraft.getInstance()
        val now = System.currentTimeMillis()
        tickCount++
        val wanted = consumers.any { it.wantsGains() }
        if (mc.level !== level) {
            level = mc.level
            gains.suppress(now, WORLD_GRACE_MS)
            purse = null
        }
        if (wanted && !wasWanted) {
            gains.suppress(now)
            purse = null
        }
        wasWanted = wanted
        val player = mc.player ?: return
        if (!wanted || mc.level == null) return
        // Sack rows and loot lines name items, so the item list must be loaded before the first one arrives.
        ItemListRepository.request()
        val screen = mc.gui.screen()
        val menu = screen != null && screen !is ChatScreen
        if (menu) {
            lastMenuMs = now
            if (screen is AbstractContainerScreen<*> && ChatText.plain(screen.title.string).contains("Sack")) lastSackScreenMs = now
            gains.suppress(now)
        }
        if (tickCount % POLL_TICKS != 0L || !SkyblockItems.inSkyblock()) return
        readPurse(mc, now, screen != null)
        if (menu) return
        val counts = HashMap<String, Long>()
        // Armor and offhand count too, so putting a piece back into the inventory is not a gain.
        val stacks = (0 until SLOTS).map(player.inventory::getItem) + WORN.map(player::getItemBySlot)
        for (stack in stacks) {
            if (stack.isEmpty) continue
            val tag = SkyblockItems.readTag(stack) ?: continue
            counts.merge(SkyblockItemIds.neuName(tag), stack.count.toLong(), Long::plus)
        }
        for ((id, amount) in gains.observe(counts, now)) emit(Gain(id, amount, Source.INVENTORY))
    }

    private fun readPurse(mc: Minecraft, now: Long, menu: Boolean) {
        val next = SlayerProfitRules.purse(SlayerSidebar.read(mc.level?.scoreboard)) ?: return
        val before = purse
        purse = next
        if (before == null || before == next) return
        val diff = next - before
        if (diff < 0) {
            for (consumer in consumers) if (consumer.wantsGains()) consumer.onPurseDrop(-diff)
        } else if (!menu && now - lastMenuMs > COIN_MENU_GRACE_MS && diff > 1 && diff !in DICE_COINS) {
            emit(Gain(ProfitRules.COINS, diff, Source.COINS))
        }
    }

    /** Raw inbound game chat (the component, for the sack summary's hover rows). */
    fun onChat(message: Component) {
        if (consumers.none { it.wantsGains() }) return
        val plain = ChatText.plain(message.string)
        val trimmed = plain.trim()
        val now = System.currentTimeMillis()
        SUPERCRAFT.matchEntire(trimmed)?.let { match ->
            ProfitItems.id(match.groupValues[1])?.let { superCrafted[it] = now + SUPERCRAFT_MS }
        }
        if (SACK_WITHDRAW.matches(trimmed)) gains.suppress(now, SACK_WITHDRAW_GRACE_MS)
        if (SackChangeParser.isSackMessage(trimmed)) sacks(message, now)
        HuntingProfitRules.parse(trimmed)?.takeIf { !it.unsure || ProfitItems.shardBazaarId(ProfitItems.shardId(it.shard)) != null }?.let {
            emit(Gain(ProfitItems.shardId(it.shard), it.amount.toLong(), Source.SHARD, shard = it))
        }
        for (consumer in consumers) if (consumer.wantsGains()) consumer.onChat(plain, message)
    }

    private fun sacks(message: Component, now: Long) {
        // Moving items into a sack by hand also reports "+N"; SkyHanni ignores sack changes in and 10 s after a sack menu.
        if (now - lastSackScreenMs < SACK_MENU_GRACE_MS) return report("skipped=sack_menu")
        superCrafted.values.removeIf { it < now }
        val found = ArrayList<Gain>()
        val parsed = SackChangeParser.parseHover(hoverText(message))
        val unknown = ArrayList<String>()
        for (change in parsed.changes) {
            if (change.delta <= 0) continue
            val id = ProfitItems.id(change.itemName)
            if (id == null) {
                unresolved++
                if (unknown.size < 5) unknown.add(change.itemName.take(32))
                continue
            }
            if (id !in superCrafted) found.add(Gain(id, change.delta.toLong(), Source.SACK, change.sack))
        }
        report("rows=${parsed.changes.size} counted=${found.size} truncated=${parsed.truncated} unresolved=$unknown")
        found.forEach(::emit)
    }

    private fun report(text: String) {
        for (consumer in consumers) if (consumer.wantsGains()) consumer.onSackReport(text)
    }

    private fun emit(gain: Gain) {
        for (consumer in consumers) if (consumer.wantsGains()) consumer.onGain(gain)
    }

    /** Plain text of every hover on a chat line (the sack summary keeps its rows there). */
    fun hoverText(message: Component): String = SackChangeParser.joinHover(message.toFlatList().mapNotNull { part ->
        (part.style.hoverEvent as? HoverEvent.ShowText)?.value()?.string?.let(SackChangeParser::plainLines)
    })
}
