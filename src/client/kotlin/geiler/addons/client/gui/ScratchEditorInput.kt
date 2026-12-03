package geiler.addons.client.gui

import net.minecraft.client.Minecraft
import geiler.addons.client.gui.ScratchMacroEditorScreen.FieldBinding

internal fun ScratchMacroEditorScreen.fieldCursorAtMouse(binding: FieldBinding?, bounds: GuiRect?, mouseX: Int): Int {
    if (binding == null || bounds == null) return fieldCursor
    val availableWidth = maxOf(1, bounds.w - binding.leftInset - binding.rightInset)
    val layout = visibleFieldLayout(fieldText, fieldCursor, availableWidth, true)
    val localX = clamp(mouseX - bounds.x - binding.leftInset, 0, availableWidth)
    var nearest = layout.startIndex
    var nearestDistance = kotlin.math.abs(localX - layout.prefixWidth)
    var index = layout.startIndex
    while (index < layout.endIndex) {
        val next = index + Character.charCount(fieldText.codePointAt(index))
        val distance = kotlin.math.abs(localX - fieldBoundaryX(fieldText, layout, next))
        if (distance < nearestDistance) {
            nearest = next
            nearestDistance = distance
        }
        index = next
    }
    return nearest
}

internal fun ScratchMacroEditorScreen.pickerCursorAtMouse(bounds: GuiRect?, mouseX: Int): Int {
    val activePicker = picker ?: return 0
    if (bounds == null) return 0
    val availableWidth = maxOf(1, bounds.w - 12)
    val layout = visibleFieldLayout(activePicker.search, activePicker.searchCursor, availableWidth, true)
    val localX = clamp(mouseX - bounds.x - 6, 0, availableWidth)
    var nearest = layout.startIndex
    var nearestDistance = kotlin.math.abs(localX - layout.prefixWidth)
    var index = layout.startIndex
    while (index < layout.endIndex) {
        val next = index + Character.charCount(activePicker.search.codePointAt(index))
        val distance = kotlin.math.abs(localX - fieldBoundaryX(activePicker.search, layout, next))
        if (distance < nearestDistance) {
            nearest = next
            nearestDistance = distance
        }
        index = next
    }
    return nearest
}

internal fun ScratchMacroEditorScreen.hasTextSelection(anchor: Int, cursor: Int): Boolean = anchor >= 0 && anchor != cursor

internal fun ScratchMacroEditorScreen.copySelectionToClipboard(text: String, anchor: Int, cursor: Int) {
    val client = Minecraft.getInstance()
    if (!hasTextSelection(anchor, cursor)) return
    client.keyboardHandler.setClipboard(text.substring(minOf(anchor, cursor), maxOf(anchor, cursor)))
}

internal fun ScratchMacroEditorScreen.replaceFocusedFieldText(replacement: String) {
    if (focusedField == null) return
    val start = if (hasTextSelection(fieldSelectionAnchor, fieldCursor)) minOf(fieldSelectionAnchor, fieldCursor)
        else fieldCursor
    val end = if (hasTextSelection(fieldSelectionAnchor, fieldCursor)) maxOf(fieldSelectionAnchor, fieldCursor)
        else fieldCursor
    val inserted = limitUtf16Length(sanitizeSingleLine(replacement), maxOf(0, 256 - (fieldText.length - (end - start))))
    val updated = fieldText.substring(0, start) + inserted + fieldText.substring(end)
    val changed = updated != fieldText
    fieldText = updated
    fieldCursor = start + inserted.length
    fieldSelectionAnchor = -1
    if (changed) recordFieldDraft() else updateFieldHistoryCursor()
    updatePaletteSearchDraft()
}

internal fun ScratchMacroEditorScreen.deleteFocusedField(backwards: Boolean) {
    if (hasTextSelection(fieldSelectionAnchor, fieldCursor)) {
        replaceFocusedFieldText("")
        return
    }
    var start = fieldCursor
    var end = fieldCursor
    if (backwards && fieldCursor > 0) start -= Character.charCount(fieldText.codePointBefore(fieldCursor))
    else if (!backwards && fieldCursor < fieldText.length) end += Character.charCount(fieldText.codePointAt(fieldCursor))
    if (start == end) return
    fieldSelectionAnchor = start
    fieldCursor = end
    replaceFocusedFieldText("")
}

internal fun ScratchMacroEditorScreen.deleteFocusedFieldWord(backwards: Boolean) {
    if (hasTextSelection(fieldSelectionAnchor, fieldCursor)) {
        replaceFocusedFieldText("")
        return
    }
    val target = if (backwards) ClickGuiTextEditing.wordLeft(fieldText, fieldCursor)
        else ClickGuiTextEditing.wordRight(fieldText, fieldCursor)
    if (target == fieldCursor) return
    fieldSelectionAnchor = fieldCursor
    fieldCursor = target
    replaceFocusedFieldText("")
}

internal fun ScratchMacroEditorScreen.moveFocusedFieldCursor(nextCursor: Int, extendSelection: Boolean) {
    val next = clampCursor(fieldText, nextCursor)
    if (extendSelection) {
        if (fieldSelectionAnchor < 0) fieldSelectionAnchor = fieldCursor
        fieldCursor = next
        if (fieldSelectionAnchor == fieldCursor) fieldSelectionAnchor = -1
    } else {
        fieldCursor = next
        fieldSelectionAnchor = -1
    }
}

internal fun ScratchMacroEditorScreen.updatePaletteSearchDraft() {
    if (focusedField != "palette-search") return
    paletteSearch = fieldText
    paletteScroll = 0
}

internal fun ScratchMacroEditorScreen.replacePickerSearch(replacement: String) {
    val activePicker = picker ?: return
    if (!activePicker.searchable) return
    pickerEngine.maxLength = 128
    pickerEngine.adopt(activePicker.search, activePicker.searchCursor, activePicker.searchSelectionAnchor)
    if (!pickerEngine.type(sanitizeSingleLine(replacement))) return
    activePicker.updateSearch(pickerEngine.text)
    activePicker.searchCursor = pickerEngine.cursor
    activePicker.searchSelectionAnchor = -1
}

internal fun ScratchMacroEditorScreen.sanitizeSingleLine(value: String?): String {
    if (value.isNullOrEmpty()) return ""
    val sanitized = StringBuilder(value.length)
    var index = 0
    while (index < value.length) {
        val current = value[index]
        val codePoint: Int
        if (Character.isHighSurrogate(current)) {
            if (index + 1 < value.length && Character.isLowSurrogate(value[index + 1])) {
                codePoint = Character.toCodePoint(current, value[index + 1])
                index += 2
            } else {
                codePoint = 0xFFFD
                index++
            }
        } else if (Character.isLowSurrogate(current)) {
            codePoint = 0xFFFD
            index++
        } else {
            codePoint = current.code
            index++
        }
        when (codePoint) {
            '\r'.code, '\n'.code, '\t'.code -> sanitized.append(' ')
            else -> if (!Character.isISOControl(codePoint)) sanitized.appendCodePoint(codePoint)
        }
    }
    return sanitized.toString()
}

internal fun ScratchMacroEditorScreen.limitUtf16Length(value: String?, limit: Int): String {
    if (value == null || value.length <= limit) return value ?: ""
    var end = maxOf(0, limit)
    if (end > 0 && end < value.length && Character.isHighSurrogate(value[end - 1]) &&
        Character.isLowSurrogate(value[end])) end--
    return value.substring(0, end)
}
