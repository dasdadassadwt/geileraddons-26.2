package geiler.addons.client.lod

import net.minecraft.client.model.geom.builders.UVPair
import net.minecraft.client.renderer.block.FluidStateModelSet
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart
import net.minecraft.client.renderer.block.BlockStateModelSet
import net.minecraft.client.renderer.chunk.ChunkSectionLayer
import net.minecraft.client.resources.model.geometry.BakedQuad
import net.minecraft.commands.arguments.blocks.BlockStateParser
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.util.RandomSource
import net.minecraft.world.level.EmptyBlockGetter
import net.minecraft.world.level.block.LeavesBlock
import net.minecraft.world.level.block.state.BlockState

/**
 * Baked block models per palette entry of one island (plan section 7), as [FarMesher.QuadData]. Built lazily on the
 * worker from the model sets captured at island open; cleared on island change and on resource reload. A palette name
 * that no longer parses (block removed by a game update) has no quads.
 */
class BakedQuadTable(
    private val island: IslandData,
    private val models: BlockStateModelSet,
    private val fluids: FluidStateModelSet,
    private val cutoutLeaves: Boolean,
) : FarMesher.QuadSource {
    private class Entry(
        val faces: Array<List<FarMesher.QuadData>>,
        val loose: List<FarMesher.QuadData>,
        val fluid: FarMesher.QuadData?,
        val aoShade: Float,
    )

    private val entries = ArrayList<Entry?>()
    private val random = RandomSource.create(42L)
    private val parts = ArrayList<BlockStateModelPart>()

    override fun faceQuads(paletteId: Int, dir: Int): List<FarMesher.QuadData> = entry(paletteId).faces[dir]

    override fun looseQuads(paletteId: Int): List<FarMesher.QuadData> = entry(paletteId).loose

    override fun fluidTop(paletteId: Int): FarMesher.QuadData? = entry(paletteId).fluid

    override fun aoShade(paletteId: Int): Float = entry(paletteId).aoShade

    private fun entry(paletteId: Int): Entry {
        while (entries.size <= paletteId) entries.add(null)
        entries[paletteId]?.let { return it }
        val built = build(parse(island.paletteName(paletteId)))
        entries[paletteId] = built
        return built
    }

    private fun parse(name: String): BlockState? = try {
        BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, name, false).blockState()
    } catch (_: Exception) {
        null
    }

    private fun build(state: BlockState?): Entry {
        if (state == null || state.isAir) return EMPTY
        val faces = Array<MutableList<FarMesher.QuadData>>(6) { ArrayList() }
        val loose = ArrayList<FarMesher.QuadData>()
        parts.clear()
        random.setSeed(42L)
        models.get(state).collectParts(random, parts)
        // Vanilla draws leaves solid when Cutout Leaves is off (`ModelBlockRenderer.forceOpaque`).
        val solid = !cutoutLeaves && state.block is LeavesBlock
        for (part in parts) {
            for (direction in Direction.entries) for (quad in part.getQuads(direction)) faces[direction.ordinal].add(convert(quad, solid))
            for (quad in part.getQuads(null)) loose.add(convert(quad, solid))
        }
        val fluidState = state.fluidState
        val fluid = if (fluidState.isEmpty) null else fluidTop(fluidState)
        val aoShade = try {
            state.getShadeBrightness(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)
        } catch (_: RuntimeException) {
            1f
        }
        return Entry(faces.map { it.toList() }.toTypedArray(), loose, fluid, aoShade)
    }

    private fun convert(quad: BakedQuad, solid: Boolean): FarMesher.QuadData {
        val info = quad.materialInfo()
        val pos = FloatArray(12) { i -> quad.position(i / 3).get(i % 3) }
        val uv = FloatArray(8) { i ->
            val packed = quad.packedUV(i / 2)
            if (i % 2 == 0) UVPair.unpackU(packed) else UVPair.unpackV(packed)
        }
        val layer = if (solid) FarMesher.LAYER_SOLID else layerOf(info.layer())
        return FarMesher.QuadData(pos, uv, info.tintIndex() >= 0, info.shade(), layer, quad.direction().ordinal)
    }

    /** Fluids have no baked quads: the still sprite on a flat top at vanilla's source height, as S4 found. */
    private fun fluidTop(fluidState: net.minecraft.world.level.material.FluidState): FarMesher.QuadData? {
        val model = fluids.get(fluidState) ?: return null
        val sprite = model.stillMaterial().sprite()
        val h = FLUID_TOP
        val pos = floatArrayOf(0f, h, 0f, 0f, h, 1f, 1f, h, 1f, 1f, h, 0f)
        val uv = floatArrayOf(sprite.u0, sprite.v0, sprite.u0, sprite.v1, sprite.u1, sprite.v1, sprite.u1, sprite.v0)
        return FarMesher.QuadData(pos, uv, model.tintSource() != null, true, layerOf(model.layer()), FarMesher.DIR_UP)
    }

    private companion object {
        val EMPTY = Entry(Array(6) { emptyList() }, emptyList(), null, 1f)
        const val FLUID_TOP = 14f / 16f

        fun layerOf(layer: ChunkSectionLayer): Int = when (layer) {
            ChunkSectionLayer.SOLID -> FarMesher.LAYER_SOLID
            ChunkSectionLayer.CUTOUT -> FarMesher.LAYER_CUTOUT
            ChunkSectionLayer.TRANSLUCENT -> FarMesher.LAYER_TRANSLUCENT
        }
    }
}
