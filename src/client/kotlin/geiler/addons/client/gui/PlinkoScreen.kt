package geiler.addons.client.gui

import geiler.addons.client.module.impl.VisualModule
import geiler.addons.client.spin.GamblingRules
import geiler.addons.client.spin.SpinWheelRules
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.input.MouseButtonEvent
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.roundToInt

/** `/ga plinko`: a ball falls through the pegs into one of the entries' buckets, as wide as their chance. Click the board to drop it. */
internal class PlinkoScreen : GamblingScreen("Plinko") {
    private var path = DoubleArray(0)
    private var dropStart = 0L
    private var winner = -1
    private var progress = 0.0
    private var lastFrameNanos = 0L
    private var ballX = 0.5
    private var ballY = 0.0
    private var ballShown = false

    override fun init() {
        diagnostics.enable("entries=${entries.size} style=${panel.data.style} ${fx.flags()}")
    }

    private fun dropping(): Boolean = winner >= 0

    override fun running(): Boolean = dropping()

    private class Layout(val panelX: Int, val panelY: Int, val panelH: Int, val boardX: Int, val boardTop: Int, val boardW: Int, val pegH: Int, val bucketH: Int)

    private fun layout(): Layout {
        val panelH = panel.height(height)
        val boardW = minOf(width - GamblingPanel.PANEL_W - 60, 340).coerceAtLeast(120)
        val total = GamblingPanel.PANEL_W + 16 + boardW
        val panelX = maxOf(6, (width - total) / 2)
        val bucketH = 26
        val pegH = (height - 150 - bucketH).coerceIn(90, 230)
        val boardTop = maxOf(16, (height - pegH - bucketH - 50) / 2)
        return Layout(panelX, (height - panelH) / 2, panelH, panelX + GamblingPanel.PANEL_W + 16, boardTop, boardW, pegH, bucketH)
    }

    override fun panelBox(): IntArray = layout().let { intArrayOf(it.panelX, it.panelY, it.panelH) }

    private fun fancy(): Boolean = fx.isEnabled()

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        VisualModule.INSTANCE.refreshTheme()
        diagnostics.advance()
        graphics.fill(0, 0, width, height, GuiTheme.DIALOG_SHADE)
        val layout = layout()
        advance(layout)
        drawEditor(graphics, mouseX, mouseY)
        drawBoard(graphics, layout)
        effects.drawConfetti(graphics)
    }

    private fun advance(layout: Layout) {
        val now = System.nanoTime()
        val dtMs = if (lastFrameNanos == 0L) 0f else Math.min(100f, (now - lastFrameNanos) / 1_000_000f)
        lastFrameNanos = now
        val before = progress
        if (dropping()) {
            progress = ((System.currentTimeMillis() - dropStart).toDouble() / DROP_MS).coerceIn(0.0, 1.0)
            val ball = GamblingRules.plinkoBall(path, progress)
            ballX = ball[0]
            ballY = ball[1]
        }
        effects.advance(dtMs, (progress - before) * SPEED_SCALE, if (dropping()) GamblingRules.pegsPassed(GamblingRules.PLINKO_ROWS, before, progress) else 0)
        if (!dropping() || progress < 1.0) return
        result = winner
        winner = -1
        diagnostics.event("LANDED index=$result")
        if (fancy()) {
            val colors = entryColors()
            val x = layout.boardX + (ballX * layout.boardW).toFloat()
            effects.landed(colors[result], colors, x, (layout.boardTop + layout.pegH).toFloat())
        }
    }

    private fun drawBoard(graphics: GuiGraphicsExtractor, layout: Layout) {
        val cx = layout.boardX + layout.boardW / 2
        if (entries.isEmpty()) {
            graphics.centeredText(font, "Add an entry to start", cx, layout.boardTop + layout.pegH / 2, -1)
            return
        }
        val x0 = layout.boardX
        val w = layout.boardW
        val rows = GamblingRules.PLINKO_ROWS
        // The pegs: every row is offset by half a gap from the one above.
        val gap = w / (rows + 3)
        for (row in 0 until rows) {
            val y = layout.boardTop + ((row + 0.5) / rows * layout.pegH).roundToInt()
            val offset = if (row % 2 == 0) gap / 2 else 0
            var x = x0 + offset + gap / 2
            while (x < x0 + w - gap / 2) {
                graphics.fill(x - 1, y - 1, x + 2, y + 2, PEG)
                x += gap
            }
        }
        // The buckets, as wide as their chance.
        val colors = entryColors()
        val bottom = layout.boardTop + layout.pegH
        var start = 0.0
        for ((index, entry) in entries.withIndex()) {
            val left = x0 + (start / 100.0 * w).roundToInt()
            start += entry.chance
            val right = x0 + (start / 100.0 * w).roundToInt()
            if (right <= left) continue
            val lit = result == index && !dropping() && fx.winnerHighlight()
            val fill = if (lit) GuiTheme.opaque(colors[index]) else GuiTheme.withAlpha(colors[index], if (result >= 0 && !dropping() && fx.winnerHighlight()) 0x66 else 0xFF)
            graphics.fill(left + 1, bottom, right - 1, bottom + layout.bucketH, fill)
            if (right - left > 26) {
                val label = GuiTheme.fit(font, entry.name, right - left - 6)
                graphics.text(font, label, left + (right - left - font.width(label)) / 2, bottom + (layout.bucketH - font.lineHeight) / 2 + 1,
                    GuiTheme.readableOn(if (panel.pastel()) PASTEL_TEXT else GuiTheme.TEXT_PRIMARY, GuiTheme.opaque(colors[index])), false)
            }
        }
        if (ballShown) {
            val bx = x0 + (ballX * w).roundToInt()
            val by = layout.boardTop + (ballY * layout.pegH).roundToInt()
            graphics.fill(bx - 3, by - 2, bx + 5, by + 4, SHADOW)
            graphics.fill(bx - 2, by - 3, bx + 3, by + 4, BALL)
            graphics.fill(bx - 3, by - 2, bx + 4, by + 3, BALL)
        }
        val below = bottom + layout.bucketH + 10
        if (dropping()) {
            val under = SpinWheelRules.pick(entries, ballX)
            if (under >= 0 && progress > 0.85) graphics.centeredText(font, entries[under].name, cx, below, -1)
            return
        }
        val landed = entries.getOrNull(result)
        if (landed == null) {
            graphics.centeredText(font, "Click the board to drop the ball", cx, below, -1)
        } else if (!fancy() || !effects.drawWinnerCard(graphics, font, landed.name, cx, below)) {
            graphics.centeredText(font, "Winner: ${landed.name}", cx, below, -1)
        }
    }

    private fun onBoard(event: MouseButtonEvent, layout: Layout): Boolean =
        event.x() >= layout.boardX && event.x() <= layout.boardX + layout.boardW &&
            event.y() >= layout.boardTop - 10 && event.y() <= layout.boardTop + layout.pegH + layout.bucketH

    override fun play(event: MouseButtonEvent) {
        val layout = layout()
        if (!onBoard(event, layout) || entries.isEmpty()) return
        val random = ThreadLocalRandom.current()
        val picked = GamblingRules.choose(entries, armed, random.nextDouble())
        armed = -1
        if (picked < 0) return
        result = -1
        effects.clear()
        val target = GamblingRules.bucketTarget(entries, picked, random.nextDouble())
        path = GamblingRules.plinkoPath(target, GamblingRules.PLINKO_ROWS, DoubleArray(GamblingRules.PLINKO_ROWS) { random.nextDouble(-1.0, 1.0) })
        progress = 0.0
        ballX = path[0]
        ballY = 0.0
        ballShown = true
        dropStart = System.currentTimeMillis()
        winner = picked
        diagnostics.event("DROP winner=$picked of=${entries.size} ${fx.flags()}")
    }

    /** A middle click on a bucket sets where the next ball ends up. */
    override fun arm(event: MouseButtonEvent) {
        val layout = layout()
        if (!onBoard(event, layout) || entries.isEmpty()) return
        val index = SpinWheelRules.pick(entries, ((event.x() - layout.boardX) / layout.boardW).coerceIn(0.0, 0.9999))
        armed = if (armed == index) -1 else index
    }

    override fun dataChanged() {
        super.dataChanged()
        ballShown = false
    }

    private companion object {
        const val DROP_MS = 3_800L
        const val SPEED_SCALE = 700.0
        const val PEG = 0xFFE8E8F0.toInt()
        const val BALL = 0xFFFFFFFF.toInt()
        const val SHADOW = 0x66000000
        const val PASTEL_TEXT = 0xFF2B2B38.toInt()
    }
}
