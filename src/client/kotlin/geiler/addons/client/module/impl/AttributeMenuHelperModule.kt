package geiler.addons.client.module.impl

import geiler.addons.client.hud.PanelStyle
import geiler.addons.client.hunting.AttributeMenuRules
import geiler.addons.client.hunting.AttributeShards
import geiler.addons.client.hunting.HuntingMenuPages
import geiler.addons.client.hunting.MenuSidePanel
import geiler.addons.client.hunting.ShardIcons
import geiler.addons.client.hunting.ShardPriceFeed
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.profit.ProfitRules
import geiler.addons.client.utility.CoinFormat
import geiler.addons.client.utility.SkyblockItems
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import java.util.IdentityHashMap

/**
 * Attribute Menu helper: the shards and coins to the next level, to max and to unlock on every attribute's tooltip,
 * and a side panel (profit tracker look, shard skulls) with the cheapest ones of one list across visited pages (or the
 * open page), with cycling List and Pages links.
 * Shard prices are fetched while the module is on, so the numbers are there the moment the menu opens.
 */
class AttributeMenuHelperModule private constructor() : Module(
    "Attribute Menu Helper",
    "Shows shard costs to the next level, max and unlock in the Attribute Menu, with cheapest lists and in-menu toggles.",
    Category.HUNTING,
    false,
    *spec.settings.toTypedArray(),
) {
    private val panelSetting = spec.toggle("panel")
    private val tooltipSetting = spec.toggle("tooltip")
    private val rowsSetting = spec.slider("rows")
    private val listSetting = spec.choice("list")
    private val scopeSetting = spec.choice("scope")
    private val diagnostics = moduleDiagnostics(Category.HUNTING, 8, 200L, 300)
    private val readings = IdentityHashMap<ItemStack, AttributeMenuRules.Reading?>()
    private val pages = HuntingMenuPages<AttributeMenuRules.Reading> { it.shardId }
    private val panel = MenuSidePanel()
    private var catalog: Map<String, Pair<String, String>> = emptyMap() // shard id (C1) -> bazaar id, rarity
    private var costs: Map<String, List<Int>> = emptyMap()
    private var menuOpen = false
    private var rows: List<AttributeMenuRules.Row> = emptyList()
    private var panelRows: List<PanelStyle.Row> = emptyList()
    private var opens = 0
    private var unread = 0

    override fun onEnable() {
        readings.clear()
        pages.clear()
        panel.resetScroll()
        panel.hide()
        menuOpen = false
        rows = emptyList()
        panelRows = emptyList()
        diagnostics.enable(
            "panel=${panelSetting.value()} tooltip=${tooltipSetting.value()} rows=${rowsSetting.intValue()} " +
                "scope=${scopeSetting.value()} list=${listSetting.value()}",
        )
    }

    override fun onDisable() {
        readings.clear()
        pages.clear()
        panel.resetScroll()
        panel.hide()
        menuOpen = false
        rows = emptyList()
        panelRows = emptyList()
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        readings.clear()
        pages.clear()
        panel.resetScroll()
        panel.hide()
        menuOpen = false
        rows = emptyList()
        panelRows = emptyList()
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
            if (open) opens++ else panel.hide()
            diagnostics.event("MENU ${if (open) "OPENED" else "CLOSED"} opens=$opens")
        }
        if (open && screen != null) {
            pages.update(screen.title.string, readPageReadings(screen))
            rebuildRows()
        } else {
            rows = emptyList()
            panelRows = emptyList()
        }
        diagnostics.statusOnChange {
            "menuOpen=$menuOpen opens=$opens scope=${scopeSetting.value()} pages=${pages.visitedCount()}/${pages.knownTotal} " +
                "rows=${rows.size} priced=${rows.count { it.priced }} unread=$unread " +
                "catalog=${catalog.size} prices=${ShardPriceFeed.status(System.currentTimeMillis())}"
        }
    }

    private fun loadCatalog() {
        val cat = AttributeShards.catalog() ?: return
        costs = cat.levellingCosts
        catalog = cat.byShardId.mapValues { (_, entry) -> entry.bazaarName to entry.rarity }
        diagnostics.event("CATALOG attributes=${catalog.size} rarities=${costs.size}")
    }

    private fun reading(stack: ItemStack): AttributeMenuRules.Reading? =
        readings.getOrPut(stack) { AttributeMenuRules.read(stack.hoverName.string, SkyblockItems.loreLines(stack)) }

    private fun row(reading: AttributeMenuRules.Reading): AttributeMenuRules.Row {
        val entry = catalog[reading.shardId]
        val rarity = entry?.second ?: reading.rarity
        return AttributeMenuRules.row(reading, entry?.first, costs[rarity].orEmpty(), entry?.let { ShardPriceFeed.prices()[it.first] }, rarity)
    }

    private fun readPageReadings(screen: AbstractContainerScreen<*>): List<AttributeMenuRules.Reading> {
        var missed = 0
        val list = ArrayList<AttributeMenuRules.Reading>()
        // The chest part only (the player inventory follows it); Hypixel's menu is six rows.
        for (slot in screen.menu.slots.take(54)) {
            if (slot.item.isEmpty) continue
            val read = reading(slot.item)
            if (read == null) {
                if (SkyblockItems.loreLines(slot.item).any { it.startsWith("Source:") }) missed++
                continue
            }
            list.add(read)
        }
        if (missed != unread) {
            unread = missed
            if (missed > 0) diagnostics.event("UNREAD items=$missed (Source line did not match)")
        }
        return list
    }

    private fun rebuildRows() {
        val source = if (scopeSetting.value() == SCOPE_ALL) pages.allItems() else pages.currentItems()
        rows = source.map(::row)
        val list = listSetting.value()
        panelRows = AttributeMenuRules.cheapest(rows, list, rowsSetting.intValue()).map {
            PanelStyle.Row(
                amount = "${AttributeMenuRules.shards(it, list)}x",
                name = it.reading.name,
                argb = MenuSidePanel.rarityArgb(it.rarity),
                value = CoinFormat.coins(if (list == AttributeMenuRules.LIST_MAX) it.maxCoins else it.nextCoins),
                icon = ShardIcons.icon(it.bazaarId ?: it.reading.shardId, it.reading.shardName),
            )
        }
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
        lines.add(Component.literal("§7$nextLabel: §f${r.next} §7shards" + if (r.priced) " §6${CoinFormat.coins(r.nextCoins)}" else price))
        lines.add(Component.literal("§7To max: §f${r.max} §7shards" + if (r.priced) " §6${CoinFormat.coins(r.maxCoins)}" else ""))
        if (read.syphonLeft == null) lines.add(Component.literal("§8No Syphon line: assumes no shards into this level."))
    }

    fun render(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        if (!isEnabled() || !menuOpen || !panelSetting.value() || rows.isEmpty()) {
            panel.hide()
            return
        }
        val list = listSetting.value()
        val allPages = scopeSetting.value() == SCOPE_ALL
        val footer = ArrayList<String>(2)
        if (panelRows.isEmpty()) footer += "§7" + if (ShardPriceFeed.hasPrices()) "No priced attributes" else "Loading shard prices..."
        footer += "§7" + when {
            !allPages -> "This page only"
            pages.knownTotal > 1 && !pages.hasAllPages() -> "Pages ${pages.visitedCount()}/${pages.knownTotal} (open other pages)"
            pages.knownTotal > 1 -> "All ${pages.knownTotal} pages"
            else -> "Page 1"
        }
        val pagesValue = if (allPages && pages.knownTotal > 1) "$SCOPE_ALL (${pages.visitedCount()}/${pages.knownTotal})" else scopeSetting.value()
        val links = listOf(
            PanelStyle.Link("List: ", list, ACTION_LIST, "Click for ${ProfitRules.next(LISTS, list)}"),
            PanelStyle.Link("Pages: ", pagesValue, ACTION_PAGES, "Click for ${if (allPages) SCOPE_THIS else SCOPE_ALL}"),
        )
        panel.render(screen, graphics, mouseX, mouseY, "Cheapest $list", panelRows, footer, links)
    }

    fun onMouseClick(mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (!isEnabled() || !menuOpen || !panelSetting.value()) return false
        return panel.onMouseClick(mouseX, mouseY, button) { action ->
            when (action) {
                ACTION_LIST -> {
                    listSetting.setValue(ProfitRules.next(LISTS, listSetting.value()))
                    panel.resetScroll()
                    rebuildRows()
                    true
                }
                ACTION_PAGES -> {
                    scopeSetting.setValue(if (scopeSetting.value() == SCOPE_ALL) SCOPE_THIS else SCOPE_ALL)
                    panel.resetScroll()
                    rebuildRows()
                    true
                }
                else -> false
            }
        }
    }

    fun onMouseScroll(mouseX: Double, mouseY: Double, vertical: Double): Boolean {
        if (!isEnabled() || !menuOpen || !panelSetting.value()) return false
        return panel.onMouseScroll(mouseX, mouseY, vertical)
    }

    companion object {
        private const val SCOPE_ALL = "All Pages"
        private const val SCOPE_THIS = "This Page"
        private const val ACTION_LIST = "list"
        private const val ACTION_PAGES = "pages"
        private val LISTS = listOf(AttributeMenuRules.LIST_NEXT, AttributeMenuRules.LIST_MAX, AttributeMenuRules.LIST_UNLOCK)

        private val spec = ModuleSettingsSpec.of("Attribute Menu Helper")

        @JvmField
        val INSTANCE = AttributeMenuHelperModule()

        init {
            ItemTooltipCallback.EVENT.register { stack, _, _, lines -> INSTANCE.onTooltip(stack, lines) }
            ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
                if (screen is AbstractContainerScreen<*>) {
                    ScreenEvents.afterForeground(screen).register { _, graphics, mouseX, mouseY, _ ->
                        INSTANCE.render(screen, graphics, mouseX, mouseY)
                    }
                    ScreenMouseEvents.allowMouseClick(screen).register { _, event ->
                        !INSTANCE.onMouseClick(event.x(), event.y(), event.button())
                    }
                    ScreenMouseEvents.allowMouseScroll(screen).register { _, x, y, _, vertical ->
                        !INSTANCE.onMouseScroll(x, y, vertical)
                    }
                }
            }
        }
    }
}
