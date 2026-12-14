package geiler.addons.client.dungeon

import geiler.addons.client.dungeon.f7.AutoCroesusRules
import geiler.addons.client.dungeon.f7.CroesusRules
import geiler.addons.client.profit.ProfitRules
import geiler.addons.client.profit.ProfitText
import geiler.addons.client.tree.ChatText
import java.util.Locale
import kotlin.math.abs

/**
 * Pure Dungeon Profit Tracker rules: Croesus proximity, opened-chest chat block parsing, floor inference for
 * log imports, NEU item id normalization, and deterministic chest cost estimates.
 */
object DungeonProfitRules {
    const val CROESUS_X = -27.5
    const val CROESUS_Y = 119.0
    const val CROESUS_Z = 35.5
    const val DEFAULT_CROESUS_RADIUS = 5.0
    const val UNKNOWN_BUCKET = "UNKNOWN"
    const val KISMET_ID = "KISMET_FEATHER"
    const val CHEST_KEY_ID = "DUNGEON_CHEST_KEY"
    const val COUNTER_CHESTS = "chests"
    const val COUNTER_RUNS = "runs"
    const val COUNTER_RUN_MS = "runMs"
    const val COUNTER_KISMETS = "kismets"
    const val RUN_HISTORY_RETENTION_MS = 48L * 60L * 60L * 1000L
    const val MAX_RUN_RECORDS = 200

    const val MODE_ALL = "All"
    const val MODE_NORMAL = "Normal"
    const val MODE_MASTER = "Master"
    val FILTER_MODES = listOf(MODE_ALL, MODE_NORMAL, MODE_MASTER)

    const val FLOOR_AUTO = "Auto"
    const val FLOOR_ALL = "All"
    const val FLOOR_E = "E"
    val FILTER_FLOORS = listOf(FLOOR_AUTO, FLOOR_ALL, FLOOR_E, "1", "2", "3", "4", "5", "6", "7")

    private val CHEST_HEADER = Regex("""^\s*(WOOD|GOLD|DIAMOND|EMERALD|OBSIDIAN|BEDROCK) CHEST REWARDS\s*$""")
    private val FLOOR_BANNER = Regex("""^\s*(Master Mode )?The Catacombs - (Entrance|Floor ([IVX]+|\d+))\s*$""")
    private val RNG_METER_FLOOR = Regex(
        """^RNG METER! Reselected the .+ for Catacombs - Floor (\d+)( \(Master Mode\))?!""",
    )
    private val BOSS_DEFEAT_TIME = Regex(
        """^(?:☠\s*)?Defeated .+ in (?:(\d+)m\s*)?(\d+)s(?:\s*\(.*\))?$""",
        RegexOption.IGNORE_CASE,
    )
    private val CROESUS_FLOOR_LINE = Regex("""^(?:Master Mode )?(Entrance|Floor ([IVX]+|\d+))$""", RegexOption.IGNORE_CASE)
    private val CROESUS_COMPLETED_LINE = Regex("""^Completed:\s*(.+)$""", RegexOption.IGNORE_CASE)
    private val CROESUS_OPENED_LINE = Regex("""^(?:Opened Chest:\s*.+|No more chests to open!)$""", RegexOption.IGNORE_CASE)
    private val RELATIVE_AGE_UNIT = Regex("""(\d+)\s*(d(?:ays?)?|h(?:ours?|rs?)?|m(?:in(?:ute)?s?)?|s(?:ec(?:ond)?s?)?)\b""", RegexOption.IGNORE_CASE)
    private val ESSENCE = Regex("""^(\w+) Essence x([\d,]+)$""")
    private val SHARD = Regex("""^([A-Za-z' ]+) Shard(?: x([\d,]+))?$""")
    private val BOOK = Regex("""^Enchanted Book \((.+)\)$""")
    private val LOG_CHAT_LINE = Regex("""^\[(\d{2}:\d{2}:\d{2})\] \[[^]]+]: (?:\[System] )?\[CHAT](?: (.*))?$""")
    private val COST_LINE = Regex("""^([\d,]+) Coins$""")

    private val ULTIMATE_ENCHANTS = setOf(
        "SOUL_EATER", "COMBO", "LEGION", "ONE_FOR_ALL", "REND", "BANK", "SWARM",
        "LAST_STAND", "WISDOM", "NO_PAIN_NO_GAIN", "ULTIMATE_WISE", "ULTIMATE_JERRY",
    )

    private val NAME_TO_ID = mapOf(
        "RECOMBOBULATOR 3000" to "RECOMBOBULATOR_3000",
        "FUMING POTATO BOOK" to "FUMING_POTATO_BOOK",
        "HOT POTATO BOOK" to "HOT_POTATO_BOOK",
        "NECRON'S HANDLE" to "NECRON_HANDLE",
        "SHINY NECRON'S HANDLE" to "NECRON_HANDLE",
        "SHINY WITHER HELMET" to "WITHER_HELMET",
        "SHINY WITHER CHESTPLATE" to "WITHER_CHESTPLATE",
        "SHINY WITHER LEGGINGS" to "WITHER_LEGGINGS",
        "SHINY WITHER BOOTS" to "WITHER_BOOTS",
        "WITHER SHIELD" to "WITHER_SHIELD_SCROLL",
        "IMPLOSION" to "IMPLOSION_SCROLL",
        "SHADOW WARP" to "SHADOW_WARP_SCROLL",
        "GIANT'S SWORD" to "GIANTS_SWORD",
        "NECRON DYE" to "DYE_NECRON",
        "LIVID DYE" to "DYE_LIVID",
        "NECROMANCER'S BROOCH" to "NECROMANCER_BROOCH",
        "SPIRIT STONE" to "SPIRIT_DECOY",
        "WARPED STONE" to "AOTE_STONE",
        "STORM THE FISH" to "STORM_THE_FISH",
        "GOLDOR THE FISH" to "GOLDOR_THE_FISH",
        "MAXOR THE FISH" to "MAXOR_THE_FISH",
        "FIRST MASTER STAR" to "FIRST_MASTER_STAR",
        "SECOND MASTER STAR" to "SECOND_MASTER_STAR",
        "THIRD MASTER STAR" to "THIRD_MASTER_STAR",
        "FOURTH MASTER STAR" to "FOURTH_MASTER_STAR",
        "FIFTH MASTER STAR" to "FIFTH_MASTER_STAR",
        "DARK CLAYMORE" to "DARK_CLAYMORE",
        "AUTO RECOMBOBULATOR" to "AUTO_RECOMBOBULATOR",
        "WITHER BLOOD" to "WITHER_BLOOD",
        "WITHER CLOAK SWORD" to "WITHER_CLOAK",
        "PRECURSOR EYE" to "PRECURSOR_EYE",
        "PRECURSOR GEAR" to "PRECURSOR_GEAR",
        "SHADOW FURY" to "SHADOW_FURY",
        "LIVID DAGGER" to "LIVID_DAGGER",
        "LAST BREATH" to "LAST_BREATH",
        "SPIRIT WING" to "SPIRIT_WING",
        "SPIRIT BONE" to "SPIRIT_BONE",
        "SPIRIT BOW" to "ITEM_SPIRIT_BOW",
        "BONZO'S STAFF" to "BONZO_STAFF",
        "BONZO'S MASK" to "BONZO_MASK",
        "RED SCARF" to "RED_SCARF",
        "ADAPTIVE BELT" to "ADAPTIVE_BELT",
        "BALLOON SNAKE" to "BALLOON_SNAKE",
    )

    /** One parsed item line inside a `<TIER> CHEST REWARDS` chat block. */
    data class RewardItem(
        val displayName: String,
        val amount: Long,
        val isRare: Boolean,
        val isEssence: Boolean,
    )

    /** One complete opened-chest reward block from live chat or a log file. */
    data class ParsedChest(
        val tier: String,
        val items: List<RewardItem>,
    )

    /** Extracted timestamp and plain chat body from a Minecraft log line. */
    data class LogChat(
        val time: String,
        val text: String,
    )

    /** One completed dungeon run stored locally until matched to an opened chest (up to 48 hours). */
    class RunRecord @JvmOverloads constructor(
        var id: String = "",
        var floor: String = "",
        var finishedAtMs: Long = 0L,
        var durationMs: Long = 0L,
        var matched: Boolean = false,
    )

    /** Disk-persisted container of recent completed runs for Croesus chest matching across restarts. */
    class RunHistory {
        var runs: ArrayList<RunRecord> = ArrayList()
    }

    /** Metadata parsed from a clicked player head in the Croesus menu. */
    data class CroesusRunMeta(
        val floor: DungeonFloor,
        val approxAgeMs: Long?,
        val alreadyOpened: Boolean,
    )

    @JvmStatic
    fun isNearCroesus(x: Double, y: Double, z: Double, radius: Double): Boolean {
        val clamped = radius.coerceAtLeast(0.0)
        val dx = x - CROESUS_X
        val dy = y - CROESUS_Y
        val dz = z - CROESUS_Z
        return dx * dx + dy * dy + dz * dz <= clamped * clamped
    }

    @JvmStatic
    fun shouldShow(
        enabled: Boolean,
        inDungeon: Boolean,
        onDungeonHub: Boolean,
        nearCroesus: Boolean,
        inChestMenu: Boolean,
    ): Boolean = enabled && (inDungeon || (onDungeonHub && nearCroesus) || inChestMenu)

    @JvmStatic
    fun isChestScreenTitle(title: String?): Boolean =
        title != null && (CroesusRules.isCroesusMenu(title) || CroesusRules.isChestPreview(title) || CroesusRules.isOpenedChest(title))

    @JvmStatic
    fun floorFromPreviewTitle(title: String?): DungeonFloor? =
        title?.let { AutoCroesusRules.floorCode(it) }?.let { DungeonFloor.parse(it) }

    @JvmStatic
    fun bucketKey(floor: DungeonFloor?): String = floor?.name ?: UNKNOWN_BUCKET

    @JvmStatic
    fun bucketTitle(floor: DungeonFloor?): String =
        if (floor == null) "Dungeon Chests" else "${floor.displayName()} Dungeons"

    @JvmStatic
    fun bucketTitleFromKey(key: String): String =
        DungeonFloor.parse(key)?.let(::bucketTitle) ?: "Dungeon Chests"

    @JvmStatic
    fun isKismetLine(plain: String): Boolean = plain.trim() == "You used a Kismet Feather!"

    /** Parses Hypixel's boss-defeat duration line (`☠ Defeated Scarf in 01m 32s`) as a fallback when splits missed entry. */
    @JvmStatic
    fun parseBossDefeatDurationMs(plain: String): Long? {
        val match = BOSS_DEFEAT_TIME.matchEntire(plain.trim()) ?: return null
        val mins = match.groupValues[1].takeIf { it.isNotEmpty() }?.toLongOrNull() ?: 0L
        val secs = match.groupValues[2].toLongOrNull() ?: return null
        val totalMs = (mins * 60L + secs) * 1000L
        return if (totalMs > 0L) totalMs else null
    }

    /** Parses relative durations from Croesus menu lore (`14 minutes ago`, `2 hours ago`, `1d 3h ago`, `Just now`). */
    @JvmStatic
    fun parseRelativeAgeMs(text: String): Long? {
        val cleaned = ChatText.stripSection(text).trim().lowercase(Locale.ROOT)
        if (cleaned.isEmpty()) return null
        if (cleaned.contains("just now") || cleaned.contains("<1m") || cleaned.contains("< 1m") ||
            cleaned.contains("<1 minute") || cleaned.contains("< 1 minute")
        ) {
            return 30_000L
        }
        var totalMs = 0L
        var matchedAny = false
        for (m in RELATIVE_AGE_UNIT.findAll(cleaned)) {
            val value = m.groupValues[1].toLongOrNull() ?: continue
            val unit = m.groupValues[2].firstOrNull() ?: continue
            val mult = when (unit) {
                'd' -> 86_400_000L
                'h' -> 3_600_000L
                'm' -> 60_000L
                's' -> 1_000L
                else -> 0L
            }
            if (mult > 0L) {
                totalMs += value * mult
                matchedAny = true
            }
        }
        return if (matchedAny) totalMs else null
    }

    /** Parses a Croesus menu run head's display name and lore into its floor, approximate age, and opened state. */
    @JvmStatic
    fun parseCroesusRunHead(itemName: String?, lore: List<String>): CroesusRunMeta? {
        if (itemName == null) return null
        val cleanName = ChatText.stripSection(itemName).trim()
        val master = when (cleanName) {
            "Master Mode The Catacombs" -> true
            "The Catacombs" -> false
            else -> return null
        }
        var floor: DungeonFloor? = null
        var approxAgeMs: Long? = null
        var alreadyOpened = false
        for (rawLine in lore) {
            val line = ChatText.stripSection(rawLine).trim()
            if (line.isEmpty()) continue
            if (floor == null) {
                CROESUS_FLOOR_LINE.matchEntire(line)?.let { m ->
                    val part = m.groupValues[1]
                    floor = if (part.equals("Entrance", ignoreCase = true)) {
                        DungeonFloor.ENTRANCE
                    } else {
                        val num = DungeonFloor.romanFloor(m.groupValues[2])
                        if (num in 1..7) DungeonFloor.parse((if (master) "M" else "F") + num) else null
                    }
                }
            }
            if (approxAgeMs == null) {
                val completedMatch = CROESUS_COMPLETED_LINE.matchEntire(line)
                if (completedMatch != null) {
                    approxAgeMs = parseRelativeAgeMs(completedMatch.groupValues[1])
                } else if (line.endsWith("ago", ignoreCase = true)) {
                    approxAgeMs = parseRelativeAgeMs(line)
                }
            }
            if (CROESUS_OPENED_LINE.matches(line)) {
                alreadyOpened = true
            }
        }
        val resolvedFloor = floor ?: return null
        return CroesusRunMeta(resolvedFloor, approxAgeMs, alreadyOpened)
    }

    /** Drops runs older than Croesus's 48h window and bounds the list to [MAX_RUN_RECORDS]. */
    @JvmStatic
    fun pruneRuns(runs: MutableList<RunRecord>, nowMs: Long) {
        runs.removeIf { it.durationMs <= 0L || (nowMs > 0L && nowMs - it.finishedAtMs > RUN_HISTORY_RETENTION_MS) }
        while (runs.size > MAX_RUN_RECORDS) {
            runs.removeAt(0)
        }
    }

    /**
     * Picks the best unmatched completed run on [floor] for an opened chest. When [approxFinishedAtMs] is available
     * (from Croesus's `Completed: ... ago` line), picks the closest finish time; otherwise picks the newest unmatched run.
     */
    @JvmStatic
    fun matchRun(runs: List<RunRecord>, floor: DungeonFloor, approxFinishedAtMs: Long?): RunRecord? {
        val candidates = runs.filter { !it.matched && it.floor == floor.name && it.durationMs > 0L }
        if (candidates.isEmpty()) return null
        if (approxFinishedAtMs == null) {
            return candidates.maxByOrNull { it.finishedAtMs }
        }
        return candidates.minWithOrNull(
            compareBy<RunRecord> { abs(it.finishedAtMs - approxFinishedAtMs) }.thenByDescending { it.finishedAtMs },
        )
    }

    /** Normalizes the (mode, floor) filter pair; Entrance forces Normal mode since Master Entrance does not exist. */
    @JvmStatic
    fun normalizeFilter(mode: String?, floorFilter: String?): Pair<String, String> {
        val cleanFloor = if (floorFilter in FILTER_FLOORS) floorFilter!! else FLOOR_AUTO
        var cleanMode = if (mode in FILTER_MODES) mode!! else MODE_ALL
        if (cleanFloor == FLOOR_E && cleanMode == MODE_MASTER) cleanMode = MODE_NORMAL
        return cleanMode to cleanFloor
    }

    /** Whether a stored floor bucket key (`M7`, `F5`, `ENTRANCE`, `UNKNOWN`) belongs in the active filter view. */
    @JvmStatic
    fun bucketMatchesFilter(
        bucketKey: String,
        mode: String,
        floorFilter: String,
        activeFloor: DungeonFloor?,
    ): Boolean {
        val (cleanMode, cleanFloor) = normalizeFilter(mode, floorFilter)
        if (cleanFloor == FLOOR_AUTO) {
            return activeFloor == null || bucketKey == activeFloor.name
        }
        if (bucketKey == UNKNOWN_BUCKET) {
            return cleanMode == MODE_ALL && cleanFloor == FLOOR_ALL
        }
        val floor = DungeonFloor.parse(bucketKey) ?: return false
        val modeOk = when (cleanMode) {
            MODE_MASTER -> floor.master()
            MODE_NORMAL -> !floor.master()
            else -> true
        }
        if (!modeOk) return false
        return when (cleanFloor) {
            FLOOR_ALL -> true
            FLOOR_E -> floor == DungeonFloor.ENTRANCE
            else -> floor.number() == cleanFloor.toIntOrNull()
        }
    }

    /** Human-readable panel header for the selected filter combination. */
    @JvmStatic
    fun filterTitle(mode: String, floorFilter: String, activeFloor: DungeonFloor?): String {
        val (cleanMode, cleanFloor) = normalizeFilter(mode, floorFilter)
        if (cleanFloor == FLOOR_AUTO) {
            return activeFloor?.let(::bucketTitle) ?: "All Dungeons"
        }
        if (cleanFloor == FLOOR_ALL) {
            return when (cleanMode) {
                MODE_MASTER -> "Master Dungeons"
                MODE_NORMAL -> "Normal Dungeons"
                else -> "All Dungeons"
            }
        }
        if (cleanFloor == FLOOR_E) return "Entrance Dungeons"
        return when (cleanMode) {
            MODE_MASTER -> "M$cleanFloor Dungeons"
            MODE_NORMAL -> "F$cleanFloor Dungeons"
            else -> "F$cleanFloor + M$cleanFloor Dungeons"
        }
    }

    /**
     * Aggregates all floor buckets in [data] matching `(mode, floorFilter)` into a single summed [ProfitRules.Bucket]
     * with combined item counts, costs, matched run time, runs, chests, and kismets.
     */
    @JvmStatic
    fun aggregateBuckets(
        data: ProfitRules.Data,
        mode: String,
        floorFilter: String,
        activeFloor: DungeonFloor?,
    ): ProfitRules.Bucket {
        val out = ProfitRules.Bucket()
        out.name = filterTitle(mode, floorFilter, activeFloor)
        for ((key, bucket) in data.buckets) {
            if (!bucketMatchesFilter(key, mode, floorFilter, activeFloor)) continue
            for ((id, amount) in bucket.items) out.items.merge(id, amount, Long::plus)
            for ((id, amount) in bucket.used) out.used.merge(id, amount, Long::plus)
            for ((counter, amount) in bucket.counters) out.counters.merge(counter, amount, Double::plus)
            out.spent += bucket.spent
            out.activeMs += bucket.activeMs
        }
        return out
    }

    /** Compact average run time text (`5m 38s`, `48s`), or empty when no matched runs exist. */
    @JvmStatic
    fun formatAvgRunTime(totalRunMs: Long, runs: Long): String {
        if (runs <= 0L || totalRunMs <= 0L) return ""
        val avgSec = (totalRunMs / runs) / 1000L
        val mins = avgSec / 60L
        val secs = avgSec % 60L
        return if (mins > 0L) String.format(Locale.ROOT, "%dm %02ds", mins, secs) else "${secs}s"
    }

    @JvmStatic
    fun parseLogChatLine(rawLine: String): LogChat? {
        val match = LOG_CHAT_LINE.matchEntire(rawLine) ?: return null
        val body = ChatText.stripSection(match.groupValues[2])
        return LogChat(match.groupValues[1], body)
    }

    @JvmStatic
    fun parseFloorBanner(plain: String): DungeonFloor? {
        val match = FLOOR_BANNER.matchEntire(plain) ?: return null
        val master = match.groupValues[1].isNotEmpty()
        val floorPart = match.groupValues[2]
        if (floorPart.equals("Entrance", ignoreCase = true)) return DungeonFloor.ENTRANCE
        val num = DungeonFloor.romanFloor(match.groupValues[3])
        if (num !in 1..7) return null
        return DungeonFloor.parse((if (master) "M" else "F") + num)
    }

    @JvmStatic
    fun parseRngMeterFloor(plain: String): DungeonFloor? {
        val match = RNG_METER_FLOOR.find(plain.trim()) ?: return null
        val num = match.groupValues[1].toIntOrNull() ?: return null
        if (num !in 1..7) return null
        val master = match.groupValues[2].isNotEmpty()
        return DungeonFloor.parse((if (master) "M" else "F") + num)
    }

    @JvmStatic
    fun parseCostFromLore(lore: List<String>): Long {
        var cost = 0L
        for (line in lore) {
            val plain = ChatText.stripSection(line).trim()
            COST_LINE.matchEntire(plain)?.groupValues?.get(1)?.replace(",", "")?.toLongOrNull()?.let { cost += it }
        }
        return cost
    }

    @JvmStatic
    fun usesKeyFromLore(lore: List<String>): Boolean =
        lore.any { ChatText.stripSection(it).contains("Dungeon Chest Key", ignoreCase = true) }

    @JvmStatic
    fun chestTierFromOpenedTitle(title: String?): String? {
        if (title == null || !CroesusRules.isOpenedChest(title)) return null
        return title.trim().substringBefore(' ').uppercase(Locale.ROOT)
    }

    /** Parses one indented line from a chest rewards block, or null if blank/invalid. */
    @JvmStatic
    fun parseRewardLine(line: String): RewardItem? {
        var text = line.trim()
        if (text.isEmpty()) return null
        var rare = false
        if (text.startsWith("RARE REWARD! ")) {
            rare = true
            text = text.removePrefix("RARE REWARD! ").trim()
        }
        if (text.isEmpty()) return null
        ESSENCE.matchEntire(text)?.let { m ->
            val type = m.groupValues[1]
            val qty = m.groupValues[2].replace(",", "").toLongOrNull() ?: return null
            return RewardItem("$type Essence", qty, rare, true)
        }
        SHARD.matchEntire(text)?.let { m ->
            val name = m.groupValues[1].trim()
            val qty = m.groupValues[2].takeIf { it.isNotEmpty() }?.replace(",", "")?.toLongOrNull() ?: 1L
            return RewardItem("$name Shard", qty, rare, false)
        }
        val reward = ProfitText.reward(text) ?: return null
        return RewardItem(reward.name, reward.amount, rare, false)
    }

    /**
     * Resolves a reward display name to a canonical NEU/Bazaar item id without requiring the live item list.
     * Callers with access to `ProfitItems.id` can try that first and fall back here.
     */
    @JvmStatic
    fun fallbackItemId(displayName: String): String? {
        val trimmed = displayName.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.endsWith(" Essence", ignoreCase = true)) {
            val type = trimmed.substring(0, trimmed.length - " Essence".length).trim().uppercase(Locale.ROOT)
            if (type.isNotEmpty()) return "ESSENCE_$type"
        }
        if (trimmed.endsWith(" Shard", ignoreCase = true)) {
            val shard = trimmed.substring(0, trimmed.length - " Shard".length).trim()
                .uppercase(Locale.ROOT).replace("'", "").replace(" ", "_")
            if (shard.isNotEmpty()) return "SHARD_$shard"
        }
        val bookBody = BOOK.matchEntire(trimmed)?.groupValues?.get(1) ?: trimmed
        ProfitText.bookName(bookBody)?.let { (enchant, level) ->
            val prefix = if (enchant in ULTIMATE_ENCHANTS && !enchant.startsWith("ULTIMATE_")) "ULTIMATE_" else ""
            return "$prefix$enchant;$level"
        }
        val upper = trimmed.uppercase(Locale.ROOT)
        NAME_TO_ID[upper]?.let { return it }
        return upper.replace("'", "").replace(" -", "").replace("-", "_").replace(" ", "_")
    }

    /** Infers the Catacombs floor from unambiguous floor-specific drops when no explicit floor cue was seen. */
    @JvmStatic
    fun inferFloorFromItems(items: List<RewardItem>, preferMaster: Boolean): DungeonFloor? {
        var floorNum = 0
        var forcedMaster = false
        for (item in items) {
            val n = item.displayName.uppercase(Locale.ROOT)
            when {
                n == "FIFTH MASTER STAR" || n == "DARK CLAYMORE" || n == "APEX DRAGON SHARD" || n == "POWER DRAGON SHARD" -> {
                    floorNum = 7; forcedMaster = true
                }
                n == "FOURTH MASTER STAR" -> { floorNum = 6; forcedMaster = true }
                n == "THIRD MASTER STAR" -> { floorNum = 5; forcedMaster = true }
                n == "SECOND MASTER STAR" -> { floorNum = 4; forcedMaster = true }
                n == "FIRST MASTER STAR" -> { floorNum = 3; forcedMaster = true }
                n == "NECRON'S HANDLE" || n == "SHINY NECRON'S HANDLE" || n == "SHADOW WARP" || n == "IMPLOSION" ||
                    n == "WITHER SHIELD" || n == "WITHER CHESTPLATE" || n == "WITHER LEGGINGS" || n == "WITHER HELMET" ||
                    n == "WITHER BOOTS" || n == "WITHER CATALYST" || n == "WITHER BLOOD" || n == "AUTO RECOMBOBULATOR" ||
                    n == "NECRON DYE" || n == "STORM THE FISH" || n == "GOLDOR THE FISH" || n == "MAXOR THE FISH" -> floorNum = 7
                n == "GIANT'S SWORD" || n == "PRECURSOR EYE" || n == "NECROMANCER LORD CHESTPLATE" ||
                    n == "NECROMANCER LORD LEGGINGS" || n == "NECROMANCER LORD BOOTS" || n == "NECROMANCER LORD HELMET" ||
                    n == "NECROMANCER'S BROOCH" || n == "SUMMONING RING" || n == "FEL SKULL" || n == "GIANT TOOTH" ||
                    n == "SADAN SHARD" -> floorNum = 6
                n == "SHADOW FURY" || n == "LIVID DAGGER" || n == "LAST BREATH" || n == "SHADOW ASSASSIN CHESTPLATE" ||
                    n == "SHADOW ASSASSIN LEGGINGS" || n == "SHADOW ASSASSIN BOOTS" || n == "SHADOW ASSASSIN HELMET" ||
                    n == "LIVID DYE" || n == "WARPED STONE" || n == "LIVID SHARD" -> floorNum = 5
                n == "SPIRIT WING" || n == "SPIRIT BONE" || n == "SPIRIT BOW" || n == "SPIRIT BOOTS" ||
                    n == "SPIRIT SWORD" || n == "SPIRIT STONE" || n == "THORN SHARD" -> floorNum = 4
                n == "ADAPTIVE CHESTPLATE" || n == "ADAPTIVE LEGGINGS" || n == "ADAPTIVE BOOTS" ||
                    n == "ADAPTIVE HELMET" || n == "ADAPTIVE BLADE" || n == "PROFESSOR SHARD" -> floorNum = 3
                n == "SCARF SHARD" || n == "SCARF'S STUDIES" || n == "ADAPTIVE BELT" || n == "RED SCARF" -> floorNum = 2
                n == "BONZO SHARD" || n == "BONZO'S STAFF" || n == "BONZO'S MASK" || n == "BALLOON SNAKE" -> floorNum = 1
            }
            if (forcedMaster) break
        }
        if (floorNum !in 1..7) return null
        val master = forcedMaster || preferMaster
        return DungeonFloor.parse((if (master) "M" else "F") + floorNum)
    }

    /**
     * Conservative deterministic chest-open cost estimate used only when importing historical logs (live tracking
     * reads the exact coin cost directly from the chest menu).
     */
    @JvmStatic
    fun estimateChestCost(floor: DungeonFloor?, tier: String, items: List<RewardItem>): Long {
        val upperTier = tier.uppercase(Locale.ROOT)
        if (upperTier == "WOOD") return 0L
        val master = floor?.master() == true
        val num = floor?.number() ?: 0
        var cost = when (upperTier) {
            "GOLD" -> if (master) 100_000L else 50_000L
            "DIAMOND" -> if (master) 250_000L else 100_000L
            "EMERALD" -> if (master) 500_000L else 250_000L
            "OBSIDIAN" -> if (master) 1_000_000L else 500_000L
            "BEDROCK" -> if (master || num >= 7) 2_000_000L else 1_000_000L
            else -> 0L
        }
        for (item in items) {
            val n = item.displayName.uppercase(Locale.ROOT)
            cost += when (n) {
                "NECRON'S HANDLE", "SHINY NECRON'S HANDLE" -> 100_000_000L
                "DARK CLAYMORE" -> 150_000_000L
                "SHADOW WARP", "IMPLOSION", "WITHER SHIELD" -> 50_000_000L
                "GIANT'S SWORD" -> 25_000_000L
                "SHADOW FURY" -> 15_000_000L
                "FIFTH MASTER STAR" -> 10_000_000L
                "FOURTH MASTER STAR" -> 9_000_000L
                "THIRD MASTER STAR" -> 8_000_000L
                "SECOND MASTER STAR" -> 7_000_000L
                "FIRST MASTER STAR" -> 5_000_000L
                "RECOMBOBULATOR 3000" -> 5_000_000L
                "FUMING POTATO BOOK" -> 1_000_000L
                "WITHER CHESTPLATE", "SHINY WITHER CHESTPLATE" -> 10_000_000L
                "WITHER LEGGINGS", "SHINY WITHER LEGGINGS" -> 6_000_000L
                "WITHER HELMET", "SHINY WITHER HELMET", "WITHER BOOTS", "SHINY WITHER BOOTS" -> 4_000_000L
                "PRECURSOR EYE" -> 30_000_000L
                "SUMMONING RING" -> 12_000_000L
                "SHADOW ASSASSIN CHESTPLATE" -> 6_000_000L
                "LIVID DAGGER" -> 7_000_000L
                "LAST BREATH" -> 4_000_000L
                "SPIRIT BOW" -> 6_000_000L
                "SPIRIT WING", "SPIRIT BONE" -> 2_000_000L
                "BONZO'S STAFF" -> 2_000_000L
                else -> 0L
            }
        }
        return cost
    }

    /** Stateful parser collecting one `<TIER> CHEST REWARDS` chat block at a time (ends on blank or non-indented line). */
    class ChestBlock {
        private var tier: String? = null
        private val items = ArrayList<RewardItem>()

        fun isOpen(): Boolean = tier != null

        /** Offers one plain (untrimmed) chat line; returns the completed [ParsedChest] when the block closes, else null. */
        fun offer(plain: String): ParsedChest? {
            val header = CHEST_HEADER.matchEntire(plain)
            if (header != null) {
                val previous = flush()
                tier = header.groupValues[1]
                items.clear()
                return previous
            }
            if (tier == null) return null
            if (plain.startsWith("    ") && plain.trim().isNotEmpty()) {
                parseRewardLine(plain)?.let(items::add)
                if (items.size >= MAX_ITEMS_PER_CHEST) return flush()
                return null
            }
            return flush()
        }

        fun flush(): ParsedChest? {
            val openTier = tier ?: return null
            tier = null
            if (items.isEmpty()) return null
            val out = ParsedChest(openTier, items.toList())
            items.clear()
            return out
        }

        fun reset() {
            tier = null
            items.clear()
        }

        private companion object {
            const val MAX_ITEMS_PER_CHEST = 32
        }
    }
}
