package geiler.addons.client.cosmetics

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Voxel art for the broken, cyber, spiked, rune and dual halos, in half-pixel voxels. Rings lie flat in the
 * x/z plane around the origin, [RADIUS] pixels out; an angle a on a ring is the point (cos a, 0, -sin a), the
 * same direction `rotateY(a)` turns +x to, so the rig can place parts on a ring by angle. Rune glyphs, flames and
 * the wing are flat art in the x/y plane (y grows down).
 */
object HaloModels {
    private const val FINE = 0.5f
    private const val TAU = (2.0 * PI).toFloat()

    /** Ring radius in pixels (10 half-pixel voxels), the same size as the plain halo. */
    const val RADIUS = 5f

    val BROKEN_RING: VoxelMesh by lazy { brokenRing().mesh(FINE) }
    val CHIPS: List<VoxelMesh> by lazy { chips().map { it.mesh(FINE) } }

    val CYBER_RING: VoxelMesh by lazy { cyberRing().mesh(FINE) }
    val CYBER_INNER: VoxelMesh by lazy { cyberInner().mesh(FINE) }
    val CYBER_ARC: VoxelMesh by lazy { cyberArc().mesh(FINE) }

    val SPIKED_RING: VoxelMesh by lazy { spikedRing().mesh(FINE) }

    /** Rune glyphs, 5 x 7 voxels, centered on [GLYPH_CENTER_X] / [GLYPH_CENTER_Y] (pixels). */
    val GLYPHS: List<VoxelMesh> by lazy { GLYPH_ART.map { glyph(it).mesh(FINE) } }
    const val GLYPH_CENTER_X = 1.25f
    const val GLYPH_CENTER_Y = 1.75f

    /** A four-point star drawn in two crossed planes so it shows from every side; centered on the origin. */
    val SPARKLE: VoxelMesh by lazy { sparkle().mesh(FINE) }

    val DUAL_RING: VoxelMesh by lazy { dualRing().mesh(FINE) }

    /** Flame tongues standing on y = 0 and rising toward -y, in two crossed planes; three flicker frames. */
    val FLAMES: List<VoxelMesh> by lazy { (0 until 3).map { flame(it).mesh(FINE) } }

    /** A small feathered wing rooted at the origin, reaching +x and up. */
    val WING: VoxelMesh by lazy { wing().mesh(FINE) }

    /** Soft shells for the glow: a whole ring and the +x half of one. */
    val GLOW_RING: VoxelMesh by lazy { glowRing(false).mesh(FINE) }
    val GLOW_HALF: VoxelMesh by lazy { glowRing(true).mesh(FINE) }
    val GLOW_BROKEN: VoxelMesh by lazy { glowRing(false, BREAK + 0.12f).mesh(FINE) }

    /** Half the angle of the broken halo's gap, around +x. */
    const val BREAK = 0.27f

    // ---- helpers ----------------------------------------------------------------------------------------------

    private fun shadeOf(x: Int, y: Int, z: Int, base: Float, radial: Float, vertical: Float): Float =
        (base - 0.14f * vertical + 0.05f * radial + CosmeticModels.jitter(x, y, z, 0.03f)).coerceIn(0.4f, 1.25f)

    /**
     * Fills a ring of elliptical cross-section around the y axis: [radius] voxels out, [halfWidth] radially and
     * [halfHeight] vertically around y = [y0]. [paint] gets the voxel, its ring angle and its position across the
     * section (radial and vertical, -1..1) and returns a channel, or -1 to leave the voxel empty.
     */
    private fun ring(
        grid: VoxelGrid, radius: Float, halfWidth: Float, halfHeight: Float, y0: Float = 0f, base: Float = 1f,
        paint: (x: Int, y: Int, z: Int, angle: Float, radial: Float, vertical: Float) -> Int,
    ) {
        val reach = ceil(radius + halfWidth).toInt() + 1
        for (x in -reach..reach) for (z in -reach..reach) {
            for (y in floor(y0 - halfHeight).toInt() - 1..ceil(y0 + halfHeight).toInt() + 1) {
                val cx = x + 0.5f
                val cz = z + 0.5f
                val radial = (sqrt(cx * cx + cz * cz) - radius) / halfWidth
                val vertical = (y + 0.5f - y0) / halfHeight
                if (radial * radial + vertical * vertical > 1f) continue
                val channel = paint(x, y, z, atan2(-cz, cx), radial, vertical)
                if (channel >= 0) grid.set(x, y, z, channel, shadeOf(x, y, z, base, radial, vertical))
            }
        }
    }

    /** Smallest difference between two angles, in -PI..PI. */
    private fun angleTo(a: Float, b: Float): Float {
        var d = (a - b) % TAU
        if (d > PI) d -= TAU
        if (d < -PI) d += TAU
        return d
    }

    /** A cone from [base] along the unit vector [dir], [length] long and [radius] wide at the base. */
    private fun cone(grid: VoxelGrid, base: FloatArray, dir: FloatArray, length: Float, radius: Float, channel: Int) {
        val reach = ceil(length + radius).toInt() + 1
        val bx = floor(base[0]).toInt()
        val by = floor(base[1]).toInt()
        val bz = floor(base[2]).toInt()
        for (x in bx - reach..bx + reach) for (y in by - reach..by + reach) for (z in bz - reach..bz + reach) {
            val px = x + 0.5f - base[0]
            val py = y + 0.5f - base[1]
            val pz = z + 0.5f - base[2]
            val t = px * dir[0] + py * dir[1] + pz * dir[2]
            if (t < -0.5f || t > length) continue
            val ox = px - dir[0] * t
            val oy = py - dir[1] * t
            val oz = pz - dir[2] * t
            if (sqrt(ox * ox + oy * oy + oz * oz) > radius * (1f - t / length) + 0.15f) continue
            // Dark at the root, bright polished tip.
            grid.setIfEmpty(x, y, z, channel, 0.82f + 0.4f * (t / length).coerceIn(0f, 1f) - 0.08f * (oy / radius))
        }
    }

    /** Lifts the top layer of a ring band within [halfWidth] of [radius] to a bright specular streak. */
    private fun highlight(grid: VoxelGrid, radius: Float, halfWidth: Float) {
        val reach = ceil(radius + halfWidth).toInt() + 1
        for (x in -reach..reach) for (z in -reach..reach) {
            val cx = x + 0.5f
            val cz = z + 0.5f
            if (abs(sqrt(cx * cx + cz * cz) - radius + 0.3f) > halfWidth) continue
            var y = -4
            while (y < 4 && !grid.has(x, y, z)) y++
            if (y < 4) grid.set(x, y, z, 0, 1.25f)
        }
    }

    // ---- broken halo ------------------------------------------------------------------------------------------

    /** A thick gold band with a jagged gap on its +x side and two hairline cracks; darker gold inner rim. */
    private fun brokenRing(): VoxelGrid {
        val grid = VoxelGrid()
        ring(grid, 10f, 1.9f, 1.1f, base = 1.1f) { x, y, z, a, radial, vertical ->
            // The break: a gap whose edges zig-zag so it reads as snapped, not cut.
            if (abs(angleTo(a, 0f)) < BREAK + 0.03f * CosmeticModels.jitter(x, y, z, 1f)) return@ring -1
            // Hairline cracks running in from the top and from the outer edge.
            if (abs(angleTo(a, 0.62f + 0.06f * radial)) < 0.045f && vertical < 0.3f) return@ring -1
            if (abs(angleTo(a, -0.55f - 0.05f * vertical)) < 0.04f && radial > -0.1f) return@ring -1
            if (radial < -0.45f) 1 else 0
        }
        highlight(grid, 10f, 1.2f)
        return grid
    }

    private fun chips(): List<VoxelGrid> = listOf(
        VoxelGrid().apply { box(0, 0, 0, 2, 1, 2, 0, 1.12f); set(2, 0, 0, 0, 1.0f); set(0, -1, 0, 0, 1.18f) },
        VoxelGrid().apply { box(0, 0, 0, 2, 1, 1, 0, 1.1f); set(0, -1, 0, 1, 0.95f) },
        VoxelGrid().apply { set(0, 0, 0, 0, 1.15f); set(1, 0, 1, 0, 1.0f); set(0, -1, 1, 0, 1.2f) },
    )

    // ---- cyber halo -------------------------------------------------------------------------------------------

    /**
     * A flat neon band in three segments. Its color is dithered from color (around +x) to color2 (around -x), so
     * the two tints blend like a neon gradient; the band's middle is a brighter strip.
     */
    private fun cyberRing(): VoxelGrid {
        val grid = VoxelGrid()
        ring(grid, 10f, 1.6f, 0.9f, base = 1.12f) { x, y, z, a, radial, _ ->
            for (k in 0 until 3) if (abs(angleTo(a, 0.9f + k * TAU / 3f)) < 0.06f) return@ring -1
            cyberChannel(a)
        }
        return grid.also { brightenTop(it) }
    }

    /** color around +x, color2 around -x, blended in clean angular stripes (ordered dither) between them. */
    private fun cyberChannel(a: Float): Int {
        val toSecond = (((1f - cos(a)) / 2f - 0.68f) * 4.5f + 0.5f).coerceIn(0f, 1f)
        val stripe = Math.floorMod(floor(a / 0.09f).toInt(), 4)
        return if (toSecond > (stripe * 2 % 4 + stripe / 2 + 0.5f) / 4f) 1 else 0
    }

    private fun brightenTop(grid: VoxelGrid) {
        // Lift the middle of the top layer so the band has a glowing core line.
        for (x in -12..12) for (z in -12..12) {
            val cx = x + 0.5f
            val cz = z + 0.5f
            val r = sqrt(cx * cx + cz * cz)
            if (abs(r - 10f) > 0.6f || !grid.has(x, -1, z)) continue
            val a = atan2(-cz, cx)
            grid.set(x, -1, z, cyberChannel(a), 1.25f)
        }
    }

    /** A thin dashed ring just inside the band. */
    private fun cyberInner(): VoxelGrid {
        val grid = VoxelGrid()
        ring(grid, 7.4f, 0.55f, 0.5f, base = 1.2f) { _, _, _, a, _, _ -> if ((a / TAU * 7f + 7f) % 1f < 0.18f) -1 else 0 }
        return grid
    }

    /** A bracket-shaped arc outside the band: a thin span with short ticks turned inward at both ends. */
    private fun cyberArc(): VoxelGrid {
        val grid = VoxelGrid()
        ring(grid, 12.6f, 0.9f, 0.5f, base = 1.2f) { _, _, _, a, radial, _ ->
            val off = abs(a)
            when {
                off > 0.5f -> -1
                off > 0.44f -> 0
                radial > 0f -> 0
                else -> -1
            }
        }
        return grid
    }

    // ---- spiked halo ------------------------------------------------------------------------------------------

    /**
     * A dark iron ring with twelve thorns leaning outward and a little up, long and short in turn.
     * The underside rim is color2, where the glow catches it.
     */
    private fun spikedRing(): VoxelGrid {
        val grid = VoxelGrid()
        ring(grid, 10f, 2.2f, 1.7f, base = 1.0f) { _, _, _, _, radial, vertical ->
            if (vertical > 0.55f && radial * radial + vertical * vertical > 0.7f) 1 else 0
        }
        highlight(grid, 10f, 0.5f)
        for (i in 0 until 12) {
            val a = i * TAU / 12f + 0.13f
            val c = cos(a)
            val s = -sin(a)
            cone(grid, floatArrayOf(c * 11.4f, -0.3f, s * 11.4f), norm(c, -0.18f, s), if (i % 2 == 0) 6.5f else 4.8f, 1.9f, 0)
        }
        return grid
    }

    private fun norm(x: Float, y: Float, z: Float): FloatArray {
        val l = sqrt(x * x + y * y + z * z)
        return floatArrayOf(x / l, y / l, z / l)
    }

    // ---- orbiting runes ---------------------------------------------------------------------------------------

    private val GLYPH_ART = listOf(
        arrayOf("#....", "#.#..", "##..#", "#.##.", "##...", "#....", "#...."),
        arrayOf("#.#.#", "#.#.#", ".###.", "..#..", "..#..", "..#..", "..#.."),
        arrayOf("..#..", ".#.#.", "#...#", ".#.#.", "..#..", ".#.#.", "#...#"),
        arrayOf("#...#", "##.##", "#.#.#", "#.#.#", "#.#.#", "##.##", "#...#"),
        arrayOf("#....", "#....", "##...", "#.#..", "##...", "#....", "#...."),
        arrayOf("..#..", ".###.", "#.#.#", "..#..", "..#..", "..#..", "..#.."),
    )

    private fun glyph(art: Array<String>): VoxelGrid {
        val grid = VoxelGrid()
        for ((y, row) in art.withIndex()) for ((x, c) in row.withIndex()) {
            if (c != '#') continue
            grid.set(x, y, 0, 0, 1.2f + CosmeticModels.jitter(x, y, 0, 0.04f))
        }
        return grid
    }

    private fun sparkle(): VoxelGrid {
        val grid = VoxelGrid()
        for (u in -4..4) for (v in -4..4) {
            val arm = (u == 0 && abs(v) <= 4) || (v == 0 && abs(u) <= 4) || abs(u) + abs(v) <= 1
            if (!arm) continue
            val shade = 1.25f - 0.07f * max(abs(u), abs(v))
            grid.set(u, v, 0, 0, shade)
            grid.set(0, v, u, 0, shade)
        }
        return grid
    }

    // ---- dual halo --------------------------------------------------------------------------------------------

    /** Gold (color) on the -x half and dark crimson (color2) with a black edge on the +x half. */
    private fun dualRing(): VoxelGrid {
        val grid = VoxelGrid()
        val edge = grid.fixed(0x1A0709)
        ring(grid, 10f, 1.9f, 1.3f, base = 1.06f) { _, _, _, a, radial, vertical ->
            if (abs(abs(a) - PI.toFloat() / 2f) < 0.035f) return@ring -1
            when {
                cos(a) < 0f -> 0
                radial * radial + vertical * vertical > 0.85f -> edge
                else -> 1
            }
        }
        return grid
    }

    /** One frame of a fire: a tall tongue with two shorter side tongues, outlined dark low down, brightest at the tips. */
    private fun flame(frame: Int): VoxelGrid {
        val grid = VoxelGrid()
        val edge = grid.fixed(0x1C0507)
        val phase = frame * 2.1f
        val tall = 10f + frame % 2 * 1.5f
        fun inside(u: Int, h: Int): Boolean {
            val hu = u + 0.5f
            val hh = h + 0.5f
            fun tongue(height: Float, width: Float, offset: Float, lean: Float): Boolean {
                if (hh > height) return false
                val f = hh / height
                val center = offset + sin(f * 3.4f + phase) * 0.9f * f + lean * f
                return abs(hu - center) <= width * (1f - f).pow(0.75f)
            }
            return tongue(tall, 3.1f, 0f, 0.4f) ||
                tongue(6.5f - frame * 0.6f, 1.7f, -2.3f, -1.4f) ||
                tongue(5.5f + frame * 0.7f, 1.6f, 2.4f, 1.3f)
        }
        for (h in 0 until 13) for (u in -6..6) {
            if (!inside(u, h)) continue
            // Dark outline on the lower sides only; the tips burn bright.
            val border = h < tall * 0.45f && (!inside(u - 1, h) || !inside(u + 1, h))
            val shade = (0.95f + 0.3f * h / tall - 0.03f * abs(u)).coerceIn(0.7f, 1.25f)
            val channel = if (border) edge else 1
            grid.set(u, -h - 1, 0, channel, shade)
            grid.set(0, -h - 1, u, channel, shade)
        }
        return grid
    }

    /** Four cream feathers fanning out and up from the root, widening to rounded tips, edged in the gold of color. */
    private fun wing(): VoxelGrid {
        val grid = VoxelGrid()
        val cream = grid.fixed(0xFFF4DA)
        for (k in 0 until 4) {
            val angle = 0.4f + k * 0.33f
            val length = 13f - k * 1.8f
            val dx = cos(angle)
            val dy = -sin(angle)
            for (x in -2..15) for (y in -14..3) {
                val px = x + 0.5f
                val py = y + 0.5f
                val t = (px * dx + py * dy).coerceIn(0f, length)
                val ox = px - dx * t
                val oy = py - dy * t
                val width = 1.3f + 1.3f * (t / length)
                val d = sqrt(ox * ox + oy * oy)
                if (d > width) continue
                val rim = d > width - 0.9f && oy > 0f
                for (z in -1..0) grid.setIfEmpty(x, y, z, if (rim) 0 else cream, 1.12f - k * 0.04f + CosmeticModels.jitter(x, y, z, 0.03f))
            }
        }
        grid.ball(1.5f, -1f, -0.5f, 1.9f, cream, 1.15f)
        return grid
    }

    // ---- glow -------------------------------------------------------------------------------------------------

    private fun glowRing(half: Boolean, gap: Float = 0f): VoxelGrid {
        val grid = VoxelGrid()
        ring(grid, 10f, 2.9f, 1.9f) { _, _, _, a, _, _ -> if ((half && cos(a) < 0f) || abs(a) < gap) -1 else 0 }
        return grid
    }
}
