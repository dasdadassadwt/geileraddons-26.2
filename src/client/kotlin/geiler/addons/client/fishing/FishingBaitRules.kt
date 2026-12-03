package geiler.addons.client.fishing

import java.util.Locale

/** Bait reading, display text and warning rules, after SkyHanni's FishingBaitDisplay and FishingBaitWarnings. */
object FishingBaitRules {
    /** Bait sits in the last hotbar slot. */
    const val BAIT_HOTBAR_SLOT = 8

    private val REMAINING = Regex("Bait Remaining: ([\\d,]+)")

    /** The bait count from a stack's plain lore, or null when the lore has no `Bait Remaining` line. */
    @JvmStatic
    fun amount(lore: List<String>): Int? {
        for (line in lore) {
            val match = REMAINING.find(line) ?: continue
            return match.groupValues[1].replace(",", "").toIntOrNull()
        }
        return null
    }

    /** `§b1,234x Name`, the bare name when the amount is unknown, or `§cNo Bait`. */
    @JvmStatic
    fun displayText(name: String?, amount: Int?): String {
        if (name == null) return NO_BAIT_TEXT
        return amountPrefix(amount) + name
    }

    /** `§b1,234x ` or nothing when the amount is unknown. */
    @JvmStatic
    fun amountPrefix(amount: Int?): String =
        if (amount == null) "" else "§b${String.format(Locale.ROOT, "%,d", amount)}x "

    const val NO_BAIT_TEXT = "§cNo Bait"

    enum class Kind { CHANGED, NO_BAIT }

    class Warning(val kind: Kind, val title: String, val chat: String) {
        fun kind(): Kind = kind
        fun title(): String = title
        fun chat(): String = chat
    }

    /**
     * The change / no-bait state machine. Only known bait readings update state; unknown slots (such as the SkyBlock
     * Menu, where no `Bait Remaining` line is present) are ignored instead of treated as zero bait.
     */
    class Warnings {
        private var lastBait: String? = null
        private var outOfBait = false

        fun reset() {
            lastBait = null
            outOfBait = false
        }

        /**
         * One bait update: the held-rod flag, the current bait identity, and its known remaining count (`null` when
         * the slot has no `Bait Remaining` line).
         */
        fun onUpdate(holdingRod: Boolean, bait: String?, amount: Int?): Warning? {
            if (!holdingRod) {
                lastBait = null
                outOfBait = false
                return null
            }
            if (amount == null) {
                return null
            }
            val before = lastBait
            if (amount <= 0) {
                outOfBait = true
                lastBait = null
                if (before == null) return null
                return Warning(
                    Kind.CHANGED,
                    "§eBait changed!",
                    "Fishing Bait changed: $before §e-> None",
                )
            }
            if (bait == null) {
                return null
            }
            outOfBait = false
            lastBait = bait
            if (before == null || before == bait) return null
            return Warning(
                Kind.CHANGED,
                "§eBait changed!",
                "Fishing Bait changed: $before §e-> $bait",
            )
        }

        /** A bobber was cast; warns only when bait is known to have reached zero. */
        fun onCast(): Warning? =
            if (!outOfBait) null
            else Warning(Kind.NO_BAIT, "§cNo bait is used!", "You're not using any fishing baits!")
    }
}
