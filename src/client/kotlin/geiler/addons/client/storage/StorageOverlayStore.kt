package geiler.addons.client.storage

import geiler.addons.GeilerAddons
import geiler.addons.client.utility.AtomicFiles
import geiler.addons.client.utility.ModPaths
import net.minecraft.core.HolderLookup
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtAccounter
import net.minecraft.nbt.NbtIo
import net.minecraft.nbt.NbtOps
import net.minecraft.nbt.Tag
import net.minecraft.nbt.ListTag
import net.minecraft.resources.RegistryOps
import net.minecraft.world.item.ItemStack
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The on-disk copy of the Storage Overlay cache, one gzip NBT file per player under `config/geileraddons/storage-overlay/`.
 * Stacks go through the game's own item codec, so lore and custom data survive. Encoding and decoding run on the client
 * thread (they read live stacks and registries); only the file write runs on a worker.
 */
object StorageOverlayStore {
    private const val VERSION = 1

    /** The pages read back, how many were dropped as unreadable, the file size, and whether the file failed to load. */
    class Loaded(val pages: Map<Int, List<ItemStack>>, val dropped: Int, val bytes: Long, val failed: Boolean = false)

    private val writer = Executors.newSingleThreadExecutor { task -> Thread(task, "geileraddons-storage-overlay").apply { isDaemon = true } }

    private fun file(playerId: UUID): Path? = try {
        ModPaths.dir().resolve("storage-overlay")
            .resolve(StorageOverlayRules.storeFileName(playerId.toString()))
    } catch (_: NullPointerException) {
        // A bare offline harness can reach module singletons before Fabric installs its config path.
        null
    }

    /** The saved pages of [playerId]; null when there is no file, or a failed result when the file was unusable. */
    fun load(playerId: UUID, registries: HolderLookup.Provider): Loaded? {
        val path = file(playerId) ?: return null
        try {
            if (!Files.isRegularFile(path)) return null
            val size = Files.size(path)
            if (!StorageOverlayRules.storeSizeOk(size)) {
                geiler.addons.client.utility.ClientJsonFile.backupCorruptFile(path)
                return Loaded(emptyMap(), 0, size, failed = true)
            }
            val root = NbtIo.readCompressed(path, NbtAccounter.create(StorageOverlayRules.MAX_STORE_BYTES * 8))
            if (root.getIntOr("version", 0) != VERSION) {
                geiler.addons.client.utility.ClientJsonFile.backupCorruptFile(path)
                return Loaded(emptyMap(), 0, size, failed = true)
            }
            val ops = RegistryOps.create(NbtOps.INSTANCE, registries)
            val pages = HashMap<Int, List<ItemStack>>()
            var dropped = 0
            val list = root.getListOrEmpty("pages")
            for (i in 0 until list.size) {
                val entry = list.getCompound(i).orElse(null)
                val page = entry?.let { decodePage(it, ops) }
                if (page == null) dropped++ else pages[page.first] = page.second
            }
            return Loaded(pages, dropped, size, failed = false)
        } catch (error: IOException) {
            GeilerAddons.LOGGER.warn("Could not read the Storage Overlay cache {}", path, error)
            geiler.addons.client.utility.ClientJsonFile.backupCorruptFile(path)
        } catch (error: RuntimeException) {
            GeilerAddons.LOGGER.warn("Could not read the Storage Overlay cache {}", path, error)
            geiler.addons.client.utility.ClientJsonFile.backupCorruptFile(path)
        }
        return Loaded(emptyMap(), 0, 0, failed = true)
    }

    private fun decodePage(entry: CompoundTag, ops: RegistryOps<Tag>): Pair<Int, List<ItemStack>>? {
        val index = entry.getIntOr("index", -1)
        val tags = entry.getListOrEmpty("items")
        if (!StorageOverlayRules.validPageIndex(index) || !StorageOverlayRules.validPageItems(tags.size)) return null
        val items = ArrayList<ItemStack>(tags.size)
        for (tag in tags) items.add(ItemStack.OPTIONAL_CODEC.parse(ops, tag).result().orElse(null) ?: return null)
        return index to items
    }

    /** The encoded cache, how many stacks were saved as a plain copy (or empty), and the first such stack and its error. */
    class Encoded(val root: CompoundTag, val fallbacks: Int, val firstFailure: String?)

    /**
     * Encodes [pages] (index to item slots) on the calling thread. A stack the item codec refuses is saved as a plain copy
     * (same item and count, no extra data), or empty when even that fails, so one odd item never blocks the whole save.
     */
    fun encode(pages: List<Pair<Int, List<ItemStack>>>, registries: HolderLookup.Provider): Encoded {
        val ops = RegistryOps.create(NbtOps.INSTANCE, registries)
        val list = ListTag()
        var fallbacks = 0
        var firstFailure: String? = null
        for ((index, items) in pages) {
            val tags = ListTag()
            for (stack in items) {
                val full = ItemStack.OPTIONAL_CODEC.encodeStart(ops, stack)
                val tag = full.result().orElse(null) ?: run {
                    fallbacks++
                    if (firstFailure == null) {
                        val id = BuiltInRegistries.ITEM.getKey(stack.item).toString()
                        firstFailure = "page=$index item=$id x${stack.count}: " +
                            full.error().map { it.message() }.orElse("unknown").take(160)
                    }
                    val plain = ItemStack(stack.item, StorageOverlayRules.saveCount(stack.count))
                    ItemStack.OPTIONAL_CODEC.encodeStart(ops, plain).result().orElse(null)
                        ?: ItemStack.OPTIONAL_CODEC.encodeStart(ops, ItemStack.EMPTY).result().orElseThrow()
                }
                tags.add(tag)
            }
            val entry = CompoundTag()
            entry.putInt("index", index)
            entry.put("items", tags)
            list.add(entry)
        }
        val root = CompoundTag()
        root.putInt("version", VERSION)
        root.put("pages", list)
        return Encoded(root, fallbacks, firstFailure)
    }

    /** Writes [root] for [playerId] on the worker through a temp file, so a crash never leaves a half-written cache. */
    fun saveAsync(playerId: UUID, root: CompoundTag) {
        val path = file(playerId) ?: return
        writer.execute {
            try {
                if (!AtomicFiles.writeNbt(path, root, StorageOverlayRules.MAX_STORE_BYTES)) {
                    GeilerAddons.LOGGER.warn("Storage Overlay cache is larger than {} bytes; not saved", StorageOverlayRules.MAX_STORE_BYTES)
                }
            } catch (error: IOException) {
                GeilerAddons.LOGGER.warn("Could not save the Storage Overlay cache {}", path, error)
            }
        }
    }

    /** Waits (bounded) for queued writes; called when the client stops. */
    fun flush() {
        runCatching { writer.submit { }.get(5, TimeUnit.SECONDS) }
    }
}
