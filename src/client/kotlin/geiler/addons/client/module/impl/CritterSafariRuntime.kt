package geiler.addons.client.module.impl

import geiler.addons.client.entity.ClientEntitySnapshot
import geiler.addons.client.entity.Nameplates
import geiler.addons.client.hunting.Critter
import geiler.addons.client.hunting.CritterChatParser
import geiler.addons.client.hunting.CritterEvent
import geiler.addons.client.hunting.CritterSpecies
import geiler.addons.client.hunting.FoundTrade
import geiler.addons.client.hunting.MarkerRules
import geiler.addons.client.hunting.SafariRun
import geiler.addons.client.hunting.SafariStats
import geiler.addons.client.hunting.SafariVisibility
import geiler.addons.client.hunting.ShardPriceFeed
import geiler.addons.client.hunting.TradeBook
import geiler.addons.client.hunting.TradeLines
import geiler.addons.client.hunting.TradeParser
import geiler.addons.client.hunting.TradeSpot
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.location.SafariBiome
import geiler.addons.client.profit.ProfitStore
import geiler.addons.client.slayer.SlayerPairingRules
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3
import java.util.LinkedHashMap
import java.util.UUID
import java.util.function.Predicate

/** One labelled critter the client knows about. [visible] (a line to it) is only worked out when asked. */
class CritterSighting(val critter: Critter, val sparkling: Boolean, val label: Entity, val body: Entity?) {
    val visible: Boolean by lazy { SafariVisibility.hasLineTo(body ?: label) }
    fun position(): Vec3 = (body ?: label).position()
}

/** Where a chat line is sent. */
enum class Audience(val command: String?) { NOBODY(null), PARTY("pc"), ALL("ac") }

/**
 * The live Critter Safari run and everything the Critter modules share: the run tally, the Hunter trades,
 * the hotspot, one entity sweep of labelled critters, and the preset world state. It runs while any Critter module
 * is enabled and is otherwise idle. All of it is client-thread state.
 *
 * A run opens on arrival at the Safari (not on the entry banner, which names whoever warped the party in, so a
 * non-leader never sees their own name) and closes after the player has been away for a grace period with no
 * recent catch. The finished run stays as [lastRun] so `/critters` still works after leaving.
 */
object CritterSafari {
    private const val LEAVE_GRACE_TICKS = 40
    private const val AWAY_TICKS = 100
    private const val RECENT_ACTIVITY_MILLIS = 60_000L
    private const val SWEEP_TICKS = 5
    private const val SWEEP_RADIUS = 64.0
    private const val MAX_SIGHTINGS = 256
    private const val MAX_LATCHED_CRITTERS = 512
    private const val BODY_PAIR_RADIUS = 3.0
    private const val BODY_PAIR_RADIUS_SQ = BODY_PAIR_RADIUS * BODY_PAIR_RADIUS
    private const val MAX_QUEUE = 8
    private const val SEND_GAP_TICKS = 20L

    var run: SafariRun? = null
        private set
    var lastRun: SafariRun? = null
        private set
    val stats = SafariStats()
    private val statsStore = ProfitStore("critter-safari-total.json", SafariStats.Data::class.java, SafariStats::Data)
    private var statsLoaded = false
    val trades = TradeBook()
    private val tradeParser = TradeParser()
    private val tradeSpots = HashMap<String, TradeSpot>()
    var hotspot: SafariBiome? = null
        private set
    var moundsBroken = 0
        private set
    var moundRockmites = 0
        private set

    private val sightingList = ArrayList<CritterSighting>()
    private val critterLatch = CritterLatch(MAX_LATCHED_CRITTERS)
    private var previousIds: Set<UUID> = emptySet()
    private var fresh: List<CritterSighting> = emptyList()
    private var macawVisible = false

    private var ticksAway = 0
    private var arrivalStartsRun = true
    private var lastEventMillis = 0L
    private var startedBy = "none"
    private var sweepTicks = 0
    private var tick = 0L
    private var lastSend = Long.MIN_VALUE
    private val outbox = ArrayDeque<String>()
    private val announcedBiomes = java.util.EnumSet.noneOf(SafariBiome::class.java)
    private var announcedAllButMacaw = false
    private var announcedAllDone = false

    private var runWorld: Any? = null
    private var runServer: String = ""
    var instanceResets = 0
        private set

    /** Whether the world object changed under a live run while still in the Safari, i.e. the player warped to a new instance. */
    @JvmStatic
    fun worldSwapped(inSafari: Boolean, hasRun: Boolean, previous: Any?, current: Any?): Boolean =
        inSafari && hasRun && previous != null && current != null && previous !== current

    /**
     * Whether the Safari instance changed under a live run: either the client level swapped from the run's bound
     * level, or Hypixel reported a different server name. Neither [runWorld] nor [runServer] is cleared by transient
     * `null` levels or non-Safari ticks, so late location packets and rapid re-warps still reset cleanly.
     */
    @JvmStatic
    fun instanceChanged(
        inSafari: Boolean,
        hasRun: Boolean,
        boundWorld: Any?,
        currentWorld: Any?,
        boundServer: String,
        currentServer: String,
    ): Boolean {
        if (!inSafari || !hasRun) return false
        if (boundWorld != null && currentWorld != null && boundWorld !== currentWorld) return true
        return boundServer.isNotEmpty() && currentServer.isNotEmpty() && boundServer != currentServer
    }

    fun ensureStatsLoaded() {
        if (statsLoaded) return
        statsLoaded = true
        stats.load(statsStore.load())
    }

    fun persistStats(force: Boolean = true) {
        if (!statsLoaded) return
        statsStore.save(stats.total, stats.changes, System.currentTimeMillis(), force)
    }

    fun resetSession() {
        ensureStatsLoaded()
        stats.resetSession(System.currentTimeMillis())
    }

    fun resetTotal() {
        ensureStatsLoaded()
        stats.resetTotal()
        persistStats(force = true)
    }

    /** Whether a critter counts toward the nearby tally: in line of sight, or anywhere in range with Count Through Walls on. */
    @JvmStatic
    fun countsNearby(visible: Boolean, throughWalls: Boolean): Boolean = visible || throughWalls

    fun sightings(): List<CritterSighting> = sightingList

    fun inSafari(): Boolean = HypixelModApi.currentIsland() == Island.SAFARI

    /** Whether any Critter module is switched on, which is what keeps this running. */
    fun active(): Boolean =
        CritterTrackerModule.INSTANCE.isEnabled() || CritterMarkersModule.INSTANCE.isEnabled() || CritterAlertsModule.INSTANCE.isEnabled() ||
            CapsulePredictModule.INSTANCE.isEnabled() || CritterPredictModule.INSTANCE.isEnabled() || SafariMapModule.INSTANCE.isEnabled()

    fun selfName(): String = Minecraft.getInstance().user.name

    /** The live run, or the last finished one. */
    fun currentOrLast(): SafariRun? = run ?: lastRun

    // ---- lifecycle ----

    fun startRun(trigger: String) {
        ensureStatsLoaded()
        val now = System.currentTimeMillis()
        val finished = run
        run = SafariRun(selfName(), now).also { it.uniqueOnly = CritterTrackerModule.INSTANCE.uniqueOnly() }
        if (finished != null && !finished.isEmpty()) lastRun = finished
        runWorld = if (inSafari()) Minecraft.getInstance().level else null
        runServer = if (inSafari()) HypixelModApi.serverName() else ""
        startedBy = trigger
        lastEventMillis = now
        stats.onRunStart(now)
        announcedBiomes.clear()
        announcedAllButMacaw = false
        announcedAllDone = false
        trades.reset()
        tradeParser.reset()
        tradeSpots.clear()
        hotspot = null
        moundsBroken = 0
        moundRockmites = 0
        macawVisible = false
        critterLatch.clear()
        outbox.clear()
        CritterSafariWorld.reset()
        CritterAlertsModule.INSTANCE.onRunStart()
    }

    private fun endRun() {
        val finished = run ?: return
        run = null
        runWorld = null
        runServer = ""
        critterLatch.clear()
        finished.endedAtMillis = lastEventMillis.coerceAtLeast(finished.startedAtMillis + 1)
        if (!finished.isEmpty()) lastRun = finished
        persistStats(force = true)
    }

    /** Wipes the live run without waiting to leave the island (`/critters reset`). */
    fun resetRun() = startRun("command")

    fun tick() {
        tick++
        if (!active()) {
            if (run != null) endRun()
            sightingList.clear()
            critterLatch.clear()
            outbox.clear()
            return
        }
        flushOutbox()
        ensureStatsLoaded()

        val now = System.currentTimeMillis()
        val inSafariNow = inSafari()
        val world: Any? = Minecraft.getInstance().level
        val server = HypixelModApi.serverName()
        stats.tick(inSafariNow, now)
        statsStore.save(stats.total, stats.changes, now, false)

        if (inSafariNow) {
            if (ticksAway >= AWAY_TICKS) arrivalStartsRun = true
            ticksAway = 0
            if (arrivalStartsRun || run == null) {
                arrivalStartsRun = false
                startRun("arrival")
            } else if (instanceChanged(true, true, runWorld, world, runServer, server)) {
                // Warping to another Safari instance (directly or via a brief trip out) swaps level and/or server name.
                instanceResets++
                sightingList.clear()
                critterLatch.clear()
                previousIds = emptySet()
                startRun("instance")
            } else {
                if (runWorld == null && world != null) runWorld = world
                if (runServer.isEmpty() && server.isNotEmpty()) runServer = server
            }
        } else {
            if (world != null && runWorld != null && world !== runWorld) critterLatch.clear()
            ticksAway++
            val quiet = now - lastEventMillis >= RECENT_ACTIVITY_MILLIS
            if (run != null && quiet && ticksAway >= LEAVE_GRACE_TICKS) endRun()
            sightingList.clear()
            critterLatch.clear()
            val tracker = CritterTrackerModule.INSTANCE
            if (tracker.isEnabled() && tracker.shardValueOn() && tracker.showsHere()) {
                ShardPriceFeed.tick(now, true)
            }
            return
        }

        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val player = mc.player ?: return
        val tracker = CritterTrackerModule.INSTANCE
        val markers = CritterMarkersModule.INSTANCE

        run?.uniqueOnly = tracker.uniqueOnly()
        ShardPriceFeed.tick(now, tracker.isEnabled() && tracker.shardValueOn() && run != null)

        if (++sweepTicks >= SWEEP_TICKS) {
            sweepTicks = 0
            sweep(level, player)
        }
        val counts = tracker.isEnabled() && tracker.countsOn()
        CritterSafariWorld.tick(
            sightingList, fresh,
            wallsAndPerches = markers.wantsWalls() || counts,
            beesWanted = markers.wantsBees(),
            moundsWanted = markers.wantsMounds() || counts,
        )
        fresh = emptyList()
        run?.let { updateUnavailable(it) }
        watchMacaw()
    }

    /** Snoozle comes from the breakable Cavern walls: once every wall is broken and none was seen or caught, none can. */
    private fun updateUnavailable(run: SafariRun) {
        val snoozle = CritterSpecies.byName("Snoozle") ?: return
        val gone = MarkerRules.snoozleGone(CritterSafariWorld.snooper.allBroken(), run.partyCatches(snoozle), run.nearby(snoozle))
        run.unavailable = if (gone) setOf(snoozle) else emptySet()
    }

    /** One pass over labelled critters; labels first seen this pass are kept as [fresh] for edge-triggered logic. */
    private fun sweep(level: ClientLevel, player: LocalPlayer) {
        val limit = SWEEP_RADIUS * SWEEP_RADIUS
        val ids = HashSet<UUID>()
        val newOnes = ArrayList<CritterSighting>()
        val bodies = ArrayList<LivingEntity>()
        val unlatched = ArrayList<UnlatchedLabel>()

        critterLatch.prune { latched ->
            val body = level.getEntity(latched.bodyId)
            val label = level.getEntity(latched.labelId)
            body == null || body.isRemoved || !body.isAlive || body.uuid != latched.bodyUuid ||
                label == null || label.isRemoved
        }

        sightingList.clear()
        for (entity in ClientEntitySnapshot.nearby(level, player, SWEEP_RADIUS)) {
            if (entity is LivingEntity && entity !is Player && Nameplates.hasBody(entity)) {
                bodies.add(entity)
            }
            if (sightingList.size + unlatched.size >= MAX_SIGHTINGS) continue
            if (!entity.hasCustomName() || entity.distanceToSqr(player) > limit) continue
            val text = entity.customName?.string ?: continue
            val sparkling = CritterSpecies.sparkling(text)
            val critter = CritterSpecies.byName(sparkling ?: CritterSpecies.named(text)) ?: continue
            val isSparkling = sparkling != null

            val latched = critterLatch.get(entity.id)
            if (latched != null && latched.species == critter && latched.sparkling == isSparkling) {
                val body = level.getEntity(latched.bodyId)
                if (body != null && !body.isRemoved && body.isAlive && body.uuid == latched.bodyUuid) {
                    val sighting = CritterSighting(critter, isSparkling, entity, body)
                    sightingList.add(sighting)
                    ids.add(entity.uuid)
                    if (entity.uuid !in previousIds) newOnes.add(sighting)
                    continue
                }
                critterLatch.remove(entity.id)
            }
            unlatched.add(UnlatchedLabel(entity, critter, isSparkling))
        }

        if (unlatched.isNotEmpty()) {
            val bodyById = HashMap<Int, LivingEntity>(bodies.size * 2 + 1)
            for (body in bodies) bodyById[body.id] = body
            for (item in unlatched) {
                if (sightingList.size >= MAX_SIGHTINGS) break
                val label = item.label
                val body: Entity? = if (label !is Player && Nameplates.hasBody(label)) {
                    label
                } else {
                    val candidates = ArrayList<SlayerPairingRules.Candidate>()
                    for (candidate in bodies) {
                        if (candidate === label) continue
                        val distSq = Nameplates.labelDistanceSqr(
                            candidate.x, candidate.y, candidate.z, candidate.bbHeight.toDouble(),
                            label.x, label.y, label.z,
                        )
                        if (distSq <= BODY_PAIR_RADIUS_SQ) {
                            candidates.add(SlayerPairingRules.Candidate(candidate.id, distSq))
                        }
                    }
                    val pickedId = SlayerPairingRules.pick(label.id, -1, candidates)
                    if (pickedId >= 0) bodyById[pickedId] else null
                }
                if (body != null) {
                    critterLatch.latch(body.id, body.uuid, label.id, item.critter, item.sparkling)
                }
                val sighting = CritterSighting(item.critter, item.sparkling, label, body)
                sightingList.add(sighting)
                ids.add(label.uuid)
                if (label.uuid !in previousIds) newOnes.add(sighting)
            }
        }
        previousIds = ids
        fresh = newOnes

        val run = run ?: return
        if (!CritterTrackerModule.INSTANCE.nearbyOn()) {
            run.setNearby(emptyMap())
            return
        }
        val counts = HashMap<Critter, Int>()
        val throughWalls = CritterTrackerModule.INSTANCE.nearbyThroughWalls()
        for (s in sightingList) if (countsNearby(s.visible, throughWalls)) counts.merge(s.critter, 1, Int::plus)
        run.setNearby(counts)
    }

    private class UnlatchedLabel(val label: Entity, val critter: Critter, val sparkling: Boolean)

    /** Confirmed critter label-to-body pairing latched across sweeps. */
    data class LatchedCritter(
        val bodyId: Int,
        val bodyUuid: UUID,
        val labelId: Int,
        val species: Critter,
        val sparkling: Boolean,
    )

    /** Bounded FIFO latch (cap 512 by default) keyed by label entity id. */
    class CritterLatch @JvmOverloads constructor(capacity: Int = MAX_LATCHED_CRITTERS) {
        private val cap = maxOf(1, capacity)
        private val entries = LinkedHashMap<Int, LatchedCritter>()

        fun size(): Int = entries.size

        fun get(labelId: Int): LatchedCritter? = entries[labelId]

        fun latch(bodyId: Int, bodyUuid: UUID, labelId: Int, species: Critter, sparkling: Boolean): LatchedCritter {
            val entry = LatchedCritter(bodyId, bodyUuid, labelId, species, sparkling)
            if (!entries.containsKey(labelId) && entries.size >= cap) {
                val oldest = entries.keys.iterator()
                if (oldest.hasNext()) {
                    oldest.next()
                    oldest.remove()
                }
            }
            entries[labelId] = entry
            return entry
        }

        fun remove(labelId: Int): Boolean = entries.remove(labelId) != null

        fun prune(isInvalid: Predicate<LatchedCritter>) {
            val it = entries.values.iterator()
            while (it.hasNext()) {
                if (isInvalid.test(it.next())) it.remove()
            }
        }

        fun values(): Collection<LatchedCritter> = entries.values

        fun clear() = entries.clear()
    }

    /** A Macaw in plain sight, announced once when it appears (not on every sweep it stands there). */
    private fun watchMacaw() {
        val seen = sightingList.firstOrNull { it.critter == CritterSpecies.MACAW && it.visible }
        if (seen != null && !macawVisible) {
            val p = seen.position()
            CritterAlertsModule.INSTANCE.onMacawSpawn(TradeSpot(SafariBiome.FOREST, p.x.toInt(), p.y.toInt(), p.z.toInt()))
        }
        macawVisible = seen != null
    }

    // ---- chat ----

    /** Feeds one plain chat line (colour codes already stripped). */
    fun onChat(plain: String) {
        if (!active()) return
        val line = CritterChatParser.clean(plain)
        if (line.isEmpty()) return

        // Anything a player can type, a player can quote: typed lines only ever carry shared trades.
        if (CritterChatParser.playerSaid(line)) {
            onPartyLine(line)
            return
        }

        val event = CritterChatParser.parse(line)
        if (event != null) {
            onEvent(event)
            return
        }
        CritterChatParser.hotspot(line)?.let {
            hotspot = it
            CritterAlertsModule.INSTANCE.onHotspot(it)
            return
        }
        if (line.startsWith("The mound falls apart, but nothing is inside")) {
            moundsBroken++
        } else if (line.startsWith("The mound fell apart, revealing")) {
            moundsBroken++
            moundRockmites++
        }
        onTradeLine(line)
        CritterAlertsModule.INSTANCE.onGameLine(line)
    }

    private fun onEvent(event: CritterEvent) {
        ensureStatsLoaded()
        // A catch or capsule throw only happens in the Safari, so it opens a run even if arrival was missed.
        if (run == null) startRun("first catch")
        val current = run ?: return
        val now = System.currentTimeMillis()
        lastEventMillis = now
        current.record(event)
        stats.record(event, now)
        val critter = event.critter ?: return
        if (!event.isCatch()) return
        CritterAlertsModule.INSTANCE.onCatch(critter)
        for (biome in SafariBiome.values()) {
            if (biome in announcedBiomes || !current.biomeComplete(biome)) continue
            announcedBiomes.add(biome)
            CritterAlertsModule.INSTANCE.onBiomeComplete(biome)
        }
        if (!announcedAllDone && current.dexComplete()) {
            announcedAllDone = true
            announcedAllButMacaw = true
            CritterAlertsModule.INSTANCE.onAllDone()
        } else if (!announcedAllButMacaw && current.allCaughtExcept(CritterSpecies.MACAW)) {
            announcedAllButMacaw = true
            CritterAlertsModule.INSTANCE.onAllButMacaw()
        }
    }

    // ---- trades ----

    private fun onTradeLine(line: String) {
        val player = Minecraft.getInstance().player
        val offer = tradeParser.parse(line)
        tradeParser.offerJustRegistered()?.let { npc ->
            // Where the dialog opened, not where it finished: the two lines are seconds apart.
            if (player != null) {
                val p = player.blockPosition()
                if (tradeSpots.size < 16) tradeSpots[npc] = TradeSpot(SafariBiome.current(), p.x, p.y, p.z)
            }
        }
        if (offer != null) {
            val spot = tradeSpots[offer.npc]
            if (trades.add(FoundTrade(offer, spot))) CritterAlertsModule.INSTANCE.onTradeFound(offer, spot)
        }
        // The one NPC-independent completion line: every Hunter thanks you differently and Harry sometimes not at all.
        TradeLines.given(line)?.let { critter ->
            if (trades.take(critter)) CritterAlertsModule.INSTANCE.onTradeTaken(critter)
        }
    }

    /** A partymate's trade announcement (this mod's wording, or Critter Mod's) or taken line, read off party chat. */
    private fun onPartyLine(line: String) {
        val (sender, text) = TradeLines.partyLine(line) ?: return
        if (sender == selfName() || !CritterAlertsModule.INSTANCE.readsSharedTrades()) return
        TradeLines.parseShared(text)?.let { shared ->
            val offer = geiler.addons.client.hunting.TradeOffer(shared.npc, shared.critter, shared.item)
            trades.add(FoundTrade(offer, shared.spot))
            return
        }
        TradeLines.parseTaken(text)?.let { trades.take(it) }
    }

    // ---- output ----

    /** Local chat line, prefixed so it reads as the mod's. */
    fun say(text: String, style: ChatFormatting = ChatFormatting.WHITE) {
        Minecraft.getInstance().gui?.hud?.chat?.addClientSystemMessage(
            Component.literal("[Critters] ").withStyle(ChatFormatting.GOLD).append(Component.literal(text).withStyle(style)),
        )
    }

    /** Queues a line for party or all chat. Spaced out and bounded so a burst of alerts cannot trip Hypixel's chat limits. */
    fun post(audience: Audience, message: String) {
        val command = audience.command ?: return
        if (outbox.size >= MAX_QUEUE) outbox.removeFirst()
        outbox.addLast("$command $message")
    }

    private fun flushOutbox() {
        if (outbox.isEmpty() || tick - lastSend < SEND_GAP_TICKS) return
        val player = Minecraft.getInstance().player ?: return
        lastSend = tick
        player.connection.sendCommand(outbox.removeFirst())
    }

    /** Bounded, player-free state for the diagnostic STATUS lines. */
    fun summary(): String {
        val r = run
        return "inSafari=${inSafari()} run=${if (r == null) "none" else "open"} startedBy=$startedBy instanceResets=$instanceResets " +
            "party=${r?.partyUnique() ?: 0}/${CritterSpecies.count()} own=${r?.ownUnique() ?: 0} " +
            "catches=${r?.partyTotal() ?: 0} shards=${r?.totalShards() ?: 0} trades=${trades.all().size} " +
            "sightings=${sightingList.size} mounds=${CritterSafariWorld.moundCount()} " +
            "snooperLeft=${CritterSafariWorld.snooper.remaining()} troodonLeft=${CritterSafariWorld.troodon.remaining()} " +
            "prices=${ShardPriceFeed.status(System.currentTimeMillis())} queued=${outbox.size}"
    }
}
