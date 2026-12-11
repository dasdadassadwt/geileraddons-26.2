package geiler.addons.client.profit

import geiler.addons.client.farming.PestKind
import java.util.Locale

/**
 * Per-activity chat and item rules without Minecraft types. All lines are plain text. Formats and drop handling follow
 * SkyHanni's trackers (LGPL-2.1, behavior and line formats only, rewritten here).
 */
object ActivityRules {
    // --- Foraging ---
    @JvmField val TREE_GIFT_HEADER = Regex("""^\s*TREE GIFT\s*$""")
    private val CONTRIBUTION = Regex("""You helped cut ([\d.]+)% of the (.+?) Tree\.""")
    @JvmField val REWARDS_GAINED = Regex("""\+[\d,]+ rewards gained!""")
    private val BONUS_ROW = Regex("""\([\d.]+%\)\s*$""")
    private val LOG_ID = Regex("""^(ENCHANTED_)?([A-Z]+)_LOG$""")
    private val FORAGING_TREES = setOf("FIG", "MANGROVE", "HELIX")

    /** Hover or bonus names that are numbers rather than items. */
    @JvmField val GIFT_CURRENCIES = setOf("Forest Whispers", "Desert Whispers", "HOTF Experience", "Foraging Experience")

    class Gift(val tree: String, val share: Double, val rewards: List<ProfitText.Reward>)

    /** A closed tree gift block: its tree, your share, and the rewards from the hover text and the bonus rows. */
    @JvmStatic
    fun gift(rows: List<String>, hover: String): Gift? {
        val contribution = rows.firstNotNullOfOrNull { CONTRIBUTION.find(it) } ?: return null
        val rewards = ArrayList<ProfitText.Reward>()
        for (line in hover.lineSequence()) {
            // Hover rows are `Name x4`; titles and blank rows have no count or chance.
            val trimmed = line.trim()
            if (Regex("""(x[\d,\-]+|%\))$""").containsMatchIn(trimmed)) ProfitText.reward(trimmed)?.let(rewards::add)
        }
        val bonus = rows.indexOfFirst { it.trim() == "BONUS GIFT" }
        if (bonus >= 0) for (row in rows.drop(bonus + 1)) if (BONUS_ROW.containsMatchIn(row)) ProfitText.reward(row)?.let(rewards::add)
        return Gift(contribution.groupValues[2].trim(), (contribution.groupValues[1].toDoubleOrNull() ?: 0.0) / 100.0, rewards)
    }

    /** The tree of a log item id (`ENCHANTED_FIG_LOG` is `Fig`), or null. */
    /** How long after a tree gift sack logs still count as foraging. */
    const val GIFT_WINDOW_MS = 90_000L

    /** Whether logs gained at [nowMs] belong to foraging: a tree gift ([lastGiftMs], 0 = none) came in recently. */
    @JvmStatic
    fun inGiftWindow(nowMs: Long, lastGiftMs: Long): Boolean =
        lastGiftMs > 0L && nowMs - lastGiftMs in 0L..GIFT_WINDOW_MS

    @JvmStatic
    fun logTree(id: String): String? = LOG_ID.matchEntire(id)?.groupValues?.get(2)?.takeIf { it in FORAGING_TREES }
        ?.let { it.substring(0, 1) + it.substring(1).lowercase(Locale.ROOT) }

    /** Kills behind one mob-kill coin gain, [single] being the smallest seen: kills in one purse reading arrive summed. */
    @JvmStatic
    fun killsInGain(amount: Long, single: Long): Long = maxOf(1L, Math.round(amount.toDouble() / single))

    // --- Farming and pests ---
    /** A pest rare drop ends in its Overbloom bonus or the Cocoaleech tag; other `RARE DROP!` lines do not. */
    private val PEST_RARE_DROP = Regex("""^(?:RARE|PET) DROP! (.+?)(?: x([\d,]+))? \((?:\+[\d.,]+ ?[^\p{L}\p{N}\s)]?|Cocoaleech)\)$""")
    private val SPRAY = Regex("""sprayed .*? with (?:(\d+)x )?(Compost|Plant Matter|Dung|Honey Jar|Tasty Cheese|Jelly|Moondew)\b""")

    @JvmStatic
    fun pestRareDrop(line: String): ProfitText.Reward? = PEST_RARE_DROP.matchEntire(line.trim())?.let {
        ProfitText.Reward(it.groupValues[1].trim(), it.groupValues[2].replace(",", "").toLongOrNull() ?: 1L)
    }

    /** Whether a death line is a new kill: some pests send one line per item, and Overclockers look like loot. */
    @JvmStatic
    fun countsKill(pest: PestKind, itemId: String): Boolean = when (pest) {
        PestKind.FIELD_MOUSE -> itemId == "DUNG"
        PestKind.LUNAR_MOTH -> itemId == "ENCHANTED_SUNFLOWER"
        else -> itemId != "OVERCLOCKER_3000"
    }

    /** Items a pest can drop with a rare drop line. */
    private val PEST_ITEMS = setOf(
        "ENCHANTED_NETHER_STALK", "PESTERMINATOR;1", "VINYL_BEETLE", "MUTANT_NETHER_STALK", "ENCHANTED_CARROT",
        "ENCHANTED_GOLDEN_CARROT", "VINYL_CRICKET_CHOIR", "CHIRPING_STEREO", "ENCHANTED_MELON",
        "VINYL_EARTHWORM_ENSEMBLE", "ENCHANTED_MELON_BLOCK", "BOOKWORM_BOOK", "SQUEAKY_TOY", "SQUEAKY_MOUSEMAT",
        "ENCHANTED_WHEAT", "BEADY_EYES", "VINYL_PRETTY_FLY", "ENCHANTED_HAY_BALE", "TIGHTLY_TIED_HAY_BALE",
        "ENCHANTED_HAY_BLOCK", "ENCHANTED_POTATO", "VINYL_CICADA_SYMPHONY", "ENCHANTED_BAKED_POTATO", "LOCUST_LARVA",
        "SUNDER;6", "ENCHANTED_CACTUS_GREEN", "VINYL_DYNAMITES", "ENCHANTED_CACTUS", "ATMOSPHERIC_FILTER",
        "ENCHANTED_SUGAR", "VINYL_BUZZIN_BEATS", "ENCHANTED_SUGAR_CANE", "CLIPPED_WINGS", "ENCHANTED_COCOA",
        "VINYL_WINGS_OF_HARMONY", "ENCHANTED_COOKIE", "WRIGGLING_LARVA", "ENCHANTED_PUMPKIN",
        "VINYL_RODENT_REVOLUTION", "POLISHED_PUMPKIN", "RAT;4", "ENCHANTED_RED_MUSHROOM", "ENCHANTED_BROWN_MUSHROOM",
        "VINYL_SLOW_AND_GROOVY", "ENCHANTED_HUGE_MUSHROOM_1", "ENCHANTED_HUGE_MUSHROOM_2", "SLUG;3", "SLUG;4",
        "ENCHANTED_SUNFLOWER", "COMPACTED_SUNFLOWER", "VERMIN_VAPORIZER_GARDEN_CHIP", "VINYL_IMAGINE_DRAGONFLIES",
        "ENCHANTED_WILD_ROSE", "COMPACTED_WILD_ROSE", "MANTID_CLAW", "VINYL_PRAY_FOR_ME", "ENCHANTED_MOONFLOWER",
        "COMPACTED_MOONFLOWER", "FIRE_IN_A_BOTTLE", "VINYL_FIREFLY", "ULTIMATE_SUNSET;1", "COMPOST", "HONEY_JAR",
        "DUNG", "PLANT_MATTER", "CHEESE_FUEL", "JELLY", "DYE_DUNG",
    )

    private val PEST_SHARDS = listOf(
        "CROP_BUG", "PEST_FORTUNE", "INFILTRATION", "PEST_LUCK", "FORTUNATE_FARMER", "CROP_SPEED", "LUNAR_POWER",
        "FILTER_UPGRADE", "ENCHANTED_FARMER", "PEST_COOLDOWN", "SPRAYONATOR_SERENDIPITY", "BONUS_PEST_CHANCE",
        "INSECT_POWER", "SOLAR_POWER", "GARDEN_WISDOM",
    ).mapTo(HashSet()) { "ATTRIBUTE_SHARD_$it;1" }

    /** Pest books that reach the inventory without a chat line. */
    @JvmField val PEST_BOOKS = setOf("PESTERMINATOR;1", "ULTIMATE_SUNSET;1")

    /** Rare crops a pest can drop; with a Vacuum or Lasso in hand their line is a pest drop. */
    @JvmField val PEST_RARE_CROPS = setOf(
        "CORNUCOPIA", "CARROT_ZEST", "DEEPFRIES", "AGGOURDIAN", "CANE_KNOT", "MELON_JUICE", "CACTUS_FLOWER",
        "DESIGNER_COFFEE_BEANS", "FEASTFUNGUS", "BOTROOT", "SALTED_SUNFLOWER_SEEDS", "CRYSTALIZED_MOONLIGHT",
        "FLORAL_GELATIN",
    )

    @JvmStatic
    fun isPestItem(id: String): Boolean = id in PEST_ITEMS

    @JvmStatic
    fun isPestShard(id: String): Boolean = id in PEST_SHARDS

    /** The spray item used and how many, or null. */
    @JvmStatic
    fun spray(line: String): Pair<String, Long>? = SPRAY.find(line)?.let {
        val name = it.groupValues[2]
        val id = if (name == "Tasty Cheese") "CHEESE_FUEL" else name.uppercase(Locale.ROOT).replace(' ', '_')
        id to (it.groupValues[1].toLongOrNull() ?: 1L)
    }

    private val CROPS = listOf(
        "Wheat" to Regex("""^(WHEAT|SEEDS|ENCHANTED_(WHEAT|HAY_BALE|HAY_BLOCK|SEEDS|BREAD)|BOX_OF_SEEDS|TIGHTLY_TIED_HAY_BALE|HAY_BLOCK|CROPIE)$"""),
        "Carrot" to Regex("""^(CARROT_ITEM|ENCHANTED_(CARROT|GOLDEN_CARROT|CARROT_STICK)|CARROT_ZEST)$"""),
        "Potato" to Regex("""^(POTATO_ITEM|POISONOUS_POTATO|ENCHANTED_(POTATO|BAKED_POTATO|POISONOUS_POTATO)|HOT_POTATO_BOOK|DEEPFRIES)$"""),
        "Pumpkin" to Regex("""^(PUMPKIN|ENCHANTED_PUMPKIN|POLISHED_PUMPKIN|SQUASH|AGGOURDIAN)$"""),
        "Melon" to Regex("""^(MELON|ENCHANTED_MELON(_BLOCK)?|MELON_JUICE)$"""),
        "Mushroom" to Regex("""^((RED|BROWN)_MUSHROOM|ENCHANTED_(HUGE_)?(RED|BROWN)_MUSHROOM(_BLOCK)?|ENCHANTED_HUGE_MUSHROOM_[12]|FERMENTO|FEASTFUNGUS)$"""),
        "Cocoa Beans" to Regex("""^(INK_SACK-3|ENCHANTED_COCOA|ENCHANTED_COOKIE|DESIGNER_COFFEE_BEANS)$"""),
        "Cactus" to Regex("""^(CACTUS|ENCHANTED_CACTUS(_GREEN)?|CACTUS_FLOWER)$"""),
        "Sugar Cane" to Regex("""^(SUGAR_CANE|ENCHANTED_SUGAR(_CANE)?|CANE_KNOT)$"""),
        "Nether Wart" to Regex("""^(NETHER_STALK|ENCHANTED_NETHER_STALK|MUTANT_NETHER_STALK|WARTY)$"""),
        "Sunflower" to Regex("""^(DOUBLE_PLANT|ENCHANTED_SUNFLOWER|COMPACTED_SUNFLOWER|SALTED_SUNFLOWER_SEEDS|HELIANTHUS)$"""),
        "Moonflower" to Regex("""^(MOONFLOWER|ENCHANTED_MOONFLOWER|COMPACTED_MOONFLOWER|CRYSTALIZED_MOONLIGHT)$"""),
        "Wild Rose" to Regex("""^(WILD_ROSE|ENCHANTED_WILD_ROSE|COMPACTED_WILD_ROSE|FLORAL_GELATIN)$"""),
    )

    private val FARMING_EXTRAS = setOf(
        "SEASONING", "CORNUCOPIA", "BOTROOT", "RAREFINDER_CHIP", "BURROWING_SPORES", "COMPOST", "PLANT_MATTER", "DUNG",
        "HONEY_JAR", "CHEESE_FUEL", "JELLY",
    )

    /** The crop a Garden item belongs to; `Farming` for shared rare drops and spray items; null for anything else. */
    @JvmStatic
    fun crop(id: String): String? {
        val normalized = id.replace(':', '-')
        return CROPS.firstOrNull { it.second.matches(normalized) }?.first ?: if (normalized in FARMING_EXTRAS) "Farming" else null
    }

    // --- Mining ---
    @JvmField val CORPSE_HEADER = Regex("""^\s*(\w+) CORPSE LOOT!""")
    @JvmField val EXCAVATION_HEADER = Regex("""^\s*EXCAVATION COMPLETE\s*$""")
    @JvmField val NUCLEUS_HEADER = Regex("""^\s*CRYSTAL NUCLEUS LOOT BUNDLE""")
    @JvmField val CHEST_PICKED = Regex("""^\s*CHEST LOCKPICKED\s*$""")
    const val RESOURCEFUL = "LUCKY! Your Resourceful perk saved your key from being consumed!"
    @JvmField val ROBOT_PARTS = listOf(
        "CONTROL_SWITCH", "ELECTRON_TRANSMITTER", "FTX_3070", "ROBOTRON_REFLECTOR", "SUPERLITE_MOTOR", "SYNTHETIC_HEART",
    )
    const val HARD_STONE_COMPACTED = "COMPACT! You found an Enchanted Hard Stone!"
    private val BAL = Regex("""^(?:\[[^]]*] )*(\w{1,16})(?: \W)? has obtained \[Lvl 1] Bal!$""")

    /** Whether a pet announcement says [me] got the Bal pet. */
    @JvmStatic
    fun ownBal(line: String, me: String): Boolean = BAL.matchEntire(line.trim())?.groupValues?.get(1).equals(me, ignoreCase = true)

    @JvmStatic
    fun corpseKey(type: String): String? = when (type.uppercase(Locale.ROOT)) {
        "TUNGSTEN" -> "TUNGSTEN_KEY"
        "UMBER" -> "UMBER_KEY"
        "VANGUARD" -> "SKELETON_KEY"
        else -> null
    }

    /** Whether a sack named in a summary row holds mining drops. */
    @JvmStatic
    fun isMiningSack(sack: String): Boolean = listOf("Mining", "Gemstone", "Dwarven").any { sack.contains(it, ignoreCase = true) }

    // --- Combat events ---
    @JvmField val BURROW_DUG = Regex("""^(?:You dug out a Griffin Burrow!|You finished the Griffin burrow chain!)""")
    @JvmField val FISHED_COINS = Regex("""CATCH! You (?:caught|found) ([\d,]+) Coins""")
    const val EXCAVATION_FAILED = "You didn't find anything. Maybe next time!"
    @JvmField val DUG_COINS = Regex("""^Wow! You dug out ([\d,.]+) coins!""")
    @JvmField val GHOST_DROP = Regex("""^RARE DROP! (.+?) \(\+([\d,]+)%? ?\S? ?Magic Find\)""")
    @JvmField val KILL_COMBO_END = Regex("""^Your Kill Combo has expired! You reached a ([\d,.]+) Kill Combo!""")
    const val BAG_OF_CASH = "The ghost's death materialized 1,000,000 coins from the mists!"
    @JvmField val GHOST_BESTIARY = Regex("""^\s*Ghost (?:\d+|[XVI]+): ([\d,.]+)/""")
    @JvmField val DRAGON_DOWN = Regex("""^\s*(\w+) DRAGON DOWN!\s*$""")
    @JvmField val EYE_PLACED = Regex("""You placed a Summoning Eye!""")
    @JvmField val EYE_RECOVERED = Regex("""You recovered a Summoning Eye!""")

    // --- Dragons ---
    @JvmField val DRAGON_SPAWN = Regex("""^☬ The (\w+) Dragon has spawned!$""")
    const val EGG_SPAWNED = "☬ The Dragon Egg has spawned!"
    @JvmField val LEADER = Regex("""^\s*1st Damager - .* - ([\d,.]+)\s*$""")
    @JvmField val YOUR_DAMAGE = Regex("""^\s*Your Damage: ([\d,.]+) (?:\(NEW RECORD!\) )?\(Position #(\d+)\)\s*$""")
    private val STACK_NAME = Regex("""^(.*?)(?: x(\d+))?$""")
    private val DRAGONS = setOf("PROTECTOR", "OLD", "UNSTABLE", "YOUNG", "STRONG", "WISE", "SUPERIOR")

    /** A dropped item's name tag, `Ender Pearl x3`. */
    @JvmStatic
    fun stackName(plain: String): Pair<String, Long> {
        val match = STACK_NAME.matchEntire(plain.trim()) ?: return plain.trim() to 1L
        return match.groupValues[1] to (match.groupValues[2].toLongOrNull() ?: 1L)
    }

    /** Your loot weight: placement points (10 without damage) plus 100 per eye and per share of the top damage. */
    @JvmStatic
    fun dragonWeight(place: Int, eyes: Int, topDamage: Double, damage: Double): Double {
        val points = if (damage == 0.0) 10 else when (place) {
            1 -> 200
            2 -> 175
            3 -> 150
            4 -> 125
            5 -> 110
            6, 7, 8 -> 100
            9, 10 -> 90
            11, 12 -> 80
            else -> 70
        }
        return points + 100 * (eyes + damage / (if (topDamage == 0.0) 1.0 else topDamage))
    }

    /** The fragments and pearls [weight] (what the main drop left) and your [place] give; [type] null: unknown dragon. */
    @JvmStatic
    fun dragonShare(weight: Double, place: Int, type: String?): Map<String, Long> {
        var left = maxOf(0.0, weight)
        fun take(cost: Int): Long {
            val n = (left / cost).toLong()
            left -= n * cost
            return n
        }
        val out = LinkedHashMap<String, Long>()
        val fragments = take(22)
        if (type != null && type in DRAGONS) out["${type}_FRAGMENT"] = fragments
        out["ENCHANTED_ENDER_PEARL"] = take(15) + when (place) {
            1 -> 7
            2 -> 6
            3 -> 5
            4 -> 4
            5 -> 3
            in 6..12 -> 2
            in 13..18 -> 1
            else -> 0
        }
        out["ENDER_PEARL"] = take(5) + when (place) {
            1 -> 30
            2 -> 25
            3 -> 22
            4 -> 20
            5 -> 18
            in 6..12 -> 15
            in 13..18 -> 12
            in 19..25 -> 10
            else -> 5
        }
        return out
    }

    // --- Experiments ---
    @JvmField val EXPERIMENT_TITLE = Regex("""^(Superpairs|Chronomatron|Ultrasequencer) \(.+\)$""")
    @JvmField val EXPERIMENT_OVER = Regex("""^(?:Experiment [Oo]ver|Superpairs Rewards)$""")
    private val STAKES = Regex("""^Stakes: (.+)$""")
    private val MENU_REWARD = Regex("""^\s*\+\s*(?:\[Lvl \d+] )?(.*?)(?:\s\((?:Stakes|Pairs)\))?\s*$""")
    private val EXP_BOTTLE = Regex("""^(?:(?:COLOSSAL|TITANIC|GRAND)_)?EXP_BOTTLE$""")
    private val ENCHANTING_EXP = Regex("""^([\d,.]+)([kMB]?) Enchanting Exp""")
    @JvmField val EXPERIMENT_RENEW = Regex("""You bought a bonus charge for the Experimentation Table! \((\d)/3\)""")
    @JvmField val RENEW_BITS = mapOf("1" to 150.0, "2" to 300.0, "3" to 500.0)

    /** [line]: the lore row, for the color the plain [name] lost. */
    class MenuReward(val name: String, val line: Int)

    class ExperimentOver(val stakes: String, val rewards: List<MenuReward>)

    /** The rewards listed on the result item of a finished experiment (plain lore), or null on any other item. */
    @JvmStatic
    fun experimentOver(lore: List<String>): ExperimentOver? {
        val stakes = lore.firstNotNullOfOrNull { STAKES.find(it.trim())?.groupValues?.get(1) } ?: return null
        val begin = lore.indexOfFirst { it.trim() == "Rewards:" }
        val end = lore.indexOfFirst { it.trim() == "Click to claim rewards!" }
        if (begin < 0 || end <= begin) return null
        val rewards = (begin + 1 until end).mapNotNull { at ->
            val name = MENU_REWARD.matchEntire(lore[at])?.groupValues?.get(1)?.trim()
            if (name.isNullOrEmpty() || name.endsWith("Superpairs clicks")) null else MenuReward(name, at)
        }
        return ExperimentOver(stakes.trim(), rewards)
    }

    @JvmStatic
    fun isExpBottle(id: String): Boolean = EXP_BOTTLE.matches(id)

    @JvmStatic
    fun enchantingExp(reward: String): Long? {
        val match = ENCHANTING_EXP.find(reward) ?: return null
        val number = match.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        val scale = when (match.groupValues[2]) { "k" -> 1e3; "M" -> 1e6; "B" -> 1e9; else -> 1.0 }
        return Math.round(number * scale)
    }
}
