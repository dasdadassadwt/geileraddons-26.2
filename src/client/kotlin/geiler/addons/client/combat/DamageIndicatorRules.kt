package geiler.addons.client.combat

import geiler.addons.client.tree.ChatText
import java.util.Locale

/**
 * Damage Indicator rules, after SkyHanni's `features/combat/damageindicator` (LGPL-2.1, behavior only): the boss list,
 * the boss categories of "Select Boss", which mob is which boss, the health and phase texts and the damage-over-time
 * counter. Pure functions so they can be checked offline; the module feeds live entities in.
 */
object DamageIndicatorRules {
    /** "Select Boss" entries; [default] is SkyHanni's default selection. */
    enum class Category(val title: String, val default: Boolean) {
        NETHER_MINI_BOSSES("Nether Mini Bosses", true),
        VANQUISHER("Vanquisher", true),
        ENDERSTONE_PROTECTOR("Endstone Protector", false),
        ENDER_DRAGON("Ender Dragon", false),
        REVENANT_HORROR("Revenant Horror", true),
        TARANTULA_BROODFATHER("Tarantula Broodfather", true),
        SVEN_PACKMASTER("Sven Packmaster", true),
        VOIDGLOOM_SERAPH("Voidgloom Seraph", true),
        INFERNO_DEMONLORD("Inferno Demonlord", true),
        HEADLESS_HORSEMAN("Headless Horseman (bugged)", false),
        DUNGEON_FLOOR_1("Dungeon Floor 1", false),
        DUNGEON_FLOOR_2("Dungeon Floor 2", false),
        DUNGEON_FLOOR_3("Dungeon Floor 3", false),
        DUNGEON_FLOOR_4("Dungeon Floor 4", false),
        DUNGEON_FLOOR_5("Dungeon Floor 5", false),
        DUNGEON_FLOOR_6("Dungeon Floor 6", false),
        DUNGEON_FLOOR_7("Dungeon Floor 7", false),
        DIANA_MOBS("Diana Mobs", true),
        SEA_CREATURES("Sea Creatures", true),
        DUMMY("Dummy", false),
        ARACHNE("Arachne", true),
        THE_RIFT_BOSSES("The Rift Bosses", true),
        RIFTSTALKER_BLOODFIEND("Riftstalker Bloodfiend", true),
        REINDRAKE("Reindrake", true),
        GARDEN_PESTS("Garden Pests", true),
        BROODMOTHER("Broodmother", true),
    }

    enum class BossType(val fullName: String, val category: Category, val shortName: String = fullName, val isSlayer: Boolean = false) {
        NETHER_BLADESOUL("§8Bladesoul", Category.NETHER_MINI_BOSSES),
        NETHER_MAGMA_BOSS("§4Magma Boss", Category.NETHER_MINI_BOSSES),
        NETHER_ASHFANG("§cAshfang", Category.NETHER_MINI_BOSSES),
        NETHER_BARBARIAN_DUKE("§eBarbarian Duke", Category.NETHER_MINI_BOSSES),
        NETHER_MAGE_OUTLAW("§5Mage Outlaw", Category.NETHER_MINI_BOSSES),
        NETHER_VANQUISHER("§5Vanquisher", Category.VANQUISHER),
        END_ENDSTONE_PROTECTOR("§cEndstone Protector", Category.ENDERSTONE_PROTECTOR),
        END_ENDER_DRAGON("Dragon", Category.ENDER_DRAGON),

        SLAYER_ZOMBIE_1("§aRevenant Horror 1", Category.REVENANT_HORROR, "§aRev 1", true),
        SLAYER_ZOMBIE_2("§eRevenant Horror 2", Category.REVENANT_HORROR, "§eRev 2", true),
        SLAYER_ZOMBIE_3("§cRevenant Horror 3", Category.REVENANT_HORROR, "§cRev 3", true),
        SLAYER_ZOMBIE_4("§4Revenant Horror 4", Category.REVENANT_HORROR, "§4Rev 4", true),
        SLAYER_ZOMBIE_5("§5Revenant Horror 5", Category.REVENANT_HORROR, "§5Rev 5", true),

        SLAYER_SPIDER_1("§aTarantula Broodfather 1", Category.TARANTULA_BROODFATHER, "§aTara 1", true),
        SLAYER_SPIDER_2("§eTarantula Broodfather 2", Category.TARANTULA_BROODFATHER, "§eTara 2", true),
        SLAYER_SPIDER_3("§cTarantula Broodfather 3", Category.TARANTULA_BROODFATHER, "§cTara 3", true),
        SLAYER_SPIDER_4("§4Tarantula Broodfather 4", Category.TARANTULA_BROODFATHER, "§4Tara 4", true),
        SLAYER_SPIDER_5_1("§5Tarantula Broodfather 5", Category.TARANTULA_BROODFATHER, "§5Tara 5", true),
        SLAYER_SPIDER_5_2("§5Tarantula Broodfather 5", Category.TARANTULA_BROODFATHER, "§5Tara 5", true),

        SLAYER_WOLF_1("§aSven Packmaster 1", Category.SVEN_PACKMASTER, "§aSven 1", true),
        SLAYER_WOLF_2("§eSven Packmaster 2", Category.SVEN_PACKMASTER, "§eSven 2", true),
        SLAYER_WOLF_3("§cSven Packmaster 3", Category.SVEN_PACKMASTER, "§cSven 3", true),
        SLAYER_WOLF_4("§4Sven Packmaster 4", Category.SVEN_PACKMASTER, "§4Sven 4", true),
        SLAYER_WOLF_5("§5Packmaster Soul", Category.SVEN_PACKMASTER, "§5Sven 5", true),

        SLAYER_ENDERMAN_1("§aVoidgloom Seraph 1", Category.VOIDGLOOM_SERAPH, "§aVoid 1", true),
        SLAYER_ENDERMAN_2("§eVoidgloom Seraph 2", Category.VOIDGLOOM_SERAPH, "§eVoid 2", true),
        SLAYER_ENDERMAN_3("§cVoidgloom Seraph 3", Category.VOIDGLOOM_SERAPH, "§cVoid 3", true),
        SLAYER_ENDERMAN_4("§4Voidgloom Seraph 4", Category.VOIDGLOOM_SERAPH, "§4Void 4", true),

        SLAYER_BLAZE_1("§aInferno Demonlord 1", Category.INFERNO_DEMONLORD, "§aInferno 1", true),
        SLAYER_BLAZE_2("§aInferno Demonlord 2", Category.INFERNO_DEMONLORD, "§aInferno 2", true),
        SLAYER_BLAZE_3("§aInferno Demonlord 3", Category.INFERNO_DEMONLORD, "§aInferno 3", true),
        SLAYER_BLAZE_4("§aInferno Demonlord 4", Category.INFERNO_DEMONLORD, "§aInferno 4", true),
        SLAYER_BLAZE_TYPHOEUS_1("§aInferno Typhoeus 1", Category.INFERNO_DEMONLORD, "§aTyphoeus 1"),
        SLAYER_BLAZE_TYPHOEUS_2("§eInferno Typhoeus 2", Category.INFERNO_DEMONLORD, "§eTyphoeus 2"),
        SLAYER_BLAZE_TYPHOEUS_3("§cInferno Typhoeus 3", Category.INFERNO_DEMONLORD, "§cTyphoeus 3"),
        SLAYER_BLAZE_TYPHOEUS_4("§cInferno Typhoeus 4", Category.INFERNO_DEMONLORD, "§cTyphoeus 4"),
        SLAYER_BLAZE_QUAZII_1("§aInferno Quazii 1", Category.INFERNO_DEMONLORD, "§aQuazii 1"),
        SLAYER_BLAZE_QUAZII_2("§eInferno Quazii 2", Category.INFERNO_DEMONLORD, "§eQuazii 2"),
        SLAYER_BLAZE_QUAZII_3("§cInferno Quazii 3", Category.INFERNO_DEMONLORD, "§cQuazii 3"),
        SLAYER_BLAZE_QUAZII_4("§cInferno Quazii 4", Category.INFERNO_DEMONLORD, "§cQuazii 4"),

        SLAYER_BLOODFIEND_1("§aRiftstalker Bloodfiend 1", Category.RIFTSTALKER_BLOODFIEND, "§aBlood 1", true),
        SLAYER_BLOODFIEND_2("§6Riftstalker Bloodfiend 2", Category.RIFTSTALKER_BLOODFIEND, "§6Blood 2", true),
        SLAYER_BLOODFIEND_3("§cRiftstalker Bloodfiend 3", Category.RIFTSTALKER_BLOODFIEND, "§cBlood 3", true),
        SLAYER_BLOODFIEND_4("§4Riftstalker Bloodfiend 4", Category.RIFTSTALKER_BLOODFIEND, "§4Blood 4", true),
        SLAYER_BLOODFIEND_5("§5Riftstalker Bloodfiend 5", Category.RIFTSTALKER_BLOODFIEND, "§5Blood 5", true),

        HUB_HEADLESS_HORSEMAN("§6Headless Horseman", Category.HEADLESS_HORSEMAN),

        DUNGEON_F1_BONZO_FIRST("§cFunny Bonzo", Category.DUNGEON_FLOOR_1),
        DUNGEON_F1_BONZO_SECOND("§cSad Bonzo", Category.DUNGEON_FLOOR_1),
        DUNGEON_F2_SUMMON("§eSummon", Category.DUNGEON_FLOOR_2),
        DUNGEON_F2_SCARF("§cScarf", Category.DUNGEON_FLOOR_2),
        DUNGEON_F3_GUARDIAN("§eGuardian", Category.DUNGEON_FLOOR_3),
        DUNGEON_F3_PROFESSOR_1("§cProfessor 1/2", Category.DUNGEON_FLOOR_3),
        DUNGEON_F3_PROFESSOR_2("§cProfessor 2/2", Category.DUNGEON_FLOOR_3),
        DUNGEON_F4_THORN("§cThorn", Category.DUNGEON_FLOOR_4),
        DUNGEON_F5("§dLivid", Category.DUNGEON_FLOOR_5),
        DUNGEON_F6_GIANT_1("§eBoulder Tosser", Category.DUNGEON_FLOOR_6, "§eGiant 1"),
        DUNGEON_F6_GIANT_2("§eSword Thrower", Category.DUNGEON_FLOOR_6, "§eGiant 2"),
        DUNGEON_F6_GIANT_3("§eBigfoot Jumper", Category.DUNGEON_FLOOR_6, "§eGiant 3"),
        DUNGEON_F6_GIANT_4("§eLaser Shooter", Category.DUNGEON_FLOOR_6, "§eGiant 4"),
        DUNGEON_F6_SADAN("§cSadan", Category.DUNGEON_FLOOR_6),

        MINOS_INQUISITOR("§5Minos Inquisitor", Category.DIANA_MOBS),
        MINOS_CHAMPION("§2Minos Champion", Category.DIANA_MOBS),
        GAIA_CONSTRUCT("§2Gaia Construct", Category.DIANA_MOBS),
        MINOTAUR("§2Minotaur", Category.DIANA_MOBS),

        THUNDER("§cThunder", Category.SEA_CREATURES),
        LORD_JAWBUS("§cLord Jawbus", Category.SEA_CREATURES),
        RAGNAROK("§cRagnarok", Category.SEA_CREATURES),

        DUMMY("Dummy", Category.DUMMY),
        ARACHNE_SMALL("§cSmall Arachne", Category.ARACHNE),
        ARACHNE_BIG("§4Big Arachne", Category.ARACHNE),
        BROODMOTHER("§cBroodmother", Category.BROODMOTHER),

        LEECH_SUPREME("§cLeech Supreme", Category.THE_RIFT_BOSSES),
        BACTE("§aBacte", Category.THE_RIFT_BOSSES),
        SUN_GECKO("§cSun Gecko", Category.THE_RIFT_BOSSES),

        WINTER_REINDRAKE("Reindrake", Category.REINDRAKE),

        GARDEN_PEST_BEETLE("§cBeetle", Category.GARDEN_PESTS),
        GARDEN_PEST_CRICKET("§cCricket", Category.GARDEN_PESTS),
        GARDEN_PEST_FLY("§cFly", Category.GARDEN_PESTS),
        GARDEN_PEST_LOCUST("§cLocust", Category.GARDEN_PESTS),
        GARDEN_PEST_MITE("§cMite", Category.GARDEN_PESTS),
        GARDEN_PEST_MOSQUITO("§cMosquito", Category.GARDEN_PESTS),
        GARDEN_PEST_MOTH("§cMoth", Category.GARDEN_PESTS),
        GARDEN_PEST_RAT("§cRat", Category.GARDEN_PESTS),
        GARDEN_PEST_SLUG("§cSlug", Category.GARDEN_PESTS),
        GARDEN_PEST_EARTHWORM("§cEarthworm", Category.GARDEN_PESTS),
        GARDEN_PEST_FIELD_MOUSE("§c§lField Mouse", Category.GARDEN_PESTS),
        GARDEN_PEST_PRAYING_MANTIS("§cPraying Mantis", Category.GARDEN_PESTS),
        GARDEN_PEST_FIREFLY("§cFirefly", Category.GARDEN_PESTS),
        GARDEN_PEST_DRAGONFLY("§cDragonfly", Category.GARDEN_PESTS),
        GARDEN_PEST_LUNAR_MOTH("§c§lLunar Moth", Category.GARDEN_PESTS),
    }

    /** The mob body kinds the finder branches on, in SkyHanni's order (subclasses before their parents). */
    enum class Kind { PLAYER, GHAST, GIANT, IRON_GOLEM, PIG_ZOMBIE, MAGMA_CUBE, ENDERMAN, SKELETON, GUARDIAN, ZOMBIE, WITHER, DRAGON, SPIDER, HORSE, BLAZE, WOLF, PEST_BODY, OTHER }

    enum class Area { RIFT, GARDEN, PRIVATE_ISLAND, THE_END, WINTER, CRIMSON_ISLE, SPIDERS_DEN, OTHER }

    /** A mob's name and level or tier as Hypixel prints them on its name tag. */
    data class Label(val name: String, val levelOrTier: Int)

    private val SLAYER = Regex("^(?:\\[Lv(\\d+)\\] )?(?:[^\\w\\s✯\\-]+ )?. (.*?)(?: ([IV]+)|(?<=Atoned Horror|Conjoined Brood|Packmaster Soul)) \\d+.*")
    private val BASIC = Regex("^(?:\\[Lv(\\d+)\\] )?(?:[^\\w\\s✯\\-]+ )?(?:.Corrupted )?([^ᛤ]*?)(?: ᛤ)? [\\dBMk.,/❤]+$")
    private val HITS = Regex("(\\d+) Hits?\\b")

    /** Reads a clean name tag: slayer form (`☠ Voidgloom Seraph IV 50M❤`, tier) first, then the basic `[Lv300] Arachne 20M❤`. */
    @JvmStatic
    fun parseLabel(plain: String?): Label? {
        if (plain.isNullOrBlank()) return null
        SLAYER.matchEntire(plain)?.let { m ->
            return Label(m.groupValues[2], m.groupValues[3].takeIf { it.isNotEmpty() }?.let(::roman) ?: 5)
        }
        BASIC.matchEntire(plain)?.let { m ->
            return Label(m.groupValues[2].trim(), m.groupValues[1].toIntOrNull() ?: -1)
        }
        return null
    }

    private fun roman(text: String): Int = when (text) {
        "I" -> 1; "II" -> 2; "III" -> 3; "IV" -> 4; "V" -> 5; else -> -1
    }

    /** SkyHanni's `hasMaxHealth`: the base maximum equals [health] times 1 (or 2 in Derpy, 1.1 in Aura); not boss: ×3 when corrupted too. */
    @JvmStatic
    fun hasMaxHealth(maxHealth: Long, health: Long, boss: Boolean): Boolean {
        for (mult in doubleArrayOf(1.0, 2.0, 1.1)) {
            if (maxHealth == (health * mult).toLong()) return true
            if (!boss && maxHealth == (health * 3 * mult).toLong()) return true
        }
        return false
    }

    /**
     * Which boss a mob outside dungeons is, after SkyHanni's `MobFinder.tryAdd`. [label] is the parsed name tag, [entityName]
     * the body's own name (player-model bosses such as `DukeBarb`), [maxHealth] the body's base maximum health.
     */
    @JvmStatic
    fun findBoss(kind: Kind, label: Label?, entityName: String, maxHealth: Long, area: Area): BossType? {
        val name = label?.name ?: entityName
        val tier = label?.levelOrTier ?: -1
        return when (area) {
            Area.RIFT -> when (name.trim()) {
                "Leech Supreme" -> BossType.LEECH_SUPREME
                "Bloodfiend" -> when {
                    hasMaxHealth(maxHealth, 625, true) -> BossType.SLAYER_BLOODFIEND_1
                    hasMaxHealth(maxHealth, 1_100, true) -> BossType.SLAYER_BLOODFIEND_2
                    hasMaxHealth(maxHealth, 1_800, true) -> BossType.SLAYER_BLOODFIEND_3
                    hasMaxHealth(maxHealth, 2_400, true) -> BossType.SLAYER_BLOODFIEND_4
                    hasMaxHealth(maxHealth, 3_000, true) -> BossType.SLAYER_BLOODFIEND_5
                    else -> null
                }
                "Bacte" -> BossType.BACTE
                "Sun Gecko" -> BossType.SUN_GECKO
                else -> null
            }
            Area.GARDEN -> if (kind == Kind.PEST_BODY) pest(name) else null
            Area.PRIVATE_ISLAND -> if (name == "Dummy") BossType.DUMMY else byKind(kind, name, entityName, tier, maxHealth, area)
            else -> byKind(kind, name, entityName, tier, maxHealth, area)
        }
    }

    private fun pest(name: String): BossType? = BossType.entries.firstOrNull {
        it.category == Category.GARDEN_PESTS && ChatText.stripSection(it.fullName) == name
    }

    private fun byKind(kind: Kind, name: String, entityName: String, tier: Int, maxHealth: Long, area: Area): BossType? = when (kind) {
        Kind.PLAYER -> when (entityName.ifEmpty { name }) {
            "Mage Outlaw" -> BossType.NETHER_MAGE_OUTLAW
            "DukeBarb" -> BossType.NETHER_BARBARIAN_DUKE
            "Minos Inquisitor" -> BossType.MINOS_INQUISITOR
            "Minos Champion" -> BossType.MINOS_CHAMPION
            "Minotaur ", "Minotaur" -> BossType.MINOTAUR
            "Ragnarok" -> BossType.RAGNAROK
            else -> when (name) {
                "Mage Outlaw" -> BossType.NETHER_MAGE_OUTLAW
                "Minos Inquisitor" -> BossType.MINOS_INQUISITOR
                "Minos Champion" -> BossType.MINOS_CHAMPION
                "Minotaur" -> BossType.MINOTAUR
                "Ragnarok" -> BossType.RAGNAROK
                else -> null
            }
        }
        Kind.IRON_GOLEM -> when {
            name == "Endstone Protector" -> BossType.END_ENDSTONE_PROTECTOR
            hasMaxHealth(maxHealth, 1_500_000, false) -> BossType.GAIA_CONSTRUCT
            area == Area.CRIMSON_ISLE && hasMaxHealth(maxHealth, 100_000_000, false) -> BossType.LORD_JAWBUS
            else -> null
        }
        Kind.PIG_ZOMBIE -> if (name.contains("ⓉⓎⓅⒽⓄⒺⓊⓈ")) when {
            hasMaxHealth(maxHealth, 10_000_000, true) -> BossType.SLAYER_BLAZE_TYPHOEUS_4
            hasMaxHealth(maxHealth, 5_000_000, true) -> BossType.SLAYER_BLAZE_TYPHOEUS_3
            hasMaxHealth(maxHealth, 1_750_000, true) -> BossType.SLAYER_BLAZE_TYPHOEUS_2
            hasMaxHealth(maxHealth, 500_000, true) -> BossType.SLAYER_BLAZE_TYPHOEUS_1
            else -> null
        } else null
        Kind.MAGMA_CUBE -> if (name == "Magma Boss") BossType.NETHER_MAGMA_BOSS else null
        Kind.ENDERMAN -> if (name == "Voidgloom Seraph") tiered(tier, BossType.SLAYER_ENDERMAN_1, BossType.SLAYER_ENDERMAN_2,
            BossType.SLAYER_ENDERMAN_3, BossType.SLAYER_ENDERMAN_4) else null
        Kind.SKELETON -> when {
            name.contains("ⓆⓊⒶⓏⒾⒾ") -> when {
                hasMaxHealth(maxHealth, 10_000_000, true) -> BossType.SLAYER_BLAZE_QUAZII_4
                hasMaxHealth(maxHealth, 5_000_000, true) -> BossType.SLAYER_BLAZE_QUAZII_3
                hasMaxHealth(maxHealth, 1_750_000, true) -> BossType.SLAYER_BLAZE_QUAZII_2
                hasMaxHealth(maxHealth, 500_000, true) -> BossType.SLAYER_BLAZE_QUAZII_1
                else -> null
            }
            name == "Bladesoul" -> BossType.NETHER_BLADESOUL
            else -> null
        }
        Kind.GUARDIAN -> if (hasMaxHealth(maxHealth, 35_000_000, false)) BossType.THUNDER else null
        Kind.ZOMBIE -> when (name) {
            "Revenant Horror" -> tiered(tier, BossType.SLAYER_ZOMBIE_1, BossType.SLAYER_ZOMBIE_2, BossType.SLAYER_ZOMBIE_3,
                BossType.SLAYER_ZOMBIE_4, BossType.SLAYER_ZOMBIE_5)
            "Atoned Horror" -> BossType.SLAYER_ZOMBIE_5
            else -> null
        }
        Kind.WITHER -> if (name == "Vanquisher") BossType.NETHER_VANQUISHER else null
        Kind.DRAGON -> when (area) {
            Area.THE_END -> BossType.END_ENDER_DRAGON
            Area.WINTER -> BossType.WINTER_REINDRAKE
            else -> null
        }
        Kind.SPIDER -> when {
            name == "Tarantula Broodfather" -> tiered(tier, BossType.SLAYER_SPIDER_1, BossType.SLAYER_SPIDER_2,
                BossType.SLAYER_SPIDER_3, BossType.SLAYER_SPIDER_4, BossType.SLAYER_SPIDER_5_1)
            name == "Conjoined Brood" -> BossType.SLAYER_SPIDER_5_2
            area == Area.SPIDERS_DEN && name == "Broodmother" -> BossType.BROODMOTHER
            area == Area.SPIDERS_DEN && name == "Arachne" -> when (tier) {
                300 -> BossType.ARACHNE_SMALL
                500 -> BossType.ARACHNE_BIG
                else -> null
            }
            else -> null
        }
        Kind.HORSE -> if (name == "Headless Horseman") BossType.HUB_HEADLESS_HORSEMAN else null
        Kind.BLAZE -> when (name) {
            "Ashfang" -> BossType.NETHER_ASHFANG
            "Inferno Demonlord" -> tiered(tier, BossType.SLAYER_BLAZE_1, BossType.SLAYER_BLAZE_2, BossType.SLAYER_BLAZE_3,
                BossType.SLAYER_BLAZE_4)
            else -> null
        }
        Kind.WOLF -> when (name) {
            "Sven Packmaster" -> tiered(tier, BossType.SLAYER_WOLF_1, BossType.SLAYER_WOLF_2, BossType.SLAYER_WOLF_3, BossType.SLAYER_WOLF_4)
            "Packmaster Soul" -> BossType.SLAYER_WOLF_5
            else -> null
        }
        Kind.PEST_BODY, Kind.GHAST, Kind.GIANT, Kind.OTHER -> null
    }

    private fun tiered(tier: Int, vararg types: BossType): BossType? = types.getOrNull(tier - 1)

    /** Typhoeus, Quazii and the first Tarantula V form leave no "Dead" display (SkyHanni's `noDeathDisplay`). */
    @JvmStatic
    fun noDeathDisplay(type: BossType): Boolean = type.name.startsWith("SLAYER_BLAZE_TYPHOEUS") ||
        type.name.startsWith("SLAYER_BLAZE_QUAZII") || type == BossType.SLAYER_SPIDER_5_1

    @JvmStatic
    fun hits(plain: String?): Int? = plain?.let { HITS.find(it) }?.groupValues?.get(1)?.toIntOrNull()

    /** SkyHanni's short number form: `999`, `1.2k`, `12k`, `12.3M`, `150M`, `1.2B`. */
    @JvmStatic
    fun shortFormat(value: Long): String {
        if (value < 0) return "-" + shortFormat(-value)
        if (value < 1000) return value.toString()
        val (divide, suffix) = when {
            value >= 1_000_000_000_000L -> 1_000_000_000_000L to "T"
            value >= 1_000_000_000L -> 1_000_000_000L to "B"
            value >= 1_000_000L -> 1_000_000L to "M"
            else -> 1_000L to "k"
        }
        val truncated = value / (divide / 10)
        val limit = when (suffix) { "M" -> 1000L; "B" -> 1_000_000L; else -> 100L }
        val decimal = truncated < limit && truncated % 10 != 0L
        return if (decimal) "${truncated / 10}.${truncated % 10}$suffix" else "${truncated / 10}$suffix"
    }

    /** SkyHanni's `percentageColor`: dark green above 90 %, green 75, yellow 50, gold 25, else red. */
    @JvmStatic
    fun percentColor(have: Long, max: Long): String {
        val fraction = if (max <= 0) 0.0 else have.toDouble() / max
        return when {
            fraction > 0.9 -> "§2"
            fraction > 0.75 -> "§a"
            fraction > 0.5 -> "§e"
            fraction > 0.25 -> "§6"
            else -> "§c"
        }
    }

    /** Health in its share color, `§a12.3M`. */
    @JvmStatic
    fun healthText(health: Long, max: Long): String = percentColor(health, max) + shortFormat(health)

    /** A countdown, dark purple under 1 s, light purple under 3 s, else white: `§f4.2s`. */
    @JvmStatic
    fun formatDelay(millis: Long): String {
        val color = when {
            millis < 1000 -> "§5"
            millis < 3000 -> "§d"
            else -> "§f"
        }
        return color + formatSeconds(millis)
    }

    /** `4.2s`, `1m 05.3s`; negative is clamped to zero. */
    @JvmStatic
    fun formatSeconds(millis: Long): String {
        val ms = millis.coerceAtLeast(0)
        val minutes = ms / 60_000
        val seconds = (ms % 60_000) / 1000.0
        return if (minutes > 0) String.format(Locale.ROOT, "%dm %04.1fs", minutes, seconds)
        else String.format(Locale.ROOT, "%.1fs", seconds)
    }

    /** A phase split: the prefix (`§c1/3 `) and the health left in the current phase, for [phases] equal parts. */
    data class Phase(val prefix: String, val health: Long, val max: Long)

    @JvmStatic
    fun phase(health: Long, maxHealth: Long, phases: Int): Phase {
        val step = maxHealth / phases
        for (part in 1 until phases) {
            val above = step * (phases - part)
            if (health > above) {
                val color = if (part == 1) "§c" else "§e"
                return Phase("$color$part/$phases ", health - above, step)
            }
        }
        return Phase("§a$phases/$phases ", health, step)
    }

    /** The Magma Boss phase from its slime size, `§c1/6` at 24 down to `§e5/6` at 16; null means the last phase. */
    @JvmStatic
    fun magmaPhase(size: Int): String? = when (size) {
        24 -> "§c1/6"; 22 -> "§e2/6"; 20 -> "§e3/6"; 18 -> "§e4/6"; 16 -> "§e5/6"; else -> null
    }

    /** Voidgloom hit-shield sizes per tier. */
    @JvmStatic
    fun maxHits(type: BossType): Int = when (type) {
        BossType.SLAYER_ENDERMAN_1 -> 15
        BossType.SLAYER_ENDERMAN_2 -> 30
        BossType.SLAYER_ENDERMAN_3 -> 60
        else -> 100
    }

    /** Thorn's health in lives (`§a3/4`), from the raw health and maximum per floor and Derpy (SkyHanni's `checkThorn`). */
    @JvmStatic
    fun thorn(master: Boolean, health: Long, max: Long): String? {
        val lives: Int
        val left: Int = if (!master) {
            lives = 4
            val t = if (max == 300_000L) longArrayOf(66_000, 144_000, 222_000, 300_000) else longArrayOf(132_000, 288_000, 444_000, 600_000)
            livesLeft(health, t) ?: return null
        } else {
            lives = 6
            val t = if (max == 900_000L) longArrayOf(135_000, 288_000, 441_000, 594_000, 747_000, 900_000)
            else longArrayOf(270_000, 576_000, 882_000, 1_188_000, 1_494_000, 1_800_000)
            livesLeft(health, t) ?: return null
        }
        return percentColor(left.toLong(), lives.toLong()) + left + "/" + lives
    }

    private fun livesLeft(health: Long, thresholds: LongArray): Int? {
        if (health == 1L) return 0
        thresholds.forEachIndexed { i, limit -> if (health <= limit) return i + 1 }
        return null
    }

    /** Damage and healing summed per second for the last five seconds (SkyHanni's `DamageCounter` and `tickDamage`). */
    class DamageCounter {
        class Second(val atMillis: Long, val damage: Long, val healing: Long)

        var currentDamage = 0L
        var currentHealing = 0L
        val oldDamages = ArrayDeque<Second>()
        private var firstMillis = Long.MIN_VALUE

        fun record(lastHealth: Long, health: Long, type: BossType) {
            val damage = lastHealth - health
            if (damage > 0 && type != BossType.DUMMY) currentDamage += damage
            val healing = health - lastHealth
            // The Atoned Horror heals itself 15k every 10 ticks; that is not shown.
            if (healing > 0 && !((healing == 15_000L || healing == 15_001L) && type == BossType.SLAYER_ZOMBIE_5)) currentHealing += healing
        }

        fun tick(now: Long) {
            if (currentDamage != 0L || currentHealing != 0L) {
                if (firstMillis == Long.MIN_VALUE) firstMillis = now
                if (now - firstMillis > 1000) {
                    oldDamages.addFirst(Second(now, currentDamage, currentHealing))
                    firstMillis = Long.MIN_VALUE
                    currentDamage = 0
                    currentHealing = 0
                }
            }
            oldDamages.removeAll { now - it.atMillis > 5000 }
        }

        /** `§c12k`, `§a+3k`, or `§c12k §7/ §a+3k`; empty when both are zero. */
        companion object {
            @JvmStatic
            fun line(damage: Long, healing: Long, perSecond: Boolean): String {
                val unit = if (perSecond) "/s" else ""
                val d = "§c${shortFormat(damage)}$unit"
                val h = "§a+${shortFormat(healing)}$unit"
                return when {
                    damage == 0L && healing == 0L -> ""
                    healing == 0L -> d
                    damage == 0L -> h
                    else -> "$d §7/ $h"
                }
            }
        }
    }
}
