package geiler.addons.client.gui

import geiler.addons.client.config.ClickGuiState
import geiler.addons.client.gui.ClickGuiScreen.CardSummaryLayout
import geiler.addons.client.gui.ClickGuiScreen.Companion.CARD_LINE_HEIGHT
import geiler.addons.client.gui.ClickGuiScreen.Companion.CARD_PADDING
import geiler.addons.client.gui.ClickGuiScreen.Companion.CATEGORY_TEXT_SCALE
import geiler.addons.client.gui.ClickGuiScreen.Companion.FAVORITE_COLOR
import geiler.addons.client.gui.ClickGuiScreen.Companion.ICON_FAVORITE_FILLED
import geiler.addons.client.gui.ClickGuiScreen.Companion.ICON_FAVORITE_OUTLINE
import geiler.addons.client.gui.ClickGuiScreen.Companion.KEY_LABEL_MAX_WIDTH
import geiler.addons.client.gui.ClickGuiScreen.Companion.KEY_SQUARE_RADIUS
import geiler.addons.client.gui.ClickGuiScreen.Companion.KEY_TEXT_SCALE
import geiler.addons.client.gui.ClickGuiScreen.Companion.LINE_HEIGHT
import geiler.addons.client.gui.ClickGuiScreen.Companion.MODULE_TEXT_SCALE
import geiler.addons.client.gui.ClickGuiScreen.Companion.SCROLLBAR_GUTTER
import geiler.addons.client.gui.ClickGuiScreen.Companion.TEXT_HEIGHT
import geiler.addons.client.gui.ClickGuiScreen.Companion.cardControlHitRects
import geiler.addons.client.gui.ClickGuiScreen.Companion.cardSwitchRect
import geiler.addons.client.gui.ClickGuiScreen.Companion.cardTextRight
import geiler.addons.client.gui.ClickGuiScreen.Companion.cardWidthForGridViewport
import geiler.addons.client.gui.ClickGuiScreen.Companion.categoryEntries
import geiler.addons.client.gui.ClickGuiScreen.Companion.categoryHeartHitRect
import geiler.addons.client.gui.ClickGuiScreen.Companion.categoryLabel
import geiler.addons.client.gui.ClickGuiScreen.Companion.conciseSummary
import geiler.addons.client.gui.ClickGuiScreen.Companion.elapsedMillis
import geiler.addons.client.gui.ClickGuiScreen.Companion.keyBadgeLabel
import geiler.addons.client.gui.ClickGuiScreen.Companion.keySquareRect
import geiler.addons.client.gui.ClickGuiScreen.Companion.lerp
import geiler.addons.client.gui.ClickGuiScreen.Companion.moduleFavoriteHitRect
import geiler.addons.client.gui.ClickGuiScreen.Companion.textFit
import geiler.addons.client.gui.ClickGuiScreen.Rect
import geiler.addons.client.gui.ClickGuiScreen.TextSlice
import geiler.addons.client.gui.ClickGuiScreen.ViewState
import geiler.addons.client.gui.ClickGuiSettingsLayout.PADDING
import geiler.addons.client.gui.GuiTheme.BORDER
import geiler.addons.client.gui.GuiTheme.BUTTON_HOVER
import geiler.addons.client.gui.GuiTheme.CARD_BG
import geiler.addons.client.gui.GuiTheme.CARD_BG_ENABLED
import geiler.addons.client.gui.GuiTheme.CARD_BG_HOVER
import geiler.addons.client.gui.GuiTheme.CATEGORY_SELECTED
import geiler.addons.client.gui.GuiTheme.GROUP_HEADER
import geiler.addons.client.gui.GuiTheme.TEXT_MUTED
import geiler.addons.client.gui.GuiTheme.TEXT_ON_ACCENT
import geiler.addons.client.gui.GuiTheme.TEXT_PRIMARY
import geiler.addons.client.gui.GuiTheme.TEXT_WARN
import geiler.addons.client.gui.GuiTheme.lerpColor
import geiler.addons.client.gui.GuiTheme.roundedRect
import geiler.addons.client.gui.GuiTheme.withOpacity
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleCategoryFilter
import geiler.addons.client.module.ModuleKeybindManager
import geiler.addons.client.module.ModuleManager
import geiler.addons.client.module.ModuleRisk
import geiler.addons.client.module.Risk
import geiler.addons.client.module.impl.GeneralModule
import geiler.addons.client.update.UpdateChecker
import kotlin.math.ceil
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component
import net.minecraft.util.FormattedCharSequence

internal fun ClickGuiScreen.renderCategories(
    graphics: GuiGraphicsExtractor,
    font: Font,
    mouseX: Int,
    mouseY: Int,
    panelX: Int,
    panelY: Int,
    now: Long,
    motion: ClickGuiMotion,
) {
    val contentTop = contentTop(panelY)
    graphics.enableScissor(panelX, contentTop, panelX + categoryWidth(), panelY + panelHeight())
    val allRows = categoryRowBounds(panelX, panelY)
    val entries = categoryEntries()
    val fromView = transitionFrom
    val moving = fromView != null && fromView.category != selectedCategory
    if (moving) {
        val from = allRows[indexOf(fromView!!.category)]
        val to = allRows[indexOf(selectedCategory)]
        val progress = transitionProgress(now, motion)
        val y = Math.round(lerp(from.y, to.y, progress)) - categoryScroll
        roundedRect(graphics, to.x + 7, y, to.w - 7, to.h, componentRadius(), withOpacity(CATEGORY_SELECTED, 0.19f))
    }
    val viewportBottom = contentTop + categoryViewportHeight(panelY)
    // The rows scroll inside their own viewport so none can run under the workspace button.
    graphics.enableScissor(panelX, contentTop, panelX + categoryWidth(), viewportBottom)
    for (i in entries.indices) {
        val full = allRows[i]
        val y = full.y - categoryScroll
        if (y + full.h <= contentTop || y >= viewportBottom) continue
        val row = Rect(full.x, y, full.w, full.h)
        val entry = entries[i]
        val selected = entry.category === selectedCategory
        val hovered = row.contains(mouseX, mouseY)
        val favorite = categoryFavoriteRect(row)
        ClickGuiScreenRenderBehavior.renderCategoryRow(
            graphics, font, row.x, row.y, row.w, row.h, categoryLabel(entry.category),
            selected, !moving && selected, hovered, favorite.x, favorite.y, favorite.w, favorite.h,
            ClickGuiState.isFavorite(entry.category), categoryHeartHitRect(row, favorite).contains(mouseX, mouseY),
            componentRadius(), TEXT_HEIGHT, CATEGORY_TEXT_SCALE, FAVORITE_COLOR,
            ICON_FAVORITE_FILLED, ICON_FAVORITE_OUTLINE,
        )
    }
    graphics.disableScissor()
    val notice = UpdateChecker.bannerText()
    if (notice != null) {
        // Two short lines ("Update available" / "v2.4.0") so the notice never runs past the category column.
        val lines = notice.split(": ", limit = 2)
        val width = maxOf(1, categoryWidth() - 28)
        var y = panelY + panelHeight() - PADDING - TEXT_HEIGHT * lines.size - (lines.size - 1) * 2
        for (line in lines) {
            graphics.text(font, textFit(font, line, width), panelX + 14, y, TEXT_WARN)
            y += TEXT_HEIGHT + 2
        }
    }
    graphics.disableScissor()
}

internal fun ClickGuiScreen.renderView(
    graphics: GuiGraphicsExtractor,
    font: Font,
    mouseX: Int,
    mouseY: Int,
    rightX: Int,
    panelY: Int,
    now: Long,
    motion: ClickGuiMotion,
    lifecycle: Float,
) {
    val contentTop = contentTop(panelY)
    graphics.enableScissor(rightX, contentTop, rightX + moduleWidth(), panelY + panelHeight())
    val from = transitionFrom
    if (from != null) {
        val progress = transitionProgress(now, motion)
        val travel = moduleWidth() + 18
        val outgoingOffset = Math.round(-transitionDirection * travel * progress)
        val incomingOffset = Math.round(transitionDirection * travel * (1.0f - progress))
        renderViewAt(graphics, font, mouseX, mouseY, from, rightX, panelY, outgoingOffset,
            false, false, transitionStartedNanos, now, motion)
        renderViewAt(graphics, font, mouseX, mouseY, transitionTo!!, rightX, panelY, incomingOffset,
            false, true, transitionStartedNanos, now, motion)
        graphics.disableScissor()
        return
    }
    renderViewAt(graphics, font, mouseX, mouseY, currentView(), rightX, panelY, 0,
        true, true, viewEnteredNanos, now, motion)
    graphics.disableScissor()
}

internal fun ClickGuiScreen.renderViewAt(
    graphics: GuiGraphicsExtractor,
    font: Font,
    mouseX: Int,
    mouseY: Int,
    view: ViewState,
    rightX: Int,
    panelY: Int,
    offset: Int,
    hoverable: Boolean,
    entering: Boolean,
    entranceStart: Long,
    now: Long,
    motion: ClickGuiMotion,
) {
    val pose = graphics.pose()
    pose.pushMatrix()
    if (offset != 0) pose.translate(offset.toFloat(), 0.0f)
    val module = view.module
    if (module != null && ModuleManager.contains(view.category, module)) {
        val scroll = if (transitionFrom == null) settingsScrollVisual else view.settingsScroll.toDouble()
        val expanded = if (transitionFrom == null) renderedExpandedColor(now, motion) else view.expandedColor
        renderSettingsView(graphics, font, mouseX, mouseY, rightX, panelY, module, scroll,
            expanded, hoverable, now, motion)
    } else {
        val scroll = if (transitionFrom == null) gridScrollVisual else view.gridScroll.toDouble()
        if (isTilePage(view.category, view.filterId)) {
            renderSubcategoryTiles(graphics, font, mouseX, mouseY, view.category, rightX, panelY,
                scroll, hoverable, entering, entranceStart, now, motion)
        } else {
            renderModuleGrid(graphics, font, mouseX, mouseY, view.category, view.filterId, rightX, panelY,
                scroll, hoverable, entering, entranceStart, now, motion)
        }
    }
    pose.popMatrix()
}

internal fun ClickGuiScreen.renderModuleGrid(
    graphics: GuiGraphicsExtractor,
    font: Font,
    mouseX: Int,
    mouseY: Int,
    category: Category,
    filterId: String,
    x: Int,
    panelY: Int,
    scroll: Double,
    hoverable: Boolean,
    entering: Boolean,
    entranceStart: Long,
    now: Long,
    motion: ClickGuiMotion,
) {
    val viewport = gridCardViewport(x, panelY, category, filterId)
    val layout = moduleGridLayout(category, visibleModules(category, filterId))
    val maxScroll = maxOf(0, layout.contentHeight() - viewport.h)
    val appliedScroll = maxOf(0, minOf(maxScroll, Math.round(scroll).toInt()))
    val cards = visibleCardRects(layout, viewport, appliedScroll)
    val insideViewport = viewport.contains(mouseX, mouseY)
    if (hasBackRow(category, filterId)) {
        renderBackRow(graphics, font, mouseX, mouseY, x, panelY, category.displayName(), hoverable)
    }
    graphics.enableScissor(viewport.x, viewport.y, viewport.x + viewport.w, viewport.y + viewport.h)
    for (section in layout.sections()) {
        if (section.headingY() < 0) continue
        val headingY = viewport.y + section.headingY() - appliedScroll
        if (headingY + moduleSectionHeaderHeight() <= viewport.y || headingY >= viewport.y + viewport.h) continue
        renderModuleSectionHeading(graphics, font, section.section().label(), viewport, headingY)
    }
    for (card in cards) {
        val bounds = Rect(card.x(), card.y(), card.w(), card.h())
        if (bounds.y + bounds.h <= viewport.y || bounds.y >= viewport.y + viewport.h) continue
        val cardHoverable = hoverable && insideViewport
        withEntrance(graphics, bounds, card.index(), entering, entranceStart, now, motion) {
            renderCard(graphics, font, mouseX, mouseY, card, cardHoverable, now, motion)
        }
    }
    graphics.disableScissor()
    renderScrollbar(graphics, viewport, layout.contentHeight(), appliedScroll)
}

/** A category's landing page: one card per subcategory with its module count. */
internal fun ClickGuiScreen.renderSubcategoryTiles(
    graphics: GuiGraphicsExtractor,
    font: Font,
    mouseX: Int,
    mouseY: Int,
    category: Category,
    x: Int,
    panelY: Int,
    scroll: Double,
    hoverable: Boolean,
    entering: Boolean,
    entranceStart: Long,
    now: Long,
    motion: ClickGuiMotion,
) {
    val viewport = gridViewport(x, panelY)
    val sections = tileSections(category)
    val tiles = tileRects(category, x, panelY, scroll)
    val insideViewport = hoverable && viewport.contains(mouseX, mouseY)
    graphics.enableScissor(viewport.x, viewport.y, viewport.x + viewport.w, viewport.y + viewport.h)
    for (i in tiles.indices) {
        val bounds = tiles[i]
        val section = sections[i]
        withEntrance(graphics, bounds, i, entering, entranceStart, now, motion) {
            val hovered = insideViewport && bounds.contains(mouseX, mouseY)
            roundedRect(graphics, bounds.x, bounds.y, bounds.w, bounds.h, componentRadius(), if (hovered) CARD_BG_HOVER else CARD_BG)
            val textX = bounds.x + CARD_PADDING
            val titleY = bounds.y + CARD_PADDING
            val arrowX = bounds.x + bounds.w - CARD_PADDING - font.width("›")
            fitLabel(graphics, font, section.label ?: "", textX, titleY, maxOf(1, arrowX - textX - 4), TEXT_PRIMARY, false)
            graphics.text(font, "›", arrowX, bounds.y + (bounds.h - TEXT_HEIGHT) / 2, if (hovered) TEXT_PRIMARY else TEXT_MUTED, false)
            val count = section.modules.size
            val on = section.modules.count { it.showsToggleControl() && it.isEnabled() }
            val summary = (if (count == 1) "1 module" else "$count modules") + if (on > 0) " · $on on" else ""
            graphics.text(font, summary, textX, titleY + LINE_HEIGHT + 4, TEXT_MUTED, false)
        }
    }
    graphics.disableScissor()
    renderScrollbar(graphics, viewport, tilesHeight(category), Math.round(scroll).toInt())
}

/** Draws a card or tile through its staggered entrance: lifted and slightly smaller until it settles. */
private inline fun ClickGuiScreen.withEntrance(
    graphics: GuiGraphicsExtractor, bounds: Rect, index: Int, entering: Boolean, entranceStart: Long, now: Long,
    motion: ClickGuiMotion, draw: () -> Unit,
) {
    val entrance = if (entering) cardEntrance(index, entranceStart, now, motion) else 1.0f
    val lift = (1.0f - entrance) * if (motion == ClickGuiMotion.EXPRESSIVE) 10.0f else 5.0f
    val scale = 0.97f + 0.03f * if (motion == ClickGuiMotion.EXPRESSIVE) motion.spring(entrance) else entrance
    val pose = graphics.pose()
    pose.pushMatrix()
    pose.translate(bounds.x + bounds.w / 2.0f, bounds.y + bounds.h / 2.0f + lift)
    pose.scale(scale, scale)
    pose.translate(-(bounds.x + bounds.w / 2.0f), -(bounds.y + bounds.h / 2.0f))
    draw()
    pose.popMatrix()
}

internal fun ClickGuiScreen.renderModuleSectionHeading(graphics: GuiGraphicsExtractor, font: Font, label: String?, viewport: Rect, y: Int) {
    val heading = label ?: ""
    val titleY = y + (moduleSectionHeaderHeight() - TEXT_HEIGHT) / 2
    graphics.text(font, heading, viewport.x, titleY, TEXT_MUTED, false)
    val lineLeft = viewport.x + font.width(heading) + PADDING
    val lineRight = viewport.x + viewport.w - SCROLLBAR_GUTTER
    if (lineLeft < lineRight) {
        val lineY = y + moduleSectionHeaderHeight() / 2
        graphics.fill(lineLeft, lineY, lineRight, lineY + 1, withOpacity(BORDER, 0.9f))
    }
}

internal fun ClickGuiScreen.cardEntrance(index: Int, entranceStart: Long, now: Long, motion: ClickGuiMotion): Float {
    return motion.cardEntrance(index, elapsedMillis(entranceStart, now))
}

internal fun ClickGuiScreen.renderCard(
    graphics: GuiGraphicsExtractor,
    font: Font,
    mouseX: Int,
    mouseY: Int,
    card: ClickGuiModuleGrid.CardRect,
    hoverable: Boolean,
    now: Long,
    motion: ClickGuiMotion,
) {
    val module = card.module()
    val bounds = Rect(card.x(), card.y(), card.w(), card.h())
    val enabled = module.showsToggleControl() && module.isEnabled()
    val hovered = hoverable && bounds.contains(mouseX, mouseY)
    val pressed = hovered && motion != ClickGuiMotion.NONE && pressedCard === module
    val toggle = cardSwitchRect(bounds)
    val keybind = if (module.showsKeybindControl()) keybindRect(module, bounds) else null
    val hits = cardHitRects(module, bounds)
    val keybindHovered = hoverable && hits[2]?.contains(mouseX, mouseY) == true
    val pose = graphics.pose()
    pose.pushMatrix()
    if (pressed) {
        pose.translate(bounds.x + bounds.w / 2.0f, bounds.y + bounds.h / 2.0f)
        pose.scale(0.98f, 0.98f)
        pose.translate(-(bounds.x + bounds.w / 2.0f), -(bounds.y + bounds.h / 2.0f))
    }

    val edges = toggleEdges(module, enabled, now, motion)
    val position = edges[1].coerceIn(0.0f, 1.0f)
    var background = lerpColor(CARD_BG, CARD_BG_ENABLED, position)
    if (hovered) background = lerpColor(background, lerpColor(CARD_BG_HOVER, CARD_BG_ENABLED, position), 0.85f)
    val pulse = interactionPulse(module, now, motion)
    if (pulse > 0.0f) background = lerpColor(background, CARD_BG_HOVER, pulse * 0.65f)
    roundedRect(graphics, bounds.x, bounds.y, bounds.w, bounds.h, componentRadius(), background)

    val favorite = moduleFavoriteRect(module, bounds)
    val textX = bounds.x + CARD_PADDING
    val textWidth = maxOf(1, cardTextRight(bounds, if (module.showsToggleControl()) toggle else null, favorite) - textX)
    val titleY = bounds.y + CARD_PADDING
    val risk = module.risk()
    val badgeWidth = if (risk == Risk.NONE) 0 else RiskBadge.WIDTH + 3
    fitLabel(graphics, font, module.name(), textX, titleY, textWidth - badgeWidth, TEXT_PRIMARY, false)
    if (risk != Risk.NONE) {
        val badgeX = textX + textWidth - RiskBadge.WIDTH
        RiskBadge.draw(graphics, badgeX, titleY, risk)
        if (hoverable && RiskBadge.contains(badgeX, titleY, mouseX, mouseY)) {
            tooltipWrapped(graphics, font, ModuleRisk.note(risk), mouseX, mouseY)
        }
    }
    val summary = if (searchQuery.isBlank()) module.description()
        else module.category().displayName() + " · " + module.description()
    val summaryLines = cardSummaryLines(font, module, summary, textWidth)
    val summaryY = titleY + LINE_HEIGHT + 4
    // As many lines as the card has room for; a cut description ends in an ellipsis and shows in full on hover.
    val lineLimit = maxOf(1, (bounds.y + bounds.h - 4 - summaryY) / CARD_LINE_HEIGHT)
    val cut = summaryLines.size > lineLimit
    for (line in 0 until minOf(lineLimit, summaryLines.size)) {
        val text = if (cut && line == lineLimit - 1) {
            textFit(font, summaryLines.subList(line, summaryLines.size).joinToString(" ") + "…", textWidth)
        } else summaryLines[line]
        graphics.text(font, text, textX, summaryY + line * CARD_LINE_HEIGHT, TEXT_MUTED, false)
    }
    if ((cut || conciseSummary(summary) != ClickGuiScreen.oneLine(summary)) && hovered && hits.none { it?.contains(mouseX, mouseY) == true }) {
        tooltipWrapped(graphics, font, ClickGuiScreen.oneLine(summary), mouseX, mouseY)
    }

    val status = if (GeneralModule.INSTANCE.availabilityNotices().value()) module.inactiveReason() else null
    if (status != null && bounds.h >= 90) {
        val statusY = summaryY + minOf(lineLimit, summaryLines.size) * CARD_LINE_HEIGHT + 3
        if (keybind == null || statusY + TEXT_HEIGHT < keybind.y) {
            graphics.text(font, textFit(font, status, textWidth), textX, statusY, TEXT_WARN, false)
        }
    }

    if (keybind != null) {
        val binding = ModuleKeybindManager.isBinding(module)
        val unbound = !module.keybind().isBound()
        roundedRect(graphics, keybind.x, keybind.y, keybind.w, keybind.h, KEY_SQUARE_RADIUS,
            if (binding || keybindHovered) BUTTON_HOVER else GROUP_HEADER)
        val color = when {
            binding || keybindHovered -> TEXT_ON_ACCENT
            unbound -> TEXT_MUTED
            else -> TEXT_PRIMARY
        }
        ClickGuiScreenRenderBehavior.drawCenteredScaledText(
            graphics, font, textFit(font, keyLabel(module), KEY_LABEL_MAX_WIDTH), keybind.x + keybind.w / 2,
            keybind.y + (keybind.h - Math.round(TEXT_HEIGHT * KEY_TEXT_SCALE)) / 2, color, KEY_TEXT_SCALE,
        )
        if (keybindHovered && module === geiler.addons.client.module.impl.DungeonHelperModule.INSTANCE) {
            tooltip(graphics, "Press this key to open the Dungeon Guide editor.", mouseX, mouseY)
        }
    }
    if (module.showsToggleControl()) {
        GuiTheme.liquidSwitch(graphics, toggle.x, toggle.y, toggle.w, toggle.h, enabled, edges[0], edges[1], pressed)
    }
    renderFavoriteHeart(graphics, favorite, ClickGuiState.isFavorite(module), hoverable && hits[0]?.contains(mouseX, mouseY) == true)
    pose.popMatrix()
}

/** What a card's key square shows: the bound key, a dash when unbound, an ellipsis while listening. */
internal fun ClickGuiScreen.keyLabel(module: Module): String = when {
    ModuleKeybindManager.isBinding(module) -> "…"
    else -> keyBadgeLabel(module.keybind())
}

internal fun ClickGuiScreen.categoryFavoriteSize(): Int = maxOf(20, minOf(26, categoryRowHeight() - 4))

internal fun ClickGuiScreen.categoryFavoriteRect(row: Rect): Rect {
    val hitSize = maxOf(20, minOf(26, row.h - 4))
    return Rect(row.x + row.w - hitSize - 4, row.y + (row.h - hitSize) / 2, hitSize, hitSize)
}

internal fun ClickGuiScreen.moduleFavoriteRect(module: Module, card: Rect): Rect {
    val toggle = if (module.showsToggleControl()) cardSwitchRect(card) else null
    return moduleFavoriteHitRect(card, module.showsToggleControl(), toggle?.y ?: -1)
}

internal fun ClickGuiScreen.renderFavoriteHeart(graphics: GuiGraphicsExtractor, bounds: Rect, favorite: Boolean, hovered: Boolean) {
    ClickGuiScreenRenderBehavior.renderFavoriteHeart(
        graphics, bounds.x, bounds.y, bounds.w, bounds.h, favorite, hovered,
        FAVORITE_COLOR, TEXT_PRIMARY, TEXT_MUTED, ICON_FAVORITE_FILLED, ICON_FAVORITE_OUTLINE,
    )
}

internal fun ClickGuiScreen.cardGap(): Int = ClickGuiModuleGrid.CARD_GAP

internal fun ClickGuiScreen.keybindRect(module: Module, card: Rect): Rect = keySquareRect(
    card, module.showsToggleControl(), Math.round(minOf(font.width(keyLabel(module)), KEY_LABEL_MAX_WIDTH) * KEY_TEXT_SCALE),
)

/** Heart, switch and key click areas of one card (see [cardControlHitRects]). */
internal fun ClickGuiScreen.cardHitRects(module: Module, card: Rect): Array<Rect?> = cardControlHitRects(
    card, moduleFavoriteRect(module, card),
    if (module.showsToggleControl()) cardSwitchRect(card) else null,
    if (module.showsKeybindControl()) keybindRect(module, card) else null,
)

internal fun ClickGuiScreen.cardSummaryLines(font: Font, module: Module, summary: String, width: Int): List<String> {
    val cached = cardSummaryLayouts[module]
    if (cached != null && cached.font === font && cached.source == summary && cached.width == width) return cached.lines
    val lines = java.util.List.copyOf(
        font.splitter.splitLines(conciseSummary(summary), width, net.minecraft.network.chat.Style.EMPTY).map { it.string.trim() },
    )
    cardSummaryLayouts[module] = CardSummaryLayout(font, summary, width, lines)
    return lines
}

/**
 * A label fitted to [width] with an ellipsis; when it was cut and the mouse is on it, the full text shows as a tooltip.
 * The one way Click GUI labels are shortened, so none is cut without a way to read it.
 */
internal fun ClickGuiScreen.fitLabel(graphics: GuiGraphicsExtractor, font: Font, text: String, x: Int, y: Int, width: Int, color: Int, shadow: Boolean = true) {
    val shown = textFit(font, text, width)
    if (shadow) moduleText(graphics, font, shown, x, y, color) else graphics.text(font, shown, x, y, color, false)
    if (shown != text && transitionFrom == null && frameMouseX >= x && frameMouseX < x + width &&
        frameMouseY >= y - 1 && frameMouseY < y + TEXT_HEIGHT + 1
    ) tooltipWrapped(graphics, font, text, frameMouseX, frameMouseY)
}

internal fun ClickGuiScreen.moduleTextWidth(pixels: Int): Int = maxOf(1, ceil(pixels / MODULE_TEXT_SCALE).toInt())

internal fun ClickGuiScreen.moduleText(graphics: GuiGraphicsExtractor, font: Font, text: String, x: Int, y: Int, color: Int) {
    val pose = graphics.pose()
    pose.pushMatrix()
    pose.translate(x.toFloat(), y.toFloat())
    pose.scale(MODULE_TEXT_SCALE, MODULE_TEXT_SCALE)
    graphics.text(font, text, 0, 0, color)
    pose.popMatrix()
}

internal fun ClickGuiScreen.moduleText(graphics: GuiGraphicsExtractor, font: Font, text: FormattedCharSequence, x: Int, y: Int, color: Int) {
    val pose = graphics.pose()
    pose.pushMatrix()
    pose.translate(x.toFloat(), y.toFloat())
    pose.scale(MODULE_TEXT_SCALE, MODULE_TEXT_SCALE)
    graphics.text(font, text, 0, 0, color)
    pose.popMatrix()
}

internal fun ClickGuiScreen.moduleCenteredText(graphics: GuiGraphicsExtractor, font: Font, text: String, centerX: Int, y: Int, color: Int) {
    val pose = graphics.pose()
    pose.pushMatrix()
    pose.translate(centerX.toFloat(), y.toFloat())
    pose.scale(MODULE_TEXT_SCALE, MODULE_TEXT_SCALE)
    graphics.centeredText(font, text, 0, 0, color)
    pose.popMatrix()
}

internal fun ClickGuiScreen.visibleSlice(font: Font, text: String, cursor: Int, width: Int): TextSlice {
    val slice = ClickGuiTextEditing.visibleSlice(font, text, cursor, width)
    return TextSlice(slice.text, slice.start, slice.end)
}

internal fun ClickGuiScreen.cursorAtMouse(font: Font, text: String, mouseX: Double, textX: Int, width: Int, currentCursor: Int): Int =
    ClickGuiTextEditing.cursorAtMouse(font, text, mouseX, textX, width, currentCursor)

internal fun ClickGuiScreen.cursorAtMouse(
    font: Font, text: String, mouseX: Double, textX: Int, width: Int, currentCursor: Int, textScale: Float,
): Int = ClickGuiTextEditing.cursorAtMouse(font, text, mouseX, textX, width, currentCursor, textScale)

internal fun ClickGuiScreen.cardHeight(modules: List<Module>): Int = ClickGuiModuleGrid.cardHeightForPanelHeight(panelHeight())

internal fun ClickGuiScreen.cardColumns(): Int = ClickGuiModuleGrid.cardColumnsForModuleWidth(moduleWidth())

internal fun ClickGuiScreen.cardWidth(): Int {
    val inset = gridInset()
    val viewportWidth = maxOf(1, moduleWidth() - inset * 2)
    return cardWidthForGridViewport(viewportWidth, cardColumns(), cardGap())
}

internal fun ClickGuiScreen.gridInset(): Int = ClickGuiModuleGrid.GRID_INSET

internal fun ClickGuiScreen.gridViewport(x: Int, panelY: Int): Rect {
    val inset = gridInset()
    return Rect(
        x + inset, contentTop(panelY) + inset, maxOf(1, moduleWidth() - inset * 2),
        maxOf(1, panelHeight() - headerHeight() - inset * 2),
    )
}

/** A category with subcategories opens on their tiles; a search always lists modules directly. */
internal fun ClickGuiScreen.isTilePage(category: Category, filterId: String): Boolean =
    GeneralModule.INSTANCE.subcategoryTiles().value() && searchQuery.isBlank() && filterId == "all" &&
        ModuleCategoryFilter.children(category).isNotEmpty()

/** An open subcategory has a row above its cards that leads back to the tiles. */
internal fun ClickGuiScreen.hasBackRow(category: Category, filterId: String): Boolean =
    GeneralModule.INSTANCE.subcategoryTiles().value() && searchQuery.isBlank() &&
        ModuleCategoryFilter.resolve(category, filterId).id() != "all"

/** The non-empty subcategories of [category], one per tile and in tile order. */
internal fun ClickGuiScreen.tileSections(category: Category): List<ClickGuiModuleGrid.Section> =
    moduleSections(category, visibleModules(category, "all"))

private fun ClickGuiScreen.unscrolledTiles(category: Category): List<ClickGuiModuleGrid.TileRect> =
    ClickGuiModuleGrid.tileRects(tileSections(category).size, cardColumns(), cardWidth(), cardHeight(emptyList()), cardGap())

internal fun ClickGuiScreen.tilesHeight(category: Category): Int = unscrolledTiles(category).lastOrNull()?.let { it.y + it.h } ?: 0

internal fun ClickGuiScreen.tileRects(category: Category, x: Int, panelY: Int, scroll: Double): List<Rect> {
    val viewport = gridViewport(x, panelY)
    val applied = Math.round(scroll).toInt().coerceIn(0, maxOf(0, tilesHeight(category) - viewport.h))
    return unscrolledTiles(category).map { Rect(viewport.x + it.x, viewport.y + it.y - applied, it.w, it.h) }
}

/** The card grid sits below the back row of an open subcategory. */
internal fun ClickGuiScreen.gridCardViewport(
    x: Int, panelY: Int, category: Category, filterId: String = ClickGuiState.moduleFilter(category),
): Rect {
    val base = gridViewport(x, panelY)
    val shift = if (hasBackRow(category, filterId)) settingsHeaderHeight() else 0
    return Rect(base.x, base.y + shift, base.w, maxOf(1, base.h - shift))
}

/** Opens a subcategory, or the category's tiles for "all". */
internal fun ClickGuiScreen.openSubcategory(category: Category, filterId: String, direction: Int) {
    playClick()
    requestNavigation(ViewState(category, null, 0, 0, null, filterId), direction)
    persistView()
    logGuiDiagnostic("EVENT action=filter,filter=$filterId,${gridDiagnosticState(category)}")
}

internal fun ClickGuiScreen.moduleSectionHeaderHeight(): Int = 16

internal fun ClickGuiScreen.moduleSectionHeaderGap(): Int = 8

internal fun ClickGuiScreen.moduleSectionGap(): Int = 16

internal fun ClickGuiScreen.moduleSections(category: Category, modules: List<Module>): List<ClickGuiModuleGrid.Section> {
    if (moduleSectionCacheCategory === category && moduleSectionCacheModules === modules && moduleSectionCacheQuery == searchQuery) {
        return moduleSectionCache
    }
    val sections = ClickGuiModuleGrid.sections(category, modules, searchQuery)
    moduleSectionCacheCategory = category
    moduleSectionCacheModules = modules
    moduleSectionCacheQuery = searchQuery
    moduleSectionCache = java.util.List.copyOf(sections)
    return moduleSectionCache
}

internal fun ClickGuiScreen.moduleGridLayout(category: Category, modules: List<Module>): ClickGuiModuleGrid.Layout =
    ClickGuiModuleGrid.layout(moduleSections(category, modules), cardColumns(), cardHeight(modules), cardGap(),
        moduleSectionHeaderHeight(), moduleSectionHeaderGap(), moduleSectionGap())

internal fun ClickGuiScreen.gridContentHeight(category: Category, modules: List<Module>): Int =
    if (isTilePage(category, ClickGuiState.moduleFilter(category))) tilesHeight(category)
    else moduleGridLayout(category, modules).contentHeight()

internal fun ClickGuiScreen.cardRects(category: Category, modules: List<Module>, x: Int, panelY: Int, scroll: Double): List<ClickGuiModuleGrid.CardRect> {
    val viewport = gridCardViewport(x, panelY, category)
    val layout = moduleGridLayout(category, modules)
    val maxScroll = maxOf(0, layout.contentHeight() - viewport.h)
    val appliedScroll = maxOf(0, minOf(maxScroll, Math.round(scroll).toInt()))
    return ClickGuiModuleGrid.cardRects(layout, viewport.x, viewport.y, appliedScroll,
        cardColumns(), cardWidth(), cardHeight(modules), cardGap())
}

internal fun ClickGuiScreen.visibleCardRects(layout: ClickGuiModuleGrid.Layout, viewport: Rect, appliedScroll: Int): List<ClickGuiModuleGrid.CardRect> =
    ClickGuiModuleGrid.visibleCardRects(layout, viewport.x, viewport.y, viewport.h, appliedScroll,
        cardColumns(), cardWidth(), cardHeight(emptyList()), cardGap())

// ---- settings view ------------------------------------------------------------------
