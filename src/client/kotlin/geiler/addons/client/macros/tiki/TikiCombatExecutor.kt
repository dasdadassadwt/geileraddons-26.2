package geiler.addons.client.macros.tiki

import geiler.addons.client.macros.area.GateArea
import geiler.addons.client.macros.area.PaintedArea
import geiler.addons.client.macros.config.AreaKillerConfig
import geiler.addons.client.macros.failsafe.FailsafeConfig
import geiler.addons.client.macros.input.CpsClicker
import geiler.addons.client.macros.input.ItemSwitcher
import geiler.addons.client.macros.input.SimulatedMouse
import geiler.addons.client.macros.input.WalkInput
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
import java.util.concurrent.ThreadLocalRandom
import java.util.function.DoubleSupplier
import kotlin.math.abs
import kotlin.math.atan2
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
        ANOMALY,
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

    private val chase = DirectChase()
    private var combatSpotEntityId = Int.MIN_VALUE
    private var combatSpotHeight = 0.62
    private var combatSpotSideX = 0.0
    private var combatSpotSideZ = 0.0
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
    private var readyCaptureSinceMs = 0L
    private var followThroughMs = 0L
    private var backstepSign = 1.0f

    // WP-7B combat entity sanity telemetry
    private var lastTargetEntityId = Int.MIN_VALUE
    private var targetMatchedMs = 0L
    private var lastTargetPos: Vec3? = null
    private var lowestObservedHp = Double.NaN
    private var zeroDamageSwings = 0
    private var firstZeroDamageSwingMs = 0L
    private var lastAnomalyKind = ""
    private var lastAnomalyDetail = ""

    fun lastAnomalyKind(): String = lastAnomalyKind

    fun lastAnomalyDetail(): String = lastAnomalyDetail

    /** Synchronously releases held combat clicks on failsafe freeze. */
    fun releaseClicks(client: Minecraft) {
        leftClicker.release(client)
    }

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

    fun isDeployingBlackHole(): Boolean = phase == Phase.DEPLOY_BLACK_HOLE

    @JvmOverloads
    fun start(coord: BlockPos, deployOnWake: Boolean = true, preDeployedBh: Boolean = false) {
        originCoord = coord.immutable()
        wakeDeployMode = TikiTargetRules.isImmediateWakeBlackHole(deployOnWake)
        val now = Util.getMillis()
        phase = when {
            preDeployedBh -> Phase.SWAP_BACK
            wakeDeployMode -> Phase.DEPLOY_BLACK_HOLE
            else -> Phase.WAIT_SPAWN
        }
        target = null
        combatStartedMs = now
        phaseSinceMs = now
        confirmedHits = 0
        lastHitMs = 0L
        blackHolePlacedMs = if (preDeployedBh) now else 0L
        endedByDespawn = false
        blackHoleRedeploys = 0
        bhAimPoint = null
        bhBlockedTicks = 0
        missedHitTicks = 0
        captureChatSeen = false
        contestedChatSeen = false
        blackHoleCooldownMs = 0L
        readyCaptureSinceMs = 0L
        followThroughMs = 0L
        backstepSign = if (ThreadLocalRandom.current().nextBoolean()) 1.0f else -1.0f
        combatSpotEntityId = Int.MIN_VALUE
        lastTargetEntityId = Int.MIN_VALUE
        targetMatchedMs = 0L
        lastTargetPos = null
        lowestObservedHp = Double.NaN
        zeroDamageSwings = 0
        firstZeroDamageSwingMs = 0L
        lastAnomalyKind = ""
        lastAnomalyDetail = ""
        chase.reset()
        log("combat start at=${coord.x},${coord.y},${coord.z} deployOnWake=$wakeDeployMode preDeployedBh=$preDeployedBh -> $phase")
    }

    fun clear(client: Minecraft? = null) {
        if (client != null) leftClicker.release(client)
        originCoord = null
        target = null
        bhAimPoint = null
        missedHitTicks = 0
        captureChatSeen = false
        contestedChatSeen = false
        readyCaptureSinceMs = 0L
        followThroughMs = 0L
        lastTargetEntityId = Int.MIN_VALUE
        targetMatchedMs = 0L
        lastTargetPos = null
        lowestObservedHp = Double.NaN
        zeroDamageSwings = 0
        firstZeroDamageSwingMs = 0L
        lastAnomalyKind = ""
        lastAnomalyDetail = ""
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
        nextPreTurnAim: Vec3? = null,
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
                // If Black Hole was already deployed during right-click solving and is active near the Tiki, skip straight to Huntaxe!
                if (blackHoleRedeploys == 0 && hasBlackHoleNearCoord(level, coord)) {
                    blackHolePlacedMs = now
                    bhAimPoint = null
                    bhBlockedTicks = 0
                    phase = Phase.SWAP_BACK
                    phaseSinceMs = now
                    if (params.huntaxeSlot in 0..8) {
                        val swapLo = minOf(params.fastSwapMinMs, 55)
                        val swapHi = maxOf(swapLo, minOf(params.fastSwapMaxMs, 145))
                        items.want(player, params.huntaxeSlot, swapLo, swapHi)
                    }
                    log("combat Black Hole already active near totem -> fast SWAP_BACK")
                    return Status.FIGHTING
                }
                if (params.blackHoleSlot !in 0..8) {
                    log("combat no Black Hole slot available")
                    return Status.FAILED
                }
                items.want(player, params.blackHoleSlot, params.fastSwapMinMs, params.fastSwapMaxMs)
                // On green-skull wake, immediately aim ~10-14 deg off the totem/spawning mob on tick 0 so BH fires in 1-2 ticks!
                val wakeInstant = wakeDeployMode && blackHoleRedeploys == 0 && (now - combatStartedMs) < 500L
                val aimPt = bhAimPoint ?: pickQuickBlackHoleAim(level, player, coord, target, avoidCenterOnWake = wakeInstant).also { bhAimPoint = it }
                val bhAngles = geiler.addons.client.macros.rotation.SmoothRotation.lookAt(player.eyePosition, aimPt)
                look.lookAlong(bhAngles.yaw, bhAngles.pitch, wakeInstant)
                if (holdClicks || !items.holding(player, params.blackHoleSlot) || now < blackHoleCooldownMs) return Status.FIGHTING

                val picked = player.raycastHitResult(1.0f, player)
                client.hitResult = picked
                val isEntity = picked is EntityHitResult
                val isSkull = picked is BlockHitResult &&
                    level.getBlockState(picked.blockPos).block is AbstractSkullBlock
                if (!TikiTargetRules.isValidBlackHoleAirOrBlockHit(isEntity, isSkull)) {
                    if (++bhBlockedTicks >= 1) {
                        bhAimPoint = pickQuickBlackHoleAim(level, player, coord, target, widerOffset = true, avoidCenterOnWake = true)
                        bhBlockedTicks = 0
                    }
                    if (now - phaseSinceMs < 1_200L) return Status.FIGHTING
                    log("combat BH aim blocked by entity/skull for >1.2s -> SWAP_BACK")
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
                // Start fast-swapping back to Huntaxe immediately on the same tick with humanized jitter (55–145 ms).
                if (params.huntaxeSlot in 0..8) {
                    val swapLo = minOf(params.fastSwapMinMs, 55)
                    val swapHi = maxOf(swapLo, minOf(params.fastSwapMaxMs, 145))
                    items.want(player, params.huntaxeSlot, swapLo, swapHi)
                }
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
                    lookAtMobCalmly(player, mobNow, look)
                } else {
                    look.lookAt(Vec3(coord.x + 0.5, coord.y + 1.5, coord.z + 0.5))
                }
                val swapLo = minOf(params.fastSwapMinMs, 55)
                val swapHi = maxOf(swapLo, minOf(params.fastSwapMaxMs, 145))
                items.want(player, params.huntaxeSlot, swapLo, swapHi)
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

        // WP-7B: Combat entity sanity checks (abnormal max HP, sudden >12m entity teleport, zero-damage invincible mob).
        val fs = FailsafeConfig.current()
        if (fs.enabled && fs.tikiCombatSanityGuard) {
            if (mob.id != lastTargetEntityId) {
                lastTargetEntityId = mob.id
                targetMatchedMs = now
                lastTargetPos = mob.position()
                lowestObservedHp = hp
                zeroDamageSwings = 0
                firstZeroDamageSwingMs = 0L
            } else {
                val prevPos = lastTargetPos
                val curPos = mob.position()
                lastTargetPos = curPos
                if (prevPos != null) {
                    val stepDist = prevPos.distanceTo(curPos)
                    if (isEntityTeleportAnomaly(stepDist)) {
                        leftClicker.release(client)
                        look.release()
                        input.stand(false)
                        lastAnomalyKind = "tiki_entity_teleport"
                        lastAnomalyDetail = "Tiki entity teleported ${fmt(stepDist)} m in 1 tick"
                        log("combat ANOMALY $lastAnomalyDetail")
                        return Status.ANOMALY
                    }
                }
            }
            val maxHp = tikiMaxHealth(level, mob)
            if (isAbnormalTikiMaxHp(maxHp)) {
                leftClicker.release(client)
                look.release()
                input.stand(false)
                lastAnomalyKind = "tiki_abnormal_hp"
                lastAnomalyDetail = "Tiki has abnormal max HP (${fmt(maxHp)})"
                log("combat ANOMALY $lastAnomalyDetail")
                return Status.ANOMALY
            }
            if (!hp.isNaN() && (lowestObservedHp.isNaN() || hp < lowestObservedHp - 0.005)) {
                lowestObservedHp = hp
                zeroDamageSwings = 0
                firstZeroDamageSwingMs = 0L
            }
        }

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
                engageMelee(client, player, level, painted, mob, input, look, items, params.huntaxeSlot, params.fastSwapMinMs, params.fastSwapMaxMs, holdClicks)
                if (fs.enabled && fs.tikiCombatSanityGuard && zeroDamageSwings > 0 &&
                    isZeroDamageAnomaly(zeroDamageSwings, now - firstZeroDamageSwingMs)
                ) {
                    leftClicker.release(client)
                    look.release()
                    input.stand(false)
                    lastAnomalyKind = "tiki_invincible_mob"
                    lastAnomalyDetail = "$zeroDamageSwings Huntaxe swings over ${now - firstZeroDamageSwingMs} ms dealt 0 damage (hp=${fmt(hp)})"
                    log("combat ANOMALY $lastAnomalyDetail")
                    return Status.ANOMALY
                }
            }

            Phase.FINISH -> {
                val bhActive = blackHolePlacedMs > 0L || hasBlackHoleNearby(level, mob) || hasBlackHoleNearCoord(level, coord)
                val lethal = TikiTargetRules.isReadyToCapture(hp) ||
                    (params.maxDamageTwoTap && confirmedHits >= 2 && (hp.isNaN() || hp <= 0.15))
                if (lethal) {
                    leftClicker.release(client)
                    phase = Phase.AWAIT_CAPTURE
                    phaseSinceMs = now
                    readyCaptureSinceMs = now
                    followThroughMs = 60L + ThreadLocalRandom.current().nextLong(101L)
                    log("combat ready to capture hp=${fmt(hp)} bhActive=$bhActive followMs=$followThroughMs")
                    return Status.FIGHTING
                }
                engageMelee(client, player, level, painted, mob, input, look, items, params.huntaxeSlot, params.fastSwapMinMs, params.fastSwapMaxMs, holdClicks)
                if (fs.enabled && fs.tikiCombatSanityGuard && zeroDamageSwings > 0 &&
                    isZeroDamageAnomaly(zeroDamageSwings, now - firstZeroDamageSwingMs)
                ) {
                    leftClicker.release(client)
                    look.release()
                    input.stand(false)
                    lastAnomalyKind = "tiki_invincible_mob"
                    lastAnomalyDetail = "$zeroDamageSwings Huntaxe swings over ${now - firstZeroDamageSwingMs} ms dealt 0 damage (hp=${fmt(hp)})"
                    log("combat ANOMALY $lastAnomalyDetail")
                    return Status.ANOMALY
                }
            }

            Phase.AWAIT_CAPTURE -> {
                leftClicker.release(client)
                input.stand(false)
                // If the Tiki healed or stayed above 12%, cancel early release and hit it again.
                if (!hp.isNaN() && hp > 0.12) {
                    readyCaptureSinceMs = 0L
                    phase = Phase.FINISH
                    phaseSinceMs = now
                    return Status.FIGHTING
                }
                val bhActive = blackHolePlacedMs > 0L || hasBlackHoleNearby(level, mob) || hasBlackHoleNearCoord(level, coord)
                if (bhActive) {
                    if (readyCaptureSinceMs == 0L) {
                        readyCaptureSinceMs = now
                        followThroughMs = 60L + ThreadLocalRandom.current().nextLong(101L)
                    }
                    if (nextPreTurnAim != null) {
                        look.lookAt(nextPreTurnAim)
                    } else {
                        lookAtMobCalmly(player, mob, look)
                    }
                    if (now - readyCaptureSinceMs >= followThroughMs) {
                        endedByDespawn = true
                        log("combat early release hp=${fmt(hp)} followMs=${now - readyCaptureSinceMs} preTurn=${nextPreTurnAim != null}")
                        return Status.CAPTURED
                    }
                    return Status.FIGHTING
                }
                lookAtMobCalmly(player, mob, look)
                // If it stays at 1 HP for > 2.8 s without a Black Hole nearby, re-deploy once.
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
        painted: PaintedArea?,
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

        // Hold one calm upper-chest aim point per spawned Tiki; snap dead-center if misses persist >= 4 ticks.
        lookAtMobCalmly(player, mob, look, forceCenter = missedHitTicks >= 4)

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

        // Stand naturally when hitting cleanly, step closer on misses, or subtly backstep/strafe if mob clips into camera.
        val effectiveMisses = if (blockedByFoliage) maxOf(missedHitTicks, 4) else missedHitTicks
        if (TikiLivePlannerLogic.shouldStepCloserInCombat(inRange, dist, effectiveMisses)) {
            val region = GateArea.create(IntArray(0), IntArray(0), 0, null, painted)
            val terrain = Terrain(level, player, sharedConfig, region)
            chase.step(player, terrain, mob, 2.05, 10.0, true, 5.0, input)
        } else if (inRange && dist < 1.8 && player.onGround()) {
            val awayYaw = (Math.toDegrees(atan2(player.z - mob.z, player.x - mob.x)) - 90.0).toFloat() + backstepSign * 22.0f
            if (TikiTerrainProbes.isSafeGroundStep(level, player, awayYaw, 0.85)) {
                input.walk(awayYaw, sprint = false, jump = false, strafe = true)
            } else {
                input.stand(false)
            }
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
            // WP-7B: count swings sent after 500 ms spawn grace when HP reading is available and has not dropped.
            if (targetMatchedMs > 0L && now - targetMatchedMs >= SPAWN_DAMAGE_GRACE_MS && !lowestObservedHp.isNaN()) {
                if (zeroDamageSwings == 0) firstZeroDamageSwingMs = now
                zeroDamageSwings += clicks
            }
            // Hypixel melee invulnerability frames (~450ms): count distinct swings spaced apart as confirmed hits.
            if (now - lastHitMs >= 350L) {
                confirmedHits++
                lastHitMs = now
            }
        }
    }

    /**
     * Holds one calm upper-chest aim spot per spawned Tiki instead of jittering every 250 ms.
     * Uses `lookAtExact(..., steady = true)` once within 4.5 deg on a settled target to suppress Rotation Engine wander.
     */
    private fun lookAtMobCalmly(player: LocalPlayer, mob: LivingEntity, look: LookControl, forceCenter: Boolean = false) {
        if (mob.id != combatSpotEntityId) {
            combatSpotEntityId = mob.id
            val rnd = ThreadLocalRandom.current()
            val spot = pickCalmCombatSpot(rnd.nextDouble(), rnd.nextDouble(), rnd.nextDouble())
            combatSpotHeight = spot[0]
            combatSpotSideX = spot[1]
            combatSpotSideZ = spot[2]
        }
        val h = if (forceCenter) 0.54 else combatSpotHeight
        val sx = if (forceCenter) 0.0 else combatSpotSideX
        val sz = if (forceCenter) 0.0 else combatSpotSideZ
        val steadyLock = look.residualDegrees(player) <= COMBAT_STEADY_DEG && mob.deltaMovement.horizontalDistanceSqr() <= 0.02
        if (steadyLock) {
            val chestPt = Vec3(mob.x + sx * mob.bbWidth, mob.y + mob.bbHeight * h, mob.z + sz * mob.bbWidth)
            look.lookAtExact(chestPt, steady = true)
        } else {
            look.lookAtEntity(mob, h, sx, sz, true)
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
        avoidCenterOnWake: Boolean = false,
    ): Vec3 {
        val eye = player.eyePosition
        val baseYaw = player.yRot
        val basePitch = player.xRot.coerceIn(-45f, 45f)
        val blockers = level.getEntities(player, player.boundingBox.inflate(6.0)) {
            it is LivingEntity && it !is ArmorStand && it.isAlive && !it.isRemoved
        }
        val totemZone = AABB(
            coord.x.toDouble(), coord.y.toDouble(), coord.z.toDouble(),
            coord.x + 1.0, coord.y + 3.2, coord.z + 1.0,
        ).inflate(0.35)
        val tikiCenter = mob?.boundingBox?.center ?: Vec3(coord.x + 0.5, coord.y + 1.5, coord.z + 0.5)
        val toTikiYaw = geiler.addons.client.macros.rotation.SmoothRotation.lookAt(eye, tikiCenter).yaw
        val yawDiff = net.minecraft.util.Mth.wrapDegrees(baseYaw - toTikiYaw)
        val prefSign = if (yawDiff >= 0f) 1f else -1f

        val offsets = wakeBlackHoleAngleOffsets(prefSign, avoidCenterOnWake, widerOffset)
        for (o in offsets) {
            val yaw = baseYaw + o[0]
            val pitch = (basePitch + o[1]).coerceIn(-75f, 75f)
            val dir = Vec3.directionFromRotation(pitch, yaw)
            val end = eye.add(dir.scale(4.5))
            if (avoidCenterOnWake && totemZone.clip(eye, end).isPresent) continue
            if (blockers.any { it.boundingBox.inflate(0.28).clip(eye, end).isPresent }) continue
            val clip = level.clip(ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player))
            if (clip.type == HitResult.Type.BLOCK && level.getBlockState(clip.blockPos).block is AbstractSkullBlock) continue
            return end
        }
        val fallbackDir = Vec3.directionFromRotation(-24f, baseYaw + 18f * prefSign)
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

    private fun tikiMaxHealth(level: ClientLevel, mob: LivingEntity): Double {
        val tikiOnly = MobNames.rawNames(level, mob).filter { TikiTargetRules.isTikiName(it) }
        if (tikiOnly.isNotEmpty()) {
            val max = MobNames.maxHealthOf(tikiOnly)
            if (!max.isNaN()) return max
        }
        return MobNames.maxHealthOf(MobNames.rawNames(level, mob))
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

    private fun hasBlackHoleNearCoord(level: ClientLevel, coord: BlockPos): Boolean {
        val box = AABB(coord).inflate(6.0)
        for (e in level.getEntitiesOfClass(ArmorStand::class.java, box)) {
            if (e.customName != null && TikiTargetRules.isBlackHoleHologram(e.customName!!.string)) {
                return true
            }
        }
        return false
    }

    private fun fmt(v: Double): String = if (v.isNaN()) "NaN" else String.format(Locale.ROOT, "%.2f", v)

    companion object {
        private const val SPAWN_TIMEOUT_MS = 3_500L
        private const val MAX_COMBAT_MS = 22_000L
        const val SPAWN_DAMAGE_GRACE_MS = 500L
        const val ZERO_DAMAGE_MIN_SWINGS = 6
        const val ZERO_DAMAGE_MIN_ELAPSED_MS = 1_200L
        const val ENTITY_TELEPORT_THRESHOLD = 12.0
        const val MIN_TIKI_MAX_HP = 1_000.0
        const val MAX_TIKI_MAX_HP = 500_000.0

        /** Pure WP-7B guard: flags an invincible mob after repeated direct swings with zero HP drop. */
        @JvmStatic
        @JvmOverloads
        fun isZeroDamageAnomaly(
            swingsWithoutDamage: Int,
            elapsedSinceFirstSwingMs: Long,
            minSwings: Int = ZERO_DAMAGE_MIN_SWINGS,
            minElapsedMs: Long = ZERO_DAMAGE_MIN_ELAPSED_MS,
        ): Boolean = swingsWithoutDamage >= minSwings && elapsedSinceFirstSwingMs >= minElapsedMs

        /** Pure WP-7B guard: flags a target mob jumping > 12 blocks in a single tick. */
        @JvmStatic
        @JvmOverloads
        fun isEntityTeleportAnomaly(
            stepDistBlocks: Double,
            thresholdBlocks: Double = ENTITY_TELEPORT_THRESHOLD,
        ): Boolean = stepDistBlocks > thresholdBlocks

        /** Pure WP-7B guard: flags abnormal Tiki max HP outside [1,000 .. 500,000]. */
        @JvmStatic
        @JvmOverloads
        fun isAbnormalTikiMaxHp(
            maxHp: Double,
            minMaxHp: Double = MIN_TIKI_MAX_HP,
            maxMaxHp: Double = MAX_TIKI_MAX_HP,
        ): Boolean = !maxHp.isNaN() && (maxHp < minMaxHp || maxHp > maxMaxHp)

        /**
         * Candidate `(yawDeltaDeg, pitchDeltaDeg)` offsets for deploying the Pocket Black Hole.
         * On a green-skull wake (`avoidCenterOnWake = true`), skips `(0, 0)` and starts ~10–14° off center so the
         * throw clears the totem/spawning mob hitbox on tick 0 instead of stalling in `bhBlockedTicks`.
         */
        const val COMBAT_STEADY_DEG = 4.5

        /** Picks one calm upper-chest offset `[heightFraction, sideX, sideZ]` held throughout the short 2-tap fight. */
        @JvmStatic
        fun pickCalmCombatSpot(rh: Double, rx: Double, rz: Double): DoubleArray = doubleArrayOf(
            0.56 + rh.coerceIn(0.0, 1.0) * 0.12,
            (rx.coerceIn(0.0, 1.0) - 0.5) * 0.16,
            (rz.coerceIn(0.0, 1.0) - 0.5) * 0.16,
        )

        @JvmStatic
        fun wakeBlackHoleAngleOffsets(prefSign: Float, avoidCenterOnWake: Boolean, widerOffset: Boolean): Array<FloatArray> = when {
            widerOffset -> arrayOf(
                floatArrayOf(14f * prefSign, -8f),
                floatArrayOf(-14f * prefSign, -8f),
                floatArrayOf(22f * prefSign, -10f),
                floatArrayOf(-22f * prefSign, -10f),
                floatArrayOf(0f, -22f),
                floatArrayOf(34f * prefSign, 6f),
                floatArrayOf(-34f * prefSign, 6f),
            )
            avoidCenterOnWake -> arrayOf(
                floatArrayOf(11f * prefSign, 5f),
                floatArrayOf(-11f * prefSign, 5f),
                floatArrayOf(13f * prefSign, -6f),
                floatArrayOf(-13f * prefSign, -6f),
                floatArrayOf(16f * prefSign, 4f),
                floatArrayOf(-16f * prefSign, 4f),
                floatArrayOf(0f, -15f),
                floatArrayOf(20f * prefSign, -8f),
            )
            else -> arrayOf(
                floatArrayOf(0f, 0f),
                floatArrayOf(4f * prefSign, -3f),
                floatArrayOf(-4f * prefSign, -3f),
                floatArrayOf(0f, -6f),
                floatArrayOf(7f * prefSign, -5f),
                floatArrayOf(-7f * prefSign, -5f),
                floatArrayOf(10f * prefSign, 4f),
                floatArrayOf(-10f * prefSign, 4f),
                floatArrayOf(0f, -14f),
                floatArrayOf(16f * prefSign, -8f),
            )
        }
    }
}
