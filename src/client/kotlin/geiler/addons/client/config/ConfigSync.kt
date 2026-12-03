package geiler.addons.client.config

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import geiler.addons.GeilerAddons
import geiler.addons.client.net.BoundedHttpBodyReader
import net.fabricmc.loader.api.FabricLoader
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.Flow
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger

/**
 * Config Sync: keeps the instance files the player ticked (default `config/geileraddons`) in one secret GitHub Gist.
 * Launch downloads it from the preLaunch entrypoint, before any mod reads its config; close uploads it when it changed.
 * The token, the selection and the sync state live in `~/.geileraddons/config-sync.json`, outside the instance, and
 * the token is only ever sent to api.github.com.
 */
object ConfigSync {
    private const val API = "https://api.github.com"
    private const val MAX_REPLY = 12 * 1024 * 1024
    private val LAUNCH_BUDGET: Duration = Duration.ofSeconds(6)
    private val CLOSE_BUDGET: Duration = Duration.ofSeconds(8)
    private val ACTION_BUDGET: Duration = Duration.ofSeconds(30)
    private const val MAX_EVENTS = 40

    class State {
        @JvmField var token: String = ""
        @JvmField var gistId: String = ""
        @JvmField var lastSynced: String = ""
        @JvmField var forceDownload: Boolean = false
        /** Mirror of the Config Sync module toggle; config.json is not read yet at launch. */
        @JvmField var enabled: Boolean = true
        @JvmField var lastResult: String = ""
        @JvmField var lastResultAt: String = ""
        /** Null before the player ever chose folders: [ConfigSyncRules.Selection.DEFAULT]. */
        @JvmField var include: List<String>? = null
        @JvmField var exclude: List<String>? = null

        fun keepSelection(from: State): State = also {
            include = from.include
            exclude = from.exclude
        }
    }

    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()
    private val http by lazy { HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build() }
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "geileraddons-config-sync").also { t -> t.isDaemon = true } }
    private val lock = Any()
    private val events = ConcurrentLinkedQueue<String>()
    private val droppedEvents = AtomicInteger()

    @Volatile private var state = State()
    /** Upload is allowed only after this session learned what GitHub holds, so a stale PC never overwrites it. */
    @Volatile var sessionReady = false
        private set
    @Volatile var requests = 0
        private set
    @Volatile var failures = 0
        private set
    /** One chat line for the player, shown once they are in game. */
    @Volatile var pendingNotice: String? = null

    private val home: Path get() = Path.of(System.getProperty("user.home"), ".geileraddons")
    private val stateFile: Path get() = home.resolve("config-sync.json")
    private val backupFile: Path get() = home.resolve("config-sync-backup.zip")
    /** The instance folder; every synced path is relative to it. */
    val root: Path get() = FabricLoader.getInstance().gameDir
    private val modVersion: String by lazy {
        FabricLoader.getInstance().getModContainer(GeilerAddons.MOD_ID).map { it.metadata.version.friendlyString }.orElse("")
    }

    fun connected(): Boolean = state.token.isNotEmpty()
    private fun active(): Boolean = connected() && state.enabled

    /** Called by the module toggle; turning off stops uploads at once and the launch download from the next start. */
    fun setEnabled(on: Boolean) = synchronized(lock) {
        if (state.enabled == on) return@synchronized
        state.enabled = on
        if (connected()) saveState()
        event("TOGGLE enabled=$on")
    }
    fun gistId(): String = state.gistId

    fun selection(): ConfigSyncRules.Selection = state.let {
        if (it.include == null) ConfigSyncRules.Selection.DEFAULT else ConfigSyncRules.Selection.clean(it.include, it.exclude)
    }

    /** From the folder browser. The next upload carries the new selection (it is part of the hash). */
    fun setSelection(sel: ConfigSyncRules.Selection) = worker.execute {
        synchronized(lock) {
            state.include = sel.include.toList()
            state.exclude = sel.exclude.toList()
            saveState()
            val size = try {
                ConfigSyncRules.measure(root, sel).let { "files=${it[0]} bytes=${it[1]}" }
            } catch (error: Exception) {
                "measure=${message(error)}"
            }
            event("SELECTION include=${sel.include.size} exclude=${sel.exclude.size} $size")
        }
    }
    fun lastResult(): String = if (state.lastResult.isEmpty()) "none yet" else "${state.lastResult} (${state.lastResultAt})"
    fun lastSyncedShort(): String = state.lastSynced.take(10).ifEmpty { "none" }

    /** Drains queued diagnostic lines for the module log; bounded so a failing loop cannot flood memory. */
    fun drainEvents(sink: (String) -> Unit) {
        while (true) sink(events.poll() ?: break)
        val dropped = droppedEvents.getAndSet(0)
        if (dropped > 0) sink("EVENTS_DROPPED count=$dropped")
    }

    private fun event(line: String) {
        val safe = ConfigSyncRules.redact(line, state.token).take(300)
        GeilerAddons.LOGGER.info("[Config Sync] {}", safe)
        if (events.size >= MAX_EVENTS) droppedEvents.incrementAndGet() else events.add(safe)
    }

    private fun result(text: String, notify: Boolean = true) {
        state.lastResult = text
        state.lastResultAt = Instant.now().toString().substringBefore('.')
        saveState()
        if (notify) pendingNotice = "Config Sync: $text"
    }

    // ---- lifecycle ----

    /** First thing in client init, before any module or store reads its file. Never throws. */
    fun pullOnLaunch() {
        synchronized(lock) {
            loadState()
            if (!active()) {
                event("LAUNCH skip=${if (connected()) "turned-off" else "not-connected"}")
                return
            }
            val started = System.nanoTime()
            val deadline = Instant.now().plus(LAUNCH_BUDGET)
            try {
                val remote = findRemote(deadline)
                val sel = selection()
                val localHash = ConfigSyncRules.hash(ConfigSyncRules.collect(root, sel), sel)
                val decision = ConfigSyncRules.decide(remote?.hash, localHash, state.lastSynced.ifEmpty { null }, state.forceDownload)
                event("LAUNCH gist=${state.gistId.ifEmpty { "none" }} remote=${remote?.hash?.take(10)} local=${localHash.take(10)} " +
                    "last=${lastSyncedShort()} force=${state.forceDownload} decision=$decision")
                when (decision) {
                    ConfigSyncRules.Decision.IN_SYNC -> {
                        state.lastSynced = localHash
                        state.forceDownload = false
                        sessionReady = true
                        result("Up to date with GitHub.", notify = false)
                    }
                    ConfigSyncRules.Decision.UPLOAD_ON_CLOSE -> {
                        sessionReady = true
                        result(if (remote == null) "No backup on GitHub yet; it uploads when you close the game." else "Local config is newer; it uploads when you close the game.", notify = remote == null)
                    }
                    ConfigSyncRules.Decision.APPLY_REMOTE -> apply(remote!!, deadline)
                }
            } catch (error: Exception) {
                failures++
                sessionReady = false
                event("LAUNCH FAIL error=${message(error)}")
                result("Could not reach GitHub (${message(error)}). Using the local config; upload skipped this session.")
            } finally {
                event("LAUNCH done ms=${(System.nanoTime() - started) / 1_000_000} ready=$sessionReady")
            }
        }
    }

    private fun apply(remote: ConfigSyncRules.Remote, deadline: Instant) {
        if (ConfigSyncRules.newerThan(remote.modVersion, modVersion)) {
            sessionReady = false
            event("APPLY refused remoteVersion=${remote.modVersion} localVersion=$modVersion")
            result("GitHub copy was saved by GeilerAddons ${remote.modVersion}; this is $modVersion. Update the mod first. Nothing changed, upload skipped.")
            return
        }
        val base64 = remote.inline ?: download(remote.rawUrl ?: throw IOException("snapshot has no raw_url"), deadline)
        val zip = Base64.getDecoder().decode(base64.trim())
        val legacy = remote.format < 2
        val sel = remote.selection ?: ConfigSyncRules.Selection.DEFAULT
        val raw = if (legacy) ConfigSyncRules.unpackLegacy(zip) else ConfigSyncRules.unpack(zip)
        val hash = if (legacy) ConfigSyncRules.hash(raw) else ConfigSyncRules.hash(raw, sel)
        if (hash != remote.hash) throw IOException("downloaded snapshot hash does not match its meta")
        val files = if (legacy) ConfigSyncRules.migrateLegacy(raw) else raw
        // Back up exactly the local files this download overwrites.
        val previous = files.keys.mapNotNull { path ->
            root.resolve(path).takeIf { Files.isRegularFile(it, java.nio.file.LinkOption.NOFOLLOW_LINKS) }?.let { path to Files.readAllBytes(it) }
        }.toMap()
        if (previous.isNotEmpty()) {
            Files.createDirectories(home)
            Files.write(backupFile, ConfigSyncRules.packUnchecked(previous))
        }
        ConfigSyncRules.install(files, root)
        state.include = sel.include.toList()
        state.exclude = sel.exclude.toList()
        // The remote hash, also for an old-format copy: the next close then uploads it in the new format.
        state.lastSynced = remote.hash
        state.forceDownload = false
        sessionReady = true
        event("APPLY ok files=${files.size} zipBytes=${zip.size} format=${remote.format} backup=${previous.size} " +
            "include=${sel.include.size} exclude=${sel.exclude.size}")
        result("Loaded your config from GitHub (${files.size} files). The overwritten local files are in ~/.geileraddons/config-sync-backup.zip.")
    }

    /** From CLIENT_STOPPING, after every store flushed. Never throws. */
    fun pushOnClose() {
        synchronized(lock) {
            if (!active()) return
            if (!sessionReady) {
                event("CLOSE skip=not-ready")
                return
            }
            try {
                upload(Instant.now().plus(CLOSE_BUDGET), "CLOSE")
            } catch (error: Exception) {
                failures++
                event("CLOSE FAIL error=${message(error)}")
                failed(message(error))
                result("Upload at close failed (${message(error)}). The local copy is kept; next close tries again.", notify = false)
            }
        }
    }

    /** Uploads when the snapshot differs from the last synced one. Caller holds [lock]. */
    private fun upload(deadline: Instant, phase: String): Boolean {
        stage(ConfigSyncRules.Stage.READING)
        val sel = selection()
        val oversized = ArrayList<String>()
        val files = ConfigSyncRules.collect(root, sel, oversized)
        if (oversized.isNotEmpty()) event("$phase skipped_oversize count=${oversized.size} first=${oversized.first()}")
        val hash = ConfigSyncRules.hash(files, sel)
        if (hash == state.lastSynced) {
            event("$phase skip=unchanged hash=${hash.take(10)}")
            result("Nothing changed since the last sync.", notify = false)
            stage(ConfigSyncRules.Stage.DONE)
            return false
        }
        stage(ConfigSyncRules.Stage.PACKING)
        val zip = ConfigSyncRules.pack(files)
        val meta = ConfigSyncRules.metaJson(hash, modVersion, files.size, zip.size, System.getenv("COMPUTERNAME") ?: "unknown", Instant.now().toString(), sel)
        val create = state.gistId.isEmpty()
        val body = ConfigSyncRules.uploadBody(Base64.getEncoder().encodeToString(zip), meta, create)
        val reply = if (create) call("POST", "$API/gists", body, deadline, progress = true)
            else call("PATCH", "$API/gists/${state.gistId}", body, deadline, progress = true)
        if (create) state.gistId = gsonId(reply)
        state.lastSynced = hash
        event("$phase UPLOAD ok gist=${state.gistId} files=${files.size} zipBytes=${zip.size} hash=${hash.take(10)} created=$create")
        result("Uploaded ${files.size} files (${zip.size / 1024} KB) to GitHub.", notify = false)
        stage(ConfigSyncRules.Stage.DONE)
        return true
    }

    // ---- progress for the module panel ----

    @Volatile var stage = ConfigSyncRules.Stage.IDLE
        private set
    @Volatile var sentBytes = 0L
        private set
    @Volatile var totalBytes = 0L
        private set
    @Volatile private var lastError = ""

    private fun stage(next: ConfigSyncRules.Stage, total: Long = 0L) {
        sentBytes = 0L
        totalBytes = total
        stage = next
    }

    private fun failed(error: String) {
        lastError = error
        stage(ConfigSyncRules.Stage.FAILED)
    }

    /** The panel's status line: the running stage, or the last result or error. */
    fun panelLine(): String = when (val now = stage) {
        ConfigSyncRules.Stage.FAILED -> "Failed: $lastError"
        ConfigSyncRules.Stage.IDLE, ConfigSyncRules.Stage.DONE ->
            if (!connected()) "Not connected." else "Last: ${lastResult()}"
        else -> ConfigSyncRules.progressLine(now, sentBytes, totalBytes)
    }

    fun panelFraction(): Float? = ConfigSyncRules.progressFraction(stage, sentBytes, totalBytes)

    // ---- actions (Config Sync module buttons) ----

    /** Verifies [token] against GitHub, then saves it. Runs off the client thread; [done] gets the chat line. */
    fun connect(token: String, done: (String) -> Unit) = worker.execute {
        val text = synchronized(lock) {
            try {
                val previous = state
                val probe = State().keepSelection(previous).also { it.token = token }
                state = probe
                stage(ConfigSyncRules.Stage.CHECKING)
                try {
                    val deadline = Instant.now().plus(ACTION_BUDGET)
                    val remote = findRemote(deadline)
                    val sel = selection()
                    val localHash = ConfigSyncRules.hash(ConfigSyncRules.collect(root, sel), sel)
                    probe.lastResult = previous.lastResult
                    when {
                        remote == null -> {
                            sessionReady = true
                            "Connected. No backup on GitHub yet; your config uploads when you close the game."
                        }
                        remote.hash == localHash -> {
                            probe.lastSynced = localHash
                            sessionReady = true
                            "Connected. GitHub already has this exact config."
                        }
                        else -> {
                            // Loading files under running stores is unsafe; the next launch applies it before they load.
                            sessionReady = false
                            "Connected. Found your config on GitHub. Restart the game to load it (nothing uploads before that)."
                        }
                    }.also {
                        event("CONNECT ok gist=${probe.gistId.ifEmpty { "none" }} ready=$sessionReady")
                        result(it, notify = false)
                        stage(ConfigSyncRules.Stage.DONE)
                    }
                } catch (error: Exception) {
                    state = previous
                    throw error
                }
            } catch (error: Exception) {
                failures++
                event("CONNECT FAIL error=${message(error)}")
                failed("token not saved: ${message(error)}")
                "Token not saved: ${message(error)}"
            }
        }
        done(text)
    }

    fun uploadNow(done: (String) -> Unit) = worker.execute {
        val text = synchronized(lock) {
            when {
                !connected() -> "Not connected."
                !state.enabled -> "Config Sync is turned off."
                !sessionReady -> "Upload blocked this session: GitHub has a newer copy or was unreachable at launch. Restart the game first."
                else -> try {
                    upload(Instant.now().plus(ACTION_BUDGET), "MANUAL")
                    lastResult()
                } catch (error: Exception) {
                    failures++
                    event("MANUAL FAIL error=${message(error)}")
                    failed(message(error))
                    "Upload failed: ${message(error)}"
                }
            }
        }
        done(text)
    }

    /** Next launch replaces the local config with GitHub's; this session stops uploading so it cannot win instead. */
    fun downloadOnNextLaunch(): String = synchronized(lock) {
        if (!connected()) return "Not connected."
        state.forceDownload = true
        sessionReady = false
        saveState()
        event("FORCE_DOWNLOAD armed")
        "The GitHub copy loads at the next launch. Uploads are off until then."
    }

    fun disconnect(): String = synchronized(lock) {
        state = State().keepSelection(state)
        sessionReady = false
        saveState()
        event("DISCONNECT")
        "Disconnected. The token was removed from this PC; the Gist on GitHub stays."
    }

    // ---- GitHub ----

    /** Finds the snapshot Gist by saved id, or by description on a new PC. Null when none exists yet. */
    private fun findRemote(deadline: Instant): ConfigSyncRules.Remote? {
        if (state.gistId.isNotEmpty()) {
            val reply = try {
                call("GET", "$API/gists/${state.gistId}", null, deadline)
            } catch (gone: NotFound) {
                event("GIST missing id=${state.gistId}; searching")
                state.gistId = ""
                null
            }
            if (reply != null) return ConfigSyncRules.parseGist(reply)
        }
        // shortcut: only the newest 100 Gists are searched; page further if someone keeps hundreds.
        val id = ConfigSyncRules.findGistId(call("GET", "$API/gists?per_page=100", null, deadline)) ?: return null
        state.gistId = id
        return ConfigSyncRules.parseGist(call("GET", "$API/gists/$id", null, deadline))
    }

    private class NotFound : IOException("not found")

    /** A body publisher that reports bytes handed to the HTTP client, in 32 KB pieces, to [sentBytes]. */
    private fun countingBody(bytes: ByteArray): HttpRequest.BodyPublisher {
        val piece = 32 * 1024
        val chunks = (bytes.indices step piece).map { bytes.copyOfRange(it, minOf(bytes.size, it + piece)) }
        stage(ConfigSyncRules.Stage.UPLOADING, bytes.size.toLong())
        val counting = Flow.Publisher<ByteBuffer> { downstream ->
            HttpRequest.BodyPublishers.ofByteArrays(chunks).subscribe(object : Flow.Subscriber<ByteBuffer> {
                override fun onSubscribe(subscription: Flow.Subscription) = downstream.onSubscribe(subscription)
                override fun onNext(item: ByteBuffer) {
                    sentBytes += item.remaining()
                    downstream.onNext(item)
                }
                override fun onError(throwable: Throwable) = downstream.onError(throwable)
                override fun onComplete() {
                    stage = ConfigSyncRules.Stage.WAITING
                    downstream.onComplete()
                }
            })
        }
        return HttpRequest.BodyPublishers.fromPublisher(counting, bytes.size.toLong())
    }

    private fun call(method: String, url: String, body: String?, deadline: Instant, progress: Boolean = false): String {
        val remaining = Duration.between(Instant.now(), deadline)
        if (remaining.isNegative || remaining.isZero) throw IOException("timed out")
        val builder = HttpRequest.newBuilder(URI.create(url)).timeout(remaining)
            .header("Authorization", "Bearer ${state.token}")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "GeilerAddons-ConfigSync")
        if (body != null) builder.header("Content-Type", "application/json")
        builder.method(method, when {
            body == null -> HttpRequest.BodyPublishers.noBody()
            progress -> countingBody(body.toByteArray(Charsets.UTF_8))
            else -> HttpRequest.BodyPublishers.ofString(body)
        })
        requests++
        val reply = BoundedHttpBodyReader.send(http, builder.build(), MAX_REPLY, remaining)
        val text = String(reply.body(), Charsets.UTF_8)
        return when (reply.statusCode()) {
            in 200..299 -> text
            401 -> throw IOException("GitHub rejected the token (401)")
            403 -> throw IOException("GitHub refused access (403); the token needs Gists read and write")
            404 -> throw NotFound()
            else -> throw IOException("GitHub replied ${reply.statusCode()}")
        }
    }

    /** Raw Gist files are served without auth; the URL itself is the secret. */
    private fun download(rawUrl: String, deadline: Instant): String {
        if (!rawUrl.startsWith("https://gist.githubusercontent.com/")) throw IOException("unexpected raw_url host")
        val remaining = Duration.between(Instant.now(), deadline)
        if (remaining.isNegative || remaining.isZero) throw IOException("timed out")
        val request = HttpRequest.newBuilder(URI.create(rawUrl)).timeout(remaining).header("User-Agent", "GeilerAddons-ConfigSync").GET().build()
        requests++
        val reply = BoundedHttpBodyReader.send(http, request, MAX_REPLY, remaining)
        if (reply.statusCode() !in 200..299) throw IOException("snapshot download replied ${reply.statusCode()}")
        return String(reply.body(), Charsets.UTF_8)
    }

    private fun gsonId(reply: String): String =
        com.google.gson.JsonParser.parseString(reply).asJsonObject.get("id")?.asString ?: throw IOException("Gist reply has no id")

    // ---- state file ----

    private fun loadState() {
        state = try {
            if (Files.isRegularFile(stateFile)) gson.fromJson(Files.readString(stateFile), State::class.java) ?: State() else State()
        } catch (error: Exception) {
            GeilerAddons.LOGGER.warn("[Config Sync] Could not read {}: {}", stateFile, error.javaClass.simpleName)
            State()
        }
    }

    private fun saveState() {
        try {
            Files.createDirectories(home)
            val temp = Files.createTempFile(home, "config-sync-", ".tmp")
            Files.writeString(temp, gson.toJson(state))
            Files.move(temp, stateFile, StandardCopyOption.REPLACE_EXISTING)
        } catch (error: Exception) {
            GeilerAddons.LOGGER.warn("[Config Sync] Could not save sync state: {}", error.javaClass.simpleName)
        }
    }

    private fun message(error: Throwable): String {
        var cause = error
        while (cause.cause != null && cause.cause !== cause) cause = cause.cause!!
        return ConfigSyncRules.redact(cause.message ?: cause.javaClass.simpleName, state.token)
    }
}
