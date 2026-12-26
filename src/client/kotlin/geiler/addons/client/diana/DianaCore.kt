package geiler.addons.client.diana

import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.pricing.SkyblockItemIds
import geiler.addons.client.profit.DropLists
import geiler.addons.client.utility.ClientChunks
import geiler.addons.client.utility.SkyblockItems
import net.fabricmc.fabric.api.event.player.AttackBlockCallback
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.tags.BlockTags
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.block.Blocks

/**
 * The Diana state the Diana modules share: whether the player is doing Diana and the burrows found from particles. No
 * settings of its own; fed by the particle packet hook, the game chat callback and the client tick, client thread only.
 */
object DianaCore {
    private const val SPADES = "events/Diana"
    private const val POLL_TICKS = 10L
    private const val ROOF_HEIGHT = 8

    /** Polls ([POLL_TICKS] ticks each) a guess may sit in particle range without burrow particles: 2 s. */
    private const val NO_PARTICLE_CHECKS = 4

    /** A spade use whose trail has not started after this long got none (no mana, or particles turned down). */
    private const val NO_TRAIL_MS = 1_500L

    /** A dig line removes one burrow; a treasure dig sends a second line right after the first. */
    private const val DIG_DEBOUNCE_MS = 500L
    private const val CHAIN_DONE = "You finished the Griffin burrow chain!"
    private const val PRUNE_TICKS = 20L

    /** A trip learned from ends when the player comes this close to the burrow dug next. */
    private const val ARRIVED_DISTANCE = 5.5
    private const val MAX_TRIP_TICKS = 400

    /** A jump this far in one tick to within [ON_WARP] blocks of a warp is that warp, not a flight. */
    private const val WARP_JUMP = 15.0
    private const val ON_WARP = 2.5
    private val DIG = Regex("""^(?:You (?:just )?dug out |You finished the Griffin burrow chain!)""")

    val burrows = BurrowMap()
    val chains = ChainSteps()
    val travel = TravelTime()

    /** Bumped on each "You finished the Griffin burrow chain!"; Diana Burrows' chain end title reads it. */
    var chainsFinished = 0
        private set

    /** A spade guess waypoint; [ticksInRange] counts ticks it was in burrow particle range with no burrow at it. */
    class Guess(val x: Int, val y: Int, val z: Int) {
        var ticksInRange = 0
    }

    /** Spade guesses, newest last; only the newest unless Remember Old Guesses keeps the earlier ones. */
    val guesses = ArrayList<Guess>()

    /** Set by Diana Burrows from its Remember Old Guesses setting. */
    var rememberOldGuesses = false

    /** One arrow's guess: [blocks]`[0]` is the current guess, the rest are sub-guesses tried next. */
    class ArrowEntry(val blocks: MutableList<IntArray>) {
        var ticksInRange = 0
    }

    val arrowGuesses = ArrayList<ArrowEntry>()

    /** Bumped when an arrow points at no block a burrow can be on. */
    var arrowFailures = 0
        private set

    /** Bumped when a spade use got no trail back within [NO_TRAIL_MS]; Diana Burrows' Particle Check reads it. */
    var spadesWithoutTrail = 0
        private set

    private val spade = SpadeGuess()
    private val arrow = ArrowGuess()
    private var spadeUsedAtMs = Long.MIN_VALUE / 2
    private var trailSinceUse = true
    private val scratch = BlockPos.MutableBlockPos()
    private val canHold = BlockTest { x, y, z -> canHold(x, y, z) }

    /** Bumped on every change a waypoint shows, so drawers rebuild only then. */
    var version = 0
        private set

    var doingDiana = false
        private set

    private var hasSpade = false
    private var ticks = 0L
    private var lastDigMs = Long.MIN_VALUE / 2

    fun inHub(): Boolean = HypixelModApi.currentIsland() == Island.HUB

    @JvmStatic
    fun onParticle(packet: ClientboundLevelParticlesPacket) {
        if (!inHub()) return
        DianaMobs.onParticle(packet)
        val type = packet.particle.type
        val now = System.currentTimeMillis()
        if (type == ParticleTypes.LARGE_SMOKE) {
            if (packet.maxSpeed == 0.01f && packet.xDist == 0f && packet.yDist == 0f && packet.zDist == 0f &&
                burrows.onSmoke(packet.x, packet.y, packet.z, now) != null
            ) version++
            return
        }
        if (type == ParticleTypes.DUST && packet.count == 0 && packet.maxSpeed == 1.0f) {
            onArrowDust(packet, now)
            return
        }
        if (type == ParticleTypes.DRIPPING_LAVA && packet.count == 2 && packet.maxSpeed == -0.5f) {
            trailSinceUse = true
            spade.onTrailParticle(packet.x, packet.y, packet.z, now, canHold)?.let { moveGuess(it) }
            return
        }
        val path = BuiltInRegistries.PARTICLE_TYPE.getKey(type)?.path ?: return
        val kind = BurrowParticles.classify(path, packet.count, packet.maxSpeed, packet.xDist, packet.yDist, packet.zDist) ?: return
        if (burrows.onParticle(kind, packet.x, packet.y, packet.z, now)) {
            version++
            // A burrow found at a guess replaces it.
            if (guesses.removeIf { burrows.at(it.x, it.y, it.z) != null }) version++
            if (arrowGuesses.removeIf { e -> e.blocks.any { burrows.at(it[0], it[1], it[2]) != null } }) version++
        }
    }

    private fun onArrowDust(packet: ClientboundLevelParticlesPacket, now: Long) {
        val band = ArrowGuess.band(packet.xDist, packet.yDist, packet.zDist) ?: return
        val ray = arrow.onDust(packet.x, packet.y, packet.z, now) ?: return
        val blocks = ArrowGuess.solve(ray, band, canHold)
        if (blocks.isEmpty()) {
            arrowFailures++
            return
        }
        if (arrowGuesses.any { e -> e.blocks[0].contentEquals(blocks[0]) }) return
        arrowGuesses.add(ArrowEntry(blocks.toMutableList()))
        chains.onArrow(ray.ox, ray.oy, ray.oz, blocks, now)
        version++
    }

    /** The spade's guess moved to [block]: replaces this use's guess, or the old ones too without Remember Old Guesses. */
    private fun moveGuess(block: IntArray) {
        if (spadeGuessOwned) guesses.removeLastOrNull() else if (!rememberOldGuesses) guesses.clear()
        spadeGuessOwned = false
        if (burrows.at(block[0], block[1], block[2]) == null && guesses.none { it.x == block[0] && it.y == block[1] && it.z == block[2] }) {
            guesses.add(Guess(block[0], block[1], block[2]))
            spadeGuessOwned = true
            chains.onSpadeGuess(block[0], block[1], block[2], System.currentTimeMillis())
        }
        version++
    }

    /** Whether the newest guess came from the current spade use, so a later particle moves it instead of adding one. */
    private var spadeGuessOwned = false

    private fun onUse(player: Player): InteractionResult {
        if (!inHub() || !isSpade(player)) return InteractionResult.PASS
        val look = player.lookAngle
        spade.onUse(player.x, player.eyeY, player.z, look.x, look.y, look.z, System.currentTimeMillis())
        spadeGuessOwned = false
        spadeUsedAtMs = System.currentTimeMillis()
        trailSinceUse = false
        return InteractionResult.PASS
    }

    private fun isSpade(player: Player): Boolean {
        val id = SkyblockItems.readTag(player.mainHandItem)?.let(SkyblockItemIds::neuName) ?: return false
        return id in DropLists.ids(SPADES, "spade_types")
    }

    /** A burrow sits on grass with air above; an unloaded block may hold one. */
    private fun canHold(x: Int, y: Int, z: Int): Boolean {
        val level = Minecraft.getInstance().level ?: return true
        scratch.set(x, y, z)
        if (!ClientChunks.isLoaded(level, scratch)) return true
        if (!level.getBlockState(scratch).`is`(Blocks.GRASS_BLOCK)) return false
        scratch.set(x, y + 1, z)
        if (!level.getBlockState(scratch).isAir) return false
        // A roof means a house; leaves and logs are a tree, which burrows can be under.
        return (y + 2..y + 1 + ROOF_HEIGHT).none { above ->
            val state = level.getBlockState(scratch.set(x, above, z))
            !state.isAir && !state.`is`(BlockTags.LEAVES) && !state.`is`(BlockTags.LOGS) && state.canOcclude()
        }
    }

    @JvmStatic
    fun register() {
        UseItemCallback.EVENT.register { player, level, _ -> if (level.isClientSide) onUse(player) else InteractionResult.PASS }
        UseBlockCallback.EVENT.register { player, level, _, hit ->
            if (level.isClientSide) arrow.onClickedBlock(hit.blockPos.x, hit.blockPos.y, hit.blockPos.z, System.currentTimeMillis())
            if (level.isClientSide) onUse(player) else InteractionResult.PASS
        }
        AttackBlockCallback.EVENT.register { _, level, _, pos, _ ->
            if (level.isClientSide && inHub()) arrow.onClickedBlock(pos.x, pos.y, pos.z, System.currentTimeMillis())
            InteractionResult.PASS
        }
    }

    /** Game chat, plain text. */
    fun onChat(plain: String) {
        if (!inHub()) return
        // Mob lines carry an exclamation first ("Oi! You dug out …"), which DIG does not.
        val mobDug = DianaMobs.mobFromDigLine(plain, DianaMobs.commonNames()) != null
        if (!mobDug && !DIG.containsMatchIn(plain)) return
        val now = System.currentTimeMillis()
        if (now - lastDigMs < DIG_DEBOUNCE_MS) return
        lastDigMs = now
        val player = Minecraft.getInstance().player ?: return
        val dug = burrows.onDig(player.x, player.y, player.z, mobDug, now)
        if (dug != null) version++
        if (plain.startsWith(CHAIN_DONE)) chainsFinished++
        ChainSteps.parse(plain)?.let { (step, max) ->
            val x = dug?.x ?: player.blockX
            val y = dug?.y ?: (player.blockY - 1)
            val z = dug?.z ?: player.blockZ
            chains.onDig(step, max, x, y, z, now)
            onTripEnd(x, y, z, step < max)
        }
        val range = BurrowMap.DIG_RANGE * BurrowMap.DIG_RANGE
        if (guesses.removeIf { sq(it.x + 0.5 - player.x) + sq(it.y + 1.0 - player.y) + sq(it.z + 0.5 - player.z) <= range }) version++
        if (arrowGuesses.removeIf { e -> e.blocks[0].let { sq(it[0] + 0.5 - player.x) + sq(it[1] + 1.0 - player.y) + sq(it[2] + 0.5 - player.z) } <= range }) version++
    }

    fun tick() {
        recordTrip()
        if (++ticks % POLL_TICKS != 0L) return
        val player = Minecraft.getInstance().player
        if (player == null || !inHub()) {
            doingDiana = false
            return
        }
        DropLists.get(SPADES)
        val spades = DropLists.ids(SPADES, "spade_types")
        hasSpade = (0 until 9).any { SkyblockItems.readTag(player.inventory.getItem(it))?.let(SkyblockItemIds::neuName) in spades }
        doingDiana = hasSpade
        if (burrows.expire(System.currentTimeMillis(), player.x, player.y, player.z, isSpade(player))) version++
        dropImpossibleGuesses()
        dropGuessesWithoutParticles(player.x, player.y, player.z)
        advanceArrowGuesses(player.x, player.y, player.z)
        if (ticks % PRUNE_TICKS == 0L) pruneChains()
        if (!trailSinceUse && System.currentTimeMillis() - spadeUsedAtMs > NO_TRAIL_MS) {
            trailSinceUse = true
            spadesWithoutTrail++
        }
    }

    /** Guesses made while their chunk was unloaded are checked once it is here. */
    private fun dropImpossibleGuesses() {
        var changed = guesses.removeIf { !canHold(it.x, it.y, it.z) }
        arrowGuesses.removeIf { e ->
            if (e.blocks.removeAll { !canHold(it[0], it[1], it[2]) }) changed = true
            e.blocks.isEmpty()
        }
        if (changed) version++
    }

    /** An arrow guess in particle range with no burrow at it moves on to its next sub-guess, or goes when none is left. */
    private fun advanceArrowGuesses(px: Double, py: Double, pz: Double) {
        val range = BurrowMap.SHOWN_RANGE * BurrowMap.SHOWN_RANGE
        var changed = false
        val gone = arrowGuesses.removeIf { e ->
            val b = e.blocks[0]
            if (sq(b[0] + 0.5 - px) + sq(b[1] + 1.0 - py) + sq(b[2] + 0.5 - pz) > range) {
                e.ticksInRange = 0
                return@removeIf false
            }
            if (++e.ticksInRange < NO_PARTICLE_CHECKS) return@removeIf false
            e.ticksInRange = 0
            e.blocks.removeAt(0)
            changed = true
            e.blocks.isEmpty()
        }
        if (gone || changed) version++
    }

    /** A guess in burrow particle range for [NO_PARTICLE_CHECKS] polls with no burrow at it has no burrow. */
    private fun dropGuessesWithoutParticles(px: Double, py: Double, pz: Double) {
        val range = BurrowMap.SHOWN_RANGE * BurrowMap.SHOWN_RANGE
        val removed = guesses.removeIf { g ->
            if (sq(g.x + 0.5 - px) + sq(g.y + 1.0 - py) + sq(g.z + 0.5 - pz) > range) {
                g.ticksInRange = 0
                false
            } else ++g.ticksInRange >= NO_PARTICLE_CHECKS
        }
        if (removed) version++
    }

    /** Chain steps go once no guess or non-Start burrow is left near them. */
    private fun pruneChains() {
        val match = ChainSteps.MATCH_DISTANCE * ChainSteps.MATCH_DISTANCE
        fun near(step: ChainSteps.Step, x: Int, y: Int, z: Int) = step.distanceSq(x.toDouble(), y.toDouble(), z.toDouble()) <= match
        val removed = chains.prune(System.currentTimeMillis()) { step ->
            guesses.any { near(step, it.x, it.y, it.z) } ||
                arrowGuesses.any { e -> e.blocks.any { near(step, it[0], it[1], it[2]) } } ||
                burrows.burrows().any { it.kind != BurrowParticles.Kind.START && near(step, it.x, it.y, it.z) }
        }
        if (removed) version++
    }

    /** "k/m" for the chain step nearest the block, or null. */
    fun stepLabel(x: Int, y: Int, z: Int): String? = chains.nearest(x, y, z)?.let { "${it.step}/${it.max}" }

    fun isChainEnd(x: Int, y: Int, z: Int): Boolean = chains.nearest(x, y, z)?.isChainEnd == true

    // The trip since the last dig, recorded per tick, to learn how fast this player flies.
    private var tripFrom: IntArray? = null
    private var tripStartMs = 0L
    private val tripMs = LongArray(MAX_TRIP_TICKS)
    private val tripX = DoubleArray(MAX_TRIP_TICKS)
    private val tripY = DoubleArray(MAX_TRIP_TICKS)
    private val tripZ = DoubleArray(MAX_TRIP_TICKS)
    private var tripTicks = 0
    private var tripWarped = false

    private fun recordTrip() {
        if (tripFrom == null) return
        val player = Minecraft.getInstance().player
        if (player == null || tripTicks == MAX_TRIP_TICKS || !inHub()) {
            tripFrom = null
            return
        }
        if (tripTicks > 0 && kotlin.math.hypot(player.x - tripX[tripTicks - 1], player.z - tripZ[tripTicks - 1]) > WARP_JUMP &&
            DianaWarps.ALL.any { kotlin.math.hypot(player.x - it.x, player.z - it.z) <= ON_WARP }
        ) tripWarped = true
        tripMs[tripTicks] = System.currentTimeMillis()
        tripX[tripTicks] = player.x
        tripY[tripTicks] = player.y
        tripZ[tripTicks] = player.z
        tripTicks++
    }

    /** A burrow at (x, y, z) was dug; the flight to it teaches [travel], and the next trip starts unless the chain ended. */
    private fun onTripEnd(x: Int, y: Int, z: Int, chainGoesOn: Boolean) {
        val from = tripFrom
        if (from != null && !tripWarped) {
            val arrived = (0 until tripTicks).firstOrNull {
                kotlin.math.sqrt(sq(tripX[it] - x - 0.5) + sq(tripY[it] - y - 1.0) + sq(tripZ[it] - z - 0.5)) <= ARRIVED_DISTANCE
            }
            if (arrived != null) travel.onTrip(kotlin.math.hypot((x - from[0]).toDouble(), (z - from[2]).toDouble()), tripMs[arrived] - tripStartMs)
        }
        tripFrom = if (chainGoesOn) intArrayOf(x, y, z) else null
        tripStartMs = System.currentTimeMillis()
        tripTicks = 0
        tripWarped = false
    }

    /** After a lobby swap the spade points at the nearest burrow and no trip runs. */
    fun onWorldChanged() {
        chains.onWorldChanged()
        tripFrom = null
    }

    private fun sq(v: Double) = v * v

    fun clear() {
        if (burrows.size() > 0 || guesses.isNotEmpty() || arrowGuesses.isNotEmpty()) version++
        burrows.clear()
        guesses.clear()
        arrowGuesses.clear()
        spade.clear()
        arrow.clear()
        chains.clear()
        DianaRoute.clear()
        tripFrom = null
    }
}
