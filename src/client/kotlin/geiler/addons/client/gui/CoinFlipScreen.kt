package geiler.addons.client.gui

import geiler.addons.client.spin.GamblingRules
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.input.MouseButtonEvent
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** `/ga coinflip`: the first two entries are the faces of a coin. Click the coin to toss it. */
internal class CoinFlipScreen : GamblingScreen("Coin Flip") {
    private var angle = 0.0
    private var tossFrom = 0.0
    private var tossTo = 0.0
    private var tossStart = 0L
    private var winner = -1
    private var lastFrameNanos = 0L
    private var shownFace = 0

    override fun init() {
        diagnostics.enable("entries=${entries.size} style=${panel.data.style} ${fx.flags()}")
    }

    private fun tossing(): Boolean = winner >= 0

    override fun running(): Boolean = tossing()

    private class Layout(val panelX: Int, val panelY: Int, val panelH: Int, val centerX: Int, val centerY: Int, val radius: Int)

    private fun layout(): Layout {
        val panelH = panel.height(height)
        val radius = minOf((width - GamblingPanel.PANEL_W - 60) / 2, (height - 140) / 2, 85).coerceAtLeast(30)
        val total = GamblingPanel.PANEL_W + 16 + radius * 2 + 16
        val panelX = maxOf(6, (width - total) / 2)
        return Layout(panelX, (height - panelH) / 2, panelH, panelX + GamblingPanel.PANEL_W + 16 + radius + 8, height / 2 + 10, radius)
    }

    override fun panelBox(): IntArray = layout().let { intArrayOf(it.panelX, it.panelY, it.panelH) }

    private fun faces() = GamblingRules.coinFaces(entries)

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        geiler.addons.client.module.impl.VisualModule.INSTANCE.refreshTheme()
        diagnostics.advance()
        graphics.fill(0, 0, width, height, GuiTheme.DIALOG_SHADE)
        val layout = layout()
        advance(layout)
        drawEditor(graphics, mouseX, mouseY)
        drawCoin(graphics, layout)
        effects.drawConfetti(graphics)
    }

    private fun advance(layout: Layout) {
        val now = System.nanoTime()
        val dtMs = if (lastFrameNanos == 0L) 0f else Math.min(100f, (now - lastFrameNanos) / 1_000_000f)
        lastFrameNanos = now
        val before = angle
        if (tossing()) {
            val progress = ((System.currentTimeMillis() - tossStart).toDouble() / TOSS_MS).coerceIn(0.0, 1.0)
            angle = tossFrom + (tossTo - tossFrom) * ease(progress)
        }
        val halfTurns = Math.floor((angle + 90) / 180).toInt() - Math.floor((before + 90) / 180).toInt()
        effects.advance(dtMs, (angle - before) / 360.0, maxOf(0, halfTurns))
        if (tossing()) shownFace = GamblingRules.visibleFace(angle)
        if (!tossing() || angle < tossTo) return
        result = winner
        winner = -1
        angle = tossTo
        shownFace = GamblingRules.visibleFace(angle)
        diagnostics.event("LANDED face=$result")
        if (fancy()) {
            val colors = entryColors()
            effects.landed(colors[result], colors, layout.centerX.toFloat(), (layout.centerY - layout.radius).toFloat())
        }
    }

    private fun fancy(): Boolean = fx.isEnabled()

    /** Fast start, slow finish like the wheel. */
    private fun ease(progress: Double): Double {
        val left = 1.0 - progress.coerceIn(0.0, 1.0)
        return 1.0 - left * left * left
    }

    private fun drawCoin(graphics: GuiGraphicsExtractor, layout: Layout) {
        val faces = faces()
        if (faces.size < 2) {
            graphics.centeredText(font, "Add at least two entries to flip a coin", layout.centerX, layout.centerY, -1)
            return
        }
        val colors = entryColors()
        val progress = if (tossing()) ((System.currentTimeMillis() - tossStart).toDouble() / TOSS_MS).coerceIn(0.0, 1.0) else 1.0
        val lift = if (tossing()) (sin(Math.PI * progress) * layout.radius * 1.6).toInt() else 0
        val cy = layout.centerY - lift
        // The coin turns end over end (around its horizontal axis), so it squashes top to bottom.
        val tilt = Math.toRadians(angle)
        val squash = abs(cos(tilt))
        val face = shownFace
        val r = layout.radius
        // A shadow on the floor that shrinks while the coin is up.
        val shadowHalf = (r * (1.0 - 0.5 * progress.coerceAtMost(1.0) * (lift / (r * 1.6 + 1.0)))).toInt().coerceAtLeast(4)
        graphics.fill(layout.centerX - shadowHalf, layout.centerY + r + 8, layout.centerX + shadowHalf, layout.centerY + r + 11, SHADOW)
        // The rim shows below the face while the top leans away from the viewer, above it while it leans in.
        val faceOffset = drawCoinBody(graphics, layout.centerX, cy, r, squash, abs(sin(tilt)), sin(tilt) * cos(tilt) > 0, GuiTheme.opaque(colors[face]))
        if (squash > 0.25) {
            val pose = graphics.pose()
            pose.pushMatrix()
            pose.translate(layout.centerX.toFloat(), (cy + faceOffset).toFloat())
            pose.scale(1f, squash.toFloat())
            val label = GuiTheme.fit(font, faces[face].name, (r * 1.3).toInt())
            graphics.centeredText(font, label, 0, -font.lineHeight / 2 + 1, ENGRAVING)
            pose.popMatrix()
        }
        val below = layout.centerY + r + 20
        if (tossing()) return
        val landed = result
        if (landed >= 0) {
            val name = faces.getOrNull(landed)?.name ?: return
            if (!fancy() || !effects.drawWinnerCard(graphics, font, name, layout.centerX, below)) {
                graphics.centeredText(font, "Winner: $name", layout.centerX, below, -1)
            }
        } else {
            graphics.centeredText(font, "Tap the coin to flip", layout.centerX, below, -1)
        }
    }

    /**
     * A gold coin seen at a tilt, drawn row by row in real screen pixels: the reeded rim as a band of depth [side] x
     * thickness, the face as an ellipse with a top-lit gradient, a glossy band, a raised inner ring and a ring in the
     * face's entry colour [accent]. Returns how far (in GUI pixels) the face's centre sits from [cy].
     */
    private fun drawCoinBody(graphics: GuiGraphicsExtractor, cx: Int, cy: Int, r: Int, squash: Double, side: Double, rimBelow: Boolean, accent: Int): Double {
        val scale = minecraft.window.guiScale.toDouble()
        val rr = r * scale
        val h = rr * squash
        val depth = rr * THICKNESS * side
        val faceY = if (rimBelow) -depth / 2 else depth / 2
        val rimY = -faceY
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(cx.toFloat(), cy.toFloat())
        pose.scale((1 / scale).toFloat(), (1 / scale).toFloat())
        val top = floor(minOf(faceY, rimY) - h - 1).toInt()
        val bottom = ceil(maxOf(faceY, rimY) + h + 1).toInt()
        for (py in top..bottom) {
            val y = py + 0.5
            val rim = if (y >= minOf(faceY, rimY) && y <= maxOf(faceY, rimY)) rr else rowHalf(y - rimY, h, rr)
            if (rim > 0) {
                val t = ((y - minOf(faceY, rimY) + h) / (depth + 2 * h + 1e-9)).coerceIn(0.0, 1.0)
                row(graphics, py, rim, -1.0, mix(RIM_LIGHT, RIM_DARK, t))
            }
            val dy = y - faceY
            val outer = rowHalf(dy, h, rr)
            if (outer <= 0) continue
            val v = if (h < 1) 0.0 else (dy / h).coerceIn(-1.0, 1.0)
            var gold = mix(GOLD_LIGHT, GOLD_DARK, (v + 1) / 2)
            if (v in -0.72..-0.42) gold = mix(gold, WHITE, 0.35)
            row(graphics, py, outer, -1.0, gold)
            row(graphics, py, rowHalf(dy, h * 0.93, rr * 0.93), rowHalf(dy, h * 0.87, rr * 0.87), accent)
            row(graphics, py, rowHalf(dy, h * 0.80, rr * 0.80), rowHalf(dy, h * 0.75, rr * 0.75), mix(gold, GOLD_DARK, 0.6))
        }
        pose.popMatrix()
        return faceY / scale
    }

    /** Half the width of an ellipse with half-axes [rr] x [h] at height [dy] from its centre, or -1 outside it. */
    private fun rowHalf(dy: Double, h: Double, rr: Double): Double {
        if (h < 0.5) return if (abs(dy) <= 0.5) rr else -1.0
        val k = dy / h
        return if (abs(k) > 1) -1.0 else rr * sqrt(1 - k * k)
    }

    /** One pixel row of a ring between half-widths [inner] and [outer] (a full span when [inner] is negative). */
    private fun row(graphics: GuiGraphicsExtractor, py: Int, outer: Double, inner: Double, color: Int) {
        if (outer <= 0) return
        val o = outer.roundToInt()
        if (inner <= 0) {
            graphics.fill(-o, py, o, py + 1, color)
            return
        }
        val i = inner.roundToInt()
        graphics.fill(-o, py, -i, py + 1, color)
        graphics.fill(i, py, o, py + 1, color)
    }

    private fun mix(a: Int, b: Int, t: Double): Int {
        val u = t.coerceIn(0.0, 1.0)
        fun ch(shift: Int) = (((a shr shift) and 0xFF) * (1 - u) + ((b shr shift) and 0xFF) * u).roundToInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun onCoin(event: MouseButtonEvent): Boolean {
        val layout = layout()
        return hypot(event.x() - layout.centerX, event.y() - layout.centerY) <= layout.radius
    }

    override fun play(event: MouseButtonEvent) {
        if (!onCoin(event) || faces().size < 2) return
        val random = ThreadLocalRandom.current()
        val face = if (armed in 0..1 && faces()[armed].chance > 0) armed else GamblingRules.coinPick(entries, random.nextDouble())
        armed = -1
        if (face < 0) return
        result = -1
        effects.clear()
        tossFrom = angle.mod(360.0)
        // Keep the coin's current face the same, then add whole turns.
        angle = tossFrom
        tossTo = tossFrom + GamblingRules.coinAngle((face - GamblingRules.visibleFace(tossFrom)).mod(2), TURNS)
        tossStart = System.currentTimeMillis()
        winner = face
        diagnostics.event("TOSS winner=$face ${fx.flags()}")
    }

    /** The left half of the coin stands for the first face, the right half for the second. */
    override fun arm(event: MouseButtonEvent) {
        if (!onCoin(event) || faces().size < 2) return
        val face = if (event.x() < layout().centerX) 0 else 1
        armed = if (armed == face) -1 else face
    }

    private companion object {
        const val TOSS_MS = 2_600L
        const val TURNS = 4
        const val SHADOW = 0x55000000
        const val THICKNESS = 0.16
        const val GOLD_LIGHT = 0xFFFFE28A.toInt()
        const val GOLD_DARK = 0xFFB07A1C.toInt()
        const val RIM_LIGHT = 0xFFD39A2E.toInt()
        const val RIM_DARK = 0xFF7A4E10.toInt()
        const val ENGRAVING = 0xFF5A3A08.toInt()
        const val WHITE = -1
    }
}
