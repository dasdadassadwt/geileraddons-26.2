package geiler.addons.client.farming

import geiler.addons.client.tree.ChatText
import java.util.Locale

/**
 * Crop milestones, after SkyHanni's `CropMilestonesApi` and `GardenCropMilestoneDisplay` (LGPL-2.1, behavior ported).
 * Tier sizes are SkyHanni-REPO `constants/Garden.json` `crop_milestones` (MIT, commit `a0b1a94`). Pure.
 */
object CropMilestones {
    /** SkyHanni's crops: display name, the farming tool id prefix, the menu/tab name. */
    enum class Crop(val cropName: String, val toolPrefix: String, val menuName: String = cropName) {
        WHEAT("Wheat", "THEORETICAL_HOE_WHEAT"),
        CARROT("Carrot", "THEORETICAL_HOE_CARROT"),
        POTATO("Potato", "THEORETICAL_HOE_POTATO"),
        NETHER_WART("Nether Wart", "THEORETICAL_HOE_WARTS"),
        PUMPKIN("Pumpkin", "PUMPKIN_DICER"),
        MELON("Melon Slice", "MELON_DICER", "Melon"),
        COCOA_BEANS("Cocoa Beans", "COCO_CHOPPER"),
        SUGAR_CANE("Sugar Cane", "THEORETICAL_HOE_CANE"),
        CACTUS("Cactus", "CACTUS_KNIFE"),
        MUSHROOM("Mushroom", "FUNGI_CUTTER"),
        SUNFLOWER("Sunflower", "THEORETICAL_HOE_SUNFLOWER"),
        MOONFLOWER("Moonflower", "THEORETICAL_HOE_SUNFLOWER"),
        WILD_ROSE("Wild Rose", "THEORETICAL_HOE_WILD_ROSE"),
        ;

        companion object {
            @JvmStatic
            fun byName(name: String): Crop? {
                val n = name.trim()
                if (n == "Red Mushroom" || n == "Brown Mushroom") return MUSHROOM
                return entries.firstOrNull { it.cropName.equals(n, true) || it.menuName.equals(n, true) || it.name.equals(n, true) }
            }

            /** The crop a farming tool farms; the sunflower hoe farms both flowers and gives [SUNFLOWER] here. */
            @JvmStatic
            fun byTool(skyblockId: String?): Crop? = if (skyblockId == null) null else entries.firstOrNull { skyblockId.startsWith(it.toolPrefix) }

            /** The crop of a broken block (`minecraft:wheat`), or null. */
            @JvmStatic
            fun byBlock(blockId: String): Crop? = when (blockId.removePrefix("minecraft:")) {
                "wheat" -> WHEAT
                "carrots" -> CARROT
                "potatoes" -> POTATO
                "nether_wart" -> NETHER_WART
                "pumpkin" -> PUMPKIN
                "melon" -> MELON
                "cocoa" -> COCOA_BEANS
                "sugar_cane" -> SUGAR_CANE
                "cactus" -> CACTUS
                "red_mushroom", "brown_mushroom" -> MUSHROOM
                "sunflower" -> SUNFLOWER
                "blue_orchid" -> MOONFLOWER
                "rose_bush" -> WILD_ROSE
                else -> null
            }
        }
    }

    private val TIERS: Map<Crop, IntArray> = mapOf(
        Crop.WHEAT to intArrayOf(30, 50, 80, 200, 350, 700, 1500, 2500, 3500, 5000, 6500, 8000, 10000, 20000, 35000, 50000, 75000, 100000, 175000, 250000, 325000, 400000, 500000, 650000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000),
        Crop.CARROT to intArrayOf(100, 150, 250, 500, 1000, 2000, 4500, 9000, 12000, 15000, 20000, 25000, 35000, 70000, 120000, 180000, 250000, 350000, 600000, 850000, 1100000, 1400000, 1800000, 2200000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000),
        Crop.POTATO to intArrayOf(100, 150, 250, 500, 1000, 2000, 4500, 9000, 12000, 15000, 20000, 25000, 35000, 70000, 120000, 180000, 250000, 350000, 600000, 850000, 1100000, 1400000, 1800000, 2200000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000, 2600000),
        Crop.MELON to intArrayOf(150, 250, 400, 1000, 1800, 3500, 7500, 12500, 17500, 25000, 32500, 40000, 50000, 100000, 175000, 250000, 375000, 500000, 875000, 1200000, 1600000, 2000000, 2500000, 3200000, 4000000, 4000000, 4000000, 4000000, 4000000, 4000000, 4000000, 4000000, 4000000, 4000000, 4000000, 4000000, 4000000, 4000000, 4000000, 4000000, 4000000, 4000000, 4000000, 4000000, 4000000, 4000000),
        Crop.PUMPKIN to intArrayOf(30, 50, 80, 200, 350, 700, 1500, 2500, 3500, 5000, 6500, 8000, 10000, 20000, 35000, 50000, 75000, 100000, 175000, 250000, 325000, 400000, 500000, 650000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000),
        Crop.SUGAR_CANE to intArrayOf(60, 100, 160, 400, 700, 1400, 3000, 5000, 7000, 10000, 13000, 16000, 20000, 40000, 70000, 100000, 150000, 200000, 350000, 500000, 650000, 800000, 1000000, 1300000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000),
        Crop.COCOA_BEANS to intArrayOf(90, 150, 250, 500, 1000, 2000, 4000, 7500, 10000, 15000, 20000, 25000, 30000, 50000, 100000, 150000, 200000, 300000, 500000, 750000, 1000000, 1300000, 1600000, 2000000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000),
        Crop.CACTUS to intArrayOf(60, 100, 160, 400, 700, 1400, 3000, 5000, 7000, 10000, 13000, 16000, 20000, 40000, 70000, 100000, 150000, 200000, 350000, 500000, 650000, 800000, 1000000, 1300000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000),
        Crop.MUSHROOM to intArrayOf(30, 50, 80, 200, 350, 700, 1500, 2500, 3500, 5000, 6500, 8000, 10000, 20000, 35000, 50000, 75000, 100000, 175000, 250000, 325000, 400000, 500000, 650000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000),
        Crop.NETHER_WART to intArrayOf(90, 150, 250, 500, 1000, 2000, 4000, 7500, 10000, 15000, 20000, 25000, 30000, 50000, 100000, 150000, 200000, 300000, 500000, 750000, 1000000, 1300000, 1600000, 2000000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000, 2400000),
        Crop.MOONFLOWER to intArrayOf(30, 50, 80, 200, 700, 700, 1500, 2500, 3500, 5000, 6500, 8000, 10000, 20000, 35000, 50000, 75000, 100000, 175000, 250000, 325000, 400000, 500000, 650000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000),
        Crop.SUNFLOWER to intArrayOf(30, 50, 80, 200, 350, 700, 1500, 2500, 3500, 5000, 6500, 8000, 10000, 20000, 35000, 50000, 75000, 100000, 175000, 250000, 325000, 400000, 500000, 650000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000, 800000),
        Crop.WILD_ROSE to intArrayOf(60, 100, 160, 400, 700, 1400, 3000, 5000, 7000, 10000, 13000, 16000, 20000, 40000, 70000, 100000, 150000, 200000, 350000, 500000, 650000, 800000, 1000000, 1300000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000, 1600000),
    )

    @JvmStatic
    fun tiers(crop: Crop): IntArray = TIERS.getValue(crop)

    @JvmStatic
    fun maxTier(): Int = TIERS.getValue(Crop.WHEAT).size

    @JvmStatic
    fun maxedAmount(crop: Crop): Long = tiers(crop).sumOf { it.toLong() }

    /** The tier a crop count reaches; past the table every further last-tier step is one overflow tier. */
    @JvmStatic
    fun tierFromCount(crop: Crop, count: Long): Int {
        val tiers = tiers(crop)
        val max = maxedAmount(crop)
        if (count < max) {
            var total = 0L
            for ((tier, size) in tiers.withIndex()) {
                total += size
                if (total >= count) return tier
            }
            return tiers.size
        }
        return tiers.size + ((count - max) / tiers.last()).toInt()
    }

    /** Crops needed for [tier] alone (tier 46 is its own size); overflow tiers repeat the last size. */
    @JvmStatic
    fun tierAmount(crop: Crop, tier: Int): Long {
        if (tier <= 0) return 0
        val tiers = tiers(crop)
        return tiers[minOf(tier - 1, tiers.size - 1)].toLong()
    }

    /** Crops from zero up to [tier]. */
    @JvmStatic
    fun totalForTier(crop: Crop, tier: Int): Long {
        if (tier <= 0) return 0
        val tiers = tiers(crop)
        var total = 0L
        for (i in 0 until minOf(tier, tiers.size)) total += tiers[i]
        if (tier > tiers.size) total += tiers.last().toLong() * (tier - tiers.size)
        return total
    }

    class Progress(val tier: Int, val nextTier: Int, val have: Long, val need: Long, val maxed: Boolean, val percent: Double)

    /**
     * SkyHanni's have/need: progress into the next tier, or with [toMaxTier] the counter against the maxed amount (below
     * tier 46 only). [overflow] keeps counting past 46; otherwise a maxed crop shows `MAXED`.
     */
    @JvmStatic
    fun progress(crop: Crop, count: Long, toMaxTier: Boolean, overflow: Boolean): Progress {
        val tier = tierFromCount(crop, count)
        val max = maxTier()
        val useMax = toMaxTier && tier < max
        val next = if (useMax) max else tier + 1
        val have = if (useMax) count else count - totalForTier(crop, tier)
        val need = if (useMax) maxedAmount(crop) else tierAmount(crop, tier + 1)
        val maxed = count >= maxedAmount(crop) && !overflow
        val intoTier = count - totalForTier(crop, tier)
        val percent = intoTier.toDouble() / tierAmount(crop, tier + 1)
        return Progress(tier, next, have, need, maxed, percent)
    }

    /** A Crop Milestones menu item: the crop from `Harvest Wheat on your Garden to` and the count from `Total: 36,967,397`. */
    @JvmStatic
    fun menuEntry(lore: List<String>): Pair<Crop, Long>? {
        var crop: Crop? = null
        var total: Long? = null
        for (raw in lore) {
            val line = ChatText.stripSection(raw).trim()
            HARVEST.matchEntire(line)?.let { crop = Crop.byName(it.groupValues[1]) }
            TOTAL.matchEntire(line)?.let { total = it.groupValues[1].replace(",", "").toLongOrNull() }
        }
        val c = crop ?: return null
        return c to (total ?: return null)
    }

    private val HARVEST = Regex("^Harvest (.+?) on .*")
    private val TOTAL = Regex("^Total: ([\\d,]+)$")
    const val MENU_TITLE = "Crop Milestones"

    /** SkyHanni's `Duration.format` with a largest unit: `Year` gives `1y 3d 4h 5m 6s`, `Minute` gives `90m 5s`. */
    @JvmStatic
    fun formatTime(seconds: Long, largestUnit: String): String {
        val units = listOf("Year" to 31_536_000L, "Day" to 86_400L, "Hour" to 3_600L, "Minute" to 60L, "Second" to 1L)
        val start = units.indexOfFirst { it.first == largestUnit }.coerceAtLeast(0)
        var left = seconds.coerceAtLeast(0)
        val out = ArrayList<String>()
        for ((name, size) in units.drop(start)) {
            val n = left / size
            left %= size
            if (n > 0) out.add("$n" + name.first().lowercaseChar())
        }
        return if (out.isEmpty()) "0s" else out.joinToString(" ")
    }

    @JvmStatic
    fun separators(value: Long): String = String.format(Locale.ROOT, "%,d", value)
}
