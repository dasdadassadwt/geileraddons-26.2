package geiler.addons.client.macros.tiki

import geiler.addons.client.lod.ChunkRecord
import geiler.addons.client.lod.IslandData
import geiler.addons.client.lod.IslandStoreFormat
import geiler.addons.client.lod.ShellExtractor
import geiler.addons.client.macros.sim.EtherwarpMath
import geiler.addons.client.macros.sim.EtherwarpSim
import geiler.addons.client.utility.ClientChunks
import geiler.addons.client.utility.ModPaths
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import java.io.IOException
import java.nio.file.Files
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.floor
import kotlin.math.max

/**
 * Read-only Island LOD terrain bridge for [TikiMacro] / [TikiLivePlanner]:
 * Loads the persisted `island-lod/main/foraging_3.bin` Torrhus Canyon shell cache asynchronously and provides a
 * hybrid 3D collision & ground probe ([hybridProbe]) that seamlessly extends live loaded chunks across the entire
 * canyon without modifying any `lod/` files.
 */
object TikiLodTerrain {
    private const val KIND_PASSABLE = 0
    private const val KIND_LEAVES = 1
    private const val KIND_SOLID_FLOOR = 2

    private const val PACK_Y_MASK = 0xFFF
    private const val PACK_FACE_DOWN_BIT = 1 shl 12
    private const val PACK_LEAVES_BIT = 1 shl 13
    private const val Y_BIAS = 1024

    class ColumnShell(
        val packedEntries: IntArray,
        val minWorldY: Int,
        val topSolidY: Int,
        val topStandableY: Int,
    )

    class ChunkShell(
        val x: Int,
        val z: Int,
        val columns: Array<ColumnShell?>,
    )

    class LodWorld(
        val key: String,
        private val chunks: ConcurrentHashMap<Long, ChunkShell>,
    ) {
        fun chunkCount(): Int = chunks.size

        fun hasChunk(chunkX: Int, chunkZ: Int): Boolean = chunks.containsKey(packChunk(chunkX, chunkZ))

        /** Reconstructs 3D occupancy ([EtherwarpMath.SOLID] or [EtherwarpMath.PASSABLE]) at world voxel ([wx], [wy], [wz]). */
        fun flags(wx: Int, wy: Int, wz: Int): Int {
            val chunk = chunks[packChunk(Math.floorDiv(wx, 16), Math.floorDiv(wz, 16))] ?: return EtherwarpMath.PASSABLE
            val col = chunk.columns[colIdx(Math.floorMod(wx, 16), Math.floorMod(wz, 16))] ?: return EtherwarpMath.PASSABLE
            if (wy < col.minWorldY) return EtherwarpMath.PASSABLE
            val keyY = wy + Y_BIAS
            val entries = col.packedEntries
            var lo = 0
            var hi = entries.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val my = entries[mid] and PACK_Y_MASK
                if (my == keyY) return EtherwarpMath.SOLID
                if (my < keyY) lo = mid + 1 else hi = mid - 1
            }
            if (lo < entries.size) {
                val above = entries[lo]
                // Interior rock: the first solid shell block above has opaque rock directly underneath it.
                if ((above and PACK_FACE_DOWN_BIT) == 0) return EtherwarpMath.SOLID
            }
            return EtherwarpMath.PASSABLE
        }

        fun isLeavesAt(wx: Int, wy: Int, wz: Int): Boolean {
            val chunk = chunks[packChunk(Math.floorDiv(wx, 16), Math.floorDiv(wz, 16))] ?: return false
            val col = chunk.columns[colIdx(Math.floorMod(wx, 16), Math.floorMod(wz, 16))] ?: return false
            val keyY = wy + Y_BIAS
            val entries = col.packedEntries
            var lo = 0
            var hi = entries.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val my = entries[mid] and PACK_Y_MASK
                if (my == keyY) return (entries[mid] and PACK_LEAVES_BIT) != 0
                if (my < keyY) lo = mid + 1 else hi = mid - 1
            }
            return false
        }

        fun isStandable(wx: Int, wy: Int, wz: Int): Boolean {
            if (flags(wx, wy, wz) and EtherwarpMath.OBSTRUCTS == 0) return false
            if (isLeavesAt(wx, wy, wz)) return false
            if (flags(wx, wy + 1, wz) and EtherwarpMath.OBSTRUCTS != 0) return false
            if (flags(wx, wy + 2, wz) and EtherwarpMath.OBSTRUCTS != 0) return false
            return true
        }

        fun findGroundBelow(wx: Int, startY: Int, wz: Int, maxDrop: Int): Int? {
            for (drop in 0..maxDrop) {
                val feetY = startY - drop
                val floorY = feetY - 1
                if (isStandable(wx, floorY, wz)) return floorY
                if (flags(wx, feetY, wz) and EtherwarpMath.OBSTRUCTS != 0) return null
            }
            return null
        }

        fun surfaceY(wx: Int, wz: Int): Int? {
            val chunk = chunks[packChunk(Math.floorDiv(wx, 16), Math.floorDiv(wz, 16))] ?: return null
            val col = chunk.columns[colIdx(Math.floorMod(wx, 16), Math.floorMod(wz, 16))] ?: return null
            return if (col.topSolidY > Int.MIN_VALUE / 2) col.topSolidY else null
        }

        fun maxSurfaceYInRadius(cx: Int, cz: Int, radius: Int): Int? {
            var best = Int.MIN_VALUE
            var x = cx - radius
            while (x <= cx + radius) {
                var z = cz - radius
                while (z <= cz + radius) {
                    val sy = surfaceY(x, z)
                    if (sy != null && sy > best) best = sy
                    z += 4
                }
                x += 4
            }
            return if (best > Int.MIN_VALUE) best else null
        }

        /** Maximum terrain surface Y along the local corridor segment `(x0,z0) -> (x1,z1)` within `±halfWidth`. */
        fun maxSurfaceYAlongSegment(x0: Double, z0: Double, x1: Double, z1: Double, halfWidth: Int = 6): Int? {
            val dx = x1 - x0
            val dz = z1 - z0
            val len = kotlin.math.hypot(dx, dz).coerceAtLeast(1.0)
            val steps = (len / 4.0).toInt().coerceIn(2, 48)
            val rx = -dz / len
            val rz = dx / len
            var best = Int.MIN_VALUE
            for (i in 0..steps) {
                val t = i.toDouble() / steps.toDouble()
                val bx = x0 + dx * t
                val bz = z0 + dz * t
                var lat = -halfWidth
                while (lat <= halfWidth) {
                    val sy = surfaceY(floor(bx + rx * lat).toInt(), floor(bz + rz * lat).toInt())
                    if (sy != null && sy > best) best = sy
                    lat += 3
                }
            }
            return if (best > Int.MIN_VALUE) best else null
        }
    }

    @Volatile
    private var cachedWorld: LodWorld? = null
    private val loading = AtomicBoolean(false)

    @JvmStatic
    fun isAvailable(): Boolean = cachedWorld != null

    @JvmStatic
    fun chunkCount(): Int = cachedWorld?.chunkCount() ?: 0

    @JvmStatic
    fun world(): LodWorld? = cachedWorld

    /** Starts async load of `island-lod/main/foraging_3.bin` once if present on disk. */
    fun ensureLoadedAsync(log: ((String) -> Unit)? = null) {
        if (cachedWorld != null || !loading.compareAndSet(false, true)) return
        val file = ModPaths.dir().resolve("island-lod").resolve("main").resolve("foraging_3.bin")
        val thread = Thread({
            try {
                if (!Files.isRegularFile(file)) {
                    log?.invoke("lod skip missing ${file.fileName}")
                    return@Thread
                }
                val bytes = Files.readAllBytes(file)
                val data = IslandStoreFormat.decode(bytes)
                if (data == null) {
                    log?.invoke("lod skip decode failed ${file.fileName}")
                    return@Thread
                }
                val built = buildFromIslandData(data)
                cachedWorld = built
                log?.invoke("lod loaded key=${built.key} chunks=${built.chunkCount()} sizeKB=${bytes.size / 1024}")
            } catch (_: IOException) {
                // Best-effort offline terrain cache.
            } catch (_: RuntimeException) {
                // Best-effort offline terrain cache.
            } finally {
                loading.set(false)
            }
        }, "GeilerAddons Tiki LOD Loader")
        thread.isDaemon = true
        thread.start()
    }

    /** Hybrid collision probe: uses live chunk state when loaded, falling back to Torrhus LOD shell cache beyond chunk range. */
    fun hybridProbe(level: ClientLevel): EtherwarpMath.Probe {
        val live = EtherwarpSim.probe(level)
        val lod = cachedWorld ?: return live
        // A trace stays in one chunk for many blocks, so the last answer is kept.
        var lastX = Int.MIN_VALUE
        var lastZ = Int.MIN_VALUE
        var loaded = false
        return EtherwarpMath.Probe { x, y, z ->
            val chunkX = x shr 4
            val chunkZ = z shr 4
            if (chunkX != lastX || chunkZ != lastZ) {
                lastX = chunkX
                lastZ = chunkZ
                loaded = ClientChunks.isLoaded(level, chunkX, chunkZ)
            }
            if (loaded) {
                live.flags(x, y, z)
            } else {
                lod.flags(x, y, z)
            }
        }
    }

    /** Finds a clear standable floor vertically below ([wx], [wz]) in either live world or LOD cache. */
    fun findHybridGroundBelow(level: ClientLevel, wx: Int, startFeetY: Double, wz: Int, maxDrop: Int): BlockPos? {
        val startY = floor(startFeetY + 0.25).toInt()
        if (ClientChunks.isLoaded(level, wx shr 4, wz shr 4)) {
            return TikiTerrainProbes.findClearGroundBelow(level, net.minecraft.world.phys.Vec3(wx + 0.5, startFeetY, wz + 0.5), maxDrop)
        }
        val lod = cachedWorld ?: return null
        val floorY = lod.findGroundBelow(wx, startY, wz, maxDrop) ?: return null
        return BlockPos(wx, floorY, wz)
    }

    /** Returns a terrain-hugging orbit altitude clear of nearby roofs/cliffs around ([cx], [cz]) without sky-rocketing. */
    @JvmStatic
    @JvmOverloads
    fun recommendedOrbitSkyY(cx: Int, cz: Int, radius: Int = 32, fallbackMinY: Double = 152.0): Double {
        val effRadius = radius.coerceAtMost(32)
        val maxLod = cachedWorld?.maxSurfaceYInRadius(cx, cz, effRadius) ?: return fallbackMinY.coerceAtMost(165.0)
        return max(fallbackMinY.coerceAtMost(156.0), maxLod + 9.0).coerceAtMost(max(165.0, maxLod + 7.0))
    }

    /**
     * Terrain-hugging corridor flight ceiling along `(x0,z0) -> (x1,z1)`: clears actual obstacles on that segment by
     * [clearance] blocks without inflating to a distant island peak (`<= 165` unless terrain underfoot exceeds it).
     */
    @JvmStatic
    @JvmOverloads
    fun recommendedCorridorSkyY(
        x0: Double,
        z0: Double,
        x1: Double,
        z1: Double,
        startY: Double,
        goalY: Double,
        clearance: Double = 8.5,
        hardCapY: Double = 165.0,
    ): Double {
        val endpointsTop = max(startY, goalY)
        val segMax = cachedWorld?.maxSurfaceYAlongSegment(x0, z0, x1, z1, 6)?.toDouble()
        val desired = if (segMax != null) max(endpointsTop + 6.0, segMax + clearance) else endpointsTop + clearance
        val ceiling = max(hardCapY, if (segMax != null) segMax + clearance else endpointsTop + 12.0)
        return desired.coerceAtMost(minOf(ceiling, endpointsTop + 18.0))
    }

    /** Converts a decoded [IslandData] snapshot into an indexed [LodWorld] collision & floor query structure. */
    @JvmStatic
    fun buildFromIslandData(data: IslandData): LodWorld {
        val paletteKinds = IntArray(data.paletteSize()) { id -> classifyBlockName(data.paletteName(id)) }
        val map = ConcurrentHashMap<Long, ChunkShell>(max(16, data.chunkCount() * 2))
        for (rec in data.records()) {
            val shell = buildChunkShell(rec, paletteKinds)
            map[packChunk(rec.x, rec.z)] = shell
        }
        return LodWorld(data.key, map)
    }

    private fun buildChunkShell(rec: ChunkRecord, paletteKinds: IntArray): ChunkShell {
        val columnsRaw = arrayOfNulls<ArrayList<Int>>(256)
        val topSolid = IntArray(256) { Int.MIN_VALUE }
        val topStandable = IntArray(256) { Int.MIN_VALUE }
        val minY = rec.minSection * 16

        for (i in rec.blocks.indices) {
            val stateId = rec.states[i]
            val kind = if (stateId in paletteKinds.indices) paletteKinds[stateId] else KIND_SOLID_FLOOR
            if (kind == KIND_PASSABLE) continue

            val packed = rec.blocks[i]
            val lx = ShellExtractor.unpackX(packed)
            val lz = ShellExtractor.unpackZ(packed)
            val wy = minY + ShellExtractor.unpackY(packed)
            val faces = ShellExtractor.unpackFaces(packed)
            val idx = colIdx(lx, lz)

            val encodedY = (wy + Y_BIAS).coerceIn(0, PACK_Y_MASK)
            val entry = encodedY or
                (if ((faces and ShellExtractor.FACE_DOWN) != 0) PACK_FACE_DOWN_BIT else 0) or
                (if (kind == KIND_LEAVES) PACK_LEAVES_BIT else 0)

            var list = columnsRaw[idx]
            if (list == null) {
                list = ArrayList(12)
                columnsRaw[idx] = list
            }
            list.add(entry)
            if (wy > topSolid[idx]) topSolid[idx] = wy
            if (kind == KIND_SOLID_FLOOR && (faces and ShellExtractor.FACE_UP) != 0 && wy > topStandable[idx]) {
                topStandable[idx] = wy
            }
        }

        val cols = arrayOfNulls<ColumnShell>(256)
        for (idx in 0 until 256) {
            val raw = columnsRaw[idx] ?: continue
            raw.sortBy { it and PACK_Y_MASK }
            val arr = IntArray(raw.size) { raw[it] }
            cols[idx] = ColumnShell(arr, minY, topSolid[idx], topStandable[idx])
        }
        return ChunkShell(rec.x, rec.z, cols)
    }

    private fun classifyBlockName(name: String): Int {
        val id = name.lowercase(Locale.ROOT).substringAfter(':')
        if (id == "air" || id == "cave_air" || id == "void_air") return KIND_PASSABLE
        if (id.contains("leaves") || id == "azalea" || id == "flowering_azalea") return KIND_LEAVES
        if (
            id == "short_grass" || id == "tall_grass" || id == "fern" || id == "large_fern" ||
            id == "crimson_roots" || id == "warped_roots" || id == "nether_sprouts" ||
            id == "dead_bush" || id == "seagrass" || id == "tall_seagrass" ||
            id == "water" || id == "lava" || id == "cobweb" || id == "vine" ||
            id.endsWith("_vines") || id.endsWith("_vines_plant") ||
            id.endsWith("_head") || id.endsWith("_skull") || id.endsWith("_wall_head") || id.endsWith("_wall_skull") ||
            id.endsWith("mushroom") || id.contains("fungus") || id.contains("flower") ||
            id == "dandelion" || id == "poppy" || id == "blue_orchid" || id == "allium" ||
            id == "torch" || id == "wall_torch" || id == "redstone_torch" || id == "soul_torch" ||
            id.endsWith("_carpet") || id == "moss_carpet" || id == "snow" || id == "sugar_cane"
        ) {
            return KIND_PASSABLE
        }
        return KIND_SOLID_FLOOR
    }

    private fun colIdx(lx: Int, lz: Int): Int = lx + (lz shl 4)

    private fun packChunk(cx: Int, cz: Int): Long = (cx.toLong() shl 32) or (cz.toLong() and 0xFFFFFFFFL)
}
