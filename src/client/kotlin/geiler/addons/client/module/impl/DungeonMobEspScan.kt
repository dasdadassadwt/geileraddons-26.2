package geiler.addons.client.module.impl

import com.mojang.blaze3d.vertex.PoseStack
import geiler.addons.GeilerAddons
import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.dungeon.DungeonRoomTracker
import geiler.addons.client.farming.PestAnimation
import geiler.addons.client.module.Category
import geiler.addons.client.party.PartyListBackend
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.TracerGeometry
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.utility.ClientChunks
import geiler.addons.client.utility.JavaStringSemantics
import java.util.HashSet
import java.util.UUID
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.AABB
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

internal fun DungeonMobEspModule.memoryTarget(
    entity: LivingEntity,
    group: DungeonMobTargetMemory.Group,
    roomKey: String,
    gameTick: Long,
    fullShadowAssassin: Boolean,
    profileName: String? = null,
): DungeonMobTargetMemory.Target {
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

/** Shared 3D Ring/Box/Chams + Tracer geometry renderer for world mobs and remembered mobs. */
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
    return if (ClientChunks.isLoaded(level, anchor)) {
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
