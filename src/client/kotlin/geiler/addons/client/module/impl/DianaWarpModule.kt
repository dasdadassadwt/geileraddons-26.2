package geiler.addons.client.module.impl

import geiler.addons.client.chat.OutgoingChat
import geiler.addons.client.diana.DianaCore
import geiler.addons.client.diana.DianaWarps
import geiler.addons.client.hud.HudLine
import geiler.addons.client.hud.TextLinesPanel
import geiler.addons.client.hud.TitleAlertStack
import geiler.addons.client.location.Island
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.waypoint.WaypointRenderer
import net.minecraft.client.Minecraft
import kotlin.math.hypot

/** Diana Warp: the Hub warp that gets to the next burrow fastest, sent with a key and shown as a hint. */
class DianaWarpModule private constructor(private val s: Settings) : Module(
    "Diana Warp",
    "Suggests the Hub warp closest to the next Diana burrow and warps there with a key.",
    Category.DIANA,
    false,
    s.warpKey, s.hint, s.byTravelTime, s.dontWarpWithin,
    s.hub, s.castle, s.wizard, s.da, s.stonks, s.taylor, s.museum, s.crypt,
) {
    private val diagnostics = moduleDiagnostics(Category.DIANA, 8, 100L, 300)
    private var suggestion: DianaWarps.Warp? = null
    private var keyWasDown = false
    private var lastWarp: DianaWarps.Warp? = null
    private var lastWarpMs = 0L
    private var ticks = 0L

    init {
        group(*s.spec.groups.toTypedArray())
    }

    val hud = TextLinesPanel(
        "diana_warp", "Diana Warp", this, { s.hint.value() == "Panel" }, ::panelLines,
        listOf(HudLine("§bWarp: §fWizard", WHITE)),
        setOf(Island.HUB),
    )

    override fun onEnable() = diagnostics.enable("byTravelTime=${s.byTravelTime.value()}")

    override fun onDisable() {
        suggestion = null
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        suggestion = null
        super.onWorldChanged()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        if (++ticks % 5L == 0L) update()
        val key = AutoClickerModule.ClickKeys.key(s.warpKey.value())
        val down = key != null && Minecraft.getInstance().gui.screen() == null && AutoClickerModule.ClickKeys.held(key)
        if (down && !keyWasDown) warp()
        keyWasDown = down
        diagnostics.status { "suggestion=${suggestion?.command} flyScale=${DianaCore.travel.scale} suppressedEvents=$it" }
    }

    private fun update() {
        val player = Minecraft.getInstance().player
        val next = DianaBurrowsModule.INSTANCE.nextTarget()
        val old = suggestion
        suggestion = if (player == null || next == null || !DianaCore.doingDiana) null
        else DianaWarps.best(
            player.x, player.z, next.bx + 0.5, next.bz + 0.5, enabled(), s.dontWarpWithin.value().toDouble(),
            if (s.byTravelTime.value()) DianaCore.travel else null,
        )
        val now = suggestion
        if (now != null && now != old) {
            diagnostics.event("SUGGEST warp=${now.command}")
            when (s.hint.value()) {
                "Title" -> TitleAlertStack.submit("diana_warp", "Warp ${now.label}", 30, AQUA)
                "Subtitle" -> TitleAlertStack.submitSubtitle("diana_warp", "Warp ${now.label}", 30, AQUA)
            }
        }
    }

    private fun warp() {
        val w = suggestion ?: return
        val now = System.currentTimeMillis()
        if (now - lastWarpMs < WARP_COOLDOWN_MS) return
        lastWarp = w
        lastWarpMs = now
        diagnostics.event("WARP warp=${w.command}")
        OutgoingChat.send("/warp ${w.command}")
        suggestion = null
    }

    /** Game chat: a refused warp means it isn't unlocked yet, so it is turned off. */
    fun onChat(plain: String) {
        if (!isEnabled() || !plain.startsWith(NOT_UNLOCKED)) return
        val w = lastWarp ?: return
        if (System.currentTimeMillis() - lastWarpMs > REFUSAL_WINDOW_MS) return
        toggleOf(w.command)?.setValue(false)
        diagnostics.event("NOT_UNLOCKED warp=${w.command}")
        lastWarp = null
    }

    /** What reaching each target by the best enabled warp costs, in blocks flown (SBO: 100 plus 0.64 per block after landing). */
    fun warpBlocks(targets: List<WaypointRenderer.Target>): DoubleArray? {
        if (!isEnabled()) return null
        val warps = enabled()
        if (warps.isEmpty()) return null
        return DoubleArray(targets.size) { i ->
            val t = targets[i]
            warps.minOf { WARP_BLOCKS + (hypot(t.bx + 0.5 - it.x, t.bz + 0.5 - it.z) + it.extraBlocks) * WARP_LANDING }
        }
    }

    private fun enabled(): List<DianaWarps.Warp> = DianaWarps.ALL.filter { toggleOf(it.command)?.value() == true }

    private fun toggleOf(command: String): BooleanSetting? = when (command) {
        "hub" -> s.hub
        "castle" -> s.castle
        "wizard" -> s.wizard
        "da" -> s.da
        "stonks" -> s.stonks
        "taylor" -> s.taylor
        "museum" -> s.museum
        "crypt" -> s.crypt
        else -> null
    }

    private fun panelLines(): List<HudLine> = suggestion?.let { listOf(HudLine("§bWarp: §f${it.label}", WHITE)) } ?: emptyList()

    private class Settings {
        val spec = ModuleSettingsSpec.of("Diana Warp")
        val warpKey = spec.text("warpKey")
        val hint = spec.choice("hint")
        val byTravelTime = spec.toggle("byTravelTime")
        val dontWarpWithin = spec.slider("dontWarpWithin")
        val hub = spec.toggle("hub")
        val castle = spec.toggle("castle")
        val wizard = spec.toggle("wizard")
        val da = spec.toggle("da")
        val stonks = spec.toggle("stonks")
        val taylor = spec.toggle("taylor")
        val museum = spec.toggle("museum")
        val crypt = spec.toggle("crypt")
    }

    companion object {
        private const val NOT_UNLOCKED = "You haven't unlocked this fast travel destination!"
        private const val WARP_COOLDOWN_MS = 1_000L
        private const val REFUSAL_WINDOW_MS = 3_000L
        private const val WARP_BLOCKS = 100.0
        private const val WARP_LANDING = 0.64
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val AQUA = 0xFF55FFFF.toInt()

        @JvmField
        val INSTANCE = DianaWarpModule(Settings())
    }
}
