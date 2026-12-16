package geiler.addons.client.module.impl

import geiler.addons.client.bazaar.BazaarMenus
import geiler.addons.client.bazaar.BazaarOrderRules
import geiler.addons.client.bazaar.BazaarOrderRules.Order
import geiler.addons.client.bazaar.BazaarOrderRules.Side
import geiler.addons.client.bazaar.BazaarOrderRules.State
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.hud.HudLine
import geiler.addons.client.hud.TextLinesPanel
import geiler.addons.client.hud.TitleAlertStack
import geiler.addons.client.hunting.ShardPriceFeed
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.pricing.SkyblockItemIds
import geiler.addons.client.utility.CoinFormat
import geiler.addons.client.utility.ModPaths
import geiler.addons.client.utility.PlayerAlerts
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.TextColor
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import java.nio.file.Path
import java.util.Locale

/**
 * Bazaar: a small panel listing only your buy orders and sell offers that are outbid or matched, and a title, sound
 * and chat line when one becomes so. Orders come from the Bazaar chat lines and are corrected every time the orders
 * menu is open; the book top comes from Hypixel's public bazaar endpoint through [ShardPriceFeed], refreshed every
 * [refreshSetting] seconds while orders are tracked. Saved in `bazaar-orders.json`.
 */
class BazaarModule private constructor() : Module(
    "Bazaar",
    "Shows a small panel and a title when one of your bazaar buy orders or sell offers is outbid or matched.",
    Category.MISCELLANEOUS,
    false,
    refreshSetting, gapSetting, allSetting, titleSetting, soundSetting, chatSetting, matchedSetting, menuHighlightSetting, backgroundSetting,
) {
    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 200L, 300)
    private var orders: List<Order>? = null
    private val states = HashMap<String, State>()
    private var rows: List<Row> = emptyList()
    private var dirty = false
    private var pageId: String? = null
    private var pageName: String? = null
    private var lastMenuSig = ""
    private var lastFetch = -1L
    private var alerts = 0
    private var shardNames: Map<String, String> = emptyMap()
    private var menuSlots: Map<Int, Order> = emptyMap()
    private var menuHighlighted = -1

    private class Row(val order: Order, val kind: BazaarOrderRules.Kind, val detail: String)

    val hud = TextLinesPanel(
        "bazaar_orders", "Bazaar", this, { shown().isNotEmpty() }, ::lines,
        listOf(
            HudLine("Bazaar", 0xFFFFAA00.toInt()),
            HudLine("Outbid BUY Enchanted Diamond +0.3 coins, 640x in 3 orders", RED),
            HudLine("Matched SELL Hyperion", YELLOW),
        ),
        background = { backgroundSetting.value() },
        fixedCorner = true,
    )

    override fun onEnable() {
        states.clear()
        rows = emptyList()
        lastFetch = -1L
        diagnostics.enable("orders=${orders().size} refreshS=${refreshSetting.intValue()} matched=${matchedSetting.value()} background=${backgroundSetting.value()}")
    }

    override fun onDisable() {
        save()
        diagnostics.event("DISABLE orders=${orders().size} alerts=$alerts")
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val now = System.currentTimeMillis()
        if (shardNames.isEmpty()) loadShardNames()
        readScreen()
        val list = orders()
        val ids = list.filter { !it.full }.mapNotNull { it.productId }
        if (ids.isNotEmpty()) {
            val grew = ShardPriceFeed.wantProducts(ids, refreshSetting.intValue() * 1000L, now)
            ShardPriceFeed.tick(now, true, grew)
        }
        if (ShardPriceFeed.fetchedAt() != lastFetch) {
            lastFetch = ShardPriceFeed.fetchedAt()
            evaluate(list)
        }
        if (dirty) save()
        diagnostics.statusOnChange {
            "orders=${list.size} open=${list.count { !it.full }} noId=${list.count { it.productId == null }} " +
                "shown=${shown().size} all=${allSetting.value()} alerts=$alerts page=${pageId ?: "none"} prices=${ShardPriceFeed.status(now)}"
        }
    }

    fun onChatMessage(plain: String) {
        if (!isEnabled()) return
        val event = BazaarOrderRules.parseChat(plain) ?: return
        val before = orders()
        val after = BazaarOrderRules.apply(before, event, pageId, pageName)
        diagnostics.event("CHAT ${event.javaClass.simpleName} changed=${after != before} orders=${after.size} line=${plain.take(120)}")
        if (after != before) setOrders(after)
    }

    /** Remembers the product page (for the id of a new order) and takes the orders menu as the truth. */
    private fun readScreen() {
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return
        val title = screen.title.string.trim()
        val slots = screen.menu.slots
        val items = slots.take(maxOf(0, slots.size - PLAYER_SLOTS)).map { it.item }
        if (BazaarOrderRules.isOrdersMenu(title)) {
            if (items.count { !it.isEmpty } < MIN_LOADED) return
            val bySlot = LinkedHashMap<Int, Order>()
            items.forEachIndexed { i, stack ->
                if (stack.isEmpty || bySlot.size >= BazaarOrderRules.MAX_ORDERS) return@forEachIndexed
                val order = BazaarOrderRules.parseMenuItem(stack.hoverName.string, SkyblockItems.loreLines(stack), productId(stack))
                if (order != null) bySlot[i] = order
            }
            val parsed = bySlot.values.toList()
            val sig = parsed.joinToString(";") { BazaarOrderRules.key(it) + "/" + it.filled }
            if (sig == lastMenuSig) return
            lastMenuSig = sig
            menuSlots = bySlot.mapValues { BazaarOrderRules.withShardId(it.value, shardNames) }
            diagnostics.event("MENU title=$title orders=${parsed.size} noId=${parsed.count { it.productId == null }}")
            setOrders(parsed)
            lastFetch = -1L
            return
        }
        lastMenuSig = ""
        menuSlots = emptyMap()
        if (items.size > PRODUCT_SLOT && BazaarMenus.isBazaar(title, items.map { it.hoverName.string }) && !title.startsWith("Bazaar ➜")) {
            val product = items[PRODUCT_SLOT]
            val id = productId(product) ?: return
            if (id != pageId) diagnostics.event("PAGE id=$id name=${product.hoverName.string.take(40)}")
            pageId = id
            pageName = product.hoverName.string.trim()
        }
    }

    /** Red fill and outline on each outbid order in the orders menu (drawn before the items). */
    fun drawSlotHighlights(graphics: GuiGraphicsExtractor, slots: List<Slot>) {
        if (!isEnabled() || !menuHighlightSetting.value() || menuSlots.isEmpty()) return
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return
        if (!BazaarOrderRules.isOrdersMenu(screen.title.string)) return
        val outbid = BazaarOrderRules.outbidSlots(menuSlots, states)
        for (i in outbid) {
            val slot = slots.getOrNull(i) ?: continue
            graphics.fill(slot.x, slot.y, slot.x + 16, slot.y + 16, OUTBID_FILL)
            graphics.outline(slot.x - 1, slot.y - 1, 18, 18, RED)
        }
        if (outbid.size != menuHighlighted) {
            menuHighlighted = outbid.size
            diagnostics.event("MENU_HIGHLIGHT outbid=${outbid.size} slots=${outbid.sorted().joinToString(",")} tracked=${menuSlots.size}")
        }
    }

    /** Shard orders get their `SHARD_*` id from the attribute shard table (loaded off the client thread). */
    private fun loadShardNames() {
        val cat = geiler.addons.client.hunting.AttributeShards.catalog() ?: return
        shardNames = cat.bazaarByDisplayName
        diagnostics.event("SHARDS names=${shardNames.size}")
        menuSlots = menuSlots.mapValues { BazaarOrderRules.withShardId(it.value, shardNames) }
        val list = orders()
        val named = list.map { BazaarOrderRules.withShardId(it, shardNames) }
        if (named != list) setOrders(named)
    }

    private fun productId(stack: ItemStack): String? {
        val tag = SkyblockItems.readTag(stack) ?: return null
        return SkyblockItemIds.apiId(tag).ifEmpty { null }
    }

    private fun evaluate(list: List<Order>) {
        val prices = ShardPriceFeed.prices()
        val next = ArrayList<Row>()
        val seen = HashSet<String>()
        val updated = list.map { order ->
            val book = order.productId?.let { prices[it]?.book } ?: return@map order
            val ownAtPrice = list.count { it.side == order.side && it.productId == order.productId && !it.full && Math.abs(it.unitPrice - order.unitPrice) < 0.05 }
            val filled = BazaarOrderRules.filledFromBook(order, if (order.side == Side.BUY) book.buyOrders else book.sellOffers, ownAtPrice)
            if (filled == order.filled) return@map order
            diagnostics.event("BOOK_FILL side=${order.side} id=${order.productId} filled=${order.filled}->$filled of=${order.amount}")
            order.copy(filled = filled)
        }
        if (updated != list) {
            orders = updated
            dirty = true
        }
        for (order in updated) {
            val price = order.productId?.let { prices[it] }
            val top = when {
                price == null -> 0.0
                order.side == Side.BUY -> price.instantSell
                else -> price.sellOffer
            }
            val topOrders = when {
                price == null -> 0
                order.side == Side.BUY -> price.buyOrdersAtTop
                else -> price.sellOffersAtTop
            }
            val own = updated.count { it.side == order.side && it.productId == order.productId && !it.full && Math.abs(it.unitPrice - top) < 0.05 }
            val state = BazaarOrderRules.status(order, top, topOrders, own)
            val key = BazaarOrderRules.key(order)
            seen += key
            val old = states.put(key, state)
            if (old != state) {
                diagnostics.event(
                    "STATUS side=${order.side} id=${order.productId} mine=${order.unitPrice} top=$top orders=$topOrders own=$own " +
                        "approx=${order.approx} $old->$state",
                )
            }
            val gap = BazaarOrderRules.gap(order, top)
            val book = price?.book
            val ahead = book?.let { BazaarOrderRules.ahead(order, if (order.side == Side.BUY) it.buyOrders else it.sellOffers) }
            val detail = detail(state, gap, ahead)
            next += Row(order, BazaarOrderRules.kind(order, state), detail)
            if (BazaarOrderRules.shouldAlert(old, state, matchedSetting.value())) alert(order, state, gap, ahead, detail)
        }
        states.keys.retainAll(seen)
        rows = next.sortedBy { it.kind.ordinal }
    }

    /** ` +0.1 coins, 253x in 1 order` for an outbid order (what is priced better than yours); empty when off. */
    private fun detail(state: State, gap: Double, ahead: BazaarOrderRules.Ahead?): String {
        if (state != State.OUTBID || !gapSetting.value()) return ""
        val coinsText = if (gap > 0) " +${coins(gap)} coins" else ""
        val aheadText = if (ahead != null && ahead.items > 0) {
            "${if (coinsText.isEmpty()) " " else ", "}${String.format(Locale.ROOT, "%,d", ahead.items)}x in ${ahead.orders} order${if (ahead.orders == 1) "" else "s"}"
        } else ""
        return coinsText + aheadText
    }

    private fun alert(order: Order, state: State, gap: Double, ahead: BazaarOrderRules.Ahead?, gapText: String) {
        alerts++
        val outbid = state == State.OUTBID
        diagnostics.event("ALERT state=$state id=${order.productId} gap=$gap aheadItems=${ahead?.items} aheadOrders=${ahead?.orders} title=${titleSetting.value()} sound=${soundSetting.value()} chat=${chatSetting.value()}")
        val client = Minecraft.getInstance()
        if (titleSetting.value()) {
            val color = TextColor.fromRgb((if (outbid) RED else YELLOW) and 0xFFFFFF)
            TitleAlertStack.show(
                Component.literal(if (outbid) "Outbid!" else "Matched").withStyle { it.withColor(color) },
                Component.literal("${order.side} ${order.name}$gapText"), 50, 3, 10,
            )
        }
        if (soundSetting.value()) client.soundManager.play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING.value(), if (outbid) 1.4f else 1.0f, 1.0f))
        if (chatSetting.value()) {
            val what = if (outbid) "outbid" else "matched"
            PlayerAlerts.chat("[Bazaar] Your ${order.side} ${order.amount}x ${order.name} at ${coins(order.unitPrice)} is $what$gapText")
        }
    }

    private fun lines(): List<HudLine> {
        val rows = shown()
        if (rows.isEmpty()) return emptyList()
        val out = ArrayList<HudLine>()
        out += HudLine("Bazaar", 0xFFFFAA00.toInt())
        for (row in rows.take(MAX_ROWS)) {
            val color = when (row.kind) {
                BazaarOrderRules.Kind.OUTBID -> RED
                BazaarOrderRules.Kind.FILLED -> GREEN
                BazaarOrderRules.Kind.EXPIRED -> GREY
                else -> YELLOW
            }
            val label = when (row.kind) {
                BazaarOrderRules.Kind.OUTBID -> "Outbid"
                BazaarOrderRules.Kind.MATCHED -> "Matched"
                BazaarOrderRules.Kind.FILLED -> "Filled"
                BazaarOrderRules.Kind.OPEN -> "Open"
                BazaarOrderRules.Kind.EXPIRED -> "Expired"
            }
            val sold = if (allSetting.value()) " ${count(row.order.filled)}/${count(row.order.amount)}" else ""
            val name = if (row.order.name.length > NAME_CHARS) row.order.name.take(NAME_CHARS - 1) + "…" else row.order.name
            out += HudLine("$label ${row.order.side} $name$sold${row.detail}", color)
        }
        if (rows.size > MAX_ROWS) out += HudLine("+${rows.size - MAX_ROWS} more", 0xFF888888.toInt())
        return out
    }

    /** Outbid and matched rows always; every order with [allSetting]. */
    private fun shown(): List<Row> = if (allSetting.value()) rows
    else rows.filter { it.kind == BazaarOrderRules.Kind.OUTBID || it.kind == BazaarOrderRules.Kind.MATCHED }

    private fun count(n: Int): String = String.format(Locale.ROOT, "%,d", n)

    private fun coins(v: Double): String =
        if (Math.abs(v) < 1000) String.format(Locale.ROOT, "%.1f", v).removeSuffix(".0") else CoinFormat.coins(v)

    private fun setOrders(list: List<Order>) {
        orders = if (shardNames.isEmpty()) list else list.map { BazaarOrderRules.withShardId(it, shardNames) }
        dirty = true
        lastFetch = -1L
    }

    // Gson can leave non-null fields null when the file was hand-edited; the null checks drop those rows.
    @Suppress("SENSELESS_COMPARISON")
    private fun orders(): List<Order> = orders
        ?: (path()?.let { ClientJsonFile.read(it, Saved::class.java) }?.orders?.filterNotNull()?.filter { it.side != null && it.name != null }
            ?: emptyList()).also { orders = it }

    private fun save() {
        if (!dirty) return
        val path = path() ?: return
        ClientJsonFile.writeAsync(path, ClientJsonFile.GSON.toJson(Saved(orders())))
        dirty = false
    }

    private fun path(): Path? = ModPaths.fileOrNull("bazaar-orders.json")

    private class Saved(val orders: List<Order?>?)

    companion object {
        private const val PLAYER_SLOTS = 36
        private const val PRODUCT_SLOT = 13
        private const val MIN_LOADED = 10
        private const val MAX_ROWS = 10
        private const val NAME_CHARS = 18
        private val RED = 0xFFFF5555.toInt()
        private val YELLOW = 0xFFFFFF55.toInt()
        private val GREEN = 0xFF55FF55.toInt()
        private val GREY = 0xFFAAAAAA.toInt()
        private val OUTBID_FILL = 0x80FF3030.toInt()

        private val refreshSetting = NumberSetting("Refresh (s)", 20f, 120f, 20f, true)
        private val gapSetting = BooleanSetting("Show Outbid Amount", true)
        private val allSetting = BooleanSetting("Show All Orders", false)
        private val titleSetting = BooleanSetting("Title", true)
        private val soundSetting = BooleanSetting("Sound", true)
        private val chatSetting = BooleanSetting("Chat Message", true)
        private val matchedSetting = BooleanSetting("Alert When Matched", true)
        private val menuHighlightSetting = BooleanSetting("Highlight Outbid In Orders Menu", true)
        private val backgroundSetting = BooleanSetting("Background", true)

        @JvmField
        val INSTANCE = BazaarModule()
    }
}
