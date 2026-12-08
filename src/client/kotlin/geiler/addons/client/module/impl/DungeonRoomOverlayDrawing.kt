package geiler.addons.client.module.impl

import com.mojang.blaze3d.platform.NativeImage
import geiler.addons.GeilerAddons
import geiler.addons.client.dungeon.*
import geiler.addons.client.dungeon.helpers.*
import geiler.addons.client.module.*
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.Companion.INSTANCE
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.Companion.MAX_ONE_RASTER_TEXTURE_BYTES
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.Companion.MAX_RASTER_TEXTURE_BYTES
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.Companion.MAX_RASTER_TEXT_TEXTURES
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.Companion.currentIndex
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.Companion.roomLabelMaximumWidth
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.LabelOptions
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.RasterTextTexture
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.RoomLabel
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.RoomLabelCache
import java.util.ArrayList
import java.util.Set
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.network.chat.Component

/** The HUD map is hidden while the Spirit Leap menu shows its clickable leap copy (the HUD copy sat top-left, unclickable). */
internal fun DungeonRoomOverlayModule.hudMapHiddenInLeapMenu(): Boolean {
    if (!SpiritLeapMenuModule.showMap.value()) return false
    val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return false
    return SpiritLeapMapLogic.hudMapHiddenInLeapMenu(
        DungeonAssistModule.INSTANCE.shouldRenderSpiritLeapScreen(screen), true,
    )
}

internal fun DungeonRoomOverlayModule.drawMapContents(
    graphics: GuiGraphicsExtractor,
    font: Font,
    state: DungeonRoomOverlayGeometry.Snapshot,
    layout: DungeonRoomOverlayLayout.Layout,
    preview: Boolean,
    allowRotation: Boolean = true,
) {
    val pose = graphics.pose()
    if (settings.showBackground.value()) graphics.fill(0, 0, layout.width, layout.height, settings.background.argb())
    graphics.enableScissor(0, 0, layout.width, layout.height)
    val gridX = layout.contentInset
    val gridY = layout.gridTop
    val provisional = !hasRenderableMapLayout(state)
    val hasPlayerPosition = hasLocalPlayerMarker(state)
    val rotateGrid = allowRotation && settings.rotateMap.value() && (!provisional || hasPlayerPosition)
    val rotationPivot = if (rotateGrid) playerPivot(state, layout, gridX, gridY) else null
    val rotationRadians = if (rotateGrid) mapRotationRadians(state) else 0.0f
    if (rotateGrid) {
        pose.pushMatrix()
        pose.translate(rotationPivot!![0], rotationPivot[1])
        pose.rotate(rotationRadians)
        pose.translate(-rotationPivot[0], -rotationPivot[1])
    }
    if (provisional) {
        if (settings.showPlayers.value() && hasPlayerPosition)
            drawPlayers(graphics, font, state, layout, gridX, gridY, preview)
    } else {
        val data = (if (preview) previewRenderCache else mapRenderCache)
            .resolve(state, settings.revealUnopened.value())
        val roomColors = roomColors()
        val roomsById = data.roomsById()
        // Map Auto Split "Hide Other Rooms": those rooms are left out entirely (cells, bridges, doors, text).
        val hidden = if (preview) emptySet() else DungeonAutoSplitModule.INSTANCE.hiddenCells(state)
        for (z in 0 until DungeonRoomOverlayLayout.GRID_CELLS) {
            for (cellX in 0 until DungeonRoomOverlayLayout.GRID_CELLS) {
                if (hidden.isNotEmpty() && (cellX to z) in hidden) continue
                val visible = data.visibleCellAt(cellX, z) ?: continue
                val left = gridX + cellX * (layout.cellSize + layout.cellGap)
                val top = gridY + z * (layout.cellSize + layout.cellGap)
                graphics.fill(left, top, left + layout.cellSize, top + layout.cellSize,
                    roomFillColor(visible, roomColors))
            }
        }
        drawRoomBridges(graphics, data, roomsById, layout, gridX, gridY, roomColors, hidden)
        if (settings.showExits.value()) {
            for (door in data.doorGeometry(layout.cellSize, layout.cellGap, settings.doorSize.value())) {
                val exit = door.exit ?: continue
                val cell = exit.cell() ?: continue
                if ((cell.x() to cell.z()) in hidden) continue
                val direction = exit.direction() ?: continue
                val color = exitColor(exit, data, roomColors)
                val adjacent = neighbor(cell, direction)
                // A door into a hidden room would be a stub pointing at nothing.
                if ((adjacent.x() to adjacent.z()) in hidden) continue
                val neighborKnown = data.visibleCellAt(adjacent.x(), adjacent.z()) != null
                if (direction == DungeonRoomOverlayGeometry.Direction.EAST ||
                    direction == DungeonRoomOverlayGeometry.Direction.SOUTH || !neighborKnown) {
                    val rect = door.rect ?: continue
                    if (rect.width <= 0 || rect.height <= 0) continue
                    graphics.fill(gridX + rect.x, gridY + rect.y, gridX + rect.x + rect.width,
                        gridY + rect.y + rect.height, color)
                }
            }
        }
        drawUnopenedDoorHints(graphics, data.plan(), layout, gridX, gridY, roomColors, hidden)
        if (!preview) DungeonAutoSplitModule.INSTANCE.drawOverlay(graphics, state, gridX, gridY, layout.cellSize,
            layout.cellGap) { cx, cz -> data.visibleCellAt(cx, cz) != null && (cx to cz) !in hidden }
        drawPredictions(graphics, data, layout, gridX, gridY, roomColors, hidden)
        drawRoomTextAndIcons(graphics, font, data, roomsById, layout, gridX, gridY, hidden)
        if (settings.showPlayers.value()) drawPlayers(graphics, font, state, layout, gridX, gridY, preview)
    }
    if (rotateGrid) pose.popMatrix()
    if (settings.showPlayers.value())
        drawLeapHeldPlayerNames(graphics, font, state, layout, gridX, gridY, preview,
            rotateGrid, rotationPivot, rotationRadians)
    graphics.disableScissor()
    if (settings.showOutline.value())
        drawOuterOutline(graphics, layout.width, layout.height,
            settings.outlineWidth.intValue(), settings.outlineColor.argb())
}

internal fun DungeonRoomOverlayModule.playerPivot(
    state: DungeonRoomOverlayGeometry.Snapshot,
    layout: DungeonRoomOverlayLayout.Layout,
    gridX: Int,
    gridY: Int,
): FloatArray {
    val self = state.players().firstOrNull { it.localPlayer() }
    if (self == null) {
        val cell = currentIndex(state)
        return floatArrayOf(
            gridX + cell.x * (layout.cellSize + layout.cellGap) + layout.cellSize / 2.0f,
            gridY + cell.z * (layout.cellSize + layout.cellGap) + layout.cellSize / 2.0f,
        )
    }
    val stride = layout.cellSize + layout.cellGap
    return floatArrayOf(
        gridX + ((self.x() + self.offsetX()) * stride).toFloat(),
        gridY + ((self.z() + self.offsetZ()) * stride).toFloat(),
    )
}

/** Converts Minecraft yaw into a screen-space rotation that keeps the local player facing north. */
internal fun DungeonRoomOverlayModule.mapRotationRadians(state: DungeonRoomOverlayGeometry.Snapshot?): Float {
    if (state != null) {
        val self = state.players().firstOrNull { it.localPlayer() }
        if (self != null) return Math.toRadians(-self.yawDegrees().toDouble() - 180.0).toFloat()
    }
    val client = Minecraft.getInstance()
    val player = client.player ?: return 0.0f
    return Math.toRadians(-player.yRot.toDouble() - 180.0).toFloat()
}

/**
 * Odin reads render-interpolated loaded-player transforms during map extraction. Keep the room
 * scan on its slower client-tick cadence, but refresh marker position and facing every HUD frame.
 */
internal fun DungeonRoomOverlayModule.snapshotWithInterpolatedPlayers(
    source: DungeonRoomOverlayGeometry.Snapshot?,
): DungeonRoomOverlayGeometry.Snapshot {
    val client = Minecraft.getInstance()
    val level = client.level
    if (source == null) return DungeonRoomOverlayGeometry.Snapshot.unavailable("map snapshot is unavailable")
    lastPlayerPositionSnapped = false
    if (!source.available() || source.players().isEmpty() || level == null) {
        resetInterpolatedPosition()
        return source
    }
    if (interpolatedMarkerLevel !== level) {
        resetInterpolatedPosition()
        interpolatedMarkerLevel = level
    }
    val partialTick = client.deltaTracker.getGameTimeDeltaPartialTick(true)
    val loadedPlayers = level.players()
    val players = ArrayList<DungeonRoomOverlayGeometry.PlayerMarker>(source.players().size)
    for (marker in source.players()) {
        // At most five dungeon players: a direct name match beats building a lowercase map every frame.
        val entity = loadedPlayers.firstOrNull { it.gameProfile.name.equals(marker.name(), ignoreCase = true) }
        if (entity == null) {
            players.add(marker)
            continue
        }
        var snap = false
        if (marker.localPlayer()) {
            val currentX = entity.x
            val currentZ = entity.z
            snap = DungeonRoomPlayerMarkerGeometry.shouldSnap(
                previousLocalWorldX, previousLocalWorldZ, currentX, currentZ,
            )
            val hadPrevious = previousLocalWorldX.isFinite() && previousLocalWorldZ.isFinite()
            lastPlayerPositionSnapped = snap && hadPrevious
            if (snap && hadPrevious) playerTeleportSnaps++
            previousLocalWorldX = currentX
            previousLocalWorldZ = currentZ
        }
        val position = if (snap) entity.position() else entity.getPosition(partialTick)
        val interpolated = DungeonPlayerMap.projectLoadedPosition(
            marker.name(), marker.localPlayer(), marker.dungeonClass(), position.x, position.z,
            if (snap && marker.localPlayer()) entity.yRot else entity.getYRot(partialTick),
        )
        if (interpolated != null) players.add(interpolated) else players.add(marker)
    }
    return DungeonRoomOverlayGeometry.Snapshot.of(
        source.available(), source.cells(), source.rooms(), source.playerCell(), players,
        source.reason(), source.predictions(),
    )
}

internal fun DungeonRoomOverlayModule.roomFillColor(
    cell: DungeonRoomOverlayGeometry.Cell,
    colors: DungeonRoomOverlayStyle.RoomColors,
): Int = DungeonRoomOverlayStyle.roomFillColor(
    cell, colors, settings.unopenedRoomColor.argb(), settings.unopenedDarkenFactor.value().toDouble(),
)

internal fun DungeonRoomOverlayModule.drawRoomBridges(
    graphics: GuiGraphicsExtractor,
    data: DungeonRoomOverlayRenderCache.Data,
    rooms: Map<String, DungeonRoomOverlayGeometry.Room>,
    layout: DungeonRoomOverlayLayout.Layout,
    gridX: Int,
    gridY: Int,
    roomColors: DungeonRoomOverlayStyle.RoomColors,
    hidden: kotlin.collections.Set<Pair<Int, Int>> = emptySet(),
) {
    for (room in rooms.values) {
        if (room.footprint().size < 2) continue
        if (hidden.isNotEmpty() && room.footprint().any { (it.x() to it.z()) in hidden }) continue
        // Visible footprint tiles as a 36-bit mask: no per-frame string keys.
        var visibleMask = 0L
        for (cell in room.footprint()) {
            if (cell.x() in 0..5 && cell.z() in 0..5 && data.visibleCellAt(cell.x(), cell.z()) != null)
                visibleMask = visibleMask or (1L shl (cell.x() + cell.z() * 6))
        }
        if (java.lang.Long.bitCount(visibleMask) < 2) continue
        val color = roomFillColor(room.footprint().first(), roomColors)
        for (cell in room.footprint()) {
            val left = gridX + cell.x() * (layout.cellSize + layout.cellGap)
            val top = gridY + cell.z() * (layout.cellSize + layout.cellGap)
            if (cell.x() < 5 && cell.z() in 0..5 && visibleMask and (1L shl (cell.x() + 1 + cell.z() * 6)) != 0L)
                graphics.fill(left + layout.cellSize, top, left + layout.cellSize + layout.cellGap,
                    top + layout.cellSize, color)
            if (cell.z() < 5 && cell.x() in 0..5 && visibleMask and (1L shl (cell.x() + (cell.z() + 1) * 6)) != 0L)
                graphics.fill(left, top + layout.cellSize, left + layout.cellSize,
                    top + layout.cellSize + layout.cellGap, color)
        }
        val visibleFootprint = room.footprint().filter { cell ->
            cell.x() in 0..5 && cell.z() in 0..5 && visibleMask and (1L shl (cell.x() + cell.z() * 6)) != 0L
        }
        for (intersection in DungeonRoomOverlayLayout.internalGapIntersections(
            visibleFootprint, layout.cellSize, layout.cellGap,
        )) {
            graphics.fill(gridX + intersection.x, gridY + intersection.y,
                gridX + intersection.x + intersection.width, gridY + intersection.y + intersection.height,
                color)
        }
    }
}

internal fun DungeonRoomOverlayModule.drawPredictions(
    graphics: GuiGraphicsExtractor,
    data: DungeonRoomOverlayRenderCache.Data,
    layout: DungeonRoomOverlayLayout.Layout,
    gridX: Int,
    gridY: Int,
    colors: DungeonRoomOverlayStyle.RoomColors,
    hidden: kotlin.collections.Set<Pair<Int, Int>> = emptySet(),
) {
    if (!DungeonRoomOverlayStyle.predictionsVisible(settings.disablePredictions.value())) return
    for (prediction in data.predictions()) {
        if ((prediction.x() to prediction.z()) in hidden) continue
        val mapped = data.cellAt(prediction.x(), prediction.z())
        // Map pixels and catalog identities stay authoritative, even for unrevealed rooms.
        if (!DungeonRoomOverlayStyle.predictionTargetAllowed(mapped)) continue
        val left = gridX + prediction.x() * (layout.cellSize + layout.cellGap)
        val top = gridY + prediction.z() * (layout.cellSize + layout.cellGap)
        val size = layout.cellSize
        graphics.fill(left, top, left + size, top + size,
            DungeonRoomOverlayStyle.roomColor(DungeonMapGeometry.RoomType.UNKNOWN, colors))
        drawCheckmark(graphics, "QUESTION_MARK", left, top, size)
    }
}

internal fun DungeonRoomOverlayModule.drawUnopenedDoorHints(
    graphics: GuiGraphicsExtractor,
    plan: DungeonRoomOverlayGeometry.RenderPlan,
    layout: DungeonRoomOverlayLayout.Layout,
    gridX: Int,
    gridY: Int,
    colors: DungeonRoomOverlayStyle.RoomColors,
    hidden: kotlin.collections.Set<Pair<Int, Int>> = emptySet(),
) {
    if (settings.revealUnopened.value() || !settings.showExits.value()) return
    for (hint in plan.unopenedDoorHints()) {
        if ((hint.x to hint.z) in hidden) continue
        val left = gridX + hint.x * (layout.cellSize + layout.cellGap)
        val top = gridY + hint.z * (layout.cellSize + layout.cellGap)
        val size = layout.cellSize
        graphics.fill(left, top, left + size, top + size,
            DungeonRoomOverlayStyle.roomColor(DungeonMapGeometry.RoomType.UNKNOWN, colors))
        drawCheckmark(graphics, "QUESTION_MARK", left, top, size)
    }
}

internal fun DungeonRoomOverlayModule.drawRoomTextAndIcons(
    graphics: GuiGraphicsExtractor,
    font: Font,
    data: DungeonRoomOverlayRenderCache.Data,
    rooms: Map<String, DungeonRoomOverlayGeometry.Room>,
    layout: DungeonRoomOverlayLayout.Layout,
    gridX: Int,
    gridY: Int,
    hidden: kotlin.collections.Set<Pair<Int, Int>> = emptySet(),
) {
    val labels = resolveRoomLabels(data, font, layout, rooms)
    for (label in labels.labels) {
        if ((label.minX to label.minZ) in hidden) continue
        val cell = label.cell
        val room = label.room
        val footprint = label.footprint
        val markLeft = gridX + label.minX * (layout.cellSize + layout.cellGap)
        val markTop = gridY + label.minZ * (layout.cellSize + layout.cellGap)
        if (label.checkmark.isNotEmpty())
            drawSmallCheckmark(graphics, label.checkmark, markLeft, markTop, layout.cellSize)
        if (label.unknownPlaceholder) {
            if (cell.visibility() != DungeonRoomOverlayGeometry.RoomVisibility.VERIFIED_UNOPENED) {
                drawCheckmark(graphics, "QUESTION_MARK", markLeft, markTop, layout.cellSize)
                continue
            }
        }
        if (label.lines.isNotEmpty())
            drawCellText(graphics, font, label.lines, footprint, layout, gridX, gridY, roomTextColor(cell, room))
    }
}

internal fun DungeonRoomOverlayModule.resolveRoomLabels(
    data: DungeonRoomOverlayRenderCache.Data,
    font: Font,
    layout: DungeonRoomOverlayLayout.Layout,
    rooms: Map<String, DungeonRoomOverlayGeometry.Room>,
): RoomLabelCache {
    val options = LabelOptions(
        settings.roomText.value(), settings.showCheckmarks.value(), settings.hideCheckmarkWithName.value(),
        settings.showPuzzleName.value(), settings.showRoomSecrets.value(), settings.skipOneSecretRoom.value(),
        settings.skipCommonRoomNames.value(), settings.skipYellowRoomName.value(),
        settings.showFairyCheckmark.value(), settings.checkmarkOnlyWhenGreen.value(),
        settings.checkmarkIfNoSecrets.value(), settings.roomTextAlignment.value(), inBossPhase(),
    )
    val textScale = settings.roomTextScale.value()
    cachedRoomLabels?.let {
        if (it.matches(data, font, layout.cellSize, layout.cellGap, textScale, options)) return it
    }
    val labels = ArrayList<RoomLabel>()
    val rendered = HashSet<String>()
    for (cell in data.plan().visibleCells()) {
        val key = cell.roomId() ?: cell.x().toString() + "," + cell.z()
        if (!rendered.add(key)) continue
        val room = rooms[key]
        val footprint = room?.footprint() ?: listOf(cell)
        var visibleFootprint = footprint.filter { data.visibleCellAt(it.x(), it.z()) != null }
        if (visibleFootprint.isEmpty()) visibleFootprint = listOf(cell)
        val minX = visibleFootprint.minOfOrNull { it.x() } ?: cell.x()
        val minZ = visibleFootprint.minOfOrNull { it.z() } ?: cell.z()
        val doneMiniboss = DungeonRoomOverlayStyle.minibossDoneCheckmark(cell.type(), room?.checkmark())
        val checkmark = doneMiniboss ?: checkmarkFor(cell, room)
        val roomText = roomLabel(cell, room)
        val decoration = DungeonRoomOverlayStyle.roomDecoration(
            settings.showCheckmarks.value() || doneMiniboss != null, checkmark, roomText)
        val maxX = visibleFootprint.maxOfOrNull { it.x() } ?: minX
        val maximumWidth = roomLabelMaximumWidth(minX, maxX, layout.cellSize, layout.cellGap, textScale)
        val label = decoration.label.orEmpty()
        val lines = if (label.isEmpty()) emptyList()
            else DungeonRoomMapLabel.wrap(label, maximumWidth) { textWidth(font, it) }
        val unknown = room == null || "Unknown".equals(room.name(), ignoreCase = true) ||
            cell.type() == DungeonMapGeometry.RoomType.UNKNOWN
        labels.add(RoomLabel(cell, room, visibleFootprint, minX, minZ, decoration.checkmark.orEmpty(), lines, unknown))
    }
    val cache = RoomLabelCache(data, font, layout.cellSize, layout.cellGap, textScale, options, labels.toList())
    cachedRoomLabels = cache
    return cache
}

internal fun DungeonRoomOverlayModule.drawPresentedText(
    graphics: GuiGraphicsExtractor,
    font: Font,
    text: Component,
    x: Float,
    y: Float,
    color: Int,
    preserveProfileStyle: Boolean,
) {
    if (!settings.useMcFontRenderer.value() && !preserveProfileStyle) {
        drawStyledText(graphics, font, text.string, x, y, color)
        return
    }
    // switched to the MC font: the raster glyph textures are no longer drawn, so free them now, not on disable
    if (settings.useMcFontRenderer.value() && rasterTextTextures.isNotEmpty()) clearRasterTextTextures()
    val shadow = DungeonRoomOverlayStyle.textShadow(settings.textShadowMode.value())
    val drawX = kotlin.math.round(x).toInt()
    val drawY = kotlin.math.round(y).toInt()
    when (shadow) {
        DungeonRoomOverlayStyle.TextShadow.NONE -> graphics.text(font, text, drawX, drawY, color, false)
        DungeonRoomOverlayStyle.TextShadow.DROP -> graphics.text(font, text, drawX, drawY, color, true)
        // Explicit component colors override draw tint; do not false-color profile text as an outline.
        DungeonRoomOverlayStyle.TextShadow.OUTLINE -> graphics.text(font, text, drawX, drawY, color, false)
    }
}

internal fun DungeonRoomOverlayModule.drawStyledText(
    graphics: GuiGraphicsExtractor,
    font: Font,
    text: String,
    x: Float,
    y: Float,
    color: Int,
) {
    drawStyledText(graphics, font, text, x, y, color,
        DungeonRoomOverlayStyle.textShadow(settings.textShadowMode.value()))
}

internal fun DungeonRoomOverlayModule.drawStyledText(
    graphics: GuiGraphicsExtractor,
    font: Font,
    text: String,
    x: Float,
    y: Float,
    color: Int,
    shadow: DungeonRoomOverlayStyle.TextShadow,
) {
    if (!settings.useMcFontRenderer.value() && drawRasterText(graphics, font, text, x, y, color, shadow)) return
    drawMinecraftText(graphics, font, text, x, y, color, shadow)
}

internal fun DungeonRoomOverlayModule.drawMinecraftText(
    graphics: GuiGraphicsExtractor,
    font: Font,
    text: String,
    x: Float,
    y: Float,
    color: Int,
    shadow: DungeonRoomOverlayStyle.TextShadow,
) {
    val textX = kotlin.math.round(x).toInt()
    val textY = kotlin.math.round(y).toInt()
    when (shadow) {
        DungeonRoomOverlayStyle.TextShadow.NONE -> graphics.text(font, text, textX, textY, color, false)
        DungeonRoomOverlayStyle.TextShadow.DROP -> graphics.text(font, text, textX, textY, color, true)
        DungeonRoomOverlayStyle.TextShadow.OUTLINE -> {
            graphics.text(font, text, textX - 1, textY, 0xD0000000.toInt(), false)
            graphics.text(font, text, textX + 1, textY, 0xD0000000.toInt(), false)
            graphics.text(font, text, textX, textY - 1, 0xD0000000.toInt(), false)
            graphics.text(font, text, textX, textY + 1, 0xD0000000.toInt(), false)
            graphics.text(font, text, textX, textY, color, false)
        }
    }
}

internal fun DungeonRoomOverlayModule.drawRasterText(
    graphics: GuiGraphicsExtractor,
    font: Font,
    text: String,
    x: Float,
    y: Float,
    color: Int,
    shadow: DungeonRoomOverlayStyle.TextShadow,
): Boolean {
    val raster = rasterText.get(text, color, font.lineHeight, rasterShadow(shadow)) ?: return false
    val texture = rasterTexture(raster) ?: return false
    graphics.blit(
        RenderPipelines.GUI_TEXTURED, texture.id,
        kotlin.math.round(x - raster.leftInset()).toInt(),
        kotlin.math.round(y - raster.topInset()).toInt(),
        0.0f, 0.0f, raster.drawWidth(), raster.drawHeight(),
        raster.imageWidth(), raster.imageHeight(), 0xFFFFFFFF.toInt(),
    )
    return true
}

internal fun DungeonRoomOverlayModule.rasterTexture(raster: DungeonRoomMapRasterText.RasterText): RasterTextTexture? {
    val client = Minecraft.getInstance()
    val textures = client.textureManager
    val cached = rasterTextTextures[raster.textureKey()]
    if (cached != null && textures.getTexture(cached.id) === cached.texture) return cached
    if (cached != null) {
        textures.release(cached.id)
        rasterTextTextures.remove(raster.textureKey())
        rasterTextureBytes -= cached.decodedBytes
    }
    val id = GeilerAddons.id("dungeon_map/text/" + raster.textureKey())
    val image = try {
        raster.openPng().use { input ->
            val loaded = NativeImage.read(input)
            if (loaded.width != raster.imageWidth() || loaded.height != raster.imageHeight()) {
                loaded.close()
                return null
            }
            val decodedBytes = loaded.width.toLong() * loaded.height * 4
            if (decodedBytes > MAX_ONE_RASTER_TEXTURE_BYTES || decodedBytes > MAX_RASTER_TEXTURE_BYTES) {
                loaded.close()
                return null
            }
            loaded
        }
    } catch (_: java.io.IOException) {
        return null
    } catch (_: RuntimeException) {
        return null
    }
    val decodedBytes = raster.imageWidth().toLong() * raster.imageHeight() * 4
    val dynamic = DynamicTexture({ "GeilerAddons dungeon map text" }, image)
    try {
        // Remove stale registration left behind if the texture manager reloaded between frames.
        textures.release(id)
        textures.register(id, dynamic)
    } catch (_: RuntimeException) {
        dynamic.close()
        return null
    }
    val created = RasterTextTexture(id, dynamic, decodedBytes)
    rasterTextTextures[raster.textureKey()] = created
    rasterTextureBytes += decodedBytes
    while (rasterTextTextures.size > MAX_RASTER_TEXT_TEXTURES ||
        rasterTextureBytes > MAX_RASTER_TEXTURE_BYTES) {
        val iterator = rasterTextTextures.entries.iterator()
        val removed = iterator.next().value
        textures.release(removed.id)
        iterator.remove()
        rasterTextureBytes -= removed.decodedBytes
    }
    return created
}

internal fun DungeonRoomOverlayModule.rasterShadow(shadow: DungeonRoomOverlayStyle.TextShadow): DungeonRoomMapRasterText.Shadow =
    when (shadow) {
        DungeonRoomOverlayStyle.TextShadow.NONE -> DungeonRoomMapRasterText.Shadow.NONE
        DungeonRoomOverlayStyle.TextShadow.DROP -> DungeonRoomMapRasterText.Shadow.DROP
        DungeonRoomOverlayStyle.TextShadow.OUTLINE -> DungeonRoomMapRasterText.Shadow.OUTLINE
    }

internal fun DungeonRoomOverlayModule.textWidth(font: Font, text: String): Int {
    if (settings.useMcFontRenderer.value()) return font.width(text)
    val width = rasterText.width(text, font.lineHeight)
    return if (width == 0 && text.isNotEmpty()) font.width(text) else width
}

internal fun DungeonRoomOverlayModule.textLineHeight(font: Font): Int =
    if (settings.useMcFontRenderer.value()) font.lineHeight else rasterText.lineHeight(font.lineHeight)
