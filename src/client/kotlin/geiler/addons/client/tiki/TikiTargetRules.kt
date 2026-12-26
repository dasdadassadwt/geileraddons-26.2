package geiler.addons.client.tiki

import geiler.addons.client.hunting.HuntingProfitRules
import geiler.addons.client.macros.killer.MobNames
import geiler.addons.client.module.impl.HuntingAxeBlockerRules
import geiler.addons.client.tree.ChatText
import java.util.Locale

/**
 * Pure combat, item and nameplate rules for Sneaky / Shrieky / Cheeky Tikis, free of Minecraft types so offline checks can run them.
 */
object TikiTargetRules {
    private val TIKI_NAMES = setOf("sneaky tiki", "shrieky tiki", "cheeky tiki")
    private val TIMER_HOLOGRAM = Regex("""^\d{1,3}s$""")

    /** Matches a woken Tiki nameplate (e.g. `[Lv71] ... Sneaky Tiki 50,000/50,000❤`); rejects shards and other mobs. */
    @JvmStatic
    fun isTikiName(rawName: String?): Boolean {
        if (rawName.isNullOrBlank()) return false
        val plain = ChatText.plain(rawName)
        if (plain.contains("shard", ignoreCase = true)) return false
        val normalized = MobNames.normalize(plain)
        return TIKI_NAMES.any { normalized.contains(it) }
    }

    /** Matches a deployed Pocket Black Hole hologram (`Black Hole 178s` or standalone `178s` countdown). */
    @JvmStatic
    fun isBlackHoleHologram(rawName: String?): Boolean {
        if (rawName.isNullOrBlank()) return false
        val plain = ChatText.plain(rawName).trim()
        if (plain.contains("black hole", ignoreCase = true)) return true
        return TIMER_HOLOGRAM.matches(plain)
    }

    /** The game refused to place or move the Black Hole; the cooldown line does not always name the item. */
    @JvmStatic
    fun isBlackHoleRefusal(plainLine: String?): Boolean {
        val lower = plainLine?.lowercase(Locale.ROOT) ?: return false
        return lower.contains("can't move your black hole") || lower.contains("on cooldown")
    }

    /** Whether a hotbar stack is a Huntaxe (by real display name or SkyBlock item id). */
    @JvmStatic
    fun isHuntaxeItem(realName: String?, skyBlockId: String?): Boolean {
        if (HuntingAxeBlockerRules.isHuntaxe(realName)) return true
        val id = skyBlockId?.uppercase(Locale.ROOT) ?: return false
        return id.contains("HUNTAXE") || id.startsWith("VENATOR_")
    }

    /** Whether a hotbar stack is a Pocket Black Hole deployable. */
    @JvmStatic
    fun isBlackHoleItem(realName: String?, skyBlockId: String?): Boolean {
        val name = realName?.lowercase(Locale.ROOT)
        if (name != null && name.contains("black hole")) return true
        val id = skyBlockId?.uppercase(Locale.ROOT) ?: return false
        return id.contains("BLACK_HOLE")
    }

    /**
     * Whether a hotbar slot is safe for right-clicking a Tiki skull in Empty Hand mode:
     * empty, or a plain item with no right-click ability and none of the combat/teleport tools.
     */
    @JvmStatic
    fun isSafeEmptySlot(
        isEmpty: Boolean,
        rightClickAbility: String?,
        isHuntaxe: Boolean,
        isBlackHole: Boolean,
        isTeleport: Boolean,
    ): Boolean {
        if (isHuntaxe || isBlackHole || isTeleport) return false
        if (isEmpty) return true
        return rightClickAbility.isNullOrBlank()
    }

    private val SHARD_COUNT_PATTERN = Regex("""(?:x(\d+)|(\d+)x)\s+(?:Sneaky|Shrieky|Cheeky)\s+Tiki""", RegexOption.IGNORE_CASE)

    /** Whether a chat line confirms a Tiki shard capture. */
    @JvmStatic
    fun isCaptureChat(plainLine: String?): Boolean {
        if (plainLine.isNullOrBlank()) return false
        val gain = HuntingProfitRules.parse(ChatText.plain(plainLine)) ?: return false
        return gain.shard.contains("tiki", ignoreCase = true)
    }

    /** Extracts shard quantity from live Hypixel lines like `You caught x4 Shrieky Tiki Shards!` or `2x Sneaky Tiki Shard`. */
    @JvmStatic
    fun extractShardCount(plainLine: String?): Int {
        if (plainLine.isNullOrBlank()) return 1
        val plain = ChatText.plain(plainLine)
        HuntingProfitRules.parse(plain)?.let { gain ->
            if (gain.shard.contains("tiki", ignoreCase = true) && gain.amount > 0) {
                return gain.amount.coerceIn(1, 32)
            }
        }
        val match = SHARD_COUNT_PATTERN.find(plain) ?: return 1
        val digits = match.groupValues[1].ifEmpty { match.groupValues[2] }
        return digits.toIntOrNull()?.coerceIn(1, 32) ?: 1
    }

    /**
     * Whether it is time to fast-swap to the Black Hole and deploy it on the floor:
     * - With [maxDamage] on (50% max HP per hit): right after the first hit, or once HP <= 55%.
     * - With [maxDamage] off: once HP drops to or below [deployHpPercent] (or after the first hit if >= 99%).
     */
    @JvmStatic
    fun shouldDeployBlackHole(maxDamage: Boolean, confirmedHits: Int, hpFraction: Double, deployHpPercent: Double): Boolean {
        if (maxDamage) {
            return confirmedHits >= 1 || (!hpFraction.isNaN() && hpFraction <= 0.55)
        }
        if (deployHpPercent >= 99.0 && confirmedHits >= 1) return true
        return !hpFraction.isNaN() && hpFraction <= deployHpPercent / 100.0
    }

    /** Whether to place the Pocket Black Hole immediately upon puzzle wake (before Hit #1). */
    @JvmStatic
    fun isImmediateWakeBlackHole(deployOnWake: Boolean): Boolean = deployOnWake

    /**
     * Floor-only Black Hole placement gate (kept for compatibility): solid block hit, never entity or air.
     */
    @JvmStatic
    fun isValidBlackHoleFloorHit(isBlockHit: Boolean, isEntityHit: Boolean, blockIsSolid: Boolean): Boolean =
        isBlockHit && !isEntityHit && blockIsSolid

    /**
     * Fast air/open-space Black Hole placement gate: Hypixel deploys Pocket Black Holes in open air (`MISS`) or
     * against regular blocks, as long as we do not right-click directly onto a living entity or an interactive skull.
     */
    @JvmStatic
    fun isValidBlackHoleAirOrBlockHit(isEntityHit: Boolean, isInteractiveSkull: Boolean): Boolean =
        !isEntityHit && !isInteractiveSkull

    /**
     * Special impossible Tiki spots that the macro skips automatically (pedestal `-735, 128, 268` / base skull
     * `-735, 129, 268`, plus the spoken alias `-335, 128..129, 268`).
     */
    @JvmStatic
    fun isSkippedTikiCoord(x: Int, y: Int, z: Int): Boolean =
        ((x == -735 || x == -335) && z == 268 && y in 128..129)

    /**
     * True when a hit living entity belongs to the same composite Hypixel Tiki mob stack as the matched target
     * (Hypixel wraps woken Tikis with co-located `Slime` / `Zombie` hitboxes; both register melee hits).
     */
    @JvmStatic
    fun isSameCompositeTikiHit(
        horizDistToMob: Double,
        vertDistToMob: Double,
        isRealPlayer: Boolean,
        isArmorStand: Boolean,
    ): Boolean {
        if (isRealPlayer || isArmorStand) return false
        return horizDistToMob <= 1.55 && vertDistToMob <= 2.6
    }

    /** Whether the Tiki is low enough (default <= 10% HP) for the deployed Black Hole to suck it in. */
    @JvmStatic
    fun isReadyToCapture(hpFraction: Double, thresholdPercent: Double = 10.0): Boolean =
        !hpFraction.isNaN() && hpFraction <= thresholdPercent / 100.0

    /** How long after a fight ended by its Tiki despawning the capture chat for it may still arrive. */
    const val PENDING_CAPTURE_MS = 5_000L

    /** Whether a capture chat at [nowMs] belongs to the fight that ended by despawn at [pendingSinceMs] (0 = none). */
    @JvmStatic
    fun captureChatIsPrevious(nowMs: Long, pendingSinceMs: Long): Boolean =
        pendingSinceMs > 0L && nowMs - pendingSinceMs in 0L..PENDING_CAPTURE_MS

    /** A fight can only have captured its Tiki once its Black Hole is out or it has landed hits. */
    @JvmStatic
    fun combatAcceptsCaptureChat(blackHolePlaced: Boolean, confirmedHits: Int): Boolean =
        blackHolePlaced || confirmedHits > 0

    /** Largest angle between a player's view and the Tiki that still counts as looking at it. */
    const val CONTEST_LOOK_DEG = 25.0

    /**
     * Why a player near a live Tiki is hunting it, or null when they are only nearby (flying past, standing around).
     * [lookAngleDeg] is the angle between their view and the Tiki (NaN when unknown).
     */
    @JvmStatic
    fun contestReason(
        lookAngleDeg: Double,
        holdsHuntaxe: Boolean,
        holdsBlackHole: Boolean,
        swinging: Boolean,
        blackHoleHologramNear: Boolean,
    ): String? = when {
        holdsHuntaxe -> "huntaxe"
        holdsBlackHole -> "blackhole"
        blackHoleHologramNear -> "hologram"
        swinging -> "swing"
        !lookAngleDeg.isNaN() && lookAngleDeg <= CONTEST_LOOK_DEG -> "look"
        else -> null
    }
}
