package geiler.addons.client.gui

import geiler.addons.client.config.ClickGuiState
import geiler.addons.client.gui.ClickGuiScreen.Companion.COMPONENT_RADIUS
import geiler.addons.client.gui.ClickGuiScreen.Companion.DISCORD_BLURPLE
import geiler.addons.client.gui.ClickGuiScreen.Companion.ICON_CHEATS
import geiler.addons.client.gui.ClickGuiScreen.Companion.ICON_COSMETICS
import geiler.addons.client.gui.ClickGuiScreen.Companion.ICON_DISCORD
import geiler.addons.client.gui.ClickGuiScreen.Companion.ICON_GITHUB
import geiler.addons.client.gui.ClickGuiScreen.Companion.ICON_MOVE
import geiler.addons.client.gui.ClickGuiScreen.Companion.ICON_SETTINGS
import geiler.addons.client.gui.ClickGuiScreen.Companion.ICON_THEME
import geiler.addons.client.gui.ClickGuiScreen.Companion.LINE_HEIGHT
import geiler.addons.client.gui.ClickGuiScreen.Companion.PANEL_RADIUS
import geiler.addons.client.gui.ClickGuiScreen.Companion.TEXT_HEIGHT
import geiler.addons.client.gui.ClickGuiScreen.Companion.TOOLBAR_ICON_TEXTURE_SIZE
import geiler.addons.client.gui.ClickGuiScreen.Companion.numberText
import geiler.addons.client.gui.ClickGuiScreen.Companion.searchTextFontWidth
import geiler.addons.client.gui.ClickGuiScreen.Companion.searchTextInsetForHeight
import geiler.addons.client.gui.ClickGuiScreen.Companion.searchTextViewportWidth
import geiler.addons.client.gui.ClickGuiScreen.Companion.textFit
import geiler.addons.client.gui.ClickGuiScreen.Rect
import geiler.addons.client.gui.ClickGuiScreen.TopBarIcon
import geiler.addons.client.gui.GuiTheme.BUTTON_BG
import geiler.addons.client.gui.GuiTheme.BUTTON_HOVER
import geiler.addons.client.gui.GuiTheme.CARD_BG_HOVER
import geiler.addons.client.gui.GuiTheme.CATEGORY_SELECTED
import geiler.addons.client.gui.GuiTheme.GROUP_HEADER
import geiler.addons.client.gui.GuiTheme.PANEL_BOTTOM
import geiler.addons.client.gui.GuiTheme.PANEL_TOP
import geiler.addons.client.gui.GuiTheme.RADIUS_SMALL
import geiler.addons.client.gui.GuiTheme.TEXT_MUTED
import geiler.addons.client.gui.GuiTheme.TEXT_ON_ACCENT
import geiler.addons.client.gui.GuiTheme.TEXT_PRIMARY
import geiler.addons.client.gui.GuiTheme.TEXT_SECONDARY
import geiler.addons.client.gui.GuiTheme.TEXT_WARN
import geiler.addons.client.gui.GuiTheme.roundedRect
import geiler.addons.client.gui.GuiTheme.withOpacity
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleKeybindManager
import geiler.addons.client.update.UpdateChecker
import java.util.ArrayList
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.network.chat.Component

internal fun ClickGuiScreen.renderHeader(
    graphics: GuiGraphicsExtractor,
    font: Font,
    mouseX: Int,
    mouseY: Int,
    panelX: Int,
    panelY: Int,
    rightX: Int,
    now: Long,
    motion: ClickGuiMotion,
) {
    val search = searchRect(panelX, panelY)
    var version = UpdateChecker.currentVersion()
    if (version.isBlank()) version = "unknown"
    val versionX = ClickGuiHeaderGeometry.versionTextX(panelX, categoryWidth())
    graphics.text(
        font, textFit(font, "v$version", maxOf(1, search.x - versionX - 8)), versionX,
        panelY + (baseHeaderHeight() - TEXT_HEIGHT) / 2, TEXT_MUTED, false,
    )

    if (search.w > 0) {
        roundedRect(graphics, search.x, search.y, search.w, search.h, componentRadius(),
            if (searchFocused) CARD_BG_HOVER else GROUP_HEADER)
    }

    renderTopBarButton(graphics, workspaceRect(panelX, panelY), TopBarIcon.WORKSPACE,
        "Switch to " + ClickGuiState.workspace().switchLabel(), mouseX, mouseY)
    renderTopBarButton(graphics, githubRect(panelX, panelY), TopBarIcon.GITHUB, "Open the GitHub page", mouseX, mouseY)
    renderTopBarButton(graphics, discordRect(panelX, panelY), TopBarIcon.DISCORD, "Discord Chat (/ga discord), right-click: settings", mouseX, mouseY)
    renderTopBarButton(graphics, settingsGearRect(panelX, panelY), TopBarIcon.SETTINGS, "General settings", mouseX, mouseY)
    renderTopBarButton(graphics, themeRect(panelX, panelY), TopBarIcon.THEME, "Theme and colors", mouseX, mouseY)
    renderTopBarButton(graphics, cosmeticsRect(panelX, panelY), TopBarIcon.COSMETICS, "Cosmetics", mouseX, mouseY)
    renderTopBarButton(graphics, moveElementsRect(panelX, panelY), TopBarIcon.MOVE_ELEMENTS, "Move HUD elements", mouseX, mouseY)
    val newer = UpdateChecker.newerVersion()
    if (newer != null) {
        renderUpdateButton(graphics, font, updateDownloadRect(panelX, panelY), "Download", mouseX, mouseY)
        renderUpdateButton(graphics, font, updateInfoRect(panelX, panelY), "Info", mouseX, mouseY)
    }

    if (search.w > 0 && (searchFocused || searchQuery.isNotEmpty())) {
        val searchTextX = search.x + searchTextInsetForHeight(search.h)
        val searchTextWidth = searchTextFontWidth(search.w, search.h)
        val searchTextPixels = searchTextViewportWidth(search.w, search.h)
        val searchTextY = search.y + (search.h - TEXT_HEIGHT) / 2
        graphics.enableScissor(searchTextX, search.y + 2, searchTextX + searchTextPixels, search.y + search.h - 2)
        TextFieldInput.draw(
            graphics, font, searchQuery, searchCursor, searchAnchor,
            searchTextX, searchTextY, searchTextWidth, TEXT_PRIMARY, CATEGORY_SELECTED, searchFocused,
            shadow = false, caretTop = search.y + maxOf(3, search.h / 5),
            caretBottom = search.y + search.h - maxOf(3, search.h / 5),
            maxSelectionX = searchTextX + searchTextPixels,
        )
        graphics.disableScissor()
    }
}

/** A flat toolbar button: no outline, the accent fill on hover, and a short tooltip. */
internal fun ClickGuiScreen.renderTopBarButton(
    graphics: GuiGraphicsExtractor,
    bounds: Rect,
    icon: TopBarIcon,
    tooltip: String,
    mouseX: Int,
    mouseY: Int,
) {
    val hovered = bounds.contains(mouseX, mouseY)
    roundedRect(graphics, bounds.x, bounds.y, bounds.w, bounds.h, componentRadius(), if (hovered) BUTTON_HOVER else GROUP_HEADER)
    // The Discord mark keeps its brand blurple; the other icons follow the theme text color.
    val iconColor = if (hovered) TEXT_ON_ACCENT else if (icon == TopBarIcon.DISCORD) DISCORD_BLURPLE else TEXT_PRIMARY
    val texture = when (icon) {
        TopBarIcon.WORKSPACE -> ICON_CHEATS
        TopBarIcon.GITHUB -> ICON_GITHUB
        TopBarIcon.DISCORD -> ICON_DISCORD
        TopBarIcon.SETTINGS -> ICON_SETTINGS
        TopBarIcon.THEME -> ICON_THEME
        TopBarIcon.COSMETICS -> ICON_COSMETICS
        TopBarIcon.MOVE_ELEMENTS -> ICON_MOVE
    }
    val iconSize = minOf(32, maxOf(16, bounds.w - 16))
    val iconX = bounds.x + (bounds.w - iconSize) / 2
    val iconY = bounds.y + (bounds.h - iconSize) / 2
    val pose = graphics.pose()
    pose.pushMatrix()
    pose.translate(iconX.toFloat(), iconY.toFloat())
    pose.scale(iconSize / TOOLBAR_ICON_TEXTURE_SIZE.toFloat(), iconSize / TOOLBAR_ICON_TEXTURE_SIZE.toFloat())
    graphics.blit(
        RenderPipelines.GUI_TEXTURED, texture, 0, 0, 0.0f, 0.0f,
        TOOLBAR_ICON_TEXTURE_SIZE, TOOLBAR_ICON_TEXTURE_SIZE, TOOLBAR_ICON_TEXTURE_SIZE,
        TOOLBAR_ICON_TEXTURE_SIZE, iconColor,
    )
    pose.popMatrix()
    if (hovered) tooltip(graphics, tooltip, mouseX, mouseY)
}

/** Vanilla tooltips draw after the frame at the real GUI scale, so design-px coordinates are converted back. */
internal fun ClickGuiScreen.tooltip(graphics: GuiGraphicsExtractor, text: String, mouseX: Int, mouseY: Int) {
    val scale = designPose()
    graphics.setTooltipForNextFrame(Component.literal(text), Math.round(mouseX * scale), Math.round(mouseY * scale))
}

/** [tooltip] for long text: wrapped to a readable width instead of one line across the screen. */
internal fun ClickGuiScreen.tooltipWrapped(graphics: GuiGraphicsExtractor, font: net.minecraft.client.gui.Font, text: String, mouseX: Int, mouseY: Int) {
    val scale = designPose()
    graphics.setTooltipForNextFrame(font, font.split(Component.literal(text), TOOLTIP_WRAP_WIDTH), Math.round(mouseX * scale), Math.round(mouseY * scale))
}

private const val TOOLTIP_WRAP_WIDTH = 220

// ---- rendering ----------------------------------------------------------------------

internal fun ClickGuiScreen.componentRadius(): Int = COMPONENT_RADIUS

internal fun ClickGuiScreen.renderUpdateButton(
    graphics: GuiGraphicsExtractor,
    font: Font,
    bounds: Rect,
    label: String,
    mouseX: Int,
    mouseY: Int,
) {
    val hovered = bounds.contains(mouseX, mouseY)
    roundedRect(graphics, bounds.x, bounds.y, bounds.w, bounds.h, RADIUS_SMALL, if (hovered) BUTTON_HOVER else BUTTON_BG)
    graphics.centeredText(
        font, textFit(font, label, maxOf(1, bounds.w - 8)), bounds.x + bounds.w / 2,
        bounds.y + (bounds.h - TEXT_HEIGHT) / 2, if (hovered) TEXT_ON_ACCENT else TEXT_PRIMARY,
    )
}

internal fun ClickGuiScreen.renderChangelogOverlay(graphics: GuiGraphicsExtractor, font: Font, mouseX: Int, mouseY: Int) {
    if (!changelogOpen) return
    val panel = changelogPanelRect()
    graphics.fill(0, 0, vw(), vh(), withOpacity(0xFF000000.toInt(), 0.45f))
    roundedRect(graphics, panel.x, panel.y, panel.w, panel.h, PANEL_RADIUS, PANEL_TOP, PANEL_BOTTOM)
    val newer = UpdateChecker.newerVersion()
    val title = "GeilerAddons v${newer ?: "?"} is available"
    val currentVersion = UpdateChecker.currentVersion()
    val current = "You have v${if (currentVersion.isBlank()) "?" else currentVersion}"
    graphics.text(font, textFit(font, title, maxOf(1, panel.w - 24)), panel.x + 10, panel.y + 8, TEXT_WARN)
    graphics.text(font, textFit(font, current, maxOf(1, panel.w - 24)), panel.x + 10, panel.y + 19, TEXT_MUTED)

    val viewport = changelogViewport(panel)
    val lines = changelogLines()
    val contentHeight = lines.size * LINE_HEIGHT
    val maxScroll = maxOf(0, contentHeight - viewport.h)
    changelogScroll = changelogScroll.coerceIn(0.0, maxScroll.toDouble())
    graphics.enableScissor(viewport.x, viewport.y, viewport.x + viewport.w, viewport.y + viewport.h)
    for (index in lines.indices) {
        val lineY = viewport.y + index * LINE_HEIGHT - changelogScroll.toInt()
        if (lineY + LINE_HEIGHT < viewport.y || lineY > viewport.y + viewport.h) continue
        graphics.text(font, lines[index], viewport.x, lineY, TEXT_SECONDARY)
    }
    graphics.disableScissor()
    renderScrollbar(graphics, viewport, contentHeight, changelogScroll.toInt())
    graphics.text(font, "Escape or click outside to close", panel.x + 10, panel.y + panel.h - 13, TEXT_MUTED)
}

internal fun ClickGuiScreen.changelogPanelRect(): Rect {
    val panelW = minOf(maxOf(240, panelWidth() - 40), maxOf(200, vw() - 24))
    val panelH = minOf(maxOf(120, panelHeight() + 40), maxOf(100, vh() - 24))
    return Rect((vw() - panelW) / 2, (vh() - panelH) / 2, panelW, panelH)
}

internal fun ClickGuiScreen.changelogViewport(panel: Rect): Rect =
    Rect(panel.x + 10, panel.y + 32, maxOf(1, panel.w - 20), maxOf(1, panel.h - 50))

internal fun ClickGuiScreen.changelogLines(): List<String> {
    val notes = UpdateChecker.releaseNotes()
    val viewport = changelogViewport(changelogPanelRect())
    val key = "${vw()}\u0078${vh()}|${UpdateChecker.newerVersion()}|${notes.length}"
    if (key == changelogCacheKey) return changelogLines
    val wrapped = ArrayList<String>()
    for (line in java.util.regex.Pattern.compile("\n").split(notes, -1).asList()) {
        if (line.isEmpty()) {
            wrapped.add("")
            continue
        }
        var remaining = line
        while (font.width(remaining) > viewport.w) {
            var split = remaining.length
            while (split > 1 && font.width(remaining.substring(0, split)) > viewport.w) split--
            wrapped.add(remaining.substring(0, split))
            remaining = remaining.substring(split)
        }
        wrapped.add(remaining)
    }
    changelogCacheKey = key
    changelogLines = java.util.List.copyOf(wrapped)
    return changelogLines
}

internal fun ClickGuiScreen.openChangelog() {
    changelogOpen = true
    changelogScroll = 0.0
    changelogCacheKey = ""
}

internal fun ClickGuiScreen.closeChangelog() {
    changelogOpen = false
    changelogScroll = 0.0
}

internal fun ClickGuiScreen.renderBindingNotice(graphics: GuiGraphicsExtractor, font: Font) {
    val target = ModuleKeybindManager.bindingModule()?.name()
        ?: ModuleKeybindManager.bindingMacro()?.name() ?: return
    val boxW = minOf(420, maxOf(220, vw() - 24))
    val boxH = 30
    val boxX = (vw() - boxW) / 2
    val boxY = vh() - boxH - 12
    roundedRect(graphics, boxX, boxY, boxW, boxH, COMPONENT_RADIUS, BUTTON_HOVER)
    graphics.text(font, "Listening for a hotkey: ${textFit(font, target, boxW - 170)}", boxX + 8, boxY + 5, TEXT_ON_ACCENT)
    graphics.text(
        font, "Press and release a key; Escape clears; click the key field to cancel.",
        boxX + 8, boxY + 16, TEXT_ON_ACCENT,
    )
}

internal fun ClickGuiScreen.renderHoverTooltip(graphics: GuiGraphicsExtractor, font: Font, mouseX: Int, mouseY: Int) {
    val module = openSettingsModule ?: return
    if (closing || transitionFrom != null || !inputSettled()) return
    val viewport = settingsViewport(panelX() + categoryWidth(), panelY())
    if (!viewport.contains(mouseX, mouseY)) return
    for (row in settingsRows(module, panelX() + categoryWidth(), panelY())) {
        if (!row.getBounds().contains(mouseX, mouseY)) continue
        val description = settingTooltip(module, row)
        if (!description.isNullOrBlank()) tooltip(graphics, description, mouseX, mouseY)
        return
    }
}

internal fun ClickGuiScreen.settingTooltip(module: Module, row: Row): String? = when (row) {
    is GroupRow -> "Click to expand or collapse ${row.group.name}."
    is PreviewRow -> null
    is ColorRow -> "Click a colour to open its picker; drag the controls or enter a hex value."
    is NumberRow -> "Drag the slider or click the value field to enter a number between " +
        "${numberText(row.setting.min())} and ${numberText(row.setting.max())}. Press Enter to apply a typed value."
    is RangeRow -> module.settingTooltip(row.setting) ?: "Drag either end of the slider: each time the value is needed, one is drawn between the two ends."
    is ToggleRow -> module.settingTooltip(row.setting) ?: "Toggle ${row.setting.displayName()}."
    is ChoiceRow -> module.settingTooltip(row.setting)
        ?: "Click to choose the next value; right-click chooses the previous value."
    is TextRow -> if (row.setting.keybindCapture()) {
        "Click the field, then press the key or a middle or side mouse button to bind. Press Backspace or Delete to clear it."
    } else if (row.setting.soundPicker()) module.settingTooltip(row.setting)
        ?: "Click the field to search every sound and pick one; the play button previews the current sound."
    else module.settingTooltip(row.setting)
        ?: "Click the field and type ${row.setting.displayName()}. Press Enter to finish."
    is ActionRow -> row.action.description ?: "Click to run ${row.action.label}."
}
