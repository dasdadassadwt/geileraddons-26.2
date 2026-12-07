package geiler.addons.client.dojo

import geiler.addons.client.dojo.DojoRules.Test
import geiler.addons.client.entity.ClientEntitySnapshot
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.performance.PingTracker
import geiler.addons.client.tree.ChatText
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.skeleton.WitherSkeleton
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.LinkedHashMap
import java.util.Locale
import java.util.function.IntPredicate

/**
 * The one tracker of a running Dojo test, shared by the Dojo Helper (draws it) and the Dojo Macro (plays it): which test runs,
 * the Force zombies, the Mastery order and timers, the newest Swiftness block, the Control skeleton's motion, the Tenacity
 * fireballs and the Stamina holes. It runs while either module wants it ([users]).
 */
object DojoSession {
    /** Whether anybody needs the tracking now; each module adds its own "am I on" check. */
    @JvmField
    val users = ArrayList<() -> Boolean>()

    /** Event lines for the users' diagnostics. */
    @JvmField
    val logs = ArrayList<(String) -> Unit>()

    /** Block changes inside a running test, for the macro's arena. */
    @JvmField
    val blockListeners = ArrayList<(BlockPos, BlockState) -> Unit>()

    var inArena = false
        private set
    var test = Test.NONE
        private set
    var testStartMs = 0L
        private set
    private var tickCount = 0L

    val forceZombies = HashMap<Zombie, Long>()
    private const val MAX_LATCHED_ZOMBIES = 256
    private val zombieLatch = ZombieTagLatch(MAX_LATCHED_ZOMBIES)
    private var lastLatchGameTime = Long.MIN_VALUE
    val masteryOrder = ArrayList<BlockPos>()
    val masteryEnd = HashMap<BlockPos, Long>()
    var swiftnessBlock: BlockPos? = null
        private set
    var controlTarget: WitherSkeleton? = null
        private set
    var controlLastPos: Vec3? = null
        private set
    var controlPrevPos: Vec3? = null
        private set
    var controlLastUpdate = 0L
        private set
    var controlOffset: Vec3? = null
        private set
    var controlLastOffset: Vec3? = null
        private set
    val fireballs = HashMap<ArmorStand, Vec3>()
    val fireballOffsets = HashMap<ArmorStand, Vec3>()
    var staminaBase: BlockPos? = null
        private set
    var staminaHoles: List<AABB> = emptyList()
        private set
    var staminaDirections: Map<AABB, DojoRules.HoleDirection> = emptyMap()
        private set

    /** Ticks between the last two Stamina hole moves: one block per this many ticks is the wall speed. */
    var staminaTicksPerBlock = 0.0
        private set
    private var staminaLastMoveTick = -1L

    private fun wanted(): Boolean = users.any { it() }

    private fun onCrimson() = HypixelModApi.currentIsland() == Island.CRIMSON_ISLE

    fun live(): Boolean = wanted() && inArena && onCrimson()

    private fun log(line: String) = logs.forEach { it(line) }

    private fun reset() {
        test = Test.NONE
        forceZombies.clear()
        zombieLatch.clear()
        lastLatchGameTime = Long.MIN_VALUE
        masteryOrder.clear()
        masteryEnd.clear()
        swiftnessBlock = null
        controlTarget = null
        controlLastPos = null
        controlPrevPos = null
        controlOffset = null
        controlLastOffset = null
        fireballs.clear()
        fireballOffsets.clear()
        staminaBase = null
        staminaHoles = emptyList()
        staminaDirections = emptyMap()
        staminaTicksPerBlock = 0.0
        staminaLastMoveTick = -1L
    }

    fun onWorldChanged() {
        zombieLatch.clear()
        lastLatchGameTime = Long.MIN_VALUE
        if (!inArena && test == Test.NONE) return
        inArena = false
        reset()
        log("WORLD_CHANGE")
    }

    fun onChatMessage(message: String) {
        if (!wanted() || !onCrimson()) return
        val text = message.trim()
        if (text == DojoRules.START_MESSAGE) {
            inArena = true
            log("ARENA_ENTER")
            return
        }
        if (!inArena) return
        if (DojoRules.finished(text)) {
            log("TEST_END test=$test result=$text")
            inArena = false
            reset()
            return
        }
        if (test != Test.NONE) return
        val announced = DojoRules.testFrom(text) ?: return
        test = announced
        testStartMs = System.currentTimeMillis()
        log("TEST_START test=$announced")
    }

    fun pingMs(): Long {
        PingTracker.latestMs(System.nanoTime())?.let { return it.toLong() }
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return 0L
        return mc.connection?.getPlayerInfo(player.uuid)?.latency?.toLong() ?: 0L
    }

    fun tick() {
        if (!wanted()) {
            if (zombieLatch.size() > 0) zombieLatch.clear()
            lastLatchGameTime = Long.MIN_VALUE
            return
        }
        PingTracker.request(Minecraft.getInstance().connection, System.nanoTime())
        tickCount++
        if (!live()) return
        if (test == Test.FORCE || test == Test.DISCIPLINE) {
            updateZombieLatch()
        }
        // Skyblocker updates Stamina and Control every 3 ticks.
        if (tickCount % 3L == 0L) when (test) {
            Test.STAMINA -> updateStamina()
            Test.CONTROL -> updateControl()
            else -> {}
        }
        if (tickCount % 20L == 0L) {
            forceZombies.keys.removeIf { it.isRemoved || !it.isAlive }
            fireballs.keys.removeIf { it.isRemoved }
            fireballOffsets.keys.removeIf { it !in fireballs }
            if (controlTarget?.isRemoved == true) controlTarget = null
        }
    }

    fun status(): String = "inArena=$inArena test=$test forceZombies=${forceZombies.size} latchedZombies=${zombieLatch.size()} mastery=${masteryOrder.size} " +
        "swiftness=${swiftnessBlock != null} control=${controlTarget != null} fireballs=${fireballs.size} " +
        "staminaBase=${staminaBase != null} holes=${staminaHoles.size} wallTicksPerBlock=${"%.1f".format(Locale.ROOT, staminaTicksPerBlock)}"

    fun onEntityLoad(entity: Entity) {
        if (!live()) return
        val player = Minecraft.getInstance().player ?: return
        // Within 50 blocks and 5 vertically, as Skyblocker checks.
        if (!entity.closerThan(player, 50.0, 5.0)) return
        when (test) {
            Test.FORCE -> if (entity is Zombie) forceZombies[entity] = System.currentTimeMillis() + DojoRules.FORCE_ZOMBIE_LIFETIME_MS
            Test.CONTROL -> if (entity is WitherSkeleton && controlTarget == null) controlTarget = entity
            Test.TENACITY -> if (entity is ArmorStand) fireballs[entity] = entity.position()
            else -> {}
        }
    }

    fun onEntityUnload(entity: Entity) {
        if (entity is Zombie) zombieLatch.remove(entity.id)
        if (!live()) return
        if (entity == controlTarget) controlTarget = null
        if (entity is Zombie) forceZombies.remove(entity)
        if (entity is ArmorStand) {
            fireballs.remove(entity)
            fireballOffsets.remove(entity)
        }
    }

    fun onAttack(entity: Entity) {
        if (live() && test == Test.FORCE && entity is Zombie && forceZombies.containsKey(entity)) {
            forceZombies[entity] = System.currentTimeMillis() + DojoRules.FORCE_ZOMBIE_LIFETIME_MS
        }
    }

    fun onBlockChanged(pos: BlockPos, new: BlockState) {
        if (!live()) return
        when (test) {
            Test.MASTERY -> {
                if (new.`is`(Blocks.WOOL.lime())) {
                    val player = Minecraft.getInstance().player
                    if (player != null) {
                        val at = pos.immutable()
                        if (!masteryOrder.contains(at)) masteryOrder.add(at)
                        masteryEnd[at] = DojoRules.masteryEndMs(System.currentTimeMillis(), pingMs(), player.position().distanceTo(Vec3.atCenterOf(at)))
                    }
                }
                if (new.isAir) {
                    masteryOrder.remove(pos)
                    masteryEnd.remove(pos)
                }
            }
            Test.SWIFTNESS -> if (new.`is`(Blocks.WOOL.lime())) swiftnessBlock = pos.immutable()
            else -> {}
        }
        blockListeners.forEach { it(pos, new) }
    }

    fun onParticle(packet: ClientboundLevelParticlesPacket) {
        if (!live() || test != Test.TENACITY || packet.particle.type != ParticleTypes.FLAME) return
        val at = Vec3(packet.x, packet.y, packet.z)
        val nearest = fireballs.keys.minByOrNull { it.position().distanceTo(at) }?.takeIf { it.position().distanceTo(at) < 50.0 } ?: return
        fireballOffsets[nearest] = at.subtract(nearest.position())
    }

    private fun updateControl() {
        val target = controlTarget ?: return
        controlLastPos?.let {
            controlLastOffset = controlOffset
            controlOffset = DojoRules.controlOffset(it, target.position(), pingMs())
        }
        controlPrevPos = controlLastPos
        controlLastPos = target.position()
        controlLastUpdate = System.currentTimeMillis()
    }

    private fun updateStamina() {
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val player = mc.player ?: return
        val base = staminaBase
        if (base == null) {
            val p = player.blockPosition()
            for (x in p.x - 10 until p.x + 10) for (y in p.y - 5 until p.y) for (z in p.z - 10 until p.z + 10) {
                if (level.getBlockState(BlockPos(x, y, z)).`is`(Blocks.CHISELED_STONE_BRICKS)) {
                    staminaBase = BlockPos(x, y, z)
                    return
                }
            }
            return
        }
        val bottom = ArrayList<BlockPos>()
        for (x in base.x - 15 until base.x + 15) for (z in base.z - 15 until base.z + 15) {
            val pos = BlockPos(x, base.y + 1, z)
            if (!level.getBlockState(pos).isAir) bottom.add(pos)
        }
        val air = { x: Int, y: Int, z: Int -> level.getBlockState(BlockPos(x, y, z)).isAir }
        val holes = DojoRules.walls(bottom).flatMap { DojoRules.holes(it, air) }
        val last = staminaHoles
        val lastDirections = staminaDirections
        var moved = false
        staminaDirections = holes.associateWith { hole ->
            val direction = DojoRules.direction(hole, last)
            if (direction != DojoRules.HoleDirection.UNCHANGED && direction != DojoRules.HoleDirection.NEW) moved = true
            if (direction == DojoRules.HoleDirection.UNCHANGED) lastDirections[hole] ?: DojoRules.HoleDirection.NEW else direction
        }
        if (moved) {
            if (staminaLastMoveTick >= 0) {
                val gap = (tickCount - staminaLastMoveTick).toDouble()
                staminaTicksPerBlock = if (staminaTicksPerBlock <= 0.0) gap else staminaTicksPerBlock * 0.7 + gap * 0.3
            }
            staminaLastMoveTick = tickCount
        }
        staminaHoles = holes
    }

    /** Prunes dead/removed Force & Discipline zombies and latches newly tagged ones in a single nearby pass. */
    private fun updateZombieLatch() {
        val mc = Minecraft.getInstance()
        val level = mc.level
        if (level == null) {
            zombieLatch.clear()
            lastLatchGameTime = Long.MIN_VALUE
            return
        }
        val player = mc.player ?: return
        lastLatchGameTime = level.gameTime
        zombieLatch.pruneDead { id ->
            val entity = level.getEntity(id)
            entity !is Zombie || entity.isRemoved || !entity.isAlive
        }
        latchZombiesFromSnapshot(level, player)
    }

    private fun latchZombiesFromSnapshot(level: ClientLevel, player: LocalPlayer) {
        val searchBox = player.boundingBox.inflate(50.0, 5.0, 50.0)
        var unlatched: ArrayList<Zombie>? = null
        var stands: ArrayList<Pair<ArmorStand, String>>? = null
        for (entity in ClientEntitySnapshot.nearby(level, player, 50.0)) {
            if (entity is Zombie) {
                if (!zombieLatch.contains(entity.id) && entity.boundingBox.intersects(searchBox)) {
                    if (unlatched == null) unlatched = ArrayList()
                    unlatched.add(entity)
                }
            } else if (entity is ArmorStand) {
                val raw = entity.customName?.string ?: continue
                val plain = ChatText.plain(raw).trim()
                if (plain.isEmpty()) continue
                if (stands == null) stands = ArrayList()
                stands.add(entity to plain)
            }
        }
        if (unlatched == null) return
        for (zombie in unlatched) {
            val tagBox = zombie.boundingBox.inflate(0.3, 1.5, 0.3).move(0.0, 0.5, 0.0)
            var tag: String? = null
            if (stands != null) {
                for ((stand, plain) in stands) {
                    if (stand.boundingBox.intersects(tagBox)) {
                        tag = plain
                        break
                    }
                }
            }
            if (tag == null) {
                val raw = zombie.customName?.string
                if (raw != null) {
                    val plain = ChatText.plain(raw).trim()
                    if (plain.isNotEmpty()) tag = plain
                }
            }
            if (tag != null) zombieLatch.latch(zombie.id, tag)
        }
    }

    /** Iterates only the latched Force/Discipline zombies without running world entity queries. */
    fun forEachLatchedZombie(action: (Zombie, String) -> Unit) {
        val level = Minecraft.getInstance().level ?: return
        for ((id, tag) in zombieLatch.entries()) {
            val zombie = level.getEntity(id) as? Zombie ?: continue
            if (zombie.isRemoved || !zombie.isAlive) continue
            action(zombie, tag)
        }
    }

    /** Each mob of [type] within 50 blocks with the plain name of the tag armor stand floating over it. */
    fun <T : Entity> forEachTagged(type: Class<T>, action: (T, String) -> Unit) {
        val level = Minecraft.getInstance().level ?: return
        if (type == Zombie::class.java && (test == Test.FORCE || test == Test.DISCIPLINE)) {
            if (level.gameTime != lastLatchGameTime) updateZombieLatch()
            forEachLatchedZombie { zombie, tag -> action(type.cast(zombie), tag) }
            return
        }
        val player = Minecraft.getInstance().player ?: return
        for (mob in level.getEntitiesOfClass(type, player.boundingBox.inflate(50.0, 5.0, 50.0))) {
            val tag = level.getEntitiesOfClass(ArmorStand::class.java, mob.boundingBox.inflate(0.3, 1.5, 0.3).move(0.0, 0.5, 0.0))
                .firstNotNullOfOrNull { stand -> stand.customName?.string?.let { ChatText.plain(it).trim() }?.takeIf { it.isNotEmpty() } }
                ?: mob.customName?.string?.let { ChatText.plain(it).trim() } ?: continue
            action(mob, tag)
        }
    }

    /** Bounded FIFO latch of Dojo Force/Discipline zombie entity IDs to their resolved nameplate tag. */
    class ZombieTagLatch @JvmOverloads constructor(capacity: Int = MAX_LATCHED_ZOMBIES) {
        private val cap = maxOf(1, capacity)
        private val tags = LinkedHashMap<Int, String>()

        fun size(): Int = tags.size

        fun contains(entityId: Int): Boolean = tags.containsKey(entityId)

        fun tag(entityId: Int): String? = tags[entityId]

        fun latch(entityId: Int, rawTag: String?): Boolean {
            val clean = rawTag?.trim()
            if (clean.isNullOrEmpty() || tags.containsKey(entityId)) return false
            if (tags.size >= cap) {
                val oldest = tags.keys.iterator()
                if (oldest.hasNext()) {
                    oldest.next()
                    oldest.remove()
                }
            }
            tags[entityId] = clean
            return true
        }

        fun remove(entityId: Int): Boolean = tags.remove(entityId) != null

        fun pruneDead(isDeadOrMissing: IntPredicate) {
            val it = tags.keys.iterator()
            while (it.hasNext()) {
                if (isDeadOrMissing.test(it.next())) it.remove()
            }
        }

        fun entries(): Map<Int, String> = tags

        fun clear() = tags.clear()
    }

    /**
     * Skyblocker's interpolated Control aim point, or null before two updates. [maxProgress] caps how far past the last update it
     * runs on when the next one is late (the macro caps it; the helper does not).
     */
    fun controlAim(partial: Float, maxProgress: Double = Double.MAX_VALUE): Vec3? {
        val target = controlTarget ?: return null
        val offset = controlOffset ?: return null
        val lastOffset = controlLastOffset ?: return null
        val progress = ((System.currentTimeMillis() - controlLastUpdate) / 150.0).coerceAtMost(maxProgress)
        return target.getEyePosition(partial).add(offset.scale(progress)).add(lastOffset.scale(1 - progress))
    }
}
