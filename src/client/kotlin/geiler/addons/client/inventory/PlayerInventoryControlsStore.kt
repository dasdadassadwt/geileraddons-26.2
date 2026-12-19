package geiler.addons.client.inventory

import geiler.addons.GeilerAddons
import geiler.addons.client.utility.AtomicFiles
import geiler.addons.client.utility.ClientJsonFile
import java.io.IOException
import java.nio.charset.CharacterCodingException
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

    @JvmStatic
    fun recoverBlocked(): PlayerInventoryControlsData? = session.recoverBlocked()
}

private const val WRITE_ATTEMPTS = 8
private const val RETRY_DELAY_MILLIS = 250L
private const val LOAD_RETRIES = 4
private const val LOAD_RETRY_DELAY_MILLIS = 50L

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
            if (saveIfStillQueued(next)) {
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

    /** Skips a state that recoverBlocked dropped while this writer was already holding it. */
    @Synchronized
    private fun saveIfStillQueued(data: PlayerInventoryControlsData): Boolean = pending.get() !== data || save(data)

    fun hasPendingWrite(): Boolean = pending.get() != null

    @Synchronized
    fun load(): PlayerInventoryControlsData {
        var read = readFrom(file)
        var attempts = 0
        while (read.status == Status.UNREADABLE && attempts++ < LOAD_RETRIES) {
            Thread.sleep(LOAD_RETRY_DELAY_MILLIS)
            read = readFrom(file)
        }
        persistenceBlocked = when (read.status) {
            Status.OK -> false
            Status.UNREADABLE -> {
                GeilerAddons.LOGGER.warn("[Inventory Controls] could not read {}; changes will not be saved until it can be", file)
                true
            }
            Status.DAMAGED -> !setAsideDamaged().also { aside ->
                if (!aside) GeilerAddons.LOGGER.warn("[Inventory Controls] {} is damaged and could not be set aside; changes will not be saved until it can", file)
            }
        }
        return read.result.data ?: PlayerInventoryControlsData.defaults()
    }

    /** Only reports whether the file reads; it never sets a damaged file aside, so a failed reload keeps the old locks on disk. */
    @Synchronized
    fun readForReload(): PlayerInventoryControlsStore.LoadResult {
        val read = readFrom(file)
        if (read.result.success) {
            persistenceBlocked = false
            // Edits queued while saving was blocked must not overwrite the file that was just loaded.
            pending.set(null)
        }
        return read.result
    }

    @Synchronized
    fun flushForProfileImport(data: PlayerInventoryControlsData?): Boolean {
        // An unreadable or damaged member is left for the import's own recovery snapshot, never overwritten here.
        return persistenceBlocked || readFrom(file).status != Status.OK || save(data)
    }

    /**
     * After a launch where the file was unreadable, returns its locks once a real file decodes and drops the session-only
     * edits still queued, so they cannot overwrite them. When the file is now missing or was damaged, there is nothing to
     * adopt: saving resumes, the queued session edits stay, and null is returned. Null too when nothing was blocked or it
     * is still blocked.
     */
    fun recoverBlocked(): PlayerInventoryControlsData? {
        if (!persistenceBlocked) return null
        return recoverBlockedLocked()
    }

    @Synchronized
    private fun recoverBlockedLocked(): PlayerInventoryControlsData? {
        if (!persistenceBlocked) return null
        val read = readFrom(file)
        if (read.status == Status.UNREADABLE || (read.status == Status.DAMAGED && !setAsideDamaged())) return null
        persistenceBlocked = false
        if (read.status != Status.OK || read.missing) {
            GeilerAddons.LOGGER.info("[Inventory Controls] {} has no locks to recover; saving resumes with this session's locks", file)
            return null
        }
        pending.set(null)
        GeilerAddons.LOGGER.info("[Inventory Controls] {} can be read again; saving resumes", file)
        return read.data
    }

    /** Backs up a non-empty damaged file, then removes it so the next save starts clean. A failed step leaves the original in place. */
    private fun setAsideDamaged(): Boolean {
        val backup = ClientJsonFile.backupCorruptFile(file)
        try {
            if (backup == null && Files.size(file) > 0L) return false
            Files.deleteIfExists(file)
        } catch (_: IOException) {
            if (backup != null) runCatching { Files.deleteIfExists(backup) }
            return false
        }
        GeilerAddons.LOGGER.warn("[Inventory Controls] {} was damaged; kept a backup {} and starting from defaults", file, backup)
        return true
    }

    private enum class Status { OK, DAMAGED, UNREADABLE }

    private class Read(val status: Status, val data: PlayerInventoryControlsData? = null, val missing: Boolean = false) {
        val result get() = PlayerInventoryControlsStore.LoadResult(status == Status.OK, data)
    }

    private fun readFrom(path: Path): Read {
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return Read(Status.OK, PlayerInventoryControlsData.defaults(), missing = true)
        try {
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return Read(Status.UNREADABLE)
            val size = Files.size(path)
            if (size == 0L || size > PlayerInventoryControlsCodec.MAX_JSON_CHARS * 4L) return Read(Status.DAMAGED)
            val data = PlayerInventoryControlsCodec.decode(Files.readString(path, StandardCharsets.UTF_8)).orElse(null)
            return if (data == null) Read(Status.DAMAGED) else Read(Status.OK, data)
        } catch (_: CharacterCodingException) {
            return Read(Status.DAMAGED)
        } catch (_: IOException) {
            return Read(Status.UNREADABLE)
        } catch (_: RuntimeException) {
            return Read(Status.DAMAGED)
        }
    }

    @Synchronized
    fun save(data: PlayerInventoryControlsData?): Boolean {
        // Re-read every time, not latched: a briefly locked file must not switch saving off for the session.
        if (data == null || persistenceBlocked) return false
        when (readFrom(file).status) {
            Status.UNREADABLE -> return false
            Status.DAMAGED -> if (!setAsideDamaged()) return false
            Status.OK -> Unit
        }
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
