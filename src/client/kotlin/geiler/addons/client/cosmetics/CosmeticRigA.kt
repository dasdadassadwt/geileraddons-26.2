package geiler.addons.client.cosmetics

import org.joml.Matrix4f
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin

/**
 * Placement and animation of the second cosmetics batch (dragon, fairy, phoenix, mechanical and crystal wings,
 * dragon, fox and devil tails, unicorn horn). [CosmeticRig.place] hands these styles over. Pure math: every
 * phase comes from the integrated phases of [CosmeticRig.Motion] or from the piece's constant speed times the
 * animation clock, so a change of walking speed never makes a pose jump.
 */
object CosmeticRigA {
    private val STYLES = setOf(
        CosmeticStyle.UNICORN_HORN,
        CosmeticStyle.DRAGON_TAIL, CosmeticStyle.FOX_TAIL, CosmeticStyle.DEVIL_TAIL,
    )
    private const val TAU = (2.0 * PI).toFloat()
    private const val PX = 0.5f // one half-pixel voxel in pixels

    @JvmStatic
    fun handles(style: CosmeticStyle): Boolean = style in STYLES

    @JvmStatic
    fun place(piece: CosmeticPiece, motion: CosmeticRig.Motion, out: MutableList<CosmeticRig.Placement>) {
        when (piece.style) {
            CosmeticStyle.UNICORN_HORN -> unicornHorn(piece, motion, out)
            CosmeticStyle.DRAGON_TAIL -> dragonTail(piece, motion, out)
            CosmeticStyle.FOX_TAIL -> foxTail(piece, motion, out)
            CosmeticStyle.DEVIL_TAIL -> devilTail(piece, motion, out)
            else -> Unit
        }
    }

    // ---- turning: how far a trailing tail lags behind the body -------------------------------------------

    private class Turn(var seconds: Float, var yaw: Float, var lag: Float)

    private val turns = HashMap<Int, Turn>()

    /**
     * Feeds the body yaw (degrees) of player [id] once per rendered frame; tails read the smoothed lag. The lag
     * is the integral of the turn rate with exponential decay, so it is continuous and settles by itself.
     * Render thread only.
     */
    @JvmStatic
    fun noteTurn(id: Int, seconds: Float, yawDegrees: Float) {
        val state = turns.getOrPut(id) { Turn(seconds, yawDegrees, 0f) }
        val dt = seconds - state.seconds
        if (dt < 0f || dt > 1f) {
            state.seconds = seconds
            state.yaw = yawDegrees
            state.lag = 0f
            return
        }
        if (dt == 0f) return
        var delta = (yawDegrees - state.yaw) % 360f
        if (delta > 180f) delta -= 360f
        if (delta < -180f) delta += 360f
        state.lag = (state.lag * exp(-dt / TURN_DECAY) + Math.toRadians(delta.toDouble()).toFloat()).coerceIn(-TURN_MAX, TURN_MAX)
        state.seconds = seconds
        state.yaw = yawDegrees
        if (turns.size > 64) turns.values.removeIf { seconds - it.seconds > 30f || it.seconds - seconds > 30f }
    }

    /** Positive while the body turns right (the tail swings to its right, -x). */
    private fun lag(id: Int): Float = turns[id]?.lag ?: 0f

    private const val TURN_DECAY = 0.3f
    private const val TURN_MAX = 1.1f

    // ---- shared helpers ------------------------------------------------------------------------------------

    private fun fract(v: Float): Float = RigMath.fract(v)

    private fun seedPhase(seed: Int): Float = RigMath.seedPhase(seed)

    private fun add(out: MutableList<CosmeticRig.Placement>, mesh: VoxelMesh, m: Matrix4f, piece: CosmeticPiece,
        kind: CosmeticRig.Kind = CosmeticRig.Kind.SOLID, alpha: Int = 255) {
        out.add(CosmeticRig.Placement(CosmeticRig.Anchor.BODY, mesh, Matrix4f(m), piece.color, piece.color2, kind, alpha))
    }

    // ---- unicorn horn: pulsing tip, occasional sparkle -----------------------------------------------------

    private fun unicornHorn(piece: CosmeticPiece, motion: CosmeticRig.Motion, out: MutableList<CosmeticRig.Placement>) {
        val clock = motion.seconds * piece.speed
        // Size grows the horn from its base; the base stays on the forehead.
        val m = Matrix4f().translate(0f, -7.6f - piece.up, -2.2f + piece.back).scale(piece.size)
            .rotateX(0.28f).scale(1.3f)
        fun put(mesh: VoxelMesh, matrix: Matrix4f, kind: CosmeticRig.Kind, alpha: Int) =
            out.add(CosmeticRig.Placement(CosmeticRig.Anchor.HEAD, mesh, matrix, piece.color, piece.color2, kind, alpha))
        put(CosmeticModelsATails.UNICORN_HORN, Matrix4f(m), CosmeticRig.Kind.SOLID, 255)
        val pulse = 0.5f + 0.5f * sin(clock * 2.4f + seedPhase(motion.seed))
        put(CosmeticModelsATails.UNICORN_TIP, Matrix4f(m), CosmeticRig.Kind.GLOW, (175 + 75 * pulse).toInt())
        val tip = Vector3f()
        m.transformPosition(0f, -CosmeticModelsATails.UNICORN_LENGTH * PX, 0f, tip)
        for (j in 0 until 3) {
            val clockJ = clock / 3.4f + j / 3f + (motion.seed and 7) * 0.05f
            val u = fract(clockJ)
            if (u > 0.36f) continue
            val life = u / 0.36f
            val fade = sin(life * PI.toFloat())
            if (fade < 0.05f) continue
            val angle = VoxelKit.hash01(floor(clockJ).toInt(), j, motion.seed) * TAU
            val s = Matrix4f()
                .translate(tip.x + kotlin.math.cos(angle) * life * 2.6f * piece.size, tip.y - 1f - life * 3.2f * piece.size,
                    tip.z + sin(angle) * life * 2.2f * piece.size)
                .rotateZ(life * 2f).scale((0.8f + 0.8f * fade) * piece.size)
            out.add(CosmeticRig.Placement(CosmeticRig.Anchor.HEAD, CosmeticModelsA.SPARK, s, 0xFFF1B8, 0xFFF1B8,
                CosmeticRig.Kind.GLOW, (240 * fade).toInt()))
        }
    }

    // ---- tails ---------------------------------------------------------------------------------------------

    private fun dragonTail(piece: CosmeticPiece, motion: CosmeticRig.Motion, out: MutableList<CosmeticRig.Placement>) {
        val phase = motion.swayPhase * piece.speed * 3f
        val lag = lag(motion.seed)
        val streamline = motion.moving * 0.04f
        val segments = CosmeticModelsATails.DRAGON_TAIL
        val length = CosmeticModelsATails.DRAGON_SEGMENT * PX
        val m = Matrix4f().translate(0f, 10.5f - piece.up, 1.5f + piece.back).scale(piece.size).rotateX(-2.25f)
        for (i in segments.indices) {
            if (i > 0) {
                m.translate(0f, -length, 0f)
                val f = i / (segments.size - 1f)
                val rest = (if (i <= 1) -0.02f else 0.1f) - streamline
                val lift = 0.045f * sin(phase * 0.5f - 0.5f * i)
                val sway = 0.05f * (1f + motion.moving * 0.5f) * sin(phase - 0.42f * i) * (0.3f + f) - lag * 0.1f * (0.4f + f)
                m.rotateX(rest + lift).rotateZ(sway)
            }
            add(out, segments[i], m, piece)
        }
    }

    private fun foxTail(piece: CosmeticPiece, motion: CosmeticRig.Motion, out: MutableList<CosmeticRig.Placement>) {
        val phase = motion.swayPhase * piece.speed * 3.5f
        val lag = lag(motion.seed)
        val puffs = CosmeticModelsATails.FOX_TAIL
        val m = Matrix4f().translate(0f, 9.6f - piece.up, 1.2f + piece.back).scale(piece.size).rotateX(-1.95f)
        for (i in puffs.indices) {
            m.translate(0f, -CosmeticModelsATails.FOX_SPACING * (if (i == 0) 0.75f else 1f), 0f)
            val tipFlick = if (i >= 3) 0.1f * sin(phase * 2.3f - 1.4f * i) * (i - 2f) / 3f else 0f
            val sway = 0.075f * sin(phase - 0.6f * i) * (0.5f + 0.25f * i) + tipFlick - lag * 0.09f
            val rest = if (i == 0) 0f else 0.1f - motion.moving * 0.03f
            m.rotateX(rest + 0.05f * sin(phase * 0.5f - 0.8f * i)).rotateZ(sway)
            add(out, puffs[i], m, piece)
        }
    }

    private fun devilTail(piece: CosmeticPiece, motion: CosmeticRig.Motion, out: MutableList<CosmeticRig.Placement>) {
        val phase = motion.swayPhase * piece.speed * 6f
        val lag = lag(motion.seed)
        val links = CosmeticModelsATails.DEVIL_TAIL
        val length = CosmeticModelsATails.DEVIL_SEGMENT * PX
        val m = Matrix4f().translate(0f, 10f - piece.up, 1.5f + piece.back).scale(piece.size).rotateX(-2.35f)
        for (i in links.indices) {
            if (i > 0) {
                m.translate(0f, -length, 0f)
                val f = i / (links.size - 1f)
                // an S: the whip curves up, with a wave running down it
                val rest = 0.13f + 0.035f * sin(i * 0.7f - phase * 0.5f)
                val wave = 0.1f * (1f + motion.moving * 0.4f) * sin(phase - 0.55f * i) * (0.25f + f) - lag * 0.05f
                m.rotateX(rest).rotateZ(wave)
            }
            add(out, links[i], m, piece)
        }
    }
}
