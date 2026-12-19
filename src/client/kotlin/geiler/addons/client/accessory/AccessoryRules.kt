package geiler.addons.client.accessory

import geiler.addons.client.tree.ChatText
import java.util.Locale

/**
 * Pure Hypixel SkyBlock accessory mechanics (post-0.27.3 Accessory Bag revamp):
 * - Special and Very Special accessories grant 0 Accessory Power.
 * - Hegemony Artifact grants 2x Accessory Power.
 * - Enrichments apply to Legendary/Mythic accessories (excluding known non-enrichable items) for +1 Tuning Point.
 * - Recombobulators raise rarity by +1 tier once (up to Mythic).
 */
object AccessoryRules {
    enum class Rarity(val display: String, val baseMp: Int) {
        COMMON("Common", 3),
        UNCOMMON("Uncommon", 5),
        RARE("Rare", 8),
        EPIC("Epic", 12),
        LEGENDARY("Legendary", 16),
        MYTHIC("Mythic", 22),
        SPECIAL("Special", 0),
        VERY_SPECIAL("Very Special", 0);

        fun nextRecomb(): Rarity? = when (this) {
            COMMON -> UNCOMMON
            UNCOMMON -> RARE
            RARE -> EPIC
            EPIC -> LEGENDARY
            LEGENDARY -> MYTHIC
            SPECIAL -> VERY_SPECIAL
            MYTHIC, VERY_SPECIAL -> null
        }

        companion object {
            @JvmStatic
            fun parse(raw: String?): Rarity? {
                if (raw.isNullOrBlank()) return null
                val norm = raw.trim().uppercase(Locale.ROOT).replace(' ', '_')
                return entries.firstOrNull { it.name == norm }
            }
        }
    }

    const val RECOMBOBULATOR_ID = "RECOMBOBULATOR_3000"
    const val ENRICHMENT_ID = "ACCESSORY_ENRICHMENT"
    const val HEGEMONY_ID = "HEGEMONY_ARTIFACT"

    /** Accessories that cannot be enriched even at Legendary or Mythic rarity. */
    val NON_ENRICHABLE_IDS: Set<String> = setOf(
        "PANDORAS_BOX",
        "ODGERS_DIAMOND_TOOTH",
        "ABICASE",
        "RIFT_PRISM",
        "NEW_YEAR_CAKE_BAG",
        "SPOOKY_BAG",
        "TRICK_OR_TREAT_BAG",
        "CARNIVAL_MASK_BAG",
    )

    /** Accessories that cannot be recombobulated. */
    val NON_RECOMBABLE_IDS: Set<String> = setOf(
        "PANDORAS_BOX",
        "RUNEBOOK",
        "BOOK_OF_PROGRESSION",
        "BEASTSLAYERS_CODEX",
        "VOTERS_BADGE",
        "VOTER_BADGE",
        "VOTERS_BADGE_VIP",
        "VOTERS_BADGE_ELITE",
        "VOTERS_BADGE_SUPREME",
        "SUPREME_VOTERS_BADGE",
        "SUPREME_VOTER_BADGE",
        "EXALTED_VOTERS_BADGE",
        "EXALTED_VOTER_BADGE",
    )

    /** The 3x3 crafting grid and result slot in SkyBlock's `/recipe` menu. */
    val RECIPE_CLICKABLE_SLOTS: Set<Int> = setOf(10, 11, 12, 19, 20, 21, 28, 29, 30, 25)

    @JvmStatic
    fun mpFor(id: String, rarity: Rarity): Int {
        val base = rarity.baseMp
        if (base <= 0) return 0
        return if (id.uppercase(Locale.ROOT) == HEGEMONY_ID) base * 2 else base
    }

    @JvmStatic
    fun recombMpGain(id: String, current: Rarity): Int {
        val next = current.nextRecomb() ?: return 0
        return (mpFor(id, next) - mpFor(id, current)).coerceAtLeast(0)
    }

    @JvmStatic
    fun canRecomb(id: String, rarity: Rarity, recombobulated: Boolean, name: String = ""): Boolean {
        if (recombobulated) return false
        val upper = id.uppercase(Locale.ROOT)
        if (upper in NON_RECOMBABLE_IDS) return false
        if (upper.contains("VOTER") && upper.contains("BADGE")) return false
        if (upper == "RUNEBOOK" || name.equals("Runebook", ignoreCase = true)) return false
        if (name.contains("Voter's Badge", ignoreCase = true) || name.contains("Voters Badge", ignoreCase = true)) return false
        return recombMpGain(upper, rarity) > 0
    }

    @JvmStatic
    fun canEnrich(id: String, rarity: Rarity, enriched: Boolean): Boolean {
        if (enriched) return false
        if (rarity != Rarity.LEGENDARY && rarity != Rarity.MYTHIC) return false
        return id.uppercase(Locale.ROOT) !in NON_ENRICHABLE_IDS
    }

    @JvmStatic
    fun isRecipeMenu(slot23Name: String, slot23Lore: List<String>, slot32Name: String): Boolean {
        if (slot32Name.trim().equals("Supercraft", ignoreCase = true)) return true
        return slot23Name.trim().equals("Crafting Table", ignoreCase = true) &&
            slot23Lore.any { it.contains("Craft this recipe", ignoreCase = true) }
    }

    /** Command to run when right-clicking an ingredient or output inside `/recipe`. */
    @JvmStatic
    fun recipeRightClickCommand(cleanName: String, isBazaar: Boolean): String? {
        val query = cleanQuery(cleanName)
        if (query.isEmpty()) return null
        return if (isBazaar) "/bz $query" else "/ahs $query"
    }

    /** Command to run when clicking a row in the Accessory Helper HUD. */
    @JvmStatic
    fun hudClickCommand(cleanName: String, isBazaar: Boolean, rightClick: Boolean): String? {
        val query = cleanQuery(cleanName)
        if (query.isEmpty()) return null
        if (rightClick) return "/recipe $query"
        return if (isBazaar) "/bz $query" else "/ahs $query"
    }

    private val PRIVATE_USE = Regex("[\\uE000-\\uF8FF]")
    private val MULTI_SPACE = Regex("\\s+")

    @JvmStatic
    fun cleanQuery(raw: String): String =
        ChatText.stripSection(raw)
            .replace(PRIVATE_USE, "")
            .replace(MULTI_SPACE, " ")
            .trim()
}
