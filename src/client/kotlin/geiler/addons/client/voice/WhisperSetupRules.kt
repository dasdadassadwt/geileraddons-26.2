package geiler.addons.client.voice

import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipInputStream

/** The offline half of Whisper detect and install: the pinned downloads, finding the files and unpacking the zip. */
object WhisperSetupRules {
    class Pin(val name: String, val url: String, val size: Long, val sha256: String)

    val PROGRAM = Pin(
        "whisper-bin-x64.zip",
        "https://github.com/ggml-org/whisper.cpp/releases/download/b5907/whisper-bin-x64.zip",
        9_168_428L,
        "ecca07b277d943e9b9f4712856a144b857271a6b333104e511e1988e80db582b",
    )
    val MODEL = Pin(
        "ggml-base.bin",
        "https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-base.bin",
        147_951_465L,
        "60ed5bc3dd14eea856493d334349b405782ddcaf0028d4b5df4088345fba2efe",
    )

    private const val CONFIRM_MS = 10_000L
    private const val MAX_ENTRIES = 500
    private const val MAX_UNPACKED = 200L * 1024 * 1024

    fun trusted(uri: URI): Boolean {
        if (uri.scheme != "https") return false
        val host = uri.host ?: return false
        return host == "github.com" || host.endsWith(".githubusercontent.com") ||
            host == "huggingface.co" || host.endsWith(".huggingface.co") || host.endsWith(".hf.co")
    }

    /** True when [firstClickMs] (0 = none) is recent enough for this click to count as the confirmation. */
    fun confirmed(firstClickMs: Long, nowMs: Long): Boolean = firstClickMs > 0 && nowMs - firstClickMs in 0..CONFIRM_MS

    /** The first whisper.cpp program in [dirs], looking [depth] folder levels down (1 = the folder itself). */
    fun findProgram(dirs: List<Path>, windows: Boolean, depth: Int): Path? {
        val name = if (windows) "whisper-cli.exe" else "whisper-cli"
        for (dir in dirs) find(dir, depth) { it == name }.firstOrNull()?.let { return it }
        return null
    }

    /** A `ggml-*.bin` model in [dirs]: the base model when there is one, else the first by name. */
    fun findModel(dirs: List<Path>): Path? {
        val models = dirs.flatMap { dir -> find(dir, 1) { it.startsWith("ggml-") && it.endsWith(".bin") } }
        return models.firstOrNull { it.fileName.toString() == MODEL.name } ?: models.firstOrNull()
    }

    private fun find(dir: Path, depth: Int, matches: (String) -> Boolean): List<Path> = try {
        if (!Files.isDirectory(dir)) emptyList() else Files.walk(dir, depth).use { all ->
            all.filter { Files.isRegularFile(it) && matches(it.fileName.toString()) }.sorted().toList()
        }
    } catch (_: IOException) {
        emptyList()
    } catch (_: java.io.UncheckedIOException) {
        emptyList()
    } catch (_: SecurityException) {
        emptyList()
    }

    /** Unpacks [zip] into [target]; refuses an entry that would land outside it, and oversized archives. */
    @Throws(IOException::class)
    fun unzip(zip: Path, target: Path) {
        val root = target.toAbsolutePath().normalize()
        Files.createDirectories(root)
        var entries = 0
        var total = 0L
        ZipInputStream(Files.newInputStream(zip)).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val entry = input.nextEntry ?: break
                if (++entries > MAX_ENTRIES) throw IOException("the archive has too many files")
                val file = root.resolve(entry.name).normalize()
                if (!file.startsWith(root) || file == root) throw IOException("the archive has an unsafe path")
                if (entry.isDirectory) {
                    Files.createDirectories(file)
                    continue
                }
                Files.createDirectories(file.parent)
                Files.newOutputStream(file).use { out ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_UNPACKED) throw IOException("the archive is too large")
                        out.write(buffer, 0, read)
                    }
                }
            }
        }
    }
}
