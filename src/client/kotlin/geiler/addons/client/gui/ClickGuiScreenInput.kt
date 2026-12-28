package geiler.addons.client.gui

import com.mojang.blaze3d.platform.InputConstants
import geiler.addons.client.config.ClickGuiState
import geiler.addons.client.config.ModConfig
import geiler.addons.client.gui.ClickGuiScreen.CategoryEntry
import geiler.addons.client.gui.ClickGuiScreen.Companion.CATEGORY_NOTICE_HEIGHT
import geiler.addons.client.gui.ClickGuiScreen.Companion.CHANNEL_ROW_HEIGHT
import geiler.addons.client.gui.ClickGuiScreen.Companion.HEADER_TEXT_SCALE
import geiler.addons.client.gui.ClickGuiScreen.Companion.LINE_HEIGHT
import geiler.addons.client.gui.ClickGuiScreen.Companion.categoryEntries
import geiler.addons.client.gui.ClickGuiScreen.Companion.categoryHeartHitRect
import geiler.addons.client.gui.ClickGuiScreen.Companion.clampCursor
import geiler.addons.client.gui.ClickGuiScreen.Companion.searchTextInsetForHeight
import geiler.addons.client.gui.ClickGuiScreen.Companion.searchTextViewportWidth
import geiler.addons.client.gui.ClickGuiScreen.PickerPart
import geiler.addons.client.gui.ClickGuiScreen.Rect
import geiler.addons.client.gui.ClickGuiScreen.SelectingField
import geiler.addons.client.gui.ClickGuiScreen.ViewState
import geiler.addons.client.gui.ClickGuiSettingsLayout.PADDING
import geiler.addons.client.gui.ClickGuiSettingsLayout.ROW_HEIGHT
import geiler.addons.client.module.Category
import geiler.addons.client.module.ColorSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.ReorderableSettings
import geiler.addons.client.module.ModuleKeybindManager
import geiler.addons.client.module.ModuleManager
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.RangeSetting
import geiler.addons.client.module.TextSetting
import geiler.addons.client.module.Workspace
import geiler.addons.client.module.impl.GeneralModule
import geiler.addons.client.module.impl.ModuleSounds
import geiler.addons.client.module.impl.VisualModule
import geiler.addons.client.update.UpdateChecker
import java.util.ArrayList
import java.util.Locale
import kotlin.math.floor
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.ConfirmLinkScreen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import org.lwjgl.glfw.GLFW

internal fun ClickGuiScreen.toDesign(event: MouseButtonEvent): MouseButtonEvent {
    val scale = designPose()
    return MouseButtonEvent(event.x() / scale, event.y() / scale, event.buttonInfo())
}

internal fun ClickGuiScreen.handleMouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
    val mouseX = event.x().toInt()
    val mouseY = event.y().toInt()
    if (!inputSettled()) {
        // Category navigation remains available during the slide so repeated clicks queue.
        if (event.button() == 0 && transitionFrom != null) {
            val queued = categoryEntryAt(mouseX.toDouble(), mouseY.toDouble(), panelX(), panelY())
            if (queued != null) selectCategoryEntry(queued)
        }
        return true
    }
    val panelX = panelX()
    val panelY = panelY()
    val rightX = panelX + categoryWidth()
    val left = event.button() == 0
    val right = event.button() == 1
    // A key-capture field also takes the middle and side mouse buttons; left and right still click away to cancel.
    val capturing = focusedTextSetting?.takeIf { it.keybindCapture() }
    if (capturing != null && event.button() >= 2) {
        capturing.setValue(InputConstants.Type.MOUSE.getOrCreate(event.button()).name)
        focusedTextSetting = null
        textCursor = 0
        textAnchor = -1
        invalidateSettingsLayout()
        ModConfig.markDirty()
        return true
    }
    if (!left && !right) return superMouseClicked(event, doubleClick)

    blurTextField()
    if (changelogOpen) {
        if (!changelogPanelRect().contains(mouseX, mouseY)) closeChangelog()
        return true
    }
    // 1 = caret, 2 = word, 3 = whole text; counted here because vanilla only reports double clicks.
    val clickCount = if (left) TextFieldInput.clickCount(mouseX, mouseY) else 1

    val search = searchRect(panelX, panelY)
    if (left && search.contains(mouseX, mouseY)) {
        searchFocused = true
        val clicked = cursorAtMouse(
            Minecraft.getInstance().font, searchQuery, mouseX.toDouble(),
            search.x + searchTextInsetForHeight(search.h), searchTextViewportWidth(search.w, search.h),
            searchCursor, HEADER_TEXT_SCALE,
        )
        val place = caretPlace(searchQuery, clicked, clickCount)
        searchCursor = place.cursor
        if (clickCount >= 2) {
            searchAnchor = place.anchor
        } else {
            searchAnchor = searchCursor
            selectingField = SelectingField.SEARCH
        }
        return true
    }
    if (left && UpdateChecker.newerVersion() != null) {
        if (updateDownloadRect(panelX, panelY).contains(mouseX, mouseY)) {
            ConfirmLinkScreen.confirmLinkNow(this, UpdateChecker.releaseUrl())
            return true
        }
        if (updateInfoRect(panelX, panelY).contains(mouseX, mouseY)) {
            playClick()
            openChangelog()
            return true
        }
    }
    if (left && transitionFrom == null && workspaceRect(panelX, panelY).contains(mouseX, mouseY)) {
        switchWorkspace()
        return true
    }
    if (left && githubRect(panelX, panelY).contains(mouseX, mouseY)) {
        ConfirmLinkScreen.confirmLinkNow(this, repositoryUrl())
        return true
    }
    if (right && discordRect(panelX, panelY).contains(mouseX, mouseY)) {
        openModulePage(geiler.addons.client.module.impl.DiscordChatModule.INSTANCE, "Discord Chat settings")
        return true
    }
    if (left && discordRect(panelX, panelY).contains(mouseX, mouseY)) {
        val discord = geiler.addons.client.module.impl.DiscordChatModule.INSTANCE
        // Same as /ga discord. Without a saved bot token the screen opens on its own settings page.
        persistView()
        markInteraction("Discord Chat")
        playClick()
        beginClose(discord.screen(this))
        return true
    }
    if (left && settingsGearRect(panelX, panelY).contains(mouseX, mouseY)) {
        openModulePage(GeneralModule.INSTANCE, "General settings")
        return true
    }
    if (left && themeRect(panelX, panelY).contains(mouseX, mouseY)) {
        openModulePage(VisualModule.INSTANCE, "Theme settings")
        return true
    }
    if (left && cosmeticsRect(panelX, panelY).contains(mouseX, mouseY)) {
        persistView()
        markInteraction("Cosmetics")
        playClick()
        beginClose(CosmeticsScreen(this))
        return true
    }
    if (left && moveElementsRect(panelX, panelY).contains(mouseX, mouseY)) {
        persistView()
        markInteraction("Move Elements")
        playClick()
        beginClose(MoveUiScreen(this))
        return true
    }
    val settingsModule = openSettingsModule
    if (left && transitionFrom == null && settingsModule != null && settingsBackRect(rightX, panelY).contains(mouseX, mouseY)) {
        markInteraction("Back to modules")
        playClick()
        if (fromClassic) { returnToClassic(); return true }
        requestNavigation(ViewState(selectedCategory, null, gridScroll, 0, null), -1)
        return true
    }

    val clickedEntry = categoryEntryAt(mouseX.toDouble(), mouseY.toDouble(), panelX, panelY)
    if (left && clickedEntry != null) {
        val entries = categoryEntries()
        val fullRow = categoryRowBounds(panelX, panelY)[entries.indexOf(clickedEntry)]
        val visibleRow = Rect(fullRow.x, fullRow.y - categoryScroll, fullRow.w, fullRow.h)
        if (categoryHeartHitRect(visibleRow, categoryFavoriteRect(visibleRow)).contains(mouseX, mouseY)) {
            ClickGuiScreenCategoryBehavior.toggleCategoryFavorite(clickedEntry.category)
            favoriteStateChanged()
            playClick()
            ModConfig.markDirty()
            return true
        }
        selectCategoryEntry(clickedEntry)
        return true
    }

    val modules = visibleModules(selectedCategory)
    if (settingsModule != null && ModuleManager.contains(selectedCategory, settingsModule)) {
        return settingsClicked(settingsModule, mouseX, mouseY, rightX, panelY, left, right, doubleClick, clickCount)
    }

    val filterId = ClickGuiState.moduleFilter(selectedCategory)
    if (isTilePage(selectedCategory, filterId)) {
        if (!gridViewport(rightX, panelY).contains(mouseX, mouseY)) return superMouseClicked(event, doubleClick)
        val index = tileRects(selectedCategory, rightX, panelY, gridScrollVisual).indexOfFirst { it.contains(mouseX, mouseY) }
        if (left && index >= 0) openSubcategory(selectedCategory, tileSections(selectedCategory)[index].filterId!!, 1)
        return true
    }
    if (left && hasBackRow(selectedCategory, filterId) && settingsBackRect(rightX, panelY).contains(mouseX, mouseY)) {
        openSubcategory(selectedCategory, "all", -1)
        return true
    }

    // Cards scrolled under the back row or margins are scissor-clipped; only the visible viewport takes clicks.
    val cardsVisible = gridCardViewport(rightX, panelY, selectedCategory).contains(mouseX, mouseY)
    if (cardsVisible) for (card in cardRects(selectedCategory, modules, rightX, panelY,
        if (transitionFrom == null) gridScrollVisual else currentView().gridScroll.toDouble())) {
        val bounds = Rect(card.x(), card.y(), card.w(), card.h())
        val module = card.module()
        if (!bounds.contains(mouseX, mouseY)) continue
        if (left) pressedCard = module
        val hits = cardHitRects(module, bounds)
        if (left && hits[0]!!.contains(mouseX, mouseY)) {
            markInteraction(module)
            playClick()
            ClickGuiState.toggleFavorite(module)
            favoriteStateChanged()
            ModConfig.markDirty()
            return true
        }
        if (left && hits[2]?.contains(mouseX, mouseY) == true) {
            markInteraction(module)
            playClick()
            if (ModuleKeybindManager.isBinding(module)) ModuleKeybindManager.cancelBinding()
            else ModuleKeybindManager.beginBinding(module)
            return true
        }
        if (left && hits[1]?.contains(mouseX, mouseY) == true) {
            markInteraction(module)
            playClick()
            val wasEnabled = module.isEnabled()
            module.toggle()
            animateToggle(module, wasEnabled, module.isEnabled())
            persistView()
            ModConfig.markDirty()
        } else if (left && module.hasSettings()) {
            markInteraction(module)
            playClick()
            requestNavigation(ViewState(module.category(), module, ClickGuiState.gridScroll(module.category()), 0, null), 1)
        }
        return true
    }
    if (gridViewport(rightX, panelY).contains(mouseX, mouseY)) return true
    return superMouseClicked(event, doubleClick)
}

internal fun ClickGuiScreen.settingsClicked(module: Module, mouseX: Int, mouseY: Int, x: Int, panelY: Int, left: Boolean, right: Boolean,
    doubleClick: Boolean = false, clickCount: Int = 1): Boolean {
    val viewport = settingsViewport(x, panelY)
    if ((!left && !right) || !viewport.contains(mouseX, mouseY)) return true
    for (row in settingsRows(module, x, panelY)) {
        when (row) {
            is GroupRow -> {
                val toggleBounds = row.toggle
                val groupToggle = row.group.toggle
                if (toggleBounds != null && toggleBounds.contains(mouseX, mouseY) && groupToggle != null) {
                    markInteraction(row.group)
                    playClick()
                    val wasEnabled = groupToggle.value()
                    groupToggle.toggle()
                    invalidateSettingsLayout()
                    animateToggle(groupToggle, wasEnabled, groupToggle.value())
                    persistView()
                    ModConfig.markDirty()
                    return true
                }
                if (row.bounds.contains(mouseX, mouseY)) {
                    markInteraction(row.group)
                    playClick()
                    val before = settingsRows(module, x, panelY)
                    ClickGuiState.toggleCollapsed(module, row.group)
                    invalidateSettingsLayout()
                    clampViewScroll()
                    val after = settingsRows(module, x, panelY)
                    startSettingsLayoutTransition(module, before, after)
                    return true
                }
            }
            is ColorRow -> {
                val picker = row.picker
                if (picker != null) {
                    if (picker.square.contains(mouseX, mouseY)) {
                        markInteraction(row.setting); playClick(); draggingPicker = PickerPart.SQUARE
                        applyPicker(row.setting, picker, mouseX, mouseY); return true
                    }
                    if (picker.hue.contains(mouseX, mouseY)) {
                        markInteraction(row.setting); playClick(); draggingPicker = PickerPart.HUE
                        applyPicker(row.setting, picker, mouseX, mouseY); return true
                    }
                    if (picker.alpha?.contains(mouseX, mouseY) == true) {
                        markInteraction(row.setting); playClick(); draggingPicker = PickerPart.ALPHA
                        applyPicker(row.setting, picker, mouseX, mouseY); return true
                    }
                    if (picker.hex.contains(mouseX, mouseY)) {
                        markInteraction(row.setting)
                        playClick()
                        focusedHexSetting = row.setting
                        hexInput = row.setting.hex()
                        val clicked = cursorAtMouse(Minecraft.getInstance().font, hexInput, mouseX.toDouble(),
                            picker.hex.x + 4, picker.hex.w - 8, hexCursor)
                        val place = caretPlace(hexInput, clicked, clickCount)
                        hexCursor = place.cursor
                        hexAnchor = if (clickCount >= 2) place.anchor else hexCursor
                        return true
                    }
                }
                if (Rect(row.bounds.x, row.bounds.y, row.bounds.w, ROW_HEIGHT).contains(mouseX, mouseY)) {
                    markInteraction(row.setting)
                    playClick()
                    setExpandedColor(if (expandedColorSetting === row.setting) null else row.setting)
                    clampViewScroll()
                    persistView()
                    return true
                }
            }
            is NumberRow -> {
                val field = row.field
                if (field != null && field.contains(mouseX, mouseY)) {
                    markInteraction(row.setting); playClick()
                    if (focusedNumberSetting === row.setting) {
                        val clicked = cursorAtMouse(Minecraft.getInstance().font, numberInput, mouseX.toDouble(),
                            field.x + 4, field.w - 8, numberCursor)
                        val place = caretPlace(numberInput, clicked, clickCount)
                        numberCursor = place.cursor
                        if (clickCount >= 2) numberAnchor = place.anchor else {
                            numberAnchor = numberCursor
                            selectingField = SelectingField.NUMBER
                        }
                    } else {
                        focusedNumberSetting = row.setting
                        numberInput = row.setting.display()
                        numberCursor = numberInput.length
                        numberAnchor = 0
                    }
                    return true
                }
                val slider = row.slider
                if (slider != null && slider.contains(mouseX, mouseY)) {
                    markInteraction(row.setting); playClick()
                    draggingNumberSetting = row.setting
                    logGuiDiagnostic("EVENT action=slider_drag,phase=start,slider=${row.setting.name()}")
                    applyNumberSlider(row.setting, slider, mouseX)
                    return true
                }
            }
            is RangeRow -> {
                val slider = row.slider
                if (slider != null && slider.contains(mouseX, mouseY)) {
                    markInteraction(row.setting); playClick()
                    val at = (mouseX - slider.x) / slider.w.toFloat()
                    val lowGap = Math.abs(at - row.setting.lowFraction())
                    val highGap = Math.abs(at - row.setting.highFraction())
                    // The nearer thumb follows; on a tie the side of the mouse decides, so stacked thumbs can part.
                    draggingRange = row.setting
                    draggingRangeHigh = if (highGap == lowGap) at > row.setting.highFraction() else highGap < lowGap
                    logGuiDiagnostic("EVENT action=slider_drag,phase=start,slider=${row.setting.name()},thumb=${if (draggingRangeHigh) "high" else "low"}")
                    applyRangeSlider(row.setting, draggingRangeHigh, slider, mouseX)
                    return true
                }
            }
            is ToggleRow -> if (row.bounds.contains(mouseX, mouseY)) {
                val reorder = module as? ReorderableSettings
                val delta = if (row.up?.contains(mouseX, mouseY) == true) -1 else if (row.down?.contains(mouseX, mouseY) == true) 1 else 0
                if (reorder != null && delta != 0) {
                    if (left && reorder.canMove(row.setting, delta)) {
                        playClick()
                        reorder.move(row.setting, delta)
                        invalidateSettingsLayout()
                    }
                    return true
                }
                markInteraction(row.setting); playClick()
                val wasEnabled = row.setting.value()
                row.setting.toggle()
                invalidateSettingsLayout()
                animateToggle(row.setting, wasEnabled, row.setting.value())
                persistView(); ModConfig.markDirty()
                return true
            }
            is ChoiceRow -> if (row.bounds.contains(mouseX, mouseY)) {
                markInteraction(row.setting); playClick()
                if (left) row.setting.selectNext() else if (right) row.setting.selectPrevious()
                invalidateSettingsLayout(); ModConfig.markDirty()
                return true
            }
            is TextRow -> if (row.setting.soundPicker()) {
                val play = row.play
                val onPlay = play != null && play.contains(mouseX, mouseY)
                if (left && (onPlay || row.field!!.contains(mouseX, mouseY))) {
                    markInteraction(row.setting); playClick()
                    if (onPlay) {
                        ModuleSounds.play(row.setting.value())
                    } else {
                        persistView()
                        SoundPickerScreen.open(row.setting) { ModConfig.markDirty() }
                        followSavedView()
                        invalidateSettingsLayout()
                    }
                    return true
                }
            } else if (row.field!!.contains(mouseX, mouseY)) {
                markInteraction(row.setting); playClick()
                val field = row.field!!
                focusedTextSetting = row.setting
                if (row.setting.keybindCapture()) {
                    textCursor = 0
                    textAnchor = -1
                    return true
                }
                val clicked = cursorAtMouse(Minecraft.getInstance().font, row.setting.value(), mouseX.toDouble(),
                    field.x + 4, field.w - 8, row.setting.value().length)
                val place = caretPlace(row.setting.value(), clicked, clickCount)
                textCursor = place.cursor
                if (clickCount >= 2) {
                    textAnchor = place.anchor
                } else {
                    textAnchor = textCursor
                    selectingField = SelectingField.TEXT
                }
                return true
            }
            is ActionRow -> if (row.bounds.contains(mouseX, mouseY)) {
                markInteraction(row.action); playClick()
                persistView()
                row.action.onClick.run()
                followSavedView()
                invalidateSettingsLayout()
                return true
            }
            is PreviewRow -> if (left && row.bounds.contains(mouseX, mouseY)) {
                val content = previewContent(row.bounds)
                if (row.preview.previewMousePressed(
                        mouseX - content.x, mouseY - content.y, content.w, content.h, 0, doubleClick, mc.hasShiftDown(),
                    )
                ) {
                    draggingPreview = row.preview
                    markInteraction(row.preview)
                    return true
                }
            } else if (right && row.bounds.contains(mouseX, mouseY)) {
                val content = previewContent(row.bounds)
                if (row.preview.previewMousePressed(
                        mouseX - content.x, mouseY - content.y, content.w, content.h, 1, doubleClick, mc.hasShiftDown(),
                    )
                ) {
                    markInteraction(row.preview)
                    row.preview.previewMouseReleased(mouseX - content.x, mouseY - content.y, content.w, content.h, 1)
                    ModConfig.markDirty()
                    return true
                }
            }
        }
    }
    return true
}

/** The area a preview draws its own content in: the same box [renderPreview] hands to the preview. */
internal fun ClickGuiScreen.previewContent(bounds: Rect): Rect =
    Rect(bounds.x + PADDING, bounds.y + 5, maxOf(1, bounds.w - PADDING * 2), maxOf(1, bounds.h - 8))

/** Sends a drag or the release of a press a preview took to that preview; true when one was being dragged. */
internal fun ClickGuiScreen.routePreviewMouse(event: MouseButtonEvent, release: Boolean): Boolean {
    val preview = draggingPreview ?: return false
    val module = openSettingsModule
    if (module != null) {
        for (row in settingsRows(module, panelX() + categoryWidth(), panelY())) {
            if (row is PreviewRow && row.preview === preview) {
                val content = previewContent(row.bounds)
                val localX = event.x().toInt() - content.x
                val localY = event.y().toInt() - content.y
                if (release) preview.previewMouseReleased(localX, localY, content.w, content.h, event.button())
                else preview.previewMouseDragged(localX, localY, content.w, content.h, event.button())
                break
            }
        }
    }
    if (release) {
        draggingPreview = null
        persistView()
        ModConfig.markDirty()
    }
    return true
}

/** Moves the caret of the field being selected with the mouse; the anchor stays where the click began. */
internal fun ClickGuiScreen.dragSelection(mouseX: Int): Boolean {
    val target = selectingField ?: return false
    val font = Minecraft.getInstance().font
    when (target) {
        SelectingField.SEARCH -> {
            val search = searchRect(panelX(), panelY())
            searchCursor = cursorAtMouse(
                font, searchQuery, mouseX.toDouble(), search.x + searchTextInsetForHeight(search.h),
                searchTextViewportWidth(search.w, search.h), searchCursor, HEADER_TEXT_SCALE,
            )
            return true
        }
        SelectingField.TEXT, SelectingField.NUMBER -> {
            val module = openSettingsModule ?: return false
            for (row in settingsRows(module, panelX() + categoryWidth(), panelY())) {
                if (target == SelectingField.TEXT && row is TextRow && row.setting === focusedTextSetting) {
                    val field = row.field ?: return false
                    textCursor = cursorAtMouse(font, row.setting.value(), mouseX.toDouble(), field.x + 4, field.w - 8, textCursor)
                    return true
                }
                if (target == SelectingField.NUMBER && row is NumberRow && row.setting === focusedNumberSetting) {
                    val field = row.field ?: return false
                    numberCursor = cursorAtMouse(font, numberInput, mouseX.toDouble(), field.x + 4, field.w - 8, numberCursor)
                    return true
                }
            }
        }
    }
    return false
}

internal fun ClickGuiScreen.handleMouseDragged(event: MouseButtonEvent, dragX: Double, dragY: Double): Boolean {
    if (!inputSettled()) return true
    if (event.button() == 0 && dragSelection(event.x().toInt())) return true
    if (draggingPreview != null) return routePreviewMouse(event, release = false)
    val module = openSettingsModule ?: return superMouseDragged(event, dragX, dragY)
    val rightX = panelX() + categoryWidth()
    val mouseX = event.x().toInt()
    val mouseY = event.y().toInt()
    if (draggingPicker != null || draggingNumberSetting != null || draggingRange != null) {
        for (row in settingsRows(module, rightX, panelY())) {
            if (row is RangeRow && row.setting === draggingRange) {
                row.slider?.let { applyRangeSlider(row.setting, draggingRangeHigh, it, mouseX); return true }
            }
            if (draggingPicker != null && row is ColorRow && row.setting === expandedColorSetting && row.picker != null) {
                applyPicker(row.setting, row.picker!!, mouseX, mouseY)
                return true
            }
            if (row is NumberRow && row.setting === draggingNumberSetting) {
                val slider = row.slider
                if (slider != null) {
                    applyNumberSlider(row.setting, slider, mouseX)
                    return true
                }
            }
        }
    }
    return superMouseDragged(event, dragX, dragY)
}

internal fun ClickGuiScreen.handleMouseReleased(event: MouseButtonEvent): Boolean {
    selectingField = null
    pressedCard = null
    if (draggingPreview != null) return routePreviewMouse(event, release = true)
    if (!inputSettled()) {
        draggingPicker = null
        draggingNumberSetting = null
        draggingRange = null
        return true
    }
    if (draggingPicker != null || draggingNumberSetting != null || draggingRange != null) {
        draggingPicker = null
        draggingNumberSetting = null
        draggingRange = null
        persistView()
        ModConfig.markDirty()
        return true
    }
    return superMouseReleased(event)
}

internal fun ClickGuiScreen.applyTextEdit(setting: TextSetting, inserted: String) {
    val edit = typeEdit(textEngine, setting.value(), textCursor, textAnchor, inserted, setting.maxLength())
    if (edit.text != setting.value()) {
        setting.setValue(edit.text)
        invalidateSettingsLayout()
        ModConfig.markDirty()
    }
    textCursor = minOf(setting.value().length, edit.cursor)
    textAnchor = -1
}

internal fun ClickGuiScreen.applyHexEdit(setting: ColorSetting, inserted: String) {
    val digits = inserted.filter { Character.digit(it, 16) >= 0 }.uppercase(Locale.ROOT)
    if (digits.isEmpty()) return
    val edit = typeEdit(hexEngine, hexInput, hexCursor, hexAnchor, digits, 8)
    hexInput = edit.text
    hexCursor = edit.cursor
    hexAnchor = -1
    setting.setHex(hexInput)
    ModConfig.markDirty()
}

/** [text] with a comma read as a decimal point and everything a number field cannot hold dropped. */
internal fun sanitizeNumberText(setting: NumberSetting, text: String): String =
    text.map { if (it == ',') '.' else it }.filter {
        it.isDigit() || it == '-' || it == '+' || (!setting.isInteger() && it == '.')
    }.joinToString("")

internal fun ClickGuiScreen.applyNumberEdit(setting: NumberSetting, inserted: String) {
    val allowed = sanitizeNumberText(setting, inserted)
    if (allowed.isEmpty()) return
    numberEngine.filter = numberFilter(setting)
    val edit = typeEdit(numberEngine, numberInput, numberCursor, numberAnchor, allowed, 16)
    numberInput = edit.text
    numberCursor = edit.cursor
    numberAnchor = -1
}

/**
 * Shared single-line shortcuts: select all, copy, cut, paste, and (shift-)navigation. Returns the new field
 * state, or null when the key is not an editing key so the caller can handle it.
 */
internal fun ClickGuiScreen.editKey(
    engine: TextFieldModel, id: String, event: KeyEvent, text: String, cursor: Int, anchor: Int, maxLength: Int,
): ClickGuiTextEditResult? {
    engine.maxLength = maxLength
    engine.adopt(text, cursor, anchor)
    if (TextFieldInput.handleKey(engine, event, id) == TextFieldInput.Outcome.IGNORED) return null
    return ClickGuiTextEditResult(engine.text, engine.cursor, false, engine.anchor)
}

/** Typed or pasted characters through the engine, so they join its undo history. */
internal fun ClickGuiScreen.typeEdit(
    engine: TextFieldModel, text: String, cursor: Int, anchor: Int, inserted: String, maxLength: Int,
): ClickGuiTextEditResult {
    engine.maxLength = maxLength
    engine.adopt(text, cursor, anchor)
    engine.type(inserted)
    return ClickGuiTextEditResult(engine.text, engine.cursor, false, engine.anchor)
}

internal fun ClickGuiScreen.caretPlace(text: String, clickCursor: Int, count: Int): ClickGuiTextEditResult =
    TextFieldInput.caretPlace(text, clickCursor, count)

internal fun ClickGuiScreen.numberFilter(setting: NumberSetting): (String) -> String = { s ->
    s.map { if (it == ',') '.' else it }.filter {
        it.isDigit() || it == '-' || it == '+' || (!setting.isInteger() && it == '.')
    }.joinToString("")
}

/** Leaves the settings page for the Classic menu this screen was opened from. */
internal fun ClickGuiScreen.returnToClassic() {
    openSettingsModule = null
    expandedColorSetting = null
    persistView()
    // The style may have been switched on the Theme page that is being left.
    beginClose(ClickGuiStyle.screen(VisualModule.INSTANCE.clickGuiStyle()))
}

internal fun ClickGuiScreen.blurTextField() {
    if (focusedTextSetting == null && focusedNumberSetting == null && focusedHexSetting == null && !searchFocused) return
    commitNumberInput()
    focusedTextSetting = null
    textCursor = 0
    textAnchor = -1
    focusedNumberSetting = null
    numberInput = ""
    numberCursor = 0
    numberAnchor = -1
    focusedHexSetting = null
    hexCursor = 0
    hexAnchor = -1
    searchFocused = false
    searchCursor = clampCursor(searchQuery, searchCursor)
    searchAnchor = -1
    selectingField = null
    hexInput = ""
    ModConfig.markDirty()
}

internal fun ClickGuiScreen.commitNumberInput() {
    val setting = focusedNumberSetting ?: return
    if (numberInput.isBlank()) return
    try {
        val previous = setting.value()
        setting.setValue(numberInput.trim().toFloat())
        if (setting.value() != previous) invalidateSettingsLayout()
    } catch (_: NumberFormatException) {
        // Preserve the last valid value when an unfinished number is left in the field.
    }
}

internal fun ClickGuiScreen.handleMouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
    if (!inputSettled()) return true
    lastScrollNanos = System.nanoTime()
    val rightX = panelX() + categoryWidth()
    val scrollSpeed = if (Minecraft.getInstance().hasControlDown()) 4 else 1
    val notch = Math.round(scrollY * CHANNEL_ROW_HEIGHT * scrollSpeed).toInt()
    val panelY = panelY()
    val categoryHovered = mouseX >= panelX() && mouseX < rightX &&
        mouseY >= categoryViewportTop(panelY) && mouseY < categoryViewportTop(panelY) + categoryViewportHeight(panelY)
    val settingsArea = if (openSettingsModule == null) null else settingsViewport(rightX, panelY)
    val settingsHovered = settingsArea?.contains(mouseX, mouseY) == true
    val modules = if (openSettingsModule == null) visibleModules(selectedCategory) else emptyList()
    val gridArea = if (openSettingsModule == null) gridViewport(rightX, panelY) else null
    val gridHovered = gridArea?.contains(mouseX, mouseY) == true
    when (ClickGuiScreenCategoryBehavior.scrollTarget(
        changelogOpen, categoryHovered, openSettingsModule != null, settingsHovered, gridHovered,
    )) {
        ClickGuiScrollTarget.CHANGELOG -> {
            val viewport = changelogViewport(changelogPanelRect())
            val maxScroll = maxOf(0, changelogLines().size * LINE_HEIGHT - viewport.h)
            changelogScroll = (changelogScroll - notch).coerceIn(0.0, maxScroll.toDouble())
            return true
        }
        ClickGuiScrollTarget.CATEGORY -> {
            val previousScroll = categoryScroll
            categoryScroll = ClickGuiScreenCategoryBehavior.categoryScrollAfterWheel(
                categoryScroll, notch, categoryMaxScrollCurrent(categoryViewportHeight(panelY)),
            )
            if (categoryScroll != previousScroll) {
                logGuiDiagnostic("EVENT action=category_scroll,category=${selectedCategory.name},categoryScroll=$categoryScroll,categoryViewportHeight=${categoryViewportHeight(panelY)}")
            }
            persistView()
            return true
        }
        ClickGuiScrollTarget.SETTINGS -> {
            val area = settingsArea!!
            val module = openSettingsModule!!
            val maxScroll = maxOf(0, settingsContentHeight(module, rightX,
                renderedExpandedColor(System.nanoTime(), motion())) - area.h)
            settingsScroll = (settingsScroll - notch).coerceIn(0, maxScroll)
            persistView()
            return true
        }
        ClickGuiScrollTarget.GRID -> {
            val area = gridCardViewport(rightX, panelY, selectedCategory)
            val maxScroll = maxOf(0, gridContentHeight(selectedCategory, modules) - area.h)
            val previousScroll = gridScroll
            gridScroll = (gridScroll - notch).coerceIn(0, maxScroll)
            if (gridScroll != previousScroll) logGuiDiagnostic("EVENT action=grid_scroll,${gridDiagnosticState(selectedCategory)}")
            persistView()
            return true
        }
        ClickGuiScrollTarget.NONE -> Unit
    }
    return superMouseScrolled(mouseX, mouseY, scrollX, scrollY)
}

internal fun ClickGuiScreen.applyPicker(setting: ColorSetting, picker: Picker, mouseX: Int, mouseY: Int) {
    when (draggingPicker) {
        PickerPart.SQUARE -> ColorPickerPalette.applySquare(
            setting, mouseX.toDouble(), mouseY.toDouble(),
            picker.square.x, picker.square.y, picker.square.w, picker.square.h,
        )
        PickerPart.HUE -> ColorPickerPalette.applyHue(setting, mouseX.toDouble(), picker.hue.x, picker.hue.w)
        PickerPart.ALPHA -> {
            val alpha = picker.alpha!!
            ColorPickerPalette.applyAlpha(setting, mouseX.toDouble(), alpha.x, alpha.w)
        }
        null -> return
    }
    if (focusedHexSetting === setting) hexInput = setting.hex()
}

/**
 * Follows the cursor every frame while the left button stays down on a slider or picker, so a drag works even
 * when the screen receives no drag event; the release is detected here as well.
 */
internal fun ClickGuiScreen.pollSliderDrag(mouseX: Int, mouseY: Int) {
    val slider = draggingNumberSetting
    val picker = draggingPicker
    val range = draggingRange
    if (slider == null && picker == null && range == null) return
    // GLFW, not the MouseHandler flag: vanilla only updates that flag while no screen is open.
    if (GLFW.glfwGetMouseButton(mc.window.handle(), GLFW.GLFW_MOUSE_BUTTON_LEFT) != GLFW.GLFW_PRESS) {
        logGuiDiagnostic("EVENT action=slider_drag,phase=end,slider=${slider?.name() ?: range?.name() ?: "picker"}")
        draggingNumberSetting = null
        draggingRange = null
        draggingPicker = null
        persistView()
        ModConfig.markDirty()
        return
    }
    if (!inputSettled()) return
    val module = openSettingsModule ?: return
    for (row in settingsRows(module, panelX() + categoryWidth(), panelY())) {
        if (range != null && row is RangeRow && row.setting === range) {
            row.slider?.let { applyRangeSlider(range, draggingRangeHigh, it, mouseX) }
            return
        }
        if (slider != null && row is NumberRow && row.setting === slider) {
            row.slider?.let { applyNumberSlider(slider, it, mouseX) }
            return
        }
        if (picker != null && row is ColorRow && row.setting === expandedColorSetting) {
            row.picker?.let { applyPicker(row.setting, it, mouseX, mouseY) }
            return
        }
    }
}

/** A module action (for example "Edit Class Colors") may point the saved view at another module; open it. The view was saved just before the action ran, so any difference came from the action. */
internal fun ClickGuiScreen.followSavedView() {
    val category = ClickGuiState.category() ?: return
    val module = ClickGuiState.openModule()
    if (category == selectedCategory && module === openSettingsModule) return
    changeSearchQuery("")
    requestNavigation(
        ViewState(category, module, ClickGuiState.gridScroll(category), 0, null),
        Integer.compare(indexOf(category), indexOf(selectedCategory)),
    )
    logGuiDiagnostic("EVENT action=follow_view,category=${category.name},module=${module?.name()}")
}

internal fun ClickGuiScreen.applyNumberSlider(setting: NumberSetting, slider: Rect, mouseX: Int) {
    val fraction = (mouseX - slider.x) / slider.w.toFloat()
    val previous = setting.value()
    setting.setFraction(fraction)
    if (setting.value() != previous) invalidateSettingsLayout()
}

internal fun ClickGuiScreen.applyRangeSlider(setting: RangeSetting, high: Boolean, slider: Rect, mouseX: Int) {
    val fraction = (mouseX - slider.x) / slider.w.toFloat()
    val before = setting.low() to setting.high()
    if (high) setting.setHighFraction(fraction) else setting.setLowFraction(fraction)
    if (before != (setting.low() to setting.high())) invalidateSettingsLayout()
}

internal fun ClickGuiScreen.categoryRowBounds(panelX: Int, panelY: Int): List<Rect> {
    val rows = ArrayList<Rect>()
    val entries = categoryEntries()
    val width = categoryWidth()
    val rowHeight = categoryRowHeight()
    val top = contentTop(panelY) + categoryTopInset()
    for (i in entries.indices) rows.add(Rect(panelX, top + i * rowHeight, width, rowHeight))
    return rows
}

internal fun ClickGuiScreen.categoryRowHeight(): Int = ClickGuiScreenGeometry.categoryRowHeightForPanelHeight(panelHeight())

internal fun ClickGuiScreen.categoryTopInset(): Int = maxOf(8, Math.round(panelHeight() * 0.034f))

internal fun ClickGuiScreen.categoryViewportTop(panelY: Int): Int = contentTop(panelY)

/** Where the scrolling category rows end; an update notice reserves a line below them. */
internal fun ClickGuiScreen.categoryViewportBottom(panelY: Int): Int {
    val bottomReserve = if (UpdateChecker.bannerText() == null) gridInset() else CATEGORY_NOTICE_HEIGHT + gridInset()
    return panelY + panelHeight() - bottomReserve
}

internal fun ClickGuiScreen.categoryViewportHeight(panelY: Int): Int =
    maxOf(1, categoryViewportBottom(panelY) - categoryViewportTop(panelY))

/**
 * Swaps the whole screen to the other workspace. The view being left is written to its own saved state first and
 * the other workspace's saved view is loaded, so each workspace comes back exactly as it was left.
 */
internal fun ClickGuiScreen.switchWorkspace() {
    persistView()
    val target = ClickGuiState.workspace().otherWorkspace()
    markInteraction("Workspace " + target.name)
    playClick()
    ClickGuiState.setWorkspace(target)
    navigationQueue.clear()
    transitionFrom = null
    transitionTo = null
    expansionFrom = null
    expansionTo = null
    settingsLayoutTransition = null
    focusedTextSetting = null
    focusedNumberSetting = null
    focusedHexSetting = null
    selectingField = null
    draggingNumberSetting = null
    draggingRange = null
    draggingPicker = null
    draggingPreview = null
    changeSearchQuery("")
    selectedCategory = ClickGuiState.category() ?: Category.of(target)[0]
    openSettingsModule = ClickGuiState.openModule()
    expandedColorSetting = ClickGuiState.expandedColor()
    settingsScroll = ClickGuiState.settingsScroll()
    categoryScroll = ClickGuiState.categoryScroll()
    gridScroll = ClickGuiState.gridScroll(selectedCategory)
    gridScrollVisual = gridScroll.toDouble()
    settingsScrollVisual = settingsScroll.toDouble()
    orderedCategorySnapshot = null
    moduleSearch.invalidate()
    invalidateSettingsLayout()
    favoriteStateChanged()
    clampCategoryScroll()
    ModConfig.markDirty()
    logGuiDiagnostic("EVENT action=workspace,workspace=${target.name},category=${selectedCategory.name}")
}

internal fun ClickGuiScreen.categoryEntryAt(mouseX: Double, mouseY: Double, panelX: Int, panelY: Int): CategoryEntry? {
    if (mouseX < panelX || mouseX >= panelX + categoryWidth()) return null
    val top = categoryViewportTop(panelY)
    if (mouseY < top || mouseY >= top + categoryViewportHeight(panelY)) return null
    val rowHeight = categoryRowHeight()
    val rowsTop = contentTop(panelY) + categoryTopInset()
    val index = floor((mouseY - rowsTop + categoryScroll) / rowHeight).toInt()
    val entries = categoryEntries()
    if (index < 0 || index >= entries.size) return null
    val rowTop = rowsTop + index * rowHeight - categoryScroll
    if (mouseY < rowTop || mouseY >= rowTop + rowHeight) return null
    return entries[index]
}

internal fun ClickGuiScreen.clampCategoryScroll(): Int {
    val maxScroll = categoryMaxScrollCurrent(categoryViewportHeight(panelY()))
    categoryScroll = categoryScroll.coerceIn(0, maxScroll)
    return categoryScroll
}

internal fun ClickGuiScreen.categoryContentHeightCurrent(): Int = categoryTopInset() + categoryEntries().size * categoryRowHeight()

internal fun ClickGuiScreen.categoryMaxScrollCurrent(viewportHeight: Int): Int = maxOf(0, categoryContentHeightCurrent() - maxOf(1, viewportHeight))

internal fun ClickGuiScreen.indexOf(category: Category): Int {
    val entries = categoryEntries()
    for (i in entries.indices) if (entries[i].isParent() && entries[i].category === category) return i
    return 0
}
