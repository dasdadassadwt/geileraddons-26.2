package geiler.addons.client.farming

import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.scoreboard.ScoreboardSnapshotCapture
import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.PlayerAlerts
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.item.ItemStack

/**
 * The one pest core for the Garden (after SkyHanni's `PestApi` and `GardenPlotApi`): pests per plot by plot *name*
 * (names learned from Configure Plots), reconciled with the scoreboard total, the Pests widget and pest kills. Saved per
 * profile in [GardenProfileStore]. Pest Finder, Pest Spawn and the macro plot conditions read it. Client thread only.
 */
object PestApi {
    const val NO_PESTS = "There are not any Pests on your Garden right now! Keep farming!"
    const val OPEN_MENU = "§cOpen Plot Management Menu to load plot names and pest locations!"
    const val MAX_PESTS = 8

    private val gardenLine = Regex("(?i)^the garden(?:\\s+x(\\d{1,4}))?$")
    private val plotLine = Regex("(?i)^plot\\s*-\\s*(.+?)(?:\\s+x(\\d{1,3}))?$")
    private val leadingSymbols = Regex("^[^A-Za-z]+")
    private val spaces = Regex("\\s+")
    private val trapRelease = Regex("^You released all Pests from Trap #\\d+!$")
    private const val TRAP_LOOT_MS = 30_000L
    private const val FIX_DELAY_MS = 2_000L
    private const val FIRST_CHECK_MS = 5_000L

    /** Hypixel's line for emptying a pest trap; the loot lines after it look like pest kills. */
    @JvmStatic
    fun isTrapRelease(plain: String): Boolean = trapRelease.matches(plain.trim())

    @JvmStatic
    fun pluralize(count: Int, word: String): String = if (count == 1) word else word + "s"

    /** Pest Spawn's title and compact chat line. */
    @JvmStatic
    fun spawnText(amount: Int, plotName: String): String = "§e$amount §a${pluralize(amount, "Pest")} Spawned in §b$plotName§a!"

    @JvmStatic
    fun tpName(plotName: String): String = if (plotName == "The Barn") "barn" else plotName

    /** Hypixel's pest spawn sound (SkyHanni `isPestSpawnSound`). */
    @JvmStatic
    fun isSpawnSound(soundId: String, volume: Float, pitch: Float, distance: Double): Boolean =
        soundId == "minecraft:block.note_block.bass" && distance < 15.0 && volume == 1.0f && pitch == 1.4920635f

    /** Pest Finder's display rows. */
    @JvmStatic
    fun finderRows(state: State): List<String> = buildList {
        add("§6Total pests: §e${state.total}§6/§e$MAX_PESTS")
        for (id in state.infested()) {
            val pests = state.pests(id)
            val number = if (state.inaccurate(id)) "1+?" else "$pests"
            add("§e$number §c${pluralize(pests, "pest")} §7in §b${state.name(id)}")
        }
        if (state.infested().isEmpty() && state.total != 0) {
            add("§e${state.total} §6Bugged pests!")
            add("§cTry opening your plots menu")
            add("§cor enable Pests Widget in §e/widget.")
        }
    }

    val SPRAY_TYPES = listOf("Compost", "Plant Matter", "Dung", "Honey Jar", "Tasty Cheese", "Jelly", "Moondew")
    const val WASHER = "SPLASH! Your Garden was cleared of all active Sprayonator effects!"
    private val sprayed = Regex("^SPRAYONATOR! You sprayed Plot - (.+) with (?:\\d+ )?(.+)!$")

    /** The plot name and spray of a Sprayonator chat line, or null. */
    @JvmStatic
    fun parseSprayed(plain: String): Pair<String, String>? =
        sprayed.matchEntire(plain.trim())?.let { m -> (m.groupValues[1] to m.groupValues[2]).takeIf { it.second in SPRAY_TYPES } }

    /** Spray duration by Sprayonator (SkyHanni `SprayonatorType`); a plain Sprayonator when unknown. */
    @JvmStatic
    fun sprayMinutes(sprayonatorId: String?): Int = when (sprayonatorId) {
        "JUICY_SPRAYONATOR" -> 45
        "SALTY_SPRAYONATOR" -> 60
        else -> 30
    }

    @JvmStatic
    fun isSprayonator(id: String?): Boolean = id == "SPRAYONATOR" || id == "JUICY_SPRAYONATOR" || id == "SALTY_SPRAYONATOR"

    /** "a, b and c" with each name colored and the separators in [separator]. */
    @JvmStatic
    fun commaList(items: List<String>, separator: String): String = when (items.size) {
        0 -> ""
        1 -> items[0]
        else -> items.dropLast(1).joinToString("$separator, ") + "$separator and " + items.last()
    }

    /** SkyHanni's spray expiry chat line. */
    @JvmStatic
    fun expiredText(plotNames: List<String>, wasAway: Boolean): String {
        val start = if (wasAway) "§7While you were away, your" else "§7Your"
        return "$start ${pluralize(plotNames.size, "spray")} on §aPlot §7- ${commaList(plotNames.map { "§b$it" }, "§7")} §7expired."
    }

    private val bonusChance = Regex("Bonus Pest Chance: \\D*([\\d,.]+)")

    /** SkyHanni's Bonus Chance line from a raw Stats widget row (`§m` marks it inactive), or null. */
    @JvmStatic
    fun bonusChanceText(rawRow: String, compact: Boolean): String? {
        val plain = ChatText.stripForMatch(rawRow)
        val amount = bonusChance.find(plain)?.groupValues?.get(1)?.replace(",", "") ?: return null
        val disabled = rawRow.contains("§m")
        val number = amount.toDoubleOrNull()?.toInt() ?: return null
        return buildString {
            append(if (compact) "§2 BPC " else "§2 Bonus Pest Chance ")
            append(if (disabled) "§c§m" else "§f")
            append("$number%")
            if (disabled && !compact) append("§r §cDISABLED")
        }
    }

    private val trapsPlaced = Regex("Pest Traps: (\\d+)/(\\d+)")
    private val fullTraps = Regex("Full Traps: (.+)")
    private val noBait = Regex("No Bait: (.+)")

    /** Pest trap widget state (SkyHanni `PestTrapApi`). */
    data class Traps(val placed: Int?, val max: Int, val full: Set<Int>, val noBait: Set<Int>)

    private fun trapSet(text: String): Set<Int> = text.replace("#", "").split(",").mapNotNull { it.trim().toIntOrNull() }.toSet()

    @JvmStatic
    fun readTraps(rows: List<String>, previousMax: Int): Traps {
        var placed: Int? = null
        var max = previousMax
        var full = emptySet<Int>()
        var bait = emptySet<Int>()
        for (raw in rows) {
            val line = ChatText.stripForMatch(raw).trim()
            trapsPlaced.find(line)?.let { placed = it.groupValues[1].toInt(); max = it.groupValues[2].toInt() }
            fullTraps.find(line)?.let { full = trapSet(it.groupValues[1]) }
            noBait.find(line)?.let { bait = trapSet(it.groupValues[1]) }
        }
        return Traps(placed, max, full, bait)
    }

    /** The active trap warnings in SkyHanni's order and wording, filtered by the enabled kinds (full, no bait, unplaced). */
    @JvmStatic
    fun trapWarnings(t: Traps, full: Boolean, bait: Boolean, unplaced: Boolean): List<String> = buildList {
        val placed = t.placed ?: t.max
        if (unplaced && placed < t.max) {
            add("§aUnplaced ${pluralize(t.max - placed, "Trap")}: §c$placed§4/§c${t.max} §a${pluralize(placed, "Trap")} Placed")
        }
        if (full && t.full.isNotEmpty()) add("§cFull ${pluralize(t.full.size, "Trap")}: §f${t.full.joinToString("§7, ") { "§a#$it" }}")
        if (bait && t.noBait.isNotEmpty()) add("§cNo Bait ${pluralize(t.noBait.size, "Trap")}: §f${t.noBait.joinToString("§7, ") { "§a#$it" }}")
    }

    /** Vinyl to (pest, crop) after SkyHanni's `PestType`. */
    @JvmField
    val VINYLS: Map<String, Pair<String, String>> = linkedMapOf(
        "Pretty Fly" to ("Fly" to "Wheat"),
        "Cricket Choir" to ("Cricket" to "Carrot"),
        "Cicada Symphony" to ("Locust" to "Potato"),
        "Rodent Revolution" to ("Rat" to "Pumpkin"),
        "Buzzin' Beats" to ("Mosquito" to "Sugar Cane"),
        "Earthworm Ensemble" to ("Earthworm" to "Melon"),
        "DynaMITES" to ("Mite" to "Cactus"),
        "Wings of Harmony" to ("Moth" to "Cocoa Beans"),
        "Slow and Groovy" to ("Slug" to "Mushroom"),
        "Not Just a Pest" to ("Beetle" to "Nether Wart"),
        "Firefly in the Hole" to ("Firefly" to "Moonflower"),
        "Imagine Dragonflies" to ("Dragonfly" to "Sunflower"),
        "Pray For Me" to ("Praying Mantis" to "Wild Rose"),
    )
    private val nowPlaying = Regex("^Now Playing: (.+?)(?: \\(.*\\))?$")

    /** The vinyl from a "Now Playing:" lore line: a name, "" for none, or null when the line is not there. */
    @JvmStatic
    fun playingVinyl(lore: List<String>): String? {
        for (raw in lore) {
            val m = nowPlaying.matchEntire(ChatText.stripForMatch(raw).trim()) ?: continue
            val name = m.groupValues[1].trim()
            return if (name in VINYLS) name else ""
        }
        return null
    }

    /** Mantid: how many pest kills expire with the first one (within [groupSeconds]), from sorted expiry times. */
    @JvmStatic
    fun mantidGroup(expiries: List<Long>, groupSeconds: Int): Int {
        val first = expiries.firstOrNull() ?: return 0
        return expiries.count { it - first < groupSeconds * 1000L }
    }

    /** Pest state of one profile's Garden; pure so the checks can drive it. */
    class State(val garden: GardenProfileStore.Garden) {
        val ids: List<Int> = GardenPlotGrid.plots().map { it.id }

        var total: Int
            get() = garden.scoreboardPests
            set(value) { garden.scoreboardPests = value }

        /** SkyHanni names an unknown plot by its id; the barn spawn line says "The Barn". */
        fun name(id: Int): String = garden.plotNames[id] ?: if (id == 0) "The Barn" else "$id"
        fun byName(name: String): Int? = ids.firstOrNull { name(it) == name }
        fun pests(id: Int): Int = garden.plotPests[id] ?: 0
        fun inaccurate(id: Int): Boolean = id in garden.plotPestsUnknown

        fun set(id: Int, pests: Int, inaccurate: Boolean) {
            if (pests == 0) garden.plotPests.remove(id) else garden.plotPests[id] = pests
            if (inaccurate) garden.plotPestsUnknown.add(id) else garden.plotPestsUnknown.remove(id)
        }

        fun infested(): List<Int> = ids.filter { pests(it) > 0 || inaccurate(it) }

        /** One pass of SkyHanni's `fixPests`; true when the counts were impossible and need another pass. */
        fun fix(): Boolean {
            val accurate = ids.filter { pests(it) > 0 && !inaccurate(it) }.sumOf { pests(it) }
            val unknown = ids.filter { inaccurate(it) }
            when {
                total == accurate + unknown.size -> unknown.forEach { set(it, 1, false) }
                unknown.size == 1 -> set(unknown[0], total - accurate, false)
                accurate + unknown.size > total -> {
                    infested().forEach { set(it, 0, true) }
                    return true
                }
            }
            return false
        }

        /** A spawn line; false when a plot name is unknown (the caller asks for the plot menu). */
        fun spawn(amount: Int?, names: List<String>): Boolean {
            for (plotName in names) {
                val id = byName(plotName) ?: return false
                if (amount != null) set(id, pests(id) + amount, false) else set(id, pests(id), true)
            }
            if (amount != null) total += amount
            return true
        }

        /** Configure Plots: pests from the lore of every unlocked, cleared plot except the barn. */
        fun plotMenu(counts: Map<Int, Int>) {
            for ((id, pests) in counts) if (id != 0) set(id, pests, false)
        }

        /** The Pests widget's plot list: listed plots without a count become unknown, unlisted ones clear. True on change. */
        fun widget(listed: Set<Int>): Boolean {
            if (listed == infested().toSet()) return false
            for (id in ids) {
                if (id in listed) {
                    if (!inaccurate(id) && pests(id) == 0) set(id, 0, true)
                } else {
                    set(id, 0, false)
                }
            }
            return true
        }

        /** Sidebar rows (any formatting); true when something changed. */
        fun scoreboard(rows: List<String>): Boolean {
            var changed = false
            var sawGarden = false
            var sawPlot = false
            for (raw in rows) {
                // Drop the location symbol in front and the space the pest icon leaves.
                val line = ChatText.stripForMatch(raw).replace(leadingSymbols, "").replace(spaces, " ").trim()
                gardenLine.matchEntire(line)?.let { m ->
                    sawGarden = true
                    val count = m.groupValues[1]
                    if (count.isEmpty()) return resetIfAny()
                    val pests = count.toInt()
                    if (pests != total) { total = pests; changed = true }
                }
                plotLine.matchEntire(line)?.let { m ->
                    sawPlot = true
                    val id = byName(m.groupValues[1].trim()) ?: return@let
                    val pests = m.groupValues[2].toIntOrNull() ?: 0
                    if (pests != pests(id) || inaccurate(id)) { set(id, pests, false); changed = true }
                }
            }
            // A plot row with no "The Garden" row is the location row of a Garden without pests.
            if (sawPlot && !sawGarden) return resetIfAny() || changed
            return changed
        }

        private fun resetIfAny(): Boolean {
            if (total == 0 && infested().isEmpty()) return false
            resetAll()
            return true
        }

        fun resetAll() {
            total = 0
            garden.plotPests.clear()
            garden.plotPestsUnknown.clear()
        }

        fun nearest(x: Double, z: Double, ignoreSingle: Boolean = false): Int? = infested()
            .filterNot { ignoreSingle && !inaccurate(it) && pests(it) == 1 }
            .minByOrNull { id -> GardenPlotGrid.plotById(id).map { distSq(it, x, z) }.orElse(Double.MAX_VALUE) }

        /** A pest kill takes one pest from the nearest infested plot. */
        fun kill(x: Double, z: Double) {
            val id = nearest(x, z) ?: return
            if (!inaccurate(id)) set(id, pests(id) - 1, false)
            total = (total - 1).coerceAtLeast(0)
        }

        private fun distSq(plot: GardenPlotGrid.Plot, x: Double, z: Double): Double {
            val dx = plot.centerX() - x
            val dz = plot.centerZ() - z
            return dx * dx + dz * dz
        }
    }

    /** Diagnostics sink, set by the module that owns the diagnostics (Pest Finder). */
    @JvmField
    var log: ((String) -> Unit)? = null

    private var cached: State? = null
    private var lastLevel: Any? = null
    private var joinedAt = 0L
    private var firstCheck = false
    private var lastRows: List<String> = emptyList()
    private var ticks = 0
    private val widget = PestWidgetReader()
    private var menuScreen: Any? = null
    private var fixAt = 0L
    private var fixLoops = 2
    @JvmStatic
    var lastSpawnAt = 0L
        private set
    private var trapReleasedAt = 0L

    @JvmStatic
    fun state(): State {
        val garden = GardenProfileStore.current()
        return cached?.takeIf { it.garden === garden } ?: State(garden).also { cached = it }
    }

    /** Client tick; does nothing off the Garden. */
    @JvmStatic
    fun tick() {
        val mc = Minecraft.getInstance()
        val level = mc.level
        if (level == null || !HypixelModApi.onGarden()) {
            firstCheck = false
            lastLevel = null
            return
        }
        val now = System.currentTimeMillis()
        if (level !== lastLevel) {
            lastLevel = level
            joinedAt = now
            firstCheck = false
            lastRows = emptyList()
        }
        val rows = ScoreboardSnapshotCapture.sidebarRows(level.scoreboard)
        if (!firstCheck && now - joinedAt > FIRST_CHECK_MS) {
            firstCheck = true
            lastRows = rows
            state().scoreboard(rows)
            log?.invoke("FIRST_CHECK total=${state().total}")
            update(now)
        } else if (firstCheck && rows != lastRows) {
            lastRows = rows
            if (state().scoreboard(rows)) {
                log?.invoke("SCOREBOARD total=${state().total} infested=${summary()}")
                update(now)
            }
        }
        if (++ticks % 10 == 0) readWidget(now)
        readPlotMenu(mc, now)
        if (fixAt != 0L && now >= fixAt) {
            fixAt = 0L
            if (state().fix()) {
                if (fixLoops-- > 0) fixAt = now + FIX_DELAY_MS else log?.invoke("FIX_FAILED total=${state().total} infested=${summary()}")
            } else {
                fixLoops = 2
            }
            GardenProfileStore.save()
        }
    }

    private fun update(now: Long) {
        if (!firstCheck) return
        fixAt = now + FIX_DELAY_MS
        GardenProfileStore.save()
    }

    private fun readWidget(now: Long) {
        val listed = widget.read()
        if (listed.isEmpty) return
        if (state().widget(listed.get())) {
            log?.invoke("WIDGET plots=${listed.get().sorted()}")
            update(now)
        }
    }

    private fun readPlotMenu(mc: Minecraft, now: Long) {
        val screen = mc.gui.screen() as? AbstractContainerScreen<*>
        if (screen == null || screen.title.string.trim() != GardenPlotMenu.TITLE) {
            menuScreen = null
            return
        }
        if (menuScreen === screen) return
        val slots = screen.menu.slots
        val barn = slots.getOrNull(GardenPlotMenu.slotOf(GardenPlotsRules.BARN))
        if (barn == null || !barn.hasItem()) return
        menuScreen = screen
        val state = state()
        val counts = HashMap<Int, Int>()
        for (cell in GardenPlotMenu.read { slots.getOrNull(GardenPlotMenu.slotOf(it))?.item }) {
            cell.name?.let { state.garden.plotNames[cell.plotId] = it }
            cell.pests?.let { counts[cell.plotId] = it }
        }
        state.plotMenu(counts)
        log?.invoke("PLOT_MENU names=${state.garden.plotNames.size} pests=${counts.filterValues { it > 0 }}")
        update(now)
    }

    /** Raw chat (plain). Spawn lines, pest kills and the no-pests line. */
    @JvmStatic
    fun onChat(plain: String) {
        if (!HypixelModApi.onGarden()) return
        val now = System.currentTimeMillis()
        val spawn = PestSpawnChatParser.parseSpawn(plain)
        if (spawn.isPresent) {
            val event = spawn.get()
            lastSpawnAt = now
            val amount = if (event.whileOffline()) null else event.amount()
            if (!state().spawn(amount, event.plotNames())) {
                PlayerAlerts.chat(OPEN_MENU)
                log?.invoke("SPAWN unknownPlot=${event.plotNames()}")
                return
            }
            log?.invoke("SPAWN amount=$amount plots=${event.plotNames()} total=${state().total}")
            update(now)
            return
        }
        if (isTrapRelease(plain)) {
            trapReleasedAt = now
            return
        }
        PestSpawnChatParser.parseCleanPlot(plain).orElse(null)?.let { name ->
            val state = state()
            val id = state.byName(name) ?: return
            val removed = if (state.inaccurate(id)) 0 else state.pests(id)
            state.set(id, 0, false)
            state.total = (state.total - removed).coerceAtLeast(0)
            log?.invoke("CLEAN plot=$name total=${state.total} infested=${summary()}")
            update(now)
            return
        }
        if (PestSpawnChatParser.isPestKill(plain)) {
            // A released trap pays out the same "You received ... for killing" lines; those pests were never in a plot.
            if (now - trapReleasedAt < TRAP_LOOT_MS) return
            val player = Minecraft.getInstance().player ?: return
            state().kill(player.x, player.z)
            log?.invoke("KILL total=${state().total} infested=${summary()}")
            update(now)
            return
        }
        if (plain == NO_PESTS) {
            state().resetAll()
            log?.invoke("NO_PESTS")
            update(now)
        }
    }

    @JvmStatic
    fun summary(): String = state().let { s -> s.infested().joinToString(",", "[", "]") { "${it}:${if (s.inaccurate(it)) "?" else s.pests(it)}" } }

    /** Plot statuses for the macro plot conditions, built from this core. */
    @JvmStatic
    fun plotStatuses(now: Long): List<GardenPlotState.PlotStatus> {
        val s = state()
        return s.ids.map { id ->
            val infested = s.pests(id) > 0 || s.inaccurate(id)
            GardenPlotState.PlotStatus(
                id,
                if (infested) GardenPlotState.Status.INFESTED else GardenPlotState.Status.CLEAR,
                if (s.inaccurate(id)) null else s.pests(id),
                now,
                false,
                GardenPlotState.Source.PESTS_WIDGET,
            )
        }
    }
}
