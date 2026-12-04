package geiler.addons.client.gui

import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.RomanNumerals

/** Pure rules of "Skill Level Number": the level in an item name of the Your Skills menu. */
object SkillLevelRules {
    private val NAME = Regex(
        "^(?:Farming|Mining|Combat|Foraging|Fishing|Enchanting|Alchemy|Carpentry|Runecrafting|Social|Taming|Hunting|Dungeoneering) " +
            "(\\d{1,2}|[IVXL]{1,7})$",
    )

    @JvmStatic
    fun isSkillsMenu(title: String): Boolean = title == "Your Skills"

    /** The level in [name] (`Farming XLII` or `Farming 42`), or 0 when the item is not a levelled skill. */
    @JvmStatic
    fun level(name: String): Int {
        val level = NAME.matchEntire(ChatText.stripForMatch(name).trim())?.groupValues?.get(1) ?: return 0
        return level.toIntOrNull() ?: RomanNumerals.parse(level) ?: 0
    }
}
