package geiler.addons.client.worldpaint

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.world.level.EmptyBlockGetter
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.SlabBlock
import net.minecraft.world.level.block.StairBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.Property

/** Which block may stand in for which: only the same shape, so what is seen is what is walked on. */
object WorldPaintRules {
    private object FullCube

    /** Whether [block] can be picked as a paint. */
    @JvmStatic
    fun paintable(block: Block): Boolean {
        val state = block.defaultBlockState()
        return !state.isAir && !state.hasBlockEntity()
    }

    /** The shape family: stairs, slabs, full cubes, and otherwise blocks of the same class (fence, wall, pane, carpet). */
    private fun kind(state: BlockState): Any = when (state.block) {
        is StairBlock -> StairBlock::class.java
        is SlabBlock -> SlabBlock::class.java
        else -> if (state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) FullCube else state.block.javaClass
    }

    /** Whether two blocks share a shape, so a paint needs only one of them. */
    @JvmStatic
    fun sameShape(a: Block, b: Block): Boolean = kind(a.defaultBlockState()) == kind(b.defaultBlockState())

    /** The shape as the menu names it. */
    @JvmStatic
    fun shapeName(block: Block): String = when (val kind = kind(block.defaultBlockState())) {
        FullCube -> "Full Block"
        StairBlock::class.java -> "Stairs"
        SlabBlock::class.java -> "Slab"
        else -> (kind as Class<*>).simpleName.removeSuffix("Block").replace(Regex("(?<=[a-z])(?=[A-Z])"), " ")
    }

    /** [target] as it looks in [real]'s place (facing, half, water kept), or null when the shapes differ. */
    @JvmStatic
    fun painted(real: BlockState, target: Block): BlockState? {
        if (real.isAir || real.hasBlockEntity() || !paintable(target)) return null
        var state = target.defaultBlockState()
        if (kind(real) != kind(state)) return null
        for (property in real.properties) if (state.hasProperty(property)) state = copy(real, state, property)
        return state
    }

    private fun <T : Comparable<T>> copy(from: BlockState, to: BlockState, property: Property<T>): BlockState =
        to.setValue(property, from.getValue(property))
}

/** One paint: a store of blocks (one per shape), an optional mask, a brush size, and the cells painted with it. */
class WorldPaintEntry(val id: Int, var name: String, blocks: List<Block>, var radius: Int, var shown: Boolean) {
    private val store = ArrayList(blocks)

    val blocks: List<Block> get() = store

    /** Adds [block], or swaps it for the block of the same shape. */
    fun put(block: Block) {
        val index = store.indexOfFirst { WorldPaintRules.sameShape(it, block) }
        if (index < 0) store.add(block) else store[index] = block
    }

    /** The last block stays: a paint without one is deleted instead. */
    fun remove(block: Block) {
        if (store.size > 1) store.remove(block)
    }

    /** On: only the blocks in [mask] are replaced. */
    var masked = false
    private val allowed = ArrayList<Block>()

    val mask: List<Block> get() = allowed

    fun allow(block: Block) {
        if (block !in allowed) allowed.add(block)
    }

    fun disallow(block: Block) {
        allowed.remove(block)
    }

    /** The blocks the mask limits this paint to; empty for no limit, which a mask with nothing listed also means. */
    fun limit(): Set<Block> = if (masked) allowed.toHashSet() else emptySet()

    /** The stored block that may stand in for [real], or null. */
    fun blockFor(real: BlockState): Block? {
        val limit = limit()
        if (limit.isNotEmpty() && real.block !in limit) return null
        return store.firstOrNull { WorldPaintRules.painted(real, it) != null }
    }
}

/** What the mesh threads need of one entry. */
private class Target(val blocks: Array<Block>, val limit: Set<Block>)

/** A painted spot. It shows only while the block there is still [original]. */
data class WorldPaintCell(val original: Block, val entry: Int)

/**
 * One island's paint. Edited on the client thread only; [apply] is read by the chunk mesh threads, so both maps are
 * replaced whole on every change and never mutated once published.
 */
class WorldPaintLayer {
    private val entries = LinkedHashMap<Int, WorldPaintEntry>()

    @Volatile
    private var cells = Long2ObjectOpenHashMap<Long2ObjectOpenHashMap<WorldPaintCell>>()

    /** What each entry id paints with; null for a hidden or missing entry. */
    @Volatile
    private var targets = arrayOfNulls<Target>(1)

    private var count = 0

    fun size(): Int = count

    fun entries(): List<WorldPaintEntry> = entries.values.toList()

    fun entry(id: Int): WorldPaintEntry? = entries[id]

    fun addEntry(name: String, block: Block, radius: Int): WorldPaintEntry {
        val id = (entries.keys.maxOrNull() ?: 0) + 1
        val entry = WorldPaintEntry(id, name, listOf(block), radius, true)
        entries[id] = entry
        publish()
        return entry
    }

    /** Call after changing an entry's blocks, mask or switch. */
    fun publish() {
        val next = arrayOfNulls<Target>((entries.keys.maxOrNull() ?: 0) + 1)
        for (entry in entries.values) if (entry.shown) next[entry.id] = Target(entry.blocks.toTypedArray(), entry.limit())
        targets = next
    }

    fun removeEntry(id: Int): Set<Long> {
        val gone = HashMap<Long, WorldPaintCell?>()
        forEachCell { pos, cell -> if (cell.entry == id) gone[pos] = null }
        val touched = edit(gone)
        entries.remove(id)
        publish()
        return touched
    }

    fun cellAt(pos: Long): WorldPaintCell? = cells.get(sectionOf(pos))?.get(pos)

    /** Sets (or, with null, erases) cells and returns the keys of the sections that changed. */
    fun edit(changes: Map<Long, WorldPaintCell?>): Set<Long> {
        val next = Long2ObjectOpenHashMap(cells)
        val touched = HashSet<Long>()
        for ((pos, cell) in changes) {
            val key = sectionOf(pos)
            val section = next.get(key)
            val before = section?.get(pos)
            if (before == cell || (cell != null && before == null && count >= MAX_CELLS)) continue
            val copy = if (key in touched) section!! else section?.let { Long2ObjectOpenHashMap(it) } ?: Long2ObjectOpenHashMap()
            touched.add(key)
            next.put(key, copy)
            if (cell == null) {
                copy.remove(pos)
                count--
            } else {
                copy.put(pos, cell)
                if (before == null) count++
            }
        }
        for (key in touched) if (next.get(key).isEmpty()) next.remove(key)
        if (touched.isNotEmpty()) cells = next
        return touched
    }

    fun sections(): Set<Long> = HashSet(cells.keys)

    fun sectionsOf(id: Int): Set<Long> {
        val found = HashSet<Long>()
        forEachCell { pos, cell -> if (cell.entry == id) found.add(sectionOf(pos)) }
        return found
    }

    fun forEachCell(action: (Long, WorldPaintCell) -> Unit) {
        for (section in cells.values) for (cell in section.long2ObjectEntrySet()) action(cell.longKey, cell.value)
    }

    /** What the chunk mesh draws at [pos], where the world holds [real]. */
    fun apply(pos: BlockPos, real: BlockState): BlockState {
        val map = cells
        if (map.isEmpty()) return real
        val section = map.get(SectionPos.asLong(pos.x shr 4, pos.y shr 4, pos.z shr 4)) ?: return real
        val cell = section.get(pos.asLong()) ?: return real
        if (real.block !== cell.original) return real
        val target = targets.getOrNull(cell.entry) ?: return real
        if (target.limit.isNotEmpty() && real.block !in target.limit) return real
        for (block in target.blocks) return WorldPaintRules.painted(real, block) ?: continue
        return real
    }

    private fun sectionOf(pos: Long): Long =
        SectionPos.asLong(BlockPos.getX(pos) shr 4, BlockPos.getY(pos) shr 4, BlockPos.getZ(pos) shr 4)

    /**
     * ```
     * GAPAINT 1
     * @ <id> <block>[,<block>...] <brush size> <shown> <name>
     * ? <mask on> [<block>[,<block>...]]        (belongs to the @ line above; absent without a mask)
     * = <original block> <entry id>
     * <x> <y> <z>
     * ```
     */
    fun serialize(): String {
        val out = StringBuilder(HEADER).append('\n')
        for (entry in entries.values) {
            out.append("@ ${entry.id} ${entry.blocks.joinToString(",") { id(it) }} ${entry.radius} ${entry.shown} ${entry.name.replace('\n', ' ').replace('\r', ' ')}\n")
            if (entry.masked || entry.mask.isNotEmpty()) out.append("? ${entry.masked} ${entry.mask.joinToString(",") { id(it) }}\n")
        }
        val groups = LinkedHashMap<WorldPaintCell, ArrayList<Long>>()
        forEachCell { pos, cell -> groups.getOrPut(cell) { ArrayList() }.add(pos) }
        for ((cell, positions) in groups) {
            out.append("= ").append(id(cell.original)).append(' ').append(cell.entry).append('\n')
            for (pos in positions) {
                out.append(BlockPos.getX(pos)).append(' ').append(BlockPos.getY(pos)).append(' ').append(BlockPos.getZ(pos)).append('\n')
            }
        }
        return out.toString()
    }

    private fun id(block: Block): String = BuiltInRegistries.BLOCK.getKey(block).toString()

    companion object {
        /** Keeps the file under the writer's 1 MiB limit. */
        const val MAX_CELLS = 50_000
        const val MAX_ENTRIES = 32
        private const val HEADER = "GAPAINT 1"

        /** Null when [text] is not a whole, valid paint file: a partly read one would lose the rest on save. */
        @JvmStatic
        fun parse(text: String): WorldPaintLayer? {
            val lines = text.split('\n').map { it.trimEnd('\r') }.filter { it.isNotEmpty() }
            if (lines.firstOrNull() != HEADER) return null
            val layer = WorldPaintLayer()
            val changes = HashMap<Long, WorldPaintCell?>()
            var group: WorldPaintCell? = null
            var last: WorldPaintEntry? = null
            for (line in lines.drop(1)) {
                when (line[0]) {
                    '@' -> {
                        val part = line.split(' ', limit = 6)
                        if (part.size < 5) return null
                        val id = part[1].toIntOrNull()?.takeIf { it in 1..999 } ?: return null
                        val blocks = part[2].split(',').map { block(it) ?: return null }
                        val radius = part[3].toIntOrNull() ?: return null
                        val entry = WorldPaintEntry(id, part.getOrElse(5) { "" }, blocks, radius, part[4] == "true")
                        layer.entries[id] = entry
                        last = entry
                    }
                    '?' -> {
                        val entry = last ?: return null
                        val part = line.split(' ')
                        if (part.size != 3) return null
                        entry.masked = part[1] == "true"
                        for (name in part[2].split(',').filter { it.isNotEmpty() }) entry.allow(block(name) ?: return null)
                    }
                    '=' -> {
                        val part = line.split(' ')
                        if (part.size != 3) return null
                        val original = block(part[1]) ?: return null
                        val id = part[2].toIntOrNull()?.takeIf { it in layer.entries } ?: return null
                        group = WorldPaintCell(original, id)
                    }
                    else -> {
                        val cell = group ?: return null
                        val part = line.split(' ')
                        if (part.size != 3) return null
                        val x = part[0].toIntOrNull() ?: return null
                        val y = part[1].toIntOrNull() ?: return null
                        val z = part[2].toIntOrNull() ?: return null
                        changes[BlockPos.asLong(x, y, z)] = cell
                    }
                }
            }
            layer.edit(changes)
            layer.publish()
            return layer
        }

        private fun block(name: String): Block? {
            val id = Identifier.tryParse(name) ?: return null
            return if (BuiltInRegistries.BLOCK.containsKey(id)) BuiltInRegistries.BLOCK.getValue(id) else null
        }
    }
}
