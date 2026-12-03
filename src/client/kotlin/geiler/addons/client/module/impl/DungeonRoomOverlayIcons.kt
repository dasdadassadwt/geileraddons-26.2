package geiler.addons.client.module.impl

import geiler.addons.client.dungeon.*
import geiler.addons.client.dungeon.helpers.*
import geiler.addons.client.module.*
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.Companion.ICON_CROSS
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.Companion.ICON_GREEN
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.Companion.ICON_QUESTION
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.Companion.ICON_WHITE
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.Companion.MAP_DECORATION_FRAME
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.Companion.classColorArgb
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.Companion.leapHeldNamePlacement
import geiler.addons.client.module.impl.DungeonRoomOverlayModule.Companion.playerNameComponent
import java.util.Locale
import java.util.Optional
import kotlin.math.roundToInt
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.network.chat.Style
import net.minecraft.resources.Identifier

internal fun DungeonRoomOverlayModule.drawPlayers(
    graphics: GuiGraphicsExtractor,
    font: Font,
    state: DungeonRoomOverlayGeometry.Snapshot,
    layout: DungeonRoomOverlayLayout.Layout,
    gridX: Int,
    gridY: Int,
    preview: Boolean,
) {
    val textures: Map<String, Identifier> = if (preview) emptyMap() else playerSkinTextures
    val holdingLeap = preview || holdingSpiritLeap()
    var showNames = settings.showPlayerNames.value() || settings.showPlayerClasses.value()
    showNames = showNames && (!settings.playerNamesOnlyWhileLeap.value() || holdingLeap)
    for (player in state.players()) {
        val markerCenterX = gridX + ((player.x() + player.offsetX()) *
            (layout.cellSize + layout.cellGap)).toFloat()
        val markerCenterY = gridY + ((player.z() + player.offsetZ()) *
            (layout.cellSize + layout.cellGap)).toFloat()
        val cellLeft = gridX + player.x() * (layout.cellSize + layout.cellGap)
        val cellTop = gridY + player.z() * (layout.cellSize + layout.cellGap)
        val baseIcon = settings.playerHeadSize.intValue()
        val requestedSkin = if (settings.showPlayerHeads.value() &&
            (!player.localPlayer() || !settings.showSelfMarker.value() && settings.showOwnPlayerHead.value()))
            textures[player.name().lowercase(Locale.ROOT)] else null
        val iconScale = if (requestedSkin == null) settings.playerMarkerScale.value()
            else settings.playerHeadScale.value()
        val iconSize = (baseIcon * iconScale).roundToInt().coerceIn(0, layout.cellSize)
        val playerX = kotlin.math.round(markerCenterX - iconSize / 2.0f).toInt()
        val top = kotlin.math.round(markerCenterY - iconSize / 2.0f).toInt()
        val classColor = classColorArgb(player.dungeonClass())
        val skin = requestedSkin
        if (iconSize > 0) {
            val markerPose = graphics.pose()
            markerPose.pushMatrix()
            markerPose.translate(markerCenterX, markerCenterY)
            markerPose.rotate(DungeonRoomPlayerMarkerGeometry.facingRotationRadians(player.yawDegrees()))
            if (skin != null) {
                markerPose.translate(-iconSize / 2.0f, -iconSize / 2.0f)
                graphics.blit(RenderPipelines.GUI_TEXTURED, skin, 0, 0, 8.0f, 8.0f, iconSize, iconSize, 64, 64, 0xFFFFFFFF.toInt())
                graphics.blit(RenderPipelines.GUI_TEXTURED, skin, 0, 0, 40.0f, 8.0f, iconSize, iconSize, 64, 64, 0xFFFFFFFF.toInt())
            } else if (player.localPlayer()) {
                markerPose.scale(iconSize / 8.0f, iconSize / 8.0f)
                graphics.blit(
                    RenderPipelines.GUI_TEXTURED, MAP_DECORATION_FRAME, -2, -4,
                    DungeonRoomPlayerMarkerGeometry.MAP_DECORATION_U.toFloat(),
                    DungeonRoomPlayerMarkerGeometry.MAP_DECORATION_V.toFloat(),
                    DungeonRoomPlayerMarkerGeometry.MAP_DECORATION_WIDTH,
                    DungeonRoomPlayerMarkerGeometry.MAP_DECORATION_HEIGHT,
                    DungeonRoomPlayerMarkerGeometry.MAP_DECORATION_TEXTURE_SIZE,
                    DungeonRoomPlayerMarkerGeometry.MAP_DECORATION_TEXTURE_SIZE,
                    settings.localPlayerColor.argb(),
                )
            } else {
                markerPose.translate(-iconSize / 2.0f, -iconSize / 2.0f)
                val color = if (settings.playerMarkersUseClassColors.value() &&
                    player.dungeonClass().isNotBlank()) classColor else settings.playerColor.argb()
                graphics.fill(0, 0, iconSize, iconSize, color)
                val presentedName = playerNameComponent(player.name(), color).string
                val initial = firstCodePoint(presentedName).uppercase(Locale.ROOT)
                drawStyledText(
                    graphics, font, initial,
                    maxOf(0, (iconSize - textWidth(font, initial)) / 2).toFloat(),
                    maxOf(0, (iconSize - textLineHeight(font)) / 2).toFloat(),
                    0xFFFFFFFF.toInt(), DungeonRoomOverlayStyle.TextShadow.NONE,
                )
            }
            markerPose.popMatrix()
            if (settings.playerMarkersUseClassColors.value() && player.dungeonClass().isNotBlank())
                border(graphics, playerX, top, iconSize, classColor)
        }
        if (showNames && !holdingLeap) {
            val scale = settings.playerNamesScale.value()
            val pose = graphics.pose()
            val className = if (settings.showPlayerClasses.value()) player.dungeonClass() else ""
            val textColor = if (settings.playerNamesUseClassColors.value() &&
                player.dungeonClass().isNotBlank()) classColor else settings.playerNameColor.argb()
            val presentedName = if (settings.showPlayerNames.value())
                playerNameComponent(player.name(), textColor) else Component.empty()
            val label = when {
                settings.playerClassNameOnly.value() && className.isNotBlank() -> Component.literal(className)
                presentedName.string.isBlank() -> Component.literal(className)
                className.isBlank() -> presentedName
                else -> Component.empty().append(presentedName).append(Component.literal(" (" + className + ")"))
            }
            if (label.string.isBlank()) continue
            val fittedLabel = fitPresentedComponent(font, label, maxOf(1, (layout.cellSize / scale).roundToInt()))
            val labelIncludesPlayerName = settings.showPlayerNames.value() &&
                (!settings.playerClassNameOnly.value() || className.isBlank())
            val preserveProfileStyle = labelIncludesPlayerName &&
                PlayerPresentationModule.hasEnabledNameStyle(player.name())
            val labelWidth = (if (preserveProfileStyle) font.width(fittedLabel) else textWidth(font, fittedLabel.string)) * scale
            pose.pushMatrix()
            pose.translate(
                cellLeft + maxOf(0.0f, (layout.cellSize - labelWidth) / 2),
                (cellTop + minOf(layout.cellSize - textLineHeight(font), iconSize)).toFloat(),
            )
            pose.scale(scale, scale)
            drawPresentedText(graphics, font, fittedLabel, 0f, 0f, textColor, preserveProfileStyle)
            pose.popMatrix()
        }
    }
}

internal fun DungeonRoomOverlayModule.drawLeapHeldPlayerNames(
    graphics: GuiGraphicsExtractor,
    font: Font,
    state: DungeonRoomOverlayGeometry.Snapshot,
    layout: DungeonRoomOverlayLayout.Layout,
    gridX: Int,
    gridY: Int,
    preview: Boolean,
    rotated: Boolean,
    pivot: FloatArray?,
    rotationRadians: Float,
) {
    val holdingLeap = preview || holdingSpiritLeap()
    if (!holdingLeap || !settings.showPlayerNames.value() && !settings.showPlayerClasses.value()) return
    val textures: Map<String, Identifier> = if (preview) emptyMap() else playerSkinTextures
    for (player in state.players()) {
        val classColor = classColorArgb(player.dungeonClass())
        val textColor = if (settings.playerNamesUseClassColors.value() &&
            player.dungeonClass().isNotBlank()) classColor else settings.playerNameColor.argb()
        val label = playerNameComponent(player.name(), textColor)
        if (label.string.isBlank()) continue
        val preserveProfileStyle = PlayerPresentationModule.hasEnabledNameStyle(player.name())
        val measuredTextWidth = if (preserveProfileStyle) font.width(label).toFloat()
            else textWidth(font, label.string).toFloat()
        var scale = settings.playerNamesScale.value()
        if (!scale.isFinite() || scale <= 0.0f) scale = 1.0f
        var centerX = gridX + ((player.x() + player.offsetX()) *
            (layout.cellSize + layout.cellGap)).toFloat()
        var centerY = gridY + ((player.z() + player.offsetZ()) *
            (layout.cellSize + layout.cellGap)).toFloat()
        if (rotated && pivot != null) {
            val dx = centerX - pivot[0]
            val dy = centerY - pivot[1]
            val cos = kotlin.math.cos(rotationRadians)
            val sin = kotlin.math.sin(rotationRadians)
            centerX = pivot[0] + cos * dx - sin * dy
            centerY = pivot[1] + sin * dx + cos * dy
        }
        val requestedSkin = if (settings.showPlayerHeads.value() &&
            (!player.localPlayer() || !settings.showSelfMarker.value() && settings.showOwnPlayerHead.value()))
            textures[player.name().lowercase(Locale.ROOT)] else null
        val iconScale = if (requestedSkin == null) settings.playerMarkerScale.value()
            else settings.playerHeadScale.value()
        val iconSize = (settings.playerHeadSize.intValue() * iconScale).roundToInt()
            .coerceIn(0, layout.cellSize)
        val placement = leapHeldNamePlacement(
            centerX, centerY + iconSize / 2.0f + 1.0f, measuredTextWidth,
            textLineHeight(font).toFloat(), scale, layout.width, layout.height,
        )
        if (placement[2] <= 0.0f) continue
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(placement[0], placement[1])
        pose.scale(placement[2], placement[2])
        drawPresentedText(graphics, font, label, 0f, 0f, textColor, preserveProfileStyle)
        pose.popMatrix()
    }
}

internal fun DungeonRoomOverlayModule.drawCellText(
    graphics: GuiGraphicsExtractor,
    font: Font,
    lines: List<String>,
    footprint: List<DungeonRoomOverlayGeometry.Cell>,
    layout: DungeonRoomOverlayLayout.Layout,
    gridX: Int,
    gridY: Int,
    color: Int,
) {
    if (lines.isEmpty()) return
    val minZ = footprint.minOfOrNull { it.z() } ?: 0
    val maxZ = footprint.maxOfOrNull { it.z() } ?: minZ
    val roomHeight = (maxZ - minZ + 1) * layout.cellSize + (maxZ - minZ) * layout.cellGap
    val requestedScale = settings.roomTextScale.value()
    val heightScale = roomHeight / maxOf(1, lines.size * textLineHeight(font)).toFloat()
    val textScale = maxOf(0.05f, minOf(requestedScale, heightScale))
    val lineHeight = textLineHeight(font) * textScale
    val textHeight = lineHeight * lines.size
    val anchor = DungeonRoomOverlayStyle.alignmentAnchor(footprint, settings.roomTextAlignment.value())
    val centerX = gridX + (anchor.x() * (layout.cellSize + layout.cellGap)).toFloat() +
        layout.cellSize / 2.0f
    val centerY = gridY + (anchor.z() * (layout.cellSize + layout.cellGap)).toFloat() +
        layout.cellSize / 2.0f
    val textY = centerY - textHeight / 2.0f
    val pose = graphics.pose()
    pose.pushMatrix()
    pose.scale(textScale, textScale)
    for ((index, line) in lines.withIndex()) {
        val textX = centerX - textWidth(font, line) * textScale / 2.0f
        pose.pushMatrix()
        pose.translate(textX / textScale, textY / textScale + index * textLineHeight(font))
        drawStyledText(graphics, font, line, 0f, 0f, color)
        pose.popMatrix()
    }
    pose.popMatrix()
}

internal fun DungeonRoomOverlayModule.checkmarkFor(
    cell: DungeonRoomOverlayGeometry.Cell?,
    room: DungeonRoomOverlayGeometry.Room?,
): String {
    if (cell == null || !settings.showCheckmarks.value()) return ""
    if (room == null ||
        cell.type() == DungeonMapGeometry.RoomType.FAIRY && !settings.showFairyCheckmark.value() ||
        settings.checkmarkOnlyWhenGreen.value() && room.checkmark() != "GREEN") return ""
    if (settings.roomText.value() == "Room Secrets" && room.maxSecrets() == 0 &&
        !settings.checkmarkIfNoSecrets.value()) return ""
    if (settings.hideCheckmarkWithName.value() && visibleRoomName(cell, room).isNotEmpty()) return ""
    return checkmarkIcon(room.checkmark())
}

internal fun DungeonRoomOverlayModule.visibleRoomName(
    cell: DungeonRoomOverlayGeometry.Cell,
    room: DungeonRoomOverlayGeometry.Room?,
): String {
    // roomLabel never draws a name on these, so their checkmark must not be hidden "behind" one (M-40)
    if (cell.type() == DungeonMapGeometry.RoomType.FAIRY ||
        cell.type() == DungeonMapGeometry.RoomType.ENTRANCE ||
        cell.type() == DungeonMapGeometry.RoomType.BLOOD) return ""
    var name = if (room == null || room.name() == "Unknown") "" else room.name()
    if (settings.skipCommonRoomNames.value() && (name == "Entrance" || name == "Fairy" || name == "Blood")) name = ""
    if (settings.skipYellowRoomName.value() && name.equals("Yellow", ignoreCase = true)) name = ""
    if (cell.type() == DungeonMapGeometry.RoomType.PUZZLE && !settings.showPuzzleName.value()) name = ""
    return name
}

internal fun DungeonRoomOverlayModule.roomTextColor(
    cell: DungeonRoomOverlayGeometry.Cell,
    room: DungeonRoomOverlayGeometry.Room?,
): Int = DungeonRoomOverlayStyle.roomTextColor(
    cell.visibility(), room?.checkmark() ?: "", settings.roomTextColorEnabled.value(),
    settings.textColor.argb(), settings.unopenedTextColor.argb(),
)

internal fun DungeonRoomOverlayModule.checkmarkIcon(checkmark: String?): String =
    if (checkmark == "GREEN" || checkmark == "WHITE" || checkmark == "RED") checkmark else ""

internal fun DungeonRoomOverlayModule.drawSmallCheckmark(
    graphics: GuiGraphicsExtractor,
    checkmark: String,
    left: Int,
    top: Int,
    cellSize: Int,
) {
    val texture = when (checkmark) {
        "GREEN" -> ICON_GREEN
        "WHITE" -> ICON_WHITE
        "RED" -> ICON_CROSS
        else -> null
    }
    if (texture == null || settings.roomIconSize.value() <= 0.0f) return
    val iconSize = maxOf(2, minOf(cellSize / 3,
        (cellSize / 3.0f * settings.roomIconSize.value()).roundToInt()))
    drawStyledIcon(graphics, fontForIcons(), checkmark, texture, left + cellSize - iconSize - 1, top + 1, iconSize)
}

internal fun DungeonRoomOverlayModule.drawCheckmark(
    graphics: GuiGraphicsExtractor,
    checkmark: String,
    left: Int,
    top: Int,
    cellSize: Int,
) {
    val texture = when (checkmark) {
        "GREEN" -> ICON_GREEN
        "WHITE" -> ICON_WHITE
        "RED" -> ICON_CROSS
        "QUESTION_MARK" -> ICON_QUESTION
        else -> null
    }
    if (texture == null) return
    val iconSize = minOf(cellSize - 4, (minOf(cellSize, 12) * settings.roomIconSize.value()).roundToInt())
    if (iconSize <= 0) return
    val inset = maxOf(2, (cellSize - iconSize) / 2)
    drawStyledIcon(graphics, fontForIcons(), checkmark, texture, left + inset, top + inset, iconSize)
}

internal fun DungeonRoomOverlayModule.drawCheckmark(
    graphics: GuiGraphicsExtractor,
    checkmark: String,
    footprint: List<DungeonRoomOverlayGeometry.Cell>,
    gridX: Int,
    gridY: Int,
    layout: DungeonRoomOverlayLayout.Layout,
) {
    val texture = when (checkmark) {
        "GREEN" -> ICON_GREEN
        "WHITE" -> ICON_WHITE
        "RED" -> ICON_CROSS
        "QUESTION_MARK" -> ICON_QUESTION
        else -> null
    }
    if (texture == null) return
    val iconSize = minOf(
        layout.cellSize - 2,
        (minOf(layout.cellSize, 12) * settings.roomIconSize.value()).roundToInt(),
    )
    if (iconSize <= 0) return
    val anchor = DungeonRoomOverlayStyle.alignmentAnchor(footprint, settings.roomIconAlignment.value())
    val centerX = gridX + (anchor.x() * (layout.cellSize + layout.cellGap)).roundToInt() +
        layout.cellSize / 2
    val centerY = gridY + (anchor.z() * (layout.cellSize + layout.cellGap)).roundToInt() +
        layout.cellSize / 2
    drawStyledIcon(graphics, fontForIcons(), checkmark, texture,
        centerX - iconSize / 2, centerY - iconSize / 2, iconSize)
}

internal fun DungeonRoomOverlayModule.fontForIcons(): Font = Minecraft.getInstance().font

internal fun DungeonRoomOverlayModule.drawStyledIcon(
    graphics: GuiGraphicsExtractor,
    font: Font,
    mark: String,
    texture: Identifier,
    x: Int,
    y: Int,
    size: Int,
) {
    val style = DungeonRoomOverlayStyle.iconStyle(settings.iconStyle.value())
    if (style == DungeonRoomOverlayStyle.IconStyle.ILLEGAL_MAP) {
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(x.toFloat(), y.toFloat())
        pose.scale(size / 10.0f, size / 10.0f)
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture, 0, 0, 0.0f, 0.0f, 10, 10, 10, 10)
        pose.popMatrix()
        return
    }
    var color = when (mark) {
        "GREEN" -> 0xFF55FF55.toInt()
        "WHITE" -> 0xFFFFFFFF.toInt()
        "RED" -> 0xFFFF5555.toInt()
        else -> 0xFFFFFF55.toInt()
    }
    var thickness: Int = if (style == DungeonRoomOverlayStyle.IconStyle.VANILLA_OLD)
        maxOf(2, size / 4) else maxOf(1, size / 7)
    if (style == DungeonRoomOverlayStyle.IconStyle.NEU) {
        drawIconDisc(graphics, x + size / 2, y + size / 2, maxOf(3, size / 2), 0xD0202020.toInt())
        color = when (mark) {
            "GREEN" -> 0xFF00E676.toInt()
            "WHITE" -> 0xFFF5F5F5.toInt()
            "RED" -> 0xFFFF5252.toInt()
            else -> 0xFFFFD740.toInt()
        }
        thickness = maxOf(1, size / 6)
    }
    drawStatusPixelGlyph(graphics, mark, x, y, size, color, thickness)
}

internal fun DungeonRoomOverlayModule.drawIconDisc(graphics: GuiGraphicsExtractor, centerX: Int, centerY: Int, radius: Int, color: Int) {
    for (row in -radius..radius) {
        val half = kotlin.math.floor(kotlin.math.sqrt(maxOf(0, radius * radius - row * row).toDouble())).toInt()
        graphics.fill(centerX - half, centerY + row, centerX + half + 1, centerY + row + 1, color)
    }
}

internal fun DungeonRoomOverlayModule.drawStatusPixelGlyph(
    graphics: GuiGraphicsExtractor,
    mark: String,
    x: Int,
    y: Int,
    size: Int,
    color: Int,
    thickness: Int,
) {
    val unit = maxOf(1, size / 10)
    val span = size - unit * 2
    if (mark == "GREEN" || mark == "WHITE") {
        fillDiagonal(graphics, x + unit, y + size / 2, thickness, color, 3, 1)
        fillDiagonal(graphics, x + size / 2, y + size * 2 / 3, thickness, color, 5, -1)
    } else if (mark == "RED") {
        for (i in 0 until span) {
            graphics.fill(x + unit + i, y + unit + i, x + unit + i + thickness, y + unit + i + thickness, color)
            graphics.fill(x + size - unit - i - thickness, y + unit + i,
                x + size - unit - i, y + unit + i + thickness, color)
        }
    } else {
        val mid = x + size / 2
        graphics.fill(mid - size / 4, y + unit, mid + size / 4 + 1, y + unit + thickness, color)
        graphics.fill(mid + size / 4 - thickness + 1, y + unit, mid + size / 4 + 1,
            y + size / 2, color)
        graphics.fill(mid - thickness / 2, y + size / 2 - unit, mid + (thickness + 1) / 2,
            y + size * 2 / 3, color)
        graphics.fill(mid - thickness / 2, y + size - unit * 2, mid + (thickness + 1) / 2,
            y + size - unit, color)
    }
}

internal fun DungeonRoomOverlayModule.fillDiagonal(
    graphics: GuiGraphicsExtractor,
    startX: Int,
    startY: Int,
    thickness: Int,
    color: Int,
    steps: Int,
    direction: Int,
) {
    for (step in 0 until steps) {
        val px = startX + step * maxOf(1, thickness - 1)
        val py = startY + step * direction * maxOf(1, thickness - 1)
        graphics.fill(px, py, px + thickness, py + thickness, color)
    }
}

internal fun DungeonRoomOverlayModule.holdingSpiritLeap(): Boolean {
    val client = Minecraft.getInstance()
    val player = client.player ?: return false
    return geiler.addons.client.utility.SkyblockItems.realName(player.mainHandItem).lowercase(Locale.ROOT).contains("leap")
}

internal fun DungeonRoomOverlayModule.layout(font: Font): DungeonRoomOverlayLayout.Layout =
    DungeonRoomOverlayLayout.calculate(
        settings.roomSize.intValue(), settings.roomGap.intValue(), settings.mapPadding.intValue(),
    )

internal fun DungeonRoomOverlayModule.roomColors(): DungeonRoomOverlayStyle.RoomColors =
    DungeonRoomOverlayStyle.RoomColors(
        settings.roomColor.argb(), settings.puzzleColor.argb(), settings.trapColor.argb(),
        settings.minibossColor.argb(), settings.entranceColor.argb(), settings.fairyColor.argb(),
        settings.bloodRoomColor.argb(), settings.unknownRoomColor.argb(), settings.rareRoomColor.argb(),
        settings.championRoomColor.argb(),
    )

internal fun DungeonRoomOverlayModule.doorColors(): DungeonRoomOverlayStyle.DoorColors =
    DungeonRoomOverlayStyle.DoorColors(
        settings.normalDoorColor.argb(), settings.glassDoorColor.argb(), settings.startDoorColor.argb(),
        settings.witherDoorColor.argb(), settings.bloodDoorColor.argb(), settings.fairyDoorColor.argb(),
        settings.unknownDoorColor.argb(),
    )

internal fun DungeonRoomOverlayModule.exitColor(
    exit: DungeonRoomOverlayGeometry.ExitMarker,
    data: DungeonRoomOverlayRenderCache.Data,
    colors: DungeonRoomOverlayStyle.RoomColors,
): Int {
    if (exit.kind() != DungeonRoomOverlayGeometry.DoorKind.NORMAL ||
        !settings.normalDoorDynamicColor.value()) return DungeonRoomOverlayStyle.doorColor(exit.kind(), doorColors())
    val from = exit.cell() ?: return settings.normalDoorColor.argb()
    val direction = exit.direction() ?: return settings.normalDoorColor.argb()
    val to = neighbor(from, direction)
    val first = data.cellAt(from.x(), from.z())
    val second = data.cellAt(to.x(), to.z())
    if (first != null && first.visibility() == DungeonRoomOverlayGeometry.RoomVisibility.VERIFIED_UNOPENED ||
        second != null && second.visibility() == DungeonRoomOverlayGeometry.RoomVisibility.VERIFIED_UNOPENED)
        return settings.unopenedRoomColor.argb()
    return DungeonRoomOverlayStyle.dynamicDoorColor(
        first?.type() ?: DungeonMapGeometry.RoomType.UNKNOWN,
        second?.type() ?: DungeonMapGeometry.RoomType.UNKNOWN,
        colors, settings.normalDoorColor.argb(),
    )
}

internal fun DungeonRoomOverlayModule.fitPresentedComponent(font: Font, source: Component, maximumWidth: Int): Component {
    val original = source.string
    val fitted = fit(font, original, maximumWidth)
    if (fitted == original) return source
    val hasEllipsis = fitted.endsWith("…")
    val keepCodePoints = fitted.codePointCount(0, fitted.length) - if (hasEllipsis) 1 else 0
    if (keepCodePoints <= 0) return if (hasEllipsis)
        Component.literal("…").withStyle(source.style) else Component.empty()
    return rebuildPresentedPrefix(source, keepCodePoints, hasEllipsis)
}

internal fun DungeonRoomOverlayModule.rebuildPresentedPrefix(source: Component, keepCodePoints: Int, ellipsis: Boolean): Component {
    val result: MutableComponent = Component.empty()
    val remaining = intArrayOf(keepCodePoints)
    val lastStyle = arrayOf(source.style)
    source.visit({ style, text ->
        if (remaining[0] <= 0 || text.isEmpty()) {
            Optional.empty<Void>()
        } else {
            val codePoints = minOf(remaining[0], text.codePointCount(0, text.length))
            val end = text.offsetByCodePoints(0, codePoints)
            result.append(Component.literal(text.substring(0, end)).withStyle(style))
            remaining[0] -= codePoints
            lastStyle[0] = style
            Optional.empty<Void>()
        }
    }, Style.EMPTY)
    if (ellipsis) result.append(Component.literal("…").withStyle(lastStyle[0]))
    return result
}

internal fun DungeonRoomOverlayModule.firstCodePoint(text: String?): String {
    if (text.isNullOrEmpty()) return "?"
    return text.substring(0, text.offsetByCodePoints(0, 1))
}

internal fun DungeonRoomOverlayModule.border(graphics: GuiGraphicsExtractor, x: Int, y: Int, size: Int, color: Int) {
    graphics.fill(x, y, x + size, y + 1, color)
    graphics.fill(x, y + size - 1, x + size, y + size, color)
    graphics.fill(x, y, x + 1, y + size, color)
    graphics.fill(x + size - 1, y, x + size, y + size, color)
}

internal fun DungeonRoomOverlayModule.drawOuterOutline(graphics: GuiGraphicsExtractor, xMax: Int, yMax: Int, width: Int, color: Int) {
    for (i in 0 until width) {
        graphics.fill(i, i, xMax - i, i + 1, color)
        graphics.fill(i, yMax - 1 - i, xMax - i, yMax - i, color)
        graphics.fill(i, i, i + 1, yMax - i, color)
        graphics.fill(xMax - 1 - i, i, xMax - i, yMax - i, color)
    }
}

internal fun DungeonRoomOverlayModule.neighbor(
    cell: DungeonRoomOverlayGeometry.Cell,
    direction: DungeonRoomOverlayGeometry.Direction,
): DungeonRoomOverlayGeometry.Cell = when (direction) {
    DungeonRoomOverlayGeometry.Direction.NORTH ->
        DungeonRoomOverlayGeometry.Cell.of(cell.x(), cell.z() - 1, null, null)
    DungeonRoomOverlayGeometry.Direction.EAST ->
        DungeonRoomOverlayGeometry.Cell.of(cell.x() + 1, cell.z(), null, null)
    DungeonRoomOverlayGeometry.Direction.SOUTH ->
        DungeonRoomOverlayGeometry.Cell.of(cell.x(), cell.z() + 1, null, null)
    DungeonRoomOverlayGeometry.Direction.WEST ->
        DungeonRoomOverlayGeometry.Cell.of(cell.x() - 1, cell.z(), null, null)
}

internal fun DungeonRoomOverlayModule.fit(font: Font, text: String, requestedMaximumWidth: Int): String {
    val maximumWidth = maxOf(0, requestedMaximumWidth)
    if (textWidth(font, text) <= maximumWidth) return text
    val ellipsis = "…"
    val availableWidth = maximumWidth - textWidth(font, ellipsis)
    if (availableWidth < 0) return ""
    var codePoints = text.codePointCount(0, text.length)
    while (codePoints > 0) {
        val end = text.offsetByCodePoints(0, codePoints)
        if (textWidth(font, text.substring(0, end)) <= availableWidth)
            return text.substring(0, end) + ellipsis
        codePoints--
    }
    return ellipsis
}

internal fun DungeonRoomOverlayModule.isPartialCoreRoom(room: DungeonRoomOverlayGeometry.Room?): Boolean =
    room != null && isPartialCoreRoomId(room.id())

internal fun DungeonRoomOverlayModule.isPartialCoreRoomId(roomId: String?): Boolean =
    roomId != null && roomId.startsWith("partial-core:")

internal fun DungeonRoomOverlayModule.shouldShowSecretCount(
    cell: DungeonRoomOverlayGeometry.Cell?,
    room: DungeonRoomOverlayGeometry.Room?,
    showSecrets: Boolean,
    skipOneSecret: Boolean,
    bossPhase: Boolean,
): Boolean {
    val puzzleRoom = isPuzzleRoom(cell, room)
    val maximum = room?.maxSecrets() ?: 0
    return showSecrets && !puzzleRoom && !bossPhase && !(skipOneSecret && maximum == 1)
}

internal fun DungeonRoomOverlayModule.isPuzzleRoom(
    cell: DungeonRoomOverlayGeometry.Cell?,
    room: DungeonRoomOverlayGeometry.Room?,
): Boolean =
    cell?.type() == DungeonMapGeometry.RoomType.PUZZLE ||
        room?.type() == DungeonMapGeometry.RoomType.PUZZLE

internal fun DungeonRoomOverlayModule.isYellowRoom(
    cell: DungeonRoomOverlayGeometry.Cell?,
    room: DungeonRoomOverlayGeometry.Room?,
): Boolean =
    cell?.type() == DungeonMapGeometry.RoomType.CHAMPION ||
        room != null && (room.type() == DungeonMapGeometry.RoomType.CHAMPION ||
            room.name().equals("Yellow", ignoreCase = true))
