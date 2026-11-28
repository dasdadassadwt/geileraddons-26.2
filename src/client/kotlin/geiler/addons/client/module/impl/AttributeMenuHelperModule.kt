package geiler.addons.client.module.impl

import com.google.gson.JsonObject
import geiler.addons.client.access.AbstractContainerScreenAccess
import geiler.addons.client.hunting.AttributeMenuRules
import geiler.addons.client.hunting.ShardPriceFeed
import geiler.addons.client.hunting.ShardValue
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.profileviewer.PvConstants
import geiler.addons.client.utility.SkyblockItems
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import java.util.IdentityHashMap
import java.util.Locale

/**
 * Attribute Menu helper: the shards and coins to the next level, to max and to unlock on every attribute's tooltip,
 * and a side panel with the cheapest ones on the open page. Shard prices are fetched while the module is on, so the
 * numbers are there the moment the menu opens.
 */
class AttributeMenuHelperModule private constructor() : Module(
    "Attribute Menu Helper",
    "Shows shard costs to the next level, max and unlock in the Attribute Menu, with the cheapest ones beside it.",
    Category.HUNTING,
    false,
    panelSetting, tooltipSetting, rowsSetting,
) {
    private val diagnostics = ModuleDiagnostics(Category.HUNTING, { name() }, 8, 200L, 300)
    private val readings = IdentityHashMap<ItemStack, AttributeMenuRules.Reading?>()
    private var catalog: Map<String, Pair<String, String>> = emptyMap() // shard id (C1) -> bazaar id, rarity
    private var costs: Map<String, List<Int>> = emptyMap()
    private var menuOpen = false
    private var rows: List<AttributeMenuRules.Row> = emptyList()
    private var opens = 0
    private var unread = 0

    override fun onEnable() {
        readings.clear()
        menuOpen = false
        rows = emptyList()
        diagnostics.enable("panel=${panelSetting.value()} tooltip=${tooltipSetting.value()} rows=${rowsSetting.intValue()}")
    }

    override fun onDisable() {
        readings.clear()
        rows = emptyList()
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        if (catalog.isEmpty()) loadCatalog()
        // Prices stay fresh while the module is on so the menu never waits for them.
        val grew = catalog.isNotEmpty() && ShardPriceFeed.extraWanted(catalog.values.map { it.first })
        ShardPriceFeed.tick(System.currentTimeMillis(), true, grew)
        readings.clear()
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*>
        val open = screen != null && AttributeMenuRules.isMenu(screen.title.string)
        if (open != menuOpen) {
            menuOpen = open
            if (open) opens++
            diagnostics.event("MENU ${if (open) "OPENED" else "CLOSED"} opens=$opens")
        }
        rows = if (open) buildRows(screen) else emptyList()
        diagnostics.statusOnChange {
            "menuOpen=$menuOpen opens=$opens rows=${rows.size} priced=${rows.count { it.priced }} unread=$unread " +
                "catalog=${catalog.size} prices=${ShardPriceFeed.status(System.currentTimeMillis())}"
        }
    }

    private fun loadCatalog() {
        val json = PvConstants.get("attribute_shards") ?: return
        val levelling = json.getAsJsonObject("attribute_levelling") ?: return
        costs = levelling.entrySet().associate { (rarity, list) ->
            rarity.uppercase(Locale.ROOT) to (if (list.isJsonArray) list.asJsonArray.map { it.asInt } else emptyList())
        }
        val out = HashMap<String, Pair<String, String>>()
        json.getAsJsonArray("attributes")?.forEach { e ->
            val a = e.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
            val id = a.text("shardId") ?: return@forEach
            val bazaar = a.text("bazaarName") ?: return@forEach
            out[id] = bazaar to (a.text("rarity") ?: "COMMON")
        }
        catalog = out
        diagnostics.event("CATALOG attributes=${out.size} rarities=${costs.size}")
    }

    private fun JsonObject.text(key: String): String? = get(key)?.takeIf { it.isJsonPrimitive }?.asString

    private fun reading(stack: ItemStack): AttributeMenuRules.Reading? =
        readings.getOrPut(stack) { AttributeMenuRules.read(stack.hoverName.string, SkyblockItems.loreLines(stack)) }

    private fun row(reading: AttributeMenuRules.Reading): AttributeMenuRules.Row {
        val entry = catalog[reading.shardId]
        val rarity = entry?.second ?: reading.rarity
        return AttributeMenuRules.row(reading, entry?.first, costs[rarity].orEmpty(), entry?.let { ShardPriceFeed.prices()[it.first] })
    }

    private fun buildRows(screen: AbstractContainerScreen<*>): List<AttributeMenuRules.Row> {
        var missed = 0
        val list = ArrayList<AttributeMenuRules.Row>()
        // The chest part only (the player inventory follows it); Hypixel's menu is six rows.
        for (slot in screen.menu.slots.take(54)) {
            if (slot.item.isEmpty) continue
            val read = reading(slot.item)
            if (read == null) {
                if (SkyblockItems.loreLines(slot.item).any { it.startsWith("Source:") }) missed++
                continue
            }
            list.add(row(read))
        }
        if (missed != unread) {
            unread = missed
            if (missed > 0) diagnostics.event("UNREAD items=$missed (Source line did not match)")
        }
        return list
    }

    fun onTooltip(stack: ItemStack, lines: MutableList<Component>) {
        if (!isEnabled() || !menuOpen || !tooltipSetting.value() || stack.isEmpty) return
        val read = reading(stack) ?: return
        val r = row(read)
        lines.add(Component.literal(" "))
        if (r.next == null) {
            lines.add(Component.literal("§6Maxed"))
            return
        }
        val price = if (r.priced) "" else " §8(no bazaar price)"
        val nextLabel = if (read.level == 0) "To unlock" else "To level ${read.level + 1}"
        lines.add(Component.literal("§7$nextLabel: §f${r.next} §7shards" + if (r.priced) " §6${ShardValue.coins(r.nextCoins)}" else price))
        lines.add(Component.literal("§7To max: §f${r.max} §7shards" + if (r.priced) " §6${ShardValue.coins(r.maxCoins)}" else ""))
        if (read.syphonLeft == null) lines.add(Component.literal("§8No Syphon line: assumes no shards into this level."))
    }

    fun render(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor) {
        if (!isEnabled() || !menuOpen || !panelSetting.value() || rows.isEmpty()) return
        val access = screen as AbstractContainerScreenAccess
        val font = Minecraft.getInstance().font
        val limit = rowsSetting.intValue()
        val text = ArrayList<String>()
        fun section(title: String, list: List<AttributeMenuRules.Row>, coins: (AttributeMenuRules.Row) -> Double) {
            if (list.isEmpty()) return
            text += "§e$title"
            list.forEach { text += "§f${it.reading.name} §6${ShardValue.coins(coins(it))}" }
        }
        section("Cheapest next level", AttributeMenuRules.cheapestNext(rows, limit)) { it.nextCoins }
        section("Cheapest to max", AttributeMenuRules.cheapestMax(rows, limit)) { it.maxCoins }
        section("Cheapest to unlock", AttributeMenuRules.cheapestUnlock(rows, limit)) { it.nextCoins }
        if (text.isEmpty()) text += if (ShardPriceFeed.hasPrices()) "§7No priced attributes on this page" else "§7Loading shard prices..."
        text += "§8This page only"
        val width = text.maxOf { font.width(it) } + 8
        val x = (access.`geileraddons$getLeftPos`() - width - 4).coerceAtLeast(2)
        val y = access.`geileraddons$getTopPos`()
        graphics.fill(x, y, x + width, y + text.size * 10 + 6, 0xC0101018.toInt())
        text.forEachIndexed { i, line -> graphics.text(font, line, x + 4, y + 4 + i * 10, 0xFFFFFFFF.toInt(), true) }
    }

    companion object {
        private val panelSetting = BooleanSetting("Cheapest Panel", true)
        private val tooltipSetting = BooleanSetting("Tooltip Costs", true)
        private val rowsSetting = NumberSetting("Rows Per List", 1f, 10f, 3f, true)

        @JvmField
        val INSTANCE = AttributeMenuHelperModule()

        init {
            ItemTooltipCallback.EVENT.register { stack, _, _, lines -> INSTANCE.onTooltip(stack, lines) }
            ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
                if (screen is AbstractContainerScreen<*>) {
                    ScreenEvents.afterForeground(screen).register { _, graphics, _, _, _ -> INSTANCE.render(screen, graphics) }
                }
            }
        }
    }
}
