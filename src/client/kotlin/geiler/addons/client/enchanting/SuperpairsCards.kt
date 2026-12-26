package geiler.addons.client.enchanting

import geiler.addons.client.utility.RomanNumerals
import java.util.Locale

/** Superpairs card captions: which enchant a book is, its short tile name, and which cards sell. Free of Minecraft types. */
object SuperpairsCards {
    class Enchant(val name: String, val level: Int, val line: String)

    private val SHORT: Map<String, String> = mapOf(
        "Absorb" to "Abs", "Angler" to "Ang", "Aqua Affinity" to "AA", "Bane of Arthropods" to "BoA",
        "Big Brain" to "BB", "Blast Protection" to "BP", "Blessing" to "Bls", "Bug Blender" to "Bug", "Butcher" to "Btch",
        "Caster" to "Cast", "Cayenne" to "Cay", "Champion" to "Chmp", "Chance" to "Chnc", "Charm" to "Chrm",
        "Cleave" to "Clv", "Compact" to "Comp", "Corruption" to "Corr", "Counter-Strike" to "CS",
        "Critical" to "Crit", "Cubism" to "Cube", "Cultivating" to "Cult", "Dedication" to "Ded", "Delicate" to "Del",
        "Depth Strider" to "DS", "Divine Gift" to "DG", "Dragon Tracer" to "DT", "Drain" to "Drn",
        "Efficiency" to "Eff", "Ender Slayer" to "ES", "Execute" to "Exe", "Experience" to "Exp",
        "Expertise" to "Expt", "Feast" to "Fea", "Feather Falling" to "FF", "Fire Aspect" to "FA",
        "Fire Protection" to "FP", "First Strike" to "FS", "Flame" to "Flm", "Forest Pledge" to "FoPl",
        "Fortune" to "Fort", "Frail" to "Frl", "Frost Walker" to "FW", "Giant Killer" to "GK", "Gravity" to "Grav",
        "Great Spook" to "GS", "Green Thumb" to "GT", "Growth" to "G", "Hardened Vitality" to "HV",
        "Harvesting" to "Harv", "Hecatomb" to "Heca", "Ice Cold" to "IC", "Impaling" to "Imp",
        "Infinite Quiver" to "IQ", "Karma" to "Kar", "Knockback" to "KB", "Lapidary" to "Lap", "Lethality" to "Leth",
        "Life Steal" to "LS", "Looting" to "Loot", "Luck of the Sea" to "LotS", "Lure" to "Lure", "Magnet" to "Mag",
        "Mana Steal" to "MS", "Overload" to "Over", "Paleontologist" to "Pale", "Pesterminator" to "Pest",
        "Petalfall" to "Petl", "Piercing" to "Pier", "Piscary" to "Pisc", "Power" to "Pow", "Prismatic" to "Pris",
        "Projectile Protection" to "PP", "Prosecute" to "Pros", "Prosperity" to "Prsp", "Protection" to "P",
        "Punch" to "Pun", "Pyroclasm" to "Pyro", "Quantum" to "Quan", "Quick Bite" to "QB", "Rainbow" to "Rain",
        "Reflection" to "Refl", "Rejuvenate" to "Rej", "Replenish" to "Repl", "Respiration" to "Resp",
        "Respite" to "Rspt", "Scavenger" to "Scav", "Scuba" to "Scub", "Sharpness" to "Shrp", "Silk Touch" to "Silk",
        "Small Brain" to "SB", "Smarty Pants" to "SP", "Smite" to "Smi", "Smoldering" to "Smol", "Snipe" to "Snp",
        "Spiked Hook" to "SH", "Stealth" to "Stl", "Strong Vitality" to "SV", "Sugar Rush" to "SR",
        "Sunder" to "Sndr", "Tabasco" to "Tab", "Thorns" to "Thrn", "Thunderbolt" to "TB", "Thunderlord" to "TL",
        "Tidal" to "Tid", "Titan Killer" to "TK", "Toxophilite" to "Tox", "Transylvanian" to "Tran",
        "Triple-Strike" to "TS", "True Protection" to "TP", "Vampiric Vitality" to "VV", "Vampirism" to "Vamp",
        "Venomous" to "Ven", "Vicious" to "Vic", "Vivacious Vitality" to "Viva", "Woodsplitter" to "Wood",
        "Turbo-Cacti" to "Cact", "Turbo-Cane" to "Cane", "Turbo-Carrot" to "Carr", "Turbo-Cocoa" to "Coco",
        "Turbo-Melon" to "Mel", "Turbo-Moonflower" to "Moon", "Turbo-Mushrooms" to "Mush", "Turbo-Potato" to "Pota",
        "Turbo-Pumpkin" to "Pump", "Turbo-Rose" to "Rose", "Turbo-Sunflower" to "Sunf", "Turbo-Warts" to "Wart",
        "Turbo-Wheat" to "Whea", "Bank" to "Bank", "Bobbin' Time" to "BT", "Chimera" to "Chim", "Combo" to "Cmbo",
        "Crop Fever" to "CF", "Duplex" to "Dup", "Fatal Tempo" to "FT", "First Impression" to "FI", "Flash" to "Flsh",
        "Flowstate" to "Flow", "Habanero Tactics" to "HT", "Inferno" to "Inf", "Last Stand" to "Last",
        "Legion" to "Leg", "Missile" to "Miss", "No Pain No Gain" to "NPNG", "One For All" to "OFA",
        "Refrigerate" to "Refr", "Rend" to "Rend", "Soul Eater" to "SE", "Sunset" to "Suns", "Swarm" to "Swrm",
        "The One" to "One", "Ultimate Jerry" to "UJ", "Ultimate Wise" to "UW", "Wisdom" to "Wis",
    ).mapKeys { it.key.lowercase(Locale.ROOT) }

    // "Fire Protection VII", "Protection 6": capitalised words (and "of"/"the") then a level; ordinary lore never ends like that.
    private val ENCHANT_LINE = Regex("""^([A-Z][A-Za-z'\-]*(?: (?:[A-Z][A-Za-z'\-]*|of|the))*) (\d{1,2}|[IVXLC]{1,6})$""")

    /** Lower-case enchant name to short tile name. */
    @JvmStatic
    fun shortNames(): Map<String, String> = SHORT

    private fun parse(plain: String): Enchant? {
        val match = ENCHANT_LINE.matchEntire(plain.trim()) ?: return null
        val level = match.groupValues[2].let { it.toIntOrNull() ?: RomanNumerals.parse(it) } ?: return null
        return Enchant(match.groupValues[1], level, plain.trim())
    }

    /** The enchant a book card carries: its hover name when that is an enchant, else the first such lore line of "Enchanted Book". */
    @JvmStatic
    fun enchant(hoverName: String, lore: List<String>): Enchant? {
        val name = hoverName.trim()
        if (name.equals("Enchanted Book", ignoreCase = true)) return lore.firstNotNullOfOrNull { parse(it) }
        return parse(name)?.takeIf { it.name.lowercase(Locale.ROOT) in SHORT }
    }

    /** Short name plus the arabic level; trims the name's letters, never the level, until [fits]. */
    @JvmStatic
    fun label(name: String, level: Int, fits: (String) -> Boolean): String {
        var short = SHORT[name.lowercase(Locale.ROOT)] ?: name
        while (short.length > 1 && !fits(short + level)) short = short.dropLast(1).trimEnd()
        return short + level
    }

    /** Cards that sell for coins: not Enchanting Exp, Instant Find or the click bonuses. */
    @JvmStatic
    fun sellable(hoverName: String): Boolean {
        val name = hoverName.trim()
        return name.isNotEmpty() && !SuperpairsLabels.isExpAmount(name) && !SuperpairsCardLook.isPowerUp(name)
    }
}
