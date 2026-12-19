package geiler.addons.client.accessory

import geiler.addons.client.tree.ChatText
import java.util.Locale

/**
 * Pure parser for Hypixel SkyBlock's revamped Accessory Bag container (`(1/6) Accessory Bag` ... `(6/6) Accessory Bag`).
 * Reads bag summary (total AP, selected power, slot count), owned accessories (rarity, recomb, enriched, soulbound,
 * upgrade hints), and `gray_dye` missing-accessory placeholders directly from slot names/lore/NBT.
 */
object AccessoryBagScanner {
    val BAG_SLOTS: IntArray = intArrayOf(
        10, 11, 12, 13, 14, 15, 16,
        19, 20, 21, 22, 23, 24, 25,
        28, 29, 30, 31, 32, 33, 34,
        37, 38, 39, 40, 41, 42, 43,
    )

    private val PAGE_TITLE = Regex("^\\((\\d+)/(\\d+)\\)\\s+Accessory Bag$")
    private val SINGLE_TITLE = Regex("^Accessory Bag$")
    private val HEADER_AP = Regex("Accessory Power:\\s*([\\d,]+)")
    private val HEADER_POWER = Regex("Selected Power:\\s*(.+)")
    private val SLOT_CAPACITY = Regex("Current Accessory Bag Slots:\\s*(\\d+)\\s*/\\s*(\\d+)")
    private val ITEM_AP = Regex("Accessory Power:\\s*\\+(\\d+)")
    private val RARITY_LINE = Regex(
        "^(?:(?<obf1>\\S)\\s+)?(?<rarity>VERY SPECIAL|SPECIAL|MYTHIC|LEGENDARY|EPIC|RARE|UNCOMMON|COMMON)\\s+(?:DUNGEON\\s+)?ACCESSORY(?:\\s+(?<obf2>\\S))?$"
    )
    private val GAME_STAGE_LINE = Regex("^(.+)\\s+Game Stage$")
    private val PRIVATE_USE = Regex("[\\uE000-\\uF8FF]")
    private val MULTI_SPACE = Regex("\\s+")
    private val NON_ALNUM = Regex("[^A-Z0-9]+")

    class PageRef(val page: Int, val total: Int)

    class BagHeader(val totalAp: Int, val selectedPower: String, val usedSlots: Int, val maxSlots: Int)

    class OwnedAccessory(
        val id: String,
        val name: String,
        val rarity: AccessoryRules.Rarity,
        val recombobulated: Boolean,
        val enriched: Boolean,
        val soulbound: Boolean,
        val accessoryPower: Int,
        val upgradeHint: String,
        val gameStage: String,
    )

    class MissingPlaceholder(
        val name: String,
        val gameStage: String,
        val hint: String,
    )

    class PageScan(
        val page: Int,
        val totalPages: Int,
        val header: BagHeader?,
        val owned: List<OwnedAccessory>,
        val missing: List<MissingPlaceholder>,
    )

    @JvmStatic
    fun parseTitle(title: String): PageRef? {
        val clean = title.trim()
        PAGE_TITLE.matchEntire(clean)?.let { m ->
            val p = m.groupValues[1].toIntOrNull() ?: return null
            val t = m.groupValues[2].toIntOrNull() ?: return null
            if (p in 1..t && t <= 32) return PageRef(p, t)
        }
        if (SINGLE_TITLE.matches(clean)) return PageRef(1, 1)
        return null
    }

    @JvmStatic
    fun isAccessoryBag(title: String): Boolean = parseTitle(title) != null

    @JvmStatic
    fun parseHeader(slot4Lore: List<String>, slot47Lore: List<String>): BagHeader? {
        var ap = -1
        var power = ""
        for (line in slot4Lore) {
            val clean = stripIcons(line)
            if (ap < 0) HEADER_AP.find(clean)?.let { ap = it.groupValues[1].replace(",", "").toIntOrNull() ?: -1 }
            if (power.isEmpty()) HEADER_POWER.find(clean)?.let { power = it.groupValues[1].trim() }
        }
        var used = -1
        var max = -1
        for (line in slot47Lore) {
            val clean = stripIcons(line)
            SLOT_CAPACITY.find(clean)?.let {
                used = it.groupValues[1].toIntOrNull() ?: -1
                max = it.groupValues[2].toIntOrNull() ?: -1
            }
        }
        if (ap < 0 && used < 0) return null
        return BagHeader(ap.coerceAtLeast(0), power, used.coerceAtLeast(0), max.coerceAtLeast(0))
    }

    /**
     * Parses a single slot in the Accessory Bag.
     * Returns an [OwnedAccessory], a [MissingPlaceholder] (for `gray_dye`), or null for decorative/empty slots.
     */
    @JvmStatic
    fun parseSlot(
        itemKey: String,
        rawName: String,
        lore: List<String>,
        skyblockId: String,
        nbtRecomb: Boolean,
        nbtEnriched: Boolean,
    ): Any? {
        val cleanName = stripIcons(rawName)
        if (cleanName.isEmpty()) return null

        if (itemKey == "minecraft:gray_dye") {
            var stage = ""
            val hintLines = ArrayList<String>()
            for (line in lore) {
                val clean = stripIcons(line)
                if (clean.isEmpty()) continue
                val sm = GAME_STAGE_LINE.matchEntire(clean)
                if (sm != null && stage.isEmpty()) {
                    stage = sm.groupValues[1].trim()
                } else {
                    hintLines.add(clean)
                }
            }
            return MissingPlaceholder(cleanName, stage, hintLines.joinToString(" "))
        }

        var rarity: AccessoryRules.Rarity? = null
        var rarityIdx = -1
        var recombByLore = false
        var enrichedByLore = false
        var soulbound = false
        var ap = -1
        var stage = ""

        for ((idx, rawLine) in lore.withIndex()) {
            val clean = stripIcons(rawLine)
            if (clean.isEmpty()) continue
            if (stage.isEmpty()) {
                GAME_STAGE_LINE.matchEntire(clean)?.let { stage = it.groupValues[1].trim() }
            }
            if (ap < 0) {
                ITEM_AP.find(clean)?.let { ap = it.groupValues[1].toIntOrNull() ?: -1 }
            }
            if (clean.contains("Enriched", ignoreCase = true) && clean.contains("Tuning Point", ignoreCase = true)) {
                enrichedByLore = true
            }
            if (clean.contains("Soulbound", ignoreCase = true)) {
                soulbound = true
            }
            val rm = RARITY_LINE.matchEntire(clean)
            if (rm != null) {
                rarity = AccessoryRules.Rarity.parse(rm.groups["rarity"]?.value)
                rarityIdx = idx
                val obf1 = rm.groups["obf1"]?.value
                val obf2 = rm.groups["obf2"]?.value
                if (!obf1.isNullOrEmpty() && !obf2.isNullOrEmpty()) recombByLore = true
            }
        }

        val resolvedRarity = rarity ?: return null
        val id = skyblockId.ifBlank { normalizeId(cleanName) }
        val resolvedAp = if (ap >= 0) ap else AccessoryRules.mpFor(id, resolvedRarity)

        // Upgrade hints appear below the rarity line (separated by a whitespace/divider line) and above "Left-click to remove!".
        val hintLines = ArrayList<String>()
        if (rarityIdx >= 0) {
            for (i in (rarityIdx + 1) until lore.size) {
                val clean = stripIcons(lore[i])
                if (clean.isEmpty()) continue
                if (clean.startsWith("Left-click", ignoreCase = true) || clean.startsWith("Right-click", ignoreCase = true)) continue
                hintLines.add(clean)
            }
        }
        val upgradeHint = hintLines.joinToString(" ").trim()

        return OwnedAccessory(
            id = id,
            name = cleanName,
            rarity = resolvedRarity,
            recombobulated = nbtRecomb || recombByLore,
            enriched = nbtEnriched || enrichedByLore,
            soulbound = soulbound,
            accessoryPower = resolvedAp,
            upgradeHint = upgradeHint,
            gameStage = stage,
        )
    }

    @JvmStatic
    fun stripIcons(raw: String): String =
        ChatText.stripSection(raw).replace(PRIVATE_USE, "").replace(MULTI_SPACE, " ").trim()

    @JvmStatic
    fun normalizeId(name: String): String =
        name.uppercase(Locale.ROOT).replace(NON_ALNUM, "_").trim('_')
}
