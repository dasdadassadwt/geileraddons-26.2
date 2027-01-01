package geiler.addons.client.enchanting

import geiler.addons.client.utility.RomanNumerals
import com.google.gson.JsonParser
import java.util.Locale

/**
 * Enchant lore parsing, level tiers and missing-enchant lists. The data (`data/skyblock-enchants.json`) is built from
 * SkyHanni-REPO `constants/Enchants.json` (good and max levels) and NotEnoughUpdates-REPO `constants/enchants.json`
 * (enchants per item type and mutually exclusive groups); see `docs/provenance/external-sources.md`.
 */
object EnchantRules {
    enum class Tier { ULTIMATE, PERFECT, GREAT, GOOD, POOR }

    class Enchant(val id: String, val name: String, val good: Int, val max: Int, val kind: String)

    /** [start] until [end] spans the enchant name and level in the line; a stacking counter after it is not included. */
    class Token(val start: Int, val end: Int, val enchant: Enchant, val level: Int)

    /** The item that raises an enchant to one level in an anvil, where no book does. */
    class UpgradeItem(val id: String, val name: String)

    class Data(
        val enchants: Map<String, Enchant>,
        val pools: Map<String, Set<String>>,
        val exclusive: List<Set<String>>,
        /** By enchant data id, then by the level the item raises it to. */
        val upgradeItems: Map<String, Map<Int, UpgradeItem>> = emptyMap(),
    ) {
        val byId: Map<String, Enchant> = enchants.values.associateBy { it.id }
    }

    private val segment = Regex("^(.+?) ([IVXLCDM]+|\\d+)((?: [\\d,.]+[kKmMbB]?)?)$")

    private val shipped: Data by lazy {
        val resource = EnchantRules::class.java.getResourceAsStream("/data/skyblock-enchants.json")
        resource?.use { load(String(it.readAllBytes(), Charsets.UTF_8)) } ?: Data(emptyMap(), emptyMap(), emptyList())
    }

    @JvmStatic
    fun data(): Data = shipped

    /** Malformed data gives an empty table, so every feature quietly does nothing. */
    @JvmStatic
    fun load(json: String): Data = try {
        val root = JsonParser.parseString(json).asJsonObject
        val enchants = root.getAsJsonObject("enchants").entrySet().associate { (key, value) ->
            val e = value.asJsonObject
            key to Enchant(e.get("id").asString, e.get("name").asString, e.get("good").asInt, e.get("max").asInt, e.get("kind").asString)
        }
        val pools = HashMap<String, Set<String>>()
        for ((type, ids) in root.getAsJsonObject("pools").entrySet()) {
            val key = type.replace('_', ' ').uppercase(Locale.ROOT)
            pools[key] = (pools[key].orEmpty() + ids.asJsonArray.map { it.asString }).toCollection(LinkedHashSet())
        }
        val exclusive = root.getAsJsonArray("exclusive").map { group -> group.asJsonArray.map { it.asString }.toSet() }
        val items = root.getAsJsonObject("upgradeItems")?.entrySet()?.associate { (id, levels) ->
            id to levels.asJsonObject.entrySet().associate { (level, value) ->
                val item = value.asJsonObject
                level.toInt() to UpgradeItem(item.get("id").asString, item.get("item").asString)
            }
        }.orEmpty()
        Data(enchants, pools, exclusive, items)
    } catch (_: RuntimeException) {
        Data(emptyMap(), emptyMap(), emptyList())
    }

    @JvmStatic
    fun roman(text: String): Int? = text.toIntOrNull() ?: if (text.isEmpty()) 0 else RomanNumerals.parse(text)

    /** The known enchants named in one lore line (`Sharpness VII, Critical VII`), in order. */
    @JvmStatic
    fun tokens(plain: String, data: Data): List<Token> {
        val found = ArrayList<Token>()
        var offset = 0
        for (part in plain.split(", ")) {
            val match = segment.matchEntire(part.trim())
            if (match != null) {
                val enchant = data.enchants[match.groupValues[1].lowercase(Locale.ROOT)]
                val level = roman(match.groupValues[2])
                if (enchant != null && level != null) {
                    val start = offset + part.indexOf(part.trim())
                    found.add(Token(start, start + match.groupValues[1].length + 1 + match.groupValues[2].length, enchant, level))
                }
            }
            offset += part.length + 2
        }
        return found
    }

    /** SkyHanni's scheme: max is perfect, above the good level great, the good level good, anything lower poor. */
    @JvmStatic
    fun tier(enchant: Enchant, level: Int): Tier = when {
        enchant.kind == "ULTIMATE" -> Tier.ULTIMATE
        level >= enchant.max -> Tier.PERFECT
        level > enchant.good -> Tier.GREAT
        level == enchant.good -> Tier.GOOD
        else -> Tier.POOR
    }

    /** The item type named by the rarity line (`LEGENDARY DUNGEON SWORD`), found from the bottom of the lore up. */
    @JvmStatic
    fun itemType(plainLore: List<String>, data: Data): String? {
        val types = data.pools.keys.sortedByDescending { it.length }
        for (line in plainLore.asReversed()) {
            val text = typeText(line)
            for (type in types) {
                if (text == type || text.endsWith(" $type")) return type
            }
        }
        return null
    }

    /** The line in capitals without a lone character at either end: a recombobulated item's rarity line is `a LEGENDARY HELMET a`. */
    private fun typeText(line: String): String {
        val plain = geiler.addons.client.tree.ChatText.stripSection(line)
        val words = plain.trim().uppercase(Locale.ROOT).split(' ').filter { it.isNotEmpty() }
        return words.dropWhile { it.length == 1 }.dropLastWhile { it.length == 1 }.joinToString(" ")
    }

    /** The item type from a SkyBlock id (`SUPERIOR_DRAGON_CHESTPLATE` is a chestplate) for an item whose lore names none. */
    @JvmStatic
    fun itemTypeFromId(skyBlockId: String, data: Data): String? {
        val text = skyBlockId.uppercase(Locale.ROOT).replace('_', ' ')
        return data.pools.keys.sortedByDescending { it.length }.firstOrNull { text == it || text.endsWith(" $it") }
    }

    /** An enchant the item has below its maximum level, and the next level up. */
    class Upgrade(val enchant: Enchant, val from: Int, val to: Int, val item: UpgradeItem?)

    /** The next level of every enchant the item has below its maximum; counters (stacking enchants) have no levels to buy. */
    @JvmStatic
    fun upgrades(levels: Map<String, Int>, data: Data): List<Upgrade> = levels.mapNotNull { (id, level) ->
        val enchant = data.byId[id] ?: return@mapNotNull null
        if (enchant.kind == "STACKING" || level < 1 || level >= enchant.max) null else Upgrade(enchant, level, level + 1, data.upgradeItems[id]?.get(level + 1))
    }.sortedBy { it.enchant.name }

    /** The Bazaar product of one enchant book (`ENCHANTMENT_TITAN_KILLER_7`). */
    @JvmStatic
    fun bookId(enchant: Enchant, level: Int): String = "ENCHANTMENT_${enchant.id.uppercase(Locale.ROOT)}_$level"

    /** Display names of the enchants the item can still take; all unowned ultimates collapse into one "Ultimate". */
    @JvmStatic
    fun missing(type: String, present: Set<String>, data: Data): List<String> {
        val pool = data.pools[type] ?: return emptyList()
        val blocked = data.exclusive.filter { group -> group.any { it in present } }.flatten().toSet()
        val names = ArrayList<String>()
        var ultimate = false
        for (id in pool) {
            if (id in present || id in blocked) continue
            if (id.startsWith("ultimate_")) {
                ultimate = true
                continue
            }
            names.add(data.byId[id]?.name ?: id.split('_').joinToString(" ") { it.replaceFirstChar(Char::uppercase) })
        }
        val hasUltimate = present.any { it.startsWith("ultimate_") }
        if (ultimate && !hasUltimate) names.add("Ultimate")
        return names
    }
}
