package geiler.addons.client.config

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.Locale
import java.util.TreeMap
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Pure Config Sync logic, no Minecraft types: which files of the instance folder travel (the player's [Selection]
 * minus a fixed block list), the zip snapshot, its content hash, the launch decision and the secret Gist JSON.
 * [ConfigSync] does the network and lifecycle around it. Paths are relative to the game dir, with `/`.
 */
object ConfigSyncRules {
    const val GIST_DESCRIPTION = "GeilerAddons Config Sync"
    const val DATA_FILE = "geileraddons-config.zip.b64"
    const val META_FILE = "geileraddons-sync.json"
    const val OWN_DIR = "config/geileraddons"
    /** 1: paths relative to config/geileraddons, no selection. 2: paths relative to the game dir, selection in meta. */
    const val FORMAT = 2

    /** Gist serves raw files up to 10 MB; base64 grows by a third, so the zip stays under this. */
    const val MAX_ZIP_BYTES = 7 * 1024 * 1024
    private const val MAX_FILE_BYTES = 8 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 48L * 1024 * 1024
    private const val MAX_FILES = 10_000

    // Top-level instance folders that never sync: code, worlds, logs, game files and big media.
    private val blockedDirs = setOf(
        "mods", "saves", "logs", "crash-reports", "screenshots", "versions", "libraries", "assets", "natives",
        ".fabric", "debug", "downloads", "backups", ".git",
    )
    // Logins of any mod stay on this PC; programs never travel.
    private val secretWords = listOf("token", "secret", "password", "credential", "session", "account")
    private val codeSuffixes = listOf(".jar", ".exe", ".dll", ".bat", ".cmd", ".ps1", ".sh", ".vbs")
    // Downloaded caches, debug output and exports are rebuilt or belong to one PC.
    // recordings/ and macros/worlds/ hold large per-PC captures and walk-graph caches that rebuild locally.
    private val skippedDirs = listOf("exports/", "captures/", "neu-constants/", "cosmetics/mojang-capes/", "cosmetics/skins/", "recordings/", "dungeon-recordings/", "macros/worlds/").map { "$OWN_DIR/$it" }
    private val skippedFiles = setOf("shard-price-history.json", "player-presentations-cache.json", "sync-state.json", "sync-cache.json", "neu-item-list.commit", "local-paths.json").map { "$OWN_DIR/$it" }.toSet()

    /**
     * What the player ticked. A rule covers its path and everything under it; the longest matching rule wins, so a
     * ticked folder also takes files added later, and an exclusion inside it leaves that part out.
     */
    data class Selection(val include: Set<String>, val exclude: Set<String>) {
        companion object {
            /** Same as before the folder browser: only this mod's own folder. */
            @JvmField val DEFAULT = Selection(sortedSetOf(OWN_DIR), sortedSetOf())

            /** Drops null, unsafe and blocked rules (from a state file or a downloaded meta). */
            @JvmStatic
            fun clean(include: Collection<String?>?, exclude: Collection<String?>?): Selection = Selection(
                include.orEmpty().filterNotNull().filter { safePath(it) && !blocked(it) }.toSortedSet(),
                exclude.orEmpty().filterNotNull().filter { safePath(it) }.toSortedSet(),
            )
        }
    }

    enum class Tick { ON, OFF, PARTIAL }

    enum class Decision { IN_SYNC, APPLY_REMOTE, UPLOAD_ON_CLOSE }

    /** What the module panel shows while a sync runs; [IDLE], [DONE] and [FAILED] show the last result instead. */
    enum class Stage { IDLE, CHECKING, READING, PACKING, UPLOADING, WAITING, DONE, FAILED }

    /** One status line for a running stage, e.g. `Uploading 412 / 1203 KB (34%)`. */
    @JvmStatic
    fun progressLine(stage: Stage, sent: Long, total: Long): String = when (stage) {
        Stage.CHECKING -> "Checking GitHub…"
        Stage.READING -> "Reading config files…"
        Stage.PACKING -> "Packing…"
        Stage.UPLOADING -> {
            val pct = if (total <= 0) 0 else (sent.coerceIn(0, total) * 100 / total).toInt()
            "Uploading ${sent.coerceAtLeast(0) / 1024} / ${total / 1024} KB ($pct%)"
        }
        Stage.WAITING -> "Sent; waiting for GitHub…"
        Stage.IDLE, Stage.DONE, Stage.FAILED -> ""
    }

    /** Bar fill 0..1 while uploading or waiting; null hides the bar. */
    @JvmStatic
    fun progressFraction(stage: Stage, sent: Long, total: Long): Float? = when (stage) {
        Stage.UPLOADING -> if (total <= 0) 0f else (sent.coerceIn(0, total).toFloat() / total)
        Stage.WAITING -> 1f
        else -> null
    }

    /** [format] 1 is the old layout (see [FORMAT]); [selection] is null there. */
    data class Remote(
        val gistId: String, val hash: String, val modVersion: String, val rawUrl: String?, val inline: String?,
        val format: Int = 1, val selection: Selection? = null,
    )

    private fun safePath(path: String?): Boolean {
        if (path.isNullOrEmpty() || path.startsWith("/") || path.contains('\\') || path.contains(':')) return false
        return path.split('/').none { it.isEmpty() || it == "." || it == ".." }
    }

    /** True when [path] lies in a top-level folder that never syncs (the browser greys these out). */
    @JvmStatic
    fun blocked(path: String): Boolean = path.substringBefore('/').lowercase(Locale.ROOT) in blockedDirs

    /** True for a relative instance path that may travel at all, ticked or not. Logins and programs never do. */
    @JvmStatic
    fun isSynced(path: String?): Boolean {
        if (!safePath(path) || blocked(path!!)) return false
        val lower = path.lowercase(Locale.ROOT)
        val name = lower.substringAfterLast('/')
        if (secretWords.any { it in name } || name.endsWith(".tmp") || ".bak" in name) return false
        if (codeSuffixes.any { name.endsWith(it) }) return false
        if (name.startsWith("config.json.")) return false
        if (name.startsWith("neu-item-")) return false
        if (skippedDirs.any { lower.startsWith(it) } || lower in skippedFiles) return false
        return true
    }

    private fun under(path: String, rule: String): Boolean = path == rule || path.startsWith("$rule/")

    /** The longest rule covering [path]: true include, false exclude, null none. Exclude wins a tie. */
    private fun rule(path: String, sel: Selection): Boolean? {
        var best = -1
        var on: Boolean? = null
        for (r in sel.include) if (under(path, r) && r.length > best) { best = r.length; on = true }
        for (r in sel.exclude) if (under(path, r) && r.length >= best) { best = r.length; on = false }
        return on
    }

    /** True when [path] travels with this selection. */
    @JvmStatic
    fun selected(path: String, sel: Selection): Boolean = isSynced(path) && rule(path, sel) == true

    /** Tick box state; [path] "" is the instance folder itself. */
    @JvmStatic
    fun tick(path: String, sel: Selection): Tick {
        val on = path.isNotEmpty() && rule(path, sel) == true
        val inner = (if (on) sel.exclude else sel.include).any { it != path && (path.isEmpty() || it.startsWith("$path/")) }
        return if (inner) Tick.PARTIAL else if (on) Tick.ON else Tick.OFF
    }

    /** Ticks [path] fully on, or off when it was fully on; rules inside it are dropped. Blocked paths do nothing. */
    @JvmStatic
    fun toggle(sel: Selection, path: String): Selection {
        if (!safePath(path) || blocked(path)) return sel
        val turnOn = tick(path, sel) != Tick.ON
        val base = Selection(sel.include.filterNot { under(it, path) }.toSortedSet(), sel.exclude.filterNot { under(it, path) }.toSortedSet())
        val parentOn = rule(path, base) == true
        return when {
            turnOn == parentOn -> base
            turnOn -> base.copy(include = (base.include + path).toSortedSet())
            else -> base.copy(exclude = (base.exclude + path).toSortedSet())
        }
    }

    /**
     * Visits each selected regular file once, starting only at ticked paths; symlinks are skipped, not followed.
     * [visit] returns false to stop.
     */
    private fun walk(root: Path, sel: Selection, visit: (String, Path, BasicFileAttributes) -> Boolean) {
        val seen = HashSet<String>()
        var stopped = false
        for (start in sel.include) {
            if (stopped) return
            val from = root.resolve(start)
            if (!Files.exists(from, LinkOption.NOFOLLOW_LINKS)) continue
            Files.walkFileTree(from, object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    val relative = root.relativize(dir).toString().replace('\\', '/')
                    return if (blocked(relative) || tick(relative, sel) == Tick.OFF) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (!attrs.isRegularFile) return FileVisitResult.CONTINUE
                    val relative = root.relativize(file).toString().replace('\\', '/')
                    if (!selected(relative, sel) || !seen.add(relative)) return FileVisitResult.CONTINUE
                    if (visit(relative, file, attrs)) return FileVisitResult.CONTINUE
                    stopped = true
                    return FileVisitResult.TERMINATE
                }
            })
        }
    }

    /** Reads every selected file under [root] (the game dir); a file over the per-file limit is left out and added to [skipped]. */
    @JvmStatic
    @JvmOverloads
    @Throws(IOException::class)
    fun collect(root: Path, sel: Selection, skipped: MutableList<String>? = null): Map<String, ByteArray> {
        val files = TreeMap<String, ByteArray>()
        var total = 0L
        walk(root, sel) { relative, file, attrs ->
            if (attrs.size() > MAX_FILE_BYTES) {
                skipped?.add(relative)
                return@walk true
            }
            val bytes = Files.readAllBytes(file)
            total += bytes.size
            if (total > MAX_TOTAL_BYTES || files.size >= MAX_FILES) throw IOException("Selected folders are too large to sync.")
            files[relative] = bytes
            true
        }
        return files
    }

    /** File count and bytes of the selection without reading contents; stops counting past the file limit. */
    @JvmStatic
    @Throws(IOException::class)
    fun measure(root: Path, sel: Selection): LongArray {
        val out = longArrayOf(0L, 0L)
        walk(root, sel) { _, _, attrs ->
            out[0]++
            out[1] += attrs.size()
            out[0] <= MAX_FILES
        }
        return out
    }

    /**
     * SHA-256 over sorted path and content pairs, so it does not depend on zip details or file order. With [sel] the
     * selection is hashed too, so ticking a folder that adds no file still uploads the new selection.
     */
    @JvmStatic
    @JvmOverloads
    fun hash(files: Map<String, ByteArray>, sel: Selection? = null): String {
        val digest = geiler.addons.client.utility.Sha256.newDigest()
        if (sel != null) {
            digest.update(selectionJson(sel).toString().toByteArray(Charsets.UTF_8))
            digest.update(0)
        }
        for ((path, bytes) in TreeMap(files)) {
            digest.update(path.toByteArray(Charsets.UTF_8))
            digest.update(0)
            digest.update(bytes.size.toString().toByteArray(Charsets.UTF_8))
            digest.update(0)
            digest.update(bytes)
        }
        return geiler.addons.client.utility.Sha256.hexOf(digest.digest())
    }

    @JvmStatic
    @Throws(IOException::class)
    fun pack(files: Map<String, ByteArray>): ByteArray {
        if (files.isEmpty()) throw IOException("Nothing selected to sync; tick folders in Choose Folders.")
        if (files.keys.any { !isSynced(it) }) throw IOException("Snapshot contains a file that must not sync.")
        val zip = packUnchecked(files)
        if (zip.size > MAX_ZIP_BYTES) throw IOException("Config snapshot is ${zip.size / 1024} KB; the limit is ${MAX_ZIP_BYTES / 1024} KB.")
        return zip
    }

    /** Writes the zip without path checks; [pack] is the only caller outside tests. */
    @JvmStatic
    fun packUnchecked(files: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((path, bytes) in TreeMap(files)) {
                val entry = ZipEntry(path)
                entry.time = 315532800000L // 1980-01-01, keeps the zip identical for identical content
                zip.putNextEntry(entry)
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** A format 2 snapshot: paths relative to the game dir. */
    @JvmStatic
    @Throws(IOException::class)
    fun unpack(zip: ByteArray): Map<String, ByteArray> = unpackWith(zip) { isSynced(it) }

    /** A format 1 snapshot: paths relative to config/geileraddons, returned as stored so its hash can be checked. */
    @JvmStatic
    @Throws(IOException::class)
    fun unpackLegacy(zip: ByteArray): Map<String, ByteArray> = unpackWith(zip) { isSynced("$OWN_DIR/$it") }

    /** Moves format 1 paths under config/geileraddons. */
    @JvmStatic
    fun migrateLegacy(files: Map<String, ByteArray>): Map<String, ByteArray> = files.mapKeysTo(TreeMap()) { "$OWN_DIR/${it.key}" }

    private fun unpackWith(zip: ByteArray, allowed: (String) -> Boolean): Map<String, ByteArray> {
        if (zip.size > MAX_ZIP_BYTES) throw IOException("Downloaded snapshot is too large.")
        val files = TreeMap<String, ByteArray>()
        var total = 0L
        ZipInputStream(ByteArrayInputStream(zip)).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                if (entry.isDirectory) continue
                val path = entry.name
                if (!allowed(path)) throw IOException("Snapshot contains an unsafe or local-only path: $path")
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    if (out.size() > MAX_FILE_BYTES) throw IOException("Snapshot file too large: $path")
                }
                total += out.size()
                if (total > MAX_TOTAL_BYTES || files.size >= MAX_FILES) throw IOException("Snapshot expands too large.")
                files[path] = out.toByteArray()
            }
        }
        if (files.isEmpty()) throw IOException("Snapshot is empty.")
        return files
    }

    /**
     * Writes each file through a temp file and an atomic move. Local files the snapshot lacks are left alone.
     * shortcut: no delete of files removed on the other PC; add a delete pass if stale files ever cause trouble.
     */
    @JvmStatic
    @Throws(IOException::class)
    fun install(files: Map<String, ByteArray>, root: Path) {
        val base = root.toAbsolutePath().normalize()
        Files.createDirectories(base)
        for ((path, bytes) in files) {
            if (!isSynced(path)) throw IOException("Refusing to write $path")
            val target = base.resolve(path).normalize()
            if (!target.startsWith(base)) throw IOException("Refusing to write outside the instance folder: $path")
            ConfigPathGuard.rejectReparseChain(target)
            Files.createDirectories(target.parent)
            ConfigPathGuard.rejectReparseChain(target)
            geiler.addons.client.utility.AtomicFiles.writeBytes(target, bytes)
        }
    }

    /**
     * Launch decision. [remote] null means no Gist yet; [lastSynced] is the hash this PC last uploaded or downloaded.
     * The remote copy wins whenever it changed since this PC last synced: only one PC plays at a time.
     */
    @JvmStatic
    fun decide(remote: String?, local: String, lastSynced: String?, forceDownload: Boolean): Decision = when {
        remote == null -> Decision.UPLOAD_ON_CLOSE
        remote == local -> Decision.IN_SYNC
        forceDownload -> Decision.APPLY_REMOTE
        remote == lastSynced -> Decision.UPLOAD_ON_CLOSE
        else -> Decision.APPLY_REMOTE
    }

    /** True when [candidate] has a higher numeric x.y.z than [current]; suffixes after `+` or `-` are ignored. */
    @JvmStatic
    fun newerThan(candidate: String, current: String): Boolean {
        fun parts(v: String) = v.substringBefore('+').substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        if (candidate.isBlank()) return false
        val a = parts(candidate)
        val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    @JvmStatic
    fun findGistId(listJson: String): String? = try {
        JsonParser.parseString(listJson).asJsonArray.map { it.asJsonObject }
            .firstOrNull { it.get("description")?.takeIf { d -> d.isJsonPrimitive }?.asString == GIST_DESCRIPTION }
            ?.get("id")?.asString
    } catch (_: RuntimeException) {
        null
    }

    /** Reads our two files out of a `GET /gists/{id}` reply; null when the Gist does not hold a snapshot. */
    @JvmStatic
    fun parseGist(json: String): Remote? = try {
        val root = JsonParser.parseString(json).asJsonObject
        val files = root.getAsJsonObject("files")
        val meta = files?.getAsJsonObject(META_FILE)?.get("content")?.asString
        val data = files?.getAsJsonObject(DATA_FILE)
        if (meta == null || data == null) {
            null
        } else {
            val metaJson = JsonParser.parseString(meta).asJsonObject
            val truncated = data.get("truncated")?.asBoolean == true
            val format = metaJson.get("format")?.asInt ?: 1
            Remote(
                root.get("id")?.asString ?: "",
                metaJson.get("hash")?.asString ?: "",
                metaJson.get("modVersion")?.asString ?: "",
                data.get("raw_url")?.asString,
                if (truncated) null else data.get("content")?.asString,
                format,
                metaJson.get("selection")?.takeIf { it.isJsonObject }?.asJsonObject?.let { parseSelection(it) },
            )
        }
    } catch (_: RuntimeException) {
        null
    }

    @JvmStatic
    fun metaJson(hash: String, modVersion: String, files: Int, zipBytes: Int, pc: String, uploadedAt: String, sel: Selection): String =
        JsonObject().apply {
            addProperty("format", FORMAT)
            add("selection", selectionJson(sel))
            addProperty("hash", hash)
            addProperty("modVersion", modVersion)
            addProperty("files", files)
            addProperty("zipBytes", zipBytes)
            addProperty("pc", pc)
            addProperty("uploadedAt", uploadedAt)
        }.toString()

    private fun selectionJson(sel: Selection): JsonObject = JsonObject().apply {
        add("include", JsonArray().apply { sel.include.sorted().forEach { add(it) } })
        add("exclude", JsonArray().apply { sel.exclude.sorted().forEach { add(it) } })
    }

    private fun parseSelection(json: JsonObject): Selection {
        fun list(key: String) = json.get(key)?.takeIf { it.isJsonArray }?.asJsonArray
            ?.mapNotNull { e -> e.takeIf { it.isJsonPrimitive }?.asString }
        return Selection.clean(list("include"), list("exclude"))
    }

    /** Body for `POST /gists` ([create]) or `PATCH /gists/{id}`. */
    @JvmStatic
    fun uploadBody(base64Zip: String, meta: String, create: Boolean): String = JsonObject().apply {
        addProperty("description", GIST_DESCRIPTION)
        if (create) addProperty("public", false)
        add("files", JsonObject().apply {
            add(DATA_FILE, JsonObject().apply { addProperty("content", base64Zip) })
            add(META_FILE, JsonObject().apply { addProperty("content", meta) })
        })
    }.toString()

    /** Classic (`ghp_`) or fine-grained (`github_pat_`) token shape; nothing else is accepted from the clipboard. */
    @JvmStatic
    fun plausibleToken(text: String): Boolean =
        (text.startsWith("ghp_") || text.startsWith("github_pat_")) && text.length in 20..255 &&
            text.all { it.isLetterOrDigit() || it == '_' }

    @JvmStatic
    fun redact(text: String, token: String): String = if (token.isEmpty()) text else text.replace(token, "<token>")
}
