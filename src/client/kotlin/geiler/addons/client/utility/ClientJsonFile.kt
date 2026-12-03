package geiler.addons.client.utility

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import geiler.addons.GeilerAddons
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.jvm.JvmField
import kotlin.jvm.JvmRecord
import kotlin.jvm.JvmStatic
import net.fabricmc.loader.api.FabricLoader
import geiler.addons.client.utility.ClientJsonFile

/** Bounded, off-thread JSON persistence shared by the dungeon catalogs. */
object ClientJsonFile {
    const val MAX_FILE_BYTES = 1_048_576
    const val MAX_PACKAGE_BYTES = 262_144
    const val MAX_ENTRIES = 2_000

    @JvmField
    val GSON: Gson = GsonBuilder().setPrettyPrinting().create()

    @JvmRecord
    data class ReadResult<T>(val exists: Boolean, val value: T?, val error: String?) {
        fun valid(): Boolean = error == null
    }

    @JvmRecord
    data class Write(val path: Path, val bytes: ByteArray)

    private val writer: ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread(task, "GeilerAddons dungeon data writer").apply { isDaemon = true }
    }

    private val failedReadPaths = ConcurrentHashMap.newKeySet<Path>()
    private var pendingFailures = FailureWindow()

    @JvmStatic
    @Throws(IOException::class)
    fun openBundledResource(anchor: Class<*>?, resource: String?): InputStream {
        if (anchor == null || resource == null || resource.isBlank()) {
            throw IOException("Missing bundled resource location")
        }
        anchor.getResourceAsStream(resource)?.let { return it }
        val modPath = if (resource.startsWith("/")) resource.substring(1) else resource
        val packaged = FabricLoader.getInstance().getModContainer(GeilerAddons.MOD_ID)
            .flatMap { container -> container.findPath(modPath) }
            .orElseThrow { IOException("Bundled resource is missing: $modPath") }
        return Files.newInputStream(packaged)
    }

    @JvmStatic
    fun <T> read(path: Path?, type: Class<T>?): T? = readResult<T>(path, type).value

    @JvmStatic
    fun <T> readResult(path: Path?, type: Class<T>?): ClientJsonFile.ReadResult<T> {
        if (path == null || type == null) {
            return ClientJsonFile.ReadResult<T>(false, null, "missing path or type")
        }
        try {
            if (!Files.exists(path)) {
                clearLoadFailed(path)
                return ClientJsonFile.ReadResult<T>(false, null, null)
            }
            if (!Files.isRegularFile(path)) {
                markLoadFailed(path)
                return ClientJsonFile.ReadResult<T>(true, null, "path is not a regular file")
            }
            val size = Files.size(path)
            if (size <= 0 || size > ClientJsonFile.MAX_FILE_BYTES) {
                markLoadFailed(path)
                return ClientJsonFile.ReadResult<T>(true, null, "file size is outside the allowed range")
            }
            val json = Files.readString(path, StandardCharsets.UTF_8)
            val value = ClientJsonFile.GSON.fromJson(json, type)
            return if (value == null) {
                markLoadFailed(path)
                ClientJsonFile.ReadResult<T>(true, null, "JSON did not contain a value")
            } else {
                clearLoadFailed(path)
                ClientJsonFile.ReadResult<T>(true, value, null)
            }
        } catch (error: IOException) {
            return readFailure(path, error)
        } catch (error: RuntimeException) {
            return readFailure(path, error)
        }
    }

    @JvmStatic
    fun isLoadFailed(path: Path?): Boolean = normalizePath(path)?.let { failedReadPaths.contains(it) } == true

    /** Latches [path] as failed-to-load so later saves refuse to overwrite it, and saves a `.corrupt-<ts>.bak` copy. */
    @JvmStatic
    fun markLoadFailed(path: Path?): Path? {
        val key = normalizePath(path) ?: return null
        val newlyFailed = failedReadPaths.add(key)
        return if (newlyFailed) backupCorruptFile(key) else null
    }

    @JvmStatic
    fun clearLoadFailed(path: Path?) {
        normalizePath(path)?.let { failedReadPaths.remove(it) }
    }

    /** Copies an unreadable regular file to `<name>.corrupt-<epochMs>.bak` without overwriting existing backups. */
    @JvmStatic
    fun backupCorruptFile(path: Path?): Path? {
        val key = normalizePath(path) ?: return null
        return try {
            if (!Files.isRegularFile(key) || Files.size(key) <= 0L) return null
            val parent = key.parent ?: return null
            val baseName = key.fileName?.toString() ?: return null
            val stamp = System.currentTimeMillis()
            var candidate = parent.resolve("$baseName.corrupt-$stamp.bak")
            var suffix = 1
            while (Files.exists(candidate) && suffix <= 32) {
                candidate = parent.resolve("$baseName.corrupt-$stamp-$suffix.bak")
                suffix++
            }
            if (Files.exists(candidate)) return null
            Files.copy(key, candidate)
            GeilerAddons.LOGGER.warn("Backed up unreadable file {} to {}", key, candidate)
            candidate
        } catch (error: IOException) {
            GeilerAddons.LOGGER.warn("Could not back up unreadable file {}", key, error)
            null
        }
    }

    private fun normalizePath(path: Path?): Path? = path?.toAbsolutePath()?.normalize()

    @JvmStatic
    fun writeAsync(path: Path?, json: String?): Future<Boolean> =
        synchronized(ClientJsonFile::class.java) { writeAsyncLocked(path, json) }

    private fun writeAsyncLocked(path: Path?, json: String?): Future<Boolean> {
        if (path == null || json == null) {
            pendingFailures.failed = true
            return CompletableFuture.completedFuture(false)
        }
        val bytes = json.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size > ClientJsonFile.MAX_FILE_BYTES) {
            GeilerAddons.LOGGER.error(
                "Refusing to write oversized client JSON file {} ({} bytes)",
                path,
                bytes.size,
            )
            pendingFailures.failed = true
            return CompletableFuture.completedFuture(false)
        }
        return writeBatchAsyncLocked(listOf(Write(path, bytes)))
    }

    /** Writes all data files first and the index last on one serialized worker. */
    @JvmStatic
    fun writeBatchAsync(writes: List<Write?>?): Future<Boolean> =
        synchronized(ClientJsonFile::class.java) { writeBatchAsyncLocked(writes) }

    private fun writeBatchAsyncLocked(writes: List<Write?>?): Future<Boolean> {
        if (writes.isNullOrEmpty()) {
            pendingFailures.failed = true
            return CompletableFuture.completedFuture(false)
        }

        val snapshot = ArrayList<ClientJsonFile.Write>(writes.size)
        for (write in writes) {
            if (write == null || write.path == null || write.bytes == null ||
                write.bytes.size > ClientJsonFile.MAX_FILE_BYTES
            ) {
                GeilerAddons.LOGGER.error("Refusing an invalid or oversized client JSON write batch")
                pendingFailures.failed = true
                return CompletableFuture.completedFuture(false)
            }
            if (isLoadFailed(write.path)) {
                GeilerAddons.LOGGER.warn(
                    "Refusing to overwrite {} because its previous read failed; corrupt backup preserved",
                    write.path,
                )
                return CompletableFuture.completedFuture(false)
            }
            snapshot.add(ClientJsonFile.Write(write.path, write.bytes.clone()))
        }

        val batchFailures = pendingFailures
        return writer.submit<Boolean> {
            try {
                for (write in snapshot) {
                    try {
                        geiler.addons.client.utility.AtomicFiles.writeBytes(write.path, write.bytes)
                    } catch (error: IOException) {
                        batchFailures.failed = true
                        GeilerAddons.LOGGER.error("Could not write client JSON file {}", write.path, error)
                        return@submit false
                    }
                }
                true
            } catch (error: RuntimeException) {
                batchFailures.failed = true
                throw error
            } catch (error: Error) {
                batchFailures.failed = true
                throw error
            }
        }
    }

    @JvmStatic
    fun flushAndReport(): Boolean {
        val barrier: Future<Boolean>
        synchronized(ClientJsonFile::class.java) {
            val drained = pendingFailures
            pendingFailures = FailureWindow()
            barrier = writer.submit<Boolean> { !drained.failed }
        }
        return try {
            if (barrier.get() == false) {
                GeilerAddons.LOGGER.error("A client JSON save did not complete")
                false
            } else {
                true
            }
        } catch (error: Exception) {
            GeilerAddons.LOGGER.error("Could not wait for client JSON save", error)
            false
        }
    }

    @JvmStatic
    fun flush() {
        flushAndReport()
    }

    private fun <T> readFailure(path: Path, error: Exception): ClientJsonFile.ReadResult<T> {
        GeilerAddons.LOGGER.warn("Could not read client JSON file {}", path, error)
        markLoadFailed(path)
        return ClientJsonFile.ReadResult(
            true,
            null,
            error.message ?: error.javaClass.simpleName,
        )
    }

    private class FailureWindow {
        @Volatile
        var failed: Boolean = false
    }
}
