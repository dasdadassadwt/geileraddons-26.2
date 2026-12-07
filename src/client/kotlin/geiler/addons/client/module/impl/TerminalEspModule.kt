package geiler.addons.client.module.impl

import geiler.addons.client.dungeon.DungeonContextTracker
import geiler.addons.client.dungeon.f7.TerminalEspRules
import geiler.addons.client.dungeon.f7.TerminalMarkerBoard
import geiler.addons.client.dungeon.helpers.DungeonTerminalSectionTracker
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.render.WorldRenderBuffer
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.Vec3

/**
 * Outlines the clickable hitbox of every inactive F7 Phase 3 terminal (NoammAddons' Terminal ESP, CC0) and writes
 * "Terminal" over the ones Hypixel's own tag cannot reach (the idea of Odin's Inactive Waypoints text).
 */
class TerminalEspModule private constructor() : Module(
    "Terminal ESP",
    "Highlights the hitboxes of the terminals in F7 and M7.",
    Category.F7,
    false,
    *spec.settings.toTypedArray(),
) {
    private val style = spec.choice("style")
    private val phase = spec.toggle("phase")
    private val fillColor = spec.color("fillColor")
    private val outlineColor = spec.color("outlineColor")
    private val lineWidth = spec.slider("lineWidth")
    private val flashOnHit = spec.toggle("flashOnHit")
    private val flashColor = spec.color("flashColor")
    private val showAll = spec.toggle("showAll")
    private val farFillColor = spec.color("farFillColor")
    private val farOutlineColor = spec.color("farOutlineColor")
    private val showText = spec.toggle("showText")
    private val textColor = spec.color("textColor")
    private val textScale = spec.slider("textScale")

    private class Tracked(val section: Int, val anchor: Int, var lastHitMillis: Long = 0L)

    private val terminals = HashMap<Int, Tracked>()
    private val board = TerminalMarkerBoard()
    private val sections = DungeonTerminalSectionTracker()
    private val otherNames = HashSet<String>()
    private var labels = 0
    private var phaseThree = false
    private var lastLevel: Any? = null
    private var section = -1
    private var drawn = 0
    private var sweepTick = 0
    private val diagnostics = moduleDiagnostics(Category.F7, 8, 100L, 300)

    init {
        group(*spec.groups.toTypedArray())
    }

    override fun onEnable() {
        resetRuntimeState()
        diagnostics.enable("style=${style.value()} phase=${phase.value()} flash=${flashOnHit.value()} showAll=${showAll.value()} text=${showText.value()}")
    }

    override fun onDisable() {
        resetRuntimeState()
        lastLevel = null
        otherNames.clear()
        diagnostics.event("DISABLE")
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        resetRuntimeState()
        lastLevel = null
        otherNames.clear()
    }

    private fun resetRuntimeState() {
        terminals.clear()
        board.reset()
        sections.reset()
        phaseThree = false
        sweepTick = 0
    }

    private fun active(): Boolean = DungeonContextTracker.inDungeon() && DungeonContextTracker.currentFloor()?.number() == 7

    fun tick() {
        if (!isEnabled()) return
        val client = Minecraft.getInstance()
        val player = client.player
        val level = client.level
        if (player == null || level == null || !active()) {
            resetRuntimeState()
            return
        }
        diagnostics.advance()
        if (lastLevel !== level) {
            lastLevel = level
            resetRuntimeState()
        }
        if (!isBossSweepPhase(true, true, DungeonContextTracker.isMobEspPhase())) {
            if (terminals.isNotEmpty()) {
                terminals.clear()
                board.markers.forEach { it.loaded = false }
            }
            sweepTick = 0
            section = -1
            diagnostics.status {
                "enabled=true phase=clear loaded=0 remaining=${remaining()} phase3=$phaseThree " +
                    "drawn=$drawn labels=$labels style=${style.value()} showAll=${showAll.value()} suppressedEvents=$it"
            }
            return
        }
        section = TerminalEspRules.playerSection(player.x, player.y, player.z)
        val now = System.currentTimeMillis()
        val iterator = terminals.entries.iterator()
        while (iterator.hasNext()) {
            val (id, tracked) = iterator.next()
            val entity = level.getEntity(id)
            val stand = entity as? ArmorStand
            val customName = stand?.customName?.string
            when (classifyLatchedStand(entity != null, entity?.isRemoved == true, stand != null, customName, phaseThree)) {
                LatchedStandAction.KEEP_ACTIVE -> {
                    if (board.standInactive(tracked.anchor, now)) {
                        diagnostics.event("TERMINAL_RESTORED section=${board.markers[tracked.anchor].section + 1} remaining=${remaining()}")
                    }
                }
                LatchedStandAction.RETIRE_ACTIVE -> {
                    if (customName != null && otherNames.size < MAX_OTHER_NAMES && otherNames.add(customName)) {
                        diagnostics.event("ANCHOR_STAND name=${customName.take(40)}")
                    }
                    iterator.remove()
                    retireByStand(tracked.anchor, now, "active")
                }
                LatchedStandAction.RETIRE_RENAMED -> {
                    if (customName != null && otherNames.size < MAX_OTHER_NAMES && otherNames.add(customName)) {
                        diagnostics.event("ANCHOR_STAND name=${customName.take(40)}")
                    }
                    iterator.remove()
                    retireByStand(tracked.anchor, now, "renamed")
                }
                LatchedStandAction.DROP_UNLOADED -> iterator.remove()
            }
        }
        val runSweep = shouldRunDiscoverySweep(true, sweepTick)
        sweepTick++
        if (runSweep) {
            for (entity in level.entitiesForRendering()) {
                val stand = entity as? ArmorStand ?: continue
                if (terminals.containsKey(stand.id)) continue
                val name = stand.customName?.string ?: continue
                val anchor = board.anchorAt(stand.x, stand.y, stand.z)
                if (anchor < 0) continue
                if (name != INACTIVE) {
                    // Evidence for the exact name Hypixel gives a finished terminal; bounded.
                    if (otherNames.size < MAX_OTHER_NAMES && otherNames.add(name)) diagnostics.event("ANCHOR_STAND name=${name.take(40)}")
                    if (name == ACTIVE && phaseThree) retireByStand(anchor, now, "active")
                    continue
                }
                if (board.standInactive(anchor, now)) diagnostics.event("TERMINAL_RESTORED section=${board.markers[anchor].section + 1} remaining=${remaining()}")
                if (terminals.size < MAX_TRACKED_TERMINALS &&
                    terminals.putIfAbsent(stand.id, Tracked(board.markers[anchor].section, anchor)) == null
                ) {
                    diagnostics.event("TERMINAL_FOUND section=${board.markers[anchor].section + 1} total=${terminals.size}")
                    phaseThree = true
                }
            }
        }
        board.markers.forEach { it.loaded = false }
        terminals.values.forEach { board.markers[it.anchor].loaded = true }
        diagnostics.status {
            "enabled=true section=${section + 1} loaded=${terminals.size} remaining=${remaining()} phase3=$phaseThree " +
                "drawn=$drawn labels=$labels style=${style.value()} showAll=${showAll.value()} suppressedEvents=$it"
        }
    }

    private fun remaining() = board.markers.count { !it.done }

    private fun retireByStand(anchor: Int, now: Long, source: String) {
        if (board.standRetired(anchor, now)) {
            diagnostics.event("TERMINAL_DONE source=$source section=${board.markers[anchor].section + 1} remaining=${remaining()}")
        }
    }

    /** Whole sections that chat and the gate show as finished retire any marker left over. */
    private fun observeSections(plain: String) {
        sections.observeChat(plain, System.nanoTime(), 0L, 0L)
        for (reading in sections.drainNewlyFinished()) {
            val index = (reading.id?.removePrefix("S")?.toIntOrNull() ?: continue) - 1
            val left = board.retireSection(index)
            diagnostics.event("SECTION_DONE section=${index + 1} retired=$left remaining=${remaining()}")
        }
    }

    /** Boss-room chat: Goldor starts Phase 3, the Core line ends it, a terminal line retires the nearest marker. */
    fun onChatMessage(plain: String) {
        if (!isEnabled() || !active()) return
        when {
            GOLDOR.matches(plain) -> {
                board.reset()
                terminals.clear()
                sections.reset()
                sections.begin(System.nanoTime(), 0L, 0L)
                phaseThree = true
                sweepTick = 0
                diagnostics.event("PHASE3_START markers=${board.markers.size}")
            }
            CORE.matches(plain) -> {
                phaseThree = false
                diagnostics.event("PHASE3_END remaining=${remaining()}")
            }
            else -> {
                observeSections(plain)
                val name = TerminalMarkerBoard.terminalPlayer(plain) ?: return
                val client = Minecraft.getInstance()
                val who = client.level?.players()?.firstOrNull { it.name.string.equals(name, ignoreCase = true) }
                if (who == null) {
                    diagnostics.event("TERMINAL_DONE source=chat player=unloaded remaining=${remaining()}")
                    return
                }
                val index = board.markDoneNear(who.x, who.y, who.z, System.currentTimeMillis())
                diagnostics.event(
                    "TERMINAL_DONE source=chat section=${if (index < 0) 0 else board.markers[index].section + 1} " +
                        "marked=${index >= 0} remaining=${remaining()}",
                )
            }
        }
    }

    /** An interact or attack aimed at [entity]; flashes the matching terminal box. */
    fun onEntityClick(entity: Entity) {
        if (!isEnabled() || !flashOnHit.value()) return
        terminals[entity.id]?.lastHitMillis = System.currentTimeMillis()
    }

    fun render(context: LevelRenderContext) {
        drawn = 0
        if (!isEnabled() || !active() || (terminals.isEmpty() && !(showAll.value() && phaseThree))) return
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val camera = client.gameRenderer.mainCamera().position()
        val buffers = WorldRenderBuffer.current()
        val mode = style.value()
        val wantFill = mode == "FILLED" || mode == "FILLED_OUTLINE"
        val wantOutline = mode == "OUTLINE" || mode == "FILLED_OUTLINE"
        val now = System.currentTimeMillis()
        val everything = showAll.value()
        for (marker in board.markers) {
            if (marker.done || marker.loaded || !everything || !phaseThree) continue
            EspRenderer.renderBox(
                context.poseStack(), buffers, marker.x + 0.5 - STATIC_HALF - camera.x, marker.y - camera.y,
                marker.z + 0.5 - STATIC_HALF - camera.z, 2 * STATIC_HALF, STATIC_HEIGHT, 2 * STATIC_HALF,
                if (wantFill) farFillColor.argb() else 0, if (wantOutline) farOutlineColor.argb() else 0,
                lineWidth.value(), !phase.value(),
            )
            drawn++
        }
        for ((id, tracked) in terminals) {
            if (!everything && tracked.section != section) continue
            if (board.markers[tracked.anchor].done) continue
            val stand = level.getEntity(id) ?: continue
            val box = stand.boundingBox
            val flash = flashOnHit.value() && now - tracked.lastHitMillis < FLASH_MILLIS
            val fill = if (flash) withAlphaOf(flashColor.argb(), fillColor.argb()) else fillColor.argb()
            val outline = if (flash) withAlphaOf(flashColor.argb(), outlineColor.argb()) else outlineColor.argb()
            EspRenderer.renderBox(
                context.poseStack(), buffers, box.minX - camera.x, box.minY - camera.y, box.minZ - camera.z,
                box.xsize, box.ysize, box.zsize,
                if (wantFill) fill else 0, if (wantOutline) outline else 0, lineWidth.value(), !phase.value(),
            )
            drawn++
        }
        if (drawn > 0) GeilerAddonsRenderTypes.endBatches(buffers)
    }

    /** "Terminal" over every unfinished terminal Hypixel's own tag does not cover, through walls at any distance. */
    fun renderHud(graphics: GuiGraphicsExtractor) {
        labels = 0
        if (!isEnabled() || !showText.value() || !phaseThree || !active()) return
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val loaded = HashSet<Int>()
        terminals.values.forEach { loaded.add(it.anchor) }
        for ((index, marker) in board.markers.withIndex()) {
            if (marker.done || (!showAll.value() && marker.section != section)) continue
            val x = marker.x + 0.5
            val y = marker.y + LABEL_HEIGHT
            val z = marker.z + 0.5
            if (!TerminalEspRules.showLabel(index in loaded, player.distanceToSqr(x, y, z))) continue
            if (ProjectedLabelRenderer.drawFloatingText(
                    graphics, client.gameRenderer.mainCamera(), client.font, Vec3(x, y, z), "Terminal", textColor.argb(), textScale.value(),
                )
            ) labels++
        }
    }

    /** [rgbSource]'s colour with [alphaSource]'s alpha. */
    private fun withAlphaOf(rgbSource: Int, alphaSource: Int): Int = (rgbSource and 0xFFFFFF) or (alphaSource and (0xFF shl 24))

    enum class LatchedStandAction { KEEP_ACTIVE, RETIRE_ACTIVE, RETIRE_RENAMED, DROP_UNLOADED }

    companion object {
        const val DISCOVERY_SWEEP_INTERVAL_TICKS = 5
        private const val MAX_TRACKED_TERMINALS = 256
        private const val FLASH_MILLIS = 250L
        private const val INACTIVE = "Inactive Terminal"
        private const val ACTIVE = "Terminal Active"
        private const val MAX_OTHER_NAMES = 8
        private const val LABEL_HEIGHT = 2.0
        private const val STATIC_HALF = 0.3
        private const val STATIC_HEIGHT = 2.0
        private val GOLDOR = Regex("^\\[BOSS] Goldor: Who dares trespass into my domain\\?$")
        private val CORE = Regex("^The Core entrance is opening!$")
        private val spec = ModuleSettingsSpec.of("Terminal ESP")

        /** Gates terminal ArmorStand sweeps to F7/M7 boss phase (never Clear). */
        @JvmStatic
        fun isBossSweepPhase(inDungeon: Boolean, floorSeven: Boolean, mobEspPhase: Boolean): Boolean =
            inDungeon && floorSeven && !mobEspPhase

        /** Throttles full entitiesForRendering() discovery sweeps to every 5 ticks during boss phase. */
        @JvmStatic
        fun shouldRunDiscoverySweep(bossSweepPhase: Boolean, sweepTickCounter: Int): Boolean =
            bossSweepPhase && sweepTickCounter % DISCOVERY_SWEEP_INTERVAL_TICKS == 0

        /** Classifies one latched terminal stand in O(1) without scanning all rendering entities. */
        @JvmStatic
        fun classifyLatchedStand(
            entityPresent: Boolean,
            entityRemoved: Boolean,
            isArmorStand: Boolean,
            customName: String?,
            phaseThree: Boolean,
        ): LatchedStandAction = when {
            !entityPresent || entityRemoved -> LatchedStandAction.DROP_UNLOADED
            !isArmorStand -> LatchedStandAction.RETIRE_RENAMED
            customName == INACTIVE -> LatchedStandAction.KEEP_ACTIVE
            customName == ACTIVE && phaseThree -> LatchedStandAction.RETIRE_ACTIVE
            else -> LatchedStandAction.RETIRE_RENAMED
        }

        @JvmField
        val INSTANCE = TerminalEspModule()
    }
}
