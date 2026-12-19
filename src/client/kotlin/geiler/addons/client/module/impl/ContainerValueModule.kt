package geiler.addons.client.module.impl

import geiler.addons.client.hud.HudLine
import geiler.addons.client.hud.TextLinesPanel
import geiler.addons.client.inventory.ContainerValueRules
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.Setting
import geiler.addons.client.pricing.NetworthSupport
import geiler.addons.client.pricing.PriceSnapshot
import geiler.addons.client.rename.RenameApplier
import geiler.addons.client.termsim.TermSimScreen
import geiler.addons.client.utility.CoinFormat
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.item.ItemStack

/** Container Value: one HUD panel with the worth of the open container and its most valuable items. */
class ContainerValueModule private constructor(private val s: Settings) : Module(
    "Container Value",
    "Shows what the open container is worth. Auction House and Bazaar menus are never counted.",
    Category.MISCELLANEOUS,
    false,
    s.chests, s.enderChest, s.backpacks, s.dungeonChests, s.otherMenus, s.icons,
) {
    private class Settings {
        val chests = BooleanSetting("Chests", true)
        val enderChest = BooleanSetting("Ender Chest", true)
        val backpacks = BooleanSetting("Backpacks", true)
        val dungeonChests = BooleanSetting("Dungeon Chests", true)
        val otherMenus = BooleanSetting("Other Menus", false)
        val icons = BooleanSetting("Item Icons", true)
    }

    /** What the panel shows for [screen], computed for [signature] of its slots and the price data [prices]. */
    private class View(val screen: AbstractContainerScreen<*>, val signature: Int, val prices: PriceSnapshot, val lines: List<HudLine>)

    private var view: View? = null
    private var counted = 0
    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 100L, 240)

    val hud = TextLinesPanel(
        "container_value", "Container Value", this,
        wanted = { view?.screen === Minecraft.getInstance().gui.screen() },
        content = { view?.lines.orEmpty() },
        sample = listOf(
            HudLine("§eContainer Value: §612.4M", WHITE),
            HudLine("§dHyperion §6900.0M", WHITE),
            HudLine("§aEnchanted Hay Bale §7x64 §61.2M", WHITE),
        ),
        overScreens = true,
    )

    override fun settingTooltip(setting: Setting): String? = when (setting) {
        s.chests -> "Chests and Large Chests, such as the ones on your island."
        s.dungeonChests -> "Dungeon reward chests (Wood to Bedrock)."
        s.otherMenus -> "Every other chest-type menu, including server menus whose icons are real items."
        s.icons -> "Show the item before each entry."
        else -> null
    }

    override fun onEnable() {
        view = null
        PriceDisplayModule.INSTANCE.setDemand(PriceDisplayModule.Demand.CONTAINER_VALUE, true)
        diagnostics.enable("chests=${s.chests.value()} ender=${s.enderChest.value()} backpacks=${s.backpacks.value()} dungeon=${s.dungeonChests.value()} other=${s.otherMenus.value()}")
    }

    override fun onDisable() {
        view = null
        PriceDisplayModule.INSTANCE.setDemand(PriceDisplayModule.Demand.CONTAINER_VALUE, false)
        diagnostics.disable()
    }

    private fun wanted(kind: ContainerValueRules.Kind): Boolean = when (kind) {
        ContainerValueRules.Kind.CHEST -> s.chests.value()
        ContainerValueRules.Kind.ENDER_CHEST -> s.enderChest.value()
        ContainerValueRules.Kind.BACKPACK -> s.backpacks.value()
        ContainerValueRules.Kind.DUNGEON -> s.dungeonChests.value()
        ContainerValueRules.Kind.OTHER -> s.otherMenus.value()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        update()
        diagnostics.status {
            "screen=${view?.screen?.title?.string?.take(24)} counted=$counted lines=${view?.lines?.size ?: 0} " +
                "priceItems=${NetworthSupport.itemData.size} suppressedEvents=$it"
        }
    }

    private fun update() {
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*>
        val menu = screen?.menu as? ChestMenu
        val kind = if (menu == null || screen is TermSimScreen || !SkyblockItems.inSkyblock()) null else ContainerValueRules.kind(screen.title.string)
        if (screen == null || menu == null || kind == null || !wanted(kind)) {
            view = null
            return
        }
        val stacks = menu.slots.filter { it.container !is Inventory }.map { it.item }
        // The server does not bump the menu state for a click it agrees with, so the slots themselves are compared.
        var signature = 1
        for (stack in stacks) signature = 31 * signature + System.identityHashCode(stack) + 131 * stack.count
        val icons = s.icons.value()
        if (icons) signature = signature * 31 + 1
        val prices = PriceDisplayModule.INSTANCE.prices()
        val old = view
        if (old != null && old.screen === screen && old.signature == signature && old.prices === prices) return
        val started = System.nanoTime()
        // The first stack of each name: its own look (skull skin, glint, star colors) is what the row shows.
        val looks = HashMap<String, ItemStack>()
        val rows = stacks.mapNotNull { stack -> price(stack, prices)?.also { looks.putIfAbsent(it.name, stack) } }
        val total = ContainerValueRules.total(rows)
        val loading = prices.bazaar == null || NetworthSupport.itemData.isEmpty()
        val lines = ArrayList<HudLine>()
        lines += HudLine("§eContainer Value: §6${CoinFormat.coins(total)}", WHITE)
        if (loading) lines += HudLine("§7Loading prices...", WHITE)
        for (row in ContainerValueRules.top(rows, TOP)) {
            val count = if (row.count > 1) " §7x${row.count}" else ""
            val stack = looks[row.name]
            val label = stack?.let { RenameApplier.original(it).hoverName.copy().append(Component.literal("$count §6${CoinFormat.coins(row.value)}")) }
            lines += if (icons) HudLine("§f${row.name}$count §6${CoinFormat.coins(row.value)}", WHITE, stack, label)
            else HudLine("§f${row.name}$count §6${CoinFormat.coins(row.value)}", WHITE)
        }
        view = View(screen, signature, prices, lines)
        counted++
        if (old?.screen !== screen) {
            diagnostics.event("OPEN kind=$kind title=${screen.title.string.take(32)} priced=${rows.count { it.value > 0 }}/${rows.size} " +
                "total=${total.toLong()} loading=$loading us=${(System.nanoTime() - started) / 1_000}")
        }
    }

    /** One stack's worth: the Bazaar sell price, else the item value estimate with its upgrades. */
    private fun price(stack: ItemStack, prices: PriceSnapshot): ContainerValueRules.Row? {
        if (stack.isEmpty) return null
        val tag = SkyblockItems.readTag(stack) ?: return null
        val name = SkyblockItems.realName(stack)
        val id = PriceDisplayModule.INSTANCE.marketId(tag, name)
        if (id.isEmpty()) return null
        return ContainerValueRules.Row(name, stack.count, NetworthSupport.stackValue(prices, id, tag, stack.count))
    }

    companion object {
        private const val TOP = 5
        private const val WHITE = -1

        @JvmField
        val INSTANCE = ContainerValueModule(Settings())
    }
}
