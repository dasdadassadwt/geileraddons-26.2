package geiler.addons.client.gui

import geiler.addons.client.module.impl.ModuleSounds
import geiler.addons.client.module.impl.GamblingModule
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * The prize-wheel effects of `/ga spin` drawn around the wheel when the Spin Wheel module is on: chasing rim bulbs,
 * the ticking flapper, confetti and the pop-in winner card. Each effect follows its own module toggle.
 */
internal class SpinWheelEffects {
    private val fx = GamblingModule.INSTANCE

    /** Wheel speed in degrees per millisecond, from the last frame. */
    var speed = 0.0
        private set
    private var bulbPhase = 0.0
    private var flapperKick = 0f
    private var landedAt = 0L
    private var winnerColor = 0

    private var pieces = 0
    private val px = FloatArray(MAX_PIECES)
    private val py = FloatArray(MAX_PIECES)
    private val vx = FloatArray(MAX_PIECES)
    private val vy = FloatArray(MAX_PIECES)
    private val spin = FloatArray(MAX_PIECES)
    private val color = IntArray(MAX_PIECES)
    private var confettiAge = 0f

    /** Advances timers by [dtMs]; [moved] is how far the wheel turned this frame and [borders] the slice borders that passed the flapper. */
    fun advance(dtMs: Float, moved: Double, borders: Int) {
        speed = if (dtMs > 0f) Math.abs(moved) / dtMs else 0.0
        bulbPhase += dtMs * (IDLE_CHASE + speed * SPEED_CHASE)
        flapperKick *= exp(-dtMs / FLAPPER_EASE_MS).toFloat()
        if (borders > 0 && fx.flapperTicks()) {
            flapperKick = 1f
            ModuleSounds.play(TICK_SOUND, 0.35f, 1.0f + Math.min(0.6, speed * 0.4).toFloat())
        }
        if (pieces > 0) {
            confettiAge += dtMs
            for (i in 0 until pieces) {
                vy[i] += GRAVITY * dtMs
                px[i] += vx[i] * dtMs
                py[i] += vy[i] * dtMs
                spin[i] += vx[i] * dtMs * 0.05f
            }
            if (confettiAge > CONFETTI_MS) pieces = 0
        }
    }

    /** The wheel stopped on a winner drawn in [sliceColor]; [palette] colours the confetti burst from ([tipX], [tipY]). */
    fun landed(sliceColor: Int, palette: IntArray, tipX: Float, tipY: Float) {
        landedAt = System.currentTimeMillis()
        winnerColor = GuiTheme.opaque(sliceColor)
        if (fx.winChime()) ModuleSounds.play(CHIME_SOUND, 0.6f, 1.2f)
        if (!fx.confetti()) return
        val random = ThreadLocalRandom.current()
        pieces = MAX_PIECES
        confettiAge = 0f
        for (i in 0 until pieces) {
            px[i] = tipX
            py[i] = tipY
            vx[i] = random.nextDouble(-0.16, 0.16).toFloat()
            vy[i] = random.nextDouble(-0.32, -0.06).toFloat()
            spin[i] = random.nextFloat() * 6.28f
            color[i] = if (i % 3 == 0) winnerColor else GuiTheme.opaque(palette[i % palette.size])
        }
    }

    fun clear() {
        pieces = 0
        flapperKick = 0f
        landedAt = 0L
    }

    /** Milliseconds since the last landing, or a large number when nothing has landed. */
    fun sinceLanding(): Long = if (landedAt == 0L) Long.MAX_VALUE else System.currentTimeMillis() - landedAt

    /** A ring of [BULBS] lights just outside the rim; they chase with the wheel and flash the winner's colour after a landing. */
    fun drawBulbs(graphics: GuiGraphicsExtractor, cx: Int, cy: Int, radius: Int) {
        if (!fx.rimBulbs()) return
        val ring = radius + 5.0
        val flashing = sinceLanding() < FLASH_MS
        val flashOn = flashing && (sinceLanding() / 150L) % 2L == 0L
        val step = bulbPhase.toInt()
        for (i in 0 until BULBS) {
            val angle = Math.PI * 2 * i / BULBS
            val x = (cx + cos(angle) * ring).toInt()
            val y = (cy + sin(angle) * ring).toInt()
            val lit = if (flashing) flashOn else (i + step) % 3 == 0
            val fill = when {
                flashing && lit -> winnerColor
                lit -> BULB_ON
                else -> BULB_OFF
            }
            if (lit) graphics.fill(x - 3, y - 3, x + 3, y + 3, GuiTheme.withAlpha(fill, 0x55))
            graphics.fill(x - 2, y - 1, x + 2, y + 1, fill)
            graphics.fill(x - 1, y - 2, x + 1, y + 2, fill)
        }
    }

    /** A gold flapper hanging over the top of the wheel; it kicks sideways as borders pass and springs back. */
    fun drawFlapper(graphics: GuiGraphicsExtractor, cx: Int, top: Int, size: Int) {
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(cx.toFloat(), (top - size).toFloat())
        pose.rotate(Math.toRadians(-FLAPPER_KICK_DEG * flapperKick.toDouble()).toFloat())
        val length = size * 2
        for (dy in 0 until length) {
            val half = Math.max(0, (size * (length - dy)) / length)
            graphics.fill(-half - 1, dy, half + 1, dy + 1, FLAPPER_EDGE)
            if (half > 0) graphics.fill(-half, dy, half, dy + 1, FLAPPER)
        }
        graphics.fill(-2, -2, 2, 2, FLAPPER_EDGE)
        pose.popMatrix()
    }

    fun drawConfetti(graphics: GuiGraphicsExtractor) {
        if (pieces == 0) return
        val alpha = (255 * (1f - confettiAge / CONFETTI_MS).coerceIn(0f, 1f)).toInt()
        val pose = graphics.pose()
        for (i in 0 until pieces) {
            pose.pushMatrix()
            pose.translate(px[i], py[i])
            pose.rotate(spin[i])
            graphics.fill(-2, -1, 2, 1, GuiTheme.withAlpha(color[i], alpha))
            pose.popMatrix()
        }
    }

    /** "WINNER" over the winner's name, popping in with a small overshoot; returns false when the card is off. */
    fun drawWinnerCard(graphics: GuiGraphicsExtractor, font: Font, name: String, cx: Int, y: Int): Boolean {
        if (!fx.winnerCard()) return false
        val t = (sinceLanding() / CARD_POP_MS.toDouble()).coerceIn(0.0, 1.0)
        val scale = overshoot(t).toFloat()
        if (scale <= 0.01f) return true
        val shown = GuiTheme.fit(font, name, 160)
        val w = Math.max(90, (font.width(shown) * NAME_SCALE).toInt() + 24)
        val h = 32
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(cx.toFloat(), (y + h / 2).toFloat())
        pose.scale(scale, scale)
        GuiTheme.roundedRectBordered(graphics, -w / 2, -h / 2, w, h, GuiTheme.RADIUS, GuiTheme.PANEL_TOP, GuiTheme.PANEL_BOTTOM, winnerColor)
        graphics.centeredText(font, "★ WINNER ★", 0, -h / 2 + 4, GuiTheme.TEXT_PRIMARY)
        pose.pushMatrix()
        pose.translate(0f, (-h / 2 + 15).toFloat())
        pose.scale(NAME_SCALE, NAME_SCALE)
        graphics.centeredText(font, shown, 0, 0, GuiTheme.readableOn(winnerColor, GuiTheme.opaque(GuiTheme.PANEL_BOTTOM)))
        pose.popMatrix()
        pose.popMatrix()
        return true
    }

    /** 0 to 1 with a short overshoot past 1 before settling (ease-out-back). */
    private fun overshoot(t: Double): Double {
        val c = 1.7
        val u = t - 1.0
        return 1.0 + (c + 1.0) * u * u * u + c * u * u
    }

    companion object {
        const val CARD_HEIGHT = 32
        private const val MAX_PIECES = 60
        private const val BULBS = 24
        private const val IDLE_CHASE = 0.002
        private const val SPEED_CHASE = 0.05
        private const val FLAPPER_EASE_MS = 70.0
        private const val FLAPPER_KICK_DEG = 28.0
        private const val GRAVITY = 0.0006f
        private const val CONFETTI_MS = 1500f
        private const val FLASH_MS = 1500L
        private const val CARD_POP_MS = 320L
        private const val NAME_SCALE = 1.5f
        private const val TICK_SOUND = "minecraft:block.note_block.hat"
        private const val CHIME_SOUND = "minecraft:entity.player.levelup"
        private const val BULB_ON = 0xFFFFE08A.toInt()
        private const val BULB_OFF = 0xFF5A4A2A.toInt()
        private const val FLAPPER = 0xFFE8B84A.toInt()
        private const val FLAPPER_EDGE = 0xFF6B4A12.toInt()
    }
}
