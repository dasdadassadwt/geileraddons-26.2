package geiler.addons.client.cosmetics

import kotlin.math.pow
import kotlin.math.sqrt

/**
 * UV-mapped quad geometry for smooth, high-resolution cosmetics (flat-plane wings, textured capes/cloaks,
 * custom capes, and smooth curved skirts). Pure JVM math, shared by the in-game render layer, the menu
 * card software rasterizer and the offline previews.
 *
 * Layout per quad `q` (0 until [quadCount]):
 * - [positions]: 4 corners * 3 floats (12 floats per quad), in model pixels (1/16 block)
 * - [uvs]: 4 corners * 2 floats (8 floats per quad), normalized [0, 1]
 * - [normals]: 3 floats per quad (unit surface normal)
 */
class TexturedMesh(
    @JvmField val positions: FloatArray,
    @JvmField val uvs: FloatArray,
    @JvmField val normals: FloatArray,
    @JvmField val textureKey: String,
    @JvmField val tintMode: TintMode = TintMode.FULL_COLOR,
    /** When true, [positions] and [normals] are deformed per-frame (skirts); normals recomputed on warp. */
    @JvmField val dynamic: Boolean = false,
) {
    /** How [textureKey] is resolved and tinted when drawn. */
    enum class TintMode {
        /** Bundled full-color PNG; drawn as-is (vertex tint white unless overridden). */
        FULL_COLOR,
        /** Bundled full-color PNG modulated by the player's primary color when custom colors are enabled. */
        FULL_TINTABLE,
        /** Dual-channel composited surface (`<key>_c0.png`, `<key>_c1.png`, optional `<key>_fixed.png`). */
        COMPOSITE_DUAL,
        /** Single greyscale/alpha PNG multiplied by primary [CosmeticPiece.color]. */
        TINT_C0,
        /** Single greyscale/alpha PNG multiplied by secondary [CosmeticPiece.color2]. */
        TINT_C1,
        /** White alpha wireframe PNG multiplied by [CosmeticRig.Placement.tintOverride] (HSV chroma cycle). */
        CHROMA,
        /** Runtime custom cape surface backed by [CustomCapeStore]. */
        CUSTOM_CAPE,
    }

    fun quadCount(): Int = positions.size / 12

    fun copyForWarp(): TexturedMesh =
        TexturedMesh(positions.copyOf(), uvs, normals.copyOf(), textureKey, tintMode, dynamic = true)

    /** Recomputes unit normals from the current [positions] after a per-frame vertex warp (skirts). */
    fun recomputeNormals() {
        val count = quadCount()
        for (q in 0 until count) {
            val b = q * 12
            val ax = positions[b + 3] - positions[b]
            val ay = positions[b + 4] - positions[b + 1]
            val az = positions[b + 5] - positions[b + 2]
            val bx = positions[b + 9] - positions[b]
            val by = positions[b + 10] - positions[b + 1]
            val bz = positions[b + 11] - positions[b + 2]
            var nx = ay * bz - az * by
            var ny = az * bx - ax * bz
            var nz = ax * by - ay * bx
            val len = sqrt(nx * nx + ny * ny + nz * nz)
            if (len > 1e-5f) {
                nx /= len; ny /= len; nz /= len
            } else {
                nx = 0f; ny = 0f; nz = 1f
            }
            val nb = q * 3
            normals[nb] = nx; normals[nb + 1] = ny; normals[nb + 2] = nz
        }
    }

    companion object {
        /**
         * Builds a sleek Badlion-style flat curved wing panel in the wing's local frame (left side:
         * +x grows outward from spine, +y grows down, +z bows gently backward toward the tip).
         *
         * Uses [cols] horizontal strips so the flat plane curves naturally without any voxel thickness.
         */
        @JvmStatic
        @JvmOverloads
        fun flatWingPanel(
            textureKey: String,
            tintMode: TintMode,
            width: Float = 22f,
            height: Float = 22f,
            rootY: Float = 7f,
            bowZ: Float = 2.6f,
            zOffset: Float = 0f,
            cols: Int = 5,
            uStart: Float = 0f,
            uEnd: Float = 1f,
            vStart: Float = 0f,
            vEnd: Float = 1f,
        ): TexturedMesh {
            val positions = FloatArray(cols * 12)
            val uvs = FloatArray(cols * 8)
            val normals = FloatArray(cols * 3)
            val yTop = -rootY
            val yBot = height - rootY
            for (c in 0 until cols) {
                val t0 = c / cols.toFloat()
                val t1 = (c + 1) / cols.toFloat()
                val x0 = t0 * width
                val x1 = t1 * width
                val z0 = zOffset + bowZ * t0.pow(1.45f)
                val z1 = zOffset + bowZ * t1.pow(1.45f)
                val u0 = uStart + (uEnd - uStart) * t0
                val u1 = uStart + (uEnd - uStart) * t1

                val p = c * 12
                // Quad corners: top-left, top-right, bottom-right, bottom-left
                positions[p] = x0; positions[p + 1] = yTop; positions[p + 2] = z0
                positions[p + 3] = x1; positions[p + 4] = yTop; positions[p + 5] = z1
                positions[p + 6] = x1; positions[p + 7] = yBot; positions[p + 8] = z1
                positions[p + 9] = x0; positions[p + 10] = yBot; positions[p + 11] = z0

                val uv = c * 8
                uvs[uv] = u0; uvs[uv + 1] = vStart
                uvs[uv + 2] = u1; uvs[uv + 3] = vStart
                uvs[uv + 4] = u1; uvs[uv + 5] = vEnd
                uvs[uv + 6] = u0; uvs[uv + 7] = vEnd

                val dx = x1 - x0
                val dz = z1 - z0
                val len = sqrt(dx * dx + dz * dz).coerceAtLeast(1e-4f)
                val n = c * 3
                // Outward-facing normal toward the back (+z)
                normals[n] = -dz / len
                normals[n + 1] = 0f
                normals[n + 2] = dx / len
            }
            return TexturedMesh(positions, uvs, normals, textureKey, tintMode)
        }

        /**
         * Builds a vanilla-proportioned smooth 10 x 16 x 1 pixel cape box in CapeRig's local frame
         * (x in [-5, +5], y in [0, 16], z in [-1, 0], where z = -1 is the outer back-facing surface
         * because CapeRig rotates the cape by 180 degrees around Y).
         */
        @JvmStatic
        @JvmOverloads
        fun capeBox(
            textureKey: String,
            tintMode: TintMode,
            width: Float = 10f,
            height: Float = 16f,
            depth: Float = 1f,
            stackedLining: Boolean = false,
        ): TexturedMesh {
            val hw = width / 2f
            // A stacked texture (custom capes) keeps the outer face in its top half and the lining in its bottom half.
            val vo = if (stackedLining) 0.5f else 1f
            val vi0 = if (stackedLining) 0.5f else 0f
            val zOut = -depth
            val zIn = 0f
            val pos = ArrayList<Float>(6 * 12)
            val uvs = ArrayList<Float>(6 * 8)
            val nrm = ArrayList<Float>(6 * 3)

            fun quad(
                x0: Float, y0: Float, z0: Float, u0: Float, v0: Float,
                x1: Float, y1: Float, z1: Float, u1: Float, v1: Float,
                x2: Float, y2: Float, z2: Float, u2: Float, v2: Float,
                x3: Float, y3: Float, z3: Float, u3: Float, v3: Float,
                nx: Float, ny: Float, nz: Float,
            ) {
                pos.add(x0); pos.add(y0); pos.add(z0)
                pos.add(x1); pos.add(y1); pos.add(z1)
                pos.add(x2); pos.add(y2); pos.add(z2)
                pos.add(x3); pos.add(y3); pos.add(z3)
                uvs.add(u0); uvs.add(v0)
                uvs.add(u1); uvs.add(v1)
                uvs.add(u2); uvs.add(v2)
                uvs.add(u3); uvs.add(v3)
                nrm.add(nx); nrm.add(ny); nrm.add(nz)
            }

            // Outer visible face (z = -1, faces -z in cape-local space -> +z behind player after 180 deg Y rot).
            // Looking from behind the player, left edge of cape is +hw and right edge is -hw, so u=0 at -hw..u=1 at +hw?
            // Check: rotateY(180) maps local (+x, y, -z) -> body (-x, y, +z).
            // In body space, viewer behind player sees player's left (+x) on the LEFT of screen, right (-x) on RIGHT.
            // Wait: in Minecraft model space +x is player's left; looking from behind (+z toward -z), player's left (+x)
            // is on the LEFT side of the screen -> in cape-local (rotated 180 Y), that's local -x!
            // Therefore u=0 is at x = -hw and u=1 is at x = +hw (matches CapeRig's old x - WIDTH/2 orientation!).
            quad(
                -hw, 0f, zOut, 0f, 0f,
                hw, 0f, zOut, 1f, 0f,
                hw, height, zOut, 1f, vo,
                -hw, height, zOut, 0f, vo,
                0f, 0f, -1f,
            )
            // Inner face (z = 0, mirrored horizontally so artwork matches from inside)
            quad(
                hw, 0f, zIn, 0f, vi0,
                -hw, 0f, zIn, 1f, vi0,
                -hw, height, zIn, 1f, 1f,
                hw, height, zIn, 0f, 1f,
                0f, 0f, 1f,
            )
            // Thin 1 px edges sampled cleanly from the border pixels of the texture
            val e = 0.015f
            // Left rim (x = -hw)
            quad(
                -hw, 0f, zIn, 0f, 0f,
                -hw, 0f, zOut, e, 0f,
                -hw, height, zOut, e, vo,
                -hw, height, zIn, 0f, vo,
                -1f, 0f, 0f,
            )
            // Right rim (x = +hw)
            quad(
                hw, 0f, zOut, 1f - e, 0f,
                hw, 0f, zIn, 1f, 0f,
                hw, height, zIn, 1f, vo,
                hw, height, zOut, 1f - e, vo,
                1f, 0f, 0f,
            )
            // Top rim (y = 0)
            quad(
                -hw, 0f, zIn, 0f, 0f,
                hw, 0f, zIn, 1f, 0f,
                hw, 0f, zOut, 1f, e * vo,
                -hw, 0f, zOut, 0f, e * vo,
                0f, -1f, 0f,
            )
            // Bottom rim (y = height)
            quad(
                -hw, height, zOut, 0f, (1f - e) * vo,
                hw, height, zOut, 1f, (1f - e) * vo,
                hw, height, zIn, 1f, vo,
                -hw, height, zIn, 0f, vo,
                0f, 1f, 0f,
            )
            return TexturedMesh(pos.toFloatArray(), uvs.toFloatArray(), nrm.toFloatArray(), textureKey, tintMode)
        }

        /** Single outer overlay quad sitting 0.06 px proud of the cape face for emissive glow layers. */
        @JvmStatic
        @JvmOverloads
        fun capeOverlay(
            textureKey: String,
            tintMode: TintMode,
            width: Float = 10f,
            height: Float = 16f,
            zOffset: Float = -1.06f,
        ): TexturedMesh {
            val hw = width / 2f
            val positions = floatArrayOf(
                -hw, 0f, zOffset,
                hw, 0f, zOffset,
                hw, height, zOffset,
                -hw, height, zOffset,
            )
            val uvs = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
            val normals = floatArrayOf(0f, 0f, -1f)
            return TexturedMesh(positions, uvs, normals, textureKey, tintMode)
        }

        /** Smooth HSV -> RGB (0xRRGGBB) helper for Chroma Wings. */
        @JvmStatic
        fun hsvToRgb(hue: Float, saturation: Float = 0.92f, value: Float = 1f): Int {
            val h = ((hue % 1f) + 1f) % 1f * 6f
            val i = h.toInt() % 6
            val f = h - h.toInt()
            val p = value * (1f - saturation)
            val q = value * (1f - f * saturation)
            val t = value * (1f - (1f - f) * saturation)
            val (r, g, b) = when (i) {
                0 -> Triple(value, t, p)
                1 -> Triple(q, value, p)
                2 -> Triple(p, value, t)
                3 -> Triple(p, q, value)
                4 -> Triple(t, p, value)
                else -> Triple(value, p, q)
            }
            return (((r * 255f).toInt().coerceIn(0, 255)) shl 16) or
                (((g * 255f).toInt().coerceIn(0, 255)) shl 8) or
                ((b * 255f).toInt().coerceIn(0, 255))
        }
    }
}
