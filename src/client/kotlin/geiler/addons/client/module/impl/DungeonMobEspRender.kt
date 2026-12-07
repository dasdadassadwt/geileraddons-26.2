package geiler.addons.client.module.impl

import com.mojang.blaze3d.vertex.PoseStack
import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.ColorSetting
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.impl.DungeonMobEspModule.GroupStyle
import geiler.addons.client.module.impl.DungeonMobEspModule.HudRenderDiagnostics
import geiler.addons.client.module.impl.DungeonMobEspModule.TracerRenderDiagnostics
import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.render.TracerGeometry
import geiler.addons.client.render.WorldRenderBuffer
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.joml.Vector3fc

internal fun DungeonMobEspModule.renderRememberedGroup(
    client: Minecraft,
    pose: PoseStack,
    buffers: WorldRenderBuffer.BufferSource,
    camera: Vec3,
    elapsedTicks: Double,
    partialTick: Float,
    group: DungeonMobTargetMemory.Group,
    look: GroupStyle,
): Boolean {
    var drew = false
    val player = client.player ?: return false
    val forward = client.gameRenderer.mainCamera().forwardVector()
    val maxRange = if (group == DungeonMobTargetMemory.Group.MINIBOSS) {
        settings.minibossRange.intValue().toDouble()
    } else {
        settings.starredRange.intValue().toDouble()
    }
    val maxRangeSquared = maxRange * maxRange
    for (target in rememberedTargets) {
        if (target.group() != group || !shouldRenderRememberedRoom(client, target)) continue
        val bounds = target.bounds()
        val shadowAssassin = group == DungeonMobTargetMemory.Group.MINIBOSS &&
            DungeonMobEspSupport.isShadowAssassin(target.label())
        val box = rememberedEntityBounds(client, target, partialTick) ?: AABB(
            bounds.minX(), bounds.minY(), bounds.minZ(), bounds.maxX(), bounds.maxY(), bounds.maxZ(),
        )
        if (group != DungeonMobTargetMemory.Group.STARRED &&
            group != DungeonMobTargetMemory.Group.MINIBOSS &&
            player.distanceToSqr(box.getCenter().x, box.getCenter().y, box.getCenter().z) > maxRangeSquared
        ) continue
        if (renderLook(look, pose, buffers, camera, forward, box, elapsedTicks)) drew = true
    }
    return drew
}

/** Draws one mob box with a group's bundled style; a missing tracer setting means no tracer. */
internal fun DungeonMobEspModule.renderLook(
    look: GroupStyle,
    pose: PoseStack,
    buffers: WorldRenderBuffer.BufferSource,
    camera: Vec3,
    forward: Vector3fc,
    box: AABB,
    elapsedTicks: Double,
    onGeometrySubmitted: ((String) -> Unit)? = null,
    onTracerSubmitted: ((TracerGeometry.Endpoints) -> Unit)? = null,
): Boolean {
    val drawTracer = look.tracer != null && look.tracer.value()
    return renderMobGeometry(
        pose, buffers, camera, forward, box, elapsedTicks,
        style = look.style.value(), depth = look.depth.value(),
        outlineArgb = look.outline.argb(), fillArgb = look.fill.argb(),
        lineWidth = if (look.lineWidth.value() > 0) look.lineWidth.value() else look.defaultLineWidth,
        ringCount = look.ringCount.intValue(), ringHeight = look.ringHeight.value(),
        ringRadius = look.ringRadius.value(), ringSpeed = look.ringSpeed.value().toDouble(),
        ringLineWidth = look.ringLineWidth.value(),
        drawTracer = drawTracer, tracerArgb = if (drawTracer) look.tracerColor!!.argb() else 0,
        tracerWidth = if (drawTracer) look.tracerWidth!!.value() else 0f,
        onGeometrySubmitted = onGeometrySubmitted, onTracerSubmitted = onTracerSubmitted,
    )
}

internal fun DungeonMobEspModule.rememberedEntityBounds(
    client: Minecraft?,
    target: DungeonMobTargetMemory.Target?,
    partialTick: Float,
): AABB? {
    val level = client?.level ?: return null
    if (target == null) return null
    val loaded = level.getEntity(target.entityId())
    if (loaded !is LivingEntity || loaded.isRemoved() || !loaded.isAlive() ||
        target.uuid() != loaded.getUUID()
    ) return null
    return if (target.fullShadowAssassin()) {
        DungeonMobEspSupport.fullShadowAssassinBounds(loaded, partialTick)
    } else {
        ProjectedLabelRenderer.entityBox(loaded)
    }
}

internal fun DungeonMobEspModule.renderWorldGroup(
    client: Minecraft,
    pose: PoseStack,
    buffers: WorldRenderBuffer.BufferSource,
    camera: Vec3,
    elapsedTicks: Double,
    partialTick: Float,
    entities: List<LivingEntity>,
    look: GroupStyle,
    tracerDiagnostics: TracerRenderDiagnostics?,
    fullShadowAssassins: List<LivingEntity>,
): Boolean {
    var drew = false
    val forward = client.gameRenderer.mainCamera().forwardVector()
    for (entity in entities) {
        val removed = entity.isRemoved()
        val alive = entity.isAlive()
        val shadowAssassin = fullShadowAssassins.contains(entity)
        tracerDiagnostics?.consider(removed, alive, shadowAssassin)
        if (removed || !alive) continue
        val box = if (shadowAssassin) {
            DungeonMobEspSupport.fullShadowAssassinBounds(entity, partialTick) ?: ProjectedLabelRenderer.entityBox(entity)
        } else {
            ProjectedLabelRenderer.entityBox(entity)
        }
        if (renderLook(
                look, pose, buffers, camera, forward, box, elapsedTicks,
                onGeometrySubmitted = if (shadowAssassin && tracerDiagnostics != null) {
                    { kind -> tracerDiagnostics.shadowAssassinWorldSubmission(kind) }
                } else null,
                onTracerSubmitted = if (tracerDiagnostics != null) {
                    { endpoints ->
                        tracerDiagnostics.submit(
                            entity, endpoints.start, endpoints.end,
                            hasLineVertices(endpoints.start, endpoints.end), shadowAssassin,
                        )
                    }
                } else null,
            )
        ) drew = true
    }
    return drew
}

internal fun DungeonMobEspModule.hasLineVertices(start: Vec3, end: Vec3): Boolean {
    val segment = end.subtract(start)
    val x = segment.x.toFloat()
    val y = segment.y.toFloat()
    val z = segment.z.toFloat()
    val length = kotlin.math.sqrt(x * x + y * y + z * z)
    return length != 0.0f
}

internal fun DungeonMobEspModule.reportTracerDiagnostic(diagnostic: TracerRenderDiagnostics, batchesFlushed: Boolean) {
    if (!isEnabled()) {
        lastTracerDiagnostic = ""
        lastTracerDiagnosticTick = Long.MIN_VALUE
        return
    }
    val client = Minecraft.getInstance()
    val tick = client.level?.getGameTime() ?: 0L
    if (lastTracerDiagnosticTick != Long.MIN_VALUE && tick - lastTracerDiagnosticTick < 20) return
    val state = diagnostic.describe(batchesFlushed)
    if (state == lastTracerDiagnostic && tick - lastTracerDiagnosticTick < 100) return
    lastTracerDiagnostic = state
    lastTracerDiagnosticTick = tick
    GeilerAddonsLog.write(Category.F7, name(), tick, "miniboss tracer: " + state)
}

internal fun DungeonMobEspModule.reportHudDiagnostic(diagnostic: HudRenderDiagnostics) {
    if (!isEnabled()) {
        lastHudDiagnostic = ""
        lastHudDiagnosticTick = Long.MIN_VALUE
        return
    }
    val client = Minecraft.getInstance()
    val tick = client.level?.getGameTime() ?: 0L
    if (lastHudDiagnosticTick != Long.MIN_VALUE && tick - lastHudDiagnosticTick < 20) return
    val state = diagnostic.describe()
    if (state == lastHudDiagnostic && tick - lastHudDiagnosticTick < 100) return
    lastHudDiagnostic = state
    lastHudDiagnosticTick = tick
    GeilerAddonsLog.write(Category.F7, name(), tick, "miniboss HUD: " + state)
}

internal fun DungeonMobEspModule.renderRememberedHudGroup(
    client: Minecraft,
    graphics: GuiGraphicsExtractor,
    camera: net.minecraft.client.Camera,
    group: DungeonMobTargetMemory.Group,
    partialTick: Float,
    look: GroupStyle,
    diagnostics: HudRenderDiagnostics?,
) {
    val player = client.player ?: return
    val maxRange = if (group == DungeonMobTargetMemory.Group.MINIBOSS) {
        settings.minibossRange.intValue().toDouble()
    } else {
        settings.starredRange.intValue().toDouble()
    }
    for (target in rememberedTargets) {
        if (target.group() != group) continue
        val shadowAssassin = group == DungeonMobTargetMemory.Group.MINIBOSS &&
            DungeonMobEspSupport.isShadowAssassin(target.label())
        diagnostics?.rememberedCandidate(shadowAssassin)
        if (look.style.value() != "2D Box") continue
        if (!shouldRenderRememberedRoom(client, target)) {
            diagnostics?.rememberedRoomRejected()
            continue
        }
        val cached = target.bounds()
        val bounds = rememberedEntityBounds(client, target, partialTick)
            ?: AABB(cached.minX(), cached.minY(), cached.minZ(), cached.maxX(), cached.maxY(), cached.maxZ())
        val center = bounds.getCenter()
        if (DungeonMobEspSupport.isOutsideRememberedHudRange(
                group, player.distanceToSqr(center.x, center.y, center.z), maxRange,
            )
        ) {
            diagnostics?.rememberedRangeRejected()
            continue
        }
        val point = center
        if (look.depth.value() && !DungeonMobEspSupport.visibleFromPlayer(client, point)) {
            diagnostics?.rememberedDepthRejected()
            continue
        }
        val submission = DungeonMobEspSupport.draw2dBox(
            graphics, camera, null, bounds, look.fill.argb(), look.outline.argb(),
            maxOf(1, Math.round(look.lineWidth.value())),
        )
        diagnostics?.rememberedBoxResult(submission, shadowAssassin)
    }
}

internal fun DungeonMobEspModule.shouldRenderRememberedRoom(
    client: Minecraft,
    target: DungeonMobTargetMemory.Target,
): Boolean {
    val currentRoomOnly = when (target.group()) {
        DungeonMobTargetMemory.Group.STARRED -> settings.starredOnlyRoom.value()
        DungeonMobTargetMemory.Group.MINIBOSS -> settings.minibossOnlyRoom.value()
        DungeonMobTargetMemory.Group.FEL_SKULL, DungeonMobTargetMemory.Group.FEL_MOVING -> true
    }
    return !currentRoomOnly || java.util.Objects.equals(currentRoomKey(client), target.roomKey())
}

internal fun DungeonMobEspModule.renderHudGroup(
    client: Minecraft,
    graphics: GuiGraphicsExtractor,
    camera: net.minecraft.client.Camera,
    partialTick: Float,
    entities: List<LivingEntity>,
    look: GroupStyle,
    fullShadowAssassins: List<LivingEntity>?,
    diagnostics: HudRenderDiagnostics?,
) {
    val shadowAssassins = fullShadowAssassins ?: emptyList()
    diagnostics?.liveCandidates(entities.size, shadowAssassins.size)
    if (look.style.value() != "2D Box") return
    for (entity in entities) {
        val shadowAssassin = shadowAssassins.contains(entity)
        if (entity.isRemoved()) {
            diagnostics?.liveRemoved()
            continue
        }
        if (!entity.isAlive()) {
            diagnostics?.liveNotAlive()
            continue
        }
        if (look.depth.value() && !DungeonMobEspSupport.visibleFromPlayer(client, entity)) {
            diagnostics?.liveDepthRejected()
            continue
        }
        val bounds = if (shadowAssassin) {
            DungeonMobEspSupport.fullShadowAssassinBounds(entity, partialTick)
        } else {
            ProjectedLabelRenderer.entityBox(entity)
        }
        val submission = DungeonMobEspSupport.draw2dBox(
            graphics, camera, entity, bounds, look.fill.argb(), look.outline.argb(),
            maxOf(1, Math.round(look.lineWidth.value())),
        )
        diagnostics?.liveBoxResult(submission, shadowAssassin)
    }
}

internal fun DungeonMobEspModule.restoreNumber(values: Map<String, Float>, oldKey: String, setting: NumberSetting) {
    val newKey = configName() + "." + setting.name()
    if (!values.containsKey(newKey) && values.containsKey(oldKey)) setting.setValue(values.getValue(oldKey))
}

internal fun DungeonMobEspModule.restoreToggle(values: Map<String, Boolean>, oldKey: String, setting: BooleanSetting) {
    val newKey = configName() + "." + setting.name()
    if (!values.containsKey(newKey) && values.containsKey(oldKey)) setting.setValue(values.getValue(oldKey))
}

internal fun DungeonMobEspModule.restoreChoice(values: Map<String, String>, oldKey: String, setting: ChoiceSetting) {
    val newKey = configName() + "." + setting.name()
    if (!values.containsKey(newKey) && values.containsKey(oldKey)) setting.setValue(values.getValue(oldKey))
}

internal fun DungeonMobEspModule.restoreColor(values: Map<String, IntArray>, oldKey: String, setting: ColorSetting) {
    val newKey = configName() + "." + setting.name()
    if (values.containsKey(newKey)) return
    val rgba = values[oldKey]
    if (rgba != null && rgba.size == 4) setting.set(rgba[0], rgba[1], rgba[2], rgba[3])
}
