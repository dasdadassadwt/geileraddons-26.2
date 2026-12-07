package geiler.addons.client.lod

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.zip.DeflaterOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

/**
 * One cached chunk column (plan section 5): its exposed shell, per-section digests and change counters. [states]
 * are indices into the owning [IslandData] palette; [tints] holds an ARGB tint per block, 0 for untinted blocks.
 */
class ChunkRecord(
    val x: Int,
    val z: Int,
    /** Section y of [digests]`[0]`. */
    val minSection: Int,
    var digests: LongArray,
    val blocks: IntArray,
    val states: IntArray,
    val tints: IntArray,
) {
    /** Sessions in which this chunk's shell changed (counted once per session). */
    var changeSessions = 0
    var lastChangeSession = -1L
    /** Changes keep coming back (a mining area regrowing): phase 4 stores only its coarse top surface. */
    var volatile = false
    /** Last session in which the server's data matched or replaced this record; -1 when never verified. */
    var verifiedSession = -1L
    /** [ShellVolume] sides whose neighbour was not loaded at extraction: their border faces are re-checked later. */
    var unknownSides = 0

    fun sameShell(other: ChunkRecord): Boolean =
        blocks.contentEquals(other.blocks) && states.contentEquals(other.states) && tints.contentEquals(other.tints)

    fun sameDigests(other: LongArray): Boolean = digests.contentEquals(other)

    internal fun copyCountersFrom(other: ChunkRecord) {
        changeSessions = other.changeSessions
        lastChangeSession = other.lastChangeSession
        volatile = other.volatile
        verifiedSession = other.verifiedSession
    }
}

/** One island's cache in memory: a name palette and one record per chunk. Not thread-safe; the worker owns it. */
class IslandData(val key: String) {
    private val palette = ArrayList<String>()
    private val paletteIds = HashMap<String, Int>()
    private val chunks = Long2ObjectOpenHashMap<ChunkRecord>()

    fun paletteId(name: String): Int = paletteIds.getOrPut(name) { palette.add(name); palette.size - 1 }

    fun paletteName(id: Int): String = palette[id]

    fun paletteSize(): Int = palette.size

    fun get(x: Int, z: Int): ChunkRecord? = chunks.get(pack(x, z))

    /** Overwrites any record for the same chunk: one version per chunk, never two (decision 7). */
    fun put(record: ChunkRecord) {
        chunks.put(pack(record.x, record.z), record)
    }

    fun clearChunks() = chunks.clear()

    fun chunkCount(): Int = chunks.size

    fun records(): Collection<ChunkRecord> = chunks.values

    private fun pack(x: Int, z: Int): Long = (x.toLong() shl 32) or (z.toLong() and 0xFFFFFFFFL)
}

/**
 * Binary cache file: an 8-byte header (magic, format version) then a Deflate body. A file with another magic or version,
 * or one that does not parse, reads as null and is replaced (as `WorldStore` does).
 */
object IslandStoreFormat {
    const val MAGIC = 0x474C4F44 // "GLOD"
    const val VERSION = 1
    private const val BUFFER = 1 shl 16

    @JvmStatic
    fun encode(data: IslandData): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { header ->
            header.writeInt(MAGIC)
            header.writeInt(VERSION)
            // Fastest level plus 64 KB buffers: each writeInt used to go straight into zlib (seconds per Crimson Isle write).
            val compressor = Deflater(Deflater.BEST_SPEED)
            try {
                val deflater = DeflaterOutputStream(header, compressor, BUFFER)
                val body = DataOutputStream(BufferedOutputStream(deflater, BUFFER))
                body.writeUTF(data.key)
                body.writeInt(data.paletteSize())
                for (id in 0 until data.paletteSize()) body.writeUTF(data.paletteName(id))
                val records = data.records()
                body.writeInt(records.size)
                for (record in records) {
                    body.writeInt(record.x)
                    body.writeInt(record.z)
                    body.writeInt(record.minSection)
                    body.writeInt(record.digests.size)
                    for (d in record.digests) body.writeLong(d)
                    body.writeInt(record.blocks.size)
                    // Column-major: all positions, then all states, then all tints, so similar values sit together.
                    for (v in record.blocks) body.writeInt(v)
                    for (v in record.states) body.writeInt(v)
                    for (v in record.tints) body.writeInt(v)
                    body.writeInt(record.changeSessions)
                    body.writeLong(record.lastChangeSession)
                    body.writeBoolean(record.volatile)
                    body.writeLong(record.verifiedSession)
                    body.writeByte(record.unknownSides)
                }
                body.flush()
                deflater.finish()
            } finally {
                compressor.end()
            }
        }
        return bytes.toByteArray()
    }

    @JvmStatic
    fun decode(bytes: ByteArray): IslandData? = try {
        DataInputStream(ByteArrayInputStream(bytes)).use { header ->
            if (header.readInt() != MAGIC || header.readInt() != VERSION) return null
            val inflater = Inflater()
            try {
                val body = DataInputStream(BufferedInputStream(InflaterInputStream(header, inflater, BUFFER), BUFFER))
                val data = IslandData(body.readUTF())
                val paletteSize = body.readInt()
                if (paletteSize < 0) return null
                repeat(paletteSize) { data.paletteId(body.readUTF()) }
                val chunkCount = body.readInt()
                if (chunkCount < 0) return null
                repeat(chunkCount) {
                    val x = body.readInt()
                    val z = body.readInt()
                    val minSection = body.readInt()
                    val digestCount = body.readInt()
                    if (digestCount !in 0..64) return null
                    val digests = LongArray(digestCount) { body.readLong() }
                    val blockCount = body.readInt()
                    if (blockCount !in 0..(16 * 16 * 4096)) return null
                    val blocks = IntArray(blockCount) { body.readInt() }
                    val states = IntArray(blockCount) { body.readInt() }
                    if (states.any { it !in 0 until paletteSize }) return null
                    val tints = IntArray(blockCount) { body.readInt() }
                    val record = ChunkRecord(x, z, minSection, digests, blocks, states, tints)
                    record.changeSessions = body.readInt()
                    record.lastChangeSession = body.readLong()
                    record.volatile = body.readBoolean()
                    record.verifiedSession = body.readLong()
                    record.unknownSides = body.readUnsignedByte() and 15
                    data.put(record)
                }
                // Reading to the end makes zlib check its Adler-32 trailer, so a flipped bit is caught, not loaded.
                if (body.read() != -1) return null
                data
            } finally {
                inflater.end()
            }
        }
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        null
    }
}
