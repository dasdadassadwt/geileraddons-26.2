package geiler.addons.client.cosmetics

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Voxel art for Pizza on a Stick (HAT slot): a headband with a metal clamp on the forehead, a jointed wooden rod,
 * a rope string and a pepperoni slice. Every part keeps fixed colors (owner choice). Quarter-pixel voxels: one
 * voxel is 0.25 model pixels. Model space: y down, -z forward (the face), +x the player's left.
 */
object PizzaRodModels {
    const val VOXEL = 0.25f

    /** Rod segment length in pixels and the per-segment voxel thickness, base first. */
    const val SEGMENT_LENGTH = 2.1f
    private val SEGMENT_THICKNESS = intArrayOf(6, 4, 4, 4, 4, 4, 4, 4)
    val SEGMENT_COUNT = SEGMENT_THICKNESS.size

    /** Where the rod leaves the clamp socket (head frame, pixels). */
    const val ROD_BASE_Y = -9f
    const val ROD_BASE_Z = -3.25f

    /** Length of the [STRING] mesh in pixels before it is stretched to the live string length. */
    const val STRING_MESH_LENGTH = 4f
    /** Length of the [DRIP] mesh in pixels before it is stretched. */
    const val DRIP_MESH_LENGTH = 1f

    /** Slice outline (slice frame, voxels): crust from the hang point down, tip at [TIP_Y]. */
    private const val BODY_TOP = 12
    const val TIP_Y = 42
    private const val HALF_WIDTH = 13.6f

    // ---- palette ---------------------------------------------------------------------------------
    private const val CRUST = 0xD38B3C
    private const val CRUST_LIGHT = 0xE9AE57
    private const val CRUST_DARK = 0xA8622A
    private const val CRUST_BURNT = 0x7A431F
    private const val DOUGH = 0xE4B36A
    private const val DOUGH_SPOT = 0xB4752E
    private const val SAUCE = 0xC9361F
    private const val SAUCE_DARK = 0x9C2416
    private const val CHEESE = 0xF7C846
    private const val CHEESE_LIGHT = 0xFCE38E
    private const val CHEESE_MELT = 0xF2A73A
    private const val CHEESE_TOAST = 0xD9862C
    private const val PEPPERONI = 0xC92F22
    private const val PEPPERONI_DARK = 0xA2231C
    private const val PEPPERONI_FAT = 0xD9584A
    private const val ROPE = 0xDDC89D
    private const val ROPE_DARK = 0xB19B6F
    private const val WOOD = 0x8E5B2C
    private const val WOOD_DARK = 0x6B4220
    private const val WOOD_LIGHT = 0xA56D38
    private const val WRAP = 0x2A2421
    private const val WRAP_LIGHT = 0x48403B
    private const val BAND = 0x222226
    private const val BAND_STITCH = 0x3D3D44
    private const val METAL = 0x8D9198
    private const val METAL_DARK = 0x5C6066
    private const val METAL_LIGHT = 0xBDC1C7
    private const val SWEAT = 0x8ED4F7
    private const val SWEAT_LIGHT = 0xEAF8FF

    /** Stable per-voxel noise in [0, 1). */
    private fun noise(x: Int, y: Int, z: Int, salt: Int): Float {
        var h = x * 374761393 + y * 668265263 + z * 2147483647 + salt * 1274126177
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0xFFFF) / 65536f
    }

    /** Ragged half-width of the slice body at voxel row [y] (melted edges, not a ruler triangle). */
    @JvmStatic
    fun halfWidth(y: Int): Float {
        val cy = y + 0.5f
        val straight = HALF_WIDTH * (TIP_Y - cy) / (TIP_Y - BODY_TOP)
        return straight + 0.45f * sin(cy * 0.83f + 0.4f) + 0.3f * sin(cy * 2.1f)
    }

    // ---- slice -------------------------------------------------------------------------------------

    /** Slice frame: origin at the knot where the string ends, y down, toppings toward -z. */
    @JvmField
    val SLICE: VoxelMesh = slice().mesh(VOXEL)

    private fun slice(): VoxelGrid {
        val g = VoxelGrid()
        fun c(rgb: Int) = g.fixed(rgb)
        // Body: two dough layers at the back, sauce, then cheese on the front with toasted spots and bubbles.
        for (y in BODY_TOP until TIP_Y) {
            val hw = halfWidth(y)
            for (x in -16 until 16) {
                val cx = x + 0.5f
                if (abs(cx) > hw) continue
                val edge = hw - abs(cx)
                val n = noise(x, y, 0, 1)
                g.set(x, y, 1, c(if (n < 0.1f) DOUGH_SPOT else DOUGH), 0.92f + n * 0.12f)
                g.set(x, y, 0, c(DOUGH), 0.95f)
                val cheeseEdge = 1.3f + noise(x / 2, y / 2, 0, 2) * 1.4f
                val covered = edge >= cheeseEdge && y >= BODY_TOP + 2
                g.set(x, y, -1, c(if (n > 0.8f) SAUCE_DARK else SAUCE), 0.95f + n * 0.1f)
                if (!covered) continue
                val toast = sin(cx * 0.71f + 1.3f) * sin(y * 0.57f + cx * 0.31f)
                val m = noise(x, y, -2, 3)
                val color = when {
                    toast > 0.8f -> CHEESE_TOAST
                    toast > 0.62f || m > 0.86f -> CHEESE_MELT
                    m < 0.17f -> CHEESE_LIGHT
                    else -> CHEESE
                }
                g.set(x, y, -2, c(color), 0.94f + m * 0.1f)
                if (noise(x, y, -3, 4) < 0.05f && edge > 2.5f) g.set(x, y, -3, c(CHEESE_LIGHT), 1.05f)
            }
        }
        pepperoni(g, -1.45f, 4.85f, 1.0f)
        pepperoni(g, 1.45f, 4.6f, 1.0f)
        pepperoni(g, -0.05f, 6.5f, 0.95f)
        pepperoni(g, 0.55f, 8.05f, 0.65f)
        pepperoni(g, -0.85f, 7.7f, 0.55f)
        // Static cheese drips hanging off the edges and the tip.
        drip(g, 5.6f, -1, 1.3f)
        drip(g, 7.1f, 1, 1.7f)
        drip(g, 8.7f, -1, 1.0f)
        drip(g, 9.4f, 1, 0.8f)
        tipDrip(g)
        crust(g)
        rope(g)
        return g
    }

    /** A cupped pepperoni at ([px], [py]) pixels with radius [pr]: dark raised rim, fat flecks, a little cheese over it. */
    private fun pepperoni(g: VoxelGrid, px: Float, py: Float, pr: Float) {
        val cx0 = px * 4f
        val cy0 = py * 4f
        val r = pr * 4f
        for (x in floor(cx0 - r).toInt()..floor(cx0 + r).toInt()) {
            for (y in floor(cy0 - r).toInt()..floor(cy0 + r).toInt()) {
                val dx = x + 0.5f - cx0
                val dy = y + 0.5f - cy0
                val d = sqrt(dx * dx + dy * dy)
                if (d > r || y < BODY_TOP || y >= TIP_Y) continue
                if (abs(x + 0.5f) > halfWidth(y) + 0.8f) continue
                val n = noise(x, y, 7, 5)
                val rim = d > r - 1.1f
                if (rim && noise(x, y, 8, 6) < 0.14f) {
                    g.set(x, y, -3, g.fixed(CHEESE_LIGHT), 1f) // cheese melted over the edge
                    continue
                }
                val color = when {
                    rim -> PEPPERONI_DARK
                    n < 0.13f -> PEPPERONI_FAT
                    n > 0.9f -> PEPPERONI_DARK
                    else -> PEPPERONI
                }
                g.set(x, y, -3, g.fixed(color), 0.93f + n * 0.12f)
                if (rim && n < 0.45f) g.set(x, y, -4, g.fixed(PEPPERONI_DARK), 0.9f) // cupped rim
            }
        }
    }

    /** A cheese strand from the edge at [py] pixels on [side], hanging straight down [length] pixels to a bulb. */
    private fun drip(g: VoxelGrid, py: Float, side: Int, length: Float) {
        val y0 = (py * 4f).toInt()
        val x = if (side > 0) floor(halfWidth(y0) - 1f).toInt() else -floor(halfWidth(y0)).toInt()
        val steps = (length * 4f).toInt()
        for (i in 0..steps) {
            val y = y0 + i
            val thick = i < steps * 0.6f
            g.setIfEmpty(x, y, -2, g.fixed(if (i % 3 == 0) CHEESE_MELT else CHEESE), 1f)
            g.setIfEmpty(x, y, -1, g.fixed(CHEESE_MELT), 0.9f)
            if (thick) g.setIfEmpty(x - side, y, -2, g.fixed(CHEESE), 0.97f)
        }
        val end = y0 + steps + 1
        g.setIfEmpty(x, end, -2, g.fixed(CHEESE_MELT), 1.05f)
        g.setIfEmpty(x, end, -1, g.fixed(CHEESE_MELT), 0.95f)
    }

    private fun tipDrip(g: VoxelGrid) {
        for (i in 0 until 6) {
            g.setIfEmpty(-1, TIP_Y + i, -2, g.fixed(if (i < 3) CHEESE else CHEESE_MELT), 1f)
            g.setIfEmpty(-1, TIP_Y + i, -1, g.fixed(CHEESE_MELT), 0.92f)
            if (i < 2) g.setIfEmpty(0, TIP_Y + i, -2, g.fixed(CHEESE), 0.97f)
        }
        g.setIfEmpty(-1, TIP_Y + 6, -2, g.fixed(CHEESE_MELT), 1.05f)
    }

    /** The crust: a bumpy golden roll, drooping a little at the ends, lighter and toasted on top. */
    private fun crust(g: VoxelGrid) {
        for (x in -16 until 16) {
            val cx = x + 0.5f
            if (abs(cx) > 15f) continue
            val end = ((15f - abs(cx)) / 2.6f).coerceIn(0.55f, 1f)
            val yc = 9f + (cx / 14f) * (cx / 14f) * 2f
            val ry = 3.4f * end
            val rz = 3.5f * end
            for (y in 3 until 15) for (z in -5 until 6) {
                val dy = (y + 0.5f - yc) / ry
                val dz = (z + 0.5f - 0.4f) / rz
                val bump = 1f + 0.16f * (noise(x / 2, y, z / 2, 9) - 0.5f) + 0.06f * sin(cx * 1.4f)
                if (dy * dy + dz * dz > bump * bump) continue
                val n = noise(x, y, z, 10)
                val color = when {
                    dy < -0.35f && n < 0.05f -> CRUST_BURNT
                    dy < -0.35f && n < 0.16f -> CRUST_DARK
                    dy < -0.2f -> if (n > 0.7f) CRUST else CRUST_LIGHT
                    dy > 0.55f -> CRUST_DARK
                    else -> if (n < 0.12f) CRUST_DARK else CRUST
                }
                g.set(x, y, z, g.fixed(color), 0.92f + n * 0.13f)
            }
        }
    }

    /** Knot under the string and two strands that tie into the crust. */
    private fun rope(g: VoxelGrid) {
        fun rope(x: Int, y: Int, z: Int) =
            g.set(x, y, z, g.fixed(if ((x + y + z) and 3 < 2) ROPE else ROPE_DARK), 1f)
        for (x in -2 until 2) for (y in 0 until 3) for (z in -2 until 2) {
            if ((x == -2 || x == 1) && (y == 0 || z == -2 || z == 1)) continue
            rope(x, y, z)
        }
        for (i in 0..6) {
            val y = 2 + i * 4 / 6 + i / 3
            val dx = 1 + i * 4 / 6
            for (z in -1 until 1) {
                rope(dx, y, z)
                rope(-1 - dx, y, z)
            }
        }
    }

    // ---- headband and clamp --------------------------------------------------------------------------

    /** Head frame: the band around the forehead and the metal clamp with its rod socket on the top front edge. */
    @JvmField
    val HEADBAND: VoxelMesh = headband().mesh(VOXEL)

    private fun headband(): VoxelGrid {
        val g = VoxelGrid()
        // Outer face at 4.75 px: the skin's hat layer sits at 4.5 px and would z-fight a band there.
        for (x in -19 until 19) for (z in -19 until 19) {
            if (x in -16 until 16 && z in -16 until 16) continue
            for (y in -25 until -20) {
                val edgeRow = y == -25 || y == -21
                val stitch = edgeRow && (x + z + y) % 3 == 0
                val fold = 0.9f + 0.1f * sin((x * 0.6f + z * 0.6f) + y * 0.2f)
                g.set(x, y, z, g.fixed(if (stitch) BAND_STITCH else BAND), fold * (if (edgeRow) 1.08f else 1f))
            }
        }
        val metal = g.fixed(METAL)
        val dark = g.fixed(METAL_DARK)
        val light = g.fixed(METAL_LIGHT)
        // Front plate over the band, with two bolts.
        g.box(-7, -27, -21, 7, -18, -19, metal, 1f)
        for (x in -7 until 7) {
            g.set(x, -27, -21, light, 1f)
            g.set(x, -19, -21, dark, 1f)
        }
        for (bx in intArrayOf(-5, 4)) {
            g.set(bx, -23, -22, dark, 1f)
            g.set(bx, -24, -22, light, 0.95f)
        }
        // Riser up the forehead and an arm over the top front edge of the head.
        g.box(-6, -33, -21, 6, -27, -19, metal, 0.95f)
        g.box(-6, -35, -21, 6, -33, -10, metal, 1.02f)
        for (z in -21 until -10) g.set(-6, -35, z, light, 1f)
        // Socket the rod sits in, a dark hole on top, and a wing screw on the side.
        g.box(-4, -38, -17, 4, -34, -9, dark, 1.05f)
        for (x in -4 until 4) for (z in -17 until -9) {
            if (x == -4 || x == 3 || z == -17 || z == -10) g.set(x, -38, z, light, 1f)
        }
        for (x in -2 until 2) for (z in -15 until -11) g.clear(x, -38, z)
        g.box(4, -37, -15, 6, -35, -11, metal, 1f)
        g.box(6, -38, -14, 7, -34, -12, light, 1f)
        return g
    }

    // ---- rod ---------------------------------------------------------------------------------------------

    /** Rod segments, base first; each runs from its joint at the origin toward -y, one voxel past its length. */
    @JvmField
    val ROD: Array<VoxelMesh> = Array(SEGMENT_THICKNESS.size) { segment(it).mesh(VOXEL) }

    private fun segment(index: Int): VoxelGrid {
        val g = VoxelGrid()
        val t = SEGMENT_THICKNESS[index]
        val half = t / 2
        val length = Math.round(SEGMENT_LENGTH * 4)
        for (y in -(length + 1) until 0) for (x in -half until half) for (z in -half until half) {
            val grain = noise(x, y / 3, z, 20 + index)
            val side = x == -half || z == half - 1
            val color = when {
                grain < 0.12f -> WOOD_DARK
                grain > 0.85f -> WOOD_LIGHT
                else -> WOOD
            }
            g.set(x, y, z, g.fixed(color), (if (side) 0.88f else 1f) * (0.95f + grain * 0.08f))
        }
        // Thread wraps: every other joint, and one just above the socket.
        val wraps = ArrayList<Int>()
        if (index % 2 == 1) wraps.add(-(length - 1))
        if (index == 0) wraps.add(-3)
        for (y0 in wraps) for (y in y0 - 2 until y0) for (x in -half - 1 until half + 1) for (z in -half - 1 until half + 1) {
            val shell = x == -half - 1 || x == half || z == -half - 1 || z == half
            if (!shell) continue
            g.set(x, y, z, g.fixed(if (y == y0 - 2) WRAP_LIGHT else WRAP), 1f)
        }
        return g
    }

    /** Length of the metal end cap past the last segment (px); the string leaves from its end. */
    const val TIP_LENGTH = 1.5f

    /** Metal end cap on the rod tip; origin at the tip joint, extending [TIP_LENGTH] toward -y. */
    @JvmField
    val TIP: VoxelMesh = VoxelGrid().apply {
        box(-3, -6, -3, 3, 1, 3, fixed(METAL_DARK), 1f)
        for (x in -3 until 3) for (z in -3 until 3) set(x, -6, z, fixed(METAL_LIGHT), 0.95f)
        for (x in -3 until 3) set(x, -1, -3, fixed(METAL_LIGHT), 1f)
    }.mesh(VOXEL)

    // ---- string, drips, steam, sweat ------------------------------------------------------------------------

    /** Twisted rope, [STRING_MESH_LENGTH] pixels along +y, centered on x and z. */
    @JvmField
    val STRING: VoxelMesh = VoxelGrid().apply {
        for (y in 0 until (STRING_MESH_LENGTH * 4).toInt()) for (x in -1 until 1) for (z in -1 until 1) {
            val twist = (y + (x + 1) * 2 + (z + 1)) and 3
            set(x, y, z, fixed(if (twist < 2) ROPE else ROPE_DARK), 1f)
        }
    }.mesh(VOXEL)

    /** A cheese strand [DRIP_MESH_LENGTH] pixels along +y, stretched while it drips. */
    @JvmField
    val DRIP: VoxelMesh = VoxelGrid().apply {
        for (y in 0 until 4) for (x in -1 until 1) for (z in -1 until 1) set(x, y, z, fixed(if (y < 2) CHEESE else CHEESE_MELT), 1f)
    }.mesh(VOXEL)

    /** The blob at the end of a drip and the drop that falls off; centered on the origin. */
    @JvmField
    val DROP: VoxelMesh = VoxelGrid().apply {
        ball(0f, 0f, 0f, 1.6f, fixed(CHEESE_MELT), 1f)
        set(-1, -1, -1, fixed(CHEESE_LIGHT), 1.1f)
    }.mesh(VOXEL)

    /** Cartoon sweat drop, point up; origin at the drop's center. */
    @JvmField
    val SWEAT_DROP: VoxelMesh = VoxelGrid().apply {
        ball(0f, 0.5f, 0f, 1.7f, fixed(SWEAT), 1f)
        box(-1, -3, -1, 1, -1, 1, fixed(SWEAT), 1f)
        set(-1, -4, 0, fixed(SWEAT), 1f)
        set(-1, -1, -2, fixed(SWEAT_LIGHT), 1.1f)
        set(-2, 0, -2, fixed(SWEAT_LIGHT), 1.1f)
    }.mesh(VOXEL)
}
