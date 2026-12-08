package geiler.addons.client.module.impl

import geiler.addons.client.hud.TitleAlertStack
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.slayer.SlayerBossTracker
import geiler.addons.client.slayer.SlayerRender
import geiler.addons.client.slayer.SlayerRules
import geiler.addons.client.slayer.WolfFightRules
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3

/**
 * Sven Packmaster Tier V (Packmaster Soul) helper. The boss possesses one of four Alpha Chiefs and turns invisible;
 * hitting any other chief triggers Spectrerush. The possessed chief is the one the invisible boss body sits on
 * ([WolfFightRules.PossessionTracker]); it is boxed and labelled the tick that is known, with no damage needed.
 * First cycle of a fight: the boss visibly flies at its target first, and the flight heading warns early.
 * A soul particle on a chief and the chief's running speed are fallbacks. Also shows the boss's Vulnerable/Protected
 * state and Bloodfrenzy stacks (read from the timer stand) over the boss, and alerts at a chosen stack count.
 */
class WolfSlayerModule private constructor(private val s: Settings) : Module(
    "Wolf Slayer",
    "Sven Packmaster Tier V: marks the Alpha Chief the boss possesses the moment it is known, shows which chiefs not " +
        "to hit, the boss's vulnerable and protected state, and Bloodfrenzy stacks.",
    Category.SLAYER,
    false,
    *s.spec.settings.toTypedArray(),
) {
    private class ChiefRef(val kind: WolfFightRules.Chief, val body: LivingEntity, val labelId: Int)

    private val diagnostics = moduleDiagnostics(Category.SLAYER, 8, 100L, 300)
    private val tracker = WolfFightRules.PossessionTracker()

    @Volatile private var boss: LivingEntity? = null
    @Volatile private var chiefs: List<ChiefRef> = emptyList()
    @Volatile private var possessedId = -1
    @Volatile private var phase = WolfFightRules.Phase.IDLE
    @Volatile private var timer: WolfFightRules.Timer? = null

    /** Wrong chiefs (body and name stand ids) the renderer skips while Hide Other Chiefs is on; empty otherwise. */
    @Volatile private var hiddenIds: Set<Int> = emptySet()
    private var hiddenFrames = 0L

    /** True from the end of the hidden selection until the boss goes invisible or the flight window passes: the only time the heading guess is allowed. */
    private var flightArmed = false
    private var flightExpire = 0L

    private var source = ""
    private var lastScanTick = -1L
    private var wasInvisible = false
    private var invisibleTicks = 0
    private var hiddenSinceTick = -1L
    private var headingId = -1
    private var headingTick = Long.MIN_VALUE
    private var particleId = -1
    private var particleTick = Long.MIN_VALUE
    private var speedId = -1
    private var announcedId = -1
    private var alertedStacks = 0
    private var lastSignature = ""
    private val lastPositions = HashMap<Int, DoubleArray>()
    private val fastTicks = HashMap<Int, Int>()
    private val bossTrail = ArrayDeque<DoubleArray>()
    private val pairs = HashMap<Int, Int>()
    private var possessions = 0L
    private var particles = 0L

    init {
        group(*s.spec.groups.toTypedArray())
    }

    override fun isActive(): Boolean = isEnabled() && SlayerBossTracker.eligible()

    override fun inactiveReason(): String? =
        if (isEnabled() && !SlayerBossTracker.eligible()) "Off in dungeons, Kuudra and outside SkyBlock" else null

    override fun onEnable() {
        clearFight()
        diagnostics.enable(
            "possessed=${s.possessed.value()} avoid=${s.avoid.value()} labels=${s.labels.value()} tracer=${s.tracer.value()} hideOthers=${s.hideOthers.value()} " +
                "early=${s.early.value()} bloodfrenzy=${s.bloodfrenzy.value()}>=${s.stacks.intValue()} sound=${s.sound.value()}",
        )
    }

    override fun onDisable() {
        clearFight()
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        clearFight()
    }

    /**
     * `EntityRenderDispatcher.shouldRender`: true when [entityId] is a wrong chief (or its name stand) to leave undrawn.
     * Drawing only: the server still has the entity, so its hitbox is still there to hit and to block hits.
     */
    fun hides(entityId: Int): Boolean {
        if (entityId in hiddenIds) {
            if (hiddenFrames < Long.MAX_VALUE) hiddenFrames++
            return true
        }
        // Per frame, from the newest packet data: while the boss is invisible every chief it is not on is hidden at once,
        // without waiting for the next client tick to make the pick.
        val b = boss ?: return false
        if (!b.isInvisible || !s.hideOthers.value()) return false
        val list = chiefs
        val owner = list.firstOrNull { entityId == it.body.id || entityId == it.labelId } ?: return false
        var nearest: ChiefRef? = null
        var nearestD = Double.MAX_VALUE
        for (c in list) {
            val dx = c.body.x - b.x
            val dy = c.body.y - b.y
            val dz = c.body.z - b.z
            val d = dx * dx + dy * dy + dz * dz
            if (d < nearestD) {
                nearestD = d
                nearest = c
            }
        }
        val hide = nearest != null && nearestD <= WolfFightRules.POSSESS_RADIUS * WolfFightRules.POSSESS_RADIUS && nearest.body.id != owner.body.id
        if (hide && hiddenFrames < Long.MAX_VALUE) hiddenFrames++
        return hide
    }

    /** The boss can be hit: visible and vulnerable, or in the last phase (Polterage). No chief is a target then. */
    private fun bossHittable(): Boolean =
        boss?.isInvisible == false && (phase == WolfFightRules.Phase.VULNERABLE || phase == WolfFightRules.Phase.POLTERAGE)

    /** Hidden: the wrong chiefs once a pick exists (heading included), every chief while the boss itself is the target. */
    private fun updateHidden(list: List<ChiefRef>) {
        val next: Set<Int> = when {
            !s.hideOthers.value() -> emptySet()
            bossHittable() -> {
                val ids = HashSet<Int>()
                for (c in list) {
                    ids.add(c.body.id)
                    ids.add(c.labelId)
                }
                ids
            }
            possessedId >= 0 && list.any { it.body.id == possessedId } -> {
                val ids = HashSet<Int>()
                for (c in list) if (c.body.id != possessedId) {
                    ids.add(c.body.id)
                    ids.add(c.labelId)
                }
                ids
            }
            else -> emptySet()
        }
        if (next.isEmpty() != hiddenIds.isEmpty()) diagnostics.event("HIDE ${if (next.isEmpty()) "off" else "on"} hiddenIds=${next.size} frames=$hiddenFrames")
        hiddenIds = next
    }

    private fun clearFight() {
        hiddenIds = emptySet()
        flightArmed = false
        boss = null
        chiefs = emptyList()
        possessedId = -1
        phase = WolfFightRules.Phase.IDLE
        timer = null
        source = ""
        lastScanTick = -1L
        wasInvisible = false
        invisibleTicks = 0
        hiddenSinceTick = -1L
        headingId = -1
        particleId = -1
        speedId = -1
        announcedId = -1
        alertedStacks = 0
        lastSignature = ""
        lastPositions.clear()
        fastTicks.clear()
        bossTrail.clear()
        pairs.clear()
        tracker.reset()
    }

    /** `ClientPacketListener.handleParticleEvent`: a soul particle (count 2) on a chief marks it as possessed. */
    fun onParticle(packet: ClientboundLevelParticlesPacket) {
        if (!isActive() || boss == null || packet.particle.type != ParticleTypes.SOUL || packet.count != 2) return
        particles++
        val list = chiefs
        var best = -1
        var bestD = 1.0
        for (c in list) {
            val dx = c.body.x - packet.x
            val dy = c.body.y + 0.5 - packet.y
            val dz = c.body.z - packet.z
            val d = Math.sqrt(dx * dx + dy * dy + dz * dz)
            if (d <= bestD) {
                bestD = d
                best = c.body.id
            }
        }
        if (best >= 0) {
            particleId = best
            particleTick = SlayerBossTracker.clock()
        }
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val player = Minecraft.getInstance().player
        if (!isActive() || player == null) {
            if (boss != null) clearFight()
            diagnostics.statusOnChange { "idle active=false eligible=${SlayerBossTracker.eligible()}" }
            return
        }
        val snapshot = SlayerBossTracker.snapshot
        val own = snapshot.ownBoss?.takeIf {
            it.family == SlayerRules.Family.SVEN && WolfFightRules.isBossLabel(it.label.customName?.string)
        }
        if (own == null) {
            if (boss != null) {
                diagnostics.event("FIGHT_END possessions=$possessions")
                clearFight()
            }
            diagnostics.statusOnChange { "idle ownTier5Boss=false labels=${snapshot.labels.size}" }
            return
        }
        val now = SlayerBossTracker.clock()
        val body = own.body
        if (boss !== body) {
            if (boss == null) diagnostics.event("FIGHT_START body=${body.id}")
            boss = body
        }
        if (snapshot.scanTick != lastScanTick) {
            lastScanTick = snapshot.scanTick
            chiefs = findChiefs(snapshot, body)
            timer = snapshot.labels.firstOrNull {
                Math.abs(it.entity.x - own.label.x) <= 1.5 && Math.abs(it.entity.z - own.label.z) <= 1.5 &&
                    WolfFightRules.timer(it.text) != null
            }?.let { WolfFightRules.timer(it.text) }
        }
        val list = chiefs
        val positions = list.map { WolfFightRules.Pos(it.body.id, it.body.x, it.body.y, it.body.z) }
        val invisible = body.isInvisible
        val health = WolfFightRules.bossHealth(own.label.customName?.string)
        val newPhase = WolfFightRules.phase(invisible, list.size, list.count { it.body.isInvisible }, timer, health)
        if (newPhase != phase) {
            diagnostics.event("PHASE ${phase.name}->${newPhase.name} chiefs=${list.size} hidden=${list.count { it.body.isInvisible }} health=${health?.toLong()}")
            if (newPhase == WolfFightRules.Phase.CHOOSING) hiddenSinceTick = now
            if (phase == WolfFightRules.Phase.CHOOSING && !invisible) {
                flightArmed = true
                flightExpire = now + FLIGHT_TICKS
            }
            phase = newPhase
        }

        bossTrail.addLast(doubleArrayOf(body.x, body.z))
        while (bossTrail.size > TRAIL_TICKS) bossTrail.removeFirst()

        if (invisible) {
            flightArmed = false
            invisibleTicks++
            var pick = tracker.update(body.x, body.y, body.z, positions)
            var how = "position"
            if (pick < 0) {
                updateSpeed(list)
                if (particleId >= 0 && now - particleTick <= PARTICLE_TICKS && list.any { it.body.id == particleId }) {
                    pick = particleId
                    how = "particle"
                } else if (speedId >= 0 && list.any { it.body.id == speedId }) {
                    pick = speedId
                    how = "speed"
                }
            }
            if (pick >= 0) setPossessed(pick, how, now, list)
        } else {
            if (wasInvisible) {
                diagnostics.event("UNPOSSESS id=$possessedId boss=${body.id}")
                tracker.reset()
                possessedId = -1
                source = ""
                announcedId = -1
                particleId = -1
                speedId = -1
                headingId = -1
                fastTicks.clear()
            }
            invisibleTicks = 0
            val bossOut = phase == WolfFightRules.Phase.VULNERABLE || phase == WolfFightRules.Phase.POLTERAGE
            if (flightArmed && (now > flightExpire || bossOut || phase == WolfFightRules.Phase.CHOOSING)) flightArmed = false
            if (s.early.value() && flightArmed && bossTrail.size >= TRAIL_TICKS) {
                val from = bossTrail.first()
                val pick = WolfFightRules.pickByHeading(from[0], from[1], body.x, body.z, positions)
                if (pick >= 0) {
                    headingId = pick
                    headingTick = now
                    setPossessed(pick, "heading", now, list)
                } else if (headingId >= 0 && now - headingTick > HEADING_HOLD_TICKS) {
                    headingId = -1
                    if (source == "heading") {
                        possessedId = -1
                        source = ""
                        announcedId = -1
                    }
                }
            } else if (possessedId >= 0) {
                // Boss visible and no flight under way: nothing is possessed, so nothing is marked or alerted.
                possessedId = -1
                source = ""
                announcedId = -1
                headingId = -1
            }
        }
        wasInvisible = invisible
        for (c in list) lastPositions[c.body.id] = doubleArrayOf(c.body.x, c.body.z)
        if (lastPositions.size > 16) lastPositions.keys.retainAll(list.map { it.body.id }.toSet())

        updateHidden(list)
        checkBloodfrenzy()

        val signature = "$phase $possessedId $source ${list.size} ${timer?.vulnerableSeconds} ${timer?.protectedPercent} ${timer?.stacks}"
        if (signature != lastSignature) {
            lastSignature = signature
            diagnostics.event(
                "STATE phase=$phase possessed=$possessedId via=$source chiefs=${list.size} " +
                    "vulnerable=${timer?.vulnerableSeconds} protected=${timer?.protectedPercent} stacks=${timer?.stacks}",
            )
        }
        diagnostics.statusOnChangeBy(20L, { signature }) {
            "phase=$phase invisible=$invisible possessed=$possessedId via=$source chiefs=${list.size} " +
                "possessions=$possessions particles=$particles scans=${SlayerBossTracker.scans}"
        }
    }

    /** The four Alpha Chiefs of this fight: each name stand paired to its wolf body, kept while both live. */
    private fun findChiefs(snapshot: SlayerBossTracker.Snapshot, boss: LivingEntity): List<ChiefRef> {
        val found = ArrayList<ChiefRef>(4)
        val used = HashSet<Int>()
        for (label in snapshot.labels) {
            val kind = WolfFightRules.chief(label.text) ?: continue
            if (found.size >= 4) break
            if (Math.abs(label.entity.x - boss.x) > CHIEF_RANGE || Math.abs(label.entity.z - boss.z) > CHIEF_RANGE) continue
            val body = pairedBody(label.entity, snapshot.bodies, boss, used) ?: continue
            used.add(body.id)
            found.add(ChiefRef(kind, body, label.entity.id))
        }
        pairs.keys.retainAll(snapshot.labels.map { it.entity.id }.toSet())
        return java.util.List.copyOf(found)
    }

    /** The wolf under a chief's name stand: the stand sits one id above its body; the nearest free wolf otherwise. */
    private fun pairedBody(
        label: net.minecraft.world.entity.decoration.ArmorStand, bodies: List<LivingEntity>, boss: LivingEntity, used: Set<Int>,
    ): LivingEntity? {
        val known = pairs[label.id]
        val remembered = bodies.firstOrNull { it.id == known && it.isAlive && it.id !in used }
        if (remembered != null) return remembered
        var best: LivingEntity? = null
        var bestD = PAIR_RADIUS_SQ
        for (b in bodies) {
            if (b === boss || b.type !== EntityTypes.WOLF || !b.isAlive || b.id in used) continue
            if (b.id == label.id - 1) {
                best = b
                break
            }
            val dx = b.x - label.x
            val dz = b.z - label.z
            val d = dx * dx + dz * dz
            if (d <= bestD && label.y >= b.y) {
                bestD = d
                best = b
            }
        }
        if (best != null) pairs[label.id] = best.id
        return best
    }

    /** Fallback: a chief running faster than a wolf walks while the boss is hidden and no chief is under it. */
    private fun updateSpeed(list: List<ChiefRef>) {
        if (invisibleTicks <= SPEED_WARMUP_TICKS) return
        for (c in list) {
            val last = lastPositions[c.body.id] ?: continue
            val dx = c.body.x - last[0]
            val dz = c.body.z - last[1]
            val fast = if (Math.sqrt(dx * dx + dz * dz) > SPEED_THRESHOLD) (fastTicks[c.body.id] ?: 0) + 1 else 0
            fastTicks[c.body.id] = fast
            if (fast >= 2 && speedId < 0) speedId = c.body.id
        }
    }

    private fun setPossessed(id: Int, how: String, now: Long, list: List<ChiefRef>) {
        if (id == possessedId && how == source) return
        // A provisional heading guess never overrides a firmer source already holding the same chief.
        possessedId = id
        source = how
        if (announcedId == id && how != "position") return
        if (announcedId != id) {
            announcedId = id
            possessions++
            val kind = list.firstOrNull { it.body.id == id }?.kind?.display ?: "chief"
            val ticksHidden = if (hiddenSinceTick >= 0) now - hiddenSinceTick else -1L
            diagnostics.event("POSSESSED id=$id kind=$kind via=$how invisibleTicks=$invisibleTicks sinceChoosing=$ticksHidden")
            TitleAlertStack.submit("wolf_slayer", "Hit the $kind Wolf", ALERT_TICKS, GREEN)
            if (s.sound.value()) ModuleSounds.play("minecraft:block.note_block.pling", 1f, 1.4f)
        }
    }

    private fun checkBloodfrenzy() {
        val stacks = timer?.stacks ?: 0
        if (!s.bloodfrenzy.value()) return
        if (stacks < s.stacks.intValue()) {
            alertedStacks = 0
            return
        }
        if (stacks == alertedStacks) return
        alertedStacks = stacks
        diagnostics.event("BLOODFRENZY stacks=$stacks")
        TitleAlertStack.submit("wolf_slayer_frenzy", "Bloodfrenzy $stacks", ALERT_TICKS, RED)
        if (s.sound.value()) ModuleSounds.play("minecraft:block.note_block.bell", 1f, 1f)
    }

    fun render(context: LevelRenderContext) {
        val bossBody = boss ?: return
        if (!isActive()) return
        val list = chiefs
        val partialTick = SlayerRender.partialTick()
        val camera = Minecraft.getInstance().gameRenderer.mainCamera().position()
        val buffers = WorldRenderBuffer.current()
        var drew = false
        fun box(entity: LivingEntity, argb: Int) {
            if (entity.isRemoved) return
            val b = ProjectedLabelRenderer.entityBox(entity)
            EspRenderer.renderBox(
                context.poseStack(), buffers, b.minX - camera.x, b.minY - camera.y, b.minZ - camera.z,
                b.xsize, b.ysize, b.zsize, argb and 0x00FFFFFF or (0x40 shl 24), argb, 2.0f, s.depthCheck.value(),
            )
            drew = true
        }
        val target = list.firstOrNull { it.body.id == possessedId }
        if (target != null && s.possessed.value()) {
            box(target.body, s.possessedColor.argb())
            if (s.tracer.value()) {
                val at = target.body.getPosition(partialTick)
                SlayerRender.tracer(context.poseStack(), buffers, Vec3(at.x, at.y + target.body.bbHeight / 2.0, at.z), s.possessedColor.argb(), false)
                drew = true
            }
        }
        if (target != null && s.avoid.value()) {
            for (c in list) if (c.body.id != possessedId && c.body.id !in hiddenIds && !c.body.isRemoved) box(c.body, s.avoidColor.argb())
        }
        if (bossHittable()) {
            box(bossBody, s.bossColor.argb())
            if (s.tracer.value()) {
                val at = bossBody.getPosition(partialTick)
                SlayerRender.tracer(context.poseStack(), buffers, Vec3(at.x, at.y + bossBody.bbHeight / 2.0, at.z), s.bossColor.argb(), false)
            }
        }
        if (drew) GeilerAddonsRenderTypes.endBatches(buffers)
    }

    /** World labels (projected): which chief to hit, which not to, the boss state and Bloodfrenzy stacks. */
    fun renderHud(graphics: GuiGraphicsExtractor) {
        val bossBody = boss ?: return
        if (!isActive() || !s.labels.value()) return
        val client = Minecraft.getInstance()
        if (client.gui.hud.isHidden()) return
        val camera = client.gameRenderer.mainCamera()
        fun label(entity: LivingEntity, text: String, color: Int, lift: Double) {
            if (entity.isRemoved || !entity.isAlive) return
            val at = ProjectedLabelRenderer.entityBox(entity)
            ProjectedLabelRenderer.drawFloatingText(graphics, camera, client.font, Vec3(at.center.x, at.maxY + lift, at.center.z), text, color, 1.0f)
        }
        val list = chiefs
        val target = list.firstOrNull { it.body.id == possessedId }
        if (target != null) {
            val name = target.kind.display.uppercase(java.util.Locale.ROOT)
            label(target.body, if (source == "heading") "HIT $name (incoming)" else "HIT $name", s.possessedColor.argb(), 0.9)
            if (s.avoid.value()) for (c in list) if (c.body.id != possessedId && c.body.id !in hiddenIds) label(c.body, "DON'T HIT", s.avoidColor.argb(), 0.9)
        }
        val t = timer
        val lines = StringBuilder()
        when {
            t != null && t.vulnerableSeconds > 0 -> lines.append("VULNERABLE ${t.vulnerableSeconds}s")
            phase == WolfFightRules.Phase.CHOOSING -> lines.append("Choosing...")
            phase == WolfFightRules.Phase.POLTERAGE -> lines.append("POLTERAGE")
        }
        if (t != null && t.protectedPercent > 0) lines.append(if (lines.isEmpty()) "" else "  ").append("PROTECTED ${t.protectedPercent}%")
        if (t != null && t.stacks > 0) lines.append(if (lines.isEmpty()) "" else "  ").append("Bloodfrenzy ${t.stacks}")
        if (lines.isNotEmpty() && !bossBody.isInvisible) label(bossBody, lines.toString(), s.bossColor.argb(), 1.2)
    }

    /** Declared in `module-settings.json`; this module only binds behaviour to the setting ids. */
    private class Settings {
        val spec = ModuleSettingsSpec.of("Wolf Slayer")
        val possessed = spec.toggle("possessed")
        val avoid = spec.toggle("avoid")
        val labels = spec.toggle("labels")
        val tracer = spec.toggle("tracer")
        val hideOthers = spec.toggle("hideOthers")
        val early = spec.toggle("early")
        val bloodfrenzy = spec.toggle("bloodfrenzy")
        val stacks = spec.slider("stacks")
        val sound = spec.toggle("sound")
        val depthCheck = spec.toggle("depthCheck")
        val possessedColor = spec.color("possessedColor")
        val avoidColor = spec.color("avoidColor")
        val bossColor = spec.color("bossColor")
    }

    companion object {
        private const val TRAIL_TICKS = 5
        private const val HEADING_HOLD_TICKS = 40L
        private const val FLIGHT_TICKS = 60L
        private const val PARTICLE_TICKS = 20L
        private const val SPEED_WARMUP_TICKS = 5
        private const val SPEED_THRESHOLD = 0.22
        private const val CHIEF_RANGE = 40.0
        private const val PAIR_RADIUS_SQ = 2.5 * 2.5
        private const val ALERT_TICKS = 30
        private const val GREEN = 0xFF55FF55.toInt()
        private const val RED = 0xFFFF5555.toInt()

        @JvmField
        val INSTANCE = WolfSlayerModule(Settings())
    }
}
