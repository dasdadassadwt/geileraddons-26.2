package geiler.addons.client.module.impl

import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.JavaStringSemantics
import java.util.Locale

/** Name rules for the optional special-mob dungeon overlay. */
class DungeonSpecialMobRules private constructor() {
    companion object {
        /** Strict F7 label filter (regular and Master Mode); entity type is checked separately by the caller. */
        @JvmStatic
        fun isF7WitherBossName(name: String?): Boolean = "wither" == normalize(name)

        /** A Wither overlay is enabled only in F7, regular or Master, after the dungeon's boss-entry signal. */
        @JvmStatic
        fun shouldScanF7WitherBoss(
            enabled: Boolean,
            inDungeon: Boolean,
            floorSeven: Boolean,
            bossPhaseObserved: Boolean,
        ): Boolean = enabled && inDungeon && floorSeven && bossPhaseObserved

        /** Early entity-type signal is accepted only after boss entry has been observed. */
        @JvmStatic
        fun isEarlyF7WitherBoss(
            floorSeven: Boolean,
            bossPhaseObserved: Boolean,
            witherEntity: Boolean,
        ): Boolean = floorSeven && bossPhaseObserved && witherEntity

        @JvmStatic
        fun isF7WitherBoss(
            floorSeven: Boolean,
            witherBossEntity: Boolean,
            name: String?,
        ): Boolean = floorSeven && witherBossEntity && isF7WitherBossName(name)

        private val NON_ALNUM = Regex("[^a-z0-9]+")
        private val WHITESPACE = Regex("\\s+")

        private fun normalize(name: String?): String {
            val stripped = ChatText.stripForMatch(name ?: "")
            val lowered = stripped.lowercase(Locale.ROOT)
            return JavaStringSemantics.trim(lowered.replace(NON_ALNUM, " "))
                .replace(WHITESPACE, " ")
        }
    }
}
