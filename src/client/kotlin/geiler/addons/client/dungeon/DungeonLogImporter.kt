package geiler.addons.client.dungeon

import geiler.addons.client.profit.ProfitRules
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.ModPaths
import geiler.addons.client.utility.Sha256
import net.fabricmc.loader.api.FabricLoader
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream

/**
 * Background, time-sliced importer that scans Minecraft `*.log` / `*.log.gz` files for opened dungeon chest
 * rewards and Kismet Feather uses without freezing the game. Tracks already-processed files and chest
 * fingerprints in `dungeon-profit-log-import.json` so re-running never double-counts.
 */
object DungeonLogImporter {
    private const val MANIFEST_FILE = "dungeon-profit-log-import.json"
    private const val SLICE_BUDGET_NS = 15_000_000L
    private const val SLICE_PAUSE_MS = 25L
    private const val MAX_SEEN_CHESTS = 50_000

    class ImportedFile {
        var size: Long = 0L
        var lastModifiedMs: Long = 0L
        var chests: Int = 0
    }

    class Manifest {
        var files: LinkedHashMap<String, ImportedFile> = LinkedHashMap()
        var seenChests: LinkedHashSet<String> = LinkedHashSet()
    }

    /** Extracted totals ready to merge into `ledger.total` on the client thread. */
    class BatchResult(
        val filesScanned: Int,
        val filesSkipped: Int,
        val chestsAdded: Int,
        val kismetsAdded: Int,
        val buckets: Map<String, ProfitRules.Bucket>,
        val cancelled: Boolean,
        val error: String? = null,
    )

    private val running = AtomicBoolean(false)
    private val cancelled = AtomicBoolean(false)

    @Volatile var filesDone = 0
        private set
    @Volatile var filesTotal = 0
        private set
    @Volatile var chestsFound = 0
        private set
    @Volatile var statusText = "Idle"
        private set

    fun isRunning(): Boolean = running.get()

    fun cancel() {
        if (running.get()) {
            cancelled.set(true)
            statusText = "Cancelling..."
        }
    }

    fun clearHistory(): Boolean {
        if (running.get()) return false
        val path = manifestPath() ?: return false
        val empty = Manifest()
        ClientJsonFile.writeAsync(path, ClientJsonFile.GSON.toJson(empty))
        statusText = "Import history cleared."
        return true
    }

    fun defaultLogsDir(): Path = FabricLoader.getInstance().gameDir.resolve("logs")

    /**
     * Starts an async chunked scan over the instance's `logs/` folder plus an optional extra folder.
     * [onComplete] is invoked on the background thread; callers must hop to `ClientThread.run` to touch MC/ledger state.
     */
    fun start(
        extraFolder: String,
        includeEssence: Boolean,
        estimateCosts: Boolean,
        resolveItemId: (String) -> String?,
        onComplete: (BatchResult) -> Unit,
    ): Boolean {
        if (!running.compareAndSet(false, true)) return false
        cancelled.set(false)
        filesDone = 0
        filesTotal = 0
        chestsFound = 0
        statusText = "Finding log files..."

        Thread({
            try {
                val result = runScan(extraFolder, includeEssence, estimateCosts, resolveItemId)
                statusText = when {
                    result.error != null -> "Failed: ${result.error}"
                    result.cancelled -> "Cancelled (${result.chestsAdded} chests found)"
                    else -> "Done: +${result.chestsAdded} chests from ${result.filesScanned} logs"
                }
                onComplete(result)
            } catch (error: Exception) {
                val msg = error.message ?: error.javaClass.simpleName
                statusText = "Failed: $msg"
                onComplete(BatchResult(0, 0, 0, 0, emptyMap(), false, msg))
            } finally {
                running.set(false)
            }
        }, "geileraddons-dungeon-log-import").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
            start()
        }
        return true
    }

    /** Pure scan over explicit files (also callable from offline checks without FabricLoader). */
    @JvmStatic
    fun scanFile(
        path: Path,
        includeEssence: Boolean,
        estimateCosts: Boolean,
        seenChests: MutableSet<String>,
        resolveItemId: (String) -> String?,
        intoBuckets: MutableMap<String, ProfitRules.Bucket>,
        throttle: Boolean = false,
    ): IntArray {
        val fileKey = path.fileName.toString()
        val block = DungeonProfitRules.ChestBlock()
        var currentFloor: DungeonFloor? = null
        var pendingRngFloor: DungeonFloor? = null
        var preferMaster = false
        var chestsAdded = 0
        var kismetsAdded = 0
        var lastChatTime = ""
        var chestIndexInFile = 0
        var sliceStart = System.nanoTime()

        fun commitChest(chest: DungeonProfitRules.ParsedChest, time: String) {
            chestIndexInFile++
            val floor = pendingRngFloor
                ?: DungeonProfitRules.inferFloorFromItems(chest.items, preferMaster)
                ?: currentFloor
            pendingRngFloor = null
            if (floor != null && floor.master()) preferMaster = true
            val sigInput = "$fileKey|$time|${chest.tier}|$chestIndexInFile|" +
                chest.items.joinToString(",") { "${it.displayName}:${it.amount}" }
            val fingerprint = Sha256.hex(sigInput.toByteArray(StandardCharsets.UTF_8)).take(20)
            if (!seenChests.add(fingerprint)) return
            while (seenChests.size > MAX_SEEN_CHESTS) {
                val iter = seenChests.iterator()
                if (iter.hasNext()) {
                    iter.next()
                    iter.remove()
                }
            }
            val key = DungeonProfitRules.bucketKey(floor)
            val bucket = intoBuckets.getOrPut(key) {
                ProfitRules.Bucket().also { it.name = DungeonProfitRules.bucketTitle(floor) }
            }
            for (item in chest.items) {
                if (item.isEssence && !includeEssence) continue
                val id = resolveItemId(item.displayName) ?: DungeonProfitRules.fallbackItemId(item.displayName) ?: continue
                bucket.items.merge(id, item.amount, Long::plus)
            }
            if (estimateCosts) {
                bucket.spent += DungeonProfitRules.estimateChestCost(floor, chest.tier, chest.items)
            }
            bucket.counters.merge("chests", 1.0, Double::plus)
            chestsAdded++
        }

        openReader(path).use { reader ->
            var lineCount = 0
            while (true) {
                if (throttle && cancelled.get()) break
                val raw = reader.readLine() ?: break
                lineCount++
                if (throttle && (lineCount and 0xFF) == 0 && System.nanoTime() - sliceStart >= SLICE_BUDGET_NS) {
                    try {
                        Thread.sleep(SLICE_PAUSE_MS)
                    } catch (_: InterruptedException) {
                        cancelled.set(true)
                        break
                    }
                    sliceStart = System.nanoTime()
                }
                val chat = DungeonProfitRules.parseLogChatLine(raw)
                if (chat == null) {
                    block.flush()?.let { commitChest(it, lastChatTime) }
                    continue
                }
                lastChatTime = chat.time
                val finished = block.offer(chat.text)
                if (finished != null) commitChest(finished, chat.time)

                DungeonProfitRules.parseFloorBanner(chat.text)?.let { floor ->
                    currentFloor = floor
                    preferMaster = floor.master()
                }
                DungeonProfitRules.parseRngMeterFloor(chat.text)?.let { floor ->
                    pendingRngFloor = floor
                    preferMaster = floor.master()
                }
                if (DungeonProfitRules.isKismetLine(chat.text)) {
                    val kismetKey = DungeonProfitRules.bucketKey(currentFloor)
                    val kismetSig = Sha256.hex("KISMET|$fileKey|${chat.time}|$kismetsAdded".toByteArray(StandardCharsets.UTF_8)).take(20)
                    if (seenChests.add(kismetSig)) {
                        val bucket = intoBuckets.getOrPut(kismetKey) {
                            ProfitRules.Bucket().also { it.name = DungeonProfitRules.bucketTitle(currentFloor) }
                        }
                        bucket.used.merge(DungeonProfitRules.KISMET_ID, 1L, Long::plus)
                        bucket.counters.merge("kismets", 1.0, Double::plus)
                        kismetsAdded++
                    }
                }
            }
            block.flush()?.let { commitChest(it, lastChatTime) }
        }
        return intArrayOf(chestsAdded, kismetsAdded)
    }

    private fun runScan(
        extraFolder: String,
        includeEssence: Boolean,
        estimateCosts: Boolean,
        resolveItemId: (String) -> String?,
    ): BatchResult {
        val liveLogsDir = defaultLogsDir().toAbsolutePath().normalize()
        val liveLatest = liveLogsDir.resolve("latest.log").normalize()
        val dirs = LinkedHashSet<Path>()
        if (Files.isDirectory(liveLogsDir)) dirs.add(liveLogsDir)
        val trimmedExtra = extraFolder.trim()
        if (trimmedExtra.isNotEmpty()) {
            try {
                val p = Path.of(trimmedExtra).toAbsolutePath().normalize()
                if (Files.isDirectory(p)) dirs.add(p)
            } catch (_: Exception) {
                // Ignore invalid path; default dir still scanned.
            }
        }
        val candidates = ArrayList<Path>()
        for (dir in dirs) {
            Files.list(dir).use { stream ->
                stream.forEach { file ->
                    if (!Files.isRegularFile(file)) return@forEach
                    val name = file.fileName.toString().lowercase(Locale.ROOT)
                    if (name.startsWith("debug")) return@forEach
                    if (!name.endsWith(".log") && !name.endsWith(".log.gz")) return@forEach
                    // Skip the actively written current-session latest.log so live chests are not double-counted.
                    if (file.toAbsolutePath().normalize() == liveLatest) return@forEach
                    candidates.add(file)
                }
            }
        }
        candidates.sortBy { it.fileName.toString() }
        filesTotal = candidates.size

        val manifestPath = manifestPath()
        val manifestResult = manifestPath?.let { ClientJsonFile.readResult(it, Manifest::class.java) }
        val manifestFailed = manifestResult != null && manifestResult.exists && !manifestResult.valid()
        val manifest = manifestResult?.value ?: Manifest()

        val merged = LinkedHashMap<String, ProfitRules.Bucket>()
        var filesScanned = 0
        var filesSkipped = 0
        var totalChests = 0
        var totalKismets = 0

        for (file in candidates) {
            if (cancelled.get()) break
            val key = file.toAbsolutePath().normalize().toString()
            val size = try { Files.size(file) } catch (_: Exception) { -1L }
            val mtime = try { Files.getLastModifiedTime(file).toMillis() } catch (_: Exception) { -1L }
            val prev = manifest.files[key]
            if (prev != null && prev.size == size && prev.lastModifiedMs == mtime) {
                filesSkipped++
                filesDone++
                continue
            }
            statusText = "Scanning logs (${filesDone + 1}/$filesTotal)..."
            try {
                val counts = scanFile(file, includeEssence, estimateCosts, manifest.seenChests, resolveItemId, merged, throttle = true)
                totalChests += counts[0]
                totalKismets += counts[1]
                chestsFound = totalChests
                if (!cancelled.get()) {
                    manifest.files[key] = ImportedFile().also {
                        it.size = size
                        it.lastModifiedMs = mtime
                        it.chests = counts[0]
                    }
                    filesScanned++
                }
            } catch (_: Exception) {
                // Skip unreadable/corrupt archive and keep going.
            }
            filesDone++
            try {
                Thread.sleep(SLICE_PAUSE_MS)
            } catch (_: InterruptedException) {
                cancelled.set(true)
                break
            }
        }

        if (manifestPath != null && !manifestFailed && (filesScanned > 0 || totalChests > 0 || totalKismets > 0)) {
            ClientJsonFile.writeAsync(manifestPath, ClientJsonFile.GSON.toJson(manifest))
        }
        return BatchResult(filesScanned, filesSkipped, totalChests, totalKismets, merged, cancelled.get())
    }

    private fun openReader(path: Path): BufferedReader {
        val raw = Files.newInputStream(path)
        val stream = if (path.fileName.toString().lowercase(Locale.ROOT).endsWith(".gz")) GZIPInputStream(raw) else raw
        return BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8), 16 * 1024)
    }

    private fun manifestPath(): Path? = ModPaths.fileOrNull(MANIFEST_FILE)
}
