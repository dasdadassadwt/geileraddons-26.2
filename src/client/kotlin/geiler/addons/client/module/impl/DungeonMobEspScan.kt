package geiler.addons.client.module.impl

import com.mojang.authlib.GameProfile
import com.mojang.blaze3d.vertex.PoseStack
import geiler.addons.GeilerAddons
import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.dungeon.DungeonContextTracker
import geiler.addons.client.dungeon.DungeonRoomTracker
import geiler.addons.client.farming.PestAnimation
import geiler.addons.client.module.Category
import geiler.addons.client.party.PartyListBackend
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.TracerGeometry
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.utility.JavaStringSemantics
import java.util.HashSet
import java.util.IdentityHashMap
import java.util.UUID
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import org.joml.Vector3fc

/** Builds a transient local and currently verified party identity view for appearance matching. */
internal fun DungeonMobEspModule.currentMinibossIdentitySnapshot(client: Minecraft?): MinibossProfileMatchPolicy.IdentitySnapshot {
    val player = client?.player
    val localId = player?.getUUID()
    val localName = player?.getGameProfile()?.name()
    val partyIds = HashSet<UUID>()
    val partyNames = HashSet<String>()
    val party = PartyListBackend.snapshot()
    if (party.inParty() && PartyListBackend.hasFreshSnapshot()) {
        for (member in party.members()) {
            val memberUuid = member.uuid()
            if (memberUuid != null) partyIds.add(memberUuid)
            val memberName = member.name()
            if (memberName != null && !JavaStringSemantics.isBlank(memberName)) {
                partyNames.add(memberName)
            }
        }
    }
    return MinibossProfileMatchPolicy.IdentitySnapshot.of(localId, localName, partyIds, partyNames)
}

internal fun DungeonMobEspModule.appearanceCatalog(): MinibossAppearanceCatalog {
    if (appearanceCatalogLoaded) return appearanceCatalog
    appearanceCatalogLoaded = true
    val loaded = MinibossAppearanceCatalogStore.load()
    appearanceCatalog = loaded.catalog() ?: MinibossAppearanceCatalog.empty()
    if (!JavaStringSemantics.isBlank(loaded.status())) {
        GeilerAddons.LOGGER.warn("Miniboss appearance catalog was not fully loaded: {}", loaded.status())
    }
    return appearanceCatalog
}

internal fun DungeonMobEspModule.captureKnownAppearance(
    body: Player,
    label: String,
    gameTick: Long,
    identities: MinibossProfileMatchPolicy.IdentitySnapshot,
) {
    captureAutomaticAppearance(body, label, MinibossAppearanceCapture.Source.CONFIRMED_PROFILE, gameTick, identities)
}

internal fun DungeonMobEspModule.captureConfirmedNameplateAppearances(
    matches: List<DungeonMobEspSupport.MinibossNameplateMatch>?,
    identities: MinibossProfileMatchPolicy.IdentitySnapshot,
    gameTick: Long,
) {
    if (matches.isNullOrEmpty()) return
    val labelsByPlayer = IdentityHashMap<Player, MutableSet<String>>()
    for (match in matches) {
        val body = match?.body()
        if (body !is Player) continue
        labelsByPlayer.computeIfAbsent(body) { HashSet() }.add(match.label())
    }
    for ((body, labels) in labelsByPlayer) {
        val label = MinibossProfileMatchPolicy.uniqueRecognizedMinibossLabel(labels) ?: continue
        captureAutomaticAppearance(
            body, label, MinibossAppearanceCapture.Source.CONFIRMED_NAMEPLATE, gameTick, identities,
        )
    }
}

internal fun DungeonMobEspModule.captureAutomaticAppearance(
    body: Player?,
    label: String,
    source: MinibossAppearanceCapture.Source?,
    gameTick: Long,
    identities: MinibossProfileMatchPolicy.IdentitySnapshot,
) {
    // Avoid hashing profile textures on every tick while the opt-in writer backs off after I/O failure.
    if (!settings.appearanceCapture.value() || !GeilerAddonsLog.enabled() || body == null || source == null) return
    val profile = body.getGameProfile()
    val evidence = when (source) {
        MinibossAppearanceCapture.Source.CONFIRMED_PROFILE ->
            MinibossProfileMatchPolicy.AutomaticCaptureEvidence.EXACT_PROFILE_NAME
        MinibossAppearanceCapture.Source.CONFIRMED_NAMEPLATE ->
            MinibossProfileMatchPolicy.AutomaticCaptureEvidence.UNIQUE_RECOGNIZED_NAMEPLATE
        MinibossAppearanceCapture.Source.MANUAL_CONFIRMATION ->
            MinibossProfileMatchPolicy.AutomaticCaptureEvidence.MANUAL_CONFIRMATION
    }
    if (!MinibossProfileMatchPolicy.shouldCaptureAppearanceAutomatically(
            evidence, label, profile.id(), profile.name(), identities,
            appearanceCapture.wasAutomaticallyInspected(profile.id()),
        )
    ) return
    val identity = MinibossAppearanceCapture.appearanceIdentity(profile) ?: return
    val result = recordAppearance(source, label, profile, body.getId(), identity, gameTick, false)
    if (MinibossAppearanceCapture.shouldMarkAutomaticallyInspected(result)) {
        appearanceCapture.markAutomaticallyInspected(profile.id())
    }
}

internal fun DungeonMobEspModule.captureCrosshairAppearance() {
    val client = Minecraft.getInstance()
    GeilerAddonsLog.setModuleDiagnosticsEnabled(Category.F7, name(), isEnabled())
    if (!settings.appearanceCapture.value()) {
        showCaptureMessage("Enable Capture Miniboss Appearances first.")
        return
    }
    val level = client.level
    val player = client.player
    if (level == null || player == null || !DungeonMobEspCaptureReadiness.isReady(
            level != null, player != null, DungeonContextTracker.inDungeon(),
        )
    ) {
        showCaptureMessage("Manual miniboss capture only works inside a dungeon.")
        return
    }
    val hit = client.hitResult
    if (hit !is EntityHitResult || hit.getType() != HitResult.Type.ENTITY ||
        hit.getEntity() !is Player || hit.getEntity() === player ||
        hit.getEntity().isRemoved() || !hit.getEntity().isAlive()
    ) {
        showCaptureMessage("Aim at a loaded player-type miniboss and try again.")
        return
    }
    val target = hit.getEntity() as Player
    val profile = target.getGameProfile()
    val partyIds = HashSet<UUID>()
    val partyNames = HashSet<String>()
    val party = PartyListBackend.snapshot()
    if (party.inParty() && PartyListBackend.hasFreshSnapshot()) {
        for (member in party.members()) {
            val memberUuid = member.uuid()
            if (memberUuid != null) partyIds.add(memberUuid)
            val memberName = member.name()
            if (memberName != null) partyNames.add(memberName)
        }
    }
    val connection = client.getConnection()
    val listedOnline = connection == null || connection.getPlayerInfo(target.getUUID()) != null
    if (MinibossAppearanceCapture.isExcludedPlayerProfile(
            player.getUUID(), target.getUUID(), profile.name(), listedOnline, partyIds, partyNames,
        )
    ) {
        showCaptureMessage(
            "Capture blocked for yourself, party members, and players listed online. Aim at an unlisted NPC.",
        )
        return
    }
    val label = JavaStringSemantics.trim(settings.manualAppearanceLabel.value())
    if (JavaStringSemantics.isBlank(label)) {
        showCaptureMessage("Enter a manual capture label first.")
        return
    }
    val identity = MinibossAppearanceCapture.appearanceIdentity(profile)
    if (identity == null) {
        showCaptureMessage("No supported Minecraft skin texture signature is available for that target.")
        return
    }
    recordAppearance(
        MinibossAppearanceCapture.Source.MANUAL_CONFIRMATION, label, profile, target.getId(),
        identity, level.getGameTime(), true,
    )
}

internal fun DungeonMobEspModule.recordAppearance(
    source: MinibossAppearanceCapture.Source,
    label: String,
    profile: GameProfile,
    entityId: Int,
    identity: MinibossAppearanceCapture.AppearanceIdentity,
    gameTick: Long,
    reportResult: Boolean,
): MinibossAppearanceCapture.RecordResult {
    val logPath = GeilerAddonsLog.path(Category.F7, name())
    val result = appearanceCapture.record(
        source, label, profile, entityId, identity.textureSignature(), identity.model(), gameTick,
    ) { line ->
        GeilerAddonsLog.writeWithCompletion(
            Category.F7, name(), gameTick, "appearance-capture " + line,
        ) { flushed ->
            Minecraft.getInstance().execute {
                finishAppearanceCapture(
                    label, profile, identity, logPath, reportResult,
                    source != MinibossAppearanceCapture.Source.MANUAL_CONFIRMATION, flushed,
                )
            }
        }
    }
    if (result == MinibossAppearanceCapture.RecordResult.QUEUE_REJECTED) {
        val message =
            "Appearance capture was not queued and was not saved. The local log is unavailable or busy; retry when it is available."
        if (reportResult) showCaptureMessage(message) else reportAppearanceCaptureFailure(message)
        return result
    }
    if (!reportResult) return result
    val message = when (result) {
        MinibossAppearanceCapture.RecordResult.QUEUED ->
            "Appearance capture queued. Waiting for the local log write to finish."
        MinibossAppearanceCapture.RecordResult.QUEUE_REJECTED ->
            "Appearance capture was not queued and was not saved."
        MinibossAppearanceCapture.RecordResult.DUPLICATE ->
            "That appearance is already saved or awaiting the log write this session."
        MinibossAppearanceCapture.RecordResult.LIMIT_REACHED ->
            "Appearance capture reached its 64-record session limit."
        MinibossAppearanceCapture.RecordResult.INVALID ->
            "Could not create a valid appearance record."
    }
    showCaptureMessage(message)
    return result
}

internal fun DungeonMobEspModule.finishAppearanceCapture(
    label: String,
    profile: GameProfile,
    identity: MinibossAppearanceCapture.AppearanceIdentity,
    logPath: java.nio.file.Path?,
    reportResult: Boolean,
    automaticCapture: Boolean,
    flushed: Boolean,
) {
    appearanceCapture.completeAsyncWrite(
        profile, label, identity.textureSignature(), identity.model(), automaticCapture, flushed,
    )
    if (!flushed) {
        reportAppearanceCaptureFailure(
            "The local log write could not be confirmed. Check the session log before retrying; a partial line may have reached it.",
        )
        return
    }
    appearanceCaptureFailureReported = false
    if (!reportResult) return
    var message = "Saved " + label + " appearance profile to the local Dungeon Mob ESP session log."
    if (logPath != null) message += " Send this file: " + logPath
    showCaptureMessage(message)
}

internal fun DungeonMobEspModule.reportAppearanceCaptureFailure(message: String) {
    if (appearanceCaptureFailureReported) return
    appearanceCaptureFailureReported = true
    showCaptureMessage(message)
}

internal fun DungeonMobEspModule.showCaptureMessage(message: String) {
    val client = Minecraft.getInstance()
    if (client.gui != null) {
        client.gui.hud.chat.addClientSystemMessage(Component.literal(message))
    }
}

internal fun DungeonMobEspModule.reportDebug(stateSupplier: () -> String) {
    if (!isEnabled()) {
        lastDiagnostic = ""
        lastDiagnosticTick = Long.MIN_VALUE
        return
    }
    val client = Minecraft.getInstance()
    val tick = client.level?.getGameTime() ?: 0L
    // Packet-stage counters can change during entity-spawn bursts. Keep diagnostics useful without
    // building or writing a new log line on ticks before the 20-tick throttle window opens.
    if (lastDiagnosticTick != Long.MIN_VALUE && tick - lastDiagnosticTick < 20) return
    val state = stateSupplier()
    if (state == lastDiagnostic && tick - lastDiagnosticTick < 100) return
    lastDiagnostic = state
    lastDiagnosticTick = tick
    GeilerAddonsLog.write(Category.F7, name(), tick, "mob ESP: " + state)
}

internal fun DungeonMobEspModule.entityCensusSummary(
    client: Minecraft?,
    associations: List<DungeonStarredMobTracker.Association>,
    publishedTargets: List<LivingEntity>,
    starredIdentities: Set<LivingEntity>,
    identities: MinibossProfileMatchPolicy.IdentitySnapshot,
): String {
    val level = client?.level ?: return "entityCensus{unavailable}"
    val tick = level.getGameTime()
    if (lastEntityCensusTick != Long.MIN_VALUE && tick >= lastEntityCensusTick &&
        tick - lastEntityCensusTick < 20L
    ) return lastEntityCensusSummary
    lastEntityCensusTick = tick
    lastEntityCensusSummary = DungeonMobEspEntityCensus.capture(
        level, tick, associations, publishedTargets, starredIdentities, minibossProfileTracker, identities,
        settings.minibossEnabled.value(), settings.minibossOnlyStarred.value(),
        settings.minibossOnlyRoom.value(), activeRoomFootprint,
    ).summary()
    return lastEntityCensusSummary
}

internal fun DungeonMobEspModule.updateRoomFootprint(client: Minecraft?): DungeonRoomTracker.MapRoomFootprint? {
    val level = client?.level ?: return null
    val player = client.player ?: return null
    val observed = DungeonMobEspSupport.currentConfirmedRoomFootprint()
    if (observed != null) return observed
    val sameLevel = level === lastLevel
    val playerInside = activeRoomFootprint != null && (
        activeRoomFootprint!!.contains(player.blockPosition()) ||
            DungeonRoomTracker.isOnAdjacentDoorway(activeRoomFootprint, player.blockPosition())
    )
    return if (DungeonMobEspSupport.shouldRetainRoomFootprint(sameLevel, playerInside)) {
        activeRoomFootprint
    } else {
        null
    }
}

internal fun DungeonMobEspModule.currentRoomKey(client: Minecraft?): String? {
    if (client == null || client.player == null) return null
    if (activeRoomFootprint != null && !JavaStringSemantics.isBlank(activeRoomFootprint!!.footprintKey())) {
        return activeRoomFootprint!!.footprintKey()
    }
    return null
}

internal fun DungeonMobEspModule.isInCurrentRoom(client: Minecraft?, entity: LivingEntity?): Boolean {
    if (client?.player == null || entity == null) return false
    return activeRoomFootprint != null && activeRoomFootprint!!.contains(entity.blockPosition())
}

/** Re-checks the live room at render time so a published Fel snapshot cannot leak across rooms. */
internal fun DungeonMobEspModule.currentRoomFels(client: Minecraft): List<LivingEntity> {
    if (!settings.felOnlyRoom.value()) return movingFelMatches
    return movingFelMatches.filter { entity -> isInCurrentRoom(client, entity) }
}

internal fun DungeonMobEspModule.memoryTarget(
    entity: LivingEntity,
    group: DungeonMobTargetMemory.Group,
    roomKey: String,
    gameTick: Long,
    fullShadowAssassin: Boolean,
    profileName: String? = null,
): DungeonMobTargetMemory.Target {
    if (group == DungeonMobTargetMemory.Group.FEL_SKULL) {
        return DungeonMobTargetMemory.Target.of(
            entity.getUUID(), entity.getId(), group, java.lang.String.valueOf(entity.getType()),
            DungeonMobEspSupport.plainName(entity), FelSkullMarkerGeometry.bounds(entity),
            roomKey, gameTick, false,
        )
    }
    val box = if (fullShadowAssassin) {
        DungeonMobEspSupport.fullShadowAssassinBounds(entity) ?: entity.getBoundingBox()
    } else {
        entity.getBoundingBox()
    }
    return DungeonMobTargetMemory.Target.of(
        entity.getUUID(), entity.getId(), group, java.lang.String.valueOf(entity.getType()),
        profileName ?: DungeonMobEspSupport.plainName(entity),
        DungeonMobTargetMemory.Bounds(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ),
        roomKey, gameTick, fullShadowAssassin,
    )
}

/** Shared 3D Ring/Box/Chams + Tracer geometry renderer for world mobs, remembered mobs, and Fel skulls. */
internal fun DungeonMobEspModule.renderMobGeometry(
    pose: PoseStack,
    buffers: WorldRenderBuffer.BufferSource,
    camera: Vec3,
    forward: Vector3fc,
    box: AABB,
    elapsedTicks: Double,
    style: String,
    depth: Boolean,
    outlineArgb: Int,
    fillArgb: Int,
    lineWidth: Float,
    ringCount: Int,
    ringHeight: Float,
    ringRadius: Float,
    ringSpeed: Double,
    ringLineWidth: Float,
    drawTracer: Boolean,
    tracerArgb: Int,
    tracerWidth: Float,
    onGeometrySubmitted: ((String) -> Unit)? = null,
    onTracerSubmitted: ((TracerGeometry.Endpoints) -> Unit)? = null,
): Boolean {
    var drew = false
    val center = box.getCenter()
    var ringHeights: DoubleArray? = null
    if (style == "Ring") {
        val feet = box.minY + 0.05
        var head = minOf(box.maxY - 0.05, feet + ringHeight)
        if (head < feet) head = feet
        ringHeights = PestAnimation.ringPositions(feet, head, elapsedTicks, ringSpeed, ringCount)
        for (y in ringHeights) {
            EspRenderer.renderRing(
                pose, buffers, center.x - camera.x, y - camera.y, center.z - camera.z,
                ringRadius, outlineArgb, ringLineWidth, depth,
            )
            onGeometrySubmitted?.invoke("ring")
            drew = true
        }
    } else if (style != "2D Box") {
        val fillColor = if (style == "Chams") fillArgb else 0
        EspRenderer.renderBox(
            pose, buffers, box.minX - camera.x, box.minY - camera.y, box.minZ - camera.z,
            box.getXsize(), box.getYsize(), box.getZsize(), fillColor, outlineArgb, lineWidth, depth,
        )
        onGeometrySubmitted?.invoke("box")
        drew = true
    }
    if (drawTracer) {
        var targetPoint = center
        if (ringHeights != null) {
            val ring = PestAnimation.closestRingTarget(
                center.x, center.z, camera.x, camera.y, camera.z, ringRadius, ringHeights,
            )
            targetPoint = Vec3(ring.x, ring.y, ring.z)
        }
        val endpoints = TracerGeometry.endpoints(camera, forward, targetPoint, 0.5)
        EspRenderer.renderLine(
            pose, buffers, endpoints.start.x, endpoints.start.y, endpoints.start.z,
            endpoints.end.x, endpoints.end.y, endpoints.end.z,
            tracerArgb, tracerWidth, depth,
        )
        onTracerSubmitted?.invoke(endpoints)
        drew = true
    }
    return drew
}

internal fun DungeonMobEspModule.renderFelSkullMarker(
    pose: PoseStack,
    buffers: WorldRenderBuffer.BufferSource,
    camera: Vec3,
    forward: Vector3fc,
    bounds: DungeonMobTargetMemory.Bounds,
    elapsedTicks: Double,
) {
    val box = AABB(bounds.minX(), bounds.minY(), bounds.minZ(), bounds.maxX(), bounds.maxY(), bounds.maxZ())
    renderMobGeometry(
        pose, buffers, camera, forward, box, elapsedTicks,
        style = settings.felStyle.value(), depth = settings.depthCheck.value(),
        outlineArgb = settings.felOutline.argb(), fillArgb = settings.felFill.argb(),
        lineWidth = settings.felLineWidth.value(), ringCount = settings.felRingCount.intValue(),
        ringHeight = settings.felRingHeight.value(), ringRadius = settings.felRingRadius.value(),
        ringSpeed = settings.felRingSpeed.value().toDouble(), ringLineWidth = settings.felRingLineWidth.value(),
        drawTracer = settings.felSkullTracer.value(), tracerArgb = settings.felTracerColor.argb(),
        tracerWidth = settings.felTracerWidth.value(),
    )
}

internal fun DungeonMobEspModule.rememberedPresence(
    level: ClientLevel?,
    target: DungeonMobTargetMemory.Target?,
): DungeonMobTargetMemory.Presence {
    if (level == null || target == null) return DungeonMobTargetMemory.Presence.LOADED_GONE
    val loaded = level.getEntity(target.entityId())
    if (loaded != null && target.uuid().equals(loaded.getUUID())) {
        return if (!loaded.isRemoved() && loaded.isAlive()) {
            DungeonMobTargetMemory.Presence.LOADED_ALIVE
        } else {
            DungeonMobTargetMemory.Presence.LOADED_GONE
        }
    }
    val bounds = target.bounds()
    val anchor = BlockPos(
        Math.floor(bounds.centerX()).toInt(),
        Math.floor(bounds.minY()).toInt(),
        Math.floor(bounds.centerZ()).toInt(),
    )
    return if (level.hasChunkAt(anchor)) {
        DungeonMobTargetMemory.Presence.LOADED_GONE
    } else {
        DungeonMobTargetMemory.Presence.UNLOADED
    }
}

internal fun DungeonMobEspModule.refreshRememberedTarget(
    client: Minecraft?,
    target: DungeonMobTargetMemory.Target?,
    gameTick: Long,
): DungeonMobTargetMemory.Target? {
    val level = client?.level ?: return null
    if (target == null) return null
    val loaded = level.getEntity(target.entityId())
    if (target.group() == DungeonMobTargetMemory.Group.FEL_SKULL &&
        (loaded !is ArmorStand || !DungeonMobEspSupport.isFelSkullMarker(loaded))
    ) return null
    if (loaded !is LivingEntity || loaded.isRemoved() || !loaded.isAlive() ||
        target.uuid() != loaded.getUUID()
    ) return null
    if (!DungeonMobTargetMemory.isPersistent(target.group()) &&
        !java.util.Objects.equals(target.roomKey(), currentRoomKey(client))
    ) return null
    if (!DungeonMobTargetMemory.isPersistent(target.group()) && !isInCurrentRoom(client, loaded)) return null
    val refreshed = memoryTarget(
        loaded, target.group(), target.roomKey(), gameTick, target.fullShadowAssassin(),
    )
    return DungeonMobTargetMemory.Target.of(
        refreshed.uuid(), refreshed.entityId(), refreshed.group(), refreshed.type(), target.label(),
        refreshed.bounds(), target.roomKey(), gameTick, refreshed.fullShadowAssassin(),
    )
}
