package geiler.addons.client.gui

import com.mojang.blaze3d.platform.InputConstants
import geiler.addons.client.config.ClickGuiState
import geiler.addons.client.gui.ClickGuiScreen.CategoryEntry
import geiler.addons.client.gui.ClickGuiScreen.Companion.LINE_HEIGHT
import geiler.addons.client.gui.ClickGuiScreen.Companion.MODULE_TEXT_SCALE
import geiler.addons.client.gui.ClickGuiScreen.Companion.SCROLLBAR_WIDTH
import geiler.addons.client.gui.ClickGuiScreen.Companion.TEXT_HEIGHT
import geiler.addons.client.gui.ClickGuiScreen.Companion.VALUE_GUTTER
import geiler.addons.client.gui.ClickGuiScreen.Companion.elapsedMillis
import geiler.addons.client.gui.ClickGuiScreen.Companion.lerp
import geiler.addons.client.gui.ClickGuiScreen.Companion.textFit
import geiler.addons.client.gui.ClickGuiScreen.Rect
import geiler.addons.client.gui.ClickGuiScreen.RowTransition
import geiler.addons.client.gui.ClickGuiScreen.SettingsLayoutCache
import geiler.addons.client.gui.ClickGuiScreen.SettingsLayoutTransition
import geiler.addons.client.gui.ClickGuiScreen.ViewState
import geiler.addons.client.gui.ClickGuiSettingsLayout.GROUP_INDENT
import geiler.addons.client.gui.ClickGuiSettingsLayout.PADDING
import geiler.addons.client.gui.ClickGuiSettingsLayout.ROW_HEIGHT
import geiler.addons.client.gui.ClickGuiSettingsLayout.SWITCH_HEIGHT
import geiler.addons.client.gui.ClickGuiSettingsLayout.SWITCH_WIDTH
import geiler.addons.client.gui.ClickGuiSettingsLayout.pickerHeight
import geiler.addons.client.gui.ClickGuiSettingsLayout.previewHeight
import geiler.addons.client.gui.ClickGuiTextEditing.selection
import geiler.addons.client.gui.GuiTheme.BORDER
import geiler.addons.client.gui.GuiTheme.CARD_BG
import geiler.addons.client.gui.GuiTheme.CARD_BORDER
import geiler.addons.client.gui.GuiTheme.CATEGORY_HOVER
import geiler.addons.client.gui.GuiTheme.PANEL_HIGHLIGHT
import geiler.addons.client.gui.GuiTheme.RADIUS_SMALL
import geiler.addons.client.gui.GuiTheme.SCROLLBAR
import geiler.addons.client.gui.GuiTheme.SLIDER_FILL
import geiler.addons.client.gui.GuiTheme.SLIDER_TRACK
import geiler.addons.client.gui.GuiTheme.TEXT_PRIMARY
import geiler.addons.client.gui.GuiTheme.TEXT_SECONDARY
import geiler.addons.client.module.ReorderableSettings
import geiler.addons.client.gui.GuiTheme.lerpColor
import geiler.addons.client.gui.GuiTheme.roundedRect
import geiler.addons.client.gui.GuiTheme.roundedRectBordered
import geiler.addons.client.gui.GuiTheme.roundedRectOutline
import geiler.addons.client.gui.GuiTheme.withOpacity
import geiler.addons.client.hud.HudManager
import geiler.addons.client.module.ColorSetting
import geiler.addons.client.module.DebugState
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleManager
import geiler.addons.client.module.ModuleRisk
import geiler.addons.client.module.Risk
import geiler.addons.client.module.ModulePreview
import java.util.ArrayList
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor

internal fun ClickGuiScreen.renderSettingsView(
    graphics: GuiGraphicsExtractor,
    font: Font,
    mouseX: Int,
    mouseY: Int,
    x: Int,
    y: Int,
    module: Module,
    scroll: Double,
    expandedColor: ColorSetting?,
    hoverable: Boolean,
    now: Long,
    motion: ClickGuiMotion,
) {
    // Flat header: the whole row is the back button; it only gains a tint on hover.
    val headerSurface = settingsHeaderSurfaceRect(x, y)
    val backHovered = hoverable && settingsBackRect(x, y).contains(mouseX, mouseY)
    if (backHovered) {
        roundedRect(graphics, headerSurface.x, headerSurface.y, headerSurface.w, headerSurface.h, componentRadius(), CATEGORY_HOVER)
    }
    graphics.text(
        font, textFit(font, "‹  " + module.name(), maxOf(1, headerSurface.w - 16)), headerSurface.x + PADDING,
        headerSurface.y + (headerSurface.h - TEXT_HEIGHT) / 2, if (backHovered) SLIDER_FILL else TEXT_PRIMARY, false,
    )
    val risk = module.risk()
    if (risk != Risk.NONE) {
        val badgeX = headerSurface.x + headerSurface.w - RiskBadge.WIDTH - PADDING
        val badgeY = headerSurface.y + (headerSurface.h - RiskBadge.HEIGHT) / 2
        RiskBadge.draw(graphics, badgeX, badgeY, risk)
        if (hoverable && RiskBadge.contains(badgeX, badgeY, mouseX, mouseY)) {
            tooltipWrapped(graphics, font, ModuleRisk.note(risk), mouseX, mouseY)
        }
    }
    val viewport = settingsViewport(x, y)
    val insideViewport = hoverable && viewport.contains(mouseX, mouseY)
    val rows = settingsRows(module, x, y, scroll, expandedColor)
    val appliedScroll = settingsAppliedScroll(module, viewport, scroll, expandedColor, x)
    graphics.enableScissor(viewport.x, viewport.y, viewport.x + viewport.w, viewport.y + viewport.h)
    renderPreview(graphics, font, module, viewport, appliedScroll)
    val layoutTransition = settingsLayoutTransition
    if (layoutTransition != null && layoutTransition.module === module && transitionFrom == null) {
        renderSettingsLayoutTransition(graphics, font, mouseX, mouseY, layoutTransition, viewport,
            settingsLayoutProgress(now, motion), now, motion)
    } else {
        renderSettingRows(graphics, font, mouseX, mouseY, rows, viewport, module, insideViewport, now, motion)
    }
    graphics.disableScissor()
    renderScrollbar(graphics, viewport, settingsContentHeight(module, x, expandedColor), Math.round(scroll).toInt())
}

internal fun ClickGuiScreen.renderSettingRows(
    graphics: GuiGraphicsExtractor,
    font: Font,
    mouseX: Int,
    mouseY: Int,
    rows: List<Row>,
    viewport: Rect,
    module: Module,
    hoverable: Boolean,
    now: Long,
    motion: ClickGuiMotion,
) {
    for (row in rows) {
        if (intersection(viewport, row.getBounds()) == null) continue
        renderSettingRow(graphics, font, mouseX, mouseY, row, module, hoverable, now, motion)
    }
}

internal fun ClickGuiScreen.renderSettingsLayoutTransition(
    graphics: GuiGraphicsExtractor,
    font: Font,
    mouseX: Int,
    mouseY: Int,
    transition: SettingsLayoutTransition,
    viewport: Rect,
    progress: Float,
    now: Long,
    motion: ClickGuiMotion,
) {
    val rows = ArrayList(transition.rows)
    rows.sortWith(compareBy<RowTransition> { transitionBounds(it, progress).y }.thenBy { it.order })
    for (row in rows) {
        val bounds = transitionBounds(row, progress)
        if (intersection(viewport, bounds) == null) continue
        val rendered = withBounds(transitionSource(row, progress), bounds)
        val reveal = transitionReveal(row, transition, progress)
        if (reveal == null) {
            renderSettingRow(graphics, font, mouseX, mouseY, rendered, transition.module, false, now, motion)
            continue
        }
        val clip = intersection(viewport, reveal)
        if (clip == null || clip.w <= 0 || clip.h <= 0) continue
        graphics.enableScissor(clip.x, clip.y, clip.x + clip.w, clip.y + clip.h)
        renderSettingRow(graphics, font, mouseX, mouseY, rendered, transition.module, false, now, motion)
        graphics.disableScissor()
    }
}

internal fun ClickGuiScreen.renderSettingRow(
    graphics: GuiGraphicsExtractor,
    font: Font,
    mouseX: Int,
    mouseY: Int,
    row: Row,
    module: Module,
    hoverable: Boolean,
    now: Long,
    motion: ClickGuiMotion,
) {
    when (row) {
        is GroupRow -> renderGroupRow(graphics, font, mouseX, mouseY, row, module, hoverable, now, motion)
        is PreviewRow -> renderPreview(graphics, font, row.preview, row.bounds)
        is ColorRow -> renderColorRow(graphics, font, mouseX, mouseY, row, hoverable, now, motion)
        is NumberRow -> renderNumberRow(graphics, font, row, now, motion)
        is RangeRow -> renderRangeRow(graphics, font, row, now, motion)
        is ToggleRow -> renderToggleRow(graphics, font, mouseX, mouseY, row, hoverable, now, motion)
        is ChoiceRow -> renderChoiceRow(graphics, font, mouseX, mouseY, row, hoverable, now, motion)
        is TextRow -> renderTextRow(graphics, font, row, now, motion)
        is ActionRow -> renderActionRow(graphics, font, mouseX, mouseY, row, hoverable, now, motion)
    }
}

internal fun ClickGuiScreen.transitionSource(transition: RowTransition, progress: Float): Row {
    val from = transition.from
    val to = transition.to
    return when {
        from == null -> to!!
        to == null -> from
        progress < 0.5f -> from
        else -> to
    }
}

internal fun ClickGuiScreen.transitionBounds(transition: RowTransition, progress: Float): Rect {
    val from = transition.from?.getBounds() ?: transition.to!!.getBounds()
    val to = transition.to?.getBounds() ?: transition.from!!.getBounds()
    return Rect(
        Math.round(lerp(from.x, to.x, progress)), Math.round(lerp(from.y, to.y, progress)),
        maxOf(1, Math.round(lerp(from.w, to.w, progress))), maxOf(1, Math.round(lerp(from.h, to.h, progress))),
    )
}

internal fun ClickGuiScreen.transitionReveal(row: RowTransition, transition: SettingsLayoutTransition, progress: Float): Rect? {
    if (row.from != null && row.to == null && transition.fromReveal != null) {
        val bounds = transition.fromReveal
        return Rect(bounds.x, bounds.y, bounds.w, maxOf(0, Math.round(bounds.h * (1.0f - progress))))
    }
    if (row.from == null && row.to != null && transition.toReveal != null) {
        val bounds = transition.toReveal
        return Rect(bounds.x, bounds.y, bounds.w, maxOf(0, Math.round(bounds.h * progress)))
    }
    return null
}

internal fun ClickGuiScreen.withBounds(row: Row, bounds: Rect): Row {
    val original = row.getBounds()
    val dx = bounds.x - original.x
    val dy = bounds.y - original.y
    return when (row) {
        is GroupRow -> GroupRow(row.group, bounds, translateRect(row.toggle, dx, dy), row.depth, row.collapsed)
        is PreviewRow -> PreviewRow(row.preview, bounds)
        is ColorRow -> ColorRow(row.setting, bounds, translatePicker(row.picker, dx, dy))
        is NumberRow -> NumberRow(row.setting, bounds, translateRect(row.slider, dx, dy), translateRect(row.field, dx, dy))
        is RangeRow -> RangeRow(row.setting, bounds, translateRect(row.slider, dx, dy), translateRect(row.field, dx, dy))
        is ToggleRow -> ToggleRow(row.setting, bounds, translateRect(row.up, dx, dy), translateRect(row.down, dx, dy))
        is ChoiceRow -> ChoiceRow(row.setting, bounds, translateRect(row.field, dx, dy))
        is TextRow -> TextRow(row.setting, bounds, translateRect(row.field, dx, dy), translateRect(row.play, dx, dy))
        is ActionRow -> ActionRow(row.action, bounds)
    }
}

internal fun ClickGuiScreen.translateRect(rect: Rect?, dx: Int, dy: Int): Rect? =
    rect?.let { Rect(it.x + dx, it.y + dy, it.w, it.h) }

internal fun ClickGuiScreen.translatePicker(picker: Picker?, dx: Int, dy: Int): Picker? = picker?.let {
    Picker(translateRect(it.square, dx, dy)!!, translateRect(it.hue, dx, dy)!!,
        translateRect(it.alpha, dx, dy), translateRect(it.hex, dx, dy)!!)
}

internal fun ClickGuiScreen.intersection(first: Rect, second: Rect): Rect? {
    val left = maxOf(first.x, second.x)
    val top = maxOf(first.y, second.y)
    val right = minOf(first.x + first.w, second.x + second.w)
    val bottom = minOf(first.y + first.h, second.y + second.h)
    return if (right <= left || bottom <= top) null else Rect(left, top, right - left, bottom - top)
}

internal fun ClickGuiScreen.renderPreview(graphics: GuiGraphicsExtractor, font: Font, module: Module, viewport: Rect, appliedScroll: Int) {
    val preview = module as? ModulePreview ?: return
    if (preview.previewGroupName() != null) return
    val bounds = Rect(viewport.x + PADDING, viewport.y + PADDING - appliedScroll,
        maxOf(1, viewport.w - PADDING * 2), previewHeight(module, maxOf(1, viewport.w - PADDING * 2), viewport.h))
    renderPreview(graphics, font, preview, bounds)
}

internal fun ClickGuiScreen.renderPreview(graphics: GuiGraphicsExtractor, font: Font, preview: ModulePreview, bounds: Rect) {
    roundedRectBordered(graphics, bounds.x, bounds.y, bounds.w, bounds.h, RADIUS_SMALL, CARD_BG, CARD_BG, CARD_BORDER)
    graphics.enableScissor(bounds.x, bounds.y, bounds.x + bounds.w, bounds.y + bounds.h)
    val contentX = bounds.x + PADDING
    val contentY = bounds.y + 5
    val contentWidth = maxOf(1, bounds.w - PADDING * 2)
    val contentHeight = maxOf(1, bounds.h - 8)
    var drawn = false
    // Title screen: previews that build ItemStacks throw until a world binds item components; skip them.
    val ran = HudManager.safePreview((preview as? Module)?.name() ?: "preview") {
        drawn = preview.drawPreview(graphics, font, contentX, contentY, contentWidth, contentHeight)
    }
    if (ran && !drawn) {
        var lineY = contentY
        for (line in preview.previewLines(font, contentWidth)) {
            for (wrapped in font.split(line, contentWidth)) {
                if (lineY + LINE_HEIGHT > bounds.y + bounds.h - 3) break
                moduleText(graphics, font, wrapped, contentX, lineY, TEXT_PRIMARY)
                lineY += LINE_HEIGHT
            }
            if (lineY + LINE_HEIGHT > bounds.y + bounds.h - 3) break
        }
    }
    graphics.disableScissor()
}

internal fun ClickGuiScreen.renderGroupRow(graphics: GuiGraphicsExtractor, font: Font, mouseX: Int, mouseY: Int,
    groupRow: GroupRow, module: Module, hoverable: Boolean, now: Long, motion: ClickGuiMotion) {
    val toggle = groupRow.toggle
    val groupToggle = groupRow.group.toggle
    val pulse = interactionPulse(groupRow.group, now, motion)
    val on = groupToggle?.value() == true
    val edges = if (toggle == null || groupToggle == null) floatArrayOf(0.0f, 0.0f)
        else toggleEdges(groupToggle, on, now, motion)
    ClickGuiScreenRenderBehavior.renderGroupSettingRow(
        graphics, font, groupRow.bounds, toggle, mouseX, mouseY, hoverable, pulse,
        groupRow.group.name!!, groupRow.collapsed, groupRow.depth, on, edges[0], edges[1],
        MODULE_TEXT_SCALE, TEXT_HEIGHT, GROUP_INDENT, SWITCH_WIDTH, componentRadius(),
    )
}

internal fun ClickGuiScreen.renderColorRow(graphics: GuiGraphicsExtractor, font: Font, mouseX: Int, mouseY: Int,
    colorRow: ColorRow, hoverable: Boolean, now: Long, motion: ClickGuiMotion) {
    val bounds = colorRow.bounds
    val setting = colorRow.setting
    val pulse = interactionPulse(setting, now, motion)
    val hovered = hoverable && Rect(bounds.x, bounds.y, bounds.w, ROW_HEIGHT).contains(mouseX, mouseY)
    if (hovered || pulse > 0.0f) {
        val highlight = if (hovered) CATEGORY_HOVER else withOpacity(PANEL_HIGHLIGHT, pulse * 0.35f)
        roundedRect(graphics, bounds.x + 9, bounds.y, bounds.w - 18, ROW_HEIGHT - 2, componentRadius(), highlight)
    }
    fitLabel(graphics, font, setting.displayName(), bounds.x + 16, bounds.y + (ROW_HEIGHT - TEXT_HEIGHT) / 2,
        moduleTextWidth(bounds.w - VALUE_GUTTER - 28), TEXT_SECONDARY)
    val swatchSize = 12
    val swatchX = bounds.x + bounds.w - swatchSize - 14
    val swatchY = bounds.y + (ROW_HEIGHT - swatchSize) / 2
    ColorPickerPalette.checkerboard(graphics, swatchX, swatchY, swatchSize, swatchSize)
    roundedRectBordered(graphics, swatchX, swatchY, swatchSize, swatchSize, 3, setting.argb(), setting.argb(), BORDER)
    val picker = colorRow.picker ?: return
    val reveal = pickerReveal(setting, now, motion)
    val revealHeight = Math.round(pickerHeight(setting) * reveal)
    if (revealHeight <= 0) return
    val pose = graphics.pose()
    pose.pushMatrix()
    val translation = if (motion == ClickGuiMotion.EXPRESSIVE && reveal < 1.0f) Math.round((1.0f - reveal) * 7.0f) else 0
    if (translation != 0) pose.translate(0.0f, translation.toFloat())
    graphics.enableScissor(bounds.x, picker.square.y + translation, bounds.x + bounds.w, picker.square.y + translation + revealHeight)
    renderSaturationSquare(graphics, picker.square, setting)
    renderHueBar(graphics, picker.hue, setting)
    picker.alpha?.let { renderAlphaBar(graphics, it, setting) }
    renderHexField(graphics, font, picker.hex, setting)
    graphics.disableScissor()
    pose.popMatrix()
}

internal fun ClickGuiScreen.renderSaturationSquare(graphics: GuiGraphicsExtractor, square: Rect, setting: ColorSetting) =
    ColorPickerPalette.saturationSquare(graphics, square.x, square.y, square.w, square.h, setting)

internal fun ClickGuiScreen.renderHueBar(graphics: GuiGraphicsExtractor, bar: Rect, setting: ColorSetting) =
    ColorPickerPalette.hueBar(graphics, bar.x, bar.y, bar.w, bar.h, setting)

internal fun ClickGuiScreen.renderAlphaBar(graphics: GuiGraphicsExtractor, bar: Rect, setting: ColorSetting) =
    ColorPickerPalette.alphaBar(graphics, bar.x, bar.y, bar.w, bar.h, setting)

internal fun ClickGuiScreen.renderHexField(graphics: GuiGraphicsExtractor, font: Font, field: Rect, setting: ColorSetting) {
    val focused = setting === focusedHexSetting
    renderField(graphics, field, focused)
    val value = if (focused) hexInput else setting.hex()
    val textY = field.y + (field.h - TEXT_HEIGHT) / 2
    TextFieldInput.draw(
        graphics, font, value, hexCursor, hexAnchor,
        field.x + 4, textY, maxOf(1, field.w - 8), TEXT_PRIMARY, SLIDER_FILL, focused,
        shadow = true, caretTop = textY - 1, caretBottom = textY + TEXT_HEIGHT + 1,
    )
}

internal fun ClickGuiScreen.renderNumberRow(graphics: GuiGraphicsExtractor, font: Font, numberRow: NumberRow,
    now: Long, motion: ClickGuiMotion) {
    val field = numberRow.field!!
    val controlWidth = field.w + 36
    fitLabel(graphics, font, numberRow.setting.displayName(), numberRow.bounds.x + 16, numberRow.bounds.y + 1,
        moduleTextWidth(numberRow.bounds.w - controlWidth), TEXT_SECONDARY)
    val slider = numberRow.slider!!
    val pulse = interactionPulse(numberRow.setting, now, motion)
    val track = if (pulse > 0.0f) lerpColor(SLIDER_TRACK, PANEL_HIGHLIGHT, pulse * 0.4f) else SLIDER_TRACK
    roundedRect(graphics, slider.x, slider.y, slider.w, slider.h, slider.h / 2, track)
    val fillWidth = Math.round(slider.w * numberRow.setting.fraction())
    if (fillWidth > 0) {
        val fill = if (pulse > 0.0f) lerpColor(SLIDER_FILL, TEXT_PRIMARY, pulse * 0.22f) else SLIDER_FILL
        roundedRect(graphics, slider.x, slider.y, fillWidth, slider.h, slider.h / 2, fill)
    }
    renderNumberField(graphics, font, numberRow, now, motion)
}

internal fun ClickGuiScreen.renderRangeRow(graphics: GuiGraphicsExtractor, font: Font, rangeRow: RangeRow, now: Long, motion: ClickGuiMotion) {
    val field = rangeRow.field!!
    val setting = rangeRow.setting
    val controlWidth = field.w + 36
    fitLabel(graphics, font, setting.displayName(), rangeRow.bounds.x + 16, rangeRow.bounds.y + 1,
        moduleTextWidth(rangeRow.bounds.w - controlWidth), TEXT_SECONDARY)
    val slider = rangeRow.slider!!
    val pulse = interactionPulse(setting, now, motion)
    val track = if (pulse > 0.0f) lerpColor(SLIDER_TRACK, PANEL_HIGHLIGHT, pulse * 0.4f) else SLIDER_TRACK
    roundedRect(graphics, slider.x, slider.y, slider.w, slider.h, slider.h / 2, track)
    val lowX = slider.x + Math.round(slider.w * setting.lowFraction())
    val highX = slider.x + Math.round(slider.w * setting.highFraction())
    val fill = if (pulse > 0.0f) lerpColor(SLIDER_FILL, TEXT_PRIMARY, pulse * 0.22f) else SLIDER_FILL
    if (highX > lowX) roundedRect(graphics, lowX, slider.y, highX - lowX, slider.h, slider.h / 2, fill)
    for (thumbX in intArrayOf(lowX, highX)) {
        roundedRect(graphics, thumbX - 2, slider.y - 2, 5, slider.h + 4, 2, TEXT_PRIMARY)
    }
    renderField(graphics, field, false)
    val text = textFit(font, setting.display(), maxOf(1, field.w - 8))
    graphics.text(font, text, field.x + 4, field.y + (field.h - TEXT_HEIGHT) / 2, TEXT_PRIMARY)
}

internal fun ClickGuiScreen.renderNumberField(graphics: GuiGraphicsExtractor, font: Font, numberRow: NumberRow,
    now: Long, motion: ClickGuiMotion) {
    val field = numberRow.field!!
    val focused = numberRow.setting === focusedNumberSetting
    renderField(graphics, field, focused)
    val value = if (focused) numberInput else numberRow.setting.display()
    val textY = field.y + (field.h - TEXT_HEIGHT) / 2
    TextFieldInput.draw(
        graphics, font, value, numberCursor, numberAnchor,
        field.x + 4, textY, maxOf(1, field.w - 8), TEXT_PRIMARY, SLIDER_FILL, focused,
        shadow = true, caretTop = textY - 1, caretBottom = textY + TEXT_HEIGHT + 1,
    )
}

internal fun ClickGuiScreen.renderToggleRow(graphics: GuiGraphicsExtractor, font: Font, mouseX: Int, mouseY: Int,
    toggleRow: ToggleRow, hoverable: Boolean, now: Long, motion: ClickGuiMotion) {
    val pulse = interactionPulse(toggleRow.setting, now, motion)
    val on = toggleRow.setting.value()
    val edges = toggleEdges(toggleRow.setting, on, now, motion)
    ClickGuiScreenRenderBehavior.renderToggleSettingRow(graphics, font, toggleRow.bounds, mouseX, mouseY,
        hoverable, pulse, toggleRow.setting.displayName(), on, edges[0], edges[1], MODULE_TEXT_SCALE, TEXT_HEIGHT,
        SWITCH_WIDTH, SWITCH_HEIGHT, componentRadius())
    val reorder = openSettingsModule as? ReorderableSettings ?: return
    for ((rect, glyph, delta) in listOf(Triple(toggleRow.up, "▲", -1), Triple(toggleRow.down, "▼", 1))) {
        if (rect == null) continue
        renderField(graphics, rect, false)
        moduleCenteredText(graphics, font, glyph, rect.x + rect.w / 2, rect.y + (rect.h - TEXT_HEIGHT) / 2,
            if (reorder.canMove(toggleRow.setting, delta)) TEXT_PRIMARY else TEXT_SECONDARY)
    }
}

internal fun ClickGuiScreen.renderChoiceRow(graphics: GuiGraphicsExtractor, font: Font, mouseX: Int, mouseY: Int,
    choiceRow: ChoiceRow, hoverable: Boolean, now: Long, motion: ClickGuiMotion) {
    ClickGuiScreenRenderBehavior.renderChoiceSettingRow(graphics, font, choiceRow.bounds, choiceRow.field!!,
        mouseX, mouseY, hoverable, interactionPulse(choiceRow.setting, now, motion),
        choiceRow.setting.displayName(), choiceRow.setting.displayValue(), MODULE_TEXT_SCALE, TEXT_HEIGHT, componentRadius())
}

internal fun ClickGuiScreen.renderTextRow(graphics: GuiGraphicsExtractor, font: Font, textRow: TextRow,
    now: Long, motion: ClickGuiMotion) {
    val bounds = textRow.bounds
    val field = textRow.field!!
    val setting = textRow.setting
    val focused = setting === focusedTextSetting
    val play = textRow.play
    fitLabel(graphics, font, setting.displayName(), bounds.x + 16, bounds.y + (bounds.h - TEXT_HEIGHT) / 2,
        moduleTextWidth(bounds.w - field.w - 36 - (play?.w ?: 0)), TEXT_SECONDARY)
    renderField(graphics, field, focused)
    if (play != null) {
        renderField(graphics, play, false)
        moduleCenteredText(graphics, font, "▶", play.x + play.w / 2, play.y + (play.h - TEXT_HEIGHT) / 2, TEXT_PRIMARY)
        moduleCenteredText(graphics, font, textFit(font, setting.value().ifBlank { "Pick a sound" }, maxOf(1, field.w - 8)),
            field.x + field.w / 2, field.y + (field.h - TEXT_HEIGHT) / 2, TEXT_PRIMARY)
        return
    }
    val value = if (setting.keybindCapture()) {
        if (focused) KeybindCapture.HINT else keybindDisplayName(setting.value())
    } else setting.value()
    val inner = maxOf(1, field.w - 8)
    if (setting.keybindCapture()) {
        moduleCenteredText(graphics, font, textFit(font, value, inner), field.x + field.w / 2,
            field.y + (field.h - TEXT_HEIGHT) / 2, if (focused) TEXT_PRIMARY else TEXT_SECONDARY)
        return
    }
    val textY = field.y + (field.h - TEXT_HEIGHT) / 2
    TextFieldInput.draw(
        graphics, font, value, textCursor, textAnchor,
        field.x + 4, textY, inner, TEXT_PRIMARY, SLIDER_FILL, focused,
        shadow = true, caretTop = textY - 1, caretBottom = textY + TEXT_HEIGHT + 1,
    )
}

internal fun ClickGuiScreen.keybindDisplayName(serialized: String?): String {
    if (serialized.isNullOrBlank()) return "None"
    return try {
        val keyName = if (serialized.length == 1 && !serialized.contains('.')) "key.keyboard.$serialized" else serialized
        val key = InputConstants.getKey(keyName)
        if (key == null || key == InputConstants.UNKNOWN) "None" else key.displayName.string
    } catch (_: RuntimeException) { "None" }
}

internal fun ClickGuiScreen.renderActionRow(graphics: GuiGraphicsExtractor, font: Font, mouseX: Int, mouseY: Int,
    actionRow: ActionRow, hoverable: Boolean, now: Long, motion: ClickGuiMotion) {
    ClickGuiScreenRenderBehavior.renderActionSettingRow(graphics, font, actionRow.bounds, mouseX, mouseY,
        hoverable, interactionPulse(actionRow.action, now, motion), actionRow.action.label,
        MODULE_TEXT_SCALE, TEXT_HEIGHT, componentRadius())
}

/** Input fields are flat; only the focused one gets an accent outline. */
internal fun ClickGuiScreen.renderField(graphics: GuiGraphicsExtractor, field: Rect, focused: Boolean) {
    roundedRect(graphics, field.x, field.y, field.w, field.h, 3, SLIDER_TRACK)
    if (focused) roundedRectOutline(graphics, field.x, field.y, field.w, field.h, 3, SLIDER_FILL)
}

internal fun ClickGuiScreen.renderScrollbar(graphics: GuiGraphicsExtractor, viewport: Rect, contentHeight: Int, scroll: Int) {
    if (contentHeight <= viewport.h) return
    // Thin and only while scrolling: fully visible for 700 ms after the last wheel notch, then a 250 ms fade.
    val idle = elapsedMillis(lastScrollNanos, System.nanoTime())
    val opacity = if (idle < 700L) 1.0f else 1.0f - (idle - 700L) / 250.0f
    if (opacity <= 0.0f) return
    val trackX = viewport.x + viewport.w - SCROLLBAR_WIDTH - 3
    val thumbHeight = maxOf(16, viewport.h * viewport.h / contentHeight)
    val travel = viewport.h - thumbHeight
    val maxScroll = contentHeight - viewport.h
    val appliedScroll = maxOf(0, minOf(maxScroll, scroll))
    val thumbY = viewport.y + travel * appliedScroll / maxScroll
    roundedRect(graphics, trackX, thumbY, SCROLLBAR_WIDTH, thumbHeight, 1, withOpacity(SCROLLBAR, opacity))
}

internal fun ClickGuiScreen.settingsViewport(x: Int, panelY: Int): Rect {
    val viewport = gridViewport(x, panelY)
    val header = settingsHeaderHeight()
    return Rect(viewport.x, viewport.y + header, viewport.w, maxOf(1, viewport.h - header))
}

internal fun ClickGuiScreen.settingsRows(module: Module, x: Int, panelY: Int): List<Row> =
    settingsRows(module, x, panelY, settingsScrollVisual, renderedExpandedColor(System.nanoTime(), motion()))

internal fun ClickGuiScreen.settingsRows(module: Module, x: Int, panelY: Int, scroll: Double, expandedColor: ColorSetting?): List<Row> {
    val viewport = settingsViewport(x, panelY)
    val appliedScroll = settingsAppliedScroll(module, viewport, scroll, expandedColor, x)
    val startY = viewport.y - appliedScroll
    val layout = settingsLayout(module, x, expandedColor)
    if (positionedSettingsLayout === layout && positionedSettingsStartY == startY && positionedSettingsRows != null) {
        return positionedSettingsRows!!
    }
    val positioned = ArrayList<Row>(layout.rows.size)
    for (row in layout.rows) {
        val bounds = row.getBounds()
        positioned.add(if (startY == 0) row else withBounds(row, Rect(bounds.x, bounds.y + startY, bounds.w, bounds.h)))
    }
    positionedSettingsLayout = layout
    positionedSettingsStartY = startY
    positionedSettingsRows = java.util.List.copyOf(positioned)
    return positionedSettingsRows!!
}

internal fun ClickGuiScreen.settingsAppliedScroll(module: Module, viewport: Rect, scroll: Double, expandedColor: ColorSetting?, x: Int): Int {
    val maxScroll = maxOf(0, settingsContentHeight(module, x, expandedColor) - viewport.h)
    return maxOf(0, minOf(maxScroll, Math.round(scroll).toInt()))
}

internal fun ClickGuiScreen.settingsLayout(module: Module, x: Int, expandedColor: ColorSetting?): SettingsLayoutCache {
    val rowX = x + gridInset() + PADDING
    val contentWidth = settingsContentWidth()
    val viewportHeight = settingsViewport(x, panelY()).h
    val previewOffset = ClickGuiSettingsLayout.previewOffset(module, contentWidth, viewportHeight)
    val debugEnabled = DebugState.enabled()
    val query = ClickGuiModuleSearchBehavior.normalizeQuery(searchQuery)
    val cached = settingsLayoutCache
    if (cached != null && cached.module === module && cached.rowX == rowX && cached.contentWidth == contentWidth &&
        cached.previewOffset == previewOffset && cached.expandedColor === expandedColor &&
        cached.revision == settingsLayoutRevision && cached.debugEnabled == debugEnabled && cached.query == query
    ) return cached
    val rows = ClickGuiSettingsLayout.layoutRows(module, rowX, previewOffset, expandedColor, contentWidth, viewportHeight, query)
    var contentHeight = previewOffset
    for (row in rows) {
        val bounds = row.getBounds()
        contentHeight = maxOf(contentHeight, bounds.y + bounds.h)
    }
    val updated = SettingsLayoutCache(module, rowX, contentWidth, previewOffset, expandedColor,
        settingsLayoutRevision, debugEnabled, rows, contentHeight, query)
    settingsLayoutCache = updated
    positionedSettingsLayout = null
    positionedSettingsRows = null
    positionedSettingsStartY = Int.MIN_VALUE
    return updated
}

internal fun ClickGuiScreen.invalidateSettingsLayout() {
    settingsLayoutRevision++
    settingsLayoutCache = null
    positionedSettingsLayout = null
    positionedSettingsRows = null
    positionedSettingsStartY = Int.MIN_VALUE
}

internal fun ClickGuiScreen.clampViewScroll() {
    clampCategoryScroll()
    val settingsModule = openSettingsModule
    if (settingsModule != null && ModuleManager.contains(selectedCategory, settingsModule)) {
        val x = panelX() + categoryWidth()
        val maxScroll = maxOf(0, settingsContentHeight(settingsModule, x, expandedColorSetting) - settingsViewport(x, panelY()).h)
        settingsScroll = settingsScroll.coerceIn(0, maxScroll)
        settingsScrollVisual = settingsScrollVisual.coerceIn(0.0, maxScroll.toDouble())
        return
    }
    val modules = visibleModules(selectedCategory)
    val maxScroll = maxOf(0, gridContentHeight(selectedCategory, modules) -
        gridCardViewport(panelX() + categoryWidth(), panelY(), selectedCategory).h)
    gridScroll = gridScroll.coerceIn(0, maxScroll)
    gridScrollVisual = gridScrollVisual.coerceIn(0.0, maxScroll.toDouble())
}

internal fun ClickGuiScreen.settingsContentHeight(module: Module, x: Int): Int = settingsContentHeight(module, x, expandedColorSetting)

internal fun ClickGuiScreen.settingsContentHeight(module: Module, x: Int, expandedColor: ColorSetting?): Int =
    settingsLayout(module, x, expandedColor).contentHeight

internal fun ClickGuiScreen.inputSettled(): Boolean {
    if (closing || transitionFrom != null || settingsLayoutTransition != null || expansionFrom != null || expansionTo != null) return false
    val motion = motion()
    return motion == ClickGuiMotion.NONE || elapsedMillis(lifecycleStartedNanos, System.nanoTime()) >= motion.lifecycleMillis()
}

internal fun ClickGuiScreen.selectCategoryEntry(entry: CategoryEntry?) {
    if (entry == null) return
    changeSearchQuery("")
    val category = entry.category
    val filterId = requireNotNull(entry.filter.id())
    val selection = ClickGuiScreenCategoryBehavior.categorySelectionPlan(
        category, filterId, selectedCategory, ClickGuiState.moduleFilter(category),
    )
    val filterChanged = selection.filterChanged
    val categoryChanged = selection.categoryChanged
    if (filterChanged) {
        ClickGuiState.setModuleFilter(category, filterId)
        ClickGuiState.setGridScroll(category, 0)
        moduleSearch.invalidateVisibleModules()
        if (selectedCategory == category) {
            gridScroll = 0
            gridScrollVisual = 0.0
        }
    }
    persistView()
    val target = ViewState(category, null, if (filterChanged) 0 else ClickGuiState.gridScroll(category), 0, null)
    if (currentView() != target) {
        markInteraction(category.displayName())
        playClick()
        requestNavigation(target, Integer.compare(indexOf(category), indexOf(selectedCategory)))
    } else if (filterChanged) {
        markInteraction(category.displayName())
        playClick()
    }
    if (categoryChanged || filterChanged) logGuiDiagnostic("EVENT action=category,${gridDiagnosticState(category)}")
}
