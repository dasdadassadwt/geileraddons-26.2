package geiler.addons.client.macros.tiki

import geiler.addons.client.macros.area.GateArea
import geiler.addons.client.macros.area.PaintedArea
import geiler.addons.client.macros.config.AreaKillerConfig
import geiler.addons.client.macros.input.CpsClicker
import geiler.addons.client.macros.input.ItemSwitcher
import geiler.addons.client.macros.input.SimulatedMouse
import geiler.addons.client.macros.input.WalkInput
import geiler.addons.client.macros.killer.AimPoint
import geiler.addons.client.macros.killer.DirectChase
import geiler.addons.client.macros.killer.MobNames
import geiler.addons.client.macros.pathing.Terrain
import geiler.addons.client.macros.rotation.LookControl
import geiler.addons.client.tiki.TikiTargetRules
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.util.Util
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.AbstractSkullBlock
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.Locale
import java.util.function.DoubleSupplier
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Executes the woken-Tiki Huntaxe + Pocket Black Hole capture sequence:
 * - Default (`deployBlackHoleOnWake = true`): immediately deploys the Pocket Black Hole onto a verified solid floor
 *   block the moment the last puzzle click wakes the Tiki, fast-swaps back to Huntaxe, locks onto the spawned Tiki,
 *   and taps it down to 1 HP / <= 10% for instant suction.
 * - Optional (`deployBlackHoleOnWake = false`): waits for spawn -> weakens with Huntaxe -> deploys floor Black Hole
 *   -> swaps back -> finishes capture.
 */
class TikiCombatExecutor(
    private val sharedConfig: AreaKillerConfig,
    private val log: (String) -> Unit,
) {
    enum class Phase {
        WAIT_SPAWN,
        WEAKEN,
        DEPLOY_BLACK_HOLE,
        SWAP_BACK,
        FINISH,
        AWAIT_CAPTURE,
    }

    enum class Status {
        FIGHTING,
        CAPTURED,
        CONTESTED,
        FAILED,
    }

    data class Params(
        val huntaxeSlot: Int,
        val blackHoleSlot: Int,
        val deployBlackHoleOnWake: Boolean = true,
        val maxDamageTwoTap: Boolean,
        val deployHpPercent: Double,
        val fastSwapMinMs: Int,
        val fastSwapMaxMs: Int,
        val leftCpsMin: Double,
        val leftCpsMax: Double,
        val cpsRandomness: Double,
    )

    private val aim = AimPoint(sharedConfig)
    private val chase = DirectChase()
    private var cpsMin = 8.0
    private var cpsMax = 12.0
    private var cpsRand = 45.0
    private val leftClicker = CpsClicker(
        SimulatedMouse.Button.LEFT,
        DoubleSupplier { cpsMin },
        DoubleSupplier { cpsMax },
        DoubleSupplier { cpsRand },
    )

    private var originCoord: BlockPos? = null
    private var phase = Phase.WAIT_SPAWN
    private var target: LivingEntity? = null
    private var phaseSinceMs = 0L
    private var combatStartedMs = 0L
    private var confirmedHits = 0
    private var lastHitMs = 0L
    private var blackHolePlacedMs = 0L

    /** The last fight ended because its Tiki despawned; its capture chat may still arrive a few seconds later. */
    private var endedByDespawn = false

    fun endedByDespawn(): Boolean = endedByDespawn
    private var blackHoleRedeploys = 0
    private var wakeDeployMode = true
    private var bhAimPoint: Vec3? = null
    private var bhBlockedTicks = 0
    private var missedHitTicks = 0
    private var captureChatSeen = false
    private var contestedChatSeen = false
    private var blackHoleCooldownMs = 0L

    fun phaseLabel(): String {
        val t = target
        val hpText = if (t != null && t.level() is ClientLevel) {
            val f = tikiHealthFraction(t.level() as ClientLevel, t)
            if (f.isNaN()) "" else String.format(Locale.ROOT, " (%.0f%%)", f * 100.0)
        } else ""
        return when (phase) {
            Phase.WAIT_SPAWN -> "Waiting Tiki spawn"
            Phase.WEAKEN -> "Huntaxe hit$hpText"
            Phase.DEPLOY_BLACK_HOLE -> "Deploying Black Hole"
            Phase.SWAP_BACK -> "Swapping to Huntaxe"
            Phase.FINISH -> "Final Huntaxe hit$hpText"
            Phase.AWAIT_CAPTURE -> "Capturing Tiki"
        }
    }

    fun currentTarget(): Entity? = target

    fun start(coord: BlockPos, deployOnWake: Boolean = true) {
        originCoord = coord.immutable()
        wakeDeployMode = TikiTargetRules.isImmediateWakeBlackHole(deployOnWake)
        phase = if (wakeDeployMode) Phase.DEPLOY_BLACK_HOLE else Phase.WAIT_SPAWN
        target = null
        val now = Util.getMillis()
        combatStartedMs = now
        phaseSinceMs = now
        confirmedHits = 0
        lastHitMs = 0L
        blackHolePlacedMs = 0L
        endedByDespawn = false
        blackHoleRedeploys = 0
        bhAimPoint = null
        bhBlockedTicks = 0
        missedHitTicks = 0
        captureChatSeen = false
        contestedChatSeen = false
        blackHoleCooldownMs = 0L
        aim.reset()
        chase.reset()
        log("combat start at=${coord.x},${coord.y},${coord.z} deployOnWake=$wakeDeployMode")
    }

    fun clear(client: Minecraft? = null) {
        if (client != null) leftClicker.release(client)
        originCoord = null
        target = null
        bhAimPoint = null
        missedHitTicks = 0
        captureChatSeen = false
        contestedChatSeen = false
    }

    fun onChatMessage(plain: String) {
        if (originCoord == null) return
        if (TikiTargetRules.isCaptureChat(plain)) {
            if (TikiTargetRules.combatAcceptsCaptureChat(blackHolePlacedMs > 0L, confirmedHits)) {
                captureChatSeen = true
            } else {
                log("capture chat ignored: this fight has no Black Hole or hit yet")
            }
        }
        val lower = plain.lowercase(Locale.ROOT)
        if (lower.contains("currently hunting this monster")) {
            contestedChatSeen = true
        }
        if (lower.contains("can't move your black hole") || lower.contains("on cooldown")) {
            blackHoleCooldownMs = Util.getMillis() + 1_200L
        }
    }

    fun tick(
        client: Minecraft,
        player: LocalPlayer,
        level: ClientLevel,
        painted: PaintedArea?,
        input: WalkInput,
        look: LookControl,
        items: ItemSwitcher,
        params: Params,
        holdClicks: Boolean,
    ): Status {
        cpsMin = params.leftCpsMin
        cpsMax = params.leftCpsMax
        cpsRand = params.cpsRandomness
        val coord = originCoord ?: return Status.FAILED
        val now = Util.getMillis()

        if (captureChatSeen) {
            leftClicker.release(client)
            input.stand(false)
            log("combat captured via chat totalMs=${now - combatStartedMs}")
            return Status.CAPTURED
        }
        if (contestedChatSeen) {
            leftClicker.release(client)
            input.stand(false)
            log("combat contested chat received")
            return Status.CONTESTED
        }
        if (now - combatStartedMs > MAX_COMBAT_MS) {
            leftClicker.release(client)
            input.stand(false)
            log("combat timeout totalMs=${now - combatStartedMs} phase=$phase")
            return Status.FAILED
        }

        input.sneak(false)

        // Opportunistically lock onto the woken Tiki as soon as it spawns (even while placing Black Hole on wake).
        if (target == null || target!!.isRemoved || !target!!.isAlive) {
            findTikiEntity(level, player, coord)?.let { (found, matchedName) ->
                target = found
                log("combat entity matched delayMs=${now - combatStartedMs} name='$matchedName' phase=$phase")
            }
        }

        // Phases that may run BEFORE the woken Tiki entity finishes spawning: DEPLOY_BLACK_HOLE, SWAP_BACK, WAIT_SPAWN.
        when (phase) {
            Phase.DEPLOY_BLACK_HOLE -> {
                leftClicker.release(client)
                input.stand(false)
                if (params.blackHoleSlot !in 0..8) {
                    log("combat no Black Hole slot available")
                    return Status.FAILED
                }
                items.want(player, params.blackHoleSlot, params.fastSwapMinMs, params.fastSwapMaxMs)
                // Fast small-angle (~10-16 deg) open-air or non-entity aim: no need to look 90 deg down at the floor!
                val aimPt = bhAimPoint ?: pickQuickBlackHoleAim(level, player, coord, target).also { bhAimPoint = it }
                val bhAngles = geiler.addons.client.macros.rotation.SmoothRotation.lookAt(player.eyePosition, aimPt)
                look.lookAlong(bhAngles.yaw, bhAngles.pitch, false)
                if (holdClicks || !items.holding(player, params.blackHoleSlot) || now < blackHoleCooldownMs) return Status.FIGHTING

                val picked = player.raycastHitResult(1.0f, player)
                client.hitResult = picked
                val isEntity = picked is EntityHitResult
                val isSkull = picked is BlockHitResult &&
                    level.getBlockState(picked.blockPos).block is AbstractSkullBlock
                if (!TikiTargetRules.isValidBlackHoleAirOrBlockHit(isEntity, isSkull)) {
                    if (++bhBlockedTicks >= 3) {
                        bhAimPoint = pickQuickBlackHoleAim(level, player, coord, target, widerOffset = true)
                        bhBlockedTicks = 0
                    }
                    if (now - phaseSinceMs < 1_400L) return Status.FIGHTING
                    log("combat BH aim blocked by entity/skull for >1.4s -> SWAP_BACK")
                    phase = Phase.SWAP_BACK
                    phaseSinceMs = now
                    return Status.FIGHTING
                }

                SimulatedMouse.press(client, SimulatedMouse.Button.RIGHT)
                SimulatedMouse.release(client, SimulatedMouse.Button.RIGHT)
                blackHolePlacedMs = now
                bhAimPoint = null
                bhBlockedTicks = 0
                phase = Phase.SWAP_BACK
                phaseSinceMs = now
                val hpNow = target?.let { tikiHealthFraction(level, it) } ?: Double.NaN
                val where = if (picked is BlockHitResult && picked.type == HitResult.Type.BLOCK) {
                    "block=${picked.blockPos.x},${picked.blockPos.y},${picked.blockPos.z}"
                } else {
                    "air"
                }
                log("combat deployed Black Hole ($where) wake=$wakeDeployMode hp=${fmt(hpNow)}")
                return Status.FIGHTING
            }

            Phase.SWAP_BACK -> {
                leftClicker.release(client)
                input.stand(false)
                val mobNow = target
                if (mobNow != null && !mobNow.isRemoved && mobNow.isAlive) {
                    val spot = aim.spotFor(mobNow, false)
                    look.lookAtEntity(mobNow, spot.height, spot.sideX, spot.sideZ, false)
                } else {
                    look.lookAt(Vec3(coord.x + 0.5, coord.y + 1.5, coord.z + 0.5))
                }
                items.want(player, params.huntaxeSlot, params.fastSwapMinMs, params.fastSwapMaxMs)
                if (items.holding(player, params.huntaxeSlot)) {
                    val hpNow = mobNow?.let { tikiHealthFraction(level, it) } ?: Double.NaN
                    phase = when {
                        mobNow == null || mobNow.isRemoved || !mobNow.isAlive -> Phase.WAIT_SPAWN
                        TikiTargetRules.isReadyToCapture(hpNow) -> Phase.AWAIT_CAPTURE
                        else -> Phase.FINISH
                    }
                    phaseSinceMs = now
                    log("combat swapped back to Huntaxe -> $phase")
                }
                return Status.FIGHTING
            }

            Phase.WAIT_SPAWN -> {
                leftClicker.release(client)
                input.stand(false)
                if (params.huntaxeSlot in 0..8) items.want(player, params.huntaxeSlot, params.fastSwapMinMs, params.fastSwapMaxMs)
                look.lookAt(Vec3(coord.x + 0.5, coord.y + 1.8, coord.z + 0.5))
                val found = target
                if (found != null && !found.isRemoved && found.isAlive) {
                    phase = if (blackHolePlacedMs > 0L) Phase.FINISH else Phase.WEAKEN
                    phaseSinceMs = now
                    log("combat target ready -> $phase (bhPlaced=${blackHolePlacedMs > 0L})")
                    return Status.FIGHTING
                }
                if (now - phaseSinceMs > SPAWN_TIMEOUT_MS) {
                    log("combat spawn timeout")
                    return Status.FAILED
                }
                return Status.FIGHTING
            }

            else -> Unit
        }

        val mob = target
        if (mob == null || mob.isRemoved || !mob.isAlive) {
            leftClicker.release(client)
            input.stand(false)
            val reacquired = findTikiEntity(level, player, coord)?.first
            if (reacquired != null) {
                target = reacquired
                return Status.FIGHTING
            }
            // If we already placed the Black Hole or damaged the Tiki, its disappearance means capture/kill finished!
            return if (phase == Phase.AWAIT_CAPTURE || phase == Phase.FINISH || blackHolePlacedMs > 0L) {
                log("combat entity despawned after engage totalMs=${now - combatStartedMs}")
                endedByDespawn = true
                Status.CAPTURED
            } else {
                log("combat entity vanished prematurely")
                Status.FAILED
            }
        }

        val hp = tikiHealthFraction(level, mob)
        val region = GateArea.create(IntArray(0), IntArray(0), 0, null, painted)
        val terrain = Terrain(level, player, sharedConfig, region)

        when (phase) {
            Phase.WEAKEN -> {
                if (TikiTargetRules.shouldDeployBlackHole(params.maxDamageTwoTap, confirmedHits, hp, params.deployHpPercent)) {
                    leftClicker.release(client)
                    phase = Phase.DEPLOY_BLACK_HOLE
                    phaseSinceMs = now
                    bhAimPoint = null
                    bhBlockedTicks = 0
                    log("combat -> deploy BH hits=$confirmedHits hp=${fmt(hp)}")
                    return Status.FIGHTING
                }
                engageMelee(client, player, level, terrain, mob, input, look, items, params.huntaxeSlot, params.fastSwapMinMs, params.fastSwapMaxMs, holdClicks)
            }

            Phase.FINISH -> {
                if (TikiTargetRules.isReadyToCapture(hp)) {
                    leftClicker.release(client)
                    phase = Phase.AWAIT_CAPTURE
                    phaseSinceMs = now
                    log("combat ready to capture hp=${fmt(hp)}")
                    return Status.FIGHTING
                }
                engageMelee(client, player, level, terrain, mob, input, look, items, params.huntaxeSlot, params.fastSwapMinMs, params.fastSwapMaxMs, holdClicks)
            }

            Phase.AWAIT_CAPTURE -> {
                leftClicker.release(client)
                input.stand(false)
                val spot = aim.spotFor(mob, false)
                look.lookAtEntity(mob, spot.height, spot.sideX, spot.sideZ, false)
                // If the Tiki healed or stayed above 10%, hit it again.
                if (!hp.isNaN() && hp > 0.12) {
                    phase = Phase.FINISH
                    phaseSinceMs = now
                    return Status.FIGHTING
                }
                // If it stays at 1 HP for > 2.8 s without getting sucked (stun or knocked far from Black Hole), re-deploy once.
                if (now - phaseSinceMs > 2_800L && !hasBlackHoleNearby(level, mob) && blackHoleRedeploys < 2) {
                    blackHoleRedeploys++
                    bhAimPoint = null
                    bhBlockedTicks = 0
                    phase = Phase.DEPLOY_BLACK_HOLE
                    phaseSinceMs = now
                    log("combat redeploying Black Hole attempt=$blackHoleRedeploys")
                }
            }

            Phase.WAIT_SPAWN, Phase.DEPLOY_BLACK_HOLE, Phase.SWAP_BACK -> Unit
        }
        return Status.FIGHTING
    }

    private fun engageMelee(
        client: Minecraft,
        player: LocalPlayer,
        level: ClientLevel,
        terrain: Terrain,
        mob: LivingEntity,
        input: WalkInput,
        look: LookControl,
        items: ItemSwitcher,
        huntaxeSlot: Int,
        swapMinMs: Int,
        swapMaxMs: Int,
        holdClicks: Boolean,
    ) {
        if (huntaxeSlot in 0..8) items.want(player, huntaxeSlot, swapMinMs, swapMaxMs)

        // If crosshair has missed for >= 4 ticks (e.g. knockback, Black Hole pull, or edge offset), lock dead-center on torso.
        if (missedHitTicks >= 4) {
            look.lookAtEntity(mob, 0.50, 0.0, 0.0, false)
        } else {
            val spot = aim.spotFor(mob, false)
            look.lookAtEntity(mob, spot.height, spot.sideX, spot.sideZ, false)
        }

        val hit = player.raycastHitResult(1.0f, client.cameraEntity ?: player)
        client.hitResult = hit
        // Hypixel Tikis are composite mobs (e.g. invisible Slime hitbox + Zombie body): accept co-located hitboxes!
        val directHitMob = hit is EntityHitResult && (
            hit.entity === mob ||
                (hit.entity is LivingEntity && TikiTargetRules.isSameCompositeTikiHit(
                    hypot(hit.entity.x - mob.x, hit.entity.z - mob.z),
                    abs(hit.entity.y - mob.y),
                    MobNames.isRealPlayer(hit.entity),
                    hit.entity is ArmorStand,
                ))
            )
        val dist = player.distanceTo(mob).toDouble()

        // Detect non-solid grass / crimson roots blocking the crosshair right in front of the Tiki.
        val eye = player.eyePosition
        val lookRayEnd = eye.add(player.getViewVector(1.0f).scale(3.3))
        val blockedByFoliage = hit is BlockHitResult &&
            level.getBlockState(hit.blockPos).getCollisionShape(level, hit.blockPos).isEmpty &&
            mob.boundingBox.inflate(0.15).clip(eye, lookRayEnd).isPresent

        // Never let strict head-to-head hasLineOfSight block a live crosshair hit on the Tiki's body under a cave lip!
        val inRange = directHitMob ||
            (player.getAttackRangeWith(player.mainHandItem).isInRange(player, mob.boundingBox, 0.0) &&
                (player.hasLineOfSight(mob) || dist <= 3.1))

        // Stand naturally when hitting cleanly, but step closer whenever missedHitTicks >= 4 or grass blocks reach!
        val effectiveMisses = if (blockedByFoliage) maxOf(missedHitTicks, 4) else missedHitTicks
        if (TikiLivePlannerLogic.shouldStepCloserInCombat(inRange, dist, effectiveMisses)) {
            chase.step(player, terrain, mob, 2.05, 10.0, true, 5.0, input)
        } else {
            input.stand(false)
        }

        if (holdClicks || !items.holding(player, huntaxeSlot)) {
            leftClicker.release(client)
            return
        }

        if (directHitMob) {
            missedHitTicks = 0
        } else {
            missedHitTicks++
            if (missedHitTicks % 12 == 0) {
                val hitDesc = when (hit) {
                    is BlockHitResult -> "BLOCK(${level.getBlockState(hit.blockPos).block.name.string})"
                    is EntityHitResult -> "ENTITY(${hit.entity.type.description.string})"
                    else -> hit.type.name
                }
                log("combat aim miss ticks=$missedHitTicks hit=$hitDesc dist=${fmt(dist)} res=${fmt(look.residualDegrees(player))}")
            }
        }

        val canSwing = directHitMob || blockedByFoliage
        val clicks = leftClicker.tick(client, canSwing)
        if (clicks > 0 && directHitMob) {
            val now = Util.getMillis()
            // Hypixel melee invulnerability frames (~450ms): count distinct swings spaced apart as confirmed hits.
            if (now - lastHitMs >= 350L) {
                confirmedHits++
                lastHitMs = now
            }
        }
    }

    /**
     * Picks the smallest camera nudge (~10-16 deg from current view) whose ray misses every living entity hitbox and
     * every interactive skull block so the Pocket Black Hole can be placed right in open air (or a clear block) in ~60 ms
     * without swinging 90 deg down to the floor and back!
     */
    private fun pickQuickBlackHoleAim(
        level: ClientLevel,
        player: LocalPlayer,
        coord: BlockPos,
        mob: LivingEntity?,
        widerOffset: Boolean = false,
    ): Vec3 {
        val eye = player.eyePosition
        val baseYaw = player.yRot
        val basePitch = player.xRot.coerceIn(-45f, 45f)
        val blockers = level.getEntities(player, player.boundingBox.inflate(6.0)) {
            it is LivingEntity && it !is ArmorStand && it.isAlive && !it.isRemoved
        }
        val tikiCenter = mob?.boundingBox?.center ?: Vec3(coord.x + 0.5, coord.y + 1.5, coord.z + 0.5)
        // Prefer nudging slightly away from the Tiki's horizontal center, trying small angles first!
        val toTikiYaw = geiler.addons.client.macros.rotation.SmoothRotation.lookAt(eye, tikiCenter).yaw
        val yawDiff = net.minecraft.util.Mth.wrapDegrees(baseYaw - toTikiYaw)
        val prefSign = if (yawDiff >= 0f) 1f else -1f

        val offsets: Array<FloatArray> = if (!widerOffset) {
            arrayOf(
                floatArrayOf(12f * prefSign, 4f),
                floatArrayOf(-12f * prefSign, 4f),
                floatArrayOf(16f * prefSign, -8f),
                floatArrayOf(-16f * prefSign, -8f),
                floatArrayOf(22f * prefSign, 8f),
                floatArrayOf(-22f * prefSign, 8f),
                floatArrayOf(0f, -22f),
                floatArrayOf(30f * prefSign, -12f),
                floatArrayOf(-30f * prefSign, -12f),
                floatArrayOf(0f, 34f),
            )
        } else {
            arrayOf(
                floatArrayOf(24f * prefSign, -12f),
                floatArrayOf(-24f * prefSign, -12f),
                floatArrayOf(38f * prefSign, -14f),
                floatArrayOf(-38f * prefSign, -14f),
                floatArrayOf(0f, -32f),
                floatArrayOf(55f * prefSign, 6f),
                floatArrayOf(-55f * prefSign, 6f),
            )
        }

        for (o in offsets) {
            val yaw = baseYaw + o[0]
            val pitch = (basePitch + o[1]).coerceIn(-75f, 75f)
            val dir = Vec3.directionFromRotation(pitch, yaw)
            val end = eye.add(dir.scale(4.5))
            if (blockers.any { it.boundingBox.inflate(0.28).clip(eye, end).isPresent }) continue
            val clip = level.clip(ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player))
            if (clip.type == HitResult.Type.BLOCK && level.getBlockState(clip.blockPos).block is AbstractSkullBlock) continue
            return end
        }
        // Fallback: look slightly upward into open air 4 blocks ahead.
        val fallbackDir = Vec3.directionFromRotation(-28f, baseYaw + 20f * prefSign)
        return eye.add(fallbackDir.scale(4.0))
    }

    /**
     * Matches the woken Tiki entity by locating Tiki name-tag armor stands first and pairing the closest living entity
     * centered underneath the Tiki hologram, so nearby pet holograms (e.g. Golden Dragon) never hijack the name or target.
     */
    private fun findTikiEntity(level: ClientLevel, player: LocalPlayer, coord: BlockPos): Pair<LivingEntity, String>? {
        val searchBox = AABB(coord).inflate(11.0)
        val tikiTags = ArrayList<ArmorStand>()
        for (e in level.getEntities(player, searchBox.inflate(1.5))) {
            if (e is ArmorStand && e.customName != null && TikiTargetRules.isTikiName(e.customName!!.string)) {
                tikiTags.add(e)
            }
        }

        var best: LivingEntity? = null
        var bestName = ""
        var bestScore = Double.POSITIVE_INFINITY
        for (entity in level.getEntities(player, searchBox)) {
            if (entity !is LivingEntity || entity is ArmorStand || !entity.isAlive || entity.isRemoved) continue
            if (MobNames.isRealPlayer(entity)) continue

            val directName = entity.customName?.string?.takeIf { TikiTargetRules.isTikiName(it) }
            var matchedTagName = directName
            var tagHorizDistSq = 0.0
            if (matchedTagName == null) {
                var nearestTagDist = Double.POSITIVE_INFINITY
                for (tag in tikiTags) {
                    val dx = tag.x - entity.x
                    val dz = tag.z - entity.z
                    val hSq = dx * dx + dz * dz
                    val dy = tag.y - entity.y
                    if (hSq <= 0.85 * 0.85 && dy >= -0.4 && dy <= entity.bbHeight + 2.4 && hSq < nearestTagDist) {
                        nearestTagDist = hSq
                        matchedTagName = tag.customName!!.string
                        tagHorizDistSq = hSq
                    }
                }
            }
            if (matchedTagName == null) continue

            val coordDistSq = entity.distanceToSqr(coord.x + 0.5, coord.y + 1.0, coord.z + 0.5)
            val score = tagHorizDistSq * 25.0 + coordDistSq
            if (score < bestScore) {
                bestScore = score
                best = entity
                bestName = MobNames.normalize(matchedTagName)
            }
        }
        return best?.let { it to bestName }
    }

    private fun tikiHealthFraction(level: ClientLevel, mob: LivingEntity): Double {
        val tikiOnly = MobNames.rawNames(level, mob).filter { TikiTargetRules.isTikiName(it) }
        if (tikiOnly.isNotEmpty()) {
            val f = MobNames.healthFractionOf(tikiOnly)
            if (!f.isNaN()) return f
        }
        return MobNames.healthFraction(level, mob)
    }

    private fun hasBlackHoleNearby(level: ClientLevel, mob: LivingEntity): Boolean {
        val around = mob.boundingBox.inflate(7.0)
        for (e in level.getEntities(mob, around)) {
            if (e is ArmorStand && e.customName != null && TikiTargetRules.isBlackHoleHologram(e.customName!!.string)) {
                return true
            }
        }
        return false
    }

    private fun fmt(v: Double): String = if (v.isNaN()) "NaN" else String.format(Locale.ROOT, "%.2f", v)

    companion object {
        private const val SPAWN_TIMEOUT_MS = 3_500L
        private const val MAX_COMBAT_MS = 22_000L
    }
}
