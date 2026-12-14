package geiler.addons.client.module.impl

import geiler.addons.client.hud.TitleAlertStack
import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.slayer.SlayerBossTracker
import geiler.addons.client.slayer.SlayerRender
import geiler.addons.client.slayer.SlayerRules
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3

/**
 * Inferno Demonlord helpers after Skyblocker's Blaze slayer features: the boss and its demons are boxed in the colour
 * of their current shield attunement, and the fire pillar countdown is shown as a title for its last five seconds.
 * While Slayer Boss Highlight boxes the boss it takes the attunement colour itself, so this module draws only the
 * demons then; with Slayer Boss Highlight off, the boss gets a box from here.
 */
class BlazeSlayerModule private constructor(private val s: Settings) : Module(
    "Blaze Slayer",
    "Colours the Inferno Demonlord and its demons by shield attunement and counts down the fire pillar.",
    Category.SLAYER,
    false,
    *s.spec.settings.toTypedArray(),
) {
    private class Target(val body: LivingEntity, val attunement: SlayerRules.Attunement, val seenTick: Long)

    private val diagnostics = moduleDiagnostics(Category.SLAYER, 8, 100L, 300)

    @Volatile
    private var targets: List<Target> = emptyList()
    private var lastScanTick = -1L
    private var lastDemonlordTick = Long.MIN_VALUE
    private var lastPillarKey = ""
    private var pillarAnnouncements = 0
    private var lastSignature = Long.MIN_VALUE

    /** Fire pillar label stands near the fight this scan; boxed in the world with their countdown. */
    @Volatile
    private var pillars: List<SlayerBossTracker.Label> = emptyList()

    /** Boss position while Hide Fight Visuals applies (null otherwise), and the bodies whose fire is not drawn. */
    @Volatile
    private var hideCenter: DoubleArray? = null
    @Volatile
    private var hideFireIds: Set<Int> = emptySet()
    private var hiddenParticles = 0L
    private var hiddenFires = 0L

    init {
        group(*s.spec.groups.toTypedArray())
    }

    override fun isActive(): Boolean = isEnabled() && SlayerBossTracker.eligible()

    override fun inactiveReason(): String? =
        if (isEnabled() && !SlayerBossTracker.eligible()) "Off in dungeons, Kuudra and outside SkyBlock" else null

    override fun onEnable() {
        reset()
        diagnostics.enable(
            "attunement=${s.attunement.value()} pillar=${s.firePillar.value()} sound=${s.pillarSound.value()} " +
                "depth=${s.depthCheck.value()}",
        )
    }

    override fun onDisable() {
        reset()
        diagnostics.disable()
    }

    private fun reset() {
        targets = emptyList()
        lastScanTick = -1L
        lastDemonlordTick = Long.MIN_VALUE
        lastPillarKey = ""
        lastSignature = Long.MIN_VALUE
        pillars = emptyList()
        hideCenter = null
        hideFireIds = emptySet()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val client = Minecraft.getInstance()
        val player = client.player
        val now = SlayerBossTracker.clock()
        val snapshot = SlayerBossTracker.snapshot
        if (!isActive() || player == null) {
            targets = emptyList()
            pillars = emptyList()
            hideCenter = null
            hideFireIds = emptySet()
            diagnostics.statusOnChange { "idle active=false eligible=${SlayerBossTracker.eligible()}" }
            return
        }
        val boss = snapshot.ownBoss?.takeIf { it.family == SlayerRules.Family.DEMONLORD }
        if (boss != null) lastDemonlordTick = now
        val inFight = lastDemonlordTick != Long.MIN_VALUE && now - lastDemonlordTick <= FIGHT_MEMORY_TICKS

        if (s.attunement.value() && inFight && snapshot.scanTick != lastScanTick) {
            lastScanTick = snapshot.scanTick
            val next = ArrayList<Target>()
            // Each attunement label is paired to one body by the tracker; a nearby demon never borrows the boss's label.
            for (attuned in snapshot.attunements) {
                if (attuned.body.distanceToSqr(player) > DEMON_RADIUS * DEMON_RADIUS) continue
                next.add(Target(attuned.body, attuned.attunement, now))
                if (next.size >= MAX_TARGETS) break
            }
            // A scan that misses the label keeps the last attunement briefly, so the colour does not flicker.
            for (old in targets) {
                if (next.size >= MAX_TARGETS) break
                if (old.body.isAlive && now - old.seenTick <= ATTUNEMENT_GRACE_TICKS && next.none { it.body === old.body }) next.add(old)
            }
            targets = java.util.List.copyOf(next)
        } else if (!s.attunement.value() || !inFight) {
            targets = emptyList()
        }

        if (s.firePillar.value() && inFight) {
            announcePillar(snapshot, boss?.body ?: player)
            val reference = boss?.body ?: player
            val next = snapshot.labels.filter {
                SlayerRules.firePillarSeconds(it.text) >= 0 && it.entity.distanceToSqr(reference) <= PILLAR_RADIUS * PILLAR_RADIUS
            }
            if (next.size != pillars.size) diagnostics.event("FIRE_PILLARS count=${next.size}")
            pillars = next
        } else {
            pillars = emptyList()
        }
        updateHiding(snapshot, boss?.body, player, inFight)

        // A packed value instead of a string and a list built every tick; the text is only built on a change.
        var attunementMask = 0L
        for (target in targets) attunementMask = attunementMask or (1L shl target.attunement.ordinal)
        val signature = (attunementMask shl 24) or (targets.size.toLong() shl 1) or (if (boss != null) 1L else 0L)
        if (signature != lastSignature) {
            lastSignature = signature
            diagnostics.event(
                "TARGETS ownBoss=${boss != null} demons=${targets.size} attunements=${targets.map { it.attunement }.distinct()}",
            )
        }
        diagnostics.statusOnChangeBy(20L, { signature.toString() }) {
            "inFight=$inFight ownBoss=${boss != null} targets=${targets.size} pillars=${pillars.size} " +
                "pillarAnnouncements=$pillarAnnouncements " +
                "labels=${snapshot.labels.size} scans=${SlayerBossTracker.scans} hideVisuals=${hideCenter != null} " +
                "hiddenParticles=$hiddenParticles hiddenFires=$hiddenFires"
        }
    }

    private fun announcePillar(snapshot: SlayerBossTracker.Snapshot, reference: net.minecraft.world.entity.Entity) {
        val limit = PILLAR_RADIUS * PILLAR_RADIUS
        for (label in snapshot.labels) {
            val seconds = SlayerRules.firePillarSeconds(label.text)
            if (seconds !in 0..PILLAR_WARNING_SECONDS) continue
            if (label.entity.distanceToSqr(reference) > limit) continue
            val key = "${label.entity.id}:$seconds"
            if (key == lastPillarKey) return
            lastPillarKey = key
            pillarAnnouncements++
            TitleAlertStack.submit("blaze_slayer", label.text, PILLAR_TITLE_TICKS, PURPLE)
            if (s.pillarSound.value()) ModuleSounds.play("minecraft:block.note_block.pling", 1f, 1f)
            diagnostics.event("FIRE_PILLAR seconds=$seconds distance=${label.entity.distanceTo(reference).toInt()}")
            return
        }
    }

    /** Hide Fight Visuals: centers on your boss (or on you between boss phases) and lists the boss and demons near it. */
    private fun updateHiding(
        snapshot: SlayerBossTracker.Snapshot, boss: net.minecraft.world.entity.Entity?,
        player: net.minecraft.world.entity.Entity, inFight: Boolean,
    ) {
        if (!s.hideVisuals.value() || !inFight) {
            if (hideCenter != null) diagnostics.event("HIDE off hiddenParticles=$hiddenParticles hiddenFires=$hiddenFires")
            hideCenter = null
            hideFireIds = emptySet()
            return
        }
        val center = boss ?: player
        if (hideCenter == null) diagnostics.event("HIDE on boss=${boss != null}")
        hideCenter = doubleArrayOf(center.x, center.y, center.z)
        val ids = HashSet<Int>()
        boss?.let { ids.add(it.id) }
        for (body in snapshot.bodies) {
            if (isDemonBody(body.type) && body.distanceToSqr(center) <= HIDE_RADIUS * HIDE_RADIUS) ids.add(body.id)
            if (ids.size >= MAX_TARGETS) break
        }
        hideFireIds = ids
    }

    /** `ParticleEngine.createParticle`: a fire, smoke or lava particle near your Inferno Demonlord. */
    fun hidesParticle(type: net.minecraft.core.particles.ParticleType<*>?, x: Double, y: Double, z: Double): Boolean {
        if (type == null || !isEnabled() || !isBlazeVisual(type) || !withinHideRange(hideCenter, x, y, z)) return false
        if (hiddenParticles < Long.MAX_VALUE) hiddenParticles++
        return true
    }

    /** `EntityRenderer.extractRenderState`: the burning flames on your boss and its demons. */
    fun hidesFire(entityId: Int): Boolean {
        if (!isEnabled() || hideCenter == null || entityId !in hideFireIds) return false
        if (hiddenFires < Long.MAX_VALUE) hiddenFires++
        return true
    }

    /** The attunement shown on [body] this scan, or null; Slayer Boss Highlight reads it to recolor the boss. */
    fun attunementFor(body: net.minecraft.world.entity.Entity): SlayerRules.Attunement? =
        if (s.attunement.value()) targets.firstOrNull { it.body === body }?.attunement else null

    private fun isDemonBody(type: EntityType<*>): Boolean = SlayerBossTracker.isDemonType(type)

    /** The bodies this module boxes or colours; Slayer Boss Highlight hides them with Hide Boxed Mobs. */
    fun boxedBodies(): List<LivingEntity> = if (isActive()) targets.map { it.body } else emptyList()

    fun render(context: LevelRenderContext) {
        if (!isActive()) return
        val current = targets
        val shownPillars = pillars
        if (current.isEmpty() && shownPillars.isEmpty()) return
        val client = Minecraft.getInstance()
        val camera = client.gameRenderer.mainCamera().position()
        val buffers = WorldRenderBuffer.current()
        var drew = false
        val partialTick = SlayerRender.partialTick()
        for (pillar in shownPillars) {
            if (pillar.entity.isRemoved) continue
            val at = pillar.entity.getPosition(partialTick)
            // shortcut: column size guessed from the label stand (live-unverified); tune once seen in a fight.
            EspRenderer.renderBox(
                context.poseStack(), buffers, Math.floor(at.x) - camera.x, Math.floor(at.y) - PILLAR_DEPTH - camera.y,
                Math.floor(at.z) - camera.z, 1.0, PILLAR_DEPTH + 1.0, 1.0, PURPLE and 0x00FFFFFF or (0x40 shl 24), PURPLE,
                2.0f, false,
            )
            SlayerRender.tracer(context.poseStack(), buffers, Vec3(Math.floor(at.x) + 0.5, at.y, Math.floor(at.z) + 0.5), PURPLE, false)
            drew = true
        }
        for (target in current) {
            if (target.body.isRemoved || SlayerBossHighlightModule.INSTANCE.draws(target.body)) continue
            val bounds = ProjectedLabelRenderer.entityBox(target.body)
            val outline = target.attunement.argb
            val fill = outline and 0x00FFFFFF or (0x40 shl 24)
            EspRenderer.renderBox(
                context.poseStack(), buffers, bounds.minX - camera.x, bounds.minY - camera.y, bounds.minZ - camera.z,
                bounds.xsize, bounds.ysize, bounds.zsize, fill, outline, 2.0f, s.depthCheck.value(),
            )
            drew = true
        }
        if (drew) GeilerAddonsRenderTypes.endBatches(buffers)
    }

    /** Declared in `module-settings.json`; this module only binds behaviour to the setting ids. */
    private class Settings {
        val spec = ModuleSettingsSpec.of("Blaze Slayer")
        val attunement = spec.toggle("attunement")
        val firePillar = spec.toggle("firePillar")
        val pillarSound = spec.toggle("pillarSound")
        val depthCheck = spec.toggle("depthCheck")
        val hideVisuals = spec.toggle("hideVisuals")
    }

    companion object {
        private const val ATTUNEMENT_GRACE_TICKS = 20L
        private const val PILLAR_RADIUS = 22.0
        private const val PILLAR_DEPTH = 3.0
        private const val DEMON_RADIUS = 40.0
        private const val PILLAR_WARNING_SECONDS = 5
        private const val PILLAR_TITLE_TICKS = 15
        private const val FIGHT_MEMORY_TICKS = 600L
        private const val MAX_TARGETS = 32
        private const val PURPLE = 0xFFAA00AA.toInt()

        private const val HIDE_RADIUS = 20.0

        private val BLAZE_VISUALS: Set<net.minecraft.core.particles.ParticleType<*>> = setOf(
            net.minecraft.core.particles.ParticleTypes.FLAME, net.minecraft.core.particles.ParticleTypes.SMALL_FLAME, net.minecraft.core.particles.ParticleTypes.SOUL_FIRE_FLAME, net.minecraft.core.particles.ParticleTypes.SMOKE, net.minecraft.core.particles.ParticleTypes.LARGE_SMOKE,
            net.minecraft.core.particles.ParticleTypes.LAVA, net.minecraft.core.particles.ParticleTypes.DRIPPING_LAVA, net.minecraft.core.particles.ParticleTypes.FALLING_LAVA, net.minecraft.core.particles.ParticleTypes.LANDING_LAVA,
        )

        @JvmField
        val INSTANCE = BlazeSlayerModule(Settings())

        /** Fire, smoke and lava: what the Inferno Demonlord fight throws around; hit and crit particles stay. */
        @JvmStatic
        fun isBlazeVisual(type: net.minecraft.core.particles.ParticleType<*>): Boolean = type in BLAZE_VISUALS

        /** Within [HIDE_RADIUS] of [center]; a null center (no fight, or the setting off) hides nothing. */
        @JvmStatic
        fun withinHideRange(center: DoubleArray?, x: Double, y: Double, z: Double): Boolean {
            if (center == null) return false
            val dx = x - center[0]
            val dy = y - center[1]
            val dz = z - center[2]
            return dx * dx + dy * dy + dz * dz <= HIDE_RADIUS * HIDE_RADIUS
        }
    }
}
