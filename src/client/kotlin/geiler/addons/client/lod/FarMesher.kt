package geiler.addons.client.lod

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Builds a region's far-terrain mesh from cached chunk records (plan section 7). Pure: block models come in through
 * [QuadSource], so the offline checks drive it with fake quads. Output is vanilla's block vertex format, one buffer per
 * layer, quads ordered by chunk slot and then direction so the renderer can skip hidden chunks and back-facing
 * directions as contiguous index ranges.
 */
object FarMesher {
    const val LAYER_SOLID = 0
    const val LAYER_CUTOUT = 1
    const val LAYER_TRANSLUCENT = 2
    const val LAYERS = 3

    // Minecraft's Direction order; face bit = 1 shl dir (matches ShellExtractor.FACE_*).
    const val DIR_DOWN = 0
    const val DIR_UP = 1
    const val DIR_NORTH = 2
    const val DIR_SOUTH = 3
    const val DIR_WEST = 4
    const val DIR_EAST = 5
    const val ALL_DIRECTIONS = 63

    /** Slots (16 chunks) times directions (6). */
    const val RANGES = 16 * 6

    /** `DefaultVertexFormat.BLOCK`: position 3 floats, colour RGBA8, UV0 2 floats, UV2 2 shorts. */
    const val VERTEX_BYTES = 28
    // Sky light only (block 0, sky 15): follows day and night like real outdoor terrain; Fullbright still lifts it.
    private const val BLOCK_LIGHT: Short = 0
    private const val SKY_LIGHT: Short = 240
    private val SHADE = floatArrayOf(0.5f, 1.0f, 0.8f, 0.8f, 0.6f, 0.6f)

    /** One baked quad: block-local positions (4 by xyz), atlas UVs (4 by uv), tint use, shade use, layer, direction. */
    class QuadData(
        val pos: FloatArray,
        val uv: FloatArray,
        val tinted: Boolean,
        val shade: Boolean,
        val layer: Int,
        val dir: Int,
    )

    interface QuadSource {
        /** Quads hidden when face [dir] touches an opaque block; shown when that face is exposed. */
        fun faceQuads(paletteId: Int, dir: Int): List<QuadData>

        /** Quads with no cull face (plants, torches, inner stair faces): shown once when the block is exposed at all. */
        fun looseQuads(paletteId: Int): List<QuadData>

        /** The top surface of the block's fluid, or null when it holds none. */
        fun fluidTop(paletteId: Int): QuadData?

        /** Vanilla's ambient-occlusion brightness of the block as a neighbour: 0.2 for full blocks, 1.0 otherwise. */
        fun aoShade(paletteId: Int): Float
    }

    class LayerMesh(
        /** CPU copy of the vertices; the renderer drops it (null) once the GPU buffer holds them. */
        var vertices: ByteBuffer?,
        val quadCount: Int,
        /** First quad of each slot-and-direction range ([RANGES] entries, index `slot * 6 + dir`). */
        val firsts: IntArray,
        val counts: IntArray,
    )

    class RegionMesh(val regionX: Int, val regionZ: Int, val layers: Array<LayerMesh?>, val minY: Int, val maxY: Int) {
        fun quadCount(): Int = layers.sumOf { it?.quadCount ?: 0 }
    }

    /** [ao] is one brightness per vertex (vanilla smooth-lighting occlusion), or null for an unoccluded quad. */
    private class Emit(val quad: QuadData, val x: Float, val y: Float, val z: Float, val tint: Int, val ao: FloatArray?, val faceShade: Boolean)

    /** Island LODs settings baked into vertex colours: vanilla's per-direction face shade and corner shading (AO). */
    data class MeshOptions(val faceShade: Boolean, val cornerShade: Boolean)

    /** Set on the client thread from the module settings; the worker reads it at mesh time. */
    @Volatile
    @JvmStatic
    var options = MeshOptions(faceShade = true, cornerShade = true)

    /** [records] are the region's chunks (any order, at most 16); positions are relative to the region origin. */
    @JvmStatic
    @JvmOverloads
    fun mesh(regionX: Int, regionZ: Int, records: List<ChunkRecord>, quads: QuadSource, meshOptions: MeshOptions = options): RegionMesh {
        // buckets[layer][slot * 6 + dir]
        val buckets = Array(LAYERS) { arrayOfNulls<ArrayList<Emit>>(RANGES) }
        var minY = Int.MAX_VALUE
        var maxY = Int.MIN_VALUE
        val originX = RegionGrid.originBlock(regionX)
        val originZ = RegionGrid.originBlock(regionZ)
        // Every stored block of the region by region-local position: fluid tops and ambient occlusion look up neighbours.
        // Absent means "not a full block": any full block that can darken an exposed face is itself exposed, so stored.
        val cells = Int2IntOpenHashMap(records.sumOf { it.blocks.size } * 2).apply { defaultReturnValue(-1) }
        for (record in records) {
            val baseX = record.x * 16 - originX
            val baseZ = record.z * 16 - originZ
            val baseY = record.minSection * 16
            for (i in record.blocks.indices) {
                val packed = record.blocks[i]
                cells.put(
                    cellKey(baseX + ShellExtractor.unpackX(packed), baseY + ShellExtractor.unpackY(packed), baseZ + ShellExtractor.unpackZ(packed)),
                    record.states[i],
                )
            }
        }
        val occlusion = Occlusion(cells, quads)
        for (record in records) {
            val slot = RegionGrid.slotOf(record.x, record.z)
            val baseX = record.x * 16 - originX
            val baseZ = record.z * 16 - originZ
            val baseY = record.minSection * 16
            for (i in record.blocks.indices) {
                val packed = record.blocks[i]
                val state = record.states[i]
                val faces = ShellExtractor.unpackFaces(packed)
                val bx = baseX + ShellExtractor.unpackX(packed)
                val by = baseY + ShellExtractor.unpackY(packed)
                val bz = baseZ + ShellExtractor.unpackZ(packed)
                val x = bx.toFloat()
                val y = by.toFloat()
                val z = bz.toFloat()
                val tint = record.tints[i]
                var any = false
                for (dir in 0 until 6) {
                    if ((faces and (1 shl dir)) == 0) continue
                    any = true
                    val faceQuads = quads.faceQuads(state, dir)
                    if (faceQuads.isEmpty()) continue
                    val corners = if (meshOptions.cornerShade) occlusion.corners(bx, by, bz, dir) else null
                    for (q in faceQuads) add(buckets, slot, q, x, y, z, tint, corners?.let { vertexAo(q, it) }, meshOptions.faceShade)
                }
                if (!any) continue
                for (q in quads.looseQuads(state)) add(buckets, slot, q, x, y, z, tint, null, meshOptions.faceShade)
                if ((faces and (1 shl DIR_UP)) != 0) {
                    val fluid = quads.fluidTop(state)
                    if (fluid != null) {
                        val above = cells.get(cellKey(bx, by + 1, bz))
                        if (above < 0 || quads.fluidTop(above) == null) add(buckets, slot, fluid, x, y, z, tint, null, meshOptions.faceShade)
                    }
                }
                if (by < minY) minY = by
                if (by + 1 > maxY) maxY = by + 1
            }
        }
        val layers = arrayOfNulls<LayerMesh>(LAYERS)
        for (layer in 0 until LAYERS) layers[layer] = build(buckets[layer])
        if (minY == Int.MAX_VALUE) {
            minY = 0
            maxY = 0
        }
        return RegionMesh(regionX, regionZ, layers, minY, maxY)
    }

    private fun add(buckets: Array<Array<ArrayList<Emit>?>>, slot: Int, q: QuadData, x: Float, y: Float, z: Float, tint: Int, ao: FloatArray?, faceShade: Boolean) {
        val index = slot * 6 + q.dir
        val list = buckets[q.layer][index] ?: ArrayList<Emit>().also { buckets[q.layer][index] = it }
        list.add(Emit(q, x, y, z, tint, ao, faceShade))
    }

    /** Region-local cell key: x and z in 0..63, y any world height in -2048..2047; outside the region is [OUTSIDE]. */
    private fun cellKey(x: Int, y: Int, z: Int): Int =
        if (x !in 0 until 64 || z !in 0 until 64) OUTSIDE else x or (z shl 6) or (((y + 2048) and 0xFFF) shl 12)

    private const val OUTSIDE = -1

    // Per direction: the face normal and the two in-plane axes (0 x, 1 y, 2 z) that index the corner brightness.
    private val NORMAL = arrayOf(intArrayOf(0, -1, 0), intArrayOf(0, 1, 0), intArrayOf(0, 0, -1), intArrayOf(0, 0, 1), intArrayOf(-1, 0, 0), intArrayOf(1, 0, 0))
    private val AXIS_A = intArrayOf(0, 0, 0, 0, 2, 2)
    private val AXIS_B = intArrayOf(2, 2, 1, 1, 1, 1)

    /**
     * Vanilla smooth-lighting occlusion (`BlockModelLighter.prepareQuadAmbientOcclusion`): each face corner averages the
     * brightness of the cell in front of the face, its two side neighbours in that plane and the diagonal one; the diagonal
     * counts only when a side is open. Cells outside the region read as open (a faint seam at region edges).
     */
    private class Occlusion(private val cells: Int2IntOpenHashMap, private val quads: QuadSource) {
        private val cell = IntArray(3)

        fun shade(x: Int, y: Int, z: Int): Float {
            val key = cellKey(x, y, z)
            if (key == OUTSIDE) return 1f
            val state = cells.get(key)
            return if (state < 0) 1f else quads.aoShade(state)
        }

        /** Corner brightness indexed `(a > 0 ? 1 : 0) | (b > 0 ? 2 : 0)`, or null when no corner is occluded. */
        fun corners(x: Int, y: Int, z: Int, dir: Int): FloatArray? {
            val n = NORMAL[dir]
            val px = x + n[0]
            val py = y + n[1]
            val pz = z + n[2]
            val centre = shade(px, py, pz)
            val a = AXIS_A[dir]
            val b = AXIS_B[dir]
            val out = FloatArray(4)
            var occluded = false
            for (corner in 0 until 4) {
                val sa = if ((corner and 1) != 0) 1 else -1
                val sb = if ((corner and 2) != 0) 1 else -1
                val s1 = at(px, py, pz, a, sa, b, 0)
                val s2 = at(px, py, pz, a, 0, b, sb)
                val diagonal = if (s1 < 1f && s2 < 1f) s1 else at(px, py, pz, a, sa, b, sb)
                val value = (centre + s1 + s2 + diagonal) * 0.25f
                if (value < 1f) occluded = true
                out[corner] = value
            }
            return if (occluded) out else null
        }

        private fun at(px: Int, py: Int, pz: Int, a: Int, da: Int, b: Int, db: Int): Float {
            cell[0] = px
            cell[1] = py
            cell[2] = pz
            cell[a] += da
            cell[b] += db
            return shade(cell[0], cell[1], cell[2])
        }
    }

    /** Per-vertex brightness: the four corner values interpolated at each vertex's position on the face. */
    private fun vertexAo(q: QuadData, corners: FloatArray): FloatArray {
        val a = AXIS_A[q.dir]
        val b = AXIS_B[q.dir]
        return FloatArray(4) { v ->
            val u = q.pos[v * 3 + a].coerceIn(0f, 1f)
            val w = q.pos[v * 3 + b].coerceIn(0f, 1f)
            corners[0] * (1 - u) * (1 - w) + corners[1] * u * (1 - w) + corners[2] * (1 - u) * w + corners[3] * u * w
        }
    }

    private fun build(ranges: Array<ArrayList<Emit>?>): LayerMesh? {
        val total = ranges.sumOf { it?.size ?: 0 }
        if (total == 0) return null
        val bytes = ByteBuffer.allocateDirect(total * 4 * VERTEX_BYTES).order(ByteOrder.nativeOrder())
        val firsts = IntArray(RANGES)
        val counts = IntArray(RANGES)
        var next = 0
        for (index in 0 until RANGES) {
            firsts[index] = next
            val list = ranges[index] ?: continue
            counts[index] = list.size
            next += list.size
            for (e in list) writeQuad(bytes, e)
        }
        bytes.flip()
        return LayerMesh(bytes, total, firsts, counts)
    }

    private fun writeQuad(bytes: ByteBuffer, e: Emit) {
        val q = e.quad
        val faceShade = if (q.shade && e.faceShade) SHADE[q.dir] else 1f
        val tint = if (q.tinted && e.tint != 0) e.tint else -1
        for (v in 0 until 4) {
            val shade = if (e.ao != null) faceShade * e.ao[v] else faceShade
            bytes.putFloat(e.x + q.pos[v * 3])
            bytes.putFloat(e.y + q.pos[v * 3 + 1])
            bytes.putFloat(e.z + q.pos[v * 3 + 2])
            bytes.put((((tint shr 16) and 255) * shade).toInt().toByte())
            bytes.put((((tint shr 8) and 255) * shade).toInt().toByte())
            bytes.put(((tint and 255) * shade).toInt().toByte())
            bytes.put(255.toByte())
            bytes.putFloat(q.uv[v * 2])
            bytes.putFloat(q.uv[v * 2 + 1])
            bytes.putShort(BLOCK_LIGHT)
            bytes.putShort(SKY_LIGHT)
        }
    }
}
