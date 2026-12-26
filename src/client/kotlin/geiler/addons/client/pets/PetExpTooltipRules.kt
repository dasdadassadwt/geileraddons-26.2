package geiler.addons.client.pets

import com.google.gson.JsonParser
import geiler.addons.client.combat.DamageIndicatorRules
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * Pet Experience Tooltip lines, after SkyHanni's `PetExpTooltip` (LGPL-2.1, behavior ported): progress to level 100
 * (or 200 for the dragons that start as an egg) and a progress bar, inserted below Hypixel's own progress lines. Pure.
 */
object PetExpTooltipRules {
    const val LEVEL_100_COMMON = 5_624_785
    const val LEVEL_100_LEGENDARY = 25_353_230
    const val LEVEL_200_LEGENDARY = 214_023_230

    // shortcut: the level 200 pets are listed by hand; SkyHanni reads max levels from its repo, add new ones here.
    private val LEVEL_200 = setOf("GOLDEN_DRAGON", "JADE_DRAGON", "ROSE_DRAGON")
    private val BELOW_LEGENDARY = setOf("COMMON", "UNCOMMON", "RARE", "EPIC")

    /** Dragons that start as an egg level up to 200. */
    @JvmStatic
    fun reaches200(type: String): Boolean = type in LEVEL_200

    class Pet(val type: String, val tier: String, val exp: Double)

    @JvmStatic
    fun readPetInfo(json: String?): Pet? {
        if (json.isNullOrEmpty()) return null
        return runCatching {
            val o = JsonParser.parseString(json).asJsonObject
            val exp = o.get("exp")?.asDouble ?: return null
            Pet(o.get("type")?.asString ?: "", o.get("tier")?.asString ?: "", Math.round(exp * 10) / 10.0)
        }.getOrNull()
    }

    /** Where the lines go: two below `MAX LEVEL`, else three below `Progress to Level`; null when neither is there. */
    @JvmStatic
    fun insertIndex(lines: List<String>): Int? {
        val max = lines.indexOfFirst { it.contains("MAX LEVEL") }
        if (max != -1) return max + 2
        val progress = lines.indexOfFirst { it.contains("Progress to Level") }
        if (progress != -1) return progress + 3
        return null
    }

    /** The three lines to insert, or empty once the pet is at its last level. */
    @JvmStatic
    fun lines(pet: Pet, itemName: String, dragonEgg: Boolean): List<String> {
        val level200 = reaches200(pet.type) && (!dragonEgg || pet.exp >= LEVEL_100_LEGENDARY)
        val maxLevel = if (level200) 200 else 100
        val maxXp = when {
            level200 -> LEVEL_200_LEGENDARY
            itemName.contains("Bingo") -> LEVEL_100_COMMON
            else -> LEVEL_100_LEGENDARY
        }
        val percentage = pet.exp / maxXp
        if (percentage >= 1) return emptyList()
        val legendaryColor = if (pet.tier in BELOW_LEGENDARY) "§6" else ""
        return listOf(
            "§7Progress to ${legendaryColor}Level $maxLevel: §e${percent(percentage)}",
            "${progressBar(percentage)} §e${separators(pet.exp)}§6/§e${DamageIndicatorRules.shortFormat(maxXp.toLong())}",
            " ",
        )
    }

    @JvmStatic
    fun percent(fraction: Double): String = DecimalFormat("0.00", DecimalFormatSymbols(Locale.ROOT)).format(fraction * 100) + "%"

    @JvmStatic
    fun separators(value: Double): String = DecimalFormat("#,##0.###", DecimalFormatSymbols(Locale.US)).format(value)

    /** Hypixel-style bar of 25 struck-through spaces, green up to [fraction] and white after it. */
    @JvmStatic
    fun progressBar(fraction: Double, steps: Int = 24): String {
        val out = StringBuilder("§5§o§2")
        var missing = false
        for (i in 0..steps) {
            if (i.toDouble() / steps >= fraction && !missing) {
                out.append("§f")
                missing = true
            }
            out.append("§l§m ")
        }
        return out.append("§r").toString()
    }
}
