package geiler.addons.client.dungeon.f7

import geiler.addons.client.utility.CoinFormat
import java.util.Locale
import net.minecraft.network.chat.Component

/** Pure Croesus rules: menu titles, item pricing, chest profit and menu highlight state (after Odin's Croesus). */
object CroesusRules {
    private val CROESUS_MENU = Regex("""^(?:\(\d+/\d+\) )?Croesus$""")
    private val CHEST_PREVIEW = Regex("""^(?:Master )?Catacombs - (Entrance|[FloorVI\d ]*)$""")
    private val OPENED_CHEST = Regex("""^(Wood|Iron|Gold|Diamond|Emerald|Obsidian|Bedrock)(?: Chest)?$""")
    private val BOOK = Regex("""^Enchanted Book \(?([\w ]+) (\w+)\)$""")
    private val ESSENCE = Regex("""^(\w+) Essence x(\d+)$""")
    private val SHARD = Regex("""^([A-Za-z ]+) Shard$""")
    private val SHARD_ONE = Regex("""^([A-Za-z ]+) Shard x1$""")
    private val COST = Regex("""^([\d,]+) Coins$""")
    private val STATUS = Regex("""^Opened Chest: (.+)$|^No more chests to open!$""")
    private val OPENED_STATUS = Regex("""^Opened Chest: (.+)$""")
    private val NO_MORE = Regex("""^No more chests to open!$""")

    const val COLOR_FRESH = 0xFF55FF55.toInt()
    const val COLOR_OPENED = 0xFFFFAA00.toInt()
    const val COLOR_NONE = 0xFFFF5555.toInt()
    const val COLOR_BEST = 0xFF00AA00.toInt()
    const val COLOR_SECOND = 0xFFFFFF55.toInt()
    const val COLOR_KISMET = 0xFF55FFFF.toInt()

    private val ULTIMATE = setOf(
        "Soul Eater", "Combo", "Legion", "One For All", "Rend", "Bank", "Swarm", "Last Stand", "Wisdom", "No Pain No Gain",
    )

    private val REPLACEMENTS = mapOf(
        "Shiny Wither Chestplate" to "WITHER_CHESTPLATE",
        "Shiny Wither Leggings" to "WITHER_LEGGINGS",
        "Shiny Necron's Handle" to "NECRON_HANDLE",
        "Necron's Handle" to "NECRON_HANDLE",
        "Shiny Wither Helmet" to "WITHER_HELMET",
        "Shiny Wither Boots" to "WITHER_BOOTS",
        "Wither Shield" to "WITHER_SHIELD_SCROLL",
        "Implosion" to "IMPLOSION_SCROLL",
        "Shadow Warp" to "SHADOW_WARP_SCROLL",
        "Necron Dye" to "DYE_NECRON",
        "Livid Dye" to "DYE_LIVID",
        "Giant's Sword" to "GIANTS_SWORD",
        "NECROMANCERS_BROOCH" to "NECROMANCER_BROOCH",
        "SHADOW_WARP" to "SHADOW_WARP_SCROLL",
        "SPIRIT_STONE" to "SPIRIT_DECOY",
        "WARPED_STONE" to "AOTE_STONE",
    )

    class ChestItem(val name: String, val price: Double)
    /** [display] is the chest item's own name, which carries the tier color. */
    class ChestResult @JvmOverloads constructor(
        val name: String,
        val items: List<ChestItem>,
        val profit: Double,
        val slot: Int,
        val display: Component? = null,
    ) {
        fun withDisplay(component: Component) = ChestResult(name, items, profit, slot, component)
    }

    /** One line of the profit list; [chest] is set on a chest's own line, whose name is drawn in its own column. */
    class Row(val chest: ChestResult?, val text: String, val y: Int)

    private const val LINE_HEIGHT = 9
    private const val CHEST_GAP = 2
    class MenuState(val hide: Boolean, val color: Int)

    @JvmStatic fun isCroesusMenu(title: String?): Boolean = title != null && CROESUS_MENU.matches(title)
    @JvmStatic fun isChestPreview(title: String?): Boolean = title != null && CHEST_PREVIEW.matches(title)
    @JvmStatic fun isOpenedChest(title: String?): Boolean = title != null && OPENED_CHEST.matches(title)

    /** The price of a preview-lore line (book, essence, shard, or an item name turned into a SkyBlock id). */
    @JvmStatic
    @JvmOverloads
    fun parseItemValue(item: String, prices: Map<String, Double>, includeEssence: Boolean = true): Double? {
        if (!includeEssence && ESSENCE.matches(item)) return null
        BOOK.find(item)?.destructured?.let { (name, level) ->
            val ultimate = if (name in ULTIMATE) "ULTIMATE_" else ""
            return prices["ENCHANTED_BOOK-$ultimate${name.uppercase(Locale.ROOT).replace(" ", "_")}-${BlessingRules.roman(level)}"]
        }
        ESSENCE.find(item)?.destructured?.let { (name, quantity) ->
            val price = prices["ESSENCE_${name.uppercase(Locale.ROOT)}"] ?: return null
            return price * quantity.toDouble()
        }
        SHARD.find(item)?.groupValues?.get(1)?.let { shard ->
            return prices["SHARD_${shard.uppercase(Locale.ROOT).replace(" ", "_")}"]
        }
        REPLACEMENTS[item]?.let { return prices[it] }
        return prices[item.uppercase(Locale.ROOT).replace("'", "").replace(" -", "").replace(" ", "_")]
    }

    /** A chest of the Croesus preview screen (a player head whose lore lists Contents and Cost), or null. */
    @JvmStatic
    @JvmOverloads
    fun previewChest(slot: Int, name: String, lore: List<String>, prices: Map<String, Double>, includeEssence: Boolean = true): ChestResult? {
        val range = ChestRollRules.lootLineRange(lore) ?: return null
        val start = range.first
        val end = range.last + 1
        val cost = lore.getOrNull(end + 2)?.let { COST.find(it)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull() } ?: 0.0
        val items = ArrayList<ChestItem>()
        var total = 0.0
        for (line in lore.subList(start, end)) {
            if (!includeEssence && ESSENCE.matches(line)) continue
            val price = parseItemValue(line, prices, includeEssence) ?: 0.0
            total += price
            items.add(ChestItem(line, price))
        }
        return ChestResult(name, items, total - cost, slot)
    }

    @JvmStatic
    fun sorted(chests: List<ChestResult>): List<ChestResult> = chests.sortedByDescending { it.profit }

    /**
     * Slots of the best chest (profit above zero) and the second-best buy, best first. The second chest is opened with a
     * Dungeon Chest Key, so its profit counts [keyPrice] against it and it is only picked while that stays above zero.
     */
    @JvmStatic
    @JvmOverloads
    fun topSlots(chests: List<ChestResult>, keyPrice: Double = 0.0): List<Int> {
        val ranked = sorted(chests).filter { it.profit > 0 }
        val best = ranked.firstOrNull() ?: return emptyList()
        val second = ranked.drop(1).firstOrNull { it.profit - keyPrice > 0 } ?: return listOf(best.slot)
        return listOf(best.slot, second.slot)
    }

    /** Whether a Croesus menu run is hidden and how it is tinted ([COLOR_FRESH], [COLOR_OPENED], [COLOR_NONE], 0 for none). */
    @JvmStatic
    @JvmOverloads
    fun menuState(lore: List<String>, hideClaimed: Boolean, includeKey: Boolean, keyStruck: Boolean, highlightState: Boolean = true): MenuState {
        val hide = hideClaimed && lore.any { STATUS.matches(it) } && (!includeKey || keyStruck)
        if (hide) return MenuState(true, 0)
        val color = when {
            !highlightState -> 0
            lore.any { NO_MORE.matches(it) } -> COLOR_NONE
            lore.any { OPENED_STATUS.matches(it) } -> COLOR_OPENED
            else -> COLOR_FRESH
        }
        return MenuState(false, color)
    }

    /** One slot of an opened chest screen, reduced to what pricing needs. */
    class OpenedSlot private constructor(
        val kind: Int,
        val name: String,
        val lore: List<String>,
        val itemId: String?,
        val enchant: String?,
        val level: Int,
    ) {
        companion object {
            @JvmStatic fun empty() = OpenedSlot(0, "", emptyList(), null, null, 0)
            @JvmStatic fun chest(lore: List<String>) = OpenedSlot(1, "", lore, null, null, 0)
            @JvmStatic fun book(name: String, enchant: String, level: Int) = OpenedSlot(2, name, emptyList(), null, enchant, level)
            @JvmStatic fun item(name: String, itemId: String?) = OpenedSlot(3, name, emptyList(), itemId, null, 0)
        }
    }

    /** Profit of the chest being looked at: priced contents minus the cost shown by the chest item. */
    @JvmStatic
    @JvmOverloads
    fun openedChest(slots: List<OpenedSlot>, prices: Map<String, Double>, includeEssence: Boolean = true): ChestResult {
        val items = ArrayList<ChestItem>()
        var cost = 0.0
        for (slot in slots) {
            when (slot.kind) {
                1 -> for (line in slot.lore) COST.find(line)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull()?.let { cost += it }
                2 -> prices["ENCHANTED_BOOK-${slot.enchant?.uppercase(Locale.ROOT)}-${slot.level}"]?.let { items.add(ChestItem(slot.name, it)) }
                3 -> openedItem(slot, prices, includeEssence)?.let { items.add(it) }
            }
        }
        return ChestResult("§eChest", items, items.sumOf { it.price } - cost, -1)
    }

    private fun openedItem(slot: OpenedSlot, prices: Map<String, Double>, includeEssence: Boolean): ChestItem? {
        ESSENCE.find(slot.name)?.destructured?.let { (name, quantity) ->
            if (!includeEssence) return null
            val price = prices["ESSENCE_${name.uppercase(Locale.ROOT)}"] ?: return null
            return ChestItem(slot.name, price * quantity.toDouble())
        }
        SHARD_ONE.find(slot.name)?.groupValues?.get(1)?.let { shard ->
            prices["SHARD_${shard.uppercase(Locale.ROOT).replace(" ", "_").replace("'S", "")}"]?.let { return ChestItem(slot.name, it) }
        }
        return slot.itemId?.let { id -> prices[id]?.let { ChestItem(slot.name, it) } }
    }

    /** Whether an opened chest screen has received at least one non-empty slot (loot or the chest cost button). */
    @JvmStatic
    fun hasOpenedChestContent(slots: List<OpenedSlot>): Boolean = slots.any { it.kind != 0 }

    /** Clean right-aligned profit text for an opened dungeon chest's title bar (e.g. `+12.50M`, `-4.4k`). */
    @JvmStatic
    fun chestTitleProfitText(profit: Double): String {
        val roundedZero = profit > -0.5 && profit < 0.5
        if (roundedZero) return "+0"
        return if (profit > 0.0) "+${CoinFormat.coins(profit)}" else "-${CoinFormat.coins(-profit)}"
    }

    /** Readable green/red ARGB for the chest title bar on a light vanilla panel or a dark themed panel. */
    @JvmStatic
    fun chestTitleProfitColor(profit: Double, darkSurface: Boolean): Int =
        if (profit >= 0.0) {
            if (darkSurface) 0xFF55FF55.toInt() else 0xFF007A00.toInt()
        } else {
            if (darkSurface) 0xFFFF5555.toInt() else 0xFFAA0000.toInt()
        }

    /** Right-aligned x inside [imageWidth] with an 8 px margin, never colliding with the left title ending at [minX]. */
    @JvmStatic
    fun chestTitleProfitX(imageWidth: Int, textWidth: Int, minX: Int): Int =
        maxOf(minX, imageWidth - 8 - textWidth)

    @JvmStatic
    fun money(value: Double): String = "%,.0f".format(Locale.US, value)

    /** The Chest Count HUD text, or null (hidden) while the module is off or outside a dungeon. */
    @JvmStatic
    fun chestCountText(enabled: Boolean, inDungeon: Boolean, count: Int): String? =
        if (enabled && inDungeon && count >= 0) "§6Chests: §a$count" else null

    /** The profit list laid out like Odin's: each chest's profit, then (unless [minimized]) its items. */
    @JvmStatic
    fun rows(chests: List<ChestResult>, minimized: Boolean): List<Row> {
        val rows = ArrayList<Row>()
        var y = 0
        for (chest in chests) {
            val color = if (chest.profit >= 0) "§2" else "§c"
            rows.add(Row(chest, "§8- §6Profit: $color${money(chest.profit)}", y))
            y += LINE_HEIGHT
            if (!minimized) {
                for (item in chest.items) {
                    rows.add(Row(null, "  §7${item.name}: §a${money(item.price)}", y))
                    y += LINE_HEIGHT
                }
            }
            y += CHEST_GAP
        }
        return rows
    }

    @JvmStatic
    fun rowsHeight(rows: List<Row>): Int = rows.lastOrNull()?.let { it.y + LINE_HEIGHT + CHEST_GAP } ?: 0

    /** [rows] that fit [maxHeight]: with items if they fit, profit only if not, and cut off as a last resort. */
    @JvmStatic
    fun fitted(chests: List<ChestResult>, minimized: Boolean, maxHeight: Int): List<Row> {
        var result = rows(chests, minimized)
        if (!minimized && rowsHeight(result) > maxHeight) result = rows(chests, true)
        if (rowsHeight(result) <= maxHeight) return result
        return result.filter { it.y + LINE_HEIGHT <= maxHeight }
    }
}
