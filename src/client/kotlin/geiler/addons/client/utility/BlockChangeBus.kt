package geiler.addons.client.utility

import geiler.addons.client.dungeon.DungeonDoorTracker
import geiler.addons.client.dungeon.helpers.DungeonLividHighlight
import geiler.addons.client.macros.tiki.TikiMacro
import geiler.addons.client.macros.tiki.TikiRouteRecorder
import geiler.addons.client.module.impl.CrystalHollowsHelperModule
import geiler.addons.client.module.impl.DungeonAssistModule
import geiler.addons.client.module.impl.I4HelperModule
import geiler.addons.client.module.impl.PowderChestModule
import geiler.addons.client.module.impl.SecretRoutesModule
import geiler.addons.client.module.impl.TerracottaTimerModule
import geiler.addons.client.module.impl.TikiHelperModule
import geiler.addons.client.module.impl.WitherDragonsModule
import net.minecraft.core.BlockPos
import net.minecraft.world.level.block.state.BlockState

/**
 * Single fan-out bus for server block updates (single-block and multi-block section packets),
 * preventing handler drift between `handleBlockUpdate` and `handleChunkBlocksUpdate`.
 */
object BlockChangeBus {
    @JvmStatic
    @JvmOverloads
    fun onServerBlockChange(
        pos: BlockPos,
        oldState: BlockState?,
        newState: BlockState,
        puzzleBeforePos: BlockPos? = pos,
    ) {
        DungeonLividHighlight.onMarkerBlockUpdate(pos, newState)
        I4HelperModule.INSTANCE.onBlockChange(pos, newState)
        TikiHelperModule.INSTANCE.onBlockChange(pos, newState)
        TikiRouteRecorder.onBlockChange(pos, oldState, newState)
        TikiMacro.onBlockChange(pos, newState)
        DungeonDoorTracker.onBlockChange(pos)
        WitherDragonsModule.INSTANCE.onBlockUpdate(pos.x, pos.y, pos.z, newState.isAir)
        TerracottaTimerModule.INSTANCE.onBlockChange(pos, newState)
        PowderChestModule.INSTANCE.onBlockChange(pos, oldState, newState)
        CrystalHollowsHelperModule.INSTANCE.onBlockChange(pos, newState)
        SecretRoutesModule.INSTANCE.onServerBlockUpdate(pos, oldState, newState)
        DungeonAssistModule.INSTANCE.onPuzzleBlockChange(puzzleBeforePos, oldState, pos, newState)
    }
}
