package geiler.addons.client.inventory

import geiler.addons.GeilerAddons
import geiler.addons.client.utility.AtomicFiles
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.jvm.JvmName
import kotlin.jvm.JvmRecord
import kotlin.jvm.JvmStatic
import net.fabricmc.loader.api.FabricLoader

/** Java-facing persistence entrypoints for the Kotlin-backed local inventory-controls store. */
object PlayerInventoryControlsStore {
    @JvmRecord
    internal data class LoadResult(val success: Boolean, val data: PlayerInventoryControlsData?)

    private val session = PlayerInventoryControlsStoreSession(FabricLoader.getInstance().configDir)

    @JvmStatic
    fun load(): PlayerInventoryControlsData = session.load()

    @JvmStatic
    @JvmName("readForReload")
    internal fun readForReload(): PlayerInventoryControlsStore.LoadResult = session.readForReload()

    @JvmStatic
    fun flushForProfileImport(data: PlayerInventoryControlsData?): Boolean =
        session.flushForProfileImport(data)

    @JvmStatic
    fun save(data: PlayerInventoryControlsData?): Boolean = session.save(data)

    @JvmStatic
    fun saveLater(data: PlayerInventoryControlsData?) = session.saveLater(data)

    @JvmStatic
    fun awaitIdle(timeoutMillis: Long): Boolean = session.awaitIdle(timeoutMillis)
}

private const val WRITE_ATTEMPTS = 8
private const val RETRY_DELAY_MILLIS = 250L

/** One path-bound Inventory Controls store, used by the runtime and isolated persistence checks. */
internal class PlayerInventoryControlsStoreSession(configDirectory: Path) {
    private val directory: Path = configDirectory
        .resolve("geileraddons")
        .resolve("inventory-controls")
    private val file: Path = directory.resolve("controls.json")
    @Volatile
    private var persistenceBlocked = false
    private val pending = AtomicReference<PlayerInventoryControlsData?>()
    private val writer by lazy {
        Executors.newSingleThreadExecutor { task ->
            Thread(task, "GeilerAddons inventory controls writer").apply { isDaemon = true }
        }
    }

    /** Queues the newest state for a background write so a lock toggle never touches the disk on the game thread. */
    fun saveLater(data: PlayerInventoryControlsData?) {
        if (data == null) return
        pending.set(data)
        if (scheduled.compareAndSet(false, true)) writer.execute(::drain)
        if (!shutdownHookAdded) {
            shutdownHookAdded = true
            Runtime.getRuntime().addShutdownHook(Thread { pending.getAndSet(null)?.let(::save) })
        }
    }

    @Volatile
    private var shutdownHookAdded = false
    private val scheduled = AtomicBoolean(false)

    /** Writes the newest queued state. A failed write stays queued and is retried, so a briefly locked file never drops a binding. */
    private fun drain() {
        var failures = 0
        while (true) {
            val next = pending.get()
            if (next == null) {
                scheduled.set(false)
                // A saveLater may have queued between the read and the reset; take the slot back if so.
                if (pending.get() == null || !scheduled.compareAndSet(false, true)) return
                continue
            }
            if (save(next)) {
                pending.compareAndSet(next, null)
                failures = 0
                continue
            }
            if (persistenceBlocked || ++failures >= WRITE_ATTEMPTS) {
                scheduled.set(false)
                GeilerAddons.LOGGER.warn("[Inventory Controls] save failed after {} tries; kept in memory", failures)
                return
            }
            try {
                Thread.sleep(RETRY_DELAY_MILLIS)
            } catch (_: InterruptedException) {
                scheduled.set(false)
                return
            }
        }
    }

    /** Waits until queued writes finish; used by flushes and checks. */
    fun awaitIdle(timeoutMillis: Long): Boolean = try {
        writer.submit { }.get(timeoutMillis, TimeUnit.MILLISECONDS)
        true
    } catch (_: Exception) {
        false
    }

    @Synchronized
    fun load(): PlayerInventoryControlsData {
        val result = readFrom(file)
        persistenceBlocked = !result.success()
        if (persistenceBlocked) {
            GeilerAddons.LOGGER.warn("[Inventory Controls] could not read {}; changes will not be saved this session", file)
        }
        return if (result.success()) result.data()!! else PlayerInventoryControlsData.defaults()
    }

    @Synchronized
    fun readForReload(): PlayerInventoryControlsStore.LoadResult {
        val result = readFrom(file)
        persistenceBlocked = !result.success()
        return result
    }

    @Synchronized
    fun flushForProfileImport(data: PlayerInventoryControlsData?): Boolean {
        // Do not overwrite an invalid on-disk member with fallback defaults before the recovery snapshot.
        return persistenceBlocked || !readFrom(file).success() || save(data)
    }

    private fun readFrom(path: Path): PlayerInventoryControlsStore.LoadResult {
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            return PlayerInventoryControlsStore.LoadResult(true, PlayerInventoryControlsData.defaults())
        }
        try {
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) ||
                Files.size(path) > PlayerInventoryControlsCodec.MAX_JSON_CHARS * 4L
            ) {
                return PlayerInventoryControlsStore.LoadResult(false, null)
            }
            val decoded = PlayerInventoryControlsCodec.decode(Files.readString(path, StandardCharsets.UTF_8))
            val data = decoded.orElse(null)
            return if (data == null) {
                PlayerInventoryControlsStore.LoadResult(false, null)
            } else {
                PlayerInventoryControlsStore.LoadResult(true, data)
            }
        } catch (_: IOException) {
            return PlayerInventoryControlsStore.LoadResult(false, null)
        } catch (_: RuntimeException) {
            return PlayerInventoryControlsStore.LoadResult(false, null)
        }
    }

    @Synchronized
    fun save(data: PlayerInventoryControlsData?): Boolean {
        // Re-read every time, not latched: a briefly locked file must not switch saving off for the session.
        if (data == null || persistenceBlocked || !readFrom(file).success()) return false
        try {
            Files.createDirectories(directory)
            val bytes = PlayerInventoryControlsCodec.encode(data).toByteArray(StandardCharsets.UTF_8)
            if (bytes.size > PlayerInventoryControlsCodec.MAX_JSON_CHARS * 4L) return false
            AtomicFiles.writeBytes(file, bytes)
            return true
        } catch (_: IOException) {
            return false
        }
    }
}

// Keep the former Java record accessor call syntax available to the Kotlin core.
internal fun PlayerInventoryControlsStore.LoadResult.success(): Boolean = success

internal fun PlayerInventoryControlsStore.LoadResult.data(): PlayerInventoryControlsData? = data
