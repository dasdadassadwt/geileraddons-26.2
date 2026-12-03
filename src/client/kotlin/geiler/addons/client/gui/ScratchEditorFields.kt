package geiler.addons.client.gui

import geiler.addons.client.gui.GuiTheme.BORDER
import geiler.addons.client.gui.GuiTheme.BUTTON_BG
import geiler.addons.client.gui.GuiTheme.CARD_BG_ENABLED
import geiler.addons.client.gui.GuiTheme.CARD_BG_HOVER
import geiler.addons.client.gui.GuiTheme.CARD_BORDER
import geiler.addons.client.gui.GuiTheme.CARD_BORDER_ENABLED
import geiler.addons.client.gui.GuiTheme.CATEGORY_SELECTED
import geiler.addons.client.gui.GuiTheme.MODULE_PANEL_BOTTOM
import geiler.addons.client.gui.GuiTheme.MODULE_PANEL_TOP
import geiler.addons.client.gui.GuiTheme.PANEL_HIGHLIGHT
import geiler.addons.client.gui.GuiTheme.RADIUS_SMALL
import geiler.addons.client.gui.GuiTheme.TEXT_MUTED
import geiler.addons.client.gui.GuiTheme.TEXT_PRIMARY
import geiler.addons.client.gui.GuiTheme.TEXT_SECONDARY
import geiler.addons.client.gui.GuiTheme.roundedRectBordered
import geiler.addons.client.gui.GuiTheme.toggleSwitch
import geiler.addons.client.gui.GuiTheme.withOpacity
import geiler.addons.client.gui.ScratchMacroEditorScreen.FieldBinding
import geiler.addons.client.gui.ScratchMacroEditorScreen.HitTarget
import geiler.addons.client.gui.ScratchMacroEditorScreen.PaletteBlock
import geiler.addons.client.gui.ScratchMacroEditorScreen.VisibleFieldLayout
import geiler.addons.client.macro.MacroFunction
import geiler.addons.client.macro.MacroScript
import geiler.addons.client.macro.MacroStep
import geiler.addons.client.utility.JavaStringSemantics
import java.util.Locale
import java.util.function.Consumer
import java.util.function.IntConsumer
import java.util.function.Supplier
import kotlin.math.ceil
import kotlin.math.floor
import net.minecraft.client.gui.GuiGraphicsExtractor

internal fun ScratchMacroEditorScreen.drawIntField(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray, label: String,
    id: String, getter: Supplier<Int>, setter: IntConsumer) {
    drawTextField(graphics, viewport, y, label, id,
        Supplier { getter.get().toString() }, Consumer { value ->
            try {
                setter.accept(JavaStringSemantics.trim(value).toInt())
            } catch (_: NumberFormatException) { }
        })
}

internal fun ScratchMacroEditorScreen.drawDoubleField(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray, label: String,
    id: String, getter: Supplier<Double>, setter: Consumer<Double>) {
    drawTextField(graphics, viewport, y, label, id,
        Supplier { String.format(Locale.ROOT, "%.2f", getter.get()) }, Consumer { value ->
            try {
                setter.accept(JavaStringSemantics.trim(value).toDouble())
            } catch (_: NumberFormatException) { }
        })
}

internal fun ScratchMacroEditorScreen.drawFloatField(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray, label: String,
    id: String, getter: Supplier<Float>, setter: Consumer<Float>) {
    drawTextField(graphics, viewport, y, label, id,
        Supplier { String.format(Locale.ROOT, "%.2f", getter.get()) }, Consumer { value ->
            try {
                setter.accept(JavaStringSemantics.trim(value).toFloat())
            } catch (_: NumberFormatException) { }
        })
}

internal fun ScratchMacroEditorScreen.drawTextField(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray, label: String,
    id: String, getter: Supplier<String>, setter: Consumer<String>) {
    val x = viewport.x + 4
    val w = maxOf(1, viewport.w - 8)
    graphics.text(font, trim(label, w), x, y[0], TEXT_MUTED)
    y[0] += 11
    val bounds = GuiRect(x, y[0], w, 20)
    val focused = id == focusedField
    roundedRectBordered(graphics, bounds.x, bounds.y, bounds.w, bounds.h, RADIUS_SMALL,
        MODULE_PANEL_TOP, MODULE_PANEL_BOTTOM,
        if (focused) CARD_BORDER_ENABLED else BORDER, if (focused) 2 else 1)
    val value = if (focused) fieldText else safe(getter.get())
    drawBoundedFieldText(graphics, bounds, viewport, value, 7, 5, bounds.y + 6,
        focused, TEXT_PRIMARY)
    val binding = FieldBinding(id, getter, setter)
    registerHit(bounds, viewport, null, null, null, null, null, null, binding)
    y[0] += 25
}

internal fun ScratchMacroEditorScreen.drawBoundedFieldText(graphics: GuiGraphicsExtractor, bounds: GuiRect, clip: GuiRect, value: String,
    leftInset: Int, rightInset: Int, textY: Int, focused: Boolean, color: Int) {
    drawEditableFieldText(graphics, bounds, clip, if (focused) fieldText else safe(value),
        if (focused) fieldCursor else safe(value).length, if (focused) fieldSelectionAnchor else -1,
        leftInset, rightInset, textY, focused, color)
}

internal fun ScratchMacroEditorScreen.drawEditableFieldText(graphics: GuiGraphicsExtractor, bounds: GuiRect, clip: GuiRect, value: String,
    cursor: Int, selectionAnchor: Int, leftInset: Int, rightInset: Int, textY: Int,
    showCaret: Boolean, color: Int) {
    val contentWidth = bounds.w - leftInset - rightInset
    if (contentWidth <= 0) return
    val content = GuiRect(bounds.x + leftInset, bounds.y + 2, contentWidth, maxOf(1, bounds.h - 4))
    val visible = content.intersection(clip) ?: return
    if (visible.w <= 0 || visible.h <= 0) return
    val text = safe(value)
    val layout = visibleFieldLayout(text, cursor, contentWidth, showCaret)
    if (showCaret && selectionAnchor >= 0 && selectionAnchor != cursor) {
        val selectionStart = minOf(selectionAnchor, cursor)
        val selectionEnd = maxOf(selectionAnchor, cursor)
        val clippedStart = maxOf(selectionStart, layout.startIndex)
        val clippedEnd = minOf(selectionEnd, layout.endIndex)
        if (clippedEnd > clippedStart) {
            val left = if (selectionStart < layout.startIndex) 0 else fieldBoundaryX(text, layout, clippedStart)
            val right = if (selectionEnd > layout.endIndex) font.width(layout.text)
                else fieldBoundaryX(text, layout, clippedEnd)
            val selectionTop = maxOf(visible.y, bounds.y + 4)
            val selectionBottom = minOf(visible.y + visible.h, bounds.y + bounds.h - 4)
            val fillLeft = maxOf(visible.x, content.x + left)
            val fillRight = minOf(visible.x + visible.w, content.x + right)
            if (selectionBottom > selectionTop && fillRight > fillLeft) {
                graphics.fill(fillLeft, selectionTop, fillRight, selectionBottom,
                    withOpacity(CATEGORY_SELECTED, 0.48f))
            }
        }
    }
    graphics.enableScissor(visible.x, visible.y, visible.x + visible.w, visible.y + visible.h)
    graphics.text(font, if (showCaret) layout.text else trim(text, contentWidth), content.x, textY, color)
    graphics.disableScissor()
}

internal fun ScratchMacroEditorScreen.visibleFieldLayout(value: String, cursor: Int, availableWidth: Int, showCaret: Boolean): VisibleFieldLayout {
    val text = safe(value)
    if (availableWidth <= 0) return VisibleFieldLayout("", 0, 0, 0, 0, 0)
    if (text.isEmpty()) return VisibleFieldLayout(
        if (showCaret && availableWidth >= font.width("|")) "|" else "", 0, 0, 0, 0,
        if (showCaret) font.width("|") else 0)
    val caretWidth = if (showCaret) font.width("|") else 0
    val caret = clampCursor(text, cursor)
    var start = 0
    val ellipsis = "…"
    while (start < caret && font.width(text.substring(start, caret)) + caretWidth > availableWidth) {
        start += Character.charCount(text.codePointAt(start))
    }
    while (start < caret && font.width(ellipsis + text.substring(start, caret)) + caretWidth > availableWidth) {
        start += Character.charCount(text.codePointAt(start))
    }
    val clippedLeft = start > 0 && font.width(ellipsis) + caretWidth <= availableWidth
    val before = text.substring(start, caret)
    val prefix = if (clippedLeft) ellipsis else ""
    val afterWidth = maxOf(0, availableWidth - font.width(prefix + before) - caretWidth)
    val after = if (showCaret && afterWidth == 0) ""
        else font.plainSubstrByWidth(text.substring(caret), maxOf(0, afterWidth))
    val result = prefix + before + (if (showCaret) "|" else "") + after
    return VisibleFieldLayout(result, start, caret, caret + after.length, font.width(prefix), caretWidth)
}

internal fun ScratchMacroEditorScreen.fieldBoundaryX(text: String, layout: VisibleFieldLayout, index: Int): Int =
    if (index <= layout.cursorIndex) {
        layout.prefixWidth + font.width(text.substring(layout.startIndex, index))
    } else {
        layout.prefixWidth + font.width(text.substring(layout.startIndex, layout.cursorIndex)) +
            layout.caretWidth + font.width(text.substring(layout.cursorIndex, index))
    }

internal fun ScratchMacroEditorScreen.clampCursor(text: String, cursor: Int): Int {
    var result = clamp(cursor, 0, text.length)
    if (result > 0 && result < text.length && Character.isHighSurrogate(text[result - 1]) &&
        Character.isLowSurrogate(text[result])) result--
    return result
}

internal fun ScratchMacroEditorScreen.drawCompactField(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray, label: String,
    id: String, getter: Supplier<String>, setter: Consumer<String>, width: Int) {
    val x = viewport.x + 4
    val fieldX = x + 37
    val available = maxOf(1, viewport.x + viewport.w - 4 - fieldX)
    val fieldW = minOf(available, maxOf(1, maxOf(40, width - 37)))
    graphics.text(font, trim(label, maxOf(1, fieldX - x - 4)), x, y[0] + 5, TEXT_MUTED)
    val bounds = GuiRect(fieldX, y[0], fieldW, 19)
    val focused = id == focusedField
    roundedRectBordered(graphics, bounds.x, bounds.y, bounds.w, bounds.h, RADIUS_SMALL,
        MODULE_PANEL_TOP, MODULE_PANEL_BOTTOM, if (focused) CARD_BORDER_ENABLED else BORDER)
    drawBoundedFieldText(graphics, bounds, viewport, if (focused) fieldText else safe(getter.get()),
        4, 4, bounds.y + 5, focused, TEXT_PRIMARY)
    registerHit(bounds, viewport, null, null, null, null, null, null,
        FieldBinding(id, getter, setter, 4, 4))
    y[0] += 22
}

internal fun ScratchMacroEditorScreen.toggleRow(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray, label: String,
    value: Boolean, action: Runnable, mouseX: Int, mouseY: Int) {
    val x = viewport.x + 4
    val rowW = maxOf(50, viewport.w - 8)
    val bounds = GuiRect(x, y[0], rowW, 21)
    graphics.text(font, trim(label, rowW - 47), bounds.x + 1, bounds.y + 6, TEXT_SECONDARY)
    toggleSwitch(graphics, bounds.x + bounds.w - 37, bounds.y + 3, 34, 15, value)
    registerHit(bounds, viewport, action, null, null, null, null, null)
    y[0] += 24
}

internal fun ScratchMacroEditorScreen.sectionTitle(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray, text: String) {
    graphics.fill(viewport.x + 3, y[0] + 1, viewport.x + viewport.w - 3, y[0] + 2, PANEL_HIGHLIGHT)
    graphics.text(font, trim(text, viewport.w - 8), viewport.x + 4, y[0] + 6, TEXT_PRIMARY)
    y[0] += 19
}

internal fun ScratchMacroEditorScreen.lineText(graphics: GuiGraphicsExtractor, viewport: GuiRect, y: IntArray, label: String, value: String) {
    val x = viewport.x + 4
    val labelW = minOf(62, maxOf(42, viewport.w / 3))
    graphics.text(font, trim(label, labelW), x, y[0] + 4, TEXT_MUTED)
    graphics.text(font, trim(value, viewport.w - labelW - 15), x + labelW, y[0] + 4, TEXT_SECONDARY)
    y[0] += 17
}

internal fun ScratchMacroEditorScreen.rowRect(viewport: GuiRect, y: Int, h: Int): GuiRect =
    GuiRect(viewport.x + 4, y, maxOf(48, viewport.w - 8), h)

internal fun ScratchMacroEditorScreen.drawPanel(graphics: GuiGraphicsExtractor, pane: GuiRect, title: String, subtitle: String) {
    roundedRectBordered(graphics, pane.x, pane.y, pane.w, pane.h, RADIUS_SMALL,
        MODULE_PANEL_TOP, MODULE_PANEL_BOTTOM, BORDER)
    graphics.fill(pane.x + 1, pane.y + 1, pane.x + pane.w - 1, pane.y + 3, PANEL_HIGHLIGHT)
    graphics.text(font, trim(title, pane.w - 16), pane.x + 8, pane.y + 8, TEXT_PRIMARY)
    graphics.text(font, trim(subtitle, pane.w - 16), pane.x + 8, pane.y + 21, TEXT_MUTED)
}

internal fun ScratchMacroEditorScreen.button(graphics: GuiGraphicsExtractor, label: String, bounds: GuiRect, mouseX: Int, mouseY: Int,
    clip: GuiRect?, action: Runnable?, selected: Boolean, accent: Int) {
    if (bounds.w < 1 || bounds.h < 1) return
    val hovered = bounds.contains(mouseX, mouseY)
    val base = if (selected) CARD_BG_ENABLED else if (hovered) CARD_BG_HOVER else BUTTON_BG
    val border = if (selected) CARD_BORDER_ENABLED else if (accent != 0) withOpacity(accent, 0.8f) else CARD_BORDER
    roundedRectBordered(graphics, bounds.x, bounds.y, bounds.w, bounds.h, RADIUS_SMALL,
        base, base, border)
    if (accent != 0) graphics.fill(bounds.x + 1, bounds.y + 3, bounds.x + 3, bounds.y + bounds.h - 3, accent)
    graphics.centeredText(font, trim(label, bounds.w - 9), bounds.x + bounds.w / 2,
        bounds.y + maxOf(4, (bounds.h - 8) / 2), if (selected) TEXT_PRIMARY else TEXT_SECONDARY)
    registerHit(bounds, clip, action, null, null, null, null, null)
}

internal fun ScratchMacroEditorScreen.registerHit(bounds: GuiRect, clip: GuiRect?, action: Runnable?, step: MacroStep?,
    owner: List<MacroStep>?, paletteBlock: PaletteBlock?, script: MacroScript?, function: MacroFunction?) {
    registerHit(bounds, clip, action, step, owner, paletteBlock, script, function, null)
}

internal fun ScratchMacroEditorScreen.registerHit(bounds: GuiRect, clip: GuiRect?, action: Runnable?, step: MacroStep?,
    owner: List<MacroStep>?, paletteBlock: PaletteBlock?, script: MacroScript?, function: MacroFunction?,
    field: FieldBinding?) {
    // An id drawn twice in one frame is ambiguous; null makes the commit fall back to the clicked setter.
    if (field != null) liveSetters[field.id] = if (liveSetters.containsKey(field.id)) null else field.setter
    if (replayingCanvasTargets) return
    var actualBounds = bounds
    var actualClip = clip
    if (canvasTransformActive) {
        actualBounds = canvasToScreen(actualBounds)
        actualClip = canvasTransformClip
    }
    val visible = if (actualClip == null) actualBounds else actualBounds.intersection(actualClip) ?: return
    hitTargets.add(HitTarget(visible, action, step, owner, paletteBlock, script, function, field))
}

internal fun ScratchMacroEditorScreen.canvasToScreen(bounds: GuiRect): GuiRect {
    val left = floor(canvasTransformX + bounds.x * canvasTransformScale).toInt()
    val top = floor(canvasTransformY + bounds.y * canvasTransformScale).toInt()
    val right = ceil(canvasTransformX + (bounds.x + bounds.w) * canvasTransformScale).toInt()
    val bottom = ceil(canvasTransformY + (bounds.y + bounds.h) * canvasTransformScale).toInt()
    return GuiRect(left, top, maxOf(1, right - left), maxOf(1, bottom - top))
}
