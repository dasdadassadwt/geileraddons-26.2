package geiler.addons.client.module.impl

import geiler.addons.client.access.AbstractContainerScreenAccess
import geiler.addons.client.hud.PanelStyle
import geiler.addons.client.hunting.AttributeShards
import geiler.addons.client.hunting.HuntingBoxValueRules
import geiler.addons.client.hunting.HuntingMenuPages
import geiler.addons.client.hunting.MenuSidePanel
import geiler.addons.client.hunting.ShardIcons
import geiler.addons.client.hunting.ShardPriceFeed
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.utility.CoinFormat
import geiler.addons.client.utility.SkyblockItems
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen

/**
 * Hunting Box value: a scrollable panel beside the Hunting Box listing shards across visited pages
 * (or the open page) with their skull, owned count and bazaar value (sell side, after tax), in the profit tracker
 * look with cycling Price and Pages links.
 */
class HuntingBoxValueModule private constructor() : Module(
    "Hunting Box Value",
    "Lists Hunting Box shards across visited pages with rarity colors, scrolling, and bazaar value.",
    Category.HUNTING,
    false,
    *spec.settings.toTypedArray(),
) {
    private val offersSetting = spec.toggle("offers")
    private val iconsSetting = spec.toggle("icons")
    private val scopeSetting = spec.choice("scope")
    private val diagnostics = moduleDiagnostics(Category.HUNTING, 8, 200L, 300)
    private val pages = HuntingMenuPages<HuntingBoxValueRules.Entry> { it.shardId }
    private val panel = MenuSidePanel()
    private val hold = HuntingBoxValueRules.SlotHold()
    private var lastTitle = ""
    private var lastSlots: List<HuntingBoxValueRules.Entry?> = emptyList()
    private var bazaarIds: Map<String, String> = emptyMap() // shard id (U69) -> bazaar id
    private var rarities: Map<String, String> = emptyMap() // shard id (U69) -> rarity
    private var boxOpen = false
    private var rows: List<HuntingBoxValueRules.Row> = emptyList()
    private var panelRows: List<PanelStyle.Row> = emptyList()
    private var opens = 0

    override fun onEnable() {
        boxOpen = false
        rows = emptyList()
        panelRows = emptyList()
        pages.clear()
        hold.clear()
        lastTitle = ""
        panel.resetScroll()
        panel.hide()
        diagnostics.enable("offers=${offersSetting.value()} scope=${scopeSetting.value()}")
    }

    override fun onDisable() {
        boxOpen = false
        rows = emptyList()
        panelRows = emptyList()
        pages.clear()
        hold.clear()
        lastTitle = ""
        panel.resetScroll()
        panel.hide()
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        boxOpen = false
        rows = emptyList()
        panelRows = emptyList()
        pages.clear()
        hold.clear()
        lastTitle = ""
        panel.resetScroll()
        panel.hide()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*>
        val open = screen != null && HuntingBoxValueRules.isBox(screen.title.string)
        if (open != boxOpen) {
            boxOpen = open
            if (open) opens++ else panel.hide()
            diagnostics.event("BOX ${if (open) "OPENED" else "CLOSED"} opens=$opens")
        }
        if (open && SkyblockItems.inSkyblock()) {
            if (bazaarIds.isEmpty()) loadIds()
            val grew = bazaarIds.isNotEmpty() && ShardPriceFeed.extraWanted(bazaarIds.values)
            ShardPriceFeed.tick(System.currentTimeMillis(), true, grew)
        }
        if (open && screen != null) {
            val title = screen.title.string
            if (title != lastTitle) {
                hold.clear()
                lastTitle = title
            }
            pages.update(title, readPageEntries(screen))
            rebuildRows()
        } else {
            rows = emptyList()
            panelRows = emptyList()
        }
        diagnostics.statusOnChange {
            "boxOpen=$boxOpen opens=$opens scope=${scopeSetting.value()} pages=${pages.visitedCount()}/${pages.knownTotal} " +
                "rows=${rows.size} priced=${rows.count { it.each > 0.0 }} " +
                "total=${CoinFormat.coins(HuntingBoxValueRules.total(rows))} ids=${bazaarIds.size} " +
                "prices=${ShardPriceFeed.status(System.currentTimeMillis())}"
        }
    }

    private fun loadIds() {
        val cat = AttributeShards.catalog() ?: return
        bazaarIds = cat.bazaarByShardId
        rarities = cat.byShardId.mapValues { (_, entry) -> entry.rarity }
        diagnostics.event("IDS shards=${bazaarIds.size}")
    }

    private fun readPageEntries(screen: AbstractContainerScreen<*>): List<HuntingBoxValueRules.Entry> {
        // The chest part only (the player inventory follows it); Hypixel's menu is six rows.
        lastSlots = screen.menu.slots.take(54).map { slot ->
            if (slot.item.isEmpty) null else HuntingBoxValueRules.read(slot.item.hoverName.string, SkyblockItems.loreLines(slot.item))
        }
        return hold.resolve(lastSlots, System.currentTimeMillis())
    }

    private fun rebuildRows() {
        val prices = ShardPriceFeed.prices()
        val offers = offersSetting.value()
        val entries = if (scopeSetting.value() == SCOPE_ALL) pages.allItems() else pages.currentItems()
        val list = entries.map { entry ->
            HuntingBoxValueRules.Row(entry, HuntingBoxValueRules.each(bazaarIds[entry.shardId]?.let { prices[it] }, offers))
        }
        rows = HuntingBoxValueRules.sorted(list)
        panelRows = rows.map { row ->
            val display = HuntingBoxValueRules.display(row)
            val entry = row.entry
            PanelStyle.Row(
                amount = display.amount,
                name = entry.name,
                argb = MenuSidePanel.rarityArgb(rarities[entry.shardId] ?: entry.rarity),
                value = display.value,
                icon = if (iconsSetting.value()) ShardIcons.icon(bazaarIds[entry.shardId] ?: entry.shardId, entry.name) else null,
            )
        }
    }

    fun render(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        if (!isEnabled() || !boxOpen || rows.isEmpty()) {
            panel.hide()
            return
        }
        val allPages = scopeSetting.value() == SCOPE_ALL
        val offers = offersSetting.value()
        val footer = ArrayList<String>(2)
        footer += if (ShardPriceFeed.hasPrices()) "Total: §6${CoinFormat.coins(HuntingBoxValueRules.total(rows))}" else "§7Loading shard prices..."
        val pageNote = when {
            !allPages -> "This page only"
            pages.knownTotal > 1 && !pages.hasAllPages() -> "Pages ${pages.visitedCount()}/${pages.knownTotal} (open other pages)"
            pages.knownTotal > 1 -> "All ${pages.knownTotal} pages"
            else -> "Page 1"
        }
        footer += "§7$pageNote, after tax"

        val pagesValue = if (allPages && pages.knownTotal > 1) "$SCOPE_ALL (${pages.visitedCount()}/${pages.knownTotal})" else scopeSetting.value()
        val links = listOf(
            PanelStyle.Link("Price: ", if (offers) PRICE_OFFER else PRICE_INSTANT, ACTION_PRICE, "Click for ${if (offers) PRICE_INSTANT else PRICE_OFFER}"),
            PanelStyle.Link("Pages: ", pagesValue, ACTION_PAGES, "Click for ${if (allPages) SCOPE_THIS else SCOPE_ALL}"),
        )
        panel.render(screen, graphics, mouseX, mouseY, "Hunting Box Value", panelRows, footer, links)
    }

    fun onMouseClick(mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (!isEnabled() || !boxOpen) return false
        if (button == 1) holdClickedSlot(mouseX, mouseY)
        return panel.onMouseClick(mouseX, mouseY, button) { action ->
            when (action) {
                ACTION_PRICE -> {
                    offersSetting.setValue(!offersSetting.value())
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

    /** A right click (or shift right click) extracts a shard: keep that slot's entry until the item shows again. */
    private fun holdClickedSlot(mouseX: Double, mouseY: Double) {
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return
        val access = screen as AbstractContainerScreenAccess
        val x = mouseX - access.`geileraddons$getLeftPos`()
        val y = mouseY - access.`geileraddons$getTopPos`()
        val slot = screen.menu.slots.take(54).indexOfFirst { x >= it.x && x < it.x + 16 && y >= it.y && y < it.y + 16 }
        if (slot < 0) return
        hold.click(slot, lastSlots.getOrNull(slot), System.currentTimeMillis())
        diagnostics.event("HOLD slot=$slot entry=${lastSlots.getOrNull(slot)?.shardId ?: "none"}")
    }

    fun onMouseScroll(mouseX: Double, mouseY: Double, vertical: Double): Boolean {
        if (!isEnabled() || !boxOpen) return false
        return panel.onMouseScroll(mouseX, mouseY, vertical)
    }

    companion object {
        private const val SCOPE_ALL = "All Pages"
        private const val SCOPE_THIS = "This Page"
        private const val PRICE_INSTANT = "Instant Sell"
        private const val PRICE_OFFER = "Sell Offer"
        private const val ACTION_PRICE = "price"
        private const val ACTION_PAGES = "pages"

        private val spec = ModuleSettingsSpec.of("Hunting Box Value")

        @JvmField
        val INSTANCE = HuntingBoxValueModule()

        init {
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
