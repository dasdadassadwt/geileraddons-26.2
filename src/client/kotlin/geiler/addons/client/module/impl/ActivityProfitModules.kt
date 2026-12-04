package geiler.addons.client.module.impl

import com.google.gson.JsonObject
import geiler.addons.client.inventory.SkyblockRarity
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.mining.MiningContext
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.Setting
import geiler.addons.client.pricing.SkyblockItemIds
import geiler.addons.client.profit.ActivityRules
import geiler.addons.client.profit.DropLists
import geiler.addons.client.profit.FishingProfitRules
import geiler.addons.client.profit.ItemGainFeed
import geiler.addons.client.profit.ProfitItems
import geiler.addons.client.profit.ProfitRules
import geiler.addons.client.profit.ProfitSettings
import geiler.addons.client.profit.ProfitText
import geiler.addons.client.profit.ProfitTrackerModule
import geiler.addons.client.slayer.SlayerSidebar
import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.Slot
import net.minecraft.world.phys.Vec3
import java.util.Locale
import java.util.UUID
import kotlin.math.sqrt

/*
 * The profit trackers that are new with the shared panel. Detection follows SkyHanni's trackers for the same activity
 * (LGPL-2.1, behavior and line formats only, rewritten here); drop lists come from SkyHanni-REPO (MIT).
 */

private const val COINS = ProfitRules.COINS

/** Shared by the trackers that only count what is on a downloaded list. */
abstract class ListedProfitTracker(
    name: String,
    description: String,
    category: Category,
    key: String,
    private val list: String,
    private val path: String,
    extra: List<Setting> = emptyList(),
) : ProfitTrackerModule(name, description, category, key, "profit_$key", ProfitSettings(), extra) {
    protected var ignored = 0

    override fun update(nowMs: Long) {
        // Asking early starts the download before the first drop.
        DropLists.get(list)
    }

    protected fun listed(id: String, under: String = path): Boolean = id in DropLists.ids(list, under)

    protected fun ignore(gain: ItemGainFeed.Gain) {
        ignored++
        diagnostics.event("IGNORED id=${gain.id.take(48)} amount=${gain.amount} source=${gain.source}")
    }

    protected fun listLines(): List<String> = if (DropLists.get(list) == null) listOf("§8Loading the drop list...") else emptyList()

    override fun diagnosticState(): String = "ignored=$ignored list=${DropLists.get(list) != null}"

    /** Records a loot row by its display name. */
    protected fun reward(bucket: String, name: String, reward: ProfitText.Reward, source: String): String? {
        val id = ProfitItems.id(reward.name)
        if (id == null) {
            diagnostics.event("UNRESOLVED name=${reward.name.take(48)} amount=${reward.amount} source=$source")
        } else {
            record(bucket, name, id, reward.amount, source)
        }
        return id
    }
}

/** Fishing: listed drops while you are fishing, fished coins and catches, one list for water and one for lava. */
object FishingProfitModule : ListedProfitTracker(
    "Fishing Profit Tracker",
    "Value of your fishing drops and fished coins per hour, with catches; water and lava apart.",
    Category.FISHING,
    "fishing",
    "FishingProfitItems",
    "categories",
) {
    private const val ADD_DELAY_MS = 500L
    private const val CREATURE_MS = 360_000L
    private const val SCAN_TICKS = 10L
    private const val KILL_RADIUS = 5.0
    private const val OWN_RADIUS = 30.0
    private const val CREATURES = "SeaCreatures"

    private var bucket = "water"
    private var watch = FishingProfitRules.Watch()
    private var hookId: Int? = null
    private var inLiquid = false
    private var fishingNow = false
    private var ownNear = false
    private var tickCount = 0L
    private val delayed = ArrayDeque<Pair<Long, ItemGainFeed.Gain>>()
    private val fished = HashMap<String, Long>()
    private var creatureSource: Any? = null
    private var creatures: Map<String, String> = emptyMap()

    override val fallbackTitle: String = "Fishing"

    private fun title(): String = if (bucket == "lava") "Lava Fishing" else "Water Fishing"

    private fun resetTracking() {
        watch = FishingProfitRules.Watch()
        hookId = null
        inLiquid = false
        fishingNow = false
        ownNear = false
        delayed.clear()
        fished.clear()
    }

    override fun onEnable() {
        resetTracking()
        super.onEnable()
    }

    override fun onWorldChanged() {
        resetTracking()
        super.onWorldChanged()
    }

    private fun creatures(): Map<String, String> {
        val json = DropLists.get(CREATURES) ?: return creatures
        if (json !== creatureSource) {
            creatureSource = json
            creatures = FishingProfitRules.seaCreatures(json)
        }
        return creatures
    }

    override fun update(nowMs: Long) {
        super.update(nowMs)
        creatures()
        val player = Minecraft.getInstance().player ?: return
        val hook = player.fishing
        if (hook?.id != hookId) {
            if (hookId != null && fishingNow && watch.reel(nowMs)) count(bucket, title(), "catches")
            hookId = hook?.id
            inLiquid = false
        }
        if (hook != null && !inLiquid && (hook.isInWater || hook.isInLava)) {
            inLiquid = true
            bucket = if (hook.isInLava) "lava" else "water"
            watch.inLiquid(player.x, player.y, player.z, nowMs)
        }
        if (++tickCount % SCAN_TICKS == 0L) scanCreatures(player, nowMs)
        val island = HypixelModApi.currentIsland()
        // shortcut: your own sea creatures are known by name (fished in the last 6 minutes), not by entity.
        fishingNow = watch.fishing(player.x, player.y, player.z, ownNear, nowMs) &&
            island != Island.CATACOMBS && island != Island.KUUDRA
        if (inLiquid && fishingNow) ledger.activity(bucket, title(), nowMs)
        while (delayed.isNotEmpty() && delayed.first().first <= nowMs) {
            val gain = delayed.removeFirst().second
            if (fishingNow) record(bucket, title(), gain.id, gain.amount, gain.source.name) else ignore(gain)
        }
    }

    private fun scanCreatures(player: Player, nowMs: Long) {
        fished.values.removeIf { nowMs - it > CREATURE_MS }
        val all = creatures.values
        ownNear = false
        val level = Minecraft.getInstance().level ?: return
        for (stand in level.getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(OWN_RADIUS))) {
            val name = stand.customName?.let { ChatText.plain(it.string) } ?: continue
            val distance = stand.distanceTo(player).toDouble()
            if (distance <= KILL_RADIUS && FishingProfitRules.isNametag(name, all)) {
                watch.creatureHere(player.x, player.y, player.z, nowMs)
            }
            if (distance <= OWN_RADIUS && FishingProfitRules.isNametag(name, fished.keys)) ownNear = true
        }
    }

    /** A server sound, for the two that mark a catch. */
    fun onSound(id: String, volume: Float, pitch: Float, x: Double, y: Double, z: Double) {
        if (!isEnabled()) return
        val player = Minecraft.getInstance().player ?: return
        watch.sound(id, volume, pitch, sqrt(player.distanceToSqr(x, y, z)), System.currentTimeMillis())
    }

    /** Drops count half a second late, so a catch that starts fishing is already known. */
    override fun onGain(gain: ItemGainFeed.Gain) {
        if (gain.source == ItemGainFeed.Source.COINS) return
        if (!listed(gain.id)) return ignore(gain)
        delayed.addLast(System.currentTimeMillis() + ADD_DELAY_MS to gain)
    }

    override fun onChat(plain: String, message: Component) {
        val line = plain.trim()
        val now = System.currentTimeMillis()
        ActivityRules.FISHED_COINS.find(line)?.let {
            val coins = it.groupValues[1].replace(",", "").toLongOrNull() ?: return
            if (fishingNow) record(bucket, title(), COINS, coins, "fished_coins")
        }
        creatures()[line]?.let {
            fished[it] = now
            watch.creatureFished(now)
            count(bucket, title(), "catches")
        }
    }

    override fun footer(bucket: ProfitRules.Bucket, summary: ProfitRules.Summary, activeMs: Long, total: Boolean): List<String> =
        listOf("§7Catches: ${rated(bucket.counter("catches"), activeMs)}") + listLines()

    override fun diagnosticState(): String =
        "fishing=$fishingNow bobber=${hookId != null} liquid=$inLiquid own=$ownNear creatures=${creatures.size} " +
            super.diagnosticState()
}

private const val ROBOT_PARTS = "Robot Parts"
private const val APPARATUS = "Precursor Apparatus"
private val NUCLEUS_RUN_COST = ChoiceSetting("Run Cost", ROBOT_PARTS, ROBOT_PARTS, APPARATUS)

/** Mining: mining sack gains, plus corpse, excavation, Crystal Nucleus and powder chest loot with their costs. */
object MiningProfitModule : ProfitTrackerModule(
    "Mining Profit Tracker",
    "Mining sack gains, corpses, fossil excavations, Crystal Nucleus runs and powder chests, with their costs.",
    Category.MINING,
    "mining",
    "profit_mining",
    ProfitSettings(),
    listOf(NUCLEUS_RUN_COST),
) {
    private const val PENDING_MS = 60_000L
    private const val CHEST_ROWS_MS = 2_000L
    private const val BAL_SHARD = "Bal"
    private const val GOLD = 0xFFAA00
    private const val PURPLE = 0xAA00AA

    private val corpse = ProfitText.Block(ActivityRules.CORPSE_HEADER)
    private val excavation = ProfitText.Block(ActivityRules.EXCAVATION_HEADER)
    private val nucleus = ProfitText.Block(ActivityRules.NUCLEUS_HEADER)
    private val pending = ProfitRules.Pending(PENDING_MS)
    private var chestUntilMs = 0L
    private var resourceful = false
    private var pendingBooks = 0L
    private var unread = 0

    private val ISLANDS = setOf(
        Island.DWARVEN_MINES, Island.CRYSTAL_HOLLOWS, Island.MINESHAFT, Island.DEEP_CAVERNS, Island.GOLD_MINE,
    )

    override val fallbackTitle: String get() = "Mining"

    override fun islands(): Set<Island> = ISLANDS

    private fun resetBlocks() {
        corpse.reset()
        excavation.reset()
        nucleus.reset()
        pending.clear()
        chestUntilMs = 0L
        resourceful = false
        pendingBooks = 0L
    }

    override fun onWorldChanged() {
        resetBlocks()
        super.onWorldChanged()
    }

    private fun inHollows(): Boolean = HypixelModApi.currentIsland() == Island.CRYSTAL_HOLLOWS

    private fun nucleusRecord(id: String, amount: Long, source: String) = record("nucleus", "Crystal Nucleus", id, amount, source)

    override fun onGain(gain: ItemGainFeed.Gain) {
        // Run books the loot rows do not name arrive in the inventory.
        if (pendingBooks > 0 && gain.source == ItemGainFeed.Source.INVENTORY && ';' in gain.id && !ProfitItems.isPet(gain.id) && inHollows()) {
            val books = minOf(pendingBooks, gain.amount)
            pendingBooks -= books
            return nucleusRecord(gain.id, books, "book")
        }
        if (gain.shard?.shard == BAL_SHARD && inHollows()) return nucleusRecord(gain.id, gain.amount, "shard")
        if (gain.source != ItemGainFeed.Source.SACK || !ActivityRules.isMiningSack(gain.sack)) return
        val amount = pending.take(gain.id, gain.amount, System.currentTimeMillis())
        if (amount > 0) record("mining", "Mining", gain.id, amount, "sack")
    }

    private fun loot(bucket: String, name: String, rows: List<String>, source: String) {
        for (row in rows) {
            val reward = ProfitText.reward(row) ?: continue
            if (reward.name.endsWith("Powder")) {
                // Corpse and run powder is not counted; excavations and chests show it.
                if (source != "corpse" && source != "nucleus") count(bucket, name, "powder", reward.amount.toDouble())
                continue
            }
            if (source == "nucleus" && reward.name == "Enchanted Book") {
                pendingBooks += reward.amount
                continue
            }
            val id = if (reward.name == "Fossil Dust") ProfitItems.FOSSIL_DUST else ProfitItems.id(reward.name)
            if (id == null) {
                unread++
                diagnostics.event("UNRESOLVED name=${reward.name.take(48)} amount=${reward.amount} source=$source")
                continue
            }
            record(bucket, name, id, reward.amount, source)
            pending.add(id, reward.amount, System.currentTimeMillis())
        }
    }

    override fun onChat(plain: String, message: Component) {
        val line = plain.trim()
        val now = System.currentTimeMillis()
        if (line == ActivityRules.RESOURCEFUL) resourceful = true
        corpse.offer(plain)?.let { rows ->
            val type = corpse.headerMatch?.groupValues?.get(1).orEmpty()
            count("corpses", "Corpses", "corpses")
            ActivityRules.corpseKey(type)?.let { if (!resourceful) use("corpses", "Corpses", it, 1) }
            resourceful = false
            loot("corpses", "Corpses", rows, "corpse")
        }
        val dwarven = HypixelModApi.currentIsland() == Island.DWARVEN_MINES
        excavation.offer(plain)?.takeIf { dwarven }?.let { rows ->
            excavated()
            loot("fossils", "Fossils", rows, "excavation")
        }
        if (dwarven && line == ActivityRules.EXCAVATION_FAILED) excavated()
        nucleus.offer(plain)?.takeIf { inHollows() }?.let { rows ->
            count("nucleus", "Crystal Nucleus", "runs")
            val parts = if (NUCLEUS_RUN_COST.value() == APPARATUS) listOf("PRECURSOR_APPARATUS") else ActivityRules.ROBOT_PARTS
            for (id in listOf("JUNGLE_KEY") + parts) use("nucleus", "Crystal Nucleus", id, 1)
            loot("nucleus", "Crystal Nucleus", rows, "nucleus")
        }
        val me = Minecraft.getInstance().user.name
        if (inHollows() && ActivityRules.ownBal(line, me)) balPet(message)
        if (line == ActivityRules.HARD_STONE_COMPACTED) count("powder", "Powder Chests", "compacted")
        if (ActivityRules.CHEST_PICKED.matches(plain)) {
            chestUntilMs = now + CHEST_ROWS_MS
            count("powder", "Powder Chests", "chests")
        } else if (now < chestUntilMs && plain.startsWith("    ")) {
            loot("powder", "Powder Chests", listOf(plain), "chest")
        }
    }

    /** A Legendary Bal is gold, an Epic one purple; the color is a style or a legacy code in the line. */
    private fun balPet(message: Component) {
        val color = message.toFlatList().firstOrNull { "Bal" in it.string }?.style?.color?.value
        val tier = when {
            "§6Bal" in message.string || color == GOLD -> 4
            "§5Bal" in message.string || color == PURPLE -> 3
            else -> return diagnostics.event("BAL_UNREAD color=$color")
        }
        nucleusRecord("BAL;$tier", 1, "pet")
    }

    private fun excavated() {
        count("fossils", "Fossils", "excavations")
        use("fossils", "Fossils", "SUSPICIOUS_SCRAP", 1)
    }

    override fun footer(bucket: ProfitRules.Bucket, summary: ProfitRules.Summary, activeMs: Long, total: Boolean): List<String> {
        val out = ArrayList<String>()
        for ((counter, label) in listOf("corpses" to "Corpses", "excavations" to "Excavations", "runs" to "Runs", "chests" to "Chests", "compacted" to "Hard Stone compacted", "powder" to "Powder")) {
            val value = bucket.counter(counter)
            if (value > 0) out.add("§7$label: ${rated(value, activeMs)}")
        }
        return out
    }

    override fun diagnosticState(): String = "unresolved=$unread chestOpen=${System.currentTimeMillis() < chestUntilMs}"
}

/** Diana: listed drops while a spade is in your hotbar on the Hub, plus dug-out coins. */
object DianaProfitModule : ListedProfitTracker(
    "Diana Profit Tracker",
    "Value of your Mythological Ritual drops and dug-out coins, with burrows per hour.",
    Category.MISCELLANEOUS,
    "diana",
    "DianaDrops",
    "diana_drops",
) {
    private const val POLL_TICKS = 10L
    private const val SPADES = "events/Diana"

    private var spade = false
    private var tickCount = 0L

    override val fallbackTitle: String get() = "Diana"

    override fun islands(): Set<Island> = setOf(Island.HUB)

    override fun onWorldChanged() {
        spade = false
        super.onWorldChanged()
    }

    override fun update(nowMs: Long) {
        super.update(nowMs)
        DropLists.get(SPADES)
        if (++tickCount % POLL_TICKS != 0L) return
        val inventory = Minecraft.getInstance().player?.inventory ?: return
        val spades = DropLists.ids(SPADES, "spade_types")
        spade = (0 until 9).any { slot -> SkyblockItems.readTag(inventory.getItem(slot))?.let(SkyblockItemIds::neuName) in spades }
    }

    override fun onGain(gain: ItemGainFeed.Gain) {
        if (!spade || gain.source == ItemGainFeed.Source.COINS) return
        if (!listed(gain.id)) return ignore(gain)
        record("diana", "Diana", gain.id, gain.amount, gain.source.name)
    }

    override fun onChat(plain: String, message: Component) {
        val line = plain.trim()
        if (ActivityRules.BURROW_DUG.containsMatchIn(line)) count("diana", "Diana", "burrows")
        val coins = ActivityRules.DUG_COINS.find(line)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull() ?: return
        record("diana", "Diana", COINS, coins.toLong(), "dug_coins")
    }

    override fun footer(bucket: ProfitRules.Bucket, summary: ProfitRules.Summary, activeMs: Long, total: Boolean): List<String> =
        listOf("§7Burrows: ${rated(bucket.counter("burrows"), activeMs)}") + listLines()

    override fun diagnosticState(): String = "spade=$spade ${super.diagnosticState()}"
}

/** Ghosts in The Mist: rare drop lines, the mist's gem sacks, Veil shards, kill coins and bags of cash. */
object GhostProfitModule : ListedProfitTracker(
    "Ghost Profit Tracker",
    "Value of your Ghost drops, gems and coins in The Mist, with kills per hour.",
    Category.COMBAT,
    "ghost",
    "GhostDrops",
    "ghost_drops",
) {
    private const val POLL_TICKS = 20L
    private const val BAG = 1_000_000L
    private const val MIN_KILL_COINS = 200L
    private const val MAX_KILL_COINS = 15_000L
    private const val MAX_KILL_STEP = 50L
    private const val VEIL = "Veil"

    private var inMist = false
    private var bestiary: Long? = null
    private var singleKillCoins = 0L
    private var noWidgetLogged = false
    private var tickCount = 0L

    override val fallbackTitle: String get() = "Ghosts"

    override fun islands(): Set<Island> = setOf(Island.DWARVEN_MINES)

    override fun wantsGains(): Boolean = super.wantsGains() && inMist

    override fun onWorldChanged() {
        inMist = false
        bestiary = null
        singleKillCoins = 0L
        noWidgetLogged = false
        super.onWorldChanged()
    }

    override fun update(nowMs: Long) {
        super.update(nowMs)
        if (++tickCount % POLL_TICKS != 0L) return
        inMist = onActivityIsland() && "The Mist" in SlayerSidebar.read(Minecraft.getInstance().level?.scoreboard)
        if (!inMist) {
            bestiary = null
            return
        }
        val tab = MiningContext.tabLines()
        val kills = tab.firstNotNullOfOrNull { ActivityRules.GHOST_BESTIARY.find(it) }
            ?.groupValues?.get(1)?.replace(",", "")?.toLongOrNull()
        if (kills == null) {
            if (!noWidgetLogged) {
                noWidgetLogged = true
                diagnostics.event("NO_GHOST_BESTIARY widget=${tab.any { "Bestiary" in it }} fallback=coins")
            }
            return
        }
        val before = bestiary
        bestiary = kills
        if (before == null || kills <= before) return
        val step = kills - before
        if (step > MAX_KILL_STEP) {
            diagnostics.event("BESTIARY_RESYNC step=$step")
            return
        }
        countKills(step)
    }

    private fun countKills(kills: Long) {
        count("ghost", "Ghosts", "kills", kills.toDouble())
        count("ghost", "Ghosts", "sinceSorrow", kills.toDouble())
    }

    /** Item drops come from their rare drop line, so inventory pickups are not read. */
    override fun onGain(gain: ItemGainFeed.Gain) {
        val counts = when (gain.source) {
            // The bag of cash is above the range and counted from its own line.
            ItemGainFeed.Source.COINS -> gain.amount in MIN_KILL_COINS..MAX_KILL_COINS
            ItemGainFeed.Source.SACK -> listed(gain.id, "sacks_drops")
            ItemGainFeed.Source.SHARD -> gain.shard?.shard == VEIL
            ItemGainFeed.Source.INVENTORY -> false
        }
        if (!counts) return ignore(gain)
        record("ghost", "Ghosts", gain.id, gain.amount, gain.source.name)
        // shortcut: without the bestiary line (widget off or maxed) kills are estimated from Scavenger coins.
        if (gain.source == ItemGainFeed.Source.COINS && bestiary == null) {
            singleKillCoins = if (singleKillCoins == 0L) gain.amount else minOf(singleKillCoins, gain.amount)
            countKills(ActivityRules.killsInGain(gain.amount, singleKillCoins))
        }
    }

    override fun onChat(plain: String, message: Component) {
        val line = plain.trim()
        if (line == ActivityRules.BAG_OF_CASH) {
            record("ghost", "Ghosts", COINS, BAG, "bag_of_cash")
            return
        }
        val combo = ActivityRules.KILL_COMBO_END.find(line)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull()
        if (combo != null) {
            ledger.best("ghost", "Ghosts", "combo", combo, System.currentTimeMillis())
            return
        }
        val drop = ActivityRules.GHOST_DROP.find(line) ?: return
        val id = ProfitItems.id(drop.groupValues[1]) ?: return
        if (!listed(id)) return
        record("ghost", "Ghosts", id, 1, "rare_drop")
        count("ghost", "Ghosts", "magicFind", drop.groupValues[2].replace(",", "").toDoubleOrNull() ?: 0.0)
        count("ghost", "Ghosts", "magicFindDrops")
        if (id == "SORROW") ledger.zero("ghost", "sinceSorrow")
    }

    override fun footer(bucket: ProfitRules.Bucket, summary: ProfitRules.Summary, activeMs: Long, total: Boolean): List<String> {
        val out = ArrayList<String>()
        out.add("§7Kills: ${rated(bucket.counter("kills"), activeMs)}")
        if (inMist && bestiary == null) out.add("§8Kills from coins; /widget Bestiary for exact")
        out.add("§7Since Sorrow: §a${grouped(bucket.counter("sinceSorrow").toLong())}")
        if (bucket.counter("combo") > 0) out.add("§7Max Kill Combo: §a${grouped(bucket.counter("combo").toLong())}")
        val drops = bucket.counter("magicFindDrops")
        if (drops > 0) out.add("§7Avg Magic Find: §b${short(bucket.counter("magicFind") / drops)}")
        return out + listLines()
    }

    override fun diagnosticState(): String = "mist=$inMist bestiary=${bestiary != null} ${super.diagnosticState()}"
}

private val COUNT_LEECHED = BooleanSetting("Count Leeched Dragons", false)

/** Ender dragons, one list per type: eyes you placed, the loot dropped for your weight, fragments, pearls, essence. */
object DragonProfitModule : ListedProfitTracker(
    "Dragon Profit Tracker",
    "Dragon loot against the Summoning Eyes you placed, per dragon type, with dragons per hour.",
    Category.COMBAT,
    "dragon",
    "DragonProfitTrackerItems",
    "items",
    listOf(COUNT_LEECHED),
) {
    private const val LIST = "DragonProfitTrackerItems"
    private const val SCAN_TICKS = 20L
    private const val MAIN_DROP_WEIGHT = 290.0
    private const val PET = "Ender Dragon"
    private const val GOLD = 0xFFAA00

    private class Fight(val type: String, val weight: Double, val place: Int) {
        val seen = HashSet<UUID>()
        val loot = LinkedHashMap<String, Long>()
    }

    private var eyes = 0
    private var type: String? = null
    private var ending: String? = null
    private var topDamage = 0.0
    private var fight: Fight? = null
    private var tickCount = 0L

    override val fallbackTitle: String get() = "Dragons"

    override fun islands(): Set<Island> = setOf(Island.THE_END)

    private fun title(type: String): String = type.lowercase(Locale.ROOT).replaceFirstChar { it.uppercase(Locale.ROOT) } + " Dragon"

    override fun onWorldChanged() {
        eyes = 0
        type = null
        ending = null
        fight = null
        super.onWorldChanged()
    }

    override fun onGain(gain: ItemGainFeed.Gain) = Unit

    override fun onChat(plain: String, message: Component) {
        val line = plain.trim()
        // Player chat could quote the eye lines; server lines have no `name: ` prefix.
        if (':' !in line) {
            if (ActivityRules.EYE_PLACED.containsMatchIn(line)) eyes++
            if (ActivityRules.EYE_RECOVERED.containsMatchIn(line)) eyes = maxOf(0, eyes - 1)
        }
        ActivityRules.DRAGON_SPAWN.matchEntire(line)?.let {
            val name = it.groupValues[1].uppercase(Locale.ROOT)
            type = name
            fight = null
            if (eyes > 0) use(name, title(name), "SUMMONING_EYE", eyes.toLong())
        }
        if (line == ActivityRules.EGG_SPAWNED) {
            fight?.let { diagnostics.event("LOOT_NOT_SEEN type=${it.type} weight=${it.weight}") }
            fight = null
        }
        ActivityRules.DRAGON_DOWN.matchEntire(plain)?.let {
            ending = it.groupValues[1].uppercase(Locale.ROOT)
            topDamage = 0.0
        }
        val down = ending ?: return
        ActivityRules.LEADER.find(plain)?.let { topDamage = number(it.groupValues[1]) }
        ActivityRules.YOUR_DAMAGE.find(plain)?.let { end(down, number(it.groupValues[1]), it.groupValues[2].toIntOrNull() ?: 0) }
    }

    private fun end(down: String, damage: Double, place: Int) {
        val weight = ActivityRules.dragonWeight(place, eyes, topDamage, damage)
        val counts = eyes > 0 || COUNT_LEECHED.value()
        diagnostics.event("DRAGON_END type=$down eyes=$eyes place=$place weight=$weight counts=$counts")
        if (counts && damage > 0) {
            count(down, title(down), "dragons")
            record(down, title(down), "ESSENCE_DRAGON", if (down == "SUPERIOR") 10 else 5, "essence")
        }
        fight = if (counts) Fight(down, weight, place) else null
        ending = null
        eyes = 0
    }

    private fun number(text: String): Double = text.replace(",", "").toDoubleOrNull() ?: 0.0

    /** The loot lies on the ground as named armor stands until the egg returns. */
    override fun update(nowMs: Long) {
        super.update(nowMs)
        val fight = fight ?: return
        if (++tickCount % SCAN_TICKS != 0L || DropLists.get(LIST) == null) return
        val level = Minecraft.getInstance().level ?: return
        for (stand in level.entitiesForRendering()) {
            if (stand !is ArmorStand || stand.uuid in fight.seen) continue
            val tag = stand.customName ?: continue
            val (name, amount) = ActivityRules.stackName(ChatText.plain(tag.string))
            val id = (if (PET in name && name.startsWith("[Lvl")) pet(tag) else ProfitItems.id(name)) ?: continue
            if (!listed(id)) continue
            fight.seen.add(stand.uuid)
            fight.loot.merge(id, amount, Long::plus)
        }
        // A heavy enough fight has one main drop; wait for it.
        val heavy = fight.weight >= MAIN_DROP_WEIGHT
        if (heavy && fight.loot.isEmpty()) return
        val rest = fight.weight - if (heavy) dropWeight(fight.loot.keys.first()) else 0.0
        for ((id, amount) in ActivityRules.dragonShare(rest, fight.place, fight.type)) fight.loot.merge(id, amount, Long::plus)
        for ((id, amount) in fight.loot) if (amount > 0) record(fight.type, title(fight.type), id, amount, "loot")
        this.fight = null
    }

    private fun pet(tag: Component): String {
        val gold = "§6$PET" in tag.string || tag.toFlatList().any { PET in it.string && it.style.color?.value == GOLD }
        return if (gold) "ENDER_DRAGON;4" else "ENDER_DRAGON;3"
    }

    private fun dropWeight(id: String): Double {
        val items = DropLists.get(LIST)?.get("items") as? JsonObject
        return (items?.get(id) as? JsonObject)?.get("weight")?.asDouble ?: 0.0
    }

    override fun footer(bucket: ProfitRules.Bucket, summary: ProfitRules.Summary, activeMs: Long, total: Boolean): List<String> =
        listOf("§7Dragons: ${rated(bucket.counter("dragons"), activeMs)}") + listLines()

    override fun diagnosticState(): String = "eyes=$eyes type=${type ?: "none"} looting=${fight != null} ${super.diagnosticState()}"
}

/** Experimentation Table: the rewards on a finished experiment's menu, Enchanting Exp, XP bottle costs and bits. */
object ExperimentProfitModule : ProfitTrackerModule(
    "Experiment Profit Tracker",
    "Value of your Experimentation Table rewards against the XP bottles you used, with Enchanting Exp.",
    Category.ENCHANTING,
    "experiments",
    "profit_experiments",
    ProfitSettings(),
) {
    private const val KEY = "experiments"
    private const val NAME = "Experiments"
    private const val COMMIT_TICKS = 3
    private const val TABLE_RADIUS = 15.0
    private val BOTTLE_SLOTS = setOf(11, 12, 14, 15)

    private class Result(val superpairs: Boolean, val exp: Long, val items: List<String>, val bottles: Boolean)

    private var superpairs = false
    private var queued: Result? = null
    private var closedTicks = 0
    private var lastLore = 0
    private var bottles: Map<String, Long> = emptyMap()
    private var table: Vec3? = null
    private var unread = 0

    override val fallbackTitle: String get() = NAME

    override fun islands(): Set<Island> = setOf(Island.PRIVATE_ISLAND)

    private fun resetTable() {
        superpairs = false
        queued = null
        closedTicks = 0
        lastLore = 0
        bottles = emptyMap()
        table = null
    }

    override fun onEnable() {
        resetTable()
        super.onEnable()
    }

    override fun onWorldChanged() {
        resetTable()
        super.onWorldChanged()
    }

    override fun onGain(gain: ItemGainFeed.Gain) = Unit

    private fun heldBottles(player: Player): Map<String, Long> {
        val out = HashMap<String, Long>()
        for (slot in 0 until 36) {
            val stack = player.inventory.getItem(slot)
            val id = SkyblockItems.readTag(stack)?.let(SkyblockItemIds::neuName) ?: continue
            if (ActivityRules.isExpBottle(id)) out.merge(id, stack.count.toLong(), Long::plus)
        }
        return out
    }

    override fun update(nowMs: Long) {
        if (!onActivityIsland()) return
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        val screen = mc.gui.screen() as? AbstractContainerScreen<*>
        val title = screen?.let { ChatText.plain(it.title.string).trim() }.orEmpty()
        val over = ActivityRules.EXPERIMENT_OVER.matches(title)
        if (screen != null && (over || title == "Experimentation Table" || ActivityRules.EXPERIMENT_TITLE.matches(title))) {
            table = player.position()
            ActivityRules.EXPERIMENT_TITLE.matchEntire(title)?.let { superpairs = it.groupValues[1] == "Superpairs" }
            if (over) readResult(screen) else bottles = heldBottles(player)
        }
        if (over) {
            closedTicks = 0
            return
        }
        // The result counts once its menu is gone, so a declined one never does.
        val result = queued
        if (result != null) {
            if (++closedTicks >= COMMIT_TICKS) commit(result, player)
            return
        }
        // shortcut: bottles that leave the inventory with no menu open, close to the table, count as used there.
        val at = table ?: return
        if (screen != null || player.position().distanceTo(at) > TABLE_RADIUS) return
        val held = heldBottles(player)
        for ((id, before) in bottles) {
            val used = before - (held[id] ?: 0L)
            if (used > 0) use(KEY, NAME, id, used)
        }
        bottles = held
    }

    private fun readResult(screen: AbstractContainerScreen<*>) {
        val slots = screen.menu.slots
        for (index in if (superpairs) intArrayOf(13, 11) else intArrayOf(11, 13)) {
            val stack = slots.getOrNull(index)?.item ?: continue
            val lines = stack.get(DataComponents.LORE)?.lines() ?: continue
            val plain = lines.map { ChatText.plain(it.string) }
            val result = ActivityRules.experimentOver(plain) ?: continue
            val hash = plain.hashCode()
            if (hash == lastLore) return
            lastLore = hash
            var exp = 0L
            var bottleReward = false
            val items = ArrayList<String>()
            for (reward in result.rewards) {
                val gained = ActivityRules.enchantingExp(reward.name)
                if (gained != null) {
                    exp += gained
                } else if (reward.name.endsWith("Experience Bottle")) {
                    bottleReward = true
                } else {
                    val id = if (reward.name == "Guardian") guardian(lines[reward.line]) else ProfitItems.id(reward.name)
                    if (id == null) {
                        unread++
                        diagnostics.event("UNRESOLVED name=${reward.name.take(48)}")
                    } else {
                        items.add(id)
                    }
                }
            }
            val type = ChatText.plain(stack.hoverName.string).trim()
            queued = Result(type == "Superpairs", exp, items, bottleReward)
            diagnostics.event("RESULT type=${type.take(24)} stakes=${result.stakes.take(24)} rewards=${result.rewards.size} exp=$exp")
            return
        }
    }

    private fun commit(result: Result, player: Player) {
        queued = null
        closedTicks = 0
        if (result.superpairs) count(KEY, NAME, "experiments")
        if (result.exp > 0) count(KEY, NAME, "exp", result.exp.toDouble())
        for (id in result.items) record(KEY, NAME, id, 1, "result")
        if (result.bottles) {
            val held = heldBottles(player)
            for ((id, n) in held) {
                val gained = n - (bottles[id] ?: 0L)
                if (gained > 0) record(KEY, NAME, id, gained, "bottle")
            }
            bottles = held
        }
    }

    /** Declining drops the queued result; buying a bottle in its menu is a cost. */
    fun onSlotClick(screen: AbstractContainerScreen<*>, slot: Slot?, slotId: Int) {
        if (!isEnabled() || !onActivityIsland()) return
        val stack = slot?.item ?: return
        if (queued != null && ChatText.plain(stack.hoverName.string).trim() == "Decline") {
            queued = null
            diagnostics.event("DECLINED")
        }
        if (slotId !in BOTTLE_SLOTS || ChatText.plain(screen.title.string).trim() != "Bottles of Enchanting") return
        val id = SkyblockItems.readTag(stack)?.let(SkyblockItemIds::neuName) ?: return
        // With one already in the inventory Hypixel uses that instead of buying.
        val player = Minecraft.getInstance().player ?: return
        if (ActivityRules.isExpBottle(id) && id !in heldBottles(player)) use(KEY, NAME, id, 1)
    }

    override fun onChat(plain: String, message: Component) {
        val charge = ActivityRules.EXPERIMENT_RENEW.find(plain) ?: return
        ActivityRules.RENEW_BITS[charge.groupValues[1]]?.let { count(KEY, NAME, "bits", it) }
    }

    private fun guardian(line: Component): String? {
        val color = line.toFlatList().firstOrNull { "Guardian" in it.string }?.style?.color?.value ?: return null
        val rarity = SkyblockRarity.entries.take(6).indexOfFirst { it.color(true) == color }
        return if (rarity < 0) null else "GUARDIAN;$rarity"
    }

    override fun footer(bucket: ProfitRules.Bucket, summary: ProfitRules.Summary, activeMs: Long, total: Boolean): List<String> {
        val out = ArrayList<String>()
        out.add("§7Experiments: ${rated(bucket.counter("experiments"), activeMs)}")
        if (bucket.counter("exp") > 0) out.add("§7Enchanting Exp: §b${grouped(bucket.counter("exp").toLong())}")
        if (bucket.counter("bits") > 0) out.add("§7Bits spent: §c${grouped(bucket.counter("bits").toLong())}")
        return out
    }

    override fun diagnosticState(): String =
        "queued=${queued != null} bottles=${bottles.size} unresolved=$unread island=${HypixelModApi.currentIsland()}"
}
