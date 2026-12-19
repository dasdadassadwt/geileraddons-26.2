package geiler.addons.client.module.impl

import geiler.addons.client.bazaar.BazaarMenus
import geiler.addons.client.bazaar.BazaarOrderRules
import geiler.addons.client.bazaar.BazaarOrderRules.Order
import geiler.addons.client.bazaar.BazaarOrderRules.Side
import geiler.addons.client.bazaar.BazaarOrderRules.State
import geiler.addons.client.inventory.EquipmentRules
import geiler.addons.client.itemlist.ItemListRepository
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.hud.HudLine
import geiler.addons.client.hud.TextLinesPanel
import geiler.addons.client.hud.TitleAlertStack
import geiler.addons.client.hunting.ShardPriceFeed
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleAction
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.module.SettingGroup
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
import net.minecraft.world.item.Items
import java.nio.file.Path
import java.util.Locale

/**
 * Bazaar: a small panel listing only your buy orders and sell offers that are outbid or matched, and a title, sound
 * and chat line when one becomes so. Orders come from the Bazaar chat lines and are corrected every time the orders
 * menu is open; the book top comes from Hypixel's public bazaar endpoint through [ShardPriceFeed], refreshed every
 * [refreshSetting] seconds while orders are tracked. Saved in `bazaar-orders.json`.
 */
class BazaarModule private constructor(clearOrders: ModuleAction) : Module(
    "Bazaar",
    "Shows a small panel and a title when one of your bazaar buy orders or sell offers is outbid or matched.",
    Category.MISCELLANEOUS,
    false,
    *spec.settings.toTypedArray(),
    clearOrders,
) {
    private val refreshSetting = spec.slider("refresh")
    private val gapSetting = spec.toggle("gap")
    private val allSetting = spec.toggle("all")
    private val maxRowsSetting = spec.slider("maxRows")
    private val titleSetting = spec.toggle("title")
    private val soundSetting = spec.toggle("sound")
    private val chatSetting = spec.toggle("chat")
    private val matchedSetting = spec.toggle("matched")
    private val menuHighlightSetting = spec.toggle("menuHighlight")
    private val backgroundSetting = spec.toggle("background")

    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 200L, 300)
    private var orders: List<Order>? = null
    private val ordersByProfile = LinkedHashMap<String, List<Order>>()
    private var currentProfile: String? = null
    private val states = HashMap<String, State>()
    private var rows: List<Row> = emptyList()
    private var dirty = false
    private var pageId: String? = null
    private var pageName: String? = null
    private var confirmSide: Side? = null
    private var confirmPrice: Double = 0.0
    private var confirmAtMs: Long = 0L
    private var lastMenuSig: String? = null
    private var pendingMenuSig: String? = null
    private var pendingMenuTicks = 0
    private var lastFetch = -1L
    private var alerts = 0
    private var shardNames: Map<String, String> = emptyMap()
    private var fallbackIds: Map<String, String> = emptyMap()
    private var fallbackSource: ItemListRepository.Compiled? = null
    private var menuSlots: Map<Int, Order> = emptyMap()
    private var menuHighlighted = -1

    private class Row(val order: Order, val kind: BazaarOrderRules.Kind, val detail: String)

    val hud = TextLinesPanel(
        "bazaar_orders", "Bazaar", this, { SkyblockItems.inSkyblock() && shown().isNotEmpty() }, ::lines,
        listOf(
            HudLine("Bazaar", 0xFFFFAA00.toInt()),
            HudLine("Outbid BUY Enchanted Diamond +0.3 coins, 640x in 3 orders", RED),
            HudLine("Matched SELL Hyperion", YELLOW),
        ),
        background = { backgroundSetting.value() },
        fixedCorner = true,
        titleStyle = true,
    )

    init {
        group(*spec.groups.toTypedArray(), SettingGroup("Data", null, false, listOf(clearOrders), emptyList()))
    }

    override fun onEnable() {
        clearTransientState()
        states.clear()
        rows = emptyList()
        lastFetch = -1L
        diagnostics.enable("orders=${orders().size} refreshS=${refreshSetting.intValue()} maxRows=${maxRowsSetting.intValue()} matched=${matchedSetting.value()} background=${backgroundSetting.value()}")
    }

    override fun onDisable() {
        save()
        ShardPriceFeed.clearProducts()
        clearTransientState()
        rows = emptyList()
        diagnostics.event("DISABLE orders=${orders().size} alerts=$alerts")
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        clearTransientState()
    }

    private fun clearMenuState() {
        lastMenuSig = null
        pendingMenuSig = null
        pendingMenuTicks = 0
        menuSlots = emptyMap()
        menuHighlighted = -1
    }

    private fun clearTransientState() {
        clearMenuState()
        pageId = null
        pageName = null
        confirmSide = null
        confirmPrice = 0.0
        confirmAtMs = 0L
    }

    private fun clearSavedOrders() {
        orders()
        setOrders(emptyList())
        states.clear()
        rows = emptyList()
        ShardPriceFeed.clearProducts()
        save()
        diagnostics.event("CLEAR_SAVED profile=${currentProfile ?: "default"}")
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        if (!SkyblockItems.inSkyblock()) {
            clearTransientState()
            ShardPriceFeed.clearProducts()
            return
        }
        val now = System.currentTimeMillis()
        loadCatalogs()
        readScreen()
        val list = orders()
        val ids = list.filter { !it.full }.mapNotNull { it.productId }
        if (ids.isNotEmpty()) {
            val grew = ShardPriceFeed.wantProducts(ids, refreshSetting.intValue() * 1000L, now)
            ShardPriceFeed.tick(now, true, grew)
        } else {
            ShardPriceFeed.clearProducts()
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
        EquipmentRules.profileId(plain)?.let { switchProfile(it) }
        if (!isEnabled()) return
        val event = BazaarOrderRules.parseChat(plain) ?: return
        val before = orders()
        val freshConfirm = confirmSide != null && System.currentTimeMillis() - confirmAtMs <= CONFIRM_MEMORY_MS
        val after = BazaarOrderRules.apply(
            before, event, pageId, pageName,
            if (freshConfirm) confirmSide else null,
            if (freshConfirm) confirmPrice else 0.0,
        )
        if (event is BazaarOrderRules.ChatEvent.Setup && freshConfirm) {
            confirmSide = null
            confirmPrice = 0.0
            confirmAtMs = 0L
        }
        diagnostics.event("CHAT ${event.javaClass.simpleName} changed=${after != before} orders=${after.size} line=${plain.take(120)}")
        if (after != before) setOrders(after)
    }

    private fun switchProfile(profile: String) {
        if (profile == currentProfile) return
        val prevProfile = currentProfile
        val current = orders()
        prevProfile?.let { ordersByProfile[it] = current }
        currentProfile = profile
        // On first profile detection of a session, keep already-loaded orders if this profile has no saved entry yet.
        val next = ordersByProfile[profile] ?: if (prevProfile == null) current.also { ordersByProfile[profile] = it } else emptyList()
        orders = next
        if (next != current) {
            states.clear()
            rows = emptyList()
            lastFetch = -1L
            clearTransientState()
        }
        diagnostics.event("PROFILE id=$profile orders=${next.size}")
    }

    /** Remembers the product page (for the id of a new order) and takes the orders menu as the truth once stable. */
    private fun readScreen() {
        val mc = Minecraft.getInstance()
        val screen = mc.gui.screen() as? AbstractContainerScreen<*>
        if (screen == null) {
            clearMenuState()
            return
        }
        val title = screen.title.string.trim()
        val playerInv = mc.player?.inventory
        val chestSlots = screen.menu.slots.filter { it.container !== playerInv }
        val items = chestSlots.map { it.item }
        val names = items.map { SkyblockItems.realName(it) }
        if (BazaarOrderRules.isOrdersMenu(title)) {
            if (!BazaarMenus.isOrdersMenuLoaded(names, items.count { !it.isEmpty }, MIN_LOADED)) return
            val bySlot = LinkedHashMap<Int, Order>()
            chestSlots.forEach { slot ->
                val stack = slot.item
                if (stack.isEmpty || bySlot.size >= BazaarOrderRules.MAX_ORDERS) return@forEach
                val order = BazaarOrderRules.parseMenuItem(SkyblockItems.realName(stack), SkyblockItems.loreLines(stack), productId(stack))
                if (order != null) bySlot[slot.index] = order
            }
            val parsed = bySlot.values.map { BazaarOrderRules.withResolvedId(it, shardNames, fallbackIds) }
            val sig = parsed.joinToString(";") { BazaarOrderRules.key(it) + "/" + it.filled }
            if (sig == lastMenuSig) {
                pendingMenuSig = null
                pendingMenuTicks = 0
                menuSlots = bySlot.mapValues { BazaarOrderRules.withResolvedId(it.value, shardNames, fallbackIds) }
                return
            }
            if (sig == pendingMenuSig) {
                pendingMenuTicks++
            } else {
                pendingMenuSig = sig
                pendingMenuTicks = 1
            }
            if (pendingMenuTicks < STABLE_MENU_TICKS) return
            lastMenuSig = sig
            pendingMenuSig = null
            pendingMenuTicks = 0
            menuSlots = bySlot.mapValues { BazaarOrderRules.withResolvedId(it.value, shardNames, fallbackIds) }
            diagnostics.event("MENU title=$title orders=${parsed.size} noId=${parsed.count { it.productId == null }}")
            setOrders(parsed)
            lastFetch = -1L
            return
        }
        // null, not "": an orders menu with no orders has an empty signature and must still clear the list.
        clearMenuState()
        // Capture exact unit price from Confirm Buy Order / Confirm Sell Offer before Setup chat fires (which is post-tax for sells).
        val cSide = BazaarOrderRules.confirmSide(title)
        if (cSide != null) {
            val price = items.firstNotNullOfOrNull { stack ->
                if (stack.isEmpty) null else BazaarOrderRules.parseConfirmPrice(SkyblockItems.loreLines(stack))
            }
            if (price != null) {
                confirmSide = cSide
                confirmPrice = price
                confirmAtMs = System.currentTimeMillis()
            }
        }
        // Only the main Bazaar category menu's "Manage Orders" reflects all orders; product pages show only that item's orders.
        if (title.startsWith("Bazaar ➜")) {
            val manageIndex = names.indexOfFirst { it.trim() == "Manage Orders" }
            if (manageIndex >= 0 && orders().isNotEmpty()) {
                val lore = SkyblockItems.loreLines(items[manageIndex])
                if (BazaarOrderRules.saysNoOrders(lore)) {
                    diagnostics.event("MANAGE_ORDERS empty title=$title cleared=${orders().size} lore=${lore.joinToString("|").take(120)}")
                    setOrders(emptyList())
                }
            }
        }
        if (items.size > PRODUCT_SLOT && BazaarMenus.isBazaar(title, names) && !title.startsWith("Bazaar ➜")) {
            val product = items[PRODUCT_SLOT]
            val realName = SkyblockItems.realName(product).trim()
            val id = productId(product) ?: return
            if (id != pageId) diagnostics.event("PAGE id=$id name=${realName.take(40)}")
            pageId = id
            pageName = realName
        }
    }

    /** Red fill and outline on each outbid order in the orders menu (drawn before the items). */
    fun drawSlotHighlights(graphics: GuiGraphicsExtractor, slots: List<Slot>) {
        if (!isEnabled() || !menuHighlightSetting.value() || menuSlots.isEmpty()) return
        val mc = Minecraft.getInstance()
        val screen = mc.gui.screen() as? AbstractContainerScreen<*> ?: return
        if (!BazaarOrderRules.isOrdersMenu(screen.title.string)) return
        val playerInv = mc.player?.inventory
        val outbid = BazaarOrderRules.outbidSlots(menuSlots, states)
        for (i in outbid) {
            val slot = slots.getOrNull(i) ?: continue
            if (slot.container === playerInv) continue
            graphics.fill(slot.x, slot.y, slot.x + 16, slot.y + 16, OUTBID_FILL)
            graphics.outline(slot.x - 1, slot.y - 1, 18, 18, RED)
        }
        if (outbid.size != menuHighlighted) {
            menuHighlighted = outbid.size
            diagnostics.event("MENU_HIGHLIGHT outbid=${outbid.size} slots=${outbid.sorted().joinToString(",")} tracked=${menuSlots.size}")
        }
    }

    /** Loads shard names and the NEU display-name -> bazaar-id table off-thread once available. */
    private fun loadCatalogs() {
        var resolved = false
        if (shardNames.isEmpty()) {
            val cat = geiler.addons.client.hunting.AttributeShards.catalog()
            if (cat != null) {
                shardNames = cat.bazaarByDisplayName
                diagnostics.event("SHARDS names=${shardNames.size}")
                resolved = true
            }
        }
        val compiled = ItemListRepository.compiled
        if (compiled != null && compiled !== fallbackSource) {
            fallbackSource = compiled
            fallbackIds = SkyblockItemIds.menuIds(compiled.entries).mapValues { (_, neu) -> SkyblockItemIds.priceId(neu, false) }
            resolved = true
        }
        if (resolved) {
            menuSlots = menuSlots.mapValues { BazaarOrderRules.withResolvedId(it.value, shardNames, fallbackIds) }
            val list = orders()
            val named = list.map { BazaarOrderRules.withResolvedId(it, shardNames, fallbackIds) }
            if (named != list) setOrders(named)
        }
    }

    private fun productId(stack: ItemStack): String? {
        val fromTag = SkyblockItems.readTag(stack)?.let { SkyblockItemIds.apiId(it) }
        return BazaarMenus.resolveProductId(fromTag, stack.`is`(Items.ENCHANTED_BOOK), SkyblockItems.realName(stack), shardNames, fallbackIds)
    }

    private fun evaluate(list: List<Order>) {
        val prices = ShardPriceFeed.prices()
        val next = ArrayList<Row>()
        val seen = HashSet<String>()
        val occurrences = HashMap<String, Int>()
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
            currentProfile?.let { ordersByProfile[it] = updated }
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
            val baseKey = BazaarOrderRules.key(order)
            val occ = (occurrences[baseKey] ?: 0).also { occurrences[baseKey] = it + 1 }
            val key = BazaarOrderRules.stateKey(order, occ)
            seen += key
            val old = states.put(key, state)
            // Keep baseKey reflecting OUTBID if any duplicate at this key is outbid, so menu highlighting stays accurate.
            if (occ > 0 && state == State.OUTBID && states[baseKey] != State.OUTBID) {
                states[baseKey] = State.OUTBID
                seen += baseKey
            }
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
        val limit = maxRowsSetting.intValue()
        for (row in rows.take(BazaarOrderRules.shownCount(rows.size, limit))) {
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
        val hidden = BazaarOrderRules.hiddenCount(rows.size, limit)
        if (hidden > 0) out += HudLine("+$hidden more", 0xFF888888.toInt())
        return out
    }

    /** Outbid and matched rows always; every order with [allSetting]. */
    private fun shown(): List<Row> = if (allSetting.value()) rows
    else rows.filter { it.kind == BazaarOrderRules.Kind.OUTBID || it.kind == BazaarOrderRules.Kind.MATCHED }

    private fun count(n: Int): String = String.format(Locale.ROOT, "%,d", n)

    private fun coins(v: Double): String =
        if (Math.abs(v) < 1000) String.format(Locale.ROOT, "%.1f", v).removeSuffix(".0") else CoinFormat.coins(v)

    private fun setOrders(list: List<Order>) {
        val resolved = if (shardNames.isEmpty() && fallbackIds.isEmpty()) list else list.map { BazaarOrderRules.withResolvedId(it, shardNames, fallbackIds) }
        orders = resolved
        currentProfile?.let { ordersByProfile[it] = resolved }
        dirty = true
        lastFetch = -1L
    }

    // Gson can leave non-null fields null when the file was hand-edited; the null checks drop those rows.
    @Suppress("SENSELESS_COMPARISON")
    private fun cleanOrders(raw: List<Order?>?): List<Order> =
        raw?.filterNotNull()?.filter { it.side != null && it.name != null } ?: emptyList()

    private fun orders(): List<Order> {
        orders?.let { return it }
        val saved = path()?.let { ClientJsonFile.read(it, Saved::class.java) }
        saved?.byProfile?.forEach { (profile, list) ->
            if (profile != null) ordersByProfile[profile] = cleanOrders(list)
        }
        val initial = currentProfile?.let { ordersByProfile[it] } ?: cleanOrders(saved?.orders)
        orders = initial
        return initial
    }

    private fun save() {
        if (!dirty) return
        val path = path() ?: return
        if (ClientJsonFile.isLoadFailed(path)) return
        val current = orders()
        currentProfile?.let { ordersByProfile[it] = current }
        val profiles = if (ordersByProfile.isEmpty()) null else LinkedHashMap(ordersByProfile)
        ClientJsonFile.writeAsync(path, ClientJsonFile.GSON.toJson(Saved(current, profiles)))
        dirty = false
    }

    private fun path(): Path? = ModPaths.fileOrNull("bazaar-orders.json")

    private class Saved(val orders: List<Order?>?, val byProfile: Map<String, List<Order?>?>? = null)

    companion object {
        private const val PRODUCT_SLOT = 13
        private const val MIN_LOADED = 10
        private const val STABLE_MENU_TICKS = 2
        private const val CONFIRM_MEMORY_MS = 10_000L
        private const val NAME_CHARS = 18
        private val RED = 0xFFFF5555.toInt()
        private val YELLOW = 0xFFFFFF55.toInt()
        private val GREEN = 0xFF55FF55.toInt()
        private val GREY = 0xFFAAAAAA.toInt()
        private val OUTBID_FILL = 0x80FF3030.toInt()

        private val spec = ModuleSettingsSpec.of("Bazaar")

        @JvmField
        val INSTANCE: BazaarModule = BazaarModule(
            ModuleAction("Clear Saved Orders", "Clears locally cached Bazaar orders until the orders menu is opened again.") {
                INSTANCE.clearSavedOrders()
            },
        )
    }
}
