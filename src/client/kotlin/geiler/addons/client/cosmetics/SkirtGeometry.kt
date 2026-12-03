package geiler.addons.client.cosmetics

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** How a skirt moves, per style: where the cloth starts to follow the legs and how strongly it reacts. */
class SkirtLook(
    /** Height (pixels) where the cloth starts to follow the legs; above it the skirt is rigid on the body. */
    @JvmField val yStart: Float,
    /** Share of a leg's swing the hem follows (about the hip). */
    @JvmField val follow: Float,
    /** Half width (pixels) over which the left and right leg blend; small for a slit skirt. */
    @JvmField val blend: Float,
    /** Hem lift per unit of leg separation (pixels). */
    @JvmField val bounce: Float,
    /** Hem flare per unit of leg separation (fraction of the radius). */
    @JvmField val flare: Float,
    /** Travelling ripple while walking (fraction of the radius). */
    @JvmField val ripple: Float,
    /** Sideways flow while walking (pixels at the hem). */
    @JvmField val flow: Float,
    /** Idle sway of the hem (pixels). */
    @JvmField val sway: Float,
)

/**
 * A baked smooth cloth skirt in rest pose: one UV-mapped parametric [TexturedMesh] around the waist and legs,
 * plus the per-row outer dimensions ([rowA], [rowB]) from [SkirtGeometry.ROW0] so the waistband follows a body shape.
 */
class SkirtModel(
    @JvmField val mesh: TexturedMesh,
    @JvmField val rowA: FloatArray,
    @JvmField val rowB: FloatArray,
    @JvmField val yHem: Float,
    @JvmField val look: SkirtLook,
    @JvmField val kind: CosmeticRig.Kind = CosmeticRig.Kind.SOLID,
)

/**
 * Smooth parametric cloth skirt meshes (replacing the old half-pixel voxel shells).
 * Each skirt is generated directly as a clean curved tubular quad grid (`48 x 12..14` smooth quads) around
 * a rounded-rectangle superellipse profile, mapped onto crisp 256x128 dual-channel cloth textures (`skirts/<id>`).
 * Local frame: the player's body (pixels, y down, z back).
 */
object SkirtGeometry {
    /** First row (half pixels) of the per-row tables, i.e. y = 6. */
    const val ROW0 = 12
    const val ROWS = 56

    /** Waistband outer half width and depth: outside the skin (4 x 2), jacket (4.25) and leggings (4.5). */
    const val BAND_A = 4.8f
    const val BAND_B = 2.8f
    const val BAND_TOP = 8f

    /** Kilt pouch X anchor on the front waistband. */
    const val POUCH_X = -1.7f
    const val GOLD_RGB = 0xE0B13A

    private const val U_STEPS = 48
    private const val PI_F = PI.toFloat()
    private const val TAU = 2f * PI_F

    private val cache = HashMap<CosmeticStyle, SkirtModel>()

    @JvmStatic
    fun model(style: CosmeticStyle): SkirtModel = synchronized(cache) { cache.getOrPut(style) { build(style) } }

    private fun build(style: CosmeticStyle): SkirtModel = when (style) {
        CosmeticStyle.RUFFLED_SKIRT -> ruffled()
        CosmeticStyle.LONG_SKIRT -> long()
        CosmeticStyle.TUTU -> tutu()
        CosmeticStyle.KILT -> kilt()
        CosmeticStyle.MAID_SKIRT -> maid()
        else -> pleated()
    }

    /** Parametric cloth profile sampled on a smooth (u, v) grid. */
    private class Profile(
        val textureKey: String,
        val yTop: Float,
        val yBottom: Float,
        val vSteps: Int,
        val a: (Float, Float) -> Float,
        val b: (Float, Float) -> Float,
        val n: (Float) -> Float,
        val offset: (Float, Float) -> Float = { _, _ -> 0f },
        val hem: (Float) -> Float = { 0f },
        val carve: (Float, Float, Float) -> Boolean = { _, _, _ -> false },
        val kind: CosmeticRig.Kind = CosmeticRig.Kind.SOLID,
    ) {
        /** Point on the smooth outer surface at angle [phi] (front = -PI/2) and height [y]. */
        fun point(y: Float, phi: Float): FloatArray {
            val ea = a(y, phi)
            val eb = b(y, phi)
            val expN = n(y)
            val c = cos(phi)
            val s = sin(phi)
            val denom = (abs(c).pow(expN) + abs(s).pow(expN)).pow(1f / expN).coerceAtLeast(1e-4f)
            val baseX = ea * c / denom
            val baseZ = eb * s / denom
            val off = offset(y, phi)
            if (off == 0f) return floatArrayOf(baseX, y, baseZ)
            val len = sqrt(baseX * baseX + baseZ * baseZ).coerceAtLeast(1e-4f)
            return floatArrayOf(baseX + baseX / len * off, y, baseZ + baseZ / len * off)
        }
    }

    private fun buildMesh(p: Profile): TexturedMesh {
        val pos = ArrayList<Float>(U_STEPS * p.vSteps * 12)
        val uvs = ArrayList<Float>(U_STEPS * p.vSteps * 8)
        val nrm = ArrayList<Float>(U_STEPS * p.vSteps * 3)

        val gridX = Array(p.vSteps + 1) { FloatArray(U_STEPS + 1) }
        val gridY = Array(p.vSteps + 1) { FloatArray(U_STEPS + 1) }
        val gridZ = Array(p.vSteps + 1) { FloatArray(U_STEPS + 1) }

        for (iu in 0..U_STEPS) {
            val u = iu / U_STEPS.toFloat()
            val phi = -PI_F / 2f + u * TAU
            val yBot = p.yBottom + p.hem(phi)
            for (iv in 0..p.vSteps) {
                val v = iv / p.vSteps.toFloat()
                val y = p.yTop + (yBot - p.yTop) * v
                val pt = p.point(y, phi)
                gridX[iv][iu] = pt[0]
                gridY[iv][iu] = pt[1]
                gridZ[iv][iu] = pt[2]
            }
        }

        for (iv in 0 until p.vSteps) {
            val v0 = iv / p.vSteps.toFloat()
            val v1 = (iv + 1) / p.vSteps.toFloat()
            for (iu in 0 until U_STEPS) {
                val u0 = iu / U_STEPS.toFloat()
                val u1 = (iu + 1) / U_STEPS.toFloat()
                val cx = (gridX[iv][iu] + gridX[iv][iu + 1] + gridX[iv + 1][iu + 1] + gridX[iv + 1][iu]) * 0.25f
                val cy = (gridY[iv][iu] + gridY[iv][iu + 1] + gridY[iv + 1][iu + 1] + gridY[iv + 1][iu]) * 0.25f
                val cz = (gridZ[iv][iu] + gridZ[iv][iu + 1] + gridZ[iv + 1][iu + 1] + gridZ[iv + 1][iu]) * 0.25f
                if (p.carve(cx, cy, cz)) continue

                // Quad corners: top-left, top-right, bottom-right, bottom-left
                pos.add(gridX[iv][iu]); pos.add(gridY[iv][iu]); pos.add(gridZ[iv][iu])
                pos.add(gridX[iv][iu + 1]); pos.add(gridY[iv][iu + 1]); pos.add(gridZ[iv][iu + 1])
                pos.add(gridX[iv + 1][iu + 1]); pos.add(gridY[iv + 1][iu + 1]); pos.add(gridZ[iv + 1][iu + 1])
                pos.add(gridX[iv + 1][iu]); pos.add(gridY[iv + 1][iu]); pos.add(gridZ[iv + 1][iu])

                uvs.add(u0); uvs.add(v0)
                uvs.add(u1); uvs.add(v0)
                uvs.add(u1); uvs.add(v1)
                uvs.add(u0); uvs.add(v1)

                nrm.add(0f); nrm.add(0f); nrm.add(1f)
            }
        }
        val mesh = TexturedMesh(
            pos.toFloatArray(), uvs.toFloatArray(), nrm.toFloatArray(),
            p.textureKey, TexturedMesh.TintMode.COMPOSITE_DUAL, dynamic = true,
        )
        mesh.recomputeNormals()
        return mesh
    }

    private fun finish(p: Profile, look: SkirtLook): SkirtModel {
        val mesh = buildMesh(p)
        val rowA = FloatArray(ROWS)
        val rowB = FloatArray(ROWS)
        for (i in 0 until ROWS) {
            val y = ((ROW0 + i) * 0.5f).coerceIn(p.yTop, p.yBottom)
            rowA[i] = p.a(y, 0f)
            rowB[i] = p.b(y, 0f)
        }
        return SkirtModel(mesh, rowA, rowB, p.yBottom, look, p.kind)
    }

    private fun tri(p: Float): Float = abs(p - Math.round(p)) * 2f

    private fun around(phi: Float, count: Float): Float = (phi + PI_F / 2f) / TAU * count

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    // ---- 6 smooth skirt styles -------------------------------------------------------------------

    private fun pleated(): SkirtModel {
        val yBand = 9.5f
        val yHem = 15.5f
        fun s(y: Float) = ((y - yBand) / (yHem - yBand)).coerceIn(0f, 1f)
        val p = Profile(
            "skirts/pleated", BAND_TOP, yHem, 12,
            a = { y, _ -> if (y < yBand) BAND_A else 4.95f + 3.0f * s(y).pow(0.9f) },
            b = { y, _ -> if (y < yBand) BAND_B else 2.95f + 2.6f * s(y).pow(0.9f) },
            n = { y -> 3.4f - 1.0f * s(y) },
            offset = { y, phi -> if (y < yBand) 0f else (0.22f + 0.58f * s(y)) * (tri(around(phi, 16f)) - 0.5f) },
            hem = { phi -> 0.25f * (tri(around(phi, 16f)) - 0.5f) },
        )
        return finish(p, SkirtLook(9.5f, 0.62f, 3.5f, 0.45f, 0.05f, 0.020f, 0f, 0.35f))
    }

    private fun ruffled(): SkirtModel {
        val tops = floatArrayOf(9.5f, 12.0f, 14.5f, 17.1f)
        val hemA = floatArrayOf(6.1f, 7.3f, 8.6f)
        val hemB = floatArrayOf(4.0f, 4.85f, 5.8f)
        val topA = floatArrayOf(5.0f, hemA[0] - 0.9f, hemA[1] - 0.9f)
        val topB = floatArrayOf(3.0f, hemB[0] - 0.75f, hemB[1] - 0.75f)
        fun tier(y: Float): Int = if (y < tops[1]) 0 else if (y < tops[2]) 1 else 2
        fun u(y: Float, k: Int): Float = ((y - tops[k]) / (tops[k + 1] - tops[k])).coerceIn(0f, 1f)
        val p = Profile(
            "skirts/ruffled", BAND_TOP, tops[3], 15,
            a = { y, _ -> if (y < tops[0]) BAND_A else { val k = tier(y); lerp(topA[k], hemA[k], u(y, k).pow(0.75f)) } },
            b = { y, _ -> if (y < tops[0]) BAND_B else { val k = tier(y); lerp(topB[k], hemB[k], u(y, k).pow(0.75f)) } },
            n = { y -> 3.2f - 0.9f * ((y - tops[0]) / (tops[3] - tops[0])).coerceIn(0f, 1f) },
            offset = { y, phi -> if (y < tops[0]) 0f else (0.14f + 0.45f * u(y, tier(y))) * (tri(around(phi, 18f)) - 0.5f) },
            hem = { phi -> 0.25f * (tri(around(phi, 18f)) - 0.5f) },
        )
        return finish(p, SkirtLook(9.5f, 0.60f, 3.5f, 0.6f, 0.06f, 0.035f, 0f, 0.4f))
    }

    private fun long(): SkirtModel {
        val yBand = 9.8f
        val yHem = 22.6f
        val slitTop = 14.0f
        fun s(y: Float) = ((y - yBand) / (yHem - yBand)).coerceIn(0f, 1f)
        fun slit(y: Float) = 0.95f * ((y - slitTop) / (yHem - slitTop)).coerceIn(0f, 1f).pow(0.95f)
        val p = Profile(
            "skirts/long", BAND_TOP, yHem, 16,
            a = { y, _ -> if (y < yBand) BAND_A else 4.95f + 3.2f * s(y).pow(1.2f) },
            b = { y, _ -> if (y < yBand) BAND_B else 2.95f + 2.5f * s(y).pow(1.1f) },
            n = { y -> 3.3f - 0.8f * s(y) },
            offset = { y, phi -> if (y < yBand) 0f else (0.1f + 0.48f * s(y)) * (tri(around(phi, 14f)) - 0.5f) },
            hem = { phi -> 0.30f * (tri(around(phi, 14f)) - 0.5f) },
            carve = { x, y, z -> z < -1.2f && y > slitTop && abs(x) < slit(y) },
        )
        return finish(p, SkirtLook(9.8f, 0.70f, 0.8f, 0.25f, 0.03f, 0.015f, 0.9f, 0.7f))
    }

    private fun tutu(): SkirtModel {
        val yBand = 9.8f
        val yHem = 13.9f
        fun s(y: Float) = ((y - yBand) / (yHem - yBand)).coerceIn(0f, 1f)
        val p = Profile(
            "skirts/tutu", BAND_TOP, yHem, 10,
            a = { y, _ -> if (y < yBand) BAND_A else 5.2f + 3.7f * s(y).pow(0.65f) },
            b = { y, _ -> if (y < yBand) BAND_B else 3.2f + 4.4f * s(y).pow(0.65f) },
            n = { y -> if (y < yBand) 3.4f else 2.5f },
            offset = { y, phi -> if (y < yBand) 0f else (0.15f + 0.45f * s(y)) * (tri(around(phi, 26f)) - 0.5f) },
            hem = { phi -> 0.25f * (tri(around(phi, 26f)) - 0.5f) },
            kind = CosmeticRig.Kind.TRANSLUCENT,
        )
        return finish(p, SkirtLook(10.0f, 0.40f, 3.5f, 0.55f, 0.08f, 0.05f, 0f, 0.25f))
    }

    private fun kilt(): SkirtModel {
        val yBand = 9.5f
        val yHem = 16.0f
        fun s(y: Float) = ((y - yBand) / (yHem - yBand)).coerceIn(0f, 1f)
        val p = Profile(
            "skirts/kilt", BAND_TOP, yHem, 12,
            a = { y, _ -> if (y < yBand) BAND_A else 4.95f + 1.9f * s(y).pow(0.9f) },
            b = { y, _ -> if (y < yBand) BAND_B else 2.95f + 1.6f * s(y).pow(0.9f) },
            n = { y -> 3.4f - 0.5f * s(y) },
            offset = { y, phi -> if (y < yBand) 0f else (0.16f + 0.26f * s(y)) * (tri(around(phi, 12f)) - 0.5f) },
            hem = { phi -> 0.16f * (tri(around(phi, 12f)) - 0.5f) },
        )
        return finish(p, SkirtLook(9.5f, 0.62f, 3.5f, 0.3f, 0.03f, 0.015f, 0f, 0.3f))
    }

    private fun maid(): SkirtModel {
        val yBand = 9.5f
        val yHem = 16.0f
        fun s(y: Float) = ((y - yBand) / (yHem - yBand)).coerceIn(0f, 1f)
        fun bell(y: Float) = 1f - (1f - s(y)).pow(1.7f)
        val p = Profile(
            "skirts/maid", BAND_TOP, yHem, 14,
            a = { y, _ -> if (y < yBand) BAND_A else 4.95f + 3.3f * bell(y) },
            b = { y, _ -> if (y < yBand) BAND_B else 2.95f + 2.9f * bell(y) },
            n = { y -> 3.2f - 0.7f * s(y) },
            offset = { y, phi ->
                val front = abs(phi + PI_F / 2f) < 0.65f
                if (y < yBand || front) 0f else (0.18f + 0.42f * s(y)) * (tri(around(phi, 14f)) - 0.5f)
            },
            hem = { phi -> 0.22f * (tri(around(phi, 24f)) - 0.5f) },
        )
        return finish(p, SkirtLook(9.5f, 0.62f, 3.5f, 0.5f, 0.05f, 0.03f, 0f, 0.35f))
    }
}
