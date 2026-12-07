package geiler.addons.client.module.impl

import com.mojang.blaze3d.platform.InputConstants
import com.mojang.blaze3d.vertex.PoseStack
import geiler.addons.client.farming.GardenPlotGrid
import geiler.addons.client.farming.HeldTools
import geiler.addons.client.farming.PestApi
import geiler.addons.client.farming.PestSpawnChatParser
import geiler.addons.client.hud.HudLine
import geiler.addons.client.hud.TextLinesPanel
import geiler.addons.client.hud.TitleAlertStack
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.ClientKeyMappingRegistrar
import geiler.addons.client.module.KeyMappingMirror
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleAction

import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.Setting
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.module.TextSetting
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.PlayerAlerts
import geiler.addons.client.utility.SkyblockItems
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.network.protocol.game.ClientboundSoundPacket
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3

/** The pest vacuum or lasso in the main hand ("VACUUM" or "LASSO"), else null; the one classifier is [HeldTools]. */
internal fun heldPestTool(): String? =
    HeldTools.of(Minecraft.getInstance().player?.mainHandItem).takeIf { HeldTools.isPestTool(it) }?.name

/**
 * SkyHanni's Pest Spawn (LGPL-2.1, behavior ported): a title with how many pests spawned on which plot, the chat line in
 * Hypixel style, compact (click to teleport) or hidden, and the spawn sound default, muted, repeated or the plumber tune.
 */
class PestSpawnModule private constructor(private val s: Settings) : Module(
    "Pest Spawn",
    "Title, chat format and sound when pests spawn in the Garden.",
    Category.FARMING,
    false,
    s.chatFormat, s.showTitle, s.soundMode, s.soundName, s.pitch, s.repeatFrequency, s.repeatAmount, s.testSound,
) {
    private class Settings {
        val chatFormat = ChoiceSetting("Chat Message Format", HYPIXEL, HYPIXEL, COMPACT, DISABLED)
        val showTitle = BooleanSetting("Show Title", true)
        val soundMode = ChoiceSetting("Spawn Sound", "Default", "Default", "Muted", "Custom", "Plumber")
        val soundName = TextSetting("Notification Sound", "block.note_block.bass", 64)
        val pitch = NumberSetting("Pitch", 0.5f, 2f, 1.4920635f)
        val repeatFrequency = NumberSetting("Repeat Frequency", 50f, 1000f, 150f, true)
        val repeatAmount = NumberSetting("Repeat Amount", 1f, 20f, 3f, true)
        val testSound = ModuleAction("Test Sound", Runnable { INSTANCE.repeatSound() })
    }

    private val diagnostics = moduleDiagnostics(Category.FARMING, 8, 100L, 200)
    private var lastSound = 0L
    private val notes = ArrayDeque<Pair<Long, Float>>()
    private var titles = 0

    init {
        group(
            SettingGroup(null, s.chatFormat, s.showTitle, s.soundMode),
            SettingGroup.folded("Sound Settings", s.soundName, s.pitch, s.repeatFrequency, s.repeatAmount, s.testSound),
        )
    }

    override fun settingTooltip(setting: Setting): String? = when (setting) {
        s.chatFormat -> "Change how the pest spawn chat message should be formatted."
        s.showTitle -> "Show a Title when a pest spawns."
        s.soundMode -> "Mute or replace the default spawn sound with a custom one."
        s.soundName -> "The sound played for the notification."
        s.pitch -> "The pitch of the notification sound."
        s.repeatFrequency -> "Change how often the sound should be repeated in milliseconds."
        s.repeatAmount -> "Change the amount of times the sound should be repeated."
        else -> null
    }

    override fun onEnable() = diagnostics.enable("format=${s.chatFormat.value()} title=${s.showTitle.value()} sound=${s.soundMode.value()}")

    override fun onDisable() {
        notes.clear()
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val now = System.currentTimeMillis()
        while (notes.isNotEmpty() && notes.first().first <= now) {
            ModuleSounds.play(s.soundName.value(), 1f, notes.removeFirst().second)
        }
        diagnostics.status { "garden=${HypixelModApi.onGarden()} titles=$titles queuedNotes=${notes.size} suppressedEvents=$it" }
    }

    fun onChatMessage(plain: String) {
        if (!isEnabled() || !HypixelModApi.onGarden()) return
        val spawn = PestSpawnChatParser.parseSpawn(plain).orElse(null) ?: return
        if (spawn.whileOffline()) return
        val plot = spawn.plotNames().firstOrNull() ?: return
        val text = PestApi.spawnText(spawn.amount(), plot)
        if (s.showTitle.value()) {
            titles++
            TitleAlertStack.show(Component.literal(text), null, 140)
        }
        if (s.chatFormat.value() == COMPACT) {
            val tp = PestApi.tpName(plot)
            Minecraft.getInstance().gui?.hud?.chat?.addClientSystemMessage(Component.literal(text).withStyle { style ->
                style.withClickEvent(ClickEvent.RunCommand("/plottp $tp"))
                    .withHoverEvent(HoverEvent.ShowText(Component.literal("§eClick to run /plottp $tp!")))
            })
        }
        diagnostics.event("SPAWN amount=${spawn.amount()} plot=$plot format=${s.chatFormat.value()}")
    }

    /** Hides Hypixel's spawn lines and the teleport line after them unless the format is Hypixel Style. */
    fun shouldHide(plain: String): Boolean {
        if (!isEnabled() || s.chatFormat.value() == HYPIXEL || !HypixelModApi.onGarden()) return false
        PestSpawnChatParser.parseSpawn(plain).orElse(null)?.let { return !it.whileOffline() }
        return plain.trim() == "CLICK HERE to teleport to the plot!" && System.currentTimeMillis() - PestApi.lastSpawnAt < 1_000L
    }

    /** True cancels the packet's sound. */
    fun onSound(packet: ClientboundSoundPacket, soundId: String): Boolean {
        if (!isEnabled() || !HypixelModApi.onGarden()) return false
        val player = Minecraft.getInstance().player ?: return false
        val distance = player.position().distanceTo(Vec3(packet.x, packet.y, packet.z))
        if (!PestApi.isSpawnSound(soundId, packet.volume, packet.pitch, distance)) return false
        val mode = s.soundMode.value()
        when (mode) {
            "Default" -> return false
            "Custom" -> repeatSound()
            "Plumber" -> plumber()
        }
        lastSound = System.currentTimeMillis()
        diagnostics.event("SOUND mode=$mode")
        return true
    }

    fun repeatSound() {
        val now = System.currentTimeMillis()
        if (now - lastSound < 5_000L) return
        repeat(s.repeatAmount.intValue()) { notes.add(now + it * s.repeatFrequency.intValue().toLong() to s.pitch.value()) }
    }

    private fun plumber() {
        val now = System.currentTimeMillis()
        if (now - lastSound < 5_000L) return
        var at = now
        for ((delay, pitch) in PLUMBER) {
            at += delay
            notes.add(at to pitch)
        }
    }

    companion object {
        const val HYPIXEL = "Hypixel Style"
        const val COMPACT = "Compact"
        const val DISABLED = "Disabled"
        private const val E = 0.890899f
        private const val C = 0.707107f
        private const val G = 1.059463f
        private const val LOW_G = 0.529732f

        /** SkyHanni's plumber theme: (delay before the note in ms, pitch). */
        private val PLUMBER = listOf(0L to E, 166L to E, 333L to E, 333L to C, 166L to E, 333L to G, 666L to LOW_G)

        @JvmField
        val INSTANCE = PestSpawnModule(Settings())
    }
}

/**
 * SkyHanni's Pest Finder (LGPL-2.1, behavior ported): a display of the infested plots from [PestApi], their borders and
 * names in the world, a key that teleports to the nearest infested plot, and a "No pests!" title.
 */
class PestFinderModule private constructor(private val s: Settings) : Module(
    "Pest Finder",
    "Show where the pests are in the Garden and teleport to them.",
    Category.FARMING,
    false,
    s.showDisplay, s.showPlotInWorld, s.visibility, s.whenToShow, s.showAfter, s.noPestTitle, s.teleportKey.setting,
    s.alwaysTp, s.backToGarden, s.ignoreSingle,
) {
    private class Settings {
        val showDisplay = BooleanSetting("Display", false)
        val showPlotInWorld = BooleanSetting("Show Plot in World", true)
        val visibility = ChoiceSetting("Plot Visibility Type", "Both", "Border", "Name", "Both")
        val whenToShow = ChoiceSetting("When to Show", BOTH, ALWAYS, BOTH, VACUUM, LASSO)
        val showAfter = NumberSetting("Show After Holding", 0f, 10f, 1f, true)
        val noPestTitle = BooleanSetting("No Pests Title", false)
        val teleportKey = KeyMappingMirror(TELEPORT_KEY, "Teleport Hotkey")
        val alwaysTp = BooleanSetting("Always Teleport", false)
        val backToGarden = BooleanSetting("Back to Garden", false)
        val ignoreSingle = BooleanSetting("Ignore Single Pest Plots", false)
    }

    private val diagnostics = moduleDiagnostics(Category.FARMING, 12, 100L, 400)
    private var lastVacuum = 0L
    private var lastLasso = 0L
    private var lastKey = 0L
    private var teleports = 0

    val hud = TextLinesPanel(
        "pest_finder", "Pest Finder", this, { s.showDisplay.value() && heldAllows() }, ::lines,
        listOf(
            HudLine("§6Total pests: §e3§6/§e8", WHITE),
            HudLine("§e2 §cpests §7in §b4", WHITE),
            HudLine("§e1+? §cpest §7in §b12", WHITE),
        ),
        setOf(Island.GARDEN),
        onClick = { _, y, button -> button == 0 && clickRow(y) },
    )

    init {
        group(
            SettingGroup(null, s.showDisplay, s.showPlotInWorld, s.visibility, s.whenToShow, s.showAfter, s.noPestTitle),
            SettingGroup("Teleport", s.teleportKey.setting, s.alwaysTp, s.backToGarden, s.ignoreSingle),
        )
    }

    override fun settingTooltip(setting: Setting): String? = when (setting) {
        s.showDisplay -> "Show a display with all known pest locations."
        s.showPlotInWorld -> "Mark infested plots in the world."
        s.visibility -> "Choose how to show infested plots in the world."
        s.whenToShow -> "Change when the pest display and plot markers should be visible in the Garden."
        s.showAfter -> "How many seconds the plot borders should remain visible for after switching away from the item(s) in When to Show."
        s.noPestTitle -> "Show a Title in case of No pests."
        s.alwaysTp -> "Allow teleporting with the Teleport Hotkey even when you're already in an infested plot."
        s.backToGarden -> "Make the Teleport Hotkey warp you to Garden if you don't have any pests."
        s.ignoreSingle -> "Make the Teleport Hotkey ignore plots with exactly one Pest. Useful when leaving one Pest alive for Infiltration."
        else -> null
    }

    override fun onEnable() {
        PestApi.log = { diagnostics.event(it) }
        diagnostics.enable("display=${s.showDisplay.value()} world=${s.showPlotInWorld.value()} when=${s.whenToShow.value()}")
    }

    override fun onDisable() {
        PestApi.log = null
        diagnostics.disable()
    }

    private fun active() = isEnabled() && HypixelModApi.onGarden()

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        if (PestApi.log == null) PestApi.log = { diagnostics.event(it) }
        val now = System.currentTimeMillis()
        when (heldPestTool()) {
            "VACUUM" -> lastVacuum = now
            "LASSO" -> lastLasso = now
        }
        val mc = Minecraft.getInstance()
        while (TELEPORT_KEY.consumeClick()) {
            if (mc.gui.screen() == null && active() && now - lastKey >= 2_000L) {
                lastKey = now
                teleportNearest()
            }
        }
        diagnostics.status {
            "garden=${HypixelModApi.onGarden()} total=${PestApi.state().total} infested=${PestApi.summary()} held=${heldPestTool()} " +
                "teleports=$teleports suppressedEvents=$it"
        }
    }

    private fun lines(): List<HudLine> = if (!active()) emptyList() else PestApi.finderRows(PestApi.state()).map { HudLine(it, WHITE) }

    private fun clickRow(localY: Double): Boolean {
        val font = Minecraft.getInstance().font
        val row = ((localY - hud.padding()) / (font.lineHeight + 1)).toInt()
        val state = PestApi.state()
        val infested = state.infested()
        when {
            row in 1..infested.size -> tp(state.name(infested[row - 1]))
            infested.isEmpty() && state.total != 0 && row == 2 -> PlayerAlerts.command("desk")
            infested.isEmpty() && state.total != 0 && row == 3 -> PlayerAlerts.command("widget")
            else -> return false
        }
        return true
    }

    private fun tp(name: String) {
        teleports++
        PlayerAlerts.command("plottp ${PestApi.tpName(name)}")
        diagnostics.event("TELEPORT plot=$name")
    }

    private fun heldAllows(): Boolean {
        val held = heldPestTool()
        return when (s.whenToShow.value()) {
            ALWAYS -> true
            VACUUM -> held == "VACUUM"
            LASSO -> held == "LASSO"
            else -> held != null
        }
    }

    private fun recentlyHeld(): Boolean {
        val window = s.showAfter.intValue() * 1_000L
        val now = System.currentTimeMillis()
        val vacuum = now - lastVacuum <= window
        val lasso = now - lastLasso <= window
        return when (s.whenToShow.value()) {
            ALWAYS -> true
            VACUUM -> vacuum
            LASSO -> lasso
            else -> vacuum || lasso
        }
    }

    private fun showInWorld() = active() && s.showPlotInWorld.value() && (heldAllows() || recentlyHeld())

    fun teleportNearest() {
        val player = Minecraft.getInstance().player ?: return
        if (!HypixelModApi.onGarden()) PlayerAlerts.chat("§cThis command only works while on the Garden!")
        val state = PestApi.state()
        val plot = state.nearest(player.x, player.z, s.ignoreSingle.value())
        if (plot == null) {
            if (s.backToGarden.value()) PlayerAlerts.command("warp garden") else PlayerAlerts.chat("§cNo infested plots detected to warp to!")
            return
        }
        if (playerPlot() == plot && !s.alwaysTp.value()) {
            PlayerAlerts.chat("§cYou're already in an infested plot!")
            return
        }
        tp(state.name(plot))
    }

    private fun playerPlot(): Int? {
        val p = Minecraft.getInstance().player ?: return null
        return GardenPlotGrid.plotAt(p.x, p.y, p.z).map { it.id }.orElse(null)
    }

    fun onChatMessage(plain: String) {
        if (!active() || !s.noPestTitle.value()) return
        if (plain == PestApi.NO_PESTS) TitleAlertStack.show(Component.literal("§eNo pests!"), null, 40)
    }

    fun render(context: LevelRenderContext) {
        if (!showInWorld()) return
        val state = PestApi.state()
        val infested = state.infested()
        if (infested.isEmpty()) return
        val visibility = s.visibility.value()
        val border = visibility != "Name"
        val name = visibility != "Border"
        val mc = Minecraft.getInstance()
        val cam = mc.gameRenderer.mainCamera().position()
        val buffers = WorldRenderBuffer.current()
        val inside = playerPlot()
        for (id in infested) {
            val plot = GardenPlotGrid.plotById(id).orElse(null) ?: continue
            if (id == inside) {
                if (border) renderPlot(context.poseStack(), buffers, cam, plot, RED, DARK_RED)
                continue
            }
            if (border) renderPlot(context.poseStack(), buffers, cam, plot, GOLD, RED)
            if (name) {
                EspRenderer.renderBox(
                    context.poseStack(), buffers, plot.centerX() - cam.x, 0.0, plot.centerZ() - cam.z, 1.0, 1.0, 1.0,
                    RED_FILL, RED, 1f, false,
                )
            }
        }
        GeilerAddonsRenderTypes.endBatches(buffers)
    }

    fun renderHud(graphics: GuiGraphicsExtractor) {
        if (!showInWorld() || s.visibility.value() == "Border") return
        val mc = Minecraft.getInstance()
        if (mc.gui.hud.isHidden()) return
        val state = PestApi.state()
        val inside = playerPlot()
        val camera = mc.gameRenderer.mainCamera()
        for (id in state.infested()) {
            if (id == inside) continue
            val plot = GardenPlotGrid.plotById(id).orElse(null) ?: continue
            val pests = state.pests(id)
            val number = if (state.inaccurate(id)) "?" else "$pests"
            val text = "§e$number §c${PestApi.pluralize(pests, "pest")} §7in §b${state.name(id)}"
            ProjectedLabelRenderer.drawFloatingText(
                graphics, camera, mc.font, Vec3(plot.centerX() + 0.5, camera.position().y + 0.5, plot.centerZ() + 0.5), text, WHITE, 1.5f,
            )
        }
    }

    /** SkyHanni `renderPlot`: corner posts, a post every 4 blocks along each side and a ring every 4 blocks from Y 66 to 102. */
    internal fun renderPlot(pose: PoseStack, buffers: WorldRenderBuffer.BufferSource, cam: Vec3, plot: GardenPlotGrid.Plot, line: Int, corner: Int) {
        val x0 = plot.minX - cam.x
        val z0 = plot.minZ - cam.z
        val y0 = MIN_Y - cam.y
        val y1 = MAX_Y - cam.y
        val size = GardenPlotGrid.PLOT_SIZE
        for (i in listOf(0.0, size)) for (j in listOf(0.0, size)) {
            EspRenderer.renderLine(pose, buffers, x0 + i, y0, z0 + j, x0 + i, y1, z0 + j, corner, 3f, true)
        }
        var d = 4.0
        while (d < size) {
            EspRenderer.renderLine(pose, buffers, x0 + d, y0, z0, x0 + d, y1, z0, line, 2f, true)
            EspRenderer.renderLine(pose, buffers, x0 + d, y0, z0 + size, x0 + d, y1, z0 + size, line, 2f, true)
            EspRenderer.renderLine(pose, buffers, x0, y0, z0 + d, x0, y1, z0 + d, line, 2f, true)
            EspRenderer.renderLine(pose, buffers, x0 + size, y0, z0 + d, x0 + size, y1, z0 + d, line, 2f, true)
            d += 4.0
        }
        var y = MIN_Y
        while (y <= MAX_Y) {
            val ry = y - cam.y
            EspRenderer.renderLine(pose, buffers, x0, ry, z0, x0, ry, z0 + size, line, 2f, true)
            EspRenderer.renderLine(pose, buffers, x0, ry, z0 + size, x0 + size, ry, z0 + size, line, 2f, true)
            EspRenderer.renderLine(pose, buffers, x0 + size, ry, z0 + size, x0 + size, ry, z0, line, 2f, true)
            EspRenderer.renderLine(pose, buffers, x0 + size, ry, z0, x0, ry, z0, line, 2f, true)
            y += 4.0
        }
    }

    companion object {
        const val ALWAYS = "Always"
        const val BOTH = "Vacuum or Lasso in hand"
        const val VACUUM = "Vacuum in hand"
        const val LASSO = "Lasso in hand"
        private const val MIN_Y = 66.0
        private const val MAX_Y = 102.0
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val RED = 0xFFFF5555.toInt()
        private const val DARK_RED = 0xFFAA0000.toInt()
        private const val GOLD = 0xFFFFAA00.toInt()
        private const val RED_FILL = 0x80FF5555.toInt()

        private val TELEPORT_KEY: KeyMapping = ClientKeyMappingRegistrar.register(
            KeyMapping("key.geileraddons.pest_finder_teleport", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.value, KeyMapping.Category.GAMEPLAY),
        )

        @JvmField
        val INSTANCE = PestFinderModule(Settings())
    }
}

/** SkyHanni's Mute Vacuum (LGPL-2.1, behavior ported): mutes the pest vacuum's right-click sound in the Garden. */
class MuteVacuumModule private constructor() : Module(
    "Mute Vacuum",
    "Mute the pest vacuum when using its right click ability.",
    Category.FARMING,
    false,
) {
    private val diagnostics = moduleDiagnostics(Category.FARMING, 4, 100L, 50)
    private var muted = 0

    override fun onEnable() = diagnostics.enable("")
    override fun onDisable() = diagnostics.disable()

    fun onSound(soundId: String): Boolean {
        if (!isEnabled() || !HypixelModApi.onGarden() || soundId != "minecraft:entity.wither.shoot") return false
        if (++muted % 50 == 1) diagnostics.event("MUTED count=$muted")
        return true
    }

    companion object {
        @JvmField
        val INSTANCE = MuteVacuumModule()
    }
}

/**
 * SkyHanni's Pest Timer (LGPL-2.1, behavior ported): time since the last pest spawn, the pest cooldown from the Pests
 * widget and the average spawn time, with a warning before the cooldown ends.
 */
class PestTimerModule private constructor(private val s: Settings) : Module(
    "Pest Timer",
    "Show the time since the last pest spawned in your garden.",
    Category.FARMING,
    false,
    *s.all.toTypedArray(),
) {
    private class Settings {
        val farmingTool = BooleanSetting("Holding Farming Tool", "Farming Tool", true)
        val vacuum = BooleanSetting("Holding Vacuum", "Vacuum", false)
        val lasso = BooleanSetting("Holding Lasso", "Lasso", false)
        val lastSpawnText = BooleanSetting("Text Last Pest Spawned", "Last Pest Spawned", true)
        val cooldownText = BooleanSetting("Text Pest Cooldown", "Pest Cooldown", true)
        val averageText = BooleanSetting("Text Average Spawn", "Average Time to Spawn", false)
        val warning = BooleanSetting("Pest Cooldown Warning", false)
        val repeatWarning = BooleanSetting("Repeat Warning", false)
        val warnBefore = NumberSetting("Warn Before Cooldown End", 1f, 30f, 5f, true)
        val customCooldown = BooleanSetting("Custom Pest Cooldown", false)
        val customTime = NumberSetting("Custom Cooldown Time", 75f, 300f, 135f, true)
        val customTimeFinnegan = NumberSetting("Custom Cooldown Time (Finnegan)", 75f, 300f, 75f, true)
        val finnegan = BooleanSetting("Finnegan Pest Eradicator", false)
        val afkTimeout = NumberSetting("AFK Timeout", 5f, 300f, 30f, true)
        val spawnChat = BooleanSetting("Pest Spawn Time Chat Message", false)
        val soundName = TextSetting("Notification Sound", "block.note_block.pling", 64)
        val pitch = NumberSetting("Pitch", 0.5f, 2f, 0.5f)
        val repeatTicks = NumberSetting("Repeat Duration", 1f, 20f, 20f, true)
        val testSound = ModuleAction("Test Sound", Runnable { INSTANCE.playSound() })
        val all = listOf<Setting>(
            farmingTool, vacuum, lasso, lastSpawnText, cooldownText, averageText, warning, repeatWarning, warnBefore,
            customCooldown, customTime, customTimeFinnegan, finnegan, afkTimeout, spawnChat, soundName, pitch, repeatTicks, testSound,
        )
    }

    private val diagnostics = moduleDiagnostics(Category.FARMING, 8, 100L, 300)
    private val widget = geiler.addons.client.farming.PestWidgetReader()
    private var lastSpawnAt = 0L
    private var cooldownEnd = 0L
    private var ready = false
    private var maxPests = false
    private var notDetected = false
    private var widgetSeen = false
    private var spawned = false
    private var warned = false
    private var reminded = false
    private var repeating = false
    private var lastSound = 0L
    private val average = geiler.addons.client.farming.PestSpawnAverage()
    private var ticks = 0
    private var lastLevel: Any? = null

    val hud = TextLinesPanel(
        "pest_timer", "Pest Timer", this, { HypixelModApi.onGarden() && holdingAllowed() }, ::lines,
        listOf(HudLine("§eLast pest spawned: §b8s ago", WHITE), HudLine("§ePest Cooldown: §b1m 8s", WHITE)),
        setOf(Island.GARDEN),
    )

    init {
        group(
            SettingGroup.folded("Only When Holding", s.farmingTool, s.vacuum, s.lasso),
            SettingGroup.folded("Pest Timer Text", s.lastSpawnText, s.cooldownText, s.averageText),
            SettingGroup(null, s.warning, s.repeatWarning, s.warnBefore, s.customCooldown, s.customTime, s.customTimeFinnegan, s.finnegan, s.afkTimeout, s.spawnChat),
            SettingGroup.folded("Sound Settings", s.soundName, s.pitch, s.repeatTicks, s.testSound),
        )
    }

    override fun settingTooltip(setting: Setting): String? = when (setting) {
        s.warning -> "Warn when pests are eligible to spawn."
        s.repeatWarning -> "Repeats the warning sound and title until the loadouts or wardrobe menu is opened, or the pest cooldown expires."
        s.warnBefore -> "Warn this many seconds before the cooldown is over."
        s.customCooldown -> "Set pest cooldown to a custom time after a pest spawns. Useful for equipment swapping."
        s.customTime -> "Set pest cooldown to this amount after a pest spawns."
        s.customTimeFinnegan -> "Set pest cooldown to this amount after a pest spawns when Finnegan's \"Pest Eradicator\" perk is active."
        s.finnegan -> "Turn on while Finnegan's Pest Eradicator perk is active."
        s.afkTimeout -> "Don't include spawn time in average spawn time display when the player goes AFK for at least this many seconds."
        s.spawnChat -> "When a pest spawns, send the time it took to spawn it in chat."
        s.repeatTicks -> "Change how often the sound should be repeated in ticks. Change to 20 for only once per second."
        else -> null
    }

    override fun onEnable() = diagnostics.enable("warning=${s.warning.value()} custom=${s.customCooldown.value()}/${s.customTime.intValue()}")

    override fun onDisable() {
        repeating = false
        diagnostics.disable()
    }

    private fun holdingAllowed(): Boolean {
        val wanted = listOf(s.farmingTool.value(), s.vacuum.value(), s.lasso.value())
        if (wanted.none { it }) return true
        val held = HeldTools.of(Minecraft.getInstance().player?.mainHandItem ?: return false)
        return (s.farmingTool.value() && (held == HeldTools.Group.FARMING_TOOL || held == HeldTools.Group.VACUUM)) ||
            (s.vacuum.value() && held == HeldTools.Group.VACUUM) || (s.lasso.value() && held == HeldTools.Group.LASSO)
    }

    private fun customSeconds() = if (s.finnegan.value()) s.customTimeFinnegan.intValue() else s.customTime.intValue()

    private fun lines(): List<HudLine> {
        if (!HypixelModApi.onGarden()) return emptyList()
        val now = System.currentTimeMillis()
        val out = ArrayList<HudLine>()
        if (s.lastSpawnText.value()) {
            out += HudLine(if (lastSpawnAt == 0L) "§cNo pest spawned since joining." else "§eLast pest spawned: §b${fmt(now - lastSpawnAt)} ago", WHITE)
        }
        if (s.cooldownText.value()) {
            val value = when {
                !widgetSeen -> null
                notDetected -> "§cUnknown"
                maxPests -> "§cMax Pests!"
                ready -> "§aReady!"
                cooldownEnd == 0L -> "§cUnknown"
                cooldownEnd <= now -> "§aReady!"
                else -> fmt(cooldownEnd - now)
            }
            out += HudLine(if (value == null) "§cPests Widget not detected! Enable via /widget!" else "§ePest Cooldown: §b$value", WHITE)
        }
        if (s.averageText.value() && average.sampleCount() > 0) out += HudLine("§eAverage time to spawn: §b${fmt((average.averageSeconds() * 1000).toLong())}", WHITE)
        return out
    }

    private fun fmt(millis: Long) = geiler.addons.client.farming.ComposterRules.format(millis / 1000)

    fun onCropAction() {
        average.onCropAction(System.nanoTime())
    }

    fun onChatMessage(plain: String) {
        if (!isEnabled() || !HypixelModApi.onGarden()) return
        val spawn = PestSpawnChatParser.parseSpawn(plain).orElse(null) ?: return
        val now = System.currentTimeMillis()
        repeating = false
        val counted = average.onSpawn(System.nanoTime(), s.afkTimeout.intValue() * 1_000_000_000L, true, !spawn.whileOffline())
        if (lastSpawnAt != 0L) {
            val took = now - lastSpawnAt
            if (s.spawnChat.value()) PlayerAlerts.chat("§ePests spawned in §b${fmt(took)}")
            diagnostics.event("SPAWN after=${took / 1000}s counted=$counted offline=${spawn.whileOffline()} samples=${average.sampleCount()}")
        }
        spawned = true
        lastSpawnAt = now
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val mc = Minecraft.getInstance()
        if (mc.level !== lastLevel) {
            lastLevel = mc.level
            repeating = false
            average.dropAnchor()
            lastSpawnAt = 0L
        }
        if (!HypixelModApi.onGarden()) return
        ticks++
        val now = System.currentTimeMillis()
        if (ticks % 10 == 0) readWidget(now)
        if (repeating) {
            val title = mc.gui.screen()?.title?.string.orEmpty()
            if (title.contains("Wardrobe") || title.contains("Loadout")) repeating = false
            else if (now - lastSound >= s.repeatTicks.intValue() * 50L) playSound()
        }
        if (ticks % 20 == 0) second(now)
        diagnostics.status {
            "cooldownIn=${if (cooldownEnd == 0L) "none" else ((cooldownEnd - now) / 1000).toString()} ready=$ready max=$maxPests " +
                "widget=$widgetSeen samples=${average.sampleCount()} warned=$warned repeating=$repeating suppressedEvents=$it"
        }
    }

    private fun readWidget(now: Long) {
        val lines = geiler.addons.client.farming.PestWidgetReader.currentTabList().map { ChatText.stripForMatch(it).trim() }
        if (lines.any { it == "Alive: 8" }) {
            widgetSeen = true
            maxPests = true
            cooldownEnd = 0L
            repeating = false
            notDetected = false
            return
        }
        val observation = widget.readCooldown().orElse(null)
        if (observation == null) {
            if (lines.any { it.startsWith("Pests") }) notDetected = true
            return
        }
        widgetSeen = true
        notDetected = false
        val state = observation.state()
        ready = state == geiler.addons.client.farming.PestCooldownText.State.READY
        maxPests = state == geiler.addons.client.farming.PestCooldownText.State.MAX_PESTS
        if (ready || maxPests) {
            cooldownEnd = 0L
            repeating = false
            return
        }
        if (state != geiler.addons.client.farming.PestCooldownText.State.COUNTDOWN) return
        val fromWidget = now + observation.remainingSeconds() * 1000L
        cooldownEnd = if (s.customCooldown.value() && lastSpawnAt != 0L) lastSpawnAt + customSeconds() * 1000L else fromWidget
        if (spawned) {
            warned = false
            reminded = false
            spawned = false
        }
    }

    private fun second(now: Long) {
        if (repeating) {
            if (cooldownEnd <= now) repeating = false else countdown(cooldownEnd - now)
        }
        if (warned || !s.warning.value() || cooldownEnd == 0L) return
        if (cooldownEnd <= now) {
            repeating = false
            TitleAlertStack.show(Component.literal("§cPest Cooldown Has Expired!"), null, 60)
            PlayerAlerts.chat("§cPest spawn cooldown has expired!")
            playSound()
            warned = true
            diagnostics.event("EXPIRED")
            return
        }
        if (reminded) return
        if (cooldownEnd - (s.warnBefore.intValue() + 1) * 1000L <= now) {
            PlayerAlerts.chat("§cPest spawn cooldown expires in ${fmt(cooldownEnd - now)}")
            warned = true
            reminded = true
            diagnostics.event("REMINDER leftS=${(cooldownEnd - now) / 1000}")
            if (s.repeatWarning.value()) {
                countdown(cooldownEnd - now)
                repeating = true
                return
            }
            TitleAlertStack.show(Component.literal("§cPest Cooldown Expires Soon!"), null, 60)
            playSound()
        }
    }

    private fun countdown(left: Long) {
        TitleAlertStack.show(Component.literal("§cPest spawn cooldown expires in ${fmt(left)}"), null, 20)
    }

    fun playSound() {
        lastSound = System.currentTimeMillis()
        ModuleSounds.play(s.soundName.value(), 1f, s.pitch.value())
    }

    companion object {
        private const val WHITE = 0xFFFFFFFF.toInt()

        @JvmField
        val INSTANCE = PestTimerModule(Settings())
    }
}

/**
 * SkyHanni's Pest Waypoint (LGPL-2.1, behavior ported): after a left click with a pest vacuum, the tracker's particle
 * path is fitted (the shared [geiler.addons.client.fishing.ParticlePathFitter]) and the guessed pest spot gets a
 * waypoint, a beam and a line.
 */
class PestWaypointModule private constructor(
    private val hideParticles: BooleanSetting,
    private val drawLine: BooleanSetting,
    private val plotMiddle: BooleanSetting,
    private val showFor: NumberSetting,
) : Module(
    "Pest Waypoint",
    "Show a waypoint of the next pest when using a pest tracker vacuum.",
    Category.FARMING,
    false,
    hideParticles, drawLine, plotMiddle, showFor,
) {
    private val diagnostics = moduleDiagnostics(Category.FARMING, 8, 100L, 200)
    private val fitter = geiler.addons.client.fishing.ParticlePathFitter()
    private var lastUse = 0L
    private var guess: Vec3? = null
    private var isPlotMiddle = false
    private var guesses = 0

    override fun settingTooltip(setting: Setting): String? = when (setting) {
        hideParticles -> "Hide the particles of the ability."
        drawLine -> "Draw a line to the waypoint."
        plotMiddle -> "Mark waypoints that point at the middle of a plot (often a pest that is not found yet)."
        showFor -> "The waypoint will disappear after this number of seconds."
        else -> null
    }

    override fun onEnable() = diagnostics.enable("hide=${hideParticles.value()} line=${drawLine.value()} showFor=${showFor.intValue()}")

    override fun onDisable() {
        reset()
        diagnostics.disable()
    }

    override fun onWorldChanged() = reset()

    private fun reset() {
        lastUse = 0L
        guess = null
        isPlotMiddle = false
        fitter.reset()
    }

    private fun active() = isEnabled() && HypixelModApi.onGarden()

    /** Left click (attack start). */
    fun onAttack() {
        val player = Minecraft.getInstance().player ?: return
        if (!active() || heldPestTool() != "VACUUM" || player.isShiftKeyDown) return
        reset()
        lastUse = System.currentTimeMillis()
    }

    /** True cancels the particle packet. */
    fun onParticle(packet: net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket): Boolean {
        if (!active()) return false
        val type = packet.particle.type
        val hide = hideParticles.value()
        var cancel = hide && type == net.minecraft.core.particles.ParticleTypes.FIREWORK
        if (System.currentTimeMillis() - lastUse > 5_000L) return cancel
        val still = packet.xDist == 0f && packet.yDist == 0f && packet.zDist == 0f
        if (type == net.minecraft.core.particles.ParticleTypes.ENCHANT && packet.count == 10 && packet.maxSpeed == -2f && still) return hide
        if (type != net.minecraft.core.particles.ParticleTypes.ANGRY_VILLAGER || packet.count != 1 || packet.maxSpeed != 0f || !still) return cancel
        cancel = hide
        val player = Minecraft.getInstance().player ?: return cancel
        // The path starts away from the player; a first point next to them is the vacuum itself.
        if (fitter.count() == 0 && player.position().distanceTo(Vec3(packet.x, packet.y, packet.z)) <= 5.0) return cancel
        val now = System.nanoTime()
        if (!fitter.tryAdd(packet.x, packet.y, packet.z, 3.0, now, now)) return cancel
        val solved = fitter.solve() ?: return cancel
        val spot = Vec3(solved[0], solved[1], solved[2])
        guess = spot
        isPlotMiddle = GardenPlotGrid.plotAt(spot.x, spot.y, spot.z).map {
            it.centerX() == kotlin.math.ceil(spot.x) && it.centerZ() == kotlin.math.ceil(spot.z)
        }.orElse(false)
        if (fitter.count() == 4) {
            guesses++
            diagnostics.event("GUESS at=${spot.x.toInt()},${spot.y.toInt()},${spot.z.toInt()} plotMiddle=$isPlotMiddle")
        }
        return cancel
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val spot = guess
        val since = System.currentTimeMillis() - lastUse
        if (spot != null) {
            val player = Minecraft.getInstance().player
            if (since > showFor.intValue() * 1000L) reset()
            else if (player != null && since >= 1_000L && kotlin.math.hypot(spot.x - player.x, spot.z - player.z) <= 8.0) reset()
        }
        if (PestApi.state().total == 0 && fitter.count() > 0 && since > 1_000L) reset()
        diagnostics.status { "garden=${HypixelModApi.onGarden()} points=${fitter.count()} guess=${guess != null} guesses=$guesses suppressedEvents=$it" }
    }

    private fun color() = if (isPlotMiddle && plotMiddle.value()) YELLOW else RED

    fun render(context: LevelRenderContext) {
        val spot = guess ?: return
        if (!active()) return
        val cam = Minecraft.getInstance().gameRenderer.mainCamera().position()
        val buffers = WorldRenderBuffer.current()
        val color = color()
        val fill = (color and 0x00FFFFFF) or (0x66 shl 24)
        val x = kotlin.math.floor(spot.x) - cam.x
        val y = kotlin.math.floor(spot.y) - cam.y
        val z = kotlin.math.floor(spot.z) - cam.z
        EspRenderer.renderBox(context.poseStack(), buffers, x, y, z, 1.0, 1.0, 1.0, fill, color, 2f, false)
        EspRenderer.renderBox(context.poseStack(), buffers, x + 0.375, y + 1, z + 0.375, 0.25, 200.0, 0.25, fill, 0, 0f, false)
        if (drawLine.value()) {
            geiler.addons.client.render.WorldTracer.draw(context.poseStack(), buffers, Vec3(kotlin.math.floor(spot.x) + 0.5, kotlin.math.floor(spot.y) + 0.5, kotlin.math.floor(spot.z) + 0.5), color, 3f)
        }
        GeilerAddonsRenderTypes.endBatches(buffers)
    }

    fun renderHud(graphics: GuiGraphicsExtractor) {
        val spot = guess ?: return
        val mc = Minecraft.getInstance()
        if (!active() || mc.gui.hud.isHidden()) return
        val at = Vec3(kotlin.math.floor(spot.x) + 0.5, kotlin.math.floor(spot.y) + 1.5, kotlin.math.floor(spot.z) + 0.5)
        val camera = mc.gameRenderer.mainCamera()
        ProjectedLabelRenderer.drawFloatingText(graphics, camera, mc.font, at, "§aPest Guess", WHITE, 1.3f)
        if (isPlotMiddle && plotMiddle.value()) {
            ProjectedLabelRenderer.drawFloatingText(graphics, camera, mc.font, at.add(0.0, -0.4, 0.0), "§e(plot middle)", WHITE, 1.0f)
        }
    }

    companion object {
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val RED = 0xFFFF5555.toInt()
        private const val YELLOW = 0xFFFFFF55.toInt()

        @JvmField
        val INSTANCE = PestWaypointModule(
            BooleanSetting("Hide Particles", true),
            BooleanSetting("Draw Line", true),
            BooleanSetting("Differentiate Plot Middle", true),
            NumberSetting("Show For Seconds", 5f, 20f, 15f, true),
        )
    }
}

/**
 * SkyHanni's Spray features (LGPL-2.1, behavior ported): the active spray of the plot you stand in, its expiry notice,
 * a notice for a spray found on entering a plot, and the plot border while a Sprayonator is held.
 */
class SprayModule private constructor(
    private val drawBorder: BooleanSetting,
    private val display: BooleanSetting,
    private val showNotSprayed: BooleanSetting,
    private val expiryNotice: BooleanSetting,
    private val newSprayNotice: BooleanSetting,
) : Module(
    "Spray",
    "Show the active spray of your plot and when sprays expire.",
    Category.FARMING,
    false,
    drawBorder, display, showNotSprayed, expiryNotice, newSprayNotice,
) {
    private val diagnostics = moduleDiagnostics(Category.FARMING, 8, 100L, 300)
    private val widget = geiler.addons.client.farming.PestWidgetReader()
    private var ticks = 0
    private var wasInGarden = false
    private var lastSprayonator: String? = null
    private var lastSprayonatorAt = 0L

    val hud = TextLinesPanel(
        "spray_display", "Active Plot Spray Display", this, { display.value() && HypixelModApi.onGarden() }, ::lines,
        listOf(HudLine("§eSprayed with §aCompost §7- §b12m 3s", WHITE)),
        setOf(Island.GARDEN),
    )

    override fun settingTooltip(setting: Setting): String? = when (setting) {
        drawBorder -> "Draw plots border when holding the Sprayonator."
        display -> "Show the active spray and duration for your current plot."
        showNotSprayed -> "Also show if current plot is not sprayed."
        expiryNotice -> "Show a notification in chat when a spray runs out in any plot."
        newSprayNotice -> "Send a message in chat if a new spray is detected when entering a plot."
        else -> null
    }

    override fun onEnable() = diagnostics.enable("display=${display.value()} expiry=${expiryNotice.value()} new=${newSprayNotice.value()}")
    override fun onDisable() = diagnostics.disable()

    private fun garden() = geiler.addons.client.farming.GardenProfileStore.current()

    private fun currentPlot(): Int? {
        val p = Minecraft.getInstance().player ?: return null
        return GardenPlotGrid.plotAt(p.x, p.y, p.z).map { it.id }.orElse(null)?.takeIf { it != 0 }
    }

    private fun lines(): List<HudLine> {
        val id = currentPlot() ?: return emptyList()
        val spray = garden().sprays[id]?.takeIf { it.expiresAt > System.currentTimeMillis() }
        val text = if (spray != null) {
            "§eSprayed with §a${spray.type} §7- §b${geiler.addons.client.farming.ComposterRules.format((spray.expiresAt - System.currentTimeMillis()) / 1000)}"
        } else if (showNotSprayed.value()) "§cNot sprayed!" else return emptyList()
        return listOf(HudLine(text, WHITE))
    }

    fun onChatMessage(plain: String) {
        if (!isEnabled() || !HypixelModApi.onGarden()) return
        if (plain.trim() == PestApi.WASHER) {
            val now = System.currentTimeMillis()
            garden().sprays.values.forEach { it.expiresAt = now; it.notified = true }
            geiler.addons.client.farming.GardenProfileStore.save()
            diagnostics.event("WASHED")
            return
        }
        val (plotName, type) = PestApi.parseSprayed(plain) ?: return
        val id = PestApi.state().byName(plotName) ?: return
        val recent = if (System.currentTimeMillis() - lastSprayonatorAt < 5_000L) lastSprayonator else null
        val minutes = PestApi.sprayMinutes(recent)
        garden().sprays[id] = geiler.addons.client.farming.GardenProfileStore.Spray(type, System.currentTimeMillis() + minutes * 60_000L, false)
        geiler.addons.client.farming.GardenProfileStore.save()
        diagnostics.event("SPRAYED plot=$plotName type=$type minutes=$minutes")
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val inGarden = HypixelModApi.onGarden()
        val joined = inGarden && !wasInGarden
        wasInGarden = inGarden
        if (!inGarden) return
        val held = SkyblockItems.skyBlockId(Minecraft.getInstance().player?.mainHandItem ?: return)
        if (PestApi.isSprayonator(held)) {
            lastSprayonator = held
            lastSprayonatorAt = System.currentTimeMillis()
        }
        if (++ticks % 10 == 0) readWidget()
        if (expiryNotice.value() && (joined || ticks % 5 == 3)) notifyExpired(joined)
        diagnostics.status { "plot=${currentPlot()} sprays=${garden().sprays.count { it.value.expiresAt > System.currentTimeMillis() }} suppressedEvents=$it" }
    }

    private fun readWidget() {
        val id = currentPlot() ?: return
        val observation = widget.readSpray().orElse(null) ?: return
        val now = System.currentTimeMillis()
        val sprays = garden().sprays
        val current = sprays[id]?.takeIf { it.expiresAt > now }
        val type = observation.name?.trim()?.takeIf { it in PestApi.SPRAY_TYPES }
        if (type == null || observation.remainingSeconds <= 0) {
            if (current != null) {
                sprays[id] = geiler.addons.client.farming.GardenProfileStore.Spray(current.type, now, true)
                geiler.addons.client.farming.GardenProfileStore.save()
            }
            return
        }
        val expires = now + observation.remainingSeconds * 1000L
        // The widget rounds to the minute; keep a known expiry that agrees with it.
        if (current != null && current.type == type && kotlin.math.abs(current.expiresAt - expires) < 60_000L) return
        val eligible = current == null || current.expiresAt <= expires - 600_000L || current.type != type
        if (eligible && newSprayNotice.value() && expires >= now + 60_000L) {
            val name = PestApi.state().name(id)
            PlayerAlerts.chat("§r§aPlot §r§7- §r§b$name §r§7was sprayed with §r§a$type§r§7!§r")
            PlayerAlerts.chat("§r§7This will expire in §r§a${geiler.addons.client.farming.ComposterRules.format(observation.remainingSeconds.toLong())}§r§7!§r")
        }
        sprays[id] = geiler.addons.client.farming.GardenProfileStore.Spray(type, expires, false)
        geiler.addons.client.farming.GardenProfileStore.save()
        diagnostics.event("WIDGET plot=$id type=$type leftS=${observation.remainingSeconds}")
    }

    private fun notifyExpired(wasAway: Boolean) {
        val now = System.currentTimeMillis()
        val expired = garden().sprays.filter { !it.value.notified && it.value.expiresAt in 1..now }
        if (expired.isEmpty()) return
        expired.values.forEach { it.notified = true }
        geiler.addons.client.farming.GardenProfileStore.save()
        val state = PestApi.state()
        PlayerAlerts.chat(PestApi.expiredText(expired.keys.sorted().map { state.name(it) }, wasAway))
        diagnostics.event("EXPIRED plots=${expired.keys.sorted()} away=$wasAway")
    }

    fun render(context: LevelRenderContext) {
        if (!isEnabled() || !drawBorder.value() || !HypixelModApi.onGarden()) return
        val player = Minecraft.getInstance().player ?: return
        if (!PestApi.isSprayonator(SkyblockItems.skyBlockId(player.mainHandItem))) return
        val plot = GardenPlotGrid.plotAt(player.x, player.y, player.z).orElse(null) ?: return
        val buffers = WorldRenderBuffer.current()
        PestFinderModule.INSTANCE.renderPlot(
            context.poseStack(), buffers, Minecraft.getInstance().gameRenderer.mainCamera().position(), plot, YELLOW, DARK_BLUE,
        )
        GeilerAddonsRenderTypes.endBatches(buffers)
    }

    companion object {
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val YELLOW = 0xFFFFFF55.toInt()
        private const val DARK_BLUE = 0xFF0000AA.toInt()

        @JvmField
        val INSTANCE = SprayModule(
            BooleanSetting("Draw Plot Border", true),
            BooleanSetting("Spray Display", true),
            BooleanSetting("Show If Not Sprayed", false),
            BooleanSetting("Spray Expiration Notice", true),
            BooleanSetting("New Spray Notice", false),
        )
    }
}

/** SkyHanni's Bonus Chance Display (LGPL-2.1, behavior ported): your Bonus Pest Chance from the Stats widget, struck through when inactive. */
class BonusChanceDisplayModule private constructor(private val format: ChoiceSetting) : Module(
    "Bonus Chance Display",
    "Displays your bonus pest chance and if it is enabled or not.",
    Category.FARMING,
    false,
    format,
) {
    private val diagnostics = moduleDiagnostics(Category.FARMING, 4, 100L, 100)
    private var text: String? = null
    private var ticks = 0

    val hud = TextLinesPanel(
        "bonus_pest_chance", "Bonus Pest Chance", this, { HypixelModApi.onGarden() }, { text?.let { listOf(HudLine(it, WHITE)) } ?: emptyList() },
        listOf(HudLine("§2 Bonus Pest Chance §f42%", WHITE)),
        setOf(Island.GARDEN),
    )

    override fun onEnable() = diagnostics.enable("format=${format.value()}")
    override fun onDisable() = diagnostics.disable()
    override fun onWorldChanged() { text = null }

    fun tick() {
        if (!isEnabled() || !HypixelModApi.onGarden() || ++ticks % 20 != 0) return
        diagnostics.advance()
        for (raw in geiler.addons.client.farming.PestWidgetReader.currentTabList()) {
            val next = PestApi.bonusChanceText(raw, format.value() == "Compact") ?: continue
            if (next != text) diagnostics.event("BONUS text=${ChatText.stripForMatch(next)}")
            text = next
            return
        }
    }

    companion object {
        private const val WHITE = 0xFFFFFFFF.toInt()

        @JvmField
        val INSTANCE = BonusChanceDisplayModule(ChoiceSetting("Display Format", "Full", "Compact", "Full"))
    }
}

/**
 * SkyHanni's Pest Trap features (LGPL-2.1, behavior ported): warnings for full traps, traps without bait and unplaced
 * traps from the trap widgets, and a key that releases all in a trap menu.
 */
class PestTrapModule private constructor(private val s: Settings) : Module(
    "Pest Trap",
    "Warnings for full, unbaited and unplaced pest traps.",
    Category.FARMING,
    false,
    s.releaseKey.setting, s.warnFull, s.warnNoBait, s.warnUnplaced, s.warningType, s.sound, s.interval,
) {
    private class Settings {
        val releaseKey = KeyMappingMirror(RELEASE_KEY, "Release All Hotkey")
        val warnFull = BooleanSetting("Warn Trap Full", "Trap Full", false)
        val warnNoBait = BooleanSetting("Warn No Bait", "No Bait", false)
        val warnUnplaced = BooleanSetting("Warn Unplaced Traps", "Unplaced Traps", false)
        val warningType = ChoiceSetting("Warning Message", "Title", "Chat", "Title", "Both")
        val sound = TextSetting("Warning Sound", "block.note_block.pling", 64)
        val interval = NumberSetting("Warning Interval", 10f, 300f, 30f, true)
    }

    private val diagnostics = moduleDiagnostics(Category.FARMING, 8, 100L, 200)
    private var traps: PestApi.Traps? = null
    private var max = 3
    private var enteredAt = 0L
    private var wasInGarden = false
    private var nextWarning = 0L
    private var ticks = 0
    private var keyWasDown = false

    init {
        group(
            SettingGroup(null, s.releaseKey.setting),
            SettingGroup.folded("Warnings", s.warnFull, s.warnNoBait, s.warnUnplaced, s.warningType, s.sound, s.interval),
        )
    }

    override fun settingTooltip(setting: Setting): String? = when (setting) {
        s.warningType -> "How the warning message should display."
        s.sound -> "The sound that plays for a warning. Clear to disable sound."
        s.interval -> "Reminder interval for messages in seconds."
        else -> null
    }

    override fun onEnable() = diagnostics.enable("full=${s.warnFull.value()} noBait=${s.warnNoBait.value()} unplaced=${s.warnUnplaced.value()}")
    override fun onDisable() = diagnostics.disable()

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val mc = Minecraft.getInstance()
        val now = System.currentTimeMillis()
        val inGarden = HypixelModApi.onGarden()
        if (inGarden && !wasInGarden) enteredAt = now
        wasInGarden = inGarden
        releaseKey(mc)
        if (!inGarden || ++ticks % 20 != 0) return
        val rows = geiler.addons.client.farming.PestWidgetReader.currentTabList()
        // Hypixel sends partial widgets right after joining; SkyHanni waits 5 seconds too.
        if (now - enteredAt >= 5_000L) {
            val read = PestApi.readTraps(rows, max)
            max = read.max
            if (read != traps) diagnostics.event("TRAPS placed=${read.placed} max=${read.max} full=${read.full} noBait=${read.noBait}")
            traps = read
        }
        val t = traps ?: return
        val warnings = PestApi.trapWarnings(t, s.warnFull.value(), s.warnNoBait.value(), s.warnUnplaced.value())
        if (warnings.isEmpty() || now < nextWarning) return
        s.sound.value().trim().takeIf { it.isNotEmpty() }?.let { ModuleSounds.play(it, 1f, 1f) }
        val type = s.warningType.value()
        if (type != "Chat") TitleAlertStack.show(Component.literal(warnings.first()), null, 60)
        if (type != "Title") warnings.forEach { PlayerAlerts.chat(it) }
        nextWarning = now + maxOf(10, s.interval.intValue()) * 1000L
        diagnostics.event("WARN ${warnings.size}")
    }

    private fun releaseKey(mc: Minecraft) {
        val key = net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper.getBoundKeyOf(RELEASE_KEY)
        val handle = mc.window.handle()
        val down = key != InputConstants.UNKNOWN && if (key.type == InputConstants.Type.MOUSE) {
            org.lwjgl.glfw.GLFW.glfwGetMouseButton(handle, key.value) == org.lwjgl.glfw.GLFW.GLFW_PRESS
        } else {
            org.lwjgl.glfw.GLFW.glfwGetKey(handle, key.value) == org.lwjgl.glfw.GLFW.GLFW_PRESS
        }
        val screen = mc.gui.screen() as? net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<*>
        if (down && !keyWasDown && screen != null && screen.title.string.trim() in TRAP_MENUS) {
            geiler.addons.client.gui.ContainerSkins.clickSlot(screen, 16)
            diagnostics.event("RELEASE_ALL")
        }
        keyWasDown = down
    }

    companion object {
        private val TRAP_MENUS = setOf("Pest Trap", "Mouse Trap", "Vermin Trap")
        private val RELEASE_KEY: KeyMapping = ClientKeyMappingRegistrar.register(
            KeyMapping("key.geileraddons.pest_trap_release_all", InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.value, KeyMapping.Category.GAMEPLAY),
        )

        @JvmField
        val INSTANCE = PestTrapModule(Settings())
    }
}

/** SkyHanni's Stereo Harmony display (LGPL-2.1, behavior ported): the vinyl playing and the pest (and its crop) it boosts. */
class StereoHarmonyModule private constructor(
    private val alwaysShow: BooleanSetting,
    private val showCrop: BooleanSetting,
    private val hideWhenNone: BooleanSetting,
) : Module(
    "Stereo Harmony",
    "Show a display of what pest is being boosted by your vinyl.",
    Category.FARMING,
    false,
    alwaysShow, showCrop, hideWhenNone,
) {
    private val diagnostics = moduleDiagnostics(Category.FARMING, 4, 100L, 100)
    private var ticks = 0

    val hud = TextLinesPanel(
        "stereo_harmony", "Stereo Harmony Display", this, ::wanted, ::lines,
        listOf(HudLine("§ePlaying: §aWings of Harmony", WHITE), HudLine("§ePest: §cMoth", WHITE)),
        setOf(Island.GARDEN),
    )

    override fun settingTooltip(setting: Setting): String? = when (setting) {
        alwaysShow -> "Show the display even while not farming."
        showCrop -> "Show the crop dropped by the pests being boosted (as text for now)."
        hideWhenNone -> "Hide when no vinyl selected."
        else -> null
    }

    override fun onEnable() = diagnostics.enable("vinyl=${geiler.addons.client.farming.GardenProfileStore.current().activeVinyl}")
    override fun onDisable() = diagnostics.disable()

    private fun vinyl() = geiler.addons.client.farming.GardenProfileStore.current().activeVinyl

    private fun wanted(): Boolean {
        if (!HypixelModApi.onGarden()) return false
        val held = SkyblockItems.skyBlockId(Minecraft.getInstance().player?.mainHandItem ?: return false)
        if (!alwaysShow.value() && !HeldTools.isFarmingTool(held)) return false
        return !(vinyl() == null && hideWhenNone.value())
    }

    private fun lines(): List<HudLine> {
        val vinyl = vinyl() ?: return listOf(HudLine("§ePlaying: §7Nothing", WHITE))
        val (pest, crop) = PestApi.VINYLS[vinyl] ?: return emptyList()
        // shortcut: the crop is named, not drawn, until HUD rows can carry an item icon; draw the icon then.
        val cropText = if (showCrop.value()) " §7($crop)" else ""
        return listOf(HudLine("§ePlaying: §a$vinyl", WHITE), HudLine("§ePest: §c$pest$cropText", WHITE))
    }

    fun tick() {
        if (!isEnabled() || ++ticks % 10 != 0 || !SkyblockItems.inSkyblock()) return
        diagnostics.advance()
        val mc = Minecraft.getInstance()
        val screen = mc.gui.screen() as? net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<*>
        val lore = when {
            screen != null && screen.title.string.trim() == "Stereo Harmony" ->
                screen.menu.slots.getOrNull(4)?.item?.takeIf { !it.isEmpty }?.let { SkyblockItems.loreLines(it) }
            heldPestTool() == "VACUUM" -> SkyblockItems.loreLines(mc.player!!.mainHandItem)
            else -> null
        } ?: return
        val playing = PestApi.playingVinyl(lore) ?: return
        val next = playing.ifEmpty { null }
        val garden = geiler.addons.client.farming.GardenProfileStore.current()
        if (garden.activeVinyl != next) {
            garden.activeVinyl = next
            geiler.addons.client.farming.GardenProfileStore.save()
            diagnostics.event("VINYL $next")
        }
    }

    companion object {
        private const val WHITE = 0xFFFFFFFF.toInt()

        @JvmField
        val INSTANCE = StereoHarmonyModule(
            BooleanSetting("Always Show", false),
            BooleanSetting("Show Crop Icon", true),
            BooleanSetting("Hide when None", true),
        )
    }
}

/** SkyHanni's Mantid Kill Display (LGPL-2.1, behavior ported): the Mantid reforge's pest-kill bonus and when the next kills expire. */
class MantidKillDisplayModule private constructor(private val s: Settings) : Module(
    "Mantid Kill Display",
    "Show the Mantid reforge bonus from pest kills and when it expires.",
    Category.FARMING,
    false,
    s.always, s.armor, s.mantid, s.tool, s.vacuum, s.group,
) {
    private class Settings {
        val always = BooleanSetting("Show Always", "Always on Garden", false)
        val armor = BooleanSetting("Show With Farming Armor", "Wearing farming Armor", false)
        val mantid = BooleanSetting("Show With Mantid", "Using Mantid Reforge", true)
        val tool = BooleanSetting("Show With Farming Tool", "Holding farming tool", false)
        val vacuum = BooleanSetting("Show With Vacuum", "Holding vacuum", false)
        val group = NumberSetting("Group Similar Expiry", 0f, 120f, 30f, true)
    }

    private val diagnostics = moduleDiagnostics(Category.FARMING, 4, 100L, 100)
    private val expiries = ArrayDeque<Long>()
    private var lastLevel: Any? = null

    val hud = TextLinesPanel(
        "mantid_kill_display", "Mantid Kill Display", this, ::wanted, ::lines,
        listOf(HudLine("§2Mantid Bonus: §c7§7/§a20", WHITE), HudLine("§e3 Pests Expire: §b4m 12s", WHITE)),
        setOf(Island.GARDEN),
    )

    init {
        group(SettingGroup.folded("When to Show", s.always, s.armor, s.mantid, s.tool, s.vacuum), SettingGroup(null, s.group))
    }

    override fun settingTooltip(setting: Setting): String? =
        if (setting == s.group) "Group pests that expire within this many seconds together." else null

    override fun onEnable() = diagnostics.enable("group=${s.group.intValue()}")
    override fun onDisable() = diagnostics.disable()

    private fun armor(): List<ItemStack> {
        val p = Minecraft.getInstance().player ?: return emptyList()
        return listOf(
            net.minecraft.world.entity.EquipmentSlot.HEAD, net.minecraft.world.entity.EquipmentSlot.CHEST,
            net.minecraft.world.entity.EquipmentSlot.LEGS, net.minecraft.world.entity.EquipmentSlot.FEET,
        ).map { p.getItemBySlot(it) }
    }

    private fun wearsMantid() = armor().any { SkyblockItems.readTag(it)?.getStringOr("modifier", "") == "mantid" }

    private fun wanted(): Boolean {
        if (!HypixelModApi.onGarden()) return false
        val held = SkyblockItems.skyBlockId(Minecraft.getInstance().player?.mainHandItem ?: return false)
        return s.always.value() ||
            (s.armor.value() && armor().any { a -> FARMING_ARMOR.any { SkyblockItems.skyBlockId(a).startsWith(it) } }) ||
            (s.mantid.value() && wearsMantid()) ||
            (s.tool.value() && HeldTools.isFarmingTool(held)) ||
            (s.vacuum.value() && heldPestTool() == "VACUUM")
    }

    private fun lines(): List<HudLine> {
        val now = System.currentTimeMillis()
        while (expiries.isNotEmpty() && expiries.first() <= now) expiries.removeFirst()
        val bonus = minOf(expiries.size, MAX_BONUS)
        val out = mutableListOf(HudLine("§2Mantid Bonus: ${if (bonus < MAX_BONUS) "§c" else "§a"}$bonus§7/§a$MAX_BONUS", WHITE))
        if (bonus > 0) {
            val count = PestApi.mantidGroup(expiries.toList(), s.group.intValue())
            val text = if (count == 1) "1 Pest Expires" else "$count Pests Expire"
            out += HudLine("§e$text: §b${geiler.addons.client.farming.ComposterRules.format((expiries.first() - now) / 1000)}", WHITE)
        }
        return out
    }

    fun onChatMessage(plain: String) {
        if (!isEnabled() || !PestSpawnChatParser.isPestKill(plain) || !wearsMantid()) return
        expiries.addLast(System.currentTimeMillis() + 600_000L)
        while (expiries.size > MAX_BONUS) expiries.removeFirst()
        diagnostics.event("KILL bonus=${expiries.size}")
    }

    fun tick() {
        if (!isEnabled()) return
        val level = Minecraft.getInstance().level
        if (level !== lastLevel) {
            lastLevel = level
            expiries.clear()
        }
    }

    companion object {
        private const val MAX_BONUS = 20
        private const val WHITE = 0xFFFFFFFF.toInt()
        private val FARMING_ARMOR = listOf("FERMENTO_", "SQUASH_", "CROPIE_", "MELON_", "FARM_", "RANCHERS_BOOTS", "HELIANTHUS_")

        @JvmField
        val INSTANCE = MantidKillDisplayModule(Settings())
    }
}
