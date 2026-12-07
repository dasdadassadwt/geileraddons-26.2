package geiler.addons.client.dungeon.secretroutes

import geiler.addons.client.dungeon.DungeonContextTracker
import geiler.addons.client.hud.TitleAlertStack
import geiler.addons.client.module.impl.ModuleSounds
import geiler.addons.client.tree.ChatText
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.AbstractSkullBlock
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import kotlin.math.abs

/**
 * Pure item-secret proximity timer: advances an ITEM secret after the player stays within
 * 2 blocks of the target for [delayNanos] (default 1.5s), matching Secret Routes Mod.
 */
class ItemSecretProximityTracker(private val delayNanos: Long = DEFAULT_DELAY_NANOS) {
    private var pendingKey: String? = null
    private var pendingTarget: BlockPos? = null
    private var deadlineNanos = 0L
    private var pending = false

    fun update(
        routeKey: String?,
        stepIndex: Int,
        isItemSecret: Boolean,
        target: BlockPos?,
        playerPos: BlockPos?,
        nowNanos: Long,
    ): Boolean {
        if (routeKey == null || !isItemSecret || target == null || playerPos == null) {
            reset()
            return false
        }
        val key = "$routeKey#$stepIndex"
        if (pending && (pendingKey != key || pendingTarget != target)) reset()
        if (pending) {
            if (nowNanos >= deadlineNanos) {
                reset()
                return true
            }
            return false
        }
        if (inRange(playerPos, target)) {
            pendingKey = key
            pendingTarget = target
            deadlineNanos = nowNanos + delayNanos
            pending = true
        }
        return false
    }

    fun isPending(): Boolean = pending

    fun reset() {
        pendingKey = null
        pendingTarget = null
        deadlineNanos = 0L
        pending = false
    }

    companion object {
        const val DEFAULT_DELAY_NANOS = 1_500_000_000L
        private const val RADIUS = 2

        @JvmStatic
        fun inRange(playerPos: BlockPos, target: BlockPos): Boolean =
            abs(playerPos.x - target.x) <= RADIUS &&
                abs(playerPos.y - target.y) <= RADIUS &&
                abs(playerPos.z - target.z) <= RADIUS
    }
}

/**
 * Tracks the last clicked chest separately from generic block interactions so right-clicking a wall,
 * lever, or AOTV target before Hypixel's "That chest is locked!" reply arrives cannot drop the locked
 * chest position or block the one-shot optimistic-step rewind.
 */
class LockedChestRewindTracker(private val windowMillis: Long = DEFAULT_WINDOW_MILLIS) {
    data class Outcome(val chestPos: BlockPos?, val rewindToStep: Int)

    private var lastChestPos: BlockPos? = null
    private var lastChestMillis = 0L
    private var pendingRewindPos: BlockPos? = null
    private var pendingRewindFromStep = -1
    private var pendingRewindMillis = 0L

    /** Records a chest click; pass [advancedFromStep] >= 0 when this click optimistically advanced the route. */
    fun recordChestClick(pos: BlockPos, nowMillis: Long, advancedFromStep: Int) {
        val immutable = pos.immutable()
        lastChestPos = immutable
        lastChestMillis = nowMillis
        if (advancedFromStep >= 0) {
            pendingRewindPos = immutable
            pendingRewindFromStep = advancedFromStep
            pendingRewindMillis = nowMillis
        }
    }

    /** Resolves an incoming "That chest is locked!" chat line at [nowMillis] against [currentStepIndex]. */
    fun onLockedChestMessage(currentStepIndex: Int, nowMillis: Long): Outcome {
        val chest = lastChestPos ?: return Outcome(null, -1)
        if (nowMillis - lastChestMillis > windowMillis) {
            clearPendingRewind()
            return Outcome(null, -1)
        }
        val rewindTo = if (
            pendingRewindPos == chest &&
            pendingRewindFromStep >= 0 &&
            currentStepIndex == pendingRewindFromStep + 1 &&
            nowMillis - pendingRewindMillis <= windowMillis
        ) {
            val target = pendingRewindFromStep
            clearPendingRewind()
            target
        } else {
            -1
        }
        return Outcome(chest, rewindTo)
    }

    fun clearPendingRewind() {
        pendingRewindPos = null
        pendingRewindFromStep = -1
        pendingRewindMillis = 0L
    }

    fun reset() {
        lastChestPos = null
        lastChestMillis = 0L
        clearPendingRewind()
    }

    companion object {
        const val DEFAULT_WINDOW_MILLIS = 2_500L
    }
}

/**
 * Runtime state and step-progression controller for the active dungeon room's secret route.
 * All methods run on the client thread.
 */
class SecretRouteSession(
    private val onEvent: (String) -> Unit,
    private val sendChat: (String) -> Unit,
) {
    data class Config(
        val routePack: SecretRouteCatalog.RoutePack,
        val customRouteFile: String,
        val pdRoutesEnabled: Boolean,
        val pdRouteMode: SecretRouteCatalog.BossRouteMode,
        val pdHideAfterPhase2: Boolean,
        val renderComplete: Boolean,
        val wholeRoute: Boolean,
        val allSecrets: Boolean,
        val trackPersonalBests: Boolean,
        val showSecretSplits: Boolean,
        val sendChatMessages: Boolean,
        val autoSkipEtherwarps: Boolean,
        val etherwarpReach: Float,
        val playerToEtherwarp: Boolean,
        val etherwarpAimSound: Boolean,
        val etherwarpAimSoundId: String,
        val etherwarpAimSoundVolume: Float,
        val etherwarpAimSoundPitch: Float,
        val etherwarpAimRearmMs: Int,
    )

    val roomResolver = SecretRouteRoomResolver()
    private val itemProximity = ItemSecretProximityTracker()
    private val lockedChestTracker = LockedChestRewindTracker()
    private var lastEnteredRoomName: String? = null

    var variants: List<SecretRouteCatalog.RouteVariant> = emptyList()
        private set
    var selectedVariantIndex: Int = -1
        private set
    var currentStepIndex: Int = 0
        private set
    var allSecretsFound: Boolean = false
        private set
    var lastActionbarSecrets: String = ""
        private set
    var lockedLeverWorldPos: BlockPos? = null
        private set
    var lockedLeverRelativePos: SecretRouteCatalog.Vec3i? = null
        private set
    var lockedLeverLabel: String? = null
        private set

    val collectedAllSecrets = HashSet<SecretRouteCatalog.Vec3i>()
    val brokenBlocks = HashSet<BlockPos>()

    private var activePack: SecretRouteCatalog.RoutePack? = null
    private var activeCustomFile: String? = null
    private var activeBossMode: SecretRouteCatalog.BossRouteMode? = null
    private var attempt: SecretRouteAttempt? = null

    // Interaction debounce and locked-chest rewind memory
    private var lastInteractMillis = 0L
    private var lastInteractPos: BlockPos? = null

    // Etherwarp target tracking & aim assist
    private var activeEtherwarpStep = -1
    private var targetEtherwarpIndex = 0
    var currentEtherwarpTarget: BlockPos? = null
        private set
    private var aimCachedTarget: BlockPos? = null
    private var aimCachedBox: AABB? = null
    private var aimAcquired = false
    private var aimOffTargetSinceNanos = -1L

    // Inventory delta fallback for item secrets (checked every 5 ticks)
    private var invTickCounter = 0
    private val previousInventory = HashMap<String, Int>()
    private var inventorySeeded = false

    fun activeRoom(): SecretRouteRoomResolver.ResolvedRoom? = roomResolver.currentRoom()

    fun isPlayerInCurrentRoom(): Boolean = roomResolver.isPlayerInCurrentRoom()

    fun activeVariant(): SecretRouteCatalog.RouteVariant? =
        variants.getOrNull(selectedVariantIndex)

    fun currentSteps(): List<SecretRouteCatalog.SecretStep> = activeVariant()?.steps ?: emptyList()

    fun currentStep(): SecretRouteCatalog.SecretStep? = currentSteps().getOrNull(currentStepIndex)

    fun currentSecretWorldPos(): BlockPos? {
        val room = activeRoom() ?: return null
        val loc = currentStep()?.secretLocation ?: return null
        return room.toWorld(loc)
    }

    fun variantStatus(): String {
        val variant = activeVariant() ?: return "No route"
        return "${variant.jsonKey} (${selectedVariantIndex + 1}/${variants.size})"
    }

    fun attemptElapsedMillis(): Long = attempt?.elapsedMillis() ?: -1L

    fun shouldRender(config: Config): Boolean {
        if (!DungeonContextTracker.inDungeon()) return false
        val room = activeRoom() ?: return false
        if (SecretRouteRoomResolver.hiddenInBoss(bossPhase(), room.isBossPredev)) return false
        if (room.isBossPredev && !roomResolver.shouldShowPredev(config.pdRoutesEnabled, config.pdHideAfterPhase2)) {
            return false
        }
        if (!SecretRoutePreferencesStore.isRoomEnabled(room.srmName)) return false
        if (!room.isBossPredev && allSecretsFound && !config.renderComplete) return false
        return true
    }

    private var hiddenForBoss = false

    /** Boss dialogue seen: the run left the clear rooms (same cue Secret Clicked and the boss timers use). */
    private fun bossPhase(): Boolean = DungeonContextTracker.inDungeon() && !DungeonContextTracker.isMobEspPhase()

    fun reset() {
        roomResolver.reset()
        clearRouteState()
        previousInventory.clear()
        inventorySeeded = false
        invTickCounter = 0
        allSecretsFound = false
        lastActionbarSecrets = ""
        lastInteractPos = null
        lastInteractMillis = 0L
        lastEnteredRoomName = null
    }

    private fun clearRouteState() {
        attempt?.invalidate()
        attempt = null
        variants = emptyList()
        selectedVariantIndex = -1
        currentStepIndex = 0
        activePack = null
        activeCustomFile = null
        activeBossMode = null
        collectedAllSecrets.clear()
        brokenBlocks.clear()
        clearLockedLever()
        lockedChestTracker.reset()
        clearEtherwarpTracking()
        itemProximity.reset()
    }

    private fun clearLockedLever() {
        lockedLeverWorldPos = null
        lockedLeverRelativePos = null
        lockedLeverLabel = null
    }

    private var etherWorldStep: Any? = null
    private var etherWorldRoom: Any? = null
    private var etherWorld: List<BlockPos> = emptyList()

    private fun clearEtherwarpTracking() {
        activeEtherwarpStep = -1
        targetEtherwarpIndex = 0
        currentEtherwarpTarget = null
        resetEtherwarpAim()
    }

    private fun resetEtherwarpAim() {
        aimCachedTarget = null
        aimCachedBox = null
        aimAcquired = false
        aimOffTargetSinceNanos = -1L
    }

    fun tick(client: Minecraft, config: Config, nowNanos: Long = System.nanoTime()) {
        val update = roomResolver.tick(client, config.pdRoutesEnabled, config.pdHideAfterPhase2, nowNanos)
        val room = update.activeRoom
        val player = client.player

        if (update.leftCurrentRoom && !update.enteredNewRoom) {
            attempt?.invalidate()
            if (room == null) {
                clearRouteState()
                return
            }
        }
        if (room == null || player == null || client.level == null) {
            if (variants.isNotEmpty()) clearRouteState()
            return
        }

        if (update.enteredNewRoom) {
            onEnterRoom(room, player, config, nowNanos)
        } else {
            reloadIfSettingsChanged(room, player, config)
        }

        if (!config.trackPersonalBests) attempt?.invalidate()

        // In a boss room only the boss (predev) routes stay; the last clear room's route, tracers and aim sound go.
        val bossHidden = SecretRouteRoomResolver.hiddenInBoss(bossPhase(), room.isBossPredev)
        if (bossHidden != hiddenForBoss) {
            hiddenForBoss = bossHidden
            onEvent("BOSS_HIDE hidden=$bossHidden room=${room.srmName}")
        }
        if (!update.playerInRoom || bossHidden) {
            resetEtherwarpAim()
            itemProximity.reset()
            return
        }

        // Bat proximity check (within 3 blocks)
        val step = currentStep()
        if (step?.secretType == SecretRouteCatalog.SecretType.BAT && step.secretLocation != null) {
            val batPos = room.toWorld(step.secretLocation)
            val pPos = player.blockPosition()
            if (abs(pPos.x - batPos.x) <= 3 && abs(pPos.y - batPos.y) <= 3 && abs(pPos.z - batPos.z) <= 3) {
                advanceSecret(config, "bat_proximity")
            }
        }

        // Item proximity fallback (within 2 blocks for 1.5s)
        val refreshedStep = currentStep()
        val itemTarget = if (refreshedStep?.secretType == SecretRouteCatalog.SecretType.ITEM && refreshedStep.secretLocation != null) {
            room.toWorld(refreshedStep.secretLocation)
        } else null
        if (itemProximity.update(activeVariant()?.jsonKey, currentStepIndex, itemTarget != null, itemTarget, player.blockPosition(), nowNanos)) {
            advanceSecret(config, "item_proximity")
        }

        // Inventory delta fallback every 5 ticks
        if (++invTickCounter % 5 == 0) {
            pollInventorySecretPickups(player, config)
        }

        // Etherwarp target tracking + aim assist sound
        if (!allSecretsFound || config.renderComplete || room.isBossPredev) {
            val target = updateEtherwarpTarget(room, player, config)
            updateEtherwarpAimAssist(client, player, target, config, nowNanos)
        } else {
            resetEtherwarpAim()
        }
    }

    private fun onEnterRoom(
        room: SecretRouteRoomResolver.ResolvedRoom,
        player: LocalPlayer,
        config: Config,
        nowNanos: Long,
    ) {
        val prevRoom = lastEnteredRoomName
        lastEnteredRoomName = room.srmName
        clearRouteState()
        allSecretsFound = false
        if (!room.isBossPredev && config.trackPersonalBests) {
            attempt = SecretRouteAttempt()
        }
        loadRouteForRoom(room, player.blockPosition(), config, notifyMissing = room.isBossPredev)
        onEvent("ROOM_ENTER prev=${prevRoom ?: "none"} odin=${room.odinName} srm=${room.srmName} rot=${room.orientation?.rotation ?: -1} variants=${variants.size}")
    }

    private fun reloadIfSettingsChanged(
        room: SecretRouteRoomResolver.ResolvedRoom,
        player: LocalPlayer,
        config: Config,
    ) {
        val effectivePack = effectivePackFor(room.srmName, config)
        val customChanged = effectivePack == SecretRouteCatalog.RoutePack.CUSTOM && activeCustomFile != config.customRouteFile
        val bossModeChanged = room.isBossPredev && activeBossMode != config.pdRouteMode
        if (effectivePack != activePack || customChanged || bossModeChanged) {
            val keepAttempt = attempt
            clearRouteState()
            attempt = keepAttempt
            loadRouteForRoom(room, player.blockPosition(), config, notifyMissing = true)
        }
    }

    fun reloadCurrentRoom(client: Minecraft, config: Config, notifyMissing: Boolean = true): Boolean {
        val room = activeRoom() ?: return false
        val player = client.player ?: return false
        SecretRouteCatalog.invalidateCustom(config.customRouteFile)
        val keepAttempt = attempt
        clearRouteState()
        attempt = keepAttempt
        loadRouteForRoom(room, player.blockPosition(), config, notifyMissing)
        return variants.isNotEmpty()
    }

    fun effectivePackFor(srmRoomName: String, config: Config): SecretRouteCatalog.RoutePack =
        SecretRoutePreferencesStore.packOverride(srmRoomName).resolve(config.routePack)

    private fun loadRouteForRoom(
        room: SecretRouteRoomResolver.ResolvedRoom,
        playerWorldPos: BlockPos,
        config: Config,
        notifyMissing: Boolean,
    ) {
        val pack = effectivePackFor(room.srmName, config)
        activePack = pack
        activeCustomFile = if (pack == SecretRouteCatalog.RoutePack.CUSTOM) config.customRouteFile else null
        activeBossMode = config.pdRouteMode

        val loaded = SecretRouteCatalog.variantsFor(pack, config.customRouteFile, room.srmName, config.pdRouteMode)
        variants = loaded
        if (loaded.isEmpty()) {
            selectedVariantIndex = -1
            currentStepIndex = 0
            if (notifyMissing && config.sendChatMessages) {
                val label = if (room.isBossPredev) "${config.pdRouteMode.label} predev" else room.srmName
                sendChat("§e[Secret Routes] No route for $label in ${pack.label}.")
            }
            return
        }
        val relPlayer = room.toRelative(playerWorldPos)
        val selection = SecretRouteCatalog.selectClosest(loaded, relPlayer)
        selectVariant(selection?.index ?: 0)
    }

    private fun selectVariant(index: Int): Boolean {
        if (index !in variants.indices) return false
        selectedVariantIndex = index
        currentStepIndex = 0
        lockedChestTracker.clearPendingRewind()
        clearEtherwarpTracking()
        itemProximity.reset()
        attempt?.bindRoute(variants[index].steps)
        return true
    }

    fun cycleVariant(direction: Int): Boolean {
        if (variants.size <= 1) return false
        val next = SecretRouteCatalog.cycleIndex(selectedVariantIndex, variants.size, direction)
        val changed = selectVariant(next)
        if (changed) onEvent("VARIANT_CYCLE selected=${variantStatus()}")
        return changed
    }

    fun nextSecretManual(): Boolean {
        attempt?.invalidate()
        val steps = currentSteps()
        if (steps.isEmpty() || currentStepIndex >= steps.size - 1) return false
        currentStepIndex++
        lockedChestTracker.clearPendingRewind()
        clearEtherwarpTracking()
        itemProximity.reset()
        onEvent("STEP_MANUAL_NEXT step=${currentStepIndex + 1}/${steps.size}")
        return true
    }

    fun previousSecretManual(): Boolean {
        attempt?.invalidate()
        if (currentStepIndex <= 0) return false
        currentStepIndex--
        lockedChestTracker.clearPendingRewind()
        clearEtherwarpTracking()
        itemProximity.reset()
        onEvent("STEP_MANUAL_PREV step=${currentStepIndex + 1}/${currentSteps().size}")
        return true
    }

    private fun rewindLockedStep(targetStep: Int) {
        if (targetStep < 0 || targetStep >= currentStepIndex) return
        currentStepIndex = targetStep
        attempt?.uncompleteStep(targetStep)
        clearEtherwarpTracking()
        itemProximity.reset()
        onEvent("STEP_REWIND reason=locked_chest step=${currentStepIndex + 1}/${currentSteps().size}")
    }

    private fun advanceSecret(config: Config, reason: String) {
        val stepIndex = currentStepIndex
        val room = activeRoom()
        if (room != null && !room.isBossPredev && config.trackPersonalBests) {
            val completedMs = attempt?.completeStep(stepIndex)
            if (completedMs != null) {
                val isNewPb = SecretRoutePersonalBestStore.record(room.srmName, completedMs)
                if (isNewPb && config.sendChatMessages) {
                    sendChat("§a[Secret Routes] New PB for ${room.srmName}: §f${SecretRoutePersonalBestStore.formatDuration(completedMs)}")
                }
                if (config.showSecretSplits && config.sendChatMessages) {
                    val splits = attempt?.splitsMillis().orEmpty()
                    if (splits.isNotEmpty()) {
                        val sb = StringBuilder("§b[Secret Routes] Splits (${room.srmName}): ")
                        var prev = 0L
                        splits.forEachIndexed { idx, cumulative ->
                            if (idx > 0) sb.append(", ")
                            sb.append("§7#${idx + 1} §a").append(SecretRoutePersonalBestStore.formatDuration(cumulative - prev))
                            prev = cumulative
                        }
                        sendChat(sb.toString())
                    }
                }
                onEvent("PB_COMPLETE room=${room.srmName} ms=$completedMs newPb=$isNewPb")
            }
        }
        currentStepIndex++
        lockedChestTracker.clearPendingRewind()
        clearEtherwarpTracking()
        itemProximity.reset()
        onEvent("STEP_ADVANCE reason=$reason nextStep=${currentStepIndex + 1}/${currentSteps().size}")
    }

    fun onChatMessage(plainTrimmed: String, overlay: Boolean, config: Config) {
        if (overlay) {
            val match = ACTIONBAR_SECRETS.find(plainTrimmed)
            if (match != null) {
                val found = match.groupValues[1].toIntOrNull() ?: return
                val total = match.groupValues[2].toIntOrNull() ?: return
                lastActionbarSecrets = "$found/$total"
                allSecretsFound = total > 0 && found >= total
            }
            return
        }

        roomResolver.onChatMessage(plainTrimmed)

        if (plainTrimmed.equals("That chest is locked!", ignoreCase = true) && activeRoom() != null) {
            handleLockedChest(config)
        }
    }

    private fun handleLockedChest(config: Config) {
        val room = activeRoom() ?: return
        val now = System.currentTimeMillis()
        val outcome = lockedChestTracker.onLockedChestMessage(currentStepIndex, now)
        val lastPos = outcome.chestPos
        if (lastPos == null) {
            onEvent("LOCKED_CHEST_IGNORED reason=no_recent_chest room=${room.srmName} step=${currentStepIndex + 1}/${currentSteps().size}")
            return
        }
        val relPos = room.toRelative(lastPos)
        collectedAllSecrets.remove(relPos)

        // Step back once if we just optimistically advanced past this locked chest secret.
        val rewound = outcome.rewindToStep >= 0
        if (rewound) {
            rewindLockedStep(outcome.rewindToStep)
        }

        val lever = SecretRouteCatalog.findLockedChestLever(room.srmName, relPos)
        if (lever != null) {
            lockedLeverRelativePos = lever.pos
            lockedLeverWorldPos = room.toWorld(lever.pos)
            lockedLeverLabel = "Locked chest lever"
            TitleAlertStack.submit("secret_routes_lever", "Locked Chest Lever!", 100, 0xFFFFAA00.toInt())
            onEvent("LOCKED_CHEST_LEVER room=${room.srmName} lever=${lever.secretName} rewound=$rewound")
        } else {
            onEvent("LOCKED_CHEST_LEVER room=${room.srmName} lever=none rewound=$rewound")
            if (config.sendChatMessages) {
                sendChat("§c[Secret Routes] Locked chest lever not found for this chest.")
            }
        }
    }

    fun onBlockInteract(pos: BlockPos, state: BlockState, config: Config) {
        if (!DungeonContextTracker.inDungeon()) return
        val block = state.block
        val isChest = block == Blocks.CHEST || block == Blocks.TRAPPED_CHEST
        val isLever = block == Blocks.LEVER
        val isSkull = block is AbstractSkullBlock

        if (!isPlayerInCurrentRoom()) {
            if (isChest || isSkull) {
                onEvent(
                    "INTERACT_MISS reason=not_in_room block=${BuiltInRegistries.BLOCK.getKey(block).path} " +
                        "room=${activeRoom()?.srmName ?: "none"} step=${currentStepIndex + 1}/${currentSteps().size}",
                )
            }
            return
        }
        val now = System.currentTimeMillis()
        if (lastInteractPos == pos && now - lastInteractMillis < INTERACT_DEBOUNCE_MS) return
        lastInteractPos = pos.immutable()
        lastInteractMillis = now

        val room = activeRoom() ?: return
        val step = currentStep()
        val expectedSecretWorldPos = if (step?.secretType == SecretRouteCatalog.SecretType.INTERACT && step.secretLocation != null) {
            room.toWorld(step.secretLocation)
        } else null
        val matchesCurrentSecret = expectedSecretWorldPos == pos

        if (!isChest && !isLever && !isSkull && !matchesCurrentSecret) return

        val relPos = room.toRelative(pos)

        if (lockedLeverRelativePos != null && lockedLeverRelativePos == relPos) {
            clearLockedLever()
            TitleAlertStack.clearSource("secret_routes_lever")
            onEvent("LOCKED_LEVER_FLIPPED pos=${pos.toShortString()}")
        }

        if (config.allSecrets) {
            for (entry in SecretRouteCatalog.secretLocationsFor(room.srmName)) {
                if (entry.pos == relPos) collectedAllSecrets.add(entry.pos)
            }
        }

        if (matchesCurrentSecret) {
            val advancedFrom = currentStepIndex
            advanceSecret(config, "interact")
            if (isChest) {
                lockedChestTracker.recordChestClick(pos, now, advancedFrom)
            } else {
                lockedChestTracker.clearPendingRewind()
            }
        } else {
            if (isChest) {
                lockedChestTracker.recordChestClick(pos, now, -1)
            }
            if (isChest || isSkull) {
                val reason = when {
                    step == null -> "no_step"
                    step.secretType != SecretRouteCatalog.SecretType.INTERACT -> "wrong_type"
                    expectedSecretWorldPos == null -> "no_location"
                    else -> "pos_mismatch"
                }
                val delta = if (expectedSecretWorldPos != null) {
                    " delta=${pos.x - expectedSecretWorldPos.x},${pos.y - expectedSecretWorldPos.y},${pos.z - expectedSecretWorldPos.z}"
                } else ""
                onEvent(
                    "INTERACT_MISS reason=$reason block=${BuiltInRegistries.BLOCK.getKey(block).path} " +
                        "stepType=${step?.secretType?.jsonName ?: "none"} step=${currentStepIndex + 1}/${currentSteps().size}$delta",
                )
            }
        }
    }

    fun onBlockBroken(pos: BlockPos) {
        if (DungeonContextTracker.inDungeon()) {
            brokenBlocks.add(pos.immutable())
        }
    }

    fun onTakeItemPacket(packet: ClientboundTakeItemEntityPacket, client: Minecraft, config: Config) {
        val level = client.level ?: return
        val player = client.player ?: return
        val entity = level.getEntity(packet.itemId) as? ItemEntity ?: return
        val collector = level.getEntity(packet.playerId) ?: return
        if (collector.uuid != player.uuid) return
        val name = ChatText.plain(entity.item.hoverName.string)
        if (isDungeonSecretItem(name)) onSecretItemPickedUp(player.blockPosition(), config, "packet")
    }

    fun onSoundPacket(soundId: String, x: Double, y: Double, z: Double, config: Config) {
        if (!DungeonContextTracker.inDungeon() || !isPlayerInCurrentRoom()) return
        if (soundId != "minecraft:entity.bat.death" && soundId != "entity.bat.death" &&
            soundId != "minecraft:entity.bat.hurt" && soundId != "entity.bat.hurt"
        ) return
        val room = activeRoom() ?: return
        val step = currentStep()
        if (step?.secretType == SecretRouteCatalog.SecretType.BAT && step.secretLocation != null) {
            val batPos = room.toWorld(step.secretLocation)
            val dx = x - (batPos.x + 0.5)
            val dy = y - (batPos.y + 0.5)
            val dz = z - (batPos.z + 0.5)
            if (dx * dx + dy * dy + dz * dz <= 64.0) {
                advanceSecret(config, "bat_sound")
            }
        }
    }

    private fun pollInventorySecretPickups(player: LocalPlayer, config: Config) {
        val current = HashMap<String, Int>()
        val inv = player.inventory
        for (i in 0 until inv.containerSize) {
            val stack = inv.getItem(i)
            if (stack.isEmpty) continue
            val name = ChatText.plain(stack.hoverName.string)
            if (isDungeonSecretItem(name)) {
                current[name] = (current[name] ?: 0) + stack.count
            }
        }
        // The first read only seeds the baseline, so items already held are not counted as pickups.
        var picked = false
        if (inventorySeeded) {
            for ((name, count) in current) {
                if (count > (previousInventory[name] ?: 0)) picked = true
            }
        }
        inventorySeeded = true
        previousInventory.clear()
        previousInventory.putAll(current)
        if (picked) onSecretItemPickedUp(player.blockPosition(), config, "inventory")
    }

    private fun onSecretItemPickedUp(playerPos: BlockPos, config: Config, source: String) {
        if (!isPlayerInCurrentRoom()) return
        val room = activeRoom() ?: return
        if (config.allSecrets) {
            for (entry in SecretRouteCatalog.secretLocationsFor(room.srmName)) {
                if (!entry.category.equals("item", ignoreCase = true)) continue
                val world = room.toWorld(entry.pos)
                if (abs(playerPos.x - world.x) <= 10 && abs(playerPos.y - world.y) <= 10 && abs(playerPos.z - world.z) <= 10) {
                    collectedAllSecrets.add(entry.pos)
                }
            }
        }
        val step = currentStep()
        if (step?.secretType == SecretRouteCatalog.SecretType.ITEM && step.secretLocation != null) {
            val target = room.toWorld(step.secretLocation)
            if (abs(playerPos.x - target.x) <= 10 && abs(playerPos.y - target.y) <= 10 && abs(playerPos.z - target.z) <= 10) {
                advanceSecret(config, "item_$source")
            }
        }
    }

    private fun updateEtherwarpTarget(
        room: SecretRouteRoomResolver.ResolvedRoom,
        player: LocalPlayer,
        config: Config,
    ): BlockPos? {
        val needsTarget = config.etherwarpAimSound || (config.playerToEtherwarp && !config.wholeRoute)
        val step = currentStep()
        if (!needsTarget || step == null || step.etherwarps.isEmpty()) {
            clearEtherwarpTracking()
            return null
        }
        if (activeEtherwarpStep != currentStepIndex) {
            activeEtherwarpStep = currentStepIndex
            targetEtherwarpIndex = 0
        }
        // The world positions only change with the step or the room, so they are mapped once, not every tick (L-103).
        if (etherWorldStep !== step || etherWorldRoom !== room) {
            etherWorldStep = step
            etherWorldRoom = room
            etherWorld = step.etherwarps.map { room.toWorld(it) }
        }
        targetEtherwarpIndex = advanceEtherwarpIndex(
            etherWorld,
            brokenBlocks,
            targetEtherwarpIndex,
            player.x,
            player.y,
            player.z,
            config.etherwarpReach.toDouble(),
            config.autoSkipEtherwarps,
        )
        if (targetEtherwarpIndex >= step.etherwarps.size) {
            currentEtherwarpTarget = null
            return null
        }
        val target = room.toWorld(step.etherwarps[targetEtherwarpIndex])
        currentEtherwarpTarget = if (brokenBlocks.contains(target)) null else target
        return currentEtherwarpTarget
    }

    private fun updateEtherwarpAimAssist(
        client: Minecraft,
        player: LocalPlayer,
        target: BlockPos?,
        config: Config,
        nowNanos: Long,
    ) {
        val level = client.level
        if (!config.etherwarpAimSound || target == null || level == null) {
            resetEtherwarpAim()
            return
        }
        if (target != aimCachedTarget) {
            aimCachedTarget = target
            aimCachedBox = AABB(target)
            aimAcquired = false
            aimOffTargetSinceNanos = -1L
        }
        val box = aimCachedBox ?: return
        val looking = player.isCrouching && isLookingAtBlock(client, player, target, box)
        if (looking) {
            aimOffTargetSinceNanos = -1L
            if (!aimAcquired) {
                playSound(config.etherwarpAimSoundId, config.etherwarpAimSoundVolume, config.etherwarpAimSoundPitch)
                aimAcquired = true
            }
            return
        }
        if (aimAcquired) {
            if (aimOffTargetSinceNanos < 0L) {
                aimOffTargetSinceNanos = nowNanos
            } else if (nowNanos - aimOffTargetSinceNanos >= config.etherwarpAimRearmMs.toLong() * 1_000_000L) {
                aimAcquired = false
                aimOffTargetSinceNanos = -1L
            }
        }
    }

    private fun isLookingAtBlock(client: Minecraft, player: LocalPlayer, target: BlockPos, box: AABB): Boolean {
        val level = client.level ?: return false
        val partialTick = client.deltaTracker.getGameTimeDeltaPartialTick(false)
        val eye = player.getEyePosition(partialTick)
        val length = eye.distanceTo(box.center) + 2.0
        val rayEnd = eye.add(player.getViewVector(partialTick).scale(length))
        if (box.clip(eye, rayEnd).isEmpty) return false
        val hit = level.clip(ClipContext(eye, rayEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
        return hit.type == HitResult.Type.BLOCK && hit.blockPos == target
    }

    companion object {
        private const val INTERACT_DEBOUNCE_MS = 110L
        private val ACTIONBAR_SECRETS = Regex("(\\d+)/(\\d+)\\s+Secrets", RegexOption.IGNORE_CASE)
        private val SECRET_ITEM_NAMES = listOf(
            "Decoy",
            "Defuse Kit",
            "Dungeon Chest Key",
            "Healing VIII",
            "Inflatable Jerry",
            "Spirit Leap",
            "Training Weights",
            "Treasure Talisman",
        )

        @JvmStatic
        fun isDungeonSecretItem(itemName: String?): Boolean {
            if (itemName.isNullOrBlank()) return false
            // "Trap" is a whole item name; matching it as a substring would catch any item that merely contains it.
            return itemName.trim().equals("Trap", ignoreCase = true) ||
                SECRET_ITEM_NAMES.any { itemName.contains(it, ignoreCase = true) }
        }

        /** Pure etherwarp auto-skip & reach step logic, exposed for offline checks. */
        @JvmStatic
        fun advanceEtherwarpIndex(
            worldEtherwarps: List<BlockPos>,
            broken: Set<BlockPos>,
            currentIndex: Int,
            playerX: Double,
            playerY: Double,
            playerZ: Double,
            reach: Double,
            autoSkip: Boolean,
        ): Int {
            val reachSq = reach * reach
            fun near(pos: BlockPos): Boolean {
                val dx = playerX - (pos.x + 0.5)
                val dy = playerY - (pos.y + 1.0)
                val dz = playerZ - (pos.z + 0.5)
                return dx * dx + dy * dy + dz * dz <= reachSq
            }
            var idx = currentIndex.coerceAtLeast(0)
            if (autoSkip) {
                var furthest = -1
                for (i in (idx + 1) until worldEtherwarps.size) {
                    val pos = worldEtherwarps[i]
                    if (!broken.contains(pos) && near(pos)) furthest = i
                }
                if (furthest >= 0) return furthest + 1
            }
            if (idx < worldEtherwarps.size) {
                val pos = worldEtherwarps[idx]
                if (!broken.contains(pos) && near(pos)) idx++
            }
            return idx
        }

        @JvmStatic
        fun playSound(soundId: String, volume: Float, pitch: Float) {
            ModuleSounds.play(soundId, volume, pitch)
        }
    }
}
