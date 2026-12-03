package geiler.addons.client.utility

import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtIo
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * The one temp-file-then-move writer (audit 2026-12-01 C-07). Each write gets its own temp file next to the target,
 * so concurrent writers (two game instances, two threads) never share a temp name; the move falls back when the file
 * system cannot move atomically; and the temp file never outlives a failure.
 */
object AtomicFiles {
    @JvmStatic
    @Throws(IOException::class)
    fun write(target: Path, body: (OutputStream) -> Unit) {
        val parent = target.toAbsolutePath().parent ?: throw IOException("$target has no parent directory")
        Files.createDirectories(parent)
        val temp = Files.createTempFile(parent, target.fileName.toString() + ".", ".tmp")
        try {
            Files.newOutputStream(temp).use(body)
            move(temp, target)
        } finally {
            runCatching { Files.deleteIfExists(temp) }
        }
    }

    @JvmStatic
    @Throws(IOException::class)
    fun writeBytes(target: Path, bytes: ByteArray) = write(target) { it.write(bytes) }

    @JvmStatic
    @Throws(IOException::class)
    fun writeString(target: Path, text: String) = writeBytes(target, text.toByteArray(StandardCharsets.UTF_8))

    /** Writes [root] gzip-compressed through the temp-then-move path; false, with nothing written, when it exceeds [maxBytes]. */
    @JvmStatic
    @Throws(IOException::class)
    fun writeNbt(target: Path, root: CompoundTag, maxBytes: Long): Boolean {
        val buffer = ByteArrayOutputStream()
        NbtIo.writeCompressed(root, buffer)
        if (buffer.size() > maxBytes) return false
        writeBytes(target, buffer.toByteArray())
        return true
    }

    @JvmStatic
    @Throws(IOException::class)
    fun move(source: Path, target: Path) {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
