package geiler.addons.client.dungeon

import java.util.Locale

/**
 * Pure rules for Secret Clicked, ported from Odin's `SecretClicked` and its secret events (BSD-3-Clause, behavior
 * only): which clicks, pickups and bat sounds count as a secret, and when a new box or chime is allowed.
 */
object SecretClickedRules {
    /** Odin's wither essence owner id; [SecretHitboxRules] knows the other one Hypixel sends. */
    const val ODIN_WITHER_ESSENCE_ID = "2865274b-3097-394e-8149-ec629c72d850"

    /** Odin skips secret skulls farther than this squared distance from the eyes (block corner). */
    const val SKULL_MAX_DISTANCE_SQ = 23.0

    /** Item pickups and despawns count only within this many blocks of the player. */
    const val ITEM_MAX_DISTANCE = 6.0

    /** Hypixel plays the secret bat's hurt and death sounds at exactly this volume. */
    const val BAT_SECRET_VOLUME = 0.1f

    const val CHIME_MIN_GAP_MILLIS = 10L

    const val LOCKED_CHEST_MESSAGE = "That chest is locked!"

    private val DUNGEON_ITEM_DROPS = listOf(
        "Health Potion VIII Splash Potion", "Healing Potion 8 Splash Potion", "Healing Potion VIII Splash Potion",
        "Healing VIII Splash Potion", "Healing 8 Splash Potion", "Decoy", "Inflatable Jerry", "Spirit Leap", "Trap",
        "Training Weights", "Defuse Kit", "Dungeon Chest Key", "Treasure Talisman", "Revive Stone",
        "Architect's First Draft", "Secret Dye", "Candycomb",
    ).map { it.lowercase(Locale.ROOT) }

    @JvmStatic
    fun isSecretSkullId(ownerId: String?): Boolean =
        ownerId != null && (ownerId.lowercase(Locale.ROOT) == ODIN_WITHER_ESSENCE_ID || SecretHitboxRules.skullKind(ownerId) != null)

    /** Chests, trapped chests and levers by block id path; skulls are decided by [isSecretSkullId]. */
    @JvmStatic
    fun isSecretBlockId(blockPath: String?): Boolean = blockPath == "chest" || blockPath == "trapped_chest" || blockPath == "lever"

    @JvmStatic
    fun skullInReach(distanceSq: Double): Boolean = distanceSq <= SKULL_MAX_DISTANCE_SQ

    /** Case-insensitive "contains one of", like Odin, so a stack count or rarity prefix still matches. */
    @JvmStatic
    fun isDungeonItemDrop(name: String?): Boolean {
        if (name.isNullOrEmpty()) return false
        val lower = name.lowercase(Locale.ROOT)
        return DUNGEON_ITEM_DROPS.any { lower.contains(it) }
    }

    @JvmStatic
    fun isBatSecretSound(soundId: String?, volume: Float): Boolean =
        (soundId == "minecraft:entity.bat.hurt" || soundId == "minecraft:entity.bat.death") && volume == BAT_SECRET_VOLUME

    @JvmStatic
    fun chimeAllowed(chime: Boolean, inBoss: Boolean, chimeInBoss: Boolean, nowMillis: Long, lastMillis: Long): Boolean =
        chime && (!inBoss || chimeInBoss) && nowMillis - lastMillis > CHIME_MIN_GAP_MILLIS

    /** Secret blocks clicked during the boss count only with "Track Secret Blocks in Boss" on. */
    @JvmStatic
    fun blockInteractCounts(inBoss: Boolean, allowSecretBlocksInBoss: Boolean): Boolean = !inBoss || allowSecretBlocksInBoss

    /**
     * Whether a secret already given feedback [lastMillis] ago (or never, [Long.MIN_VALUE]) is a repeat inside the
     * Confirmation Window: the same item picked up and then unloaded, or the same block clicked twice, counts once.
     */
    @JvmStatic
    fun repeatInWindow(nowMillis: Long, lastMillis: Long, windowMillis: Long): Boolean =
        lastMillis != Long.MIN_VALUE && nowMillis - lastMillis in 0 until windowMillis

    @JvmStatic
    fun boxAllowed(boxes: Boolean, inBoss: Boolean, boxInBoss: Boolean, alreadyBoxed: Boolean): Boolean =
        boxes && (!inBoss || boxInBoss) && !alreadyBoxed
}
