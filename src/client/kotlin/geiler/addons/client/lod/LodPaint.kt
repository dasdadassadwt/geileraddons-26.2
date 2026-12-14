package geiler.addons.client.lod

import geiler.addons.client.worldpaint.WorldPaintLayer
import net.minecraft.commands.arguments.blocks.BlockStateParser
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.level.block.state.BlockState

/** World Paint on far terrain: a record is meshed as a painted copy; the cached record stays as the server sent it. */
object LodPaint {
    /** [record] with [layer] applied, or [record] itself when nothing in it shows paint. [tint] is a state's plain ARGB tint. */
    @JvmStatic
    fun painted(record: ChunkRecord, island: IslandData, layer: WorldPaintLayer, tint: (BlockState) -> Int): ChunkRecord {
        var states: IntArray? = null
        var tints: IntArray? = null
        val pos = BlockPos.MutableBlockPos()
        for (i in record.blocks.indices) {
            val packed = record.blocks[i]
            pos.set(
                record.x * 16 + ShellExtractor.unpackX(packed),
                record.minSection * 16 + ShellExtractor.unpackY(packed),
                record.z * 16 + ShellExtractor.unpackZ(packed),
            )
            if (layer.cellAt(pos.asLong()) == null) continue
            val real = parse(island.paletteName(record.states[i])) ?: continue
            val shown = layer.apply(pos, real)
            if (shown === real) continue
            val nextStates = states ?: record.states.copyOf().also { states = it }
            val nextTints = tints ?: record.tints.copyOf().also { tints = it }
            nextStates[i] = island.paletteId(IslandWorker.stateName(shown))
            nextTints[i] = tint(shown)
        }
        val changed = states ?: return record
        return ChunkRecord(record.x, record.z, record.minSection, record.digests, record.blocks, changed, tints!!)
    }

    private fun parse(name: String): BlockState? = try {
        BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, name, false).blockState()
    } catch (_: Exception) {
        null
    }
}
