package geiler.addons.client.module.impl

import geiler.addons.client.access.AbstractContainerScreenAccess
import geiler.addons.client.hunting.HuntingBoxValueRules
import geiler.addons.client.hunting.ShardPriceFeed
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.utility.CoinFormat
import geiler.addons.client.utility.SkyblockItems
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen

/**
 * Hunting Box value: a panel beside the Hunting Box listing every shard on the open page with its owned count and
 * bazaar value (sell side, after tax), most valuable first, and the page total.
 */
class HuntingBoxValueModule private constructor() : Module(
    "Hunting Box Value",
    "Lists the shards on the open Hunting Box page with their bazaar value and the page total.",
    Category.HUNTING,
    false,
    offersSetting,
) {
    private val diagnostics = moduleDiagnostics(Category.HUNTING, 8, 200L, 300)
    private var bazaarIds: Map<String, String> = emptyMap() // shard id (U69) -> bazaar id
    private var boxOpen = false
    private var rows: List<HuntingBoxValueRules.Row> = emptyList()
    private var opens = 0

    override fun onEnable() {
        boxOpen = false
        rows = emptyList()
        diagnostics.enable("offers=${offersSetting.value()}")
    }

    override fun onDisable() {
        boxOpen = false
        rows = emptyList()
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*>
        val open = screen != null && HuntingBoxValueRules.isBox(screen.title.string)
        if (open != boxOpen) {
            boxOpen = open
            if (open) opens++
            diagnostics.event("BOX ${if (open) "OPENED" else "CLOSED"} opens=$opens")
        }
        if (open && geiler.addons.client.utility.SkyblockItems.inSkyblock()) {
            if (bazaarIds.isEmpty()) loadIds()
            val grew = bazaarIds.isNotEmpty() && ShardPriceFeed.extraWanted(bazaarIds.values)
            ShardPriceFeed.tick(System.currentTimeMillis(), true, grew)
        }
        rows = if (open) buildRows(screen) else emptyList()
        diagnostics.statusOnChange {
            "boxOpen=$boxOpen opens=$opens rows=${rows.size} priced=${rows.count { it.each > 0.0 }} " +
                "total=${CoinFormat.coins(HuntingBoxValueRules.total(rows))} ids=${bazaarIds.size} " +
                "prices=${ShardPriceFeed.status(System.currentTimeMillis())}"
        }
    }

    private fun loadIds() {
        val cat = geiler.addons.client.hunting.AttributeShards.catalog() ?: return
        bazaarIds = cat.bazaarByShardId
        diagnostics.event("IDS shards=${bazaarIds.size}")
    }

    private fun buildRows(screen: AbstractContainerScreen<*>): List<HuntingBoxValueRules.Row> {
        val prices = ShardPriceFeed.prices()
        val offers = offersSetting.value()
        val list = ArrayList<HuntingBoxValueRules.Row>()
        // The chest part only (the player inventory follows it); Hypixel's menu is six rows.
        for (slot in screen.menu.slots.take(54)) {
            if (slot.item.isEmpty) continue
            val entry = HuntingBoxValueRules.read(slot.item.hoverName.string, SkyblockItems.loreLines(slot.item)) ?: continue
            list.add(HuntingBoxValueRules.Row(entry, HuntingBoxValueRules.each(bazaarIds[entry.shardId]?.let { prices[it] }, offers)))
        }
        return HuntingBoxValueRules.sorted(list)
    }

    fun render(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor) {
        if (!isEnabled() || !boxOpen || rows.isEmpty()) return
        val access = screen as AbstractContainerScreenAccess
        val font = Minecraft.getInstance().font
        val text = ArrayList<String>()
        text += "§eHunting Box Value"
        for (row in rows) {
            val value = if (row.each > 0.0) "§6${CoinFormat.coins(row.total)}" else "§8no price"
            text += "§f${row.entry.name} §7x${row.entry.owned} $value"
        }
        text += if (ShardPriceFeed.hasPrices()) "§eTotal: §6${CoinFormat.coins(HuntingBoxValueRules.total(rows))}" else "§7Loading shard prices..."
        text += "§8This page only, ${if (offersSetting.value()) "sell offer" else "instant sell"}, after tax"
        val width = text.maxOf { font.width(it) } + 8
        val x = (access.`geileraddons$getLeftPos`() - width - 4).coerceAtLeast(2)
        val y = access.`geileraddons$getTopPos`()
        graphics.fill(x, y, x + width, y + text.size * 10 + 6, 0xC0101018.toInt())
        text.forEachIndexed { i, line -> graphics.text(font, line, x + 4, y + 4 + i * 10, 0xFFFFFFFF.toInt(), true) }
    }

    companion object {
        private val offersSetting = BooleanSetting("Sell Offer Prices", false)

        @JvmField
        val INSTANCE = HuntingBoxValueModule()

        init {
            ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
                if (screen is AbstractContainerScreen<*>) {
                    ScreenEvents.afterForeground(screen).register { _, graphics, _, _, _ -> INSTANCE.render(screen, graphics) }
                }
            }
        }
    }
}
