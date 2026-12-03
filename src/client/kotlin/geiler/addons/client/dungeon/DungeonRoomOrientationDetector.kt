package geiler.addons.client.dungeon

import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.world.item.DyeColor
import net.minecraft.world.level.block.Blocks

/** Resolves one room's corner orientation from already-loaded blue-terracotta roof markers. */
class DungeonRoomOrientationDetector private constructor() {
    companion object {
        /** Returns null when shape, chunk availability, or marker evidence is ambiguous or incomplete. */
        @JvmStatic
        fun resolve(
            client: Minecraft?,
            cells: List<DungeonGridRules.Cell>?,
            shape: String?,
            markerY: Int,
        ): DungeonRoomOrientationRules.Candidate? = resolve(client, cells, shape, "", markerY)

        /** Handles Devonian's fixed north-west transform for Fairy rooms before roof-marker lookup. */
        @JvmStatic
        fun resolve(
            client: Minecraft?,
            cells: List<DungeonGridRules.Cell>?,
            shape: String?,
            roomType: String?,
            markerY: Int,
        ): DungeonRoomOrientationRules.Candidate? {
            if (client == null || !client.isSameThread()) return null
            val level = client.level ?: return null
            val candidates = DungeonRoomOrientationRules.candidates(cells, shape, markerY)
            if (candidates.isEmpty()) return null
            if (roomType.equals("FAIRY", ignoreCase = true)) {
                return candidates.firstOrNull { it.rotation == 0 }
            }
            for (candidate in candidates) {
                if (!level.hasChunkAt(BlockPos(candidate.markerX, candidate.markerY, candidate.markerZ))) {
                    return null
                }
            }
            val blueTerracotta = Blocks.DYED_TERRACOTTA.pick(DyeColor.BLUE)
            val direct = DungeonRoomOrientationRules.uniqueMarkedCandidate(candidates) { candidate ->
                if (candidate == null) return@uniqueMarkedCandidate false
                level.getBlockState(BlockPos(candidate.markerX, candidate.markerY, candidate.markerZ))
                    .`is`(blueTerracotta)
            }
            if (direct != null || cells == null || cells.size <= 1) return direct
            // Multi-tile rooms can contain decorative roof clay; match Odin/SRM's air-or-blue-terracotta neighbor rule.
            return DungeonRoomOrientationRules.uniqueMarkedCandidate(candidates) { candidate ->
                if (candidate == null) return@uniqueMarkedCandidate false
                val pos = BlockPos(candidate.markerX, candidate.markerY, candidate.markerZ)
                if (!level.getBlockState(pos).`is`(blueTerracotta)) return@uniqueMarkedCandidate false
                val neighbors = arrayOf(pos.north(), pos.south(), pos.east(), pos.west())
                neighbors.all { n ->
                    if (!level.hasChunkAt(n)) return@all false
                    val state = level.getBlockState(n)
                    state.isAir || state.`is`(blueTerracotta)
                }
            }
        }
    }
}
