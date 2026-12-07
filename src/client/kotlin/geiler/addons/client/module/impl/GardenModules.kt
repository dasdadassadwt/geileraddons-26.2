package geiler.addons.client.module.impl

import geiler.addons.client.farming.ComposterRules
import geiler.addons.client.farming.GardenProfileStore
import geiler.addons.client.hud.TitleAlertStack
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import geiler.addons.client.farming.PestWidgetReader
import geiler.addons.client.farming.RareCropRules
import geiler.addons.client.hud.HudElement
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.utility.PlayerAlerts
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component

private fun inGarden(): Boolean = HypixelModApi.currentIsland() == Island.GARDEN

/** Shows a title and sound for a `RARE CROP!` or `VERY RARE CROP!` drop, after SkyHanni's Burrowing Spores notifier. */
class RareCropTitleModule private constructor() : Module(
    "Rare Crop Title",
    "Shows a title when a rare or very rare crop drops in the Garden.",
    Category.FARMING,
    false,
) {
    private var shown = 0L
    private val diagnostics = moduleDiagnostics(Category.FARMING, 8, 100L, 240)

    override fun onEnable() {
        shown = 0L
        diagnostics.enable("title on RARE CROP lines in the Garden")
    }

    override fun onDisable() {
        diagnostics.event("DISABLE shown=$shown")
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        diagnostics.status { "enabled=true inGarden=${inGarden()} shown=$shown suppressedEvents=$it" }
    }

    fun onChatMessage(plain: String) {
        if (!isEnabled() || !inGarden()) return
        val name = RareCropRules.name(plain) ?: return
        val very = RareCropRules.isVeryRare(plain)
        shown++
        diagnostics.event("DROP item=$name veryRare=$very count=$shown")
        PlayerAlerts.alert(if (very) "§6§lVERY RARE: §9$name" else "§6RARE: §9$name")
    }

    companion object {
        @JvmField
        val INSTANCE = RareCropTitleModule()
    }
}

/**
 * SkyHanni's Composter Display (LGPL-2.1, behavior and options ported): the Composter tab-list widget on the HUD with the
 * time until the composter is empty (from the upgrades read in the Composter Upgrades menu), a timer outside the Garden,
 * the almost-empty warning and the low organic matter and fuel notices.
 */
class ComposterDisplayModule private constructor() : Module(
    "Composter Display",
    "Display the Composter data from the tab list as GUI element.",
    Category.FARMING,
    false,
    *spec.settings.toTypedArray(),
), HudElement {
    private val outsideGarden = spec.toggle("outsideGarden")
    private val warnAlmostEmpty = spec.toggle("warnAlmostEmpty")
    private val notifyLow = spec.toggle("notifyLow")
    private val notifyTitle = spec.toggle("notifyTitle")
    private val organicMin = spec.slider("lowOrganicMatter")
    private val fuelMin = spec.slider("lowFuel")
    private val diagnostics = moduleDiagnostics(Category.FARMING, 8, 100L, 240)
    private var data: ComposterRules.Data? = null
    private var emptySeconds: Long? = null
    private var ticks = 0
    private var warnings = 0

    /** The timer shown outside the Garden ("Composter Outside Garden"). */
    val outsideHud: HudElement = object : HudElement {
        override fun id(): String = "composter_outside_garden"
        override fun displayName(): String = "Composter Outside Garden"
        override fun module(): Module = this@ComposterDisplayModule
        override fun width(font: Font?): Int = 18 + font!!.width(outsideText())
        override fun height(font: Font?): Int = 16
        override fun visible(): Boolean = isEnabled() && outsideGarden.value() && SkyblockItems.inSkyblock() && !inGarden()
        override fun previewMode(): String = if (visible()) "live" else "sample"
        override fun render(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) {
            graphics.item(BUCKET, x, y)
            graphics.text(font, Component.literal(outsideText()), x + 18, y + 4, 0xFFFFFFFF.toInt())
        }
        override fun renderPreview(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) = render(graphics, font, x, y)
    }

    override fun settingTooltip(setting: geiler.addons.client.module.Setting): String? = when (setting) {
        outsideGarden -> "Show Time till Composter is empty outside Garden"
        warnAlmostEmpty -> "Warn when the Composter gets close to empty, even outside Garden."
        notifyLow -> "Show a notification when Organic Matter or Fuel runs low in your Composter."
        notifyTitle -> "Send a title to notify."
        organicMin -> "Warn when Organic Matter is below this value."
        fuelMin -> "Warn when Fuel is below this value."
        else -> null
    }

    override fun id(): String = "composter_display"
    override fun displayName(): String = "Composter Display"
    override fun hudIslands(): Set<Island> = setOf(Island.GARDEN)
    override fun width(font: Font?): Int = rows().maxOf { row -> row.sumOf { 18 + font!!.width(it.second) + 6 } }
    override fun height(font: Font?): Int = rows().size * ROW
    override fun visible(): Boolean = isEnabled() && data != null && inGarden()
    override fun previewMode(): String = if (visible()) "live" else "sample"
    override fun render(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) {
        rows().forEachIndexed { index, row ->
            var cx = x
            val cy = y + index * ROW
            for ((icon, text) in row) {
                if (icon != null) {
                    graphics.item(icon, cx, cy)
                    cx += 18
                }
                graphics.text(font, Component.literal(text), cx, cy + 4, 0xFFFFFFFF.toInt())
                cx += font.width(text) + 6
            }
        }
    }

    /** The editor shows the sample lines at the size the live widget takes, not just the title. */
    override fun renderPreview(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) = render(graphics, font, x, y)

    private fun rows(): List<List<Pair<net.minecraft.world.item.ItemStack?, String>>> {
        val d = data ?: SAMPLE
        val empty = if (data == null) SAMPLE_EMPTY else emptySeconds
        return buildList {
            add(listOf(null to "§bComposter"))
            d.timeLeft?.let { add(listOf(CLOCK to "§f$it")) }
            val matter = d.organicMatter?.let { WHEAT to "§a" + geiler.addons.client.combat.DamageIndicatorRules.shortFormat(it) }
            val fuel = d.fuel?.let { FUEL to "§a" + geiler.addons.client.combat.DamageIndicatorRules.shortFormat(it) }
            listOfNotNull(matter, fuel).takeIf { it.isNotEmpty() }?.let(::add)
            d.stored?.let { add(listOf(COMPOST to "§f$it")) }
            add(listOf(if (empty != null) BUCKET to "§b" + ComposterRules.format(empty) else null to "§cOpen Composter Upgrades!"))
        }
    }

    private fun outsideText(): String {
        val at = GardenProfileStore.current().composterEmptyAt
        if (at == 0L) return "§b?"
        val left = (at - System.currentTimeMillis()) / 1000
        return if (left > 0) "§b" + ComposterRules.format(left, 3) else "§b§cComposter is empty!"
    }

    override fun onEnable() {
        data = null
        warnings = 0
        diagnostics.enable(
            "outsideGarden=${outsideGarden.value()} warn=${warnAlmostEmpty.value()} notifyLow=${notifyLow.value()} title=${notifyTitle.value()} " +
                "lowOrganicMatter=${organicMin.intValue()} lowFuel=${fuelMin.intValue()}",
        )
    }

    override fun onDisable() {
        diagnostics.event("DISABLE warnings=$warnings")
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val garden = GardenProfileStore.current()
        if (inGarden()) readUpgradesMenu(garden)
        if (!inGarden()) {
            data = null
        } else if (ticks++ % READ_TICKS == 0) {
            val read = ComposterRules.parse(PestWidgetReader.currentTabList())
            if ((read != null) != (data != null)) diagnostics.event(if (read != null) "WIDGET found" else "WIDGET gone")
            if (read != null) {
                data = read
                emptySeconds = ComposterRules.emptySeconds(read, garden.composterUpgrades)
                emptySeconds?.let {
                    garden.composterEmptyAt = System.currentTimeMillis() + it * 1000
                    GardenProfileStore.save()
                }
                notifyLow(read, garden)
            }
        }
        if (ticks % READ_TICKS == 0) checkEmpty(garden)
        diagnostics.status {
            "inGarden=${inGarden()} data=${data != null} organic=${data?.organicMatter} fuel=${data?.fuel} emptyIn=$emptySeconds " +
                "upgrades=${garden.composterUpgrades.size} warnings=$warnings suppressedEvents=$it"
        }
    }

    private fun readUpgradesMenu(garden: GardenProfileStore.Garden) {
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return
        if (screen.title.string.trim() != ComposterRules.UPGRADES_TITLE) return
        var changed = false
        for (slot in screen.menu.slots) {
            if (!slot.hasItem()) continue
            val (name, level) = ComposterRules.upgrade(slot.item.hoverName.string) ?: continue
            if (garden.composterUpgrades.put(name, level) != level) changed = true
        }
        if (changed) {
            diagnostics.event("UPGRADES ${garden.composterUpgrades}")
            GardenProfileStore.save()
        }
    }

    private fun notifyLow(read: ComposterRules.Data, garden: GardenProfileStore.Garden) {
        if (!notifyLow.value()) return
        val now = System.currentTimeMillis()
        if ((read.organicMatter ?: 0L) <= organicMin.intValue() && now >= garden.lowMatterQuietUntil) {
            if (notifyTitle.value()) TitleAlertStack.show(Component.literal("§cYour Organic Matter is low"), null, 80)
            PlayerAlerts.chat("§cYour Organic Matter is low!")
            garden.lowMatterQuietUntil = now + LOW_QUIET_MILLIS
            warnings++
            diagnostics.event("LOW organicMatter=${read.organicMatter}")
        }
        if ((read.fuel ?: 0L) <= fuelMin.intValue() && now >= garden.lowFuelQuietUntil) {
            if (notifyTitle.value()) TitleAlertStack.show(Component.literal("§cYour Fuel is low"), null, 80)
            PlayerAlerts.chat("§cYour Fuel is low!")
            garden.lowFuelQuietUntil = now + LOW_QUIET_MILLIS
            warnings++
            diagnostics.event("LOW fuel=${read.fuel}")
        }
        GardenProfileStore.save()
    }

    /** SkyHanni's almost-empty (under 20 minutes) and empty warnings, at most every 2 minutes, in or out of the Garden. */
    private fun checkEmpty(garden: GardenProfileStore.Garden) {
        if (!warnAlmostEmpty.value() || garden.composterEmptyAt == 0L || !SkyblockItems.inSkyblock()) return
        val now = System.currentTimeMillis()
        val left = garden.composterEmptyAt - now
        val message = when {
            left <= 0 -> "Your composter is empty!"
            left < 20 * 60_000L -> "Your composter in the garden is almost empty!"
            else -> return
        }
        if (now - garden.lastEmptyWarningAt < 2 * 60_000L) return
        garden.lastEmptyWarningAt = now
        GardenProfileStore.save()
        warnings++
        diagnostics.event("EMPTY_WARNING leftSeconds=${left / 1000}")
        PlayerAlerts.chat(if (inGarden()) "§e$message" else "§e$message §7(use /warp garden)")
        TitleAlertStack.show(Component.literal("§eComposter Warning!"), null, 40)
    }

    companion object {
        private const val READ_TICKS = 20
        private const val ROW = 17
        private const val LOW_QUIET_MILLIS = 5L * 60L * 1000L
        private const val SAMPLE_EMPTY = 4L * 3600 + 25 * 60
        private val SAMPLE = ComposterRules.Data(40_000L, 100_000L, "7m 30s", "1,234")
        private val CLOCK by lazy { net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.CLOCK) }
        private val WHEAT by lazy { net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.WHEAT) }
        private val FUEL by lazy { net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.LAVA_BUCKET) }
        private val COMPOST by lazy { net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BONE_MEAL) }
        private val BUCKET by lazy { net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BUCKET) }
        private val spec = ModuleSettingsSpec.of("Composter Display")

        @JvmField
        val INSTANCE = ComposterDisplayModule()
    }
}
