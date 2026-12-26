package geiler.addons.client.module.impl

/** Gate rules for the optional special-mob dungeon overlay. */
class DungeonSpecialMobRules private constructor() {
    companion object {
        /** Half of a Wither's normal 0.9 block width: smaller ones (the shrunken boss-room Withers) are not boxed. */
        const val MIN_WITHER_WIDTH = 0.45f

        @JvmStatic
        fun isFullSizeWither(width: Float): Boolean = width >= MIN_WITHER_WIDTH

        /** A Wither overlay is enabled only in F7, regular or Master, after the dungeon's boss-entry signal. */
        @JvmStatic
        fun shouldScanF7WitherBoss(
            enabled: Boolean,
            inDungeon: Boolean,
            floorSeven: Boolean,
            bossPhaseObserved: Boolean,
        ): Boolean = enabled && inDungeon && floorSeven && bossPhaseObserved

    }
}
