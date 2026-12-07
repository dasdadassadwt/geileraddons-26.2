package geiler.addons.client.lod

import net.minecraft.client.renderer.block.BlockAndTintGetter
import net.minecraft.core.BlockPos
import net.minecraft.world.level.CardinalLighting
import net.minecraft.world.level.ColorResolver
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunkSection
import net.minecraft.world.level.lighting.LevelLightEngine
import net.minecraft.world.level.material.FluidState

/**
 * A world view over one chunk's copied sections, so vanilla's own tint sources (`colorInWorld`) can run on the capture
 * worker. Biome tints are read without vanilla's neighbour blending; outside the chunk everything is air.
 */
class SnapshotTintGetter(
    private val chunkX: Int,
    private val chunkZ: Int,
    private val minSectionY: Int,
    private val sections: Array<LevelChunkSection?>,
) : BlockAndTintGetter {
    private fun section(pos: BlockPos): LevelChunkSection? {
        if (pos.x shr 4 != chunkX || pos.z shr 4 != chunkZ) return null
        val index = (pos.y shr 4) - minSectionY
        return if (index in sections.indices) sections[index] else null
    }

    override fun getBlockTint(pos: BlockPos, resolver: ColorResolver): Int {
        val section = section(pos) ?: return -1
        val biome = section.getNoiseBiome((pos.x and 15) shr 2, (pos.y and 15) shr 2, (pos.z and 15) shr 2)
        return resolver.getColor(biome.value(), pos.x.toDouble(), pos.z.toDouble())
    }

    override fun getBlockState(pos: BlockPos): BlockState =
        section(pos)?.getBlockState(pos.x and 15, pos.y and 15, pos.z and 15) ?: Blocks.AIR.defaultBlockState()

    override fun getFluidState(pos: BlockPos): FluidState = getBlockState(pos).fluidState

    override fun getBlockEntity(pos: BlockPos): BlockEntity? = null

    override fun cardinalLighting(): CardinalLighting = CardinalLighting.DEFAULT

    // Tint sources never ask for light; a far chunk has no light engine of its own.
    override fun getLightEngine(): LevelLightEngine = throw UnsupportedOperationException("no light in a chunk snapshot")

    override fun getHeight(): Int = sections.size * 16

    override fun getMinY(): Int = minSectionY * 16
}
