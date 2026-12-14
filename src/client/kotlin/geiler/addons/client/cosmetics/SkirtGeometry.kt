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
    /** Height (pixels) where leg-swing follow reaches 100%; negative uses the model's [SkirtModel.yHem]. */
    @JvmField val yFollowFull: Float = -1f,
)

/**
 * A baked smooth cloth skirt or dress in rest pose: one UV-mapped parametric [TexturedMesh],
 * plus the per-row outer dimensions ([rowA], [rowB]) from [SkirtGeometry.ROW0] so the garment follows a body shape.
 */
class SkirtModel(
    @JvmField val mesh: TexturedMesh,
    @JvmField val rowA: FloatArray,
    @JvmField val rowB: FloatArray,
    @JvmField val yHem: Float,
    @JvmField val look: SkirtLook,
    @JvmField val kind: CosmeticRig.Kind = CosmeticRig.Kind.SOLID,
    /** True for full-torso garments (e.g. Wedding Dress) whose bodice also adapts to chest/bust and belly. */
    @JvmField val fullTorso: Boolean = false,
)

/**
 * Smooth parametric cloth skirt meshes (replacing the old half-pixel voxel shells).
 * Each skirt is generated directly as a clean curved tubular quad grid (`48 x 12..14` smooth quads) around
 * a rounded-rectangle superellipse profile, mapped onto crisp 256x128 dual-channel cloth textures (`skirts/<id>`).
 * Local frame: the player's body (pixels, y down, z back).
 */
object SkirtGeometry {
    /** First row (half pixels) of the per-row tables, i.e. y = 0 (shoulders) through y = 33.5. */
    const val ROW0 = 0
    const val ROWS = 68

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
        CosmeticStyle.WEDDING_DRESS -> weddingDress()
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

    // ---- Wedding Dress: halter plunging V-neck, diamond open back, fitted waist & mermaid flare ---

    private fun smooth(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }

    private fun weddingDress(): SkirtModel {
        val yHem = 23.6f
        val yArmhole = 3.8f
        val yWaistSeam = 7.5f
        val yCollarBot = 0.85f
        val yVPoint = 5.6f
        val yBackPeak = 4.4f
        val yBackPoint = 7.4f

        fun dressA(y: Float): Float = when {
            y <= yWaistSeam -> 4.32f
            y <= 8.5f -> lerp(4.32f, 4.35f, (y - yWaistSeam) / (8.5f - yWaistSeam))
            y <= 11.8f -> lerp(4.35f, 4.86f, smooth((y - 8.5f) / 3.3f))
            y <= 16.2f -> lerp(4.86f, 4.65f, smooth((y - 11.8f) / 4.4f))
            else -> 4.65f + 2.95f * ((y - 16.2f) / (yHem - 16.2f)).coerceIn(0f, 1f).pow(1.12f)
        }

        fun dressB(y: Float, phi: Float): Float {
            val base = when {
                y <= yWaistSeam -> 2.40f
                y <= 8.5f -> lerp(2.40f, 2.42f, (y - yWaistSeam) / (8.5f - yWaistSeam))
                y <= 11.8f -> lerp(2.42f, 2.90f, smooth((y - 8.5f) / 3.3f))
                y <= 16.2f -> lerp(2.90f, 3.12f, smooth((y - 11.8f) / 4.4f))
                else -> 3.12f + 1.85f * ((y - 16.2f) / (yHem - 16.2f)).coerceIn(0f, 1f).pow(1.10f)
            }
            // Subtle mermaid train sweeps further out at the back below the knees.
            val back = sin(phi).coerceAtLeast(0f)
            val train = if (y <= 16.2f) 0f else 1.15f * back * ((y - 16.2f) / (yHem - 16.2f)).coerceIn(0f, 1f).pow(1.18f)
            return base + train
        }

        fun dressN(y: Float): Float = when {
            y <= yWaistSeam -> 6.0f
            y <= 11.8f -> lerp(6.0f, 3.0f, smooth((y - yWaistSeam) / (11.8f - yWaistSeam)))
            y <= 16.2f -> lerp(3.0f, 2.6f, smooth((y - 11.8f) / 4.4f))
            else -> lerp(2.6f, 2.15f, ((y - 16.2f) / (yHem - 16.2f)).coerceIn(0f, 1f))
        }

        /** Subtle rest-pose bust sculpt on front bodice (chest=0 still looks tailored; chest>0 expands in SkirtRig). */
        fun restBustOffset(x: Float, y: Float, z: Float): Float {
            if (z >= 0f || y < 0.8f || y > 6.8f) return 0f
            val dy = (y - 3.6f) / 1.75f
            val dx = (abs(x) - 2.15f) / 1.75f
            val cup = kotlin.math.exp(-(dy * dy + dx * dx * 0.55f))
            val front = (-z / 2.40f).coerceIn(0f, 1f)
            return 0.36f * cup * front * front
        }

        /** Architectural mermaid-flare ridges radiating from knees to floor (matches low-poly gown facets). */
        fun flareFold(y: Float, phi: Float): Float {
            if (y <= 16.0f) return 0f
            val t = ((y - 16.0f) / (yHem - 16.0f)).coerceIn(0f, 1f)
            return 0.44f * t.pow(1.15f) * cos(8f * (phi + PI_F / 2f))
        }

        fun surfacePoint(y: Float, phi: Float): FloatArray {
            val ea = dressA(y)
            val eb = dressB(y, phi)
            val expN = dressN(y)
            val c = cos(phi)
            val s = sin(phi)
            val denom = (abs(c).pow(expN) + abs(s).pow(expN)).pow(1f / expN).coerceAtLeast(1e-4f)
            val bx = ea * c / denom
            val bz = eb * s / denom
            val fold = flareFold(y, phi)
            var px = bx
            var pz = bz
            if (fold != 0f) {
                val len = sqrt(bx * bx + bz * bz).coerceAtLeast(1e-4f)
                px += bx / len * fold
                pz += bz / len * fold
            }
            pz -= restBustOffset(px, y, pz)
            return floatArrayOf(px, y, pz)
        }

        /** Angle on the left half [-PI/2..0] whose superellipse front point sits at x = targetX (>= 0). */
        fun frontPhiForX(y: Float, targetX: Float): Float {
            val ea = dressA(y)
            val f = (targetX / ea).coerceIn(0f, 0.999f)
            if (f <= 1e-4f) return -PI_F / 2f
            val expN = dressN(y)
            val ratio = (1f / f.pow(expN) - 1f).coerceAtLeast(0f).pow(1f / expN)
            return -kotlin.math.atan2(ratio, 1f)
        }

        /** Angle on the left half [0..+PI/2] whose superellipse back point sits at x = targetX (>= 0). */
        fun backPhiForX(y: Float, targetX: Float): Float {
            val ea = dressA(y)
            val f = (targetX / ea).coerceIn(0f, 0.999f)
            if (f <= 1e-4f) return PI_F / 2f
            val expN = dressN(y)
            val ratio = (1f / f.pow(expN) - 1f).coerceAtLeast(0f).pow(1f / expN)
            return kotlin.math.atan2(ratio, 1f)
        }

        val pos = ArrayList<Float>(1600 * 12)
        val uvs = ArrayList<Float>(1600 * 8)
        val nrm = ArrayList<Float>(1600 * 3)

        fun emitQuad(
            p0: FloatArray, u0: Float, v0: Float,
            p1: FloatArray, u1: Float, v1: Float,
            p2: FloatArray, u2: Float, v2: Float,
            p3: FloatArray, u3: Float, v3: Float,
        ) {
            pos.add(p0[0]); pos.add(p0[1]); pos.add(p0[2])
            pos.add(p1[0]); pos.add(p1[1]); pos.add(p1[2])
            pos.add(p2[0]); pos.add(p2[1]); pos.add(p2[2])
            pos.add(p3[0]); pos.add(p3[1]); pos.add(p3[2])
            uvs.add(u0); uvs.add(v0)
            uvs.add(u1); uvs.add(v1)
            uvs.add(u2); uvs.add(v2)
            uvs.add(u3); uvs.add(v3)
            nrm.add(0f); nrm.add(0f); nrm.add(1f)
        }

        fun uOfPhi(phi: Float): Float = (((phi + PI_F / 2f) / TAU) % 1f + 1f) % 1f
        fun vOfY(y: Float): Float = (y / yHem).coerceIn(0f, 1f)

        /** Emits a smooth quad grid whose rows run top-to-bottom and columns run left-to-right (outward normals). */
        fun emitGrid(grid: Array<Array<FloatArray>>, gridU: Array<FloatArray>, gridV: Array<FloatArray>, flipWinding: Boolean = false) {
            for (iv in 0 until grid.size - 1) {
                for (iu in 0 until grid[iv].size - 1) {
                    if (!flipWinding) {
                        emitQuad(
                            grid[iv][iu], gridU[iv][iu], gridV[iv][iu],
                            grid[iv + 1][iu], gridU[iv + 1][iu], gridV[iv + 1][iu],
                            grid[iv + 1][iu + 1], gridU[iv + 1][iu + 1], gridV[iv + 1][iu + 1],
                            grid[iv][iu + 1], gridU[iv][iu + 1], gridV[iv][iu + 1],
                        )
                    } else {
                        emitQuad(
                            grid[iv][iu], gridU[iv][iu], gridV[iv][iu],
                            grid[iv][iu + 1], gridU[iv][iu + 1], gridV[iv][iu + 1],
                            grid[iv + 1][iu + 1], gridU[iv + 1][iu + 1], gridV[iv + 1][iu + 1],
                            grid[iv + 1][iu], gridU[iv + 1][iu], gridV[iv + 1][iu],
                        )
                    }
                }
            }
        }

        fun mirrorX(pt: FloatArray): FloatArray = floatArrayOf(-pt[0], pt[1], pt[2])

        // 1) Lower gown: y = 7.5 .. 23.6, full 48-column tube (18 vertical rows).
        val vLower = 18
        val lowGrid = Array(vLower + 1) { Array(U_STEPS + 1) { FloatArray(3) } }
        val lowU = Array(vLower + 1) { FloatArray(U_STEPS + 1) }
        val lowV = Array(vLower + 1) { FloatArray(U_STEPS + 1) }
        for (iv in 0..vLower) {
            val y = lerp(yWaistSeam, yHem, iv / vLower.toFloat())
            val v = vOfY(y)
            for (iu in 0..U_STEPS) {
                val u = iu / U_STEPS.toFloat()
                val phi = -PI_F / 2f + u * TAU
                lowGrid[iv][iu] = surfacePoint(y, phi)
                lowU[iv][iu] = u
                lowV[iv][iu] = v
            }
        }
        emitGrid(lowGrid, lowU, lowV)

        // 2) Mid bodice wrap (left & mirrored right): y = 3.8 .. 7.5, wrapping continuously from front V-neck
        //    around the side (phi = 0) to the back diamond cutout edge, welding cleanly onto lowGrid at y = 7.5.
        val midCols = U_STEPS / 2
        val midRows = 8
        val midGridL = Array(midRows + 1) { Array(midCols + 1) { FloatArray(3) } }
        val midGridR = Array(midRows + 1) { Array(midCols + 1) { FloatArray(3) } }
        val midUL = Array(midRows + 1) { FloatArray(midCols + 1) }
        val midUR = Array(midRows + 1) { FloatArray(midCols + 1) }
        val midV = Array(midRows + 1) { FloatArray(midCols + 1) }
        for (iv in 0..midRows) {
            val y = lerp(yArmhole, yWaistSeam, iv / midRows.toFloat())
            val v = vOfY(y)
            val xFront = if (y >= yVPoint) 0f else 1.32f * (1f - y / yVPoint)
            val xBack = when {
                y <= yBackPeak -> lerp(2.50f, 2.72f, ((y - yArmhole) / (yBackPeak - yArmhole)).coerceIn(0f, 1f))
                y <= yBackPoint -> lerp(2.72f, 0f, ((y - yBackPeak) / (yBackPoint - yBackPeak)).coerceIn(0f, 1f))
                else -> 0f
            }
            val phiStart = frontPhiForX(y, xFront)
            val phiEnd = backPhiForX(y, xBack)
            for (iu in 0..midCols) {
                val t = iu / midCols.toFloat()
                // At y = yWaistSeam, phiStart = -PI/2 and phiEnd = +PI/2, matching lowGrid columns 0..24 identically.
                val phi = lerp(phiStart, phiEnd, t)
                val pt = surfacePoint(y, phi)
                midGridL[iv][iu] = pt
                midGridR[iv][iu] = mirrorX(pt)
                val uL = uOfPhi(phi)
                midUL[iv][iu] = uL
                midUR[iv][iu] = (1f - uL).coerceIn(0f, 1f)
                midV[iv][iu] = v
            }
        }
        emitGrid(midGridL, midUL, midV, flipWinding = false)
        emitGrid(midGridR, midUR, midV, flipWinding = true)

        // 3) Upper front halter straps (left & right): y = 0.0 .. 3.8, from V-neck inner edge to armhole outer edge.
        //    Bottom row (y = 3.8) maps onto the exact front-to-side segment of midGridL[0] so the seam is watertight.
        val frontCols = 8
        val frontRows = 8
        val fGridL = Array(frontRows + 1) { Array(frontCols + 1) { FloatArray(3) } }
        val fGridR = Array(frontRows + 1) { Array(frontCols + 1) { FloatArray(3) } }
        val fUL = Array(frontRows + 1) { FloatArray(frontCols + 1) }
        val fUR = Array(frontRows + 1) { FloatArray(frontCols + 1) }
        val fV = Array(frontRows + 1) { FloatArray(frontCols + 1) }
        val armholeFrontPhiEnd = 0f
        for (iv in 0..frontRows) {
            val y = lerp(0f, yArmhole, iv / frontRows.toFloat())
            val v = vOfY(y)
            val xIn = 1.32f * (1f - y / yVPoint)
            val phiIn = frontPhiForX(y, xIn)
            val xOut = lerp(2.26f, dressA(yArmhole), smooth(y / yArmhole))
            val phiOut = if (iv == frontRows) armholeFrontPhiEnd else frontPhiForX(y, xOut)
            for (iu in 0..frontCols) {
                val phi = lerp(phiIn, phiOut, iu / frontCols.toFloat())
                val pt = surfacePoint(y, phi)
                fGridL[iv][iu] = pt
                fGridR[iv][iu] = mirrorX(pt)
                val uL = uOfPhi(phi)
                fUL[iv][iu] = uL
                fUR[iv][iu] = (1f - uL).coerceIn(0f, 1f)
                fV[iv][iu] = v
            }
        }
        emitGrid(fGridL, fUL, fV, flipWinding = false)
        emitGrid(fGridR, fUR, fV, flipWinding = true)

        // 4) Upper back angled halter straps (left & right): y = 0.85 .. 3.8, framing top half of diamond cutout.
        val backCols = 6
        val backRows = 6
        val bGridL = Array(backRows + 1) { Array(backCols + 1) { FloatArray(3) } }
        val bGridR = Array(backRows + 1) { Array(backCols + 1) { FloatArray(3) } }
        val bUL = Array(backRows + 1) { FloatArray(backCols + 1) }
        val bUR = Array(backRows + 1) { FloatArray(backCols + 1) }
        val bV = Array(backRows + 1) { FloatArray(backCols + 1) }
        for (iv in 0..backRows) {
            val ty = iv / backRows.toFloat()
            val y = lerp(yCollarBot, yArmhole, ty)
            val v = vOfY(y)
            val xIn = lerp(1.10f, 2.50f, ty)
            val xOut = lerp(2.26f, dressA(yArmhole), smooth(ty))
            val phiOut = if (iv == backRows) 0f else backPhiForX(y, xOut)
            val phiIn = backPhiForX(y, xIn)
            for (iu in 0..backCols) {
                val phi = lerp(phiOut, phiIn, iu / backCols.toFloat())
                val pt = surfacePoint(y, phi)
                bGridL[iv][iu] = pt
                bGridR[iv][iu] = mirrorX(pt)
                val uL = uOfPhi(phi)
                bUL[iv][iu] = uL
                bUR[iv][iu] = (1f - uL).coerceIn(0f, 1f)
                bV[iv][iu] = v
            }
        }
        emitGrid(bGridL, bUL, bV, flipWinding = false)
        emitGrid(bGridR, bUR, bV, flipWinding = true)

        // 5) Back nape halter collar band: y = 0.0 .. 0.85 across x in [-2.26, +2.26].
        val colCols = 10
        val colRows = 2
        val cGrid = Array(colRows + 1) { Array(colCols + 1) { FloatArray(3) } }
        val cU = Array(colRows + 1) { FloatArray(colCols + 1) }
        val cV = Array(colRows + 1) { FloatArray(colCols + 1) }
        val phiColL = backPhiForX(0f, 2.26f)
        val phiColR = PI_F - phiColL
        for (iv in 0..colRows) {
            val y = lerp(0f, yCollarBot, iv / colRows.toFloat())
            val v = vOfY(y)
            for (iu in 0..colCols) {
                val phi = lerp(phiColL, phiColR, iu / colCols.toFloat())
                cGrid[iv][iu] = surfacePoint(y, phi)
                cU[iv][iu] = uOfPhi(phi)
                cV[iv][iu] = v
            }
        }
        emitGrid(cGrid, cU, cV, flipWinding = false)

        // 6) Over-shoulder halter strap bridges (left & right): connect front strap top to back collar top over y = -0.05.
        val shCols = 4
        val shRows = 4
        val shGridL = Array(shRows + 1) { Array(shCols + 1) { FloatArray(3) } }
        val shGridR = Array(shRows + 1) { Array(shCols + 1) { FloatArray(3) } }
        val shU = Array(shRows + 1) { FloatArray(shCols + 1) }
        val shV = Array(shRows + 1) { FloatArray(shCols + 1) }
        for (ir in 0..shRows) {
            val tz = ir / shRows.toFloat()
            val yCap = -0.06f * sin(tz * PI_F)
            for (ic in 0..shCols) {
                val tx = ic / shCols.toFloat()
                val fPt = surfacePoint(0f, lerp(frontPhiForX(0f, 1.32f), frontPhiForX(0f, 2.26f), tx))
                val bPt = surfacePoint(0f, lerp(backPhiForX(0f, 1.15f), backPhiForX(0f, 2.26f), tx))
                val pt = floatArrayOf(lerp(fPt[0], bPt[0], tz), yCap, lerp(fPt[2], bPt[2], tz))
                shGridL[ir][ic] = pt
                shGridR[ir][ic] = mirrorX(pt)
                shU[ir][ic] = lerp(0.08f, 0.42f, tz)
                shV[ir][ic] = 0.015f
            }
        }
        // Front-to-back rows, inner-to-outer columns: left side normal points up (-y), right side mirrored.
        emitGrid(shGridL, shU, shV, flipWinding = true)
        emitGrid(shGridR, shU, shV, flipWinding = false)

        val mesh = TexturedMesh(
            pos.toFloatArray(), uvs.toFloatArray(), nrm.toFloatArray(),
            "skirts/wedding_dress", TexturedMesh.TintMode.COMPOSITE_DUAL, dynamic = true,
        )
        mesh.recomputeNormals()

        val rowA = FloatArray(ROWS)
        val rowB = FloatArray(ROWS)
        for (i in 0 until ROWS) {
            val y = ((ROW0 + i) * 0.5f).coerceIn(0f, yHem)
            rowA[i] = dressA(y)
            rowB[i] = dressB(y, -PI_F / 2f)
        }
        val look = SkirtLook(
            yStart = 9.8f,
            follow = 0.80f,
            blend = 2.6f,
            bounce = 0.22f,
            flare = 0.10f,
            ripple = 0.012f,
            flow = 0.35f,
            sway = 0.36f,
            yFollowFull = 16.2f,
        )
        return SkirtModel(mesh, rowA, rowB, yHem, look, CosmeticRig.Kind.SOLID, fullTorso = true)
    }
}
