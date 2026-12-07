package geiler.addons.client.lod

/**
 * The exposed shell of one chunk column (plan section 5): every non-air block with at least one face whose neighbour
 * is not an opaque full block. Works on plain state ids so it runs on the worker and in offline checks.
 *
 * Input volume: 18 by [height] by 18 ids, the chunk plus a one-block border taken from its neighbours; [UNKNOWN] marks a
 * border cell whose chunk is not loaded and counts as solid, so unloaded neighbours never add faces. Cells above or
 * below the height range count as air.
 */
object ShellExtractor {
    const val UNKNOWN = -1

    // Bit per face, in Minecraft's Direction order.
    const val FACE_DOWN = 1
    const val FACE_UP = 2
    const val FACE_NORTH = 4
    const val FACE_SOUTH = 8
    const val FACE_WEST = 16
    const val FACE_EAST = 32

    private const val ROW = 18
    private const val LAYER = ROW * ROW

    class Shell(
        /** One packed entry per stored block: position and exposed faces ([pack]). */
        val blocks: IntArray,
        /** State id of each stored block, parallel to [blocks]. */
        val states: IntArray,
    )

    @JvmStatic
    fun volumeSize(height: Int): Int = LAYER * height

    /** Index of local [x], [z] in -1..16 and [y] in 0 until height. */
    @JvmStatic
    fun volumeIndex(x: Int, y: Int, z: Int): Int = (x + 1) + (z + 1) * ROW + y * LAYER

    /** x and z in 0..15, y (relative to the volume's bottom) in 0..4095, faces in 0..63. */
    @JvmStatic
    fun pack(x: Int, y: Int, z: Int, faces: Int): Int = x or (z shl 4) or (y shl 8) or (faces shl 20)

    @JvmStatic fun unpackX(packed: Int): Int = packed and 15
    @JvmStatic fun unpackZ(packed: Int): Int = (packed shr 4) and 15
    @JvmStatic fun unpackY(packed: Int): Int = (packed shr 8) and 0xFFF
    @JvmStatic fun unpackFaces(packed: Int): Int = (packed shr 20) and 63

    /** [air] and [opaque] are indexed by state id: air is never stored, opaque full blocks hide the faces they touch. */
    @JvmStatic
    fun extract(volume: IntArray, height: Int, air: BooleanArray, opaque: BooleanArray): Shell {
        var blocks = IntArray(256)
        var states = IntArray(256)
        var count = 0
        fun hides(index: Int): Boolean {
            val id = volume[index]
            return id == UNKNOWN || opaque[id]
        }
        for (y in 0 until height) for (z in 0 until 16) for (x in 0 until 16) {
            val index = volumeIndex(x, y, z)
            val id = volume[index]
            if (id == UNKNOWN || air[id]) continue
            var faces = 0
            if (y == 0 || !hides(index - LAYER)) faces = faces or FACE_DOWN
            if (y == height - 1 || !hides(index + LAYER)) faces = faces or FACE_UP
            if (!hides(index - ROW)) faces = faces or FACE_NORTH
            if (!hides(index + ROW)) faces = faces or FACE_SOUTH
            if (!hides(index - 1)) faces = faces or FACE_WEST
            if (!hides(index + 1)) faces = faces or FACE_EAST
            if (faces == 0) continue
            if (count == blocks.size) {
                blocks = blocks.copyOf(count * 2)
                states = states.copyOf(count * 2)
            }
            blocks[count] = pack(x, y, z, faces)
            states[count] = id
            count++
        }
        return Shell(blocks.copyOf(count), states.copyOf(count))
    }
}
