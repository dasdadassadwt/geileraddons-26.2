package geiler.addons.client.tiki

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.world.level.block.AbstractSkullBlock
import net.minecraft.world.level.block.SkullBlock
import net.minecraft.world.level.block.state.BlockState

/** Finding and reading the three-skull columns a tiki is made of. */
object TikiStacks {
    const val STACK_HEIGHT = 3

    @JvmStatic
    fun isSkull(level: ClientLevel, pos: BlockPos): Boolean =
        level.isLoaded(pos) && level.getBlockState(pos).block is AbstractSkullBlock

    /** Returns the floor skull rotation, or -1 when this is not a readable floor skull. */
    @JvmStatic
    fun readRotation(level: ClientLevel, pos: BlockPos): Int {
        if (!level.isLoaded(pos)) return -1
        val state: BlockState = level.getBlockState(pos)
        if (state.block !is AbstractSkullBlock || !state.hasProperty(SkullBlock.ROTATION)) return -1
        return state.getValue(SkullBlock.ROTATION)
    }

    /** Returns how many of the three slots starting at base hold a readable floor skull. */
    @JvmStatic
    fun readableSlots(level: ClientLevel, base: BlockPos): Int {
        var count = 0
        for (index in 0 until STACK_HEIGHT) if (readRotation(level, base.above(index)) >= 0) count++
        return count
    }

    /** Returns bottom-to-top rotations, or null if any skull is a wall head or missing. */
    @JvmStatic
    fun readRotations(level: ClientLevel, base: BlockPos): IntArray? {
        val rotations = IntArray(STACK_HEIGHT)
        for (index in 0 until STACK_HEIGHT) {
            val pos = base.above(index)
            if (!level.isLoaded(pos)) return null
            val state = level.getBlockState(pos)
            if (state.block !is AbstractSkullBlock || !state.hasProperty(SkullBlock.ROTATION)) return null
            rotations[index] = state.getValue(SkullBlock.ROTATION)
        }
        return rotations
    }
}
