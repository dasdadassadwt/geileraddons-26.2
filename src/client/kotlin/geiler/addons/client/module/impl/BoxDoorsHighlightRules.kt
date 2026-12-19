package geiler.addons.client.module.impl

import geiler.addons.client.dungeon.DungeonDoorTracker
import net.minecraft.world.item.DyeColor
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState

/** Small source-state and highlight rules shared by Box Doors and its offline checks. */
object BoxDoorsHighlightRules {
    /** Tests the authoritative closed-door source state, which may differ from a local glass projection. */
    @JvmStatic
    fun isDoorSourceState(type: DungeonDoorTracker.Type?, state: BlockState?): Boolean {
        if (type == null || state == null) return false
        return (type == DungeonDoorTracker.Type.WITHER && state.`is`(Blocks.COAL_BLOCK)) ||
            (type == DungeonDoorTracker.Type.BLOOD && state.`is`(Blocks.DYED_TERRACOTTA.pick(DyeColor.RED)))
    }
}
