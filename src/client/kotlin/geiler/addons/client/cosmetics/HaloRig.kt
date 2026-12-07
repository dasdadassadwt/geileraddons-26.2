package geiler.addons.client.cosmetics

import geiler.addons.client.cosmetics.CosmeticRig.Anchor
import geiler.addons.client.cosmetics.CosmeticRig.Kind
import geiler.addons.client.cosmetics.CosmeticRig.Placement
import org.joml.Matrix4f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

/**
 * Placement and animation of the broken, cyber, spiked, rune and dual halos. They float where the plain halo
 * does (same Size / Height / Depth meaning). Every motion is a constant rate times the animation clock, which
 * the Speed setting scales, so nothing jumps; particles are pure functions of time (spawn moment and age), so
 * they need no state.
 */
object HaloRig {
    private const val TAU = (2.0 * PI).toFloat()
    private const val R = HaloModels.RADIUS

    private val STYLES = setOf(
        CosmeticStyle.BROKEN_HALO, CosmeticStyle.CYBER_HALO, CosmeticStyle.SPIKED_HALO,
        CosmeticStyle.ORBITING_RUNES, CosmeticStyle.DUAL_HALO,
    )

    /** Most placements one of these halos can produce. */
    const val MAX_PLACEMENTS = 96

    /** Which of the twelve gaps between runes each rune-halo star sits in (gold first, then cyan). */
    private val STAR_GAPS = intArrayOf(0, 2, 4, 7, 9, 1, 6, 10)

    @JvmStatic
    fun handles(style: CosmeticStyle): Boolean = style in STYLES

    @JvmStatic
    fun place(piece: CosmeticPiece, motion: CosmeticRig.Motion, out: MutableList<Placement>) {
        val t = motion.seconds * piece.speed
        when (piece.style) {
            CosmeticStyle.BROKEN_HALO -> broken(piece, motion.seed, t, out)
            CosmeticStyle.CYBER_HALO -> cyber(piece, motion.seed, t, out)
            CosmeticStyle.SPIKED_HALO -> spiked(piece, motion.seed, t, out)
            CosmeticStyle.ORBITING_RUNES -> runes(piece, t, out)
            else -> dual(piece, t, out)
        }
    }

    // ---- shared -----------------------------------------------------------------------------------------------

    /** The plain halo's float: above the head, bobbing; scaled by Size. Not spun. */
    private fun base(piece: CosmeticPiece, t: Float): Matrix4f =
        Matrix4f().translate(0f, -11.5f - piece.up + sin(t * 1.6f) * 0.8f, piece.back).scale(piece.size)

    private fun hash(i: Int, salt: Float): Float = RigMath.fract(sin(i * 12.9898f + salt * 78.233f) * 43758.547f)

    private fun solid(out: MutableList<Placement>, mesh: VoxelMesh, m: Matrix4f, color: Int, color2: Int, alpha: Int = 255) {
        if (alpha <= 0) return
        out.add(Placement(Anchor.HEAD, mesh, m, color, color2, if (alpha < 255) Kind.TRANSLUCENT else Kind.SOLID, alpha.coerceIn(0, 255)))
    }

    private fun glow(out: MutableList<Placement>, mesh: VoxelMesh, m: Matrix4f, color: Int, alpha: Int) {
        if (alpha <= 0) return
        out.add(Placement(Anchor.HEAD, mesh, m, color, color, Kind.GLOW, alpha.coerceIn(0, 255)))
    }

    /** A glowing speck of [size] pixels centered on the current origin of [m]. */
    private fun speck(out: MutableList<Placement>, m: Matrix4f, size: Float, color: Int, alpha: Int) =
        glow(out, CosmeticModels.CUBE, m.scale(size).translate(-0.5f, -0.5f, -0.5f), color, alpha)

    private fun scaleRgb(rgb: Int, f: Float): Int {
        val r = ((rgb shr 16 and 0xFF) * f).toInt().coerceIn(0, 255)
        val g = ((rgb shr 8 and 0xFF) * f).toInt().coerceIn(0, 255)
        val b = ((rgb and 0xFF) * f).toInt().coerceIn(0, 255)
        return (r shl 16) or (g shl 8) or b
    }

    /** [rgb] moved toward white by [f]. */
    private fun lighter(rgb: Int, f: Float): Int {
        val r = rgb shr 16 and 0xFF
        val g = rgb shr 8 and 0xFF
        val b = rgb and 0xFF
        return ((r + (255 - r) * f).toInt() shl 16) or ((g + (255 - g) * f).toInt() shl 8) or (b + (255 - b) * f).toInt()
    }

    /** Point on the ring at [angle] and [radius] pixels, in the halo's unspun frame. */
    private fun onRing(m: Matrix4f, angle: Float, radius: Float, y: Float): Matrix4f =
        m.translate(cos(angle) * radius, y, -sin(angle) * radius)

    // ---- broken halo ------------------------------------------------------------------------------------------

    /**
     * Turns slowly with an unbalanced wobble. Its glow hums like a failing neon and drops out for a moment now and
     * then; two chips hover in the break, and splinters keep crumbling off it and fall away, tumbling and fading.
     */
    private fun broken(piece: CosmeticPiece, seed: Int, t: Float, out: MutableList<Placement>) {
        val spinRate = 0.45f
        val wobbleX = 0.08f + sin(t * 1.3f) * 0.03f
        val wobbleZ = sin(t * 0.9f + 1f) * 0.03f
        val frame = base(piece, t).rotateX(wobbleX).rotateZ(wobbleZ)
        val ring = Matrix4f(frame).rotateY(t * spinRate)
        // Flicker: short dips on a few of the quarter-second ticks.
        val tick = floor(t * 4f).toInt()
        val dip = hash(tick + seed, 1f) < 0.1f
        val hum = 0.82f + 0.18f * sin(t * 7.3f) * sin(t * 2.1f)
        val bright = if (dip) 0.55f else 1f
        solid(out, HaloModels.BROKEN_RING, ring, scaleRgb(piece.color, 0.8f + 0.2f * bright), piece.color2)
        glow(out, HaloModels.GLOW_BROKEN, Matrix4f(ring), lighter(piece.color, 0.3f), (75 * hum * bright).toInt())
        // Chips still hanging in the break, drifting slightly.
        for (k in 0 until 2) {
            val a = (if (k == 0) 0.12f else -0.15f) + sin(t * 1.7f + k * 2f) * 0.03f
            val m = onRing(Matrix4f(ring), a, R + 0.25f + 0.35f * k + sin(t * 2.3f + k) * 0.15f, (k - 0.5f) * 0.9f + sin(t * 1.9f + k * 3f) * 0.2f)
                .rotateY(t * 0.8f + k).rotateX(0.5f + k)
                .translate(-0.5f, -0.25f, -0.5f)
            solid(out, HaloModels.CHIPS[k], m, lighter(piece.color, 0.3f), piece.color2)
        }
        // Splinters: each crumbles off the break where it was when it spawned, then falls in the unspun frame.
        for (i in 0 until 3) {
            val rate = 0.5f
            val life = RigMath.fract(t * rate + i / 3f + hash(i + seed, 2f) * 0.1f)
            val born = t - life / rate
            val a = born * spinRate + (hash(i, 3f) - 0.5f) * 0.35f
            val fall = life * life * 5.5f
            val m = onRing(Matrix4f(frame), a, R + 0.4f + life * 2.2f, -0.2f + fall)
                .rotateX(life * 7f + i).rotateZ(life * 5f)
                .translate(-0.5f, -0.25f, -0.5f)
            val fade = (1f - life) * (life / 0.08f).coerceAtMost(1f)
            solid(out, HaloModels.CHIPS[i % 3], m, lighter(piece.color, 0.3f), piece.color2, (255 * fade).toInt())
            if (life < 0.35f) speck(out, onRing(Matrix4f(frame), a, R + 0.4f, 0.2f + fall * 0.6f), 0.6f, lighter(piece.color, 0.5f), (140 * (1f - life / 0.35f)).toInt())
        }
    }

    // ---- cyber halo -------------------------------------------------------------------------------------------

    /**
     * The neon band spins, an inner ring counter-spins faster and three bracket arcs orbit outside it. Data
     * blips race round the band, and every few seconds the halo glitches: it jumps sideways for a few frames with
     * split-color ghosts.
     */
    private fun cyber(piece: CosmeticPiece, seed: Int, t: Float, out: MutableList<Placement>) {
        val frame = base(piece, t).rotateX(0.1f)
        val glitchClock = t * 0.35f + (seed and 0xFF) / 255f
        val glitch = RigMath.fract(glitchClock) < 0.05f
        val jump = if (glitch) (hash(floor(t * 24f).toInt(), 4f) - 0.5f) * 0.7f else 0f
        val ring = Matrix4f(frame).translate(jump, 0f, 0f).rotateY(t * 0.9f)
        solid(out, HaloModels.CYBER_RING, ring, piece.color, piece.color2)
        val pulse = 0.75f + 0.25f * sin(t * 3.1f)
        glow(out, HaloModels.GLOW_HALF, Matrix4f(ring), lighter(piece.color, 0.3f), (45 * pulse).toInt())
        glow(out, HaloModels.GLOW_HALF, Matrix4f(ring).rotateY(PI.toFloat()), lighter(piece.color2, 0.3f), (35 * pulse).toInt())
        if (glitch) {
            glow(out, HaloModels.CYBER_RING, Matrix4f(ring).translate(-0.45f, -0.1f, 0f), piece.color2, 70)
            glow(out, HaloModels.CYBER_RING, Matrix4f(ring).translate(0.45f, 0.1f, 0f), piece.color, 70)
        }
        solid(out, HaloModels.CYBER_INNER, Matrix4f(frame).translate(jump * 0.5f, 0.15f, 0f).rotateY(-t * 1.7f), piece.color, piece.color2)
        for (k in 0 until 3) {
            val breathe = 1f + 0.06f * sin(t * 2.4f + k * 1.6f)
            val m = Matrix4f(frame).translate(-jump * 0.5f, if (k == 1) 0.3f else -0.2f, 0f)
                .rotateY(-t * 0.55f + k * TAU / 3f).scale(breathe, 1f, breathe)
            solid(out, HaloModels.CYBER_ARC, m, if (k % 2 == 0) piece.color else piece.color2, piece.color2)
        }
        // Blips: short bright dashes racing round the band, blinking.
        for (i in 0 until 4) {
            val on = hash(floor(t * 6f + i * 0.37f).toInt() * 7 + i, 5f) < 0.5f
            if (!on) continue
            val a = t * 2.6f + i * TAU / 4f
            val m = onRing(Matrix4f(frame), a, R + 1.4f, -0.2f).rotateY(a).scale(0.8f, 0.25f, 0.25f)
            glow(out, CosmeticModels.CUBE, m.translate(-0.5f, -0.5f, -0.5f), if (i % 2 == 0) lighter(piece.color, 0.3f) else lighter(piece.color2, 0.3f), 230)
        }
    }

    // ---- spiked halo ------------------------------------------------------------------------------------------

    /**
     * A thorned iron ring turning slowly, its faint red under-glow beating like a heart (a strong and a weaker beat),
     * with a few faint embers lifting off the thorns.
     */
    private fun spiked(piece: CosmeticPiece, seed: Int, t: Float, out: MutableList<Placement>) {
        val spinRate = 0.4f
        val frame = base(piece, t).rotateX(0.08f)
        val ring = Matrix4f(frame).rotateY(t * spinRate)
        val beat = RigMath.fract(t * 0.8f)
        val pulse = exp(-beat * 9f) + if (beat > 0.22f) 0.65f * exp(-(beat - 0.22f) * 9f) else 0f
        val red = lighter(piece.color2, 0.15f)
        solid(out, HaloModels.SPIKED_RING, ring, piece.color, scaleRgb(piece.color2, 0.85f + 0.3f * pulse))
        glow(out, HaloModels.GLOW_RING, Matrix4f(ring).translate(0f, 0.5f, 0f).scale(1f, 0.7f, 1f), red, (25 + 65 * pulse).toInt())
        for (i in 0 until 3) {
            val rate = 0.55f
            val life = RigMath.fract(t * rate + i / 3f + hash(i + seed, 6f) * 0.15f)
            val born = t - life / rate
            val a = born * spinRate + i * TAU / 3f + 0.13f
            val m = onRing(Matrix4f(frame), a, R + 1.5f + life * 2f, -0.5f - life * 6.5f)
            speck(out, m.translate(sin(t * 3f + i) * 0.3f, 0f, 0f), 0.55f * (1f - life * 0.6f), lighter(piece.color2, 0.35f), (120 * (1f - life)).toInt())
        }
    }

    // ---- orbiting runes ---------------------------------------------------------------------------------------

    /**
     * No solid band: a dotted ring of light, glowing rune glyphs that orbit it facing outward (a pulse of light
     * runs from rune to rune) and gold four-point stars that twinkle in and out between them.
     */
    private fun runes(piece: CosmeticPiece, t: Float, out: MutableList<Placement>) {
        val frame = base(piece, t).rotateX(0.06f)
        val radius = R + 0.6f
        val orbit = t * 0.5f
        for (i in 0 until 48) {
            val a = -t * 0.3f + i * TAU / 48f
            speck(out, onRing(Matrix4f(frame), a, radius, 0f), 0.22f, lighter(piece.color, 0.5f), 210)
        }
        val glyphs = HaloModels.GLYPHS
        for (i in 0 until 12) {
            val a = orbit + i * TAU / 12f
            val light = max(0f, sin(t * 2.2f - i * 0.8f)).let { it * it }
            val m = Matrix4f(frame).rotateY(a).translate(radius, sin(t * 1.8f + i * 1.3f) * 0.15f, 0f).rotateY(PI.toFloat() / 2f)
            val mesh = glyphs[i % glyphs.size]
            solid(out, mesh, Matrix4f(m).scale(0.55f).translate(-HaloModels.GLYPH_CENTER_X, -HaloModels.GLYPH_CENTER_Y, -0.25f),
                lighter(piece.color, 0.25f * light), piece.color2)
            glow(out, mesh, Matrix4f(m).scale(0.7f).translate(-HaloModels.GLYPH_CENTER_X, -HaloModels.GLYPH_CENTER_Y, -0.25f),
                lighter(piece.color, 0.5f), (25 + 90 * light).toInt())
        }
        // Five gold stars and three cyan ones, each in a gap between runes.
        for (j in 0 until 8) {
            val tw = RigMath.fract(t * 0.6f + hash(j, 7f))
            val grow = sin(tw * PI.toFloat()).let { it * it }
            if (grow < 0.04f) continue
            val a = orbit + (STAR_GAPS[j] + 0.5f) * TAU / 12f
            val m = onRing(Matrix4f(frame), a, radius + (hash(j, 9f) - 0.5f) * 0.6f, (hash(j, 10f) - 0.5f) * 1.2f)
            val star = if (j < 5) piece.color2 else lighter(piece.color, 0.3f)
            solid(out, HaloModels.SPARKLE, Matrix4f(m).rotateY(t * 1.5f + j).scale((0.2f + 0.25f * grow) * (if (j < 5) 1f else 0.75f))
                .translate(-0.25f, -0.25f, -0.25f), star, star)
            speck(out, m, 0.9f * grow, lighter(star, 0.4f), (110 * grow).toInt())
        }
    }

    // ---- dual halo --------------------------------------------------------------------------------------------

    /**
     * Rocks gently instead of spinning so its two natures stay on their sides: the gold half with a beating
     * feathered wing, the dark half burning with flickering flames that throw embers.
     */
    private fun dual(piece: CosmeticPiece, t: Float, out: MutableList<Placement>) {
        val frame = base(piece, t).rotateX(0.1f).rotateY(sin(t * 0.5f) * 0.35f)
        solid(out, HaloModels.DUAL_RING, frame, piece.color, piece.color2)
        glow(out, HaloModels.GLOW_HALF, Matrix4f(frame).rotateY(PI.toFloat()), lighter(piece.color, 0.2f), 70)
        val fire = lighter(piece.color2, 0.25f)
        glow(out, HaloModels.GLOW_HALF, Matrix4f(frame).translate(0f, -0.4f, 0f), fire, (50 + 20 * sin(t * 9f)).toInt())
        // Wing on the gold end, mirrored to reach outward (-x), beating slowly.
        val flap = sin(t * 2.4f)
        val wing = Matrix4f(frame).translate(-(R + 0.6f), -0.7f, 0f).scale(-0.62f, 0.62f, 0.62f)
            .rotateY(flap * 0.3f).rotateZ(-0.55f + flap * 0.12f)
        solid(out, HaloModels.WING, wing, piece.color, piece.color2)
        // Flames along the dark half, each flickering through the frames at its own pace.
        for (k in 0 until 5) {
            val a = -0.9f + k * 0.45f
            val flicker = 0.85f + 0.2f * sin(t * 11f + k * 2.3f) * sin(t * 4.7f + k)
            val frameIndex = (floor(t * 9f + k * 0.6f).toInt() + k) % 3
            val m = onRing(Matrix4f(frame), a, R + 0.2f, -0.5f).rotateY(a)
                .rotateZ(0.25f + sin(t * 5f + k) * 0.12f)
                .scale(0.65f * (if (k % 2 == 0) 1f else 0.85f), 0.85f * flicker * (if (k % 2 == 0) 1f else 0.8f), 0.65f)
            solid(out, HaloModels.FLAMES[frameIndex], m, piece.color, piece.color2)
        }
        for (i in 0 until 2) {
            val clock = t * 0.7f + i * 0.5f + hash(i, 11f) * 0.1f
            val life = RigMath.fract(clock)
            val a = -1.1f + hash(i + floor(clock).toInt() * 5, 12f) * 2.2f
            val m = onRing(Matrix4f(frame), a, R + 0.8f + sin(life * 9f + i) * 0.4f, -2.5f - life * 4f)
            speck(out, m, 0.5f * (1f - life * 0.5f), fire, (230 * (1f - life)).toInt())
        }
    }
}
