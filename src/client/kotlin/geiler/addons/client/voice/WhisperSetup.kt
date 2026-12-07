package geiler.addons.client.voice

import geiler.addons.client.utility.Platform
import geiler.addons.client.utility.VerifiedDownload
import net.minecraft.client.Minecraft
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Duration
import java.util.HexFormat
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Finds whisper.cpp on this PC, or downloads the pinned build and base model into the player's own
 * `.geileraddons/whisper` folder (shared by all game instances). One job at a time, off the client thread; results are
 * delivered on it. Nothing is downloaded unless [install] is called.
 */
object WhisperSetup {
    class Result(val program: Path?, val model: Path?, val error: String?, val ms: Long)

    @Volatile
    var busy = false
        private set

    /** The last message or progress, for the settings page. */
    @Volatile
    var status = ""

    private val ZIP_TIMEOUT = Duration.ofMinutes(5)
    private val MODEL_TIMEOUT = Duration.ofMinutes(30)

    private fun folder(): Path = Path.of(System.getProperty("user.home"), ".geileraddons", "whisper")

    fun installSupported(): Boolean = Platform.isWindows() && System.getProperty("os.arch", "") in setOf("amd64", "x86_64")

    /** Looks at the linked paths first, then the install folder, then PATH. */
    fun detect(linkedProgram: String?, linkedModel: String?, done: (Result) -> Unit) = job("Looking for Whisper...", done) {
        val program = file(linkedProgram)
            ?: WhisperSetupRules.findProgram(listOf(folder().resolve("bin")), Platform.isWindows(), 4)
            ?: WhisperSetupRules.findProgram(pathFolders(), Platform.isWindows(), 1)
        val near = listOfNotNull(program?.parent, program?.parent?.resolve("models"), program?.parent?.parent?.resolve("models"))
        val model = file(linkedModel) ?: WhisperSetupRules.findModel(listOf(folder()) + near)
        program to model
    }

    fun install(done: (Result) -> Unit) = job("Starting the download...", done) {
        val root = Files.createDirectories(folder())
        val program = installProgram(root)
        val model = root.resolve(WhisperSetupRules.MODEL.name)
        if (!Files.isRegularFile(model) || Files.size(model) != WhisperSetupRules.MODEL.size || sha256(model) != WhisperSetupRules.MODEL.sha256) {
            val part = root.resolve(WhisperSetupRules.MODEL.name + ".part")
            try {
                fetch(WhisperSetupRules.MODEL, part, MODEL_TIMEOUT, "model")
                Files.move(part, model, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(part)
            }
        }
        program to model
    }

    private fun installProgram(root: Path): Path {
        val bin = root.resolve("bin")
        WhisperSetupRules.findProgram(listOf(bin), true, 4)?.takeIf(::starts)?.let { return it }
        val zip = root.resolve(WhisperSetupRules.PROGRAM.name + ".part")
        val fresh = root.resolve("bin.new")
        try {
            fetch(WhisperSetupRules.PROGRAM, zip, ZIP_TIMEOUT, "program")
            delete(fresh)
            WhisperSetupRules.unzip(zip, fresh)
            delete(bin)
            Files.move(fresh, bin)
        } finally {
            Files.deleteIfExists(zip)
            delete(fresh)
        }
        val program = WhisperSetupRules.findProgram(listOf(bin), true, 4) ?: throw IOException("the download holds no whisper-cli.exe")
        if (!starts(program)) throw IOException("whisper-cli does not start; install the Microsoft Visual C++ Redistributable (x64)")
        return program
    }

    private fun fetch(pin: WhisperSetupRules.Pin, target: Path, timeout: Duration, what: String) {
        status = "Downloading the $what..."
        val hash = VerifiedDownload.toFile(pin.url, target, pin.size, timeout, WhisperSetupRules::trusted) {
            status = "Downloading the $what: ${it * 100 / pin.size}%"
        }
        if (hash != pin.sha256) throw IOException("the $what download's SHA-256 does not match; nothing was installed")
    }

    private fun starts(program: Path): Boolean {
        val process = try {
            ProcessBuilder(program.toString(), "--help")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        } catch (_: IOException) {
            return false
        }
        if (!process.waitFor(20, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return false
        }
        return process.exitValue() == 0
    }

    private fun job(first: String, done: (Result) -> Unit, work: () -> Pair<Path?, Path?>) {
        if (busy) return
        busy = true
        status = first
        thread(isDaemon = true, name = "geileraddons-whisper-setup") {
            val started = System.currentTimeMillis()
            fun took() = System.currentTimeMillis() - started
            val result = try {
                val (program, model) = work()
                Result(program, model, null, took())
            } catch (error: IOException) {
                Result(null, null, error.message ?: error.javaClass.simpleName, took())
            } catch (error: RuntimeException) {
                Result(null, null, error.javaClass.simpleName, took())
            } catch (_: InterruptedException) {
                Result(null, null, "interrupted", took())
            }
            Minecraft.getInstance().execute {
                busy = false
                done(result)
            }
        }
    }

    private fun file(path: String?): Path? = path?.let { runCatching { Path.of(it) }.getOrNull() }?.takeIf { Files.isRegularFile(it) }

    /** Absolute PATH entries only: a relative one would let the game's own folder supply the program. */
    private fun pathFolders(): List<Path> = System.getenv("PATH").orEmpty().split(File.pathSeparatorChar)
        .mapNotNull { runCatching { Path.of(it.trim().trim('"')) }.getOrNull() }.filter { it.isAbsolute }

    private fun sha256(path: Path): String = geiler.addons.client.utility.Sha256.ofFile(path)

    private fun delete(dir: Path) {
        if (!Files.exists(dir)) return
        Files.walk(dir).use { all -> all.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) } }
    }
}
