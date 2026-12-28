package geiler.addons.client.gui

import geiler.addons.client.config.ClickGuiState
import geiler.addons.client.gui.ClickGuiScreen.CategoryEntry
import geiler.addons.client.gui.ClickGuiScreen.Companion.CATEGORY_LABEL_X
import geiler.addons.client.gui.ClickGuiScreen.Companion.CATEGORY_MIN_WIDTH
import geiler.addons.client.gui.ClickGuiScreen.Companion.categoryEntries
import geiler.addons.client.gui.ClickGuiScreen.Companion.categoryLabel
import geiler.addons.client.gui.ClickGuiScreen.Rect
import geiler.addons.client.gui.ClickGuiScreen.TopBarIcon
import geiler.addons.client.gui.ClickGuiSettingsLayout.PADDING
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.impl.GeneralModule
import geiler.addons.client.module.impl.VisualModule
import geiler.addons.client.update.UpdateChecker
import java.util.Locale
import net.minecraft.client.gui.screens.Screen

/** Pose scale from design px (GUI scale 2) to the current GUI px; see [ClickGuiDesignScale]. */
internal fun ClickGuiScreen.designPose(): Float {
    val window = mc.window
    return ClickGuiDesignScale.poseScale(window.width, window.height, window.guiScale.toDouble(),
        VisualModule.INSTANCE.lockGuiScale().value())
}

/** Screen size in design px; every layout below works in these units. */
internal fun ClickGuiScreen.vw(): Int = ClickGuiDesignScale.virtualSize(width, designPose())

internal fun ClickGuiScreen.vh(): Int = ClickGuiDesignScale.virtualSize(height, designPose())

internal fun ClickGuiScreen.designDiagnostic(): String {
    val window = mc.window
    return "poseScale=${String.format(java.util.Locale.ROOT, "%.3f", designPose())},guiScale=${window.guiScale}," +
        "virtual=${vw()}x${vh()},panel=${panelX()}/${panelY()}/${panelWidth()}x${panelHeight()}," +
        "locked=${VisualModule.INSTANCE.lockGuiScale().value()}"
}

internal fun ClickGuiScreen.panelWidth(): Int = ClickGuiHeaderGeometry.panelWidthForScreen(vw())

internal fun ClickGuiScreen.panelHeight(): Int = ClickGuiHeaderGeometry.panelHeightForScreen(vh())

internal fun ClickGuiScreen.categoryWidth(): Int {
    val panelWidth = panelWidth()
    val panelHeight = panelHeight()
    if (categoryWidthCachedFont === font && categoryWidthCachedPanelWidth == panelWidth &&
        categoryWidthCachedPanelHeight == panelHeight
    ) return categoryWidthCachedValue

    var longestLabel = 0
    for (category in Category.values()) longestLabel = maxOf(longestLabel, font.width(categoryLabel(category)))
    // label inset + widest label + gap + favourite heart + its inset
    val labelRoom = CATEGORY_LABEL_X + longestLabel + 5 + categoryFavoriteSize() + 4
    categoryWidthCachedFont = font
    categoryWidthCachedPanelWidth = panelWidth
    categoryWidthCachedPanelHeight = panelHeight
    categoryWidthCachedValue = minOf(maxOf(1, panelWidth - 1), maxOf(CATEGORY_MIN_WIDTH, labelRoom))
    return categoryWidthCachedValue
}

internal fun ClickGuiScreen.moduleWidth(): Int = panelWidth() - categoryWidth()

internal fun ClickGuiScreen.settingsContentWidth(): Int = maxOf(1, moduleWidth() - 2 * (gridInset() + PADDING))

internal fun ClickGuiScreen.panelX(): Int = ClickGuiHeaderGeometry.panelOriginForScreen(vw(), panelWidth())

internal fun ClickGuiScreen.panelY(): Int = ClickGuiHeaderGeometry.panelOriginForScreen(vh(), panelHeight())

internal fun ClickGuiScreen.contentTop(outerPanelY: Int): Int = outerPanelY + headerHeight()

/** The header band grows by one row only while there is an update to talk about. */
internal fun ClickGuiScreen.headerHeight(): Int = baseHeaderHeight() +
    if (UpdateChecker.newerVersion() == null) 0 else maxOf(12, Math.round(panelHeight() * 0.023f))

internal fun ClickGuiScreen.baseHeaderHeight(): Int = ClickGuiHeaderGeometry.baseHeaderHeightForPanelHeight(panelHeight())

internal fun ClickGuiScreen.headerInsetX(): Int = ClickGuiHeaderGeometry.headerInsetXForPanelWidth(panelWidth())

internal fun ClickGuiScreen.updateDownloadRect(panelX: Int, panelY: Int): Rect {
    val scale = maxOf(1, Math.round(panelWidth() / 1357.0f * 100))
    val buttonWidth = maxOf(44, 68 * scale / 100)
    val infoWidth = maxOf(30, 38 * scale / 100)
    val x = panelX + panelWidth() - headerInsetX() - buttonWidth - 4 - infoWidth
    return Rect(
        maxOf(panelX + headerInsetX(), x), panelY + baseHeaderHeight() + 1,
        buttonWidth, maxOf(12, Math.round(panelHeight() * 0.019f)),
    )
}

internal fun ClickGuiScreen.updateInfoRect(panelX: Int, panelY: Int): Rect {
    val download = updateDownloadRect(panelX, panelY)
    return Rect(
        download.x + download.w + 3, download.y,
        maxOf(30, Math.round(panelWidth() * 0.028f)), download.h,
    )
}

internal fun ClickGuiScreen.searchRect(panelX: Int, panelY: Int): Rect =
    ClickGuiHeaderGeometry.searchRectForLayout(panelX, panelY, panelWidth(), panelHeight(), categoryWidth())

internal fun ClickGuiScreen.workspaceRect(panelX: Int, panelY: Int): Rect = topBarRect(panelX, panelY, TopBarIcon.WORKSPACE)

internal fun ClickGuiScreen.githubRect(panelX: Int, panelY: Int): Rect = topBarRect(panelX, panelY, TopBarIcon.GITHUB)

internal fun ClickGuiScreen.settingsGearRect(panelX: Int, panelY: Int): Rect = topBarRect(panelX, panelY, TopBarIcon.SETTINGS)

internal fun ClickGuiScreen.themeRect(panelX: Int, panelY: Int): Rect = topBarRect(panelX, panelY, TopBarIcon.THEME)

internal fun ClickGuiScreen.cosmeticsRect(panelX: Int, panelY: Int): Rect = topBarRect(panelX, panelY, TopBarIcon.COSMETICS)

internal fun ClickGuiScreen.discordRect(panelX: Int, panelY: Int): Rect = topBarRect(panelX, panelY, TopBarIcon.DISCORD)

internal fun ClickGuiScreen.moveElementsRect(panelX: Int, panelY: Int): Rect = topBarRect(panelX, panelY, TopBarIcon.MOVE_ELEMENTS)

internal fun ClickGuiScreen.settingsBackRect(x: Int, panelY: Int): Rect = settingsHeaderSurfaceRect(x, panelY)

internal fun ClickGuiScreen.settingsHeaderSurfaceRect(x: Int, panelY: Int): Rect {
    val viewport = gridViewport(x, panelY)
    val headerHeight = settingsHeaderHeight()
    return Rect(
        viewport.x + PADDING, viewport.y + 1,
        maxOf(1, viewport.w - PADDING * 2), maxOf(18, headerHeight - 5),
    )
}

internal fun ClickGuiScreen.settingsHeaderHeight(): Int = maxOf(22, Math.round(baseHeaderHeight() * 0.24f))

internal fun ClickGuiScreen.topBarRect(panelX: Int, panelY: Int, icon: TopBarIcon): Rect =
    ClickGuiHeaderGeometry.topBarRectForLayout(panelX, panelY, panelWidth(), panelHeight(), icon)

internal fun ClickGuiScreen.visibleModules(category: Category, filterId: String = ClickGuiState.moduleFilter(category)): List<Module> =
    moduleSearch.visibleModules(category, searchQuery, favoriteRevision,
        if (GeneralModule.INSTANCE.subcategoryTiles().value()) filterId else "all")

internal fun ClickGuiScreen.orderedCategories(): List<Category> {
    val snapshot = orderedCategorySnapshot
    if (snapshot != null && orderedCategoryFavoritesRevision == favoriteRevision) return snapshot
    val ordered = ClickGuiScreenCategoryBehavior.orderFavoriteCategories(
        Category.of(ClickGuiState.workspace()).toTypedArray(),
    )
    orderedCategorySnapshot = ordered
    orderedCategoryFavoritesRevision = favoriteRevision
    return ordered
}

internal fun ClickGuiScreen.categoryEntries(): List<CategoryEntry> = categoryEntries(orderedCategories(), emptySet())

internal fun ClickGuiScreen.favoriteStateChanged() {
    favoriteRevision++
}
