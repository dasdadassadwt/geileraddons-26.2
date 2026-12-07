package geiler.addons.client.termsim

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.dungeon.f7.ChestRollRules
import geiler.addons.client.itemlist.ItemListRepository
import geiler.addons.client.module.Category
import geiler.addons.client.module.impl.ChestRollModule
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.DurationText
import geiler.addons.client.utility.ModPaths
import net.minecraft.client.Minecraft
import kotlin.random.Random

/** What the case simulator did on each floor ("F1".."M7"): chests opened, time spent in the animation, drops by name. */
class CaseStats {
    class Floor(var opened: Int = 0, var animationMs: Long = 0L, val drops: LinkedHashMap<String, Int> = LinkedHashMap())

    private val floors = LinkedHashMap<String, Floor>()

    /** Cases opened per click, one of [AMOUNTS]. */
    var amount = 1

    fun floor(key: String): Floor = floors[key] ?: Floor()

    fun record(key: String, drop: String, animationMs: Long) {
        val floor = floors.getOrPut(key) { Floor() }
        floor.opened++
        floor.animationMs += animationMs
        floor.drops.merge(drop, 1, Int::plus)
    }

    fun toJson(): JsonObject {
        val all = JsonObject()
        for ((key, floor) in floors) {
            val drops = JsonObject()
            floor.drops.forEach(drops::addProperty)
            val entry = JsonObject()
            entry.addProperty("opened", floor.opened)
            entry.addProperty("animationMs", floor.animationMs)
            entry.add("drops", drops)
            all.add(key, entry)
        }
        return JsonObject().apply {
            addProperty("version", 1)
            addProperty("amount", amount)
            add("floors", all)
        }
    }

    companion object {
        val AMOUNTS = listOf(1, 2, 3, 5)

        /** Reads a saved file; a value that is not a positive number counts as nothing. */
        fun fromJson(root: JsonObject?): CaseStats {
            val stats = CaseStats()
            number(root?.get("amount")).toInt().takeIf { it in AMOUNTS }?.let { stats.amount = it }
            for ((key, value) in objectOf(root?.get("floors"))?.entrySet().orEmpty()) {
                val entry = objectOf(value) ?: continue
                val drops = LinkedHashMap<String, Int>()
                for ((name, count) in objectOf(entry.get("drops"))?.entrySet().orEmpty()) number(count).toInt().takeIf { it > 0 }?.let { drops[name] = it }
                stats.floors[key] = Floor(number(entry.get("opened")).toInt(), number(entry.get("animationMs")), drops)
            }
            return stats
        }

        private fun objectOf(element: JsonElement?): JsonObject? = element?.takeIf { it.isJsonObject }?.asJsonObject

        private fun number(element: JsonElement?): Long =
            element?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble?.toLong()?.coerceAtLeast(0L) ?: 0L
    }
}

/**
 * The `/ga case` menu: one button per floor, a Master Mode toggle, the number of cases per click and Auto Roll. [pool] is
 * the loot table a floor rolls; [roll] starts a roll and says whether it started; [changed] saves the picked amount.
 */
class CaseMenu(
    private val pool: (String) -> List<ChestRollRules.Card>,
    private val stats: () -> CaseStats,
    private val roll: (String) -> Boolean,
    private val changed: () -> Unit,
    rng: Random,
) : TermSim("Dungeon Case Simulator", 27, rng) {
    private var master = false
    /** The floor of the last roll, which Auto Roll replays. */
    private var lastFloor: String? = null
    /** Auto Roll is on: the next roll starts once [pause] ticks have passed after a roll ended. */
    var auto = false
        private set
    private var pause = -1
    private val dyes = listOf("lime_dye", "cyan_dye", "pink_dye", "brown_dye", "purple_dye", "orange_dye", "red_dye")

    private fun key(index: Int) = (if (master) "M" else "F") + (index - FIRST + 1)

    override fun create() = fill {
        when (it) {
            TOGGLE -> SimItem(
                if (master) "wither_skeleton_skull" else "skeleton_skull", 1, "§cMaster Mode: " + if (master) "§aON" else "§7OFF", master,
                listOf("§7Switches the floors between", "§7their normal and Master tables.", "", "§eClick to toggle!"),
            )
            in FIRST..LAST -> SimItem(dyes[it - FIRST], it - FIRST + 1, (if (master) "§c" else "§a") + "Floor ${key(it)}", false, lore(key(it)))
            AMOUNT -> SimItem(
                "chest", stats().amount, "§eCases per click: §a${stats().amount}", false,
                listOf("§7Opens " + CaseStats.AMOUNTS.joinToString(", ") + " cases at once.", "", "§eLeft click for more, right click for less!"),
            )
            AUTO -> SimItem(
                if (auto) "clock" else "repeater", 1, "§eAuto Roll: " + if (auto) "§aON" else "§7OFF", auto,
                listOf(
                    if (lastFloor == null) "§7Roll a floor first." else "§7Rolls §a$lastFloor§7 again and again,",
                    "§7${stats().amount} case(s) at a time, until stopped.", "§7Closing the menu stops it too.", "",
                    if (auto) "§eClick to stop!" else "§eClick to start!",
                ),
            )
            else -> SimItem.BLACK
        }
    }

    /** The roll that [roll] started has ended (or was cut short); Auto Roll queues the next one. */
    fun rollEnded() {
        if (auto) pause = AUTO_PAUSE_TICKS
        create()
    }

    override fun tick() {
        if (!auto || pause < 0 || --pause > 0) return
        pause = -1
        val floor = lastFloor
        if (floor == null || !roll(floor)) stopAuto()
    }

    private fun stopAuto() {
        auto = false
        pause = -1
        create()
    }

    private fun lore(key: String): List<String> {
        val floor = stats().floor(key)
        val cards = pool(key).associateBy { it.name }
        val drops = floor.drops.entries.sortedBy { cards[it.key]?.weight ?: Double.MAX_VALUE }.map { (name, count) ->
            val card = cards[name]
            val color = "§" + COLORS.getOrElse(card?.rarity ?: 0) { 'f' }
            if (card != null && card.weight < RARE_CHANCE) "§6✦ $color§l$name §ex$count" else "§8- $color$name §7x$count"
        }
        // A floor has up to 35 drops: past a short list they go two to a line so the tooltip fits the screen.
        val lines = if (drops.size <= SINGLE_LINES) drops else drops.chunked(2) { it.joinToString("  ") }
        return listOf("§7Chests opened: §e${floor.opened}", "§7Time in animation: §e${DurationText.words(floor.animationMs / 1000L)}", "") +
            (if (lines.isEmpty()) listOf("§8No drops yet") else listOf("§7Drops:") + lines) +
            listOf("", if (stats().amount == 1) "§eClick to open a chest!" else "§eClick to open ${stats().amount} chests!")
    }

    override fun click(index: Int, button: Int): SimOutcome = when (index) {
        TOGGLE -> {
            master = !master
            create()
            ok
        }
        in FIRST..LAST -> {
            if (roll(key(index))) lastFloor = key(index)
            ignored
        }
        AUTO -> {
            val floor = lastFloor
            when {
                auto -> stopAuto()
                floor != null -> {
                    auto = true
                    create()
                    if (!roll(floor)) stopAuto()
                }
            }
            if (floor == null) ignored else ok
        }
        AMOUNT -> {
            val sizes = CaseStats.AMOUNTS
            stats().amount = sizes[(sizes.indexOf(stats().amount) + (if (button == 1) sizes.size - 1 else 1)) % sizes.size]
            changed()
            create()
            ok
        }
        else -> ignored
    }

    companion object {
        private const val TOGGLE = 4
        private const val FIRST = 10
        private const val LAST = 16
        private const val AMOUNT = 22
        private const val AUTO = 24
        /** The menu shows between two auto rolls for this long, so its button can be clicked to stop. */
        private const val AUTO_PAUSE_TICKS = 30
        private const val SINGLE_LINES = 14

        /** A drop with a lower chance (percent) than this is highlighted as rare. */
        private const val RARE_CHANCE = 2.0

        /** Chat color of each rarity, common to special. */
        private const val COLORS = "fa956dbc"
    }
}

/** Opens the case simulator and keeps its statistics. Nothing here talks to the server. */
object CaseSim {
    private val path by lazy { ModPaths.dir().resolve("case-sim-stats.json") }
    private val stats by lazy { CaseStats.fromJson(ClientJsonFile.readResult(path, JsonObject::class.java).value) }
    private val rng = java.util.Random()

    /** Called from `/ga case`, already deferred past the closing chat. */
    fun open() {
        ItemListRepository.request()
        GeilerAddonsLog.setModuleDiagnosticsEnabled(Category.F7, "Case Simulator", true)
        log("OPEN floors=${ChestRollModule.LOOT.size} itemList=${ItemListRepository.status}")
        lateinit var menu: CaseMenu
        menu = CaseMenu(::pool, { stats }, { roll(it, menu) }, ::save, Random.Default)
        TermSimService.openMenu(menu)
    }

    private fun pool(floor: String): List<ChestRollRules.Card> {
        val tiers = ChestRollModule.LOOT[floor].orEmpty()
        return tiers[ChestRollRules.bestTier(tiers)?.label].orEmpty()
    }

    /** Starts a roll of [floor]; false when it could not start. */
    private fun roll(floor: String, menu: CaseMenu): Boolean {
        val screen = Minecraft.getInstance().gui.screen() as? TermSimScreen ?: return false
        if (ChestRollModule.INSTANCE.rolling()) return false
        if (ItemListRepository.compiled == null && ItemListRepository.status == "loading") {
            TermSimService.message("§eItem textures are still loading, try again in a moment.")
            return false
        }
        val tier = ChestRollRules.bestTier(ChestRollModule.LOOT[floor].orEmpty())
        if (tier == null) {
            TermSimService.message("§cNo loot table for $floor.")
            return false
        }
        val cards = List(stats.amount) { ChestRollRules.draw(pool(floor), rng) }
        val drops = cards.joinToString(", ") { "${it.name} (${it.weight})" }
        log("ROLL floor=$floor tier=${tier.label} amount=${cards.size} auto=${menu.auto} drops=$drops")
        ChestRollModule.INSTANCE.startSimulated(screen, tier, floor, cards) { millis ->
            // The animation ran once, so its time counts once.
            cards.forEachIndexed { i, card -> stats.record(floor, card.name, if (i == 0) millis else 0L) }
            save()
            menu.rollEnded()
            log("DONE floor=$floor amount=${cards.size} ms=$millis opened=${stats.floor(floor).opened}")
        }
        return true
    }

    private fun save() = ClientJsonFile.writeAsync(path, stats.toJson().toString()).let { }

    private fun log(line: String) = GeilerAddonsLog.write(Category.F7, "Case Simulator", 0L, line)
}
