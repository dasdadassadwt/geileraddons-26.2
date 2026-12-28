package geiler.addons.client.module.impl

import geiler.addons.client.diana.BurrowParticles
import geiler.addons.client.diana.DianaCore
import geiler.addons.client.diana.DianaRoute
import geiler.addons.client.hud.HudLine
import geiler.addons.client.hud.TextLinesPanel
import geiler.addons.client.location.Island
import geiler.addons.client.hud.TitleAlertStack
import geiler.addons.client.module.Category
import geiler.addons.client.module.ColorSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.waypoint.OrderedWaypointRules
import geiler.addons.client.waypoint.WaypointRenderer
import geiler.addons.client.waypoint.WaypointType
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent

/** Diana Burrows: waypoints on the Griffin burrows the Diana core finds from their particles. */
class DianaBurrowsModule private constructor(private val s: Settings) : Module(
    "Diana Burrows",
    "Marks Griffin burrows found from their particles while doing Diana.",
    Category.EVENTS,
    false,
    s.burrowDetection, s.startColor, s.mobColor, s.treasureColor, s.unknownColor, s.depthCheck,
    s.textScale, s.lineToNearest, s.lineWidth, s.clearOnWorldChange, s.spadeGuess, s.guessColor, s.rememberOldGuesses,
    s.arrowGuess, s.arrowColor, s.subGuesses, s.subGuessColor, s.subGuessText, s.arrowFailTitle, s.particleCheck,
    s.beams, s.chainSteps, s.chainEndColor, s.chainEndTitle, s.chainEndTitleDistance, s.chainPanel,
) {
    private val diagnostics = moduleDiagnostics(Category.EVENTS, 8, 100L, 300)
    private var targets: List<WaypointRenderer.Target> = emptyList()
    private var builtVersion = -1
    private var ticks = 0L
    private var seenArrowFailures = 0
    private var seenSpadesWithoutTrail = 0
    private var particleNoticeShown = false
    private var seenChainsFinished = 0

    init {
        group(*s.spec.groups.toTypedArray())
    }

    /** When each shown waypoint (packed block) was first seen; the route lets ones that waited long count more. */
    private val firstSeen = HashMap<Long, Long>()

    val hud = TextLinesPanel(
        "diana_chains", "Diana Chains", this, { s.chainPanel.value() }, ::panelLines,
        listOf(HudLine("§6Diana Chains", WHITE), HudLine("§eArrow §72/4 §f86m", WHITE), HudLine("§eTreasure §74/4 §f210m §d(end)", WHITE)),
        setOf(Island.HUB),
    )

    override fun onEnable() {
        builtVersion = -1
        diagnostics.enable("detection=${s.burrowDetection.value()}")
    }

    override fun onDisable() {
        targets = emptyList()
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        DianaCore.onWorldChanged()
        firstSeen.clear()
        if (s.clearOnWorldChange.value()) DianaCore.clear()
        targets = emptyList()
        builtVersion = -1
        super.onWorldChanged()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        DianaCore.rememberOldGuesses = s.rememberOldGuesses.value()
        if (DianaCore.arrowFailures != seenArrowFailures) {
            seenArrowFailures = DianaCore.arrowFailures
            diagnostics.event("ARROW_FAILED")
            if (s.arrowGuess.value() && s.arrowFailTitle.value()) TitleAlertStack.submit("diana", "Arrow Guess Failed!", 40, 0xFFFF5555.toInt())
        }
        if (DianaCore.chainsFinished != seenChainsFinished) {
            seenChainsFinished = DianaCore.chainsFinished
            chainEnded()
        }
        if (DianaCore.spadesWithoutTrail != seenSpadesWithoutTrail) {
            seenSpadesWithoutTrail = DianaCore.spadesWithoutTrail
            diagnostics.event("SPADE_NO_TRAIL")
            if (s.particleCheck.value() && !particleNoticeShown) {
                particleNoticeShown = true
                particleNotice()
            }
        }
        // The nearest burrow changes as the player moves, so the targets are rebuilt every 10 ticks as well.
        if (DianaCore.version != builtVersion || ++ticks % 10L == 0L) rebuild()
        diagnostics.status {
            "doingDiana=${DianaCore.doingDiana} burrows=${DianaCore.burrows.size()} guesses=${DianaCore.guesses.size} merged=${DianaCore.burrows.merged} " +
                "chainSteps=${DianaCore.chains.steps.size} flyScale=${DianaCore.travel.scale} suppressedEvents=$it"
        }
    }

    private fun rebuild() {
        val version = DianaCore.version
        if (version != builtVersion) diagnostics.event("BURROWS count=${DianaCore.burrows.size()} guesses=${DianaCore.guesses.size}")
        builtVersion = version
        val player = Minecraft.getInstance().player
        if (player == null || !DianaCore.inHub()) {
            targets = emptyList()
            return
        }
        val out = ArrayList<WaypointRenderer.Target>()
        if (s.burrowDetection.value()) for (b in DianaCore.burrows.burrows()) {
            val kind = b.kind
            val label = if (b.clickAgain) "Mob - click again" else kind?.label ?: BurrowParticles.Kind.FOOTPRINT.label
            out.add(target(b.x, b.y, b.z, label, colorOf(if (b.clickAgain) BurrowParticles.Kind.MOB else kind)))
        }
        if (s.spadeGuess.value()) for (g in DianaCore.guesses) out.add(target(g.x, g.y, g.z, "Guess", s.guessColor))
        if (s.arrowGuess.value()) for (e in DianaCore.arrowGuesses) {
            val b = e.blocks[0]
            out.add(target(b[0], b[1], b[2], "Arrow", s.arrowColor))
            if (s.subGuesses.value()) for (i in 1 until e.blocks.size) {
                val sub = e.blocks[i]
                out.add(target(sub[0], sub[1], sub[2], "Sub-Guess", s.subGuessColor, s.subGuessText.value()))
            }
        }
        val next = routeFirst(player.x, player.z, out)
        targets = out.mapIndexed { i, t -> if (i == next) t.next() else t }
    }

    /** The waypoint the route goes to next, for Diana Warp. */
    fun nextTarget(): WaypointRenderer.Target? = if (isEnabled()) targets.firstOrNull { it.role == OrderedWaypointRules.NEXT } else null

    /** Block centres (x, z) of every shown waypoint, for Diana Warp. */
    fun targetsXZ(): List<DoubleArray> = if (isEnabled()) targets.map { doubleArrayOf(it.bx + 0.5, it.bz + 0.5) } else emptyList()

    /** The waypoint the route goes to first; Start burrows are only a fallback. */
    private fun routeFirst(px: Double, pz: Double, out: List<WaypointRenderer.Target>): Int {
        if (out.isEmpty()) return -1
        val now = System.currentTimeMillis()
        val keys = out.map { BlockPos.asLong(it.bx, it.by, it.bz) }
        firstSeen.keys.retainAll(keys.toSet())
        for (k in keys) firstSeen.putIfAbsent(k, now)
        val stops = out.indices.filter { out[it].label != BurrowParticles.Kind.START.label }.ifEmpty { out.indices.toList() }
        val pick = DianaRoute.first(
            px, pz,
            Array(stops.size) { doubleArrayOf(out[stops[it]].bx + 0.5, out[stops[it]].bz + 0.5) },
            BooleanArray(stops.size) { out[stops[it]].let { t -> DianaCore.isChainEnd(t.bx, t.by, t.bz) } },
            DoubleArray(stops.size) { (now - (firstSeen[keys[stops[it]]] ?: now)) / 1000.0 },
            DianaWarpModule.INSTANCE.warpBlocks(stops.map { out[it] }),
        )
        return if (pick < 0) -1 else stops[pick]
    }

    /** The chain just ended: with no guess or burrow close by, the spade is next. */
    private fun chainEnded() {
        diagnostics.event("CHAIN_END")
        if (!s.chainEndTitle.value()) return
        val player = Minecraft.getInstance().player ?: return
        val limit = s.chainEndTitleDistance.value()
        if (targets.any { it.label != BurrowParticles.Kind.START.label && player.distanceToSqr(it.bx + 0.5, it.by + 1.0, it.bz + 0.5) < limit * limit }) return
        TitleAlertStack.submit("diana", "Use Spade!", 40, 0xFFFFAA00.toInt())
    }

    private fun panelLines(): List<HudLine> {
        val player = Minecraft.getInstance().player ?: return emptyList()
        val rows = targets.filter { it.label != BurrowParticles.Kind.START.label }
            .sortedBy { player.distanceToSqr(it.bx + 0.5, it.by + 1.0, it.bz + 0.5) }
        if (rows.isEmpty()) return emptyList()
        val out = ArrayList<HudLine>(rows.size + 1)
        out.add(HudLine("§6Diana Chains", WHITE))
        for (t in rows.take(PANEL_ROWS)) {
            val step = DianaCore.stepLabel(t.bx, t.by, t.bz)?.let { " §7$it" } ?: ""
            val end = if (DianaCore.isChainEnd(t.bx, t.by, t.bz)) " §d(end)" else ""
            val marker = if (t.role == OrderedWaypointRules.NEXT) "§a> " else ""
            val metres = kotlin.math.sqrt(player.distanceToSqr(t.bx + 0.5, t.by + 1.0, t.bz + 0.5)).toInt()
            out.add(HudLine("$marker§e${t.label}$step §f${metres}m$end", WHITE))
        }
        return out
    }

    private fun target(x: Int, y: Int, z: Int, label: String, color: ColorSetting, text: Boolean = true): WaypointRenderer.Target {
        val step = if (s.chainSteps.value() && label != BurrowParticles.Kind.START.label) DianaCore.stepLabel(x, y, z) else null
        val shown = if (step != null) "$label $step" else label
        val c = if (label != BurrowParticles.Kind.START.label && DianaCore.isChainEnd(x, y, z)) s.chainEndColor else color
        return WaypointRenderer.Target(
            x, y, z, shown, rgb(c), alpha(c), WaypointType.OUTLINED_WAYPOINT, !s.depthCheck.value(),
            OrderedWaypointRules.NONE, 0, text,
        )
    }

    /** Spade uses get no trail: usually particles are turned down. Shown once per session; the click raises them. */
    private fun particleNotice() {
        val chat = Minecraft.getInstance().gui?.hud?.getChat() ?: return
        chat.addClientSystemMessage(
            Component.literal("[Diana Burrows] Your spade shows no trail. ").append(
                Component.literal("Click to run /pq extreme.").withStyle { style ->
                    style.withUnderlined(true)
                        .withClickEvent(ClickEvent.RunCommand("/pq extreme"))
                        .withHoverEvent(HoverEvent.ShowText(Component.literal("/pq extreme")))
                },
            ),
        )
    }

    private fun WaypointRenderer.Target.next() = WaypointRenderer.Target(
        bx, by, bz, label, rgb, alpha, type, throughWalls, OrderedWaypointRules.NEXT, number, showText,
    )

    private fun colorOf(kind: BurrowParticles.Kind?): ColorSetting = when (kind) {
        BurrowParticles.Kind.START -> s.startColor
        BurrowParticles.Kind.MOB -> s.mobColor
        BurrowParticles.Kind.TREASURE -> s.treasureColor
        else -> s.unknownColor
    }

    fun render(context: LevelRenderContext) {
        if (!isEnabled() || targets.isEmpty() || DianaMobSharingModule.INSTANCE.focusing()) return
        val width = if (s.lineToNearest.value()) s.lineWidth.value().toFloat() else 0f
        val line = targets.firstOrNull { it.role == OrderedWaypointRules.NEXT }?.let { (0xFF shl 24) or it.rgb } ?: 0
        WaypointRenderer.draw(context, targets, MAX_DISTANCE, line, width, s.beams.value())
    }

    fun renderHud(graphics: GuiGraphicsExtractor) {
        if (!isEnabled() || targets.isEmpty() || DianaMobSharingModule.INSTANCE.focusing()) return
        WaypointRenderer.drawLabels(graphics, targets, MAX_DISTANCE, true, s.textScale.value().toFloat())
    }

    private class Settings {
        val spec = ModuleSettingsSpec.of("Diana Burrows")
        val burrowDetection = spec.toggle("burrowDetection")
        val startColor = spec.color("startColor")
        val mobColor = spec.color("mobColor")
        val treasureColor = spec.color("treasureColor")
        val unknownColor = spec.color("unknownColor")
        val depthCheck = spec.toggle("depthCheck")
        val textScale = spec.slider("textScale")
        val lineToNearest = spec.toggle("lineToNearest")
        val lineWidth = spec.slider("lineWidth")
        val clearOnWorldChange = spec.toggle("clearOnWorldChange")
        val spadeGuess = spec.toggle("spadeGuess")
        val guessColor = spec.color("guessColor")
        val rememberOldGuesses = spec.toggle("rememberOldGuesses")
        val arrowGuess = spec.toggle("arrowGuess")
        val arrowColor = spec.color("arrowColor")
        val subGuesses = spec.toggle("subGuesses")
        val subGuessColor = spec.color("subGuessColor")
        val subGuessText = spec.toggle("subGuessText")
        val arrowFailTitle = spec.toggle("arrowFailTitle")
        val particleCheck = spec.toggle("particleCheck")
        val beams = spec.toggle("beams")
        val chainSteps = spec.toggle("chainSteps")
        val chainEndColor = spec.color("chainEndColor")
        val chainEndTitle = spec.toggle("chainEndTitle")
        val chainEndTitleDistance = spec.slider("chainEndTitleDistance")
        val chainPanel = spec.toggle("chainPanel")
    }

    companion object {
        private const val MAX_DISTANCE = 600.0
        private const val PANEL_ROWS = 8
        private const val WHITE = 0xFFFFFFFF.toInt()

        private fun rgb(c: ColorSetting): Int = (c.red() shl 16) or (c.green() shl 8) or c.blue()
        private fun alpha(c: ColorSetting): Float = c.alpha() / 255f

        @JvmField
        val INSTANCE = DianaBurrowsModule(Settings())
    }
}
