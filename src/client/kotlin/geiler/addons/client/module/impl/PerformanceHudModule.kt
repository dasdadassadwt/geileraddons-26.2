package geiler.addons.client.module.impl

import geiler.addons.client.chat.ChatTpsTracker
import geiler.addons.client.gui.GuiTheme
import geiler.addons.client.hud.HudElement
import geiler.addons.client.hud.HudFrameMemo
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.ColorSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.performance.PerformanceHudRules
import geiler.addons.client.performance.PingTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor

/** A movable panel showing ping, TPS, FPS and memory, each independently switchable. */
class PerformanceHudModule private constructor(settings: Settings) : Module(
    "Performance HUD",
    "Shows ping, TPS, FPS and memory as plain text or a Click GUI styled panel.",
    Category.MISCELLANEOUS,
    false,
    settings.showPing,
    settings.showTps,
    settings.showFps,
    settings.showMemory,
    settings.style,
    settings.background,
    settings.textColor,
), HudElement {
    private val showPing = settings.showPing
    private val showTps = settings.showTps
    private val showFps = settings.showFps
    private val showMemory = settings.showMemory
    private val style = settings.style
    private val background = settings.background
    private val textColor = settings.textColor

    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, MAX_DIAGNOSTIC_EVENTS_PER_TICK, STATUS_INTERVAL_TICKS, MAX_DIAGNOSTIC_LINE_CHARS,
    )
    private var renderedCallsSinceStatus = 0
    private var pingRequestsSinceStatus = 0
    private var lastRendered: List<String> = emptyList()

    override fun id(): String = "performance_hud"

    override fun displayName(): String = "Performance HUD"

    override fun visible(): Boolean = isEnabled()

    override fun previewMode(): String = "live"

    override fun width(font: Font?): Int {
        val lines = lines()
        val textWidth = lines.maxOfOrNull { font!!.width(it) } ?: 1
        return textWidth + padding() * 2
    }

    override fun height(font: Font?): Int {
        val count = lines().size
        if (count == 0) return 1
        val text = count * font!!.lineHeight + (count - 1) * LINE_GAP
        return text + padding() * 2
    }

    override fun render(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) {
        val lines = lines()
        draw(graphics, font, x, y, lines)
        if (isEnabled()) {
            if (renderedCallsSinceStatus < MAX_DIAGNOSTIC_COUNT) renderedCallsSinceStatus++
            lastRendered = lines
        }
    }

    /** Editor samples stay live but do not affect runtime render diagnostics. */
    override fun renderPreview(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) {
        draw(graphics, font, x, y, lines())
    }

    override fun onEnable() {
        renderedCallsSinceStatus = 0
        lastRendered = emptyList()
        frameLines.invalidate()
        diagnostics.enable(diagnosticState())
    }

    override fun onDisable() {
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        val connection = Minecraft.getInstance().connection
        if (showPing.value() && PingTracker.request(connection, System.nanoTime())) {
            if (pingRequestsSinceStatus < MAX_DIAGNOSTIC_COUNT) pingRequestsSinceStatus++
        }
        diagnostics.advance()
        diagnostics.status { suppressed ->
            renderedCallsSinceStatus.let { calls ->
                renderedCallsSinceStatus = 0
                val pings = pingRequestsSinceStatus
                pingRequestsSinceStatus = 0
                "intervalTicks=$STATUS_INTERVAL_TICKS ${diagnosticState(calls)} pingRequests=$pings " +
                    "pingMs=${PingTracker.latestMs(System.nanoTime()) ?: "none"} suppressedEvents=$suppressed"
            }
        }
    }

    private fun panelStyle(): Boolean = style.value() == STYLE_PANEL

    private fun padding(): Int = if (panelStyle() && background.value()) PADDING else 0

    /** `width`, `height`, `render` and the panel draw all need the rows; build them once per draw pass (S28-13). */
    private val frameLines = HudFrameMemo { buildLines() }

    private fun lines(): List<String> = frameLines.get()

    private fun buildLines(): List<String> {
        val client = Minecraft.getInstance()
        val now = System.nanoTime()
        val tps = ChatTpsTracker.metrics(now).currentTps
        val runtime = Runtime.getRuntime()
        return PerformanceHudRules.lines(
            showPing.value(), showTps.value(), showFps.value(), showMemory.value(),
            PingTracker.latestMs(now), tps, client.fps,
            (runtime.totalMemory() - runtime.freeMemory()) / MB, runtime.maxMemory() / MB,
        )
    }

    private fun draw(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int, lines: List<String>) {
        if (lines.isEmpty()) return
        val panel = panelStyle()
        val textX = x + padding()
        val textY = y + padding()
        if (panel && background.value()) {
            GuiTheme.roundedRectBordered(
                graphics, x, y, width(font), height(font), GuiTheme.RADIUS_SMALL,
                GuiTheme.PANEL_TOP, GuiTheme.PANEL_BOTTOM, GuiTheme.BORDER,
            )
        }
        for ((index, line) in lines.withIndex()) {
            val lineY = textY + index * (font.lineHeight + LINE_GAP)
            if (panel) {
                val split = line.indexOf(':') + 1
                graphics.text(font, line.substring(0, split), textX, lineY, GuiTheme.TEXT_SECONDARY)
                graphics.text(font, line.substring(split), textX + font.width(line.substring(0, split)), lineY, GuiTheme.TEXT_PRIMARY)
            } else {
                graphics.text(font, line, textX, lineY, textColor.argb())
            }
        }
    }

    private fun diagnosticState(liveRenderCalls: Int = renderedCallsSinceStatus): String =
        "enabled=${isEnabled()} style=${style.value()} background=${background.value()} ping=${showPing.value()} tps=${showTps.value()} " +
            "fps=${showFps.value()} memory=${showMemory.value()} liveRenderCalls=$liveRenderCalls lastLines=$lastLinesText previewCalls=excluded"

    /** Formatted only when a status line is written, not on every rendered frame. */
    private val lastLinesText: String
        get() = lastRendered.joinToString(" | ").take(MAX_DIAGNOSTIC_TEXT_CHARS).ifEmpty { "none" }

    /** Declared in `module-settings.json`; this module only binds behaviour to the setting ids. */
    private class Settings {
        private val spec = ModuleSettingsSpec.of("Performance HUD")
        val showPing: BooleanSetting = spec.toggle("showPing")
        val showTps: BooleanSetting = spec.toggle("showTps")
        val showFps: BooleanSetting = spec.toggle("showFps")
        val showMemory: BooleanSetting = spec.toggle("showMemory")
        val style: ChoiceSetting = spec.choice("style")
        val background: BooleanSetting = spec.toggle("background")
        val textColor: ColorSetting = spec.color("textColor")
    }

    companion object {
        private const val STYLE_PANEL = "Click GUI"
        private const val MB = 1024L * 1024L
        private const val PADDING = 4
        private const val LINE_GAP = 2
        private const val STATUS_INTERVAL_TICKS = 100L
        private const val MAX_DIAGNOSTIC_COUNT = 1_000_000
        private const val MAX_DIAGNOSTIC_EVENTS_PER_TICK = 8
        private const val MAX_DIAGNOSTIC_LINE_CHARS = 512
        private const val MAX_DIAGNOSTIC_TEXT_CHARS = 48

        @JvmField
        val INSTANCE = PerformanceHudModule(Settings())
    }
}
