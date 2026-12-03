package geiler.addons.client.cosmetics

import org.joml.Matrix4f
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Places Pizza on a Stick (HAT slot): headband and clamp, an eight-joint rod that arcs up and forward and flexes,
 * a string that always hangs plumb (the head's pitch is undone), the slice swinging and twisting on it, cheese
 * drips that stretch and drop, steam wisps and sweat drops. Pure math; live swing comes from [PizzaRodMotion].
 * Head frame, model pixels: y down, -z forward.
 */
object PizzaRodRig {
    private const val TAU = (2.0 * PI).toFloat()

    /** Rest shape of the rod: the first joint leans back a little, then every joint curls it forward. */
    private const val ROD_START = 0.35f
    private const val ROD_CURL = 0.2f
    /** String length in pixels: from the cap down to the knot, so the crust hangs between eye and mouth. */
    private const val STRING_LENGTH = 11f

    private const val STEAM_WISPS = 3
    private const val STEAM_PUFFS = 11
    private const val STEAM_COLOR = 0xF6F6F6
    private val STEAM_X = floatArrayOf(-1.7f, 0.2f, 1.9f)

    /** Animated drip sites on the slice (px, slice frame): left edge, right edge, tip. */
    private val DRIP_SITES: Array<FloatArray> by lazy {
        val left = 6.3f
        val right = 8.0f
        arrayOf(
            floatArrayOf(-(PizzaRodModels.halfWidth((left * 4).toInt()) / 4f - 0.15f), left, 2.3f, 0.2f),
            floatArrayOf(PizzaRodModels.halfWidth((right * 4).toInt()) / 4f - 0.15f, right, 2.8f, 1.3f),
            floatArrayOf(-0.12f, PizzaRodModels.TIP_Y / 4f + 1.4f, 2.0f, 0.75f),
        )
    }

    private fun add(out: MutableList<CosmeticRig.Placement>, mesh: VoxelMesh, m: Matrix4f, piece: CosmeticPiece) {
        out.add(CosmeticRig.Placement(CosmeticRig.Anchor.HEAD, mesh, m, piece.color, piece.color2))
    }

    /** The live pose for this player, or the scripted idle swing for pictures; scaled by the speed setting. */
    @JvmStatic
    fun pose(piece: CosmeticPiece, motion: CosmeticRig.Motion): PizzaRodMotion.Pose {
        val live = PizzaRodMotion.pose(motion.seed) ?: return PizzaRodMotion.Pose.idle(motion.seconds, piece.speed)
        val k = piece.speed.coerceIn(0f, 1f)
        return live.copy(
            swingFore = live.swingFore * k, swingSide = live.swingSide * k, twist = live.twist * k,
            bend = live.bend * k, bendSide = live.bendSide * k,
        )
    }

    private fun base(piece: CosmeticPiece): Matrix4f = Matrix4f().translate(0f, -piece.up, piece.back)

    /** Calls [segment] with each rod segment's matrix, base first, then returns the cap matrix. */
    private inline fun rod(piece: CosmeticPiece, pose: PizzaRodMotion.Pose, segment: (Int, Matrix4f) -> Unit): Matrix4f {
        val m = base(piece).translate(0f, PizzaRodModels.ROD_BASE_Y, PizzaRodModels.ROD_BASE_Z).scale(piece.size)
        val shake = 0.025f * sin(pose.flail * 2f)
        val n = PizzaRodModels.SEGMENT_COUNT
        for (i in 0 until n) {
            val w = i / (n - 1f)
            m.rotateX((if (i == 0) ROD_START else ROD_CURL) + (pose.bend + shake) * 0.22f * w)
            m.rotateZ(pose.bendSide * 0.2f * w)
            segment(i, Matrix4f(m))
            m.translate(0f, -PizzaRodModels.SEGMENT_LENGTH, 0f)
        }
        return m
    }

    private fun tipFromCap(cap: Matrix4f, piece: CosmeticPiece, pose: PizzaRodMotion.Pose): Matrix4f {
        val end = cap.transformPosition(Vector3f(0f, -PizzaRodModels.TIP_LENGTH, 0f))
        return Matrix4f().translate(end).rotateX(-pose.headPitch).scale(piece.size)
    }

    /** Head-frame matrix at the top of the string: plumb (head pitch undone), not swung, scaled by size. */
    @JvmStatic
    fun tip(piece: CosmeticPiece, pose: PizzaRodMotion.Pose): Matrix4f =
        tipFromCap(rod(piece, pose) { _, _ -> }, piece, pose)

    /** Swung string frame: origin at the top of the string, +y along the string. */
    private fun hangFromCap(cap: Matrix4f, piece: CosmeticPiece, pose: PizzaRodMotion.Pose): Matrix4f =
        tipFromCap(cap, piece, pose).rotateX(-pose.swingFore).rotateZ(-pose.swingSide)

    /** Slice frame: origin at the knot, toppings toward -z (forward), turned by the twist. */
    @JvmStatic
    fun slice(piece: CosmeticPiece, pose: PizzaRodMotion.Pose): Matrix4f =
        hangFromCap(rod(piece, pose) { _, _ -> }, piece, pose).translate(0f, STRING_LENGTH, 0f).rotateY(pose.twist)

    @JvmStatic
    fun place(piece: CosmeticPiece, motion: CosmeticRig.Motion, out: MutableList<CosmeticRig.Placement>) {
        val pose = pose(piece, motion)
        val t = motion.seconds * piece.speed
        add(out, PizzaRodModels.HEADBAND, base(piece), piece)
        val cap = rod(piece, pose) { i, m -> add(out, PizzaRodModels.ROD[i], m, piece) }
        add(out, PizzaRodModels.TIP, cap, piece)
        val hang = hangFromCap(cap, piece, pose)
        add(out, PizzaRodModels.STRING, Matrix4f(hang).scale(1f, STRING_LENGTH / PizzaRodModels.STRING_MESH_LENGTH, 1f), piece)
        val slice = Matrix4f(hang).translate(0f, STRING_LENGTH, 0f).rotateY(pose.twist)
        add(out, PizzaRodModels.SLICE, slice, piece)
        drips(piece, slice, t, out)
        steam(piece, slice, pose, t, out)
        sweat(piece, motion, pose, t, out)
    }

    /** Each site stretches a strand with a growing blob, the blob drops off and falls, the strand springs back. */
    private fun drips(piece: CosmeticPiece, slice: Matrix4f, t: Float, out: MutableList<CosmeticRig.Placement>) {
        for ((i, site) in DRIP_SITES.withIndex()) {
            val period = site[2]
            val u = fract(t / period + site[3])
            val stretchEnd = 0.68f
            val length: Float
            if (u < stretchEnd) {
                val g = u / stretchEnd
                length = 0.25f + 2.1f * g.pow(1.6f)
                val wobble = 1f + 0.12f * sin(t * 9f + i)
                add(out, PizzaRodModels.DRIP, Matrix4f(slice).translate(site[0], site[1], -0.37f)
                    .scale(wobble, length / PizzaRodModels.DRIP_MESH_LENGTH, wobble), piece)
                add(out, PizzaRodModels.DROP, Matrix4f(slice).translate(site[0], site[1] + length, -0.37f).scale(0.55f + 0.45f * g), piece)
            } else {
                val fall = (u - stretchEnd) * period
                // The strand snaps back with a little recoil.
                length = 0.25f + 0.35f * kotlin.math.exp(-fall * 6f) * kotlin.math.cos(fall * 25f).coerceAtLeast(0f)
                add(out, PizzaRodModels.DRIP, Matrix4f(slice).translate(site[0], site[1], -0.37f)
                    .scale(1f, length / PizzaRodModels.DRIP_MESH_LENGTH, 1f), piece)
                if (fall < 0.45f) {
                    val drop = 2.35f + 0.5f * 70f * fall * fall
                    add(out, PizzaRodModels.DROP, Matrix4f(slice).translate(site[0], site[1] + drop, -0.37f)
                        .scale(1f - fall / 0.45f * 0.8f), piece)
                }
            }
        }
    }

    /** Wavy wisps rising straight up from the crust, growing and fading. */
    private fun steam(
        piece: CosmeticPiece, slice: Matrix4f, pose: PizzaRodMotion.Pose, t: Float, out: MutableList<CosmeticRig.Placement>,
    ) {
        val origin = slice.transformPosition(Vector3f(0f, 1.8f, -0.4f))
        val up = Matrix4f().translate(origin).rotateX(-pose.headPitch).scale(piece.size)
        for (w in 0 until STEAM_WISPS) for (p in 0 until STEAM_PUFFS) {
            val u = fract(t * 0.38f + p / STEAM_PUFFS.toFloat() + w * 0.31f)
            val fade = sin(u * PI.toFloat()).pow(1.3f) * (1f - 0.35f * u)
            if (fade < 0.06f) continue
            val x = STEAM_X[w] + sin(u * 7f + w * 2.1f + t * 0.8f) * 0.85f * (0.35f + u)
            val size = 0.55f + 0.5f * u
            val m = Matrix4f(up).translate(x, -(0.6f + u * 6f), sin(u * 5f + w) * 0.4f)
                .scale(size).translate(-0.5f, -0.5f, -0.5f)
            out.add(CosmeticRig.Placement(CosmeticRig.Anchor.HEAD, CosmeticModels.CUBE, m, STEAM_COLOR, STEAM_COLOR,
                CosmeticRig.Kind.TRANSLUCENT, (175f * fade).toInt()))
        }
    }

    /** Now and then a drop flies off a temple in a short arc; more often during a grabbing burst. */
    private fun sweat(
        piece: CosmeticPiece, motion: CosmeticRig.Motion, pose: PizzaRodMotion.Pose, t: Float, out: MutableList<CosmeticRig.Placement>,
    ) {
        val period = 1.7f - 0.5f * pose.moving
        for (d in 0 until 2) {
            val side = if (d == 0) -1f else 1f
            val local = t / period + d * 0.5f + (motion.seed and 0xFF) / 255f
            val cycle = floor(local).toInt()
            if (((cycle * 1103515245 + d * 31 + motion.seed) ushr 9) % 3 == 0 && PizzaRodBody.burst(pose.flail) < 0.3f) continue
            val life = (local - cycle) * period
            if (life > 0.7f) continue
            val x = side * (4.4f + 8f * life)
            val y = -6.6f - 9f * life + 0.5f * 38f * life * life
            val shrink = min(1f, (0.7f - life) / 0.25f)
            val m = base(piece).translate(x, y, -1.2f).rotateZ(side * (0.4f + life * 1.5f)).scale(0.8f * shrink)
            add(out, PizzaRodModels.SWEAT_DROP, m, piece)
        }
    }

    private fun fract(v: Float): Float = RigMath.fract(v)
}
