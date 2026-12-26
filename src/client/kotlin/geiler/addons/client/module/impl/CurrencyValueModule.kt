package geiler.addons.client.module.impl

import geiler.addons.client.currency.Amount
import geiler.addons.client.currency.Currency
import geiler.addons.client.currency.CurrencyBook
import geiler.addons.client.currency.CurrencyRules
import geiler.addons.client.currency.PriceSource
import geiler.addons.client.hud.PanelStyle
import geiler.addons.client.hunting.MenuSidePanel
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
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
import java.util.EnumMap
import java.util.Locale

/**
 * Currency Value: what one Gem, Bit or Copper is worth in coins, worked out from the shop items themselves (item coin
 * value divided by its currency cost). Every menu with costed items gets a side panel of its items, best coins per
 * unit first, with a cycling price source (Sell Offer, Insta-Sell, NPC); a tooltip line converts a cost or a reward
 * such as a visitor's `+35 Copper`. Rates are remembered for the session, so a menu that is not a shop still has them.
 */
class CurrencyValueModule private constructor() : Module(
    "Currency Value",
    "Shows what a Gem, Bit or Copper is worth in coins beside shop menus and in tooltips.",
    Category.VISUAL,
    false,
    *spec.settings.toTypedArray(),
) {
    private val priceSetting = spec.choice("price")
    private val panelSetting = spec.toggle("panel")
    private val tooltipSetting = spec.toggle("tooltip")
    private val diagnostics = moduleDiagnostics(Category.VISUAL, 8, 200L, 300)
    private val book = CurrencyBook()
    private val panel = MenuSidePanel()

    private var menuCurrency: Currency? = null
    private var menuCosted = 0
    private var menuNames: Set<String> = emptySet()
    private var unresolved = 0
    private var lastUnresolved = ""
    private var panelRows: List<PanelStyle.Row> = emptyList()
    private var rateRow: CurrencyBook.Row? = null
    private var ticks = 0
    private var lastScreen: Any? = null

    private fun source(): PriceSource = PriceSource.of(priceSetting.value())

    override fun onEnable() {
        PriceDisplayModule.INSTANCE.setDemand(PriceDisplayModule.Demand.CURRENCY_VALUE, true)
        resetMenu()
        diagnostics.enable("price=${priceSetting.value()} panel=${panelSetting.value()} tooltip=${tooltipSetting.value()}")
    }

    override fun onDisable() {
        PriceDisplayModule.INSTANCE.setDemand(PriceDisplayModule.Demand.CURRENCY_VALUE, false)
        book.clear()
        resetMenu()
        diagnostics.disable()
    }

    /** Hopping worlds keeps the remembered rates: the visitor menu is in the Garden, the shops are elsewhere. */
    override fun onWorldChanged() = resetMenu()

    override fun onDisconnect() {
        book.clear()
        resetMenu()
    }

    private fun resetMenu() {
        menuCurrency = null
        menuCosted = 0
        menuNames = emptySet()
        panelRows = emptyList()
        rateRow = null
        lastScreen = null
        panel.resetScroll()
        panel.hide()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*>
        if (screen == null || !SkyblockItems.inSkyblock()) {
            if (menuCurrency != null || lastScreen != null) resetMenu()
            return
        }
        if (screen === lastScreen && ++ticks % SCAN_TICKS != 0) return
        if (screen !== lastScreen) panel.resetScroll()
        lastScreen = screen
        scan(screen)
        rebuild()
        diagnostics.statusOnChange {
            "menu=${screen.title.string} currency=$menuCurrency costed=$menuCosted rows=${panelRows.size} " +
                "unresolved=$unresolved last=$lastUnresolved rate=${rateRow?.let { "${it.name}@${it.perUnit.toLong()}" } ?: "none"} " +
                "source=${source().label}"
        }
    }

    /** Remembers every costed item of the open menu (not the player inventory) and picks the currency most of them use. */
    private fun scan(screen: AbstractContainerScreen<*>) {
        val player = Minecraft.getInstance().player ?: return
        val price = PriceDisplayModule.INSTANCE
        val counts = EnumMap<Currency, Int>(Currency::class.java)
        val names = EnumMap<Currency, MutableSet<String>>(Currency::class.java)
        var missing = 0
        for (slot in screen.menu.slots) {
            if (slot.container === player.inventory) continue
            val stack = slot.item
            if (stack.isEmpty) continue
            val lore = SkyblockItems.loreLines(stack)
            val cost = CurrencyRules.cost(lore) ?: continue
            val name = CurrencyRules.cleanName(SkyblockItems.realName(stack))
            counts.merge(cost.currency, 1, Int::plus)
            var apiId = price.menuApiId(name)
            var count = stack.count
            if (apiId == null) {
                val bundle = CurrencyRules.bundle(lore)
                if (bundle != null) {
                    apiId = price.menuApiId(bundle.name)
                    count = bundle.count
                }
            }
            if (apiId == null) {
                missing++
                lastUnresolved = name
                continue
            }
            book.record(cost.currency, name, apiId, count, cost.amount)
            names.getOrPut(cost.currency) { HashSet() }.add(name)
        }
        unresolved = missing
        val best = counts.entries.maxByOrNull { it.value }
        menuCurrency = best?.key
        menuCosted = best?.value ?: 0
        menuNames = best?.let { names[it.key] } ?: emptySet()
    }

    private fun rebuild() {
        val currency = menuCurrency
        if (currency == null) {
            panelRows = emptyList()
            rateRow = null
            return
        }
        val all = book.rows(currency, PriceDisplayModule.INSTANCE.prices(), source())
        rateRow = all.firstOrNull()
        panelRows = all.filter { it.name in menuNames }.map {
            PanelStyle.Row(amount = CoinFormat.coins(it.perUnit), name = it.name, argb = PanelStyle.WHITE, value = CoinFormat.coins(it.value))
        }
    }

    fun render(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val currency = menuCurrency
        if (!isEnabled() || !panelSetting.value() || currency == null || screen !== lastScreen) {
            panel.hide()
            return
        }
        val footer = ArrayList<String>(2)
        val rate = rateRow
        footer += when {
            rate != null -> "§71 ${currency.unit} = §6${rateText(rate.perUnit)} §7coins (${rate.name})"
            PriceDisplayModule.INSTANCE.prices().bazaar == null -> "§7Loading prices..."
            else -> "§7No priced item yet"
        }
        val unpriced = (menuCosted - panelRows.size).coerceAtLeast(0)
        if (unpriced > 0) footer += "§7$unpriced without a price"
        val source = source()
        val links = listOf(PanelStyle.Link("Price: ", source.label, ACTION_PRICE, "Click for ${source.next().label}"))
        panel.render(screen, graphics, mouseX, mouseY, "${currency.unit} Value", panelRows, footer, links)
    }

    fun onMouseClick(mouseX: Double, mouseY: Double, button: Int): Boolean {
        if (!isEnabled()) return false
        return panel.onMouseClick(mouseX, mouseY, button) { action ->
            val known = action == ACTION_PRICE
            if (known) {
                priceSetting.setValue(source().next().label)
                diagnostics.event("PRICE source=${source().label}")
                rebuild()
            }
            known
        }
    }

    fun onMouseScroll(mouseX: Double, mouseY: Double, vertical: Double): Boolean {
        if (!isEnabled()) return false
        return panel.onMouseScroll(mouseX, mouseY, vertical)
    }

    /** A cost or a reward under [stack]'s lore, converted at the remembered rate of its currency. */
    fun onTooltip(stack: ItemStack, lines: MutableList<Component>) {
        if (!isEnabled() || !tooltipSetting.value() || stack.isEmpty) return
        val lore = SkyblockItems.loreLines(stack)
        val cost = CurrencyRules.cost(lore)
        val amounts: List<Amount> = if (cost != null) listOf(cost) else CurrencyRules.rewards(lore)
        if (amounts.isEmpty()) return
        val data = PriceDisplayModule.INSTANCE.prices()
        val source = source()
        for (amount in amounts) {
            val rate = book.rate(amount.currency, data, source) ?: continue
            val label = if (cost != null) "Cost" else "+${String.format(Locale.ROOT, "%,d", amount.amount)} ${amount.currency.display}"
            lines.add(Component.literal("§7$label ≈ §6${CoinFormat.coins(rate.perUnit * amount.amount)} coins §8(${rateText(rate.perUnit)} per ${amount.currency.unit})"))
        }
    }

    private fun rateText(perUnit: Double): String =
        if (perUnit >= 100.0) String.format(Locale.ROOT, "%,.0f", perUnit) else String.format(Locale.ROOT, "%,.2f", perUnit)

    companion object {
        private const val ACTION_PRICE = "price"
        private const val SCAN_TICKS = 4

        private val spec = ModuleSettingsSpec.of("Currency Value")

        @JvmField
        val INSTANCE = CurrencyValueModule()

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
