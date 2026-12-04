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
            add("floors", all)
        }
    }

    companion object {
        /** Reads a saved file; a value that is not a positive number counts as nothing. */
        fun fromJson(root: JsonObject?): CaseStats {
            val stats = CaseStats()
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

/** The `/ga case` menu: one button per floor and a Master Mode toggle. [pool] is the loot table a floor rolls. */
class CaseMenu(
    private val pool: (String) -> List<ChestRollRules.Card>,
    private val stats: () -> CaseStats,
    private val roll: (String) -> Unit,
    rng: Random,
) : TermSim("Dungeon Case Simulator", 27, rng) {
    private var master = false
    private val dyes = listOf("lime_dye", "cyan_dye", "pink_dye", "brown_dye", "purple_dye", "orange_dye", "red_dye")

    private fun key(index: Int) = (if (master) "M" else "F") + (index - FIRST + 1)

    override fun create() = fill {
        when (it) {
            TOGGLE -> SimItem(
                if (master) "wither_skeleton_skull" else "skeleton_skull", 1, "§cMaster Mode: " + if (master) "§aON" else "§7OFF", master,
                listOf("§7Switches the floors between", "§7their normal and Master tables.", "", "§eClick to toggle!"),
            )
            in FIRST..LAST -> SimItem(dyes[it - FIRST], it - FIRST + 1, (if (master) "§c" else "§a") + "Floor ${key(it)}", false, lore(key(it)))
            else -> SimItem.BLACK
        }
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
            (if (lines.isEmpty()) listOf("§8No drops yet") else listOf("§7Drops:") + lines) + listOf("", "§eClick to open a chest!")
    }

    override fun click(index: Int, button: Int): SimOutcome = when (index) {
        TOGGLE -> {
            master = !master
            create()
            ok
        }
        in FIRST..LAST -> {
            roll(key(index))
            ignored
        }
        else -> ignored
    }

    companion object {
        private const val TOGGLE = 4
        private const val FIRST = 10
        private const val LAST = 16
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
        menu = CaseMenu(::pool, { stats }, { roll(it, menu) }, Random.Default)
        TermSimService.openMenu(menu)
    }

    private fun pool(floor: String): List<ChestRollRules.Card> {
        val tiers = ChestRollModule.LOOT[floor].orEmpty()
        return tiers[ChestRollRules.bestTier(tiers)?.label].orEmpty()
    }

    private fun roll(floor: String, menu: CaseMenu) {
        val screen = Minecraft.getInstance().gui.screen() as? TermSimScreen ?: return
        if (ItemListRepository.compiled == null && ItemListRepository.status == "loading") {
            TermSimService.message("§eItem textures are still loading, try again in a moment.")
            return
        }
        val tier = ChestRollRules.bestTier(ChestRollModule.LOOT[floor].orEmpty())
        if (tier == null) {
            TermSimService.message("§cNo loot table for $floor.")
            return
        }
        val card = ChestRollRules.draw(pool(floor), rng)
        log("ROLL floor=$floor tier=${tier.label} drop=${card.name} chance=${card.weight}")
        ChestRollModule.INSTANCE.startSimulated(screen, tier, floor, card) { millis ->
            stats.record(floor, card.name, millis)
            ClientJsonFile.writeAsync(path, stats.toJson().toString())
            menu.create()
            log("DONE floor=$floor drop=${card.name} ms=$millis opened=${stats.floor(floor).opened}")
        }
    }

    private fun log(line: String) = GeilerAddonsLog.write(Category.F7, "Case Simulator", 0L, line)
}
