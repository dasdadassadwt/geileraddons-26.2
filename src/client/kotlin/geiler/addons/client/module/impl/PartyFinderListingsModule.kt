package geiler.addons.client.module.impl

import geiler.addons.client.dungeon.PartyFinderEntries
import geiler.addons.client.dungeon.PartyFinderListing
import geiler.addons.client.dungeon.PartyMemberStats
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.utility.SkyblockItems
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.FormattedText
import net.minecraft.network.chat.Style
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.util.IdentityHashMap
import java.util.Optional

/**
 * Party Finder listing helpers: the member count, floor and join highlight on each listing's icon; the classes still
 * open, coloured class levels and chosen profile stats per member in its tooltip. SkyHanni has the open-classes and
 * level-colour features; Devonian has the highlight and member stats; the count and floor badges are the forum idea.
 * Listings are recognised by their `Members:` lore block on a player head.
 */
class PartyFinderListingsModule private constructor(settings: Settings) : Module(
    "Party Finder Listings",
    "Shows each Party Finder listing's member count, floor, whether you can join, open classes and member stats.",
    Category.F7,
    false,
    settings.count, settings.floor, settings.joinHighlight, settings.openClasses, settings.levelColors,
    settings.cata, settings.secrets, settings.average, settings.magicalPower, settings.personalBest,
) {
    private val count = settings.count
    private val floor = settings.floor
    private val joinHighlight = settings.joinHighlight
    private val openClasses = settings.openClasses
    private val levelColors = settings.levelColors
    private val cata = settings.cata
    private val secrets = settings.secrets
    private val average = settings.average
    private val magicalPower = settings.magicalPower
    private val personalBest = settings.personalBest

    private class Listing(val reading: PartyFinderListing.Reading, val join: Boolean?)

    private val diagnostics = moduleDiagnostics(Category.F7, 8, 100L, 400)
    private val readings = IdentityHashMap<ItemStack, Listing?>()
    private var listings = 0
    private var badgesDrawn = 0L
    private var tooltipsExtended = 0L

    init {
        group(geiler.addons.client.module.SettingGroup("Listings", count, floor, joinHighlight, openClasses, levelColors))
        group(geiler.addons.client.module.SettingGroup("Member Stats", cata, secrets, average, magicalPower, personalBest))
    }

    /** The member stats to show; Custom Party Finder uses the same toggles, whether or not this module is on. */
    fun statChoice() = PartyMemberStats.Choice(cata.value(), secrets.value(), average.value(), magicalPower.value(), personalBest.value())

    private fun settingsText(): String =
        "count=${count.value()};floor=${floor.value()};join=${joinHighlight.value()};openClasses=${openClasses.value()};" +
            "levelColors=${levelColors.value()};stats=${cata.value()},${secrets.value()},${average.value()}," +
            "${magicalPower.value()},${personalBest.value()}"

    override fun onEnable() {
        readings.clear()
        listings = 0
        badgesDrawn = 0
        tooltipsExtended = 0
        diagnostics.enable(settingsText())
    }

    override fun onDisable() {
        readings.clear()
        listings = 0
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        val mc = Minecraft.getInstance()
        diagnostics.advance()
        readings.clear()
        val screen = mc.gui.screen() as? AbstractContainerScreen<*>
        var found = 0
        var sample: PartyFinderListing.Reading? = null
        val names = ArrayList<String>()
        if (screen != null) {
            for (slot in screen.menu.slots) {
                val read = reading(slot.item)?.reading ?: continue
                found++
                if (sample == null) sample = read
                read.members.forEach { names.add(it.name) }
            }
        }
        if (names.isNotEmpty() && statChoice().any()) PartyMemberStats.shared.want(names)
        if (found == 0 && listings > 0) PartyMemberStats.shared.drop()
        if (found != listings) {
            diagnostics.event(
                "LISTINGS title=${screen?.title?.string?.take(40)} count=$found sample=" +
                    (sample?.let { "floor=${it.floor?.displayName()};members=${it.count()};open=${it.openClasses().size}" } ?: "none"),
            )
        }
        listings = found
        diagnostics.statusOnChange {
            val lookup = PartyMemberStats.shared
            "listings=$listings badgesDrawn=$badgesDrawn tooltipsExtended=$tooltipsExtended " +
                "lookup{queued=${lookup.queued()};ok=${lookup.done};failed=${lookup.failed}} settings{${settingsText()}}"
        }
    }

    private fun reading(stack: ItemStack): Listing? {
        if (stack.isEmpty || stack.item !== Items.PLAYER_HEAD) return null
        if (readings.containsKey(stack)) return readings[stack]
        val lore = SkyblockItems.loreLines(stack)
        val parsed = PartyFinderListing.read(lore)?.let {
            Listing(it, PartyFinderEntries.joinState(PartyFinderEntries.party(-1, SkyblockItems.realName(stack), lore)))
        }
        readings[stack] = parsed
        return parsed
    }

    /** The join highlight, count (bottom right) and floor (top left) on a listing's head, after the item is drawn. */
    fun drawOnItem(graphics: GuiGraphicsExtractor, stack: ItemStack, x: Int, y: Int) {
        if (!isEnabled() || listings == 0) return
        val listing = reading(stack) ?: return
        val read = listing.reading
        val font = Minecraft.getInstance().font
        if (joinHighlight.value() && listing.join != null) {
            graphics.fill(x, y, x + 16, y + 16, if (listing.join) JOIN_TINT else BLOCKED_TINT)
        }
        if (count.value()) {
            // Only the number: "2/5" is wider than the slot.
            val text = read.count().toString()
            val color = if (read.count() >= PartyFinderListing.MAX_MEMBERS) RED else GREEN
            graphics.text(font, text, x + 17 - font.width(text), y + 9, color, true)
        }
        val label = read.floor?.displayName()
        if (floor.value() && label != null) graphics.text(font, label, x, y, if (read.floor.master()) RED else AQUA, true)
        badgesDrawn++
    }

    private var lastTooltipStack: ItemStack? = null

    /** Adds each member's stats and the open classes to the member rows and colours each row's level. */
    fun onTooltip(stack: ItemStack, lines: MutableList<Component>) {
        if (!isEnabled() || listings == 0) return
        val read = reading(stack)?.reading ?: return
        val plain = lines.map { it.string }
        val header = PartyFinderListing.headerIndex(plain)
        if (header < 0) return
        val rows = PartyFinderListing.rows(plain, header).size
        if (levelColors.value()) {
            for (i in header + 1..header + rows) {
                if (!lines[i].string.trim().startsWith("Empty", ignoreCase = true)) lines[i] = colorLevels(lines[i])
            }
        }
        val choice = statChoice()
        if (choice.any()) {
            PartyMemberStats.shared.prioritize(read.members.map { it.name })
            for (i in header + 1..header + rows) {
                val name = plain[i].substringBefore(':').trim()
                val member = read.members.firstOrNull { it.name == name } ?: continue
                lines[i] = withStats(lines[i], PartyMemberStats.parts(PartyMemberStats.shared.get(member.name), read.floor, choice))
            }
        }
        val open = read.openClasses()
        if (openClasses.value() && open.isNotEmpty()) {
            lines.add(
                header + 1 + rows,
                Component.literal(" Open: ").withStyle { it.withColor(GRAY_RGB) }
                    .append(Component.literal(open.joinToString(", ") { it.displayName() }).withStyle { it.withColor(GREEN_RGB) }),
            )
        }
        tooltipsExtended++
        // The tooltip callback runs every frame: log only when the hovered listing changes, or the event budget is spent in a second (S28-08).
        if (stack !== lastTooltipStack) {
            lastTooltipStack = stack
            diagnostics.event("TOOLTIP floor=${read.floor?.displayName()} members=${read.count()} open=${open.size}")
        }
    }

    private fun withStats(line: Component, parts: List<PartyMemberStats.Part>): Component {
        val out = Component.empty().append(line).append(Component.literal(" [").withStyle { it.withColor(DARK_GRAY_RGB) })
        parts.forEachIndexed { i, part ->
            if (i > 0) out.append(Component.literal(" | ").withStyle { it.withColor(DARK_GRAY_RGB) })
            out.append(Component.literal(part.text).withStyle { it.withColor(part.color) })
        }
        return out.append(Component.literal("]").withStyle { it.withColor(DARK_GRAY_RGB) })
    }

    /** Re-emits [line] segment by segment, colouring the digit runs after its first colon by class level. */
    private fun colorLevels(line: Component): Component {
        val out = Component.empty()
        var afterColon = false
        line.visit(
            FormattedText.StyledContentConsumer<Unit> { style, text ->
                var rest = text
                if (!afterColon) {
                    val colon = rest.indexOf(':')
                    if (colon < 0) {
                        out.append(Component.literal(rest).withStyle(style))
                        return@StyledContentConsumer Optional.empty()
                    }
                    afterColon = true
                    out.append(Component.literal(rest.substring(0, colon + 1)).withStyle(style))
                    rest = rest.substring(colon + 1)
                }
                var last = 0
                for (m in DIGITS.findAll(rest)) {
                    val level = m.value.toIntOrNull() ?: continue
                    if (m.range.first > last) out.append(Component.literal(rest.substring(last, m.range.first)).withStyle(style))
                    out.append(Component.literal(m.value).withStyle(style.withColor(PartyFinderListing.levelColor(level) and 0xFFFFFF)))
                    last = m.range.last + 1
                }
                if (last < rest.length) out.append(Component.literal(rest.substring(last)).withStyle(style))
                Optional.empty()
            },
            Style.EMPTY,
        )
        return out
    }

    private class Settings {
        val count = BooleanSetting("Member Count", true)
        val floor = BooleanSetting("Floor", true)
        val joinHighlight = BooleanSetting("Join Highlight", true)
        val openClasses = BooleanSetting("Open Classes", true)
        val levelColors = BooleanSetting("Class Level Colors", true)
        val cata = BooleanSetting("Catacombs Level", true)
        val secrets = BooleanSetting("Total Secrets", true)
        val average = BooleanSetting("Secret Average", false)
        val magicalPower = BooleanSetting("Magical Power", false)
        val personalBest = BooleanSetting("Floor PB", false)
    }

    companion object {
        private val DIGITS = Regex("\\d+")
        private const val GREEN = 0xFF55FF55.toInt()
        private const val RED = 0xFFFF5555.toInt()
        private const val AQUA = 0xFF55FFFF.toInt()
        private const val GREEN_RGB = 0x55FF55
        private const val GRAY_RGB = 0xAAAAAA
        private const val DARK_GRAY_RGB = 0x555555
        private const val JOIN_TINT = 0x6600FF00
        private const val BLOCKED_TINT = 0x66FF0000

        @JvmField
        val INSTANCE = PartyFinderListingsModule(Settings())

        init {
            ItemTooltipCallback.EVENT.register { stack, _, _, lines -> INSTANCE.onTooltip(stack, lines) }
        }
    }
}
