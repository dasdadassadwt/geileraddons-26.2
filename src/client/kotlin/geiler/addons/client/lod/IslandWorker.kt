package geiler.addons.client.lod

import geiler.addons.client.utility.AtomicFiles
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.client.renderer.block.BlockStateModelSet
import net.minecraft.client.color.block.BlockColors
import net.minecraft.client.renderer.block.FluidStateModelSet
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import geiler.addons.client.worldpaint.WorldPaintStore
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunkSection
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The capture worker (plan sections 5 and 6): turns chunk snapshots into digests, compares them with the island cache,
 * extracts exposed shells only on a mismatch, and writes the cache file back. Everything below `// worker state` is
 * touched only on the worker thread; the client reads [stats], [events] and [failure].
 */
object IslandWorker {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "GeilerAddons Island LODs").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }
    }
    private val pending = AtomicInteger()

    /** Diagnostic lines for the module to log; bounded, the overflow is counted. */
    val events = ConcurrentLinkedQueue<String>()
    val droppedEvents = AtomicInteger()

    @Volatile
    var failure: String? = null
        private set

    /** Counters for the status line; written by the worker, read racily by the client (diagnostics only). */
    class Stats {
        @Volatile var key = "-"
        @Volatile var cachedChunks = 0
        @Volatile var newChunks = 0
        @Volatile var verified = 0
        @Volatile var hiddenChanges = 0
        @Volatile var changed = 0
        @Volatile var borderRefreshes = 0
        @Volatile var bordersKept = 0
        @Volatile var massResets = 0
        @Volatile var volatileChunks = 0
        @Volatile var processed = 0
        @Volatile var processMicrosAvg = 0L
        @Volatile var processMicrosMax = 0L
        @Volatile var lastWriteBytes = 0
        @Volatile var regionsMeshed = 0
        @Volatile var dirtyRegions = 0
        @Volatile var meshMicrosAvg = 0L
        @Volatile var meshMicrosMax = 0L
        @Volatile var lastMeshQuads = 0
        @Volatile var meshFailures = 0
    }

    @Volatile
    var stats = Stats()
        private set

    fun queueLength(): Int = pending.get()

    /** Also clears a latched failure: a new island starts clean instead of staying dead until the module is toggled. */
    fun open(key: IslandKey, file: Path, colors: BlockColors, models: BlockStateModelSet, fluids: FluidStateModelSet) = submit(force = true) {
        failure?.let { event("FAILURE cleared by island open (was $it)") }
        failure = null
        closeNow()
        blockColors = colors
        blockModels = models
        fluidModels = fluids
        openNow(key, file)
    }

    /** Meshes up to [MESH_PER_CALL] dirty regions, nearest to the player's chunk first, for the renderer. */
    fun meshTick(playerChunkX: Int, playerChunkZ: Int) = submit { meshNow(playerChunkX, playerChunkZ) }

    /** Resource reload: models and atlas UVs changed, so every region is meshed again with fresh baked quads. */
    fun remeshAll(models: BlockStateModelSet, fluids: FluidStateModelSet) = submit {
        blockModels = models
        fluidModels = fluids
        val island = data ?: return@submit
        quadTable = BakedQuadTable(island, models, fluids)
        for (record in island.records()) markRegion(record.x, record.z)
        event("REMESH all reason=resources regions=${dirtyRegions.size}")
    }

    fun close() = submit { closeNow() }

    /** World Paint changed in these sections (`SectionPos` keys): mesh their regions again. */
    fun repaint(sections: Set<Long>) = submit {
        if (data == null) return@submit
        for (key in sections) markRegion(SectionPos.x(key), SectionPos.z(key))
    }

    fun snapshot(snapshot: ChunkSnapshot) = submit { process(snapshot) }

    fun unload(x: Int, z: Int) = submit { loaded.remove(pack(x, z)) }

    fun maybeWrite(nowMs: Long) = submit { if (WriteSchedule.due(dirty, lastChangeMs, nowMs)) writeNow() }

    /** Game shutdown: flush the open island and wait briefly, so a last visit is not lost. */
    fun closeAndWait(timeoutMs: Long) {
        val done = java.util.concurrent.CountDownLatch(1)
        submit { closeNow() }
        executor.execute { done.countDown() }
        runCatching { done.await(timeoutMs, TimeUnit.MILLISECONDS) }
    }

    /** Clears a latched failure; the next [open] starts clean. */
    fun resetFailure() = submit(force = true) { failure = null }

    private fun submit(force: Boolean = false, task: () -> Unit) {
        pending.incrementAndGet()
        executor.execute {
            try {
                if (force || failure == null) task()
            } catch (error: RuntimeException) {
                latch(error)
            } catch (error: IOException) {
                latch(error)
            } finally {
                pending.decrementAndGet()
            }
        }
    }

    private fun latch(error: Exception) {
        failure = "${error.javaClass.simpleName}: ${error.message}".take(200)
        event("FAILURE ${failure}")
        data = null
        loaded.clear()
        dirtyRegions.clear()
        generation++
        FarTerrainRenderer.reset(generation)
    }

    private fun event(line: String) {
        if (events.size >= MAX_EVENTS) droppedEvents.incrementAndGet() else events.add(line)
    }

    // worker state

    private class Loaded(val snapshot: ChunkSnapshot, val ids: Array<ShortArray?>, val digests: LongArray)

    private var data: IslandData? = null
    private var file: Path? = null
    private var session = ChangeDetector.Session(0L)
    private var dirty = false
    private var lastChangeMs = 0L
    private var blockColors: BlockColors? = null
    private var fluidModels: FluidStateModelSet? = null
    private var blockModels: BlockStateModelSet? = null
    private var quadTable: BakedQuadTable? = null
    private val dirtyRegions = LongOpenHashSet()
    private var generation = 0
    private val loaded = Long2ObjectOpenHashMap<Loaded>()

    // Per-run state ids (0 is air). Names, not ids, reach the digest and the file.
    private val stateIds = IdentityHashMap<BlockState, Int>()
    private val states = ArrayList<BlockState>()
    private val names = ArrayList<String>()
    private var nameHashes = LongArray(256)
    private var airFlags = BooleanArray(256)
    private var opaqueFlags = BooleanArray(256)
    /** 0 not yet known, 1 untinted, 2 block tint, 3 fluid tint. */
    private var tintKinds = ByteArray(256)
    private var volume = IntArray(0)

    private fun openNow(key: IslandKey, target: Path) {
        val started = System.nanoTime()
        file = target
        session = ChangeDetector.Session(System.currentTimeMillis())
        dirty = false
        stats = Stats().also { it.key = key.path() }
        val bytes = if (Files.isRegularFile(target)) Files.readAllBytes(target) else null
        val read = bytes?.let { IslandStoreFormat.decode(it) }?.takeIf { it.key == key.path() }
        data = read ?: IslandData(key.path())
        stats.cachedChunks = data!!.chunkCount()
        generation++
        FarTerrainRenderer.reset(generation)
        quadTable = BakedQuadTable(data!!, blockModels!!, fluidModels!!)
        dirtyRegions.clear()
        for (record in data!!.records()) markRegion(record.x, record.z)
        val ms = (System.nanoTime() - started) / 1_000_000L
        event(
            when {
                read != null -> "CACHE loaded key=${key.path()} chunks=${read.chunkCount()} bytes=${bytes.size} ms=$ms format=${IslandStoreFormat.VERSION}"
                bytes != null -> "CACHE replaced key=${key.path()} reason=unreadable-or-other-format bytes=${bytes.size}"
                else -> "CACHE created key=${key.path()}"
            },
        )
    }

    private fun closeNow() {
        if (data != null && dirty) writeNow()
        data?.let { event("CACHE closed key=${it.key} chunks=${it.chunkCount()} ${sessionSummary()}") }
        data = null
        file = null
        loaded.clear()
        quadTable = null
        dirtyRegions.clear()
        generation++
        FarTerrainRenderer.reset(generation)
    }

    private fun meshNow(playerChunkX: Int, playerChunkZ: Int) {
        val island = data ?: return
        val table = quadTable ?: return
        // The renderer stopped on an error: meshes would only pile up in its queue.
        if (FarTerrainRenderer.failure != null) return
        repeat(MESH_PER_CALL) {
            if (dirtyRegions.isEmpty()) return@repeat
            val px = RegionGrid.regionOf(playerChunkX)
            val pz = RegionGrid.regionOf(playerChunkZ)
            var best = 0L
            var bestDistance = Long.MAX_VALUE
            val iterator = dirtyRegions.iterator()
            while (iterator.hasNext()) {
                val key = iterator.nextLong()
                val dx = (key shr 32).toInt() - px
                val dz = key.toInt() - pz
                val distance = dx.toLong() * dx + dz.toLong() * dz
                if (distance < bestDistance) {
                    bestDistance = distance
                    best = key
                }
            }
            dirtyRegions.remove(best)
            val rx = (best shr 32).toInt()
            val rz = best.toInt()
            val started = System.nanoTime()
            val records = ArrayList<ChunkRecord>(16)
            for (cx in 0 until RegionGrid.REGION_CHUNKS) for (cz in 0 until RegionGrid.REGION_CHUNKS) {
                island.get(rx * RegionGrid.REGION_CHUNKS + cx, rz * RegionGrid.REGION_CHUNKS + cz)?.let { records.add(it) }
            }
            WorldPaintStore.visible(island.key)?.let { layer ->
                for (i in records.indices) records[i] = LodPaint.painted(records[i], island, layer, ::paintTint)
            }
            // One bad region (a model that fails to bake) is skipped and logged; it must not stop the whole island.
            val mesh = try {
                FarMesher.mesh(rx, rz, records, table)
            } catch (error: RuntimeException) {
                stats.meshFailures++
                event("MESH FAILED region=$rx,$rz chunks=${records.size} ${error.javaClass.simpleName}: ${error.message}".take(240))
                return@repeat
            }
            FarTerrainRenderer.offer(generation, mesh)
            val micros = (System.nanoTime() - started) / 1000L
            stats.regionsMeshed++
            stats.lastMeshQuads = mesh.quadCount()
            stats.meshMicrosAvg = if (stats.regionsMeshed == 1) micros else (stats.meshMicrosAvg * 7 + micros) / 8
            if (micros > stats.meshMicrosMax) stats.meshMicrosMax = micros
        }
        stats.dirtyRegions = dirtyRegions.size
    }

    /** A painted block has no captured surroundings to sample: its default tint. */
    private fun paintTint(state: BlockState): Int = try {
        val color = blockColors?.getTintSource(state, 0)?.color(state)
        if (color == null || color == -1) 0 else color or (0xFF shl 24)
    } catch (_: RuntimeException) {
        0
    }

    private fun markRegion(chunkX: Int, chunkZ: Int) {
        dirtyRegions.add(pack(RegionGrid.regionOf(chunkX), RegionGrid.regionOf(chunkZ)))
    }

    private fun writeNow() {
        val island = data ?: return
        val target = file ?: return
        val started = System.nanoTime()
        val bytes = IslandStoreFormat.encode(island)
        AtomicFiles.writeBytes(target, bytes)
        dirty = false
        stats.lastWriteBytes = bytes.size
        event("STORE written key=${island.key} chunks=${island.chunkCount()} bytes=${bytes.size} ms=${(System.nanoTime() - started) / 1_000_000L}")
    }

    private fun process(snapshot: ChunkSnapshot) {
        val island = data ?: return
        val started = System.nanoTime()
        val ids = arrayOfNulls<ShortArray>(snapshot.sections.size)
        val digests = LongArray(snapshot.sections.size)
        for (i in snapshot.sections.indices) {
            val section = snapshot.sections[i] ?: continue
            ids[i] = toIds(section)
            digests[i] = SectionDigest.digest(ids[i]!!, nameHashes)
        }
        loaded.put(pack(snapshot.x, snapshot.z), Loaded(snapshot, ids, digests))
        val outcome = ChangeDetector.apply(island, snapshot.x, snapshot.z, digests, { extractKeepingBorders(island, snapshot.x, snapshot.z) }, session)
        when (outcome) {
            ChangeDetector.Outcome.NEW -> stats.newChunks++
            ChangeDetector.Outcome.VERIFIED -> stats.verified++
            ChangeDetector.Outcome.HIDDEN_CHANGE -> stats.hiddenChanges++
            ChangeDetector.Outcome.CHANGED -> {
                stats.changed++
                val record = island.get(snapshot.x, snapshot.z)
                if (record != null && record.volatile && record.changeSessions == ChangeDetector.VOLATILE_SESSIONS) {
                    stats.volatileChunks++
                    event("VOLATILE chunk=${snapshot.x},${snapshot.z} changeSessions=${record.changeSessions}")
                }
            }
        }
        if (outcome != ChangeDetector.Outcome.VERIFIED) markDirty()
        if (outcome == ChangeDetector.Outcome.NEW || outcome == ChangeDetector.Outcome.CHANGED) markRegion(snapshot.x, snapshot.z)
        if (outcome == ChangeDetector.Outcome.CHANGED && ChangeDetector.massChange(session)) massReset(island)
        refreshBorders(island, snapshot.x, snapshot.z)
        stats.cachedChunks = island.chunkCount()
        val micros = (System.nanoTime() - started) / 1000L
        stats.processed++
        stats.processMicrosAvg = if (stats.processed == 1) micros else (stats.processMicrosAvg * 15 + micros) / 16
        if (micros > stats.processMicrosMax) stats.processMicrosMax = micros
    }

    /** The server replaced the map (or this is another instance): drop the cache and rebuild from what is loaded. */
    private fun massReset(island: IslandData) {
        val changed = session.changed
        val verified = session.verified
        for (record in island.records()) markRegion(record.x, record.z)
        island.clearChunks()
        session = ChangeDetector.Session(session.id)
        for (entry in loaded.long2ObjectEntrySet()) {
            val l = entry.value
            island.put(extract(l.snapshot.x, l.snapshot.z).also { it.verifiedSession = session.id })
            markRegion(l.snapshot.x, l.snapshot.z)
        }
        stats.massResets++
        markDirty()
        event("MASS CHANGE key=${island.key} changed=$changed verified=$verified rebuiltFromLoaded=${loaded.size}")
    }

    /** Re-extracts a chunk and its side neighbours when a side that was unknown at extraction is now loaded. */
    private fun refreshBorders(island: IslandData, x: Int, z: Int) {
        refresh(island, x, z)
        refresh(island, x, z - 1)
        refresh(island, x, z + 1)
        refresh(island, x - 1, z)
        refresh(island, x + 1, z)
    }

    private fun refresh(island: IslandData, x: Int, z: Int) {
        val record = island.get(x, z) ?: return
        if (record.unknownSides == 0 || !loaded.containsKey(pack(x, z))) return
        if ((record.unknownSides and missingSides(x, z).inv()) == 0) return
        val fresh = extract(x, z)
        fresh.copyCountersFrom(record)
        fresh.digests = record.digests
        fresh.verifiedSession = record.verifiedSession
        if (fresh.sameShell(record)) {
            record.unknownSides = fresh.unknownSides
        } else {
            island.put(fresh)
            markRegion(x, z)
            stats.borderRefreshes++
        }
        markDirty()
    }

    private fun missingSides(x: Int, z: Int): Int {
        var missing = 0
        if (!loaded.containsKey(pack(x, z - 1))) missing = missing or ShellVolume.SIDE_NORTH
        if (!loaded.containsKey(pack(x, z + 1))) missing = missing or ShellVolume.SIDE_SOUTH
        if (!loaded.containsKey(pack(x - 1, z))) missing = missing or ShellVolume.SIDE_WEST
        if (!loaded.containsKey(pack(x + 1, z))) missing = missing or ShellVolume.SIDE_EAST
        return missing
    }

    /**
     * [extract], but border faces toward a side that is unloaded now and was loaded when the stored record was taken are
     * kept from the stored record, so the re-capture does not erase the island's edge (review finding, 2026-12-07).
     */
    private fun extractKeepingBorders(island: IslandData, x: Int, z: Int): ChunkRecord {
        val fresh = extract(x, z)
        val stored = island.get(x, z) ?: return fresh
        val lost = fresh.unknownSides and stored.unknownSides.inv()
        if (lost == 0) return fresh
        val merged = ChangeDetector.keepKnownBorders(fresh, stored, lost) { position, storedState ->
            // volume still holds this chunk from extract(): the block there now must be the stored one.
            val id = volume[ShellExtractor.volumeIndex(ShellExtractor.unpackX(position), ShellExtractor.unpackY(position), ShellExtractor.unpackZ(position))]
            id > 0 && names[id] == island.paletteName(storedState)
        }
        if (merged !== fresh) stats.bordersKept++
        return merged
    }

    /** The exposed shell of a loaded chunk, with palette names and tints, as a fresh record. */
    private fun extract(x: Int, z: Int): ChunkRecord {
        val island = data!!
        val center = loaded.get(pack(x, z))!!
        val sectionCount = center.ids.size
        val height = sectionCount * 16
        val size = ShellExtractor.volumeSize(height)
        if (volume.size < size) volume = IntArray(size)
        val unknown = ShellVolume.fill(
            volume, sectionCount, center.ids,
            loaded.get(pack(x, z - 1))?.ids, loaded.get(pack(x, z + 1))?.ids,
            loaded.get(pack(x - 1, z))?.ids, loaded.get(pack(x + 1, z))?.ids,
        )
        val shell = ShellExtractor.extract(volume, height, airFlags, opaqueFlags)
        val palette = IntArray(shell.states.size) { island.paletteId(names[shell.states[it]]) }
        val snapshot = center.snapshot
        val getter by lazy { SnapshotTintGetter(x, z, snapshot.minSectionY, snapshot.sections) }
        val pos = BlockPos.MutableBlockPos()
        val tints = IntArray(shell.states.size) { i ->
            val id = shell.states[i]
            val kind = tintKind(id)
            if (kind <= 1) return@IntArray 0
            val packed = shell.blocks[i]
            pos.set(
                x * 16 + ShellExtractor.unpackX(packed),
                snapshot.minSectionY * 16 + ShellExtractor.unpackY(packed),
                z * 16 + ShellExtractor.unpackZ(packed),
            )
            sampleTint(states[id], kind, getter, pos)
        }
        return ChunkRecord(x, z, snapshot.minSectionY, center.digests, shell.blocks, palette, tints).also {
            it.unknownSides = unknown
        }
    }

    private fun sampleTint(state: BlockState, kind: Int, getter: SnapshotTintGetter, pos: BlockPos): Int = try {
        val color = if (kind == 2) {
            blockColors?.getTintSource(state, 0)?.colorInWorld(state, getter, pos)
        } else {
            fluidModels?.get(state.fluidState)?.tintSource()?.colorInWorld(state, getter, pos)
        }
        if (color == null || color == -1) 0 else color or (0xFF shl 24)
    } catch (_: RuntimeException) {
        0
    }

    private fun tintKind(id: Int): Int {
        val known = tintKinds[id].toInt()
        if (known != 0) return known
        val state = states[id]
        val kind = try {
            when {
                blockColors?.getTintSource(state, 0) != null -> 2
                !state.fluidState.isEmpty && fluidModels?.get(state.fluidState)?.tintSource() != null -> 3
                else -> 1
            }
        } catch (_: RuntimeException) {
            1
        }
        tintKinds[id] = kind.toByte()
        return kind
    }

    private fun toIds(section: LevelChunkSection): ShortArray {
        val ids = ShortArray(4096)
        var lastState: BlockState? = null
        var lastId = 0
        for (y in 0 until 16) for (z in 0 until 16) for (x in 0 until 16) {
            val state = section.getBlockState(x, y, z)
            if (state !== lastState) {
                lastState = state
                lastId = idOf(state)
            }
            ids[ShellVolume.sectionIndex(x, y, z)] = lastId.toShort()
        }
        return ids
    }

    private fun idOf(state: BlockState): Int {
        stateIds[state]?.let { return it }
        if (states.isEmpty()) register(Blocks.AIR.defaultBlockState())
        stateIds[state]?.let { return it }
        if (states.size >= Short.MAX_VALUE) throw IllegalStateException("more than ${Short.MAX_VALUE} block states")
        return register(state)
    }

    private fun register(state: BlockState): Int {
        val id = states.size
        if (id == nameHashes.size) {
            val grown = id * 2
            nameHashes = nameHashes.copyOf(grown)
            airFlags = airFlags.copyOf(grown)
            opaqueFlags = opaqueFlags.copyOf(grown)
            tintKinds = tintKinds.copyOf(grown)
        }
        val name = stateName(state)
        stateIds[state] = id
        states.add(state)
        names.add(name)
        nameHashes[id] = SectionDigest.nameHash(name)
        airFlags[id] = state.isAir
        opaqueFlags[id] = state.isSolidRender
        return id
    }

    /** Block id plus every property, by name: stable across game updates that renumber registry ids. */
    internal fun stateName(state: BlockState): String {
        val properties = HashMap<String, String>()
        state.values.forEach { properties[it.property().name] = it.valueName() }
        return SectionDigest.stateName(BuiltInRegistries.BLOCK.getKey(state.block).toString(), properties)
    }

    private fun markDirty() {
        dirty = true
        lastChangeMs = System.currentTimeMillis()
    }

    private fun sessionSummary(): String = "verified=${session.verified} changed=${session.changed}"

    private fun pack(x: Int, z: Int): Long = (x.toLong() shl 32) or (z.toLong() and 0xFFFFFFFFL)

    private const val MAX_EVENTS = 64
    private const val MESH_PER_CALL = 2
}
