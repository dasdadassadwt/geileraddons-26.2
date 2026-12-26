package geiler.addons.client.macros.module

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import geiler.addons.client.hud.HudElement
import geiler.addons.client.hud.HudFrameMemo
import geiler.addons.client.hud.TextLinesPanel
import geiler.addons.client.macros.config.MacroWorkspaceConfig
import geiler.addons.client.macros.killer.AreaKillerMacro
import geiler.addons.client.macros.tiki.TikiDecideLogic
import geiler.addons.client.macros.tiki.TikiLobbyHopperRules
import geiler.addons.client.macros.tiki.TikiMacro
import geiler.addons.client.macros.tiki.TikiPuzzleExecutor
import geiler.addons.client.macros.tiki.TikiRouteStore
import geiler.addons.client.macros.tiki.TikiSessionBreaks
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.RangeSetting
import geiler.addons.client.module.Setting
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.module.TextSetting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component
import java.util.Locale

/**
 * Tiki Macro module (Macros -> Hunting): settings, movable HUD stats card, persistent totals section,
 * and automatic bounded diagnostics for hunting Sneaky, Shrieky and Cheeky Tikis on Torrhus Canyon.
 */
class TikiMacroModule private constructor(private val c: Carrier) : Module(
    "Tiki Macro",
    "Hunts Sneaky, Shrieky and Cheeky Tikis on Torrhus Canyon along a recorded transit route (curved AOTV spam, Etherwarp and walk), solves 3-skull puzzles, runs the Huntaxe + Black Hole sequence, explores unloaded areas, avoids other players and hops empty lobbies.",
    Category.HUNTING_MACRO,
    false,
    *c.all(),
), HudElement {
    private val diagnostics = moduleDiagnostics(Category.HUNTING_MACRO)
    private var totalHunted: Long = 0L
    private var totalShards: Long = 0L
    private var totalRunMillis: Long = 0L
    private var lastCountedMs: Long = 0L
    private var lastChatEchoMs: Long = 0L
    private var statsUnsaved = false
    private var lastStatsSaveMs: Long = 0L

    init {
        group(
            SettingGroup("Route", c.routeName, c.paintArea, c.ungrabMouse, c.allowCameraModules),
            SettingGroup("Items", c.autoDetectItems, c.huntaxeSlot, c.blackHoleSlot, c.teleportSlot, c.emptySlot),
            SettingGroup("Travel", c.instantReach, c.etherReach, c.spamGap, c.curveAimTolerance, c.etherGapTicks, c.varyEtherPad),
            SettingGroup("Puzzle", c.rightClickMode, c.hypixelRule),
            SettingGroup("Combat", c.deployBlackHoleOnWake, c.maxDamageTwoTap, c.deployHpPercent, c.fastSwap, c.leftCps, c.cpsRandomness),
            SettingGroup(
                "Exploration & Contention",
                c.exploreUnloaded, c.respawnRecheckSec, c.playerAvoidRadius, c.playerContestCooldownSec, c.contentionHopCount, c.contentionWindowSec,
            ),
            SettingGroup("Lobby Hop", c.lobbyHopEnabled, c.hopMinTikis, c.hopIsland, c.hopCustomCommand, c.hopWait),
            SettingGroup("Breaks & Session", c.takeBreaks, c.breakEvery, c.breakLength, c.sessionLimit),
            SettingGroup("Display", c.showOverlay, c.simpleRouteGraph, c.showHud, c.showBackground, c.debugInChat),
        )

        TikiMacro.diagnostics = {
            diagnostics.event(it)
            echoToChat(it)
        }
        TikiMacro.onStopped = {
            if (isEnabled()) setEnabled(false)
        }
        TikiMacro.onTikiCaptured = { shards ->
            totalHunted++
            totalShards += shards
            statsUnsaved = true
        }
        TikiMacro.bindSettings(object : TikiMacro.Settings {
            override fun routeName(): String = c.routeName.value().trim().ifEmpty { TikiRouteStore.DEFAULT_ROUTE }
            override fun paintArea(): String = c.paintArea.value().trim()
            override fun ungrabMouse(): Boolean = c.ungrabMouse.rawValue()
            override fun allowCameraModules(): Boolean = c.allowCameraModules.rawValue()
            override fun autoDetectItems(): Boolean = c.autoDetectItems.rawValue()
            override fun huntaxeSlot(): Int = c.huntaxeSlot.value().toInt()
            override fun blackHoleSlot(): Int = c.blackHoleSlot.value().toInt()
            override fun teleportSlot(): Int = c.teleportSlot.value().toInt()
            override fun emptySlot(): Int = c.emptySlot.value().toInt()
            override fun instantReach(): Double = c.instantReach.value().toDouble()
            override fun etherReach(): Double = c.etherReach.value().toDouble()
            override fun spamGapMinMs(): Int = c.spamGap.low().toInt()
            override fun spamGapMaxMs(): Int = c.spamGap.high().toInt()
            override fun curveAimToleranceDeg(): Double = c.curveAimTolerance.value().toDouble()
            override fun etherGapTicks(): Int = c.etherGapTicks.value().toInt()
            override fun varyEtherPad(): Boolean = c.varyEtherPad.rawValue()
            override fun rightClickMode(): TikiPuzzleExecutor.RightClickMode =
                runCatching { TikiPuzzleExecutor.RightClickMode.valueOf(c.rightClickMode.value()) }
                    .getOrDefault(TikiPuzzleExecutor.RightClickMode.BLACK_HOLE)
            override fun hypixelRule(): Boolean = c.hypixelRule.rawValue()
            override fun deployBlackHoleOnWake(): Boolean = c.deployBlackHoleOnWake.rawValue()
            override fun maxDamageTwoTap(): Boolean = c.maxDamageTwoTap.rawValue()
            override fun deployHpPercent(): Double = c.deployHpPercent.value().toDouble()
            override fun fastSwapMinMs(): Int = c.fastSwap.low().toInt()
            override fun fastSwapMaxMs(): Int = c.fastSwap.high().toInt()
            override fun leftCpsMin(): Double = c.leftCps.low().toDouble()
            override fun leftCpsMax(): Double = c.leftCps.high().toDouble()
            override fun cpsRandomness(): Double = c.cpsRandomness.low().toDouble() +
                Math.random() * (c.cpsRandomness.high() - c.cpsRandomness.low())
            override fun exploreUnloaded(): Boolean = c.exploreUnloaded.rawValue()
            override fun respawnRecheckSec(): Int = c.respawnRecheckSec.value().toInt()
            override fun playerAvoidRadius(): Double = c.playerAvoidRadius.value().toDouble()
            override fun playerContestCooldownSec(): Int = c.playerContestCooldownSec.value().toInt()
            override fun contentionHopCount(): Int = c.contentionHopCount.value().toInt()
            override fun contentionWindowSec(): Int = c.contentionWindowSec.value().toInt()
            override fun lobbyHopEnabled(): Boolean = c.lobbyHopEnabled.rawValue()
            override fun hopMinTikis(): Int = c.hopMinTikis.value().toInt()
            override fun hopIslandChoice(): String = c.hopIsland.value()
            override fun hopCustomCommand(): String = c.hopCustomCommand.value()
            override fun hopWaitMinMs(): Int = c.hopWait.low().toInt()
            override fun hopWaitMaxMs(): Int = c.hopWait.high().toInt()
            override fun breaks(): TikiSessionBreaks.Plan = TikiSessionBreaks.Plan(
                c.takeBreaks.rawValue(),
                c.breakEvery.low().toDouble(), c.breakEvery.high().toDouble(),
                c.breakLength.low().toDouble(), c.breakLength.high().toDouble(),
            )
            override fun sessionLimitMinutes(): Int = c.sessionLimit.value().toInt()
            override fun showOverlay(): Boolean = c.showOverlay.rawValue()
            override fun showHud(): Boolean = c.showHud.rawValue()
            override fun simpleRouteGraph(): Boolean = c.simpleRouteGraph.rawValue()
        })

        MacroWorkspaceConfig.registerSection(StatsSection())
    }

    /** Debug in chat: decisions only, at most one line per 150 ms, always on the client thread. */
    private fun echoToChat(line: String) {
        if (!c.debugInChat.rawValue()) return
        val now = net.minecraft.util.Util.getMillis()
        if (!TikiDecideLogic.shouldEchoToChat(line, lastChatEchoMs, now)) return
        lastChatEchoMs = now
        val mc = Minecraft.getInstance()
        mc.execute { mc.player?.sendSystemMessage(Component.literal("§b[Tiki] §7$line")) }
    }

    fun routeName(): String = c.routeName.value().trim().ifEmpty { TikiRouteStore.DEFAULT_ROUTE }

    fun setRouteName(name: String) {
        c.routeName.setValue(name)
        MacroWorkspaceConfig.save()
    }

    fun ungrabMouse(): Boolean = c.ungrabMouse.rawValue()

    fun start() {
        if (isEnabled()) {
            if (!TikiMacro.isRunning()) {
                if (!TikiMacro.start()) setEnabled(false)
            }
        } else {
            setEnabled(true)
        }
    }

    override fun onEnable() {
        diagnostics.enable(
            "route='${routeName()}' paintArea='${c.paintArea.value()}' rcMode=${c.rightClickMode.value()} " +
                "bhOnWake=${c.deployBlackHoleOnWake.rawValue()} maxDmg=${c.maxDamageTwoTap.rawValue()} hop=${c.lobbyHopEnabled.rawValue()}(min=${c.hopMinTikis.value().toInt()} island=${c.hopIsland.value()})",
        )
        lastCountedMs = net.minecraft.util.Util.getMillis()
        if (Minecraft.getInstance().player == null) return
        if (!TikiMacro.start()) {
            setEnabled(false)
        }
    }

    override fun onDisable() {
        TikiMacro.stop("by user")
        saveStats()
        diagnostics.disable()
    }

    private fun saveStats() {
        if (!statsUnsaved) return
        statsUnsaved = false
        lastStatsSaveMs = net.minecraft.util.Util.getMillis()
        MacroWorkspaceConfig.save()
    }

    override fun isActive(): Boolean = TikiMacro.isRunning()

    override fun settingTooltip(setting: Setting): String? = TOOLTIPS[setting.name()]

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        if (!TikiMacro.isRunning()) {
            setEnabled(false)
            return
        }
        val now = net.minecraft.util.Util.getMillis()
        if (lastCountedMs > 0L && now > lastCountedMs) {
            totalRunMillis += (now - lastCountedMs).coerceAtMost(2_000L)
        }
        lastCountedMs = now
        // The whole workspace file is written, so not for every catch.
        if (now - lastStatsSaveMs >= 60_000L) saveStats()
        diagnostics.status { suppressed ->
            "running=true state='${TikiMacro.hudLine() ?: "idle"}' lobby='${TikiMacro.lobbySummary()}' " +
                "hunted=${TikiMacro.sessionHunted()} shards=${TikiMacro.sessionShards()} hops=${TikiMacro.sessionLobbyHops()} suppressed=$suppressed"
        }
    }

    // ------------------------------------------------------------------ Movable HUD stats card

    private val frameLines = HudFrameMemo { buildLines() }

    private fun lines(): Array<String> = frameLines.get()

    private fun buildLines(): Array<String> {
        val millis = TikiMacro.sessionMillis()
        val hunted = TikiMacro.sessionHunted()
        val rate = if (millis < 30_000L) "-" else String.format(Locale.ROOT, "%.0f", hunted * 3_600_000.0 / millis)
        val out = ArrayList<String>(8)
        out.add("Tiki Macro")
        out.add(TikiMacro.hudLine() ?: "Stopped")
        out.add("Lobby: ${TikiMacro.lobbySummary()}")
        out.add("Session: ${AreaKillerMacro.clock(millis)} | Hunted: $hunted ($rate/h)")
        out.add("Shards: ${TikiMacro.sessionShards()} | Hops: ${TikiMacro.sessionLobbyHops()}")
        out.add("Total: ${String.format(Locale.ROOT, "%,d", totalHunted)} Tikis (${AreaKillerMacro.clock(totalRunMillis)})")
        val warn = TikiMacro.lastWarning()
        if (warn.isNotEmpty()) out.add("Warn: $warn")
        return out.toTypedArray()
    }

    private fun sampleLines(): Array<String> = arrayOf(
        "Tiki Macro",
        "Hunt: AOTV Curve (2/3)",
        "Lobby: 8 live / 4 unseen (84%)",
        "Session: 00:14:22 | Hunted: 34 (142/h)",
        "Shards: 68 | Hops: 2",
        "Total: 1,240 Tikis (08:32:10)",
    )

    override fun id(): String = "tiki_macro_stats"

    override fun displayName(): String = "Tiki Macro Stats"

    private fun width(font: Font, lines: Array<String>): Int {
        var width = 120
        for (line in lines) width = Math.max(width, font.width(line))
        return width + 10
    }

    private fun height(font: Font, lines: Array<String>): Int = lines.size * (font.lineHeight + 1) + 8

    override fun width(font: Font?): Int = width(font!!, lines())

    override fun height(font: Font?): Int = height(font!!, lines())

    override fun previewWidth(font: Font?): Int = width(font!!, if (visible()) lines() else sampleLines())

    override fun previewHeight(font: Font?): Int = height(font!!, if (visible()) lines() else sampleLines())

    override fun visible(): Boolean =
        TikiMacro.isRunning() && c.showHud.rawValue() &&
            Minecraft.getInstance().player != null && Minecraft.getInstance().gui.screen() == null

    override fun previewMode(): String = if (visible()) "live" else "sample"

    override fun render(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) = renderLines(graphics, font, x, y, lines())

    override fun renderPreview(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) =
        renderLines(graphics, font, x, y, if (visible()) lines() else sampleLines())

    private fun renderLines(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int, lines: Array<String>) =
        TextLinesPanel.drawHeaderLines(graphics, font, x, y, lines, c.showBackground.rawValue(), width(font, lines), height(font, lines))

    // ------------------------------------------------------------------ Persistent stats section

    private inner class StatsSection : MacroWorkspaceConfig.Section {
        override fun name(): String = "tikiStats"

        override fun save(): JsonElement {
            val obj = JsonObject()
            obj.addProperty("totalHunted", totalHunted)
            obj.addProperty("totalShards", totalShards)
            obj.addProperty("totalRunMillis", totalRunMillis)
            return obj
        }

        override fun load(element: JsonElement?) {
            totalHunted = 0L
            totalShards = 0L
            totalRunMillis = 0L
            val obj = element?.takeIf { it.isJsonObject }?.asJsonObject ?: return
            totalHunted = longField(obj, "totalHunted")
            totalShards = longField(obj, "totalShards")
            totalRunMillis = longField(obj, "totalRunMillis")
        }

        private fun longField(obj: JsonObject, key: String): Long {
            val el = obj.get(key)
            return if (el != null && el.isJsonPrimitive && el.asJsonPrimitive.isNumber) el.asLong.coerceAtLeast(0L) else 0L
        }
    }

    // ------------------------------------------------------------------ Settings carrier

    private class Carrier {
        val routeName = TextSetting("Route name", TikiRouteStore.DEFAULT_ROUTE, 32)
        val paintArea = TextSetting("Painted area (optional)", "", 32)
        val ungrabMouse = BooleanSetting("Ungrab mouse while running", true)
        val allowCameraModules = BooleanSetting("Allow Freecam/Freelook", true)

        val autoDetectItems = BooleanSetting("Auto detect hotbar items", true)
        val huntaxeSlot = NumberSetting("Huntaxe slot", 1.0f, 9.0f, 1.0f, true)
        val blackHoleSlot = NumberSetting("Black Hole slot", 1.0f, 9.0f, 3.0f, true)
        val teleportSlot = NumberSetting("Teleport slot", 1.0f, 9.0f, 2.0f, true)
        val emptySlot = NumberSetting("Empty / safe slot", 1.0f, 9.0f, 9.0f, true)

        val instantReach = NumberSetting("Instant Transmission reach", 8.0f, 16.0f, 12.0f)
        val etherReach = NumberSetting("Etherwarp reach", 50.0f, 65.0f, 61.0f)
        val spamGap = RangeSetting("AOTV spam gap (ms)", "AOTV spam min (ms)", "AOTV spam max (ms)", 45.0f, 400.0f, 85.0f, 115.0f, true)
        val curveAimTolerance = NumberSetting("Curve aim cone (deg)", 4.0f, 30.0f, 8.0f, true)
        val etherGapTicks = NumberSetting("Etherwarp gap (ticks)", 0.0f, 30.0f, 1.0f, true)
        val varyEtherPad = BooleanSetting("Vary Etherwarp pads", true)

        val rightClickMode = ChoiceSetting(
            "Skull right-click mode",
            TikiPuzzleExecutor.RightClickMode.BLACK_HOLE.name,
            TikiPuzzleExecutor.RightClickMode.entries.associate { it.name to it.label },
            *TikiPuzzleExecutor.RightClickMode.entries.map { it.name }.toTypedArray(),
        )
        val hypixelRule = BooleanSetting("Wiki puzzle rule (override)", false)

        val deployBlackHoleOnWake = BooleanSetting("Deploy Black Hole on wake", true)
        val maxDamageTwoTap = BooleanSetting("Max Damage (2-tap)", true)
        val deployHpPercent = NumberSetting("Black Hole HP threshold (%)", 10.0f, 80.0f, 50.0f, true)
        val fastSwap = RangeSetting("Fast swap delay (ms)", "Fast swap min (ms)", "Fast swap max (ms)", 50.0f, 450.0f, 100.0f, 200.0f, true)
        val leftCps = RangeSetting("Huntaxe CPS", "Huntaxe CPS min", "Huntaxe CPS max", 4.0f, 18.0f, 8.0f, 12.0f)
        val cpsRandomness = RangeSetting("Click randomness", "Click randomness min", "Click randomness max", 0.0f, 100.0f, 35.0f, 60.0f)

        val exploreUnloaded = BooleanSetting("Explore unloaded Tikis", true)
        val respawnRecheckSec = NumberSetting("Respawn recheck (s)", 0.0f, 600.0f, 120.0f, true)
        val playerAvoidRadius = NumberSetting("Player avoid radius", 3.0f, 24.0f, 8.0f, true)
        val playerContestCooldownSec = NumberSetting("Contested spot cooldown (s)", 15.0f, 300.0f, 60.0f, true)
        val contentionHopCount = NumberSetting("Contention hops after", 1.0f, 10.0f, 3.0f, true)
        val contentionWindowSec = NumberSetting("Contention window (s)", 30.0f, 300.0f, 120.0f, true)

        val lobbyHopEnabled = BooleanSetting("Auto lobby hop", true)
        val hopMinTikis = NumberSetting("Hop at or below Tikis", 0.0f, 15.0f, 2.0f, true)
        val hopIsland = ChoiceSetting(
            "Intermediate island",
            TikiLobbyHopperRules.IslandOption.HUB.id,
            TikiLobbyHopperRules.IslandOption.entries.associate { it.id to it.label },
            *TikiLobbyHopperRules.IslandOption.entries.map { it.id }.toTypedArray(),
        )
        val hopCustomCommand = TextSetting("Custom warp command", "", 48)
        val hopWait = RangeSetting("Warp pause (ms)", "Warp pause min (ms)", "Warp pause max (ms)", 4000.0f, 10000.0f, 4000.0f, 4600.0f, true)

        val takeBreaks = BooleanSetting("Take breaks", false)
        val breakEvery = RangeSetting("Break every (min)", "Break every min (min)", "Break every max (min)", 5.0f, 180.0f, 25.0f, 45.0f, true)
        val breakLength = RangeSetting("Break length (min)", "Break length min (min)", "Break length max (min)", 1.0f, 30.0f, 2.0f, 6.0f, true)
        val sessionLimit = NumberSetting("Session limit (min, 0 = off)", 0.0f, 720.0f, 0.0f, true)

        val showOverlay = BooleanSetting("World route overlay", true)
        val showHud = BooleanSetting("Stats card", true)
        val showBackground = BooleanSetting("Card background", true)
        val simpleRouteGraph = BooleanSetting("Simple route graph", false)
        val debugInChat = BooleanSetting("Debug in chat", false)

        fun all(): Array<Setting> = arrayOf(
            routeName, paintArea, ungrabMouse, allowCameraModules,
            autoDetectItems, huntaxeSlot, blackHoleSlot, teleportSlot, emptySlot,
            instantReach, etherReach, spamGap, curveAimTolerance, etherGapTicks, varyEtherPad,
            rightClickMode, hypixelRule,
            deployBlackHoleOnWake, maxDamageTwoTap, deployHpPercent, fastSwap, leftCps, cpsRandomness,
            exploreUnloaded, respawnRecheckSec, playerAvoidRadius, playerContestCooldownSec, contentionHopCount, contentionWindowSec,
            lobbyHopEnabled, hopMinTikis, hopIsland, hopCustomCommand, hopWait,
            takeBreaks, breakEvery, breakLength, sessionLimit,
            showOverlay, simpleRouteGraph, showHud, showBackground, debugInChat,
        )
    }

    companion object {
        private val TOOLTIPS: Map<String, String> = mapOf(
            "Route name" to "Recorded Tiki transit graph name under config/geileraddons/tiki/routes/<name>.json. Record with /ga tiki record start.",
            "Allow Freecam/Freelook" to "Freecam and Freelook may be used while the macro runs: their W/A/S/D, jump and sneak keys no longer count as taking over manually. Attack, use and hotbar keys still do.",
            "Painted area (optional)" to "Optional painted area (/ga area paint <name> <radius> etherpad|forbidden|wall) for Etherwarp landing variation and keep-out boundaries.",
            "Auto detect hotbar items" to "Automatically detects Huntaxe, Pocket Black Hole, Aspect of the Void/End (with tuners), and an empty/safe hotbar slot.",
            "AOTV spam gap (ms)" to "Humanized interval between pipelined 8-10 CPS mid-air Instant Transmission clicks along a planned or recorded 3D curve.",
            "Curve aim cone (deg)" to "How closely the live camera sweep must align with the curve lookahead before firing the next mid-air AOTV click.",
            "World route overlay" to "Draws committed routes, pre-planned next Tiki paths while solving/fighting, and predicted-vs-actual teleport debug markers.",
            "Simple route graph" to "Draws every recorded route edge as one clean simplified line (single colour, no node boxes), culled beyond 96 blocks. Off keeps the detailed overlay.",
            "Debug in chat" to "Echoes the macro's decisions (hunt, explore, commit, recover, back-off, off-route) to chat, at most one line per 150 ms. Status and per-tick lines stay in the log only.",
            "Vary Etherwarp pads" to "When an Etherwarp landing lies on a painted etherpad region, pick a varied visible landing block on each pass.",
            "Skull right-click mode" to "Black Hole (recommended) solves both left and right clicks holding Pocket Black Hole with no sneaking, auto-deploying it on right-clicks; Huntaxe (Sneak) holds Shift; Huntaxe (Block Only) cancels only the Huntaxe menu; Empty Hand uses a safe slot.",
            "Deploy Black Hole on wake" to "Throws the Pocket Black Hole beside the Tiki the moment the final puzzle click is made, then swaps to Huntaxe to finish it.",
            "Max Damage (2-tap)" to "For max-damage Huntaxes (50% cap) when 'Deploy Black Hole on wake' is off: hits once, fast-swaps to floor Black Hole, swaps back and finishes on the 2nd hit.",
            "Explore unloaded Tikis" to "Separates hunting known live Tikis from exploring unloaded map zones; yields to Hunt mode as soon as chunks load a live Tiki.",
            "Hop at or below Tikis" to "Once the lobby has been explored and this many or fewer live Tikis remain, warp out and back with /warp torrhus.",
            "Warp pause (ms)" to "Pause between warping out and /warp torrhus. About one hop in eight waits 1.5 to 8 seconds longer.",
            "Take breaks" to "Stands still for a while now and then, only on the ground and between two Tikis. Off by default.",
            "Break every (min)" to "Hunting time between two breaks, drawn anew from this range each time.",
            "Break length (min)" to "How long one break lasts, drawn anew from this range each time.",
            "Session limit (min, 0 = off)" to "Stops the macro after this many minutes, once the Tiki it is on is finished.",
            "Intermediate island" to "Island warped to before returning via /warp torrhus (default /hub).",
        )

        @JvmField
        val INSTANCE = TikiMacroModule(Carrier())
    }
}
