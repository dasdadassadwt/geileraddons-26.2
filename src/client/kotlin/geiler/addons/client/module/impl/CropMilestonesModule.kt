package geiler.addons.client.module.impl

import geiler.addons.client.farming.CropMilestones
import geiler.addons.client.farming.CropMilestones.Crop
import geiler.addons.client.farming.GardenProfileStore
import geiler.addons.client.hud.HudElement
import geiler.addons.client.hud.TitleAlertStack
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.Setting
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.utility.PlayerAlerts
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.state.BlockState
import java.util.ArrayDeque
import java.util.EnumMap
import java.util.Locale

/**
 * SkyHanni's Crop Milestones progress display (LGPL-2.1, behavior and options ported): the held tool's crop with its tier,
 * crops into the next tier, percent, time to the next tier and farming speed. Counts come from the Crop Milestones menu
 * (`/cropmilestones`) and grow with the tool's crop counter; they are kept per profile.
 */
class CropMilestonesModule private constructor(private val s: Settings) : Module(
    "Crop Milestones",
    "Show the progress and ETA until the next crop milestone is reached and the current crops/minute value.",
    Category.FARMING,
    false,
    *s.all().toTypedArray<Setting>(),
), HudElement {
    private val diagnostics = moduleDiagnostics(Category.FARMING, 8, 100L, 240)
    private var toolKey = ""
    private var toolCounter = -1L
    private var lastBrokenCrop: Crop? = null
    private var lastBrokenAt = 0L
    private val gains = ArrayDeque<LongArray>()
    private val breaks = ArrayDeque<Long>()
    private var lastFarmAt = 0L
    private var lastWarnedTier = -1
    private var countdownUntil = 0L
    private var lastCountdownSecond = -1L
    private var lines: List<Pair<ItemStack?, String>> = emptyList()

    init {
        group(
            SettingGroup(null, s.showWithoutTool, s.warnClose, s.timeFormat, s.maxTier, s.precision, s.resetSeconds),
            SettingGroup.folded("Milestone Text", *s.text.values.toTypedArray<Setting>()),
            SettingGroup.folded("Overflow", s.overflowDisplay, s.overflowChat),
        )
    }

    override fun settingTooltip(setting: Setting): String? = when (setting) {
        s.showWithoutTool -> "Show progress display when not holding a farming tool"
        s.warnClose -> "Warn with title and sound when the next crop milestone upgrade happens in 5 seconds. Useful for switching to a different pet for leveling."
        s.timeFormat -> "Change the highest time unit to show (1h30m vs 90min)"
        s.maxTier -> "Calculate the progress and ETA till maxed milestone (46) instead of next milestone."
        s.precision -> "The amount of decimals displayed in blocks/second."
        s.resetSeconds -> "How many seconds of not farming until blocks/second resets."
        s.overflowDisplay -> "Show overflow levels in Crop Milestone display."
        s.overflowChat -> "Send a chat message when gaining an overflow milestone level."
        else -> null
    }

    override fun id(): String = "crop_milestone_progress"
    override fun displayName(): String = "Crop Milestone Progress"
    override fun hudIslands(): Set<Island> = setOf(Island.GARDEN)
    override fun width(font: Font?): Int = shown().maxOfOrNull { (icon, text) -> (if (icon != null) 18 else 0) + font!!.width(text) } ?: 0
    override fun height(font: Font?): Int = shown().size * ROW
    override fun visible(): Boolean = isEnabled() && lines.isNotEmpty() && inGarden()
    override fun previewMode(): String = if (visible()) "live" else "sample"
    override fun render(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) {
        shown().forEachIndexed { i, (icon, text) ->
            var cx = x
            val cy = y + i * ROW
            if (icon != null) {
                graphics.item(icon, cx, cy)
                cx += 18
            }
            graphics.text(font, Component.literal(text), cx, cy + 4, 0xFFFFFFFF.toInt())
        }
    }

    override fun renderPreview(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) = render(graphics, font, x, y)

    private fun shown(): List<Pair<ItemStack?, String>> = lines.ifEmpty { SAMPLE }

    private fun inGarden() = HypixelModApi.currentIsland() == Island.GARDEN

    override fun onEnable() {
        toolKey = ""
        toolCounter = -1
        gains.clear()
        breaks.clear()
        diagnostics.enable(
            "withoutTool=${s.showWithoutTool.value()} warn=${s.warnClose.value()} format=${s.timeFormat.value()} maxTier=${s.maxTier.value()} " +
                "text=${s.text.filterValues { it.value() }.keys} overflow=${s.overflowDisplay.value()}/${s.overflowChat.value()}",
        )
    }

    override fun onDisable() = diagnostics.disable()

    fun onBlockBreak(state: BlockState) {
        if (!isEnabled() || !inGarden()) return
        val crop = Crop.byBlock(BuiltInRegistries.BLOCK.getKey(state.block).toString()) ?: return
        lastBrokenCrop = crop
        val now = System.currentTimeMillis()
        lastBrokenAt = now
        lastFarmAt = now
        breaks.addLast(now)
        while (breaks.size > MAX_SAMPLES) breaks.removeFirst()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val client = Minecraft.getInstance()
        val player = client.player
        if (!inGarden() || player == null) {
            lines = emptyList()
            return
        }
        val garden = GardenProfileStore.current()
        readMenu(client, garden)
        val now = System.currentTimeMillis()
        val held = player.mainHandItem
        val toolCrop = heldCrop(held)
        countTool(held, toolCrop, garden, now)
        if (now - lastFarmAt > s.resetSeconds.intValue() * 1000L) {
            gains.clear()
            breaks.clear()
        }
        val crop = toolCrop ?: if (s.showWithoutTool.value()) garden.lastGainedCrop?.let { runCatching { Crop.valueOf(it) }.getOrNull() } else null
        lines = if (crop == null) emptyList() else build(crop, garden, toolCrop == crop, now)
        diagnostics.status {
            "crop=$crop tool=$toolKey counter=$toolCounter known=${garden.cropMilestones.size} cps=${"%.1f".format(Locale.ROOT, cropsPerSecond(now))} " +
                "bps=${"%.2f".format(Locale.ROOT, blocksPerSecond(now))} suppressedEvents=$it"
        }
    }

    private fun heldCrop(held: ItemStack): Crop? {
        val crop = Crop.byTool(SkyblockItems.skyBlockId(held)) ?: return null
        // The sunflower hoe farms both flowers; the last broken one decides.
        if (crop == Crop.SUNFLOWER && lastBrokenCrop == Crop.MOONFLOWER) return Crop.MOONFLOWER
        return crop
    }

    /** The tool's crop counter grows by the crops each break gives; that growth is added to the milestone. */
    private fun countTool(held: ItemStack, crop: Crop?, garden: GardenProfileStore.Garden, now: Long) {
        val tag = if (crop != null) SkyblockItems.readTag(held) else null
        val counter = tag?.let {
            it.getLongOr("farmed_cultivating", -1L).takeIf { v -> v >= 0 } ?: it.getLongOr("mined_crops", -1L).takeIf { v -> v >= 0 }
        } ?: -1L
        val key = if (tag == null) "" else SkyblockItems.skyBlockId(held) + ":" + tag.getStringOr("uuid", "")
        if (key != toolKey || counter < 0) {
            toolKey = key
            toolCounter = counter
            return
        }
        val gained = counter - toolCounter
        toolCounter = counter
        if (gained <= 0 || gained > MAX_GAIN || crop == null) return
        val before = garden.cropMilestones[crop.name]
        garden.lastGainedCrop = crop.name
        lastFarmAt = now
        gains.addLast(longArrayOf(now, gained))
        while (gains.size > MAX_SAMPLES) gains.removeFirst()
        if (before == null) return
        val after = before + gained
        garden.cropMilestones[crop.name] = after
        val oldTier = CropMilestones.tierFromCount(crop, before)
        val newTier = CropMilestones.tierFromCount(crop, after)
        if (newTier != oldTier) {
            diagnostics.event("TIER crop=$crop $oldTier->$newTier count=$after")
            if (s.overflowChat.value() && newTier > CropMilestones.maxTier()) overflowLevelUp(crop, maxOf(oldTier, CropMilestones.maxTier()), newTier)
        }
        if (now / 10_000 != (now - 50) / 10_000) GardenProfileStore.save()
    }

    private fun readMenu(client: Minecraft, garden: GardenProfileStore.Garden) {
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return
        if (screen.title.string.trim() != CropMilestones.MENU_TITLE) return
        var changed = 0
        for (slot in screen.menu.slots) {
            if (!slot.hasItem()) continue
            val (crop, total) = CropMilestones.menuEntry(SkyblockItems.loreLines(slot.item)) ?: continue
            if (garden.cropMilestones.put(crop.name, total) != total) changed++
        }
        if (changed > 0) {
            diagnostics.event("MENU crops=$changed known=${garden.cropMilestones.size}")
            GardenProfileStore.save()
        }
    }

    private fun build(crop: Crop, garden: GardenProfileStore.Garden, farming: Boolean, now: Long): List<Pair<ItemStack?, String>> {
        val out = ArrayList<Pair<ItemStack?, String>>()
        val count = garden.cropMilestones[crop.name]
        if (count != null) {
            val p = CropMilestones.progress(crop, count, s.maxTier.value(), s.overflowDisplay.value())
            val text = EnumMap<Line, Pair<ItemStack?, String>>(Line::class.java)
            text[Line.TITLE] = null to "§6Crop Milestones"
            text[Line.MILESTONE_TIER] = icon(crop) to if (p.maxed) "§7${crop.cropName} §eMAXED" else "§7${crop.cropName} §8${p.tier}➜§3${p.nextTier}"
            text[Line.NUMBER_OUT_OF_TOTAL] = null to if (p.maxed) "§7Counter: §e${CropMilestones.separators(count)}"
            else "§e${CropMilestones.separators(p.have)}§8/§e${CropMilestones.separators(p.need)}"
            text[Line.PERCENTAGE] = null to if (p.maxed) "§7Percentage: §e100%" else "§7Percentage: §e" + String.format(Locale.ROOT, "%.2f%%", p.percent * 100)
            val cps = cropsPerSecond(now)
            if (farming && cps > 0) {
                if (!p.maxed) {
                    val secondsLeft = ((p.need - p.have) / cps).toLong()
                    text[Line.TIME] = null to "§7In §b" + CropMilestones.formatTime(secondsLeft, s.timeFormat.value())
                    warnClose(crop, p, secondsLeft, now)
                }
                val perSecond = cps.toLong()
                text[Line.CROPS_PER_SECOND] = null to "§7Crops/Second§8: §e${CropMilestones.separators(perSecond)}"
                text[Line.CROPS_PER_MINUTE] = null to "§7Crops/Minute§8: §e${CropMilestones.separators(perSecond * 60)}"
                text[Line.CROPS_PER_HOUR] = null to "§7Crops/Hour§8: §e${CropMilestones.separators(perSecond * 3600)}"
                val bps = String.format(Locale.ROOT, "%,.${s.precision.intValue()}f", blocksPerSecond(now))
                text[Line.BLOCKS_PER_SECOND] = null to "§7Blocks/Second§8: §e$bps"
            }
            for ((line, setting) in s.text) if (setting.value()) text[line]?.let(out::add)
        }
        if (count == null) out.add(null to "§cOpen §e/cropmilestones §cto update!")
        return out
    }

    /** Title countdown with a tick sound once per tier, while breaking crops and at most 6 seconds before the tier. */
    private fun warnClose(crop: Crop, p: CropMilestones.Progress, secondsLeft: Long, now: Long) {
        if (!s.warnClose.value() || now - lastBrokenAt > 500 || secondsLeft > 6) return
        if (p.tier != lastWarnedTier) {
            lastWarnedTier = p.tier
            countdownUntil = now + secondsLeft * 1000
            lastCountdownSecond = -1
            diagnostics.event("WARN crop=$crop next=${p.nextTier} seconds=$secondsLeft")
        }
        val left = (countdownUntil - now + 999) / 1000
        if (left <= 0 || left == lastCountdownSecond) return
        lastCountdownSecond = left
        TitleAlertStack.show(Component.literal("§b${crop.cropName} ${p.nextTier} in ${left}s"), null, 25)
        Minecraft.getInstance().soundManager.play(SimpleSoundInstance.forUI(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.0f, 1.0f))
    }

    private fun overflowLevelUp(crop: Crop, oldTier: Int, newTier: Int) {
        val bar = "§3§l---------------------------------------------"
        PlayerAlerts.chat(bar)
        PlayerAlerts.chat("  §b§lGARDEN MILESTONE §3${crop.cropName} §8$oldTier➜§3$newTier")
        PlayerAlerts.chat("  §a§lREWARDS")
        PlayerAlerts.chat("    §8+§b1 Flexing Point")
        PlayerAlerts.chat(bar)
        Minecraft.getInstance().soundManager.play(SimpleSoundInstance.forUI(SoundEvents.PLAYER_LEVELUP, 1.0f, 1.0f))
    }

    private fun cropsPerSecond(now: Long): Double {
        val first = gains.peekFirst() ?: return 0.0
        val span = ((now - first[0]) / 1000.0).coerceAtLeast(1.0)
        return gains.sumOf { it[1] } / span
    }

    private fun blocksPerSecond(now: Long): Double {
        val first = breaks.peekFirst() ?: return 0.0
        val span = ((now - first) / 1000.0).coerceAtLeast(1.0)
        return breaks.size / span
    }

    enum class Line(val title: String, val default: Boolean) {
        TITLE("Title", true),
        MILESTONE_TIER("Milestone Tier", true),
        NUMBER_OUT_OF_TOTAL("Number Out Of Total", true),
        TIME("Time", true),
        CROPS_PER_SECOND("Crops/Second", false),
        CROPS_PER_MINUTE("Crops/Minute", true),
        CROPS_PER_HOUR("Crops/Hour", false),
        BLOCKS_PER_SECOND("Blocks/Second", true),
        PERCENTAGE("Percentage", false),
    }

    private class Settings {
        val showWithoutTool = BooleanSetting("Show Without Tool", false)
        val warnClose = BooleanSetting("Warn When Close", false)
        val timeFormat = ChoiceSetting("Time Format", "Year", "Year", "Day", "Hour", "Minute", "Second")
        val maxTier = BooleanSetting("Maxed Milestone", false)
        val text: Map<Line, BooleanSetting> = EnumMap<Line, BooleanSetting>(Line::class.java).apply {
            for (line in Line.entries) put(line, BooleanSetting(line.title, line.default))
        }
        val precision = NumberSetting("Block Broken Precision", 0f, 6f, 2f, true)
        val resetSeconds = NumberSetting("Seconds Before Reset", 2f, 60f, 5f, true)
        val overflowDisplay = BooleanSetting("Overflow Display", "Crop Milestone Display", false)
        val overflowChat = BooleanSetting("Overflow Chat", "Chat", false)

        fun all(): List<Setting> = listOf<Setting>(showWithoutTool, warnClose, timeFormat, maxTier) + text.values +
            listOf(precision, resetSeconds, overflowDisplay, overflowChat)
    }

    companion object {
        private const val ROW = 17
        private const val MAX_SAMPLES = 400
        private const val MAX_GAIN = 100_000L

        private fun icon(crop: Crop): ItemStack = ItemStack(
            when (crop) {
                Crop.WHEAT -> Items.WHEAT
                Crop.CARROT -> Items.CARROT
                Crop.POTATO -> Items.POTATO
                Crop.NETHER_WART -> Items.NETHER_WART
                Crop.PUMPKIN -> Items.CARVED_PUMPKIN
                Crop.MELON -> Items.MELON_SLICE
                Crop.COCOA_BEANS -> Items.COCOA_BEANS
                Crop.SUGAR_CANE -> Items.SUGAR_CANE
                Crop.CACTUS -> Items.CACTUS
                Crop.MUSHROOM -> Items.RED_MUSHROOM_BLOCK
                Crop.SUNFLOWER -> Items.SUNFLOWER
                Crop.MOONFLOWER -> Items.BLUE_ORCHID
                Crop.WILD_ROSE -> Items.ROSE_BUSH
            },
        )

        private val SAMPLE by lazy {
            listOf(
            null to "§6Crop Milestones",
            icon(Crop.PUMPKIN) to "§7Pumpkin §822➜§323",
            null to "§e12,300§8/§e100,000",
            null to "§7In §b12m 34s",
            null to "§7Crops/Minute§8: §e12,345",
            null to "§7Blocks/Second§8: §e19.85",
            )
        }

        @JvmField
        val INSTANCE = CropMilestonesModule(Settings())
    }
}
