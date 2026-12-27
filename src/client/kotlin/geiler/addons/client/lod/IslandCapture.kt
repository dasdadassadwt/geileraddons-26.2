package geiler.addons.client.lod

import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.world.level.chunk.LevelChunkSection

/** One installed chunk's sections, copied on the client thread; null entries are all-air sections. */
class ChunkSnapshot(val x: Int, val z: Int, val minSectionY: Int, val sections: Array<LevelChunkSection?>)

/**
 * Client side of capture (plan section 5): installed chunks are queued from the existing chunk packet hook and copied
 * each tick until [TickLoad.CAPTURE_BUDGET_NANOS] is spent, never while ticks are already slow. No block iteration
 * happens here; the copies go to [IslandWorker]. Client thread only.
 */
object IslandCapture {
    /** Set by [IslandLodModule] while an island cache is active. */
    var enabled = false
        private set

    private val queue = LongArrayFIFOQueue()
    private val queued = LongOpenHashSet()
    /** Loaded chunks whose blocks changed since the last flush. */
    private val changed = LongOpenHashSet()
    private var ticksToFlush = CHANGE_FLUSH_TICKS

    var copiedTotal = 0
        private set
    var lastTickMicros = 0L
        private set
    var maxTickMicros = 0L
        private set

    fun start() {
        clear()
        enabled = true
    }

    fun stop() {
        enabled = false
        clear()
    }

    private fun clear() {
        queue.clear()
        queued.clear()
        changed.clear()
        copiedTotal = 0
        lastTickMicros = 0L
        maxTickMicros = 0L
    }

    fun queueLength(): Int = queued.size

    /** From `ClientPacketListenerMixin.handleLevelChunkWithLight` (TAIL): the chunk is installed. */
    @JvmStatic
    fun onChunkInstalled(x: Int, z: Int) {
        if (!enabled) return
        val key = pack(x, z)
        if (queued.add(key)) queue.enqueue(key)
    }

    /** From `ClientPacketListenerMixin.handleForgetLevelChunk` (TAIL). */
    @JvmStatic
    fun onChunkForgotten(x: Int, z: Int) {
        if (!enabled) return
        queued.remove(pack(x, z))
        changed.remove(pack(x, z))
        IslandWorker.unload(x, z)
    }

    /**
     * From `BlockChangeBus`: the server changed a block of a loaded chunk. The chunk is captured again with every other
     * change of the next [CHANGE_FLUSH_TICKS], so a chopped or regrown tree does not come back as far terrain.
     */
    fun onBlockChange(pos: BlockPos) {
        if (enabled) changed.add(pack(pos.x shr 4, pos.z shr 4))
    }

    /** Queues every loaded chunk within [radius] of the player: chunks that arrived before the island was resolved. */
    fun enqueueLoaded(level: ClientLevel, centerX: Int, centerZ: Int, radius: Int) {
        val source = level.chunkSource
        for (dx in -radius..radius) for (dz in -radius..radius) {
            if (source.hasChunk(centerX + dx, centerZ + dz)) onChunkInstalled(centerX + dx, centerZ + dz)
        }
    }

    fun tick(level: ClientLevel, load: TickLoad) {
        if (--ticksToFlush <= 0) {
            ticksToFlush = CHANGE_FLUSH_TICKS
            val iterator = changed.iterator()
            while (iterator.hasNext()) iterator.nextLong().let { onChunkInstalled((it shr 32).toInt(), it.toInt()) }
            changed.clear()
        }
        if (!enabled || queue.isEmpty || load.busy()) {
            lastTickMicros = 0L
            return
        }
        val started = System.nanoTime()
        val source = level.chunkSource
        while (!queue.isEmpty && System.nanoTime() - started < TickLoad.CAPTURE_BUDGET_NANOS) {
            val key = queue.dequeueLong()
            if (!queued.remove(key)) continue
            val x = (key shr 32).toInt()
            val z = key.toInt()
            if (!source.hasChunk(x, z)) continue
            val chunk = level.getChunk(x, z)
            val sections = chunk.sections
            val copies = arrayOfNulls<LevelChunkSection>(sections.size)
            for (i in sections.indices) if (!sections[i].hasOnlyAir()) copies[i] = sections[i].copy()
            IslandWorker.snapshot(ChunkSnapshot(x, z, chunk.minSectionY, copies))
            copiedTotal++
        }
        lastTickMicros = (System.nanoTime() - started) / 1000L
        if (lastTickMicros > maxTickMicros) maxTickMicros = lastTickMicros
    }

    /** 2 seconds: a growing tree sends many updates, and each capture may mesh and upload a whole region. */
    private const val CHANGE_FLUSH_TICKS = 40

    private fun pack(x: Int, z: Int): Long = (x.toLong() shl 32) or (z.toLong() and 0xFFFFFFFFL)
}
