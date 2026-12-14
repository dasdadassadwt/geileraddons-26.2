package geiler.addons.client.gui

import com.mojang.blaze3d.platform.InputConstants
import com.mojang.blaze3d.platform.NativeImage
import geiler.addons.GeilerAddons
import geiler.addons.client.access.AbstractContainerScreenAccess
import geiler.addons.client.access.AbstractRecipeBookScreenAccess
import geiler.addons.client.access.RecipeBookComponentAccess
import geiler.addons.client.config.ModConfig
import geiler.addons.client.macro.MacroDefinition
import geiler.addons.client.macro.MacroRunner
import geiler.addons.client.module.impl.InventoryButtonLayout
import geiler.addons.client.module.impl.InventoryButtonPlacement
import geiler.addons.client.module.impl.InventoryButtonRules
import geiler.addons.client.module.impl.InventoryButtonTextAction
import geiler.addons.client.module.impl.InventoryButtonsModule
import geiler.addons.client.module.impl.MacrosModule
import geiler.addons.client.module.impl.VisualModule
import geiler.addons.client.utility.JavaStringSemantics
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.AbstractRecipeBookScreen
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.util.ArrayList
import java.util.Collections
import java.util.HashMap
import java.util.HashSet
import java.util.Locale

/** Render and input bridge for the standard player InventoryScreen only. */
object InventoryButtonOverlay {
    private val PNG_TEXTURES: MutableMap<String, IconTexture> = HashMap()
    private val FAILED_PNGS: MutableSet<String> = HashSet()
    private const val EDIT_GRID_COLOR = 0x20FFFFFF
    private var editing = false
    private var selectedPlacementId = -1
    private var draggingId = -1
    private var dragMoved = false
    private var editorReturnScreen: Screen? = null
    private var editorInventoryScreen: InventoryScreen? = null

    /** Drops runtime texture handles before an imported profile or reset replaces icon files. */
    @JvmStatic
    fun clearIconTextureCache() {
        for (texture in PNG_TEXTURES.values) Minecraft.getInstance().getTextureManager().release(texture.id)
        PNG_TEXTURES.clear()
        FAILED_PNGS.clear()
    }

    @JvmStatic
    fun isEditing(): Boolean = editing

    @JvmStatic
    fun beginEditing() {
        beginEditing(-1, null, null)
    }

    @JvmStatic
    fun beginEditing(placementId: Int) {
        beginEditing(placementId, null, null)
    }

    @JvmStatic
    fun beginEditing(placementId: Int, returnScreen: Screen?, inventoryScreen: InventoryScreen?) {
        editing = true
        editorReturnScreen = returnScreen
        editorInventoryScreen = inventoryScreen
        draggingId = -1
        dragMoved = false
        selectedPlacementId = InventoryButtonsModule.INSTANCE.placement(placementId)?.id() ?: -1
    }

    @JvmStatic
    fun tick() {
        if (!editing) return
        val screen = Minecraft.getInstance().gui.screen()
        if (screen is InventoryScreen || screen is InventoryButtonEditScreen || screen is InventoryButtonPickerScreen) return
        stopEditing()
        editorReturnScreen = null
        editorInventoryScreen = null
    }

    /** Consumes only the inventory screen instance opened by the layout editor. */
    @JvmStatic
    fun consumeEditorReturnScreen(screen: InventoryScreen): Screen? {
        if (screen !== editorInventoryScreen) return null
        val parent = editorReturnScreen
        editorReturnScreen = null
        editorInventoryScreen = null
        return parent
    }

    @JvmStatic
    fun stopEditing() {
        editing = false
        selectedPlacementId = -1
        draggingId = -1
        dragMoved = false
    }

    @JvmStatic
    fun listPngIcons(): List<String> {
        val directory = InventoryButtonsModule.INSTANCE.iconDirectory()
        try {
            Files.createDirectories(directory)
            Files.list(directory).use { paths ->
                return paths.filter { path -> Files.isRegularFile(path) }
                    .map { path -> path.fileName.toString() }
                    .filter { fileName -> InventoryButtonsModule.INSTANCE.isPngIconAllowed(fileName) }
                    .sorted(String.CASE_INSENSITIVE_ORDER)
                    .toList()
            }
        } catch (_: IOException) {
            return emptyList()
        } catch (_: SecurityException) {
            return emptyList()
        }
    }

    @JvmStatic
    fun render(
        screen: AbstractContainerScreen<*>,
        graphics: GuiGraphicsExtractor,
        mouseX: Int,
        mouseY: Int,
    ) {
        if (screen !is InventoryScreen) return
        VisualModule.INSTANCE.refreshTheme()
        val editSurface = editing
        val module = InventoryButtonsModule.INSTANCE
        if (!editSurface && !module.isEnabled()) return
        val left = left(screen)
        val top = top(screen)
        val screenWidth = graphics.guiWidth()
        val screenHeight = graphics.guiHeight()
        val placements = module.placements()
        val minecraft = Minecraft.getInstance()
        MacrosModule.INSTANCE.syncSettings()
        val bounds = vanillaBounds(screen)
        if (editSurface) drawGrid(graphics, left, top, screenWidth, screenHeight, bounds)

        for (placement in placements) {
            val valid = InventoryButtonLayout.isPlacementValid(
                placements, placement, screenWidth, screenHeight, left, top, bounds,
            )
            if (!valid) {
                if (editSurface) {
                    drawInvalidPlacement(graphics, placement, mouseX, mouseY, left, top, screenWidth, screenHeight)
                }
                continue
            }
            if (!editSurface && !placement.hasTextAction()
                && (placement.macroId() < 0 || MacrosModule.INSTANCE.macro(placement.macroId()) == null)
            ) continue
            val x = InventoryButtonLayout.placementPixelX(placement, left)
            val y = InventoryButtonLayout.placementPixelY(placement, top)
            val macro: MacroDefinition? = if (placement.macroId() < 0) null
            else MacrosModule.INSTANCE.macro(placement.macroId())
            val eligibility: InventoryButtonRules.Eligibility? = if (placement.hasTextAction()) null
            else MacroRunner.inventoryButtonEligibility(macro, minecraft, screen)
            val hovered = mouseX >= x && mouseX < x + InventoryButtonLayout.CELL_SIZE
                && mouseY >= y && mouseY < y + InventoryButtonLayout.CELL_SIZE
            drawButton(
                graphics, placement, macro, x, y, editSurface,
                eligibility == null || eligibility.eligible, placement.id() == selectedPlacementId, hovered, 255,
            )
            if (hovered) graphics.setTooltipForNextFrame(
                minecraft.font, buttonTooltip(placement, macro, eligibility, editSurface), mouseX, mouseY,
            )
        }

        if (editSurface) {
            val invalid = InventoryButtonLayout.invalidCount(placements, screenWidth, screenHeight, left, top, bounds)
            val hint = "Click an empty cell to add a button, a button to edit it, drag to move. Delete removes, Esc finishes." +
                if (invalid > 0) " R moves $invalid misplaced." else ""
            graphics.centeredText(minecraft.font, trim(hint, screenWidth - 8), screenWidth / 2, 4, GuiTheme.TEXT_MUTED)
        }
    }

    @JvmStatic
    fun mouseClicked(screen: AbstractContainerScreen<*>, event: MouseButtonEvent): Boolean {
        if (screen !is InventoryScreen) return false
        val module = InventoryButtonsModule.INSTANCE
        val left = left(screen)
        val top = top(screen)
        val screenWidth = screenWidth()
        val screenHeight = screenHeight()
        val placements = module.placements()
        val vanillaBounds = vanillaBounds(screen)

        if (editing) {
            val hit = InventoryButtonLayout.hit(
                placements, event.x(), event.y(), left, top, screenWidth, screenHeight, vanillaBounds,
            ) ?: InventoryButtonLayout.hitSaved(placements, event.x(), event.y(), left, top, screenWidth, screenHeight)
            if (hit != null) {
                // A click that is not dragged opens the editor on release.
                selectedPlacementId = hit.id()
                draggingId = if (event.button() == 0) hit.id() else -1
                dragMoved = false
                return true
            }
            if (event.button() != 0) return false
            val gridX = InventoryButtonLayout.gridX(event.x(), left)
            val gridY = InventoryButtonLayout.gridY(event.y(), top)
            if (!InventoryButtonLayout.fitsViewportAndBounds(
                    gridX, gridY, screenWidth, screenHeight, left, top, vanillaBounds,
                )
            ) return false
            if (InventoryButtonLayout.canPlace(
                    placements, -1, gridX, gridY, screenWidth, screenHeight, left, top, vanillaBounds,
                )
            ) openEditor(screen, null, gridX, gridY)
            return true
        }

        if (!module.isEnabled()) return false
        val hit = InventoryButtonLayout.hit(
            placements, event.x(), event.y(), left, top, screenWidth, screenHeight, vanillaBounds,
        ) ?: return false
        // Consume every click on a valid button so the inventory slot beneath it stays inert.
        if (event.button() == 0 && hit.hasTextAction()) {
            executeTextAction(hit.id(), hit.textAction())
            if (hit.closeInventory()) Minecraft.getInstance().gui.setScreen(null)
        } else if (event.button() == 0 && hit.macroId() >= 0) {
            val eligibility = MacroRunner.activateInventoryButton(hit.macroId())
            if (eligibility.eligible && hit.closeInventory()) Minecraft.getInstance().gui.setScreen(null)
        }
        return true
    }

    @JvmStatic
    fun mouseDragged(screen: AbstractContainerScreen<*>, event: MouseButtonEvent): Boolean {
        if (!editing || screen !is InventoryScreen || draggingId < 0 || event.button() != 0) return false
        val left = left(screen)
        val top = top(screen)
        val placement: InventoryButtonPlacement = InventoryButtonsModule.INSTANCE.placement(draggingId) ?: return true
        val gridX = InventoryButtonLayout.gridX(event.x(), left)
        val gridY = InventoryButtonLayout.gridY(event.y(), top)
        if (InventoryButtonLayout.canPlace(
                InventoryButtonsModule.INSTANCE.placements(), draggingId,
                gridX, gridY, screenWidth(), screenHeight(), left, top, vanillaBounds(screen),
            )
            && (placement.gridX() != gridX || placement.gridY() != gridY)
        ) {
            placement.setGrid(gridX, gridY)
            dragMoved = true
            ModConfig.markDirty()
        }
        return true
    }

    @JvmStatic
    fun keyPressed(screen: AbstractContainerScreen<*>, event: KeyEvent): Boolean {
        if (!editing || screen !is InventoryScreen) return false
        if (selectedPlacementId >= 0 && (event.key() == InputConstants.KEY_DELETE
                || event.key() == InputConstants.KEY_BACKSPACE)
        ) {
            deleteSelected()
            return true
        }
        if (event.key() == InputConstants.KEY_R) {
            reflow(InventoryButtonsModule.INSTANCE.placements(), left(screen), top(screen), vanillaBounds(screen))
            return true
        }
        return false
    }

    @JvmStatic
    fun mouseReleased(screen: AbstractContainerScreen<*>) {
        if (screen !is InventoryScreen) return
        val id = draggingId
        draggingId = -1
        if (!editing || id < 0 || dragMoved) return
        InventoryButtonsModule.INSTANCE.placement(id)?.let { openEditor(screen, it, 0, 0) }
    }

    @JvmStatic
    fun mouseReleased(screen: InventoryScreen) {
        mouseReleased(screen as AbstractContainerScreen<*>)
    }

    /** Opens the button editor for [existing], or for a new button at the free cell ([gridX], [gridY]). */
    private fun openEditor(screen: InventoryScreen, existing: InventoryButtonPlacement?, gridX: Int, gridY: Int) {
        val id = existing?.id() ?: -1
        Minecraft.getInstance().gui.setScreen(
            InventoryButtonEditScreen(
                screen,
                if (existing == null) null else InventoryButtonPlacement(existing),
                { result -> saveButton(id, gridX, gridY, result) },
                if (existing == null) null else Runnable { deleteSelected() },
            ),
        )
    }

    private fun saveButton(id: Int, gridX: Int, gridY: Int, result: InventoryButtonEditScreen.Result) {
        val module = InventoryButtonsModule.INSTANCE
        val target = module.placement(id) ?: run {
            if (result.command.isEmpty() && result.macroId < 0) return
            if (result.command.isNotEmpty()) module.createTextAction(result.command, gridX, gridY, result.appearance, result.value)
            else module.create(result.macroId, gridX, gridY, result.appearance, result.value)
        }
        target.setMacroId(if (result.command.isEmpty()) result.macroId else -1)
        target.setTextAction(result.command.ifEmpty { null })
        target.setAppearance(result.appearance, result.value)
        target.setHoverTooltip(result.hover)
        target.setCloseInventory(result.closeInventory)
        selectedPlacementId = target.id()
        ModConfig.markDirty()
    }

    /** Deletes the selected button. */
    private fun deleteSelected() {
        InventoryButtonsModule.INSTANCE.remove(selectedPlacementId)
        selectedPlacementId = -1
    }

    private fun reflow(
        placements: List<InventoryButtonPlacement>,
        left: Int,
        top: Int,
        blocked: List<InventoryButtonLayout.Bounds>,
    ) {
        val result = InventoryButtonLayout.reflowInvalid(placements, screenWidth(), screenHeight(), left, top, blocked)
        if (result.moved > 0) ModConfig.markDirty()
    }

    private fun drawGrid(
        graphics: GuiGraphicsExtractor,
        left: Int,
        top: Int,
        screenWidth: Int,
        screenHeight: Int,
        blocked: List<InventoryButtonLayout.Bounds>,
    ) {
        val originX = left + InventoryButtonLayout.FIRST_SLOT_X
        val originY = top + InventoryButtonLayout.FIRST_SLOT_Y
        val cellSize = InventoryButtonLayout.CELL_SIZE
        if (screenWidth <= 0 || screenHeight <= 0) return

        // Draw the lattice once as thin strokes instead of filling and outlining every cell. The
        // old per-cell path emitted several thousand GUI operations on a typical screen each frame.
        val minGridX = kotlin.math.ceil(-originX / cellSize.toDouble()).toInt()
        val minGridY = kotlin.math.ceil(-originY / cellSize.toDouble()).toInt()
        val maxGridX = kotlin.math.floor((screenWidth - 1 - originX) / cellSize.toDouble()).toInt()
        val maxGridY = kotlin.math.floor((screenHeight - 1 - originY) / cellSize.toDouble()).toInt()
        for (gridX in minGridX..maxGridX) {
            drawVerticalGridLine(graphics, originX + gridX * cellSize, screenHeight, blocked)
        }
        for (gridY in minGridY..maxGridY) {
            drawHorizontalGridLine(graphics, originY + gridY * cellSize, screenWidth, blocked)
        }
    }

    private fun drawVerticalGridLine(
        graphics: GuiGraphicsExtractor,
        x: Int,
        screenHeight: Int,
        blocked: List<InventoryButtonLayout.Bounds>,
    ) {
        var cursor = 0
        while (cursor < screenHeight) {
            var nextBlocked = screenHeight
            var coveredUntil = cursor
            for (bounds in blocked) {
                if (bounds == null || x < bounds.x || x >= bounds.x + bounds.width) continue
                val start = bounds.y
                val end = minOf(screenHeight, bounds.y + bounds.height)
                if (end <= cursor || start >= screenHeight) continue
                if (start <= cursor) coveredUntil = maxOf(coveredUntil, end)
                else nextBlocked = minOf(nextBlocked, start)
            }
            if (coveredUntil > cursor) {
                cursor = coveredUntil
            } else if (nextBlocked > cursor) {
                graphics.fill(x, cursor, x + 1, nextBlocked, EDIT_GRID_COLOR)
                cursor = nextBlocked
            } else {
                graphics.fill(x, cursor, x + 1, screenHeight, EDIT_GRID_COLOR)
                break
            }
        }
    }

    private fun drawHorizontalGridLine(
        graphics: GuiGraphicsExtractor,
        y: Int,
        screenWidth: Int,
        blocked: List<InventoryButtonLayout.Bounds>,
    ) {
        var cursor = 0
        while (cursor < screenWidth) {
            var nextBlocked = screenWidth
            var coveredUntil = cursor
            for (bounds in blocked) {
                if (bounds == null || y < bounds.y || y >= bounds.y + bounds.height) continue
                val start = bounds.x
                val end = minOf(screenWidth, bounds.x + bounds.width)
                if (end <= cursor || start >= screenWidth) continue
                if (start <= cursor) coveredUntil = maxOf(coveredUntil, end)
                else nextBlocked = minOf(nextBlocked, start)
            }
            if (coveredUntil > cursor) {
                cursor = coveredUntil
            } else if (nextBlocked > cursor) {
                graphics.fill(cursor, y, nextBlocked, y + 1, EDIT_GRID_COLOR)
                cursor = nextBlocked
            } else {
                graphics.fill(cursor, y, screenWidth, y + 1, EDIT_GRID_COLOR)
                break
            }
        }
    }

    private fun drawInvalidPlacement(
        graphics: GuiGraphicsExtractor,
        placement: InventoryButtonPlacement,
        mouseX: Int,
        mouseY: Int,
        left: Int,
        top: Int,
        screenWidth: Int,
        screenHeight: Int,
    ) {
        val x = InventoryButtonLayout.placementPixelX(placement, left)
        val y = InventoryButtonLayout.placementPixelY(placement, top)
        if (x < 0 || y < 0 || x + InventoryButtonLayout.CELL_SIZE > screenWidth
            || y + InventoryButtonLayout.CELL_SIZE > screenHeight
        ) return
        graphics.fill(x, y, x + InventoryButtonLayout.CELL_SIZE, y + InventoryButtonLayout.CELL_SIZE, 0x55D02030)
        graphics.outline(
            x, y, InventoryButtonLayout.CELL_SIZE, InventoryButtonLayout.CELL_SIZE,
            if (placement.id() == selectedPlacementId) 0xFFFFD65A.toInt() else 0xFFFF5555.toInt(),
        )
        graphics.fill(x + 5, y + 4, x + 13, y + 6, 0xFFFF5555.toInt())
        graphics.fill(x + 5, y + 11, x + 13, y + 13, 0xFFFF5555.toInt())
        graphics.fill(x + 8, y + 6, x + 10, y + 11, 0xFFFF5555.toInt())
        if (mouseX >= x && mouseX < x + InventoryButtonLayout.CELL_SIZE
            && mouseY >= y && mouseY < y + InventoryButtonLayout.CELL_SIZE
        ) {
            val macro: MacroDefinition? = if (placement.macroId() < 0) null
            else MacrosModule.INSTANCE.macro(placement.macroId())
            val lines = ArrayList<String>()
            if (!JavaStringSemantics.isBlank(placement.hoverTooltip())) lines.add(placement.hoverTooltip())
            lines.add(
                if (placement.hasTextAction()) "Text action: ${placement.textAction()}"
                else if (macro == null) "Unassigned button" else macro.name(),
            )
            lines.add("Invalid saved position · drag or use Reflow")
            graphics.setTooltipForNextFrame(
                Minecraft.getInstance().font,
                Component.literal(java.lang.String.join("\n", lines)),
                mouseX,
                mouseY,
            )
        }
    }

    private fun drawButton(
        graphics: GuiGraphicsExtractor,
        placement: InventoryButtonPlacement,
        macro: MacroDefinition?,
        x: Int,
        y: Int,
        edit: Boolean,
        eligible: Boolean,
        selected: Boolean,
        hovered: Boolean,
        alpha: Int,
    ) {
        val themed = VisualModule.INSTANCE.themeSurfaces().value()
        val backgroundAlpha = minOf(alpha, 208)
        val defaultRgb = if (edit) {
            if (eligible) 0x00181B23 else 0x003A1C1C
        } else {
            if (eligible) 0x00181B23 else 0x003C2525
        }
        val surfaceRgb = if (themed) GuiTheme.BUTTON_BG and 0x00FFFFFF else defaultRgb
        graphics.fill(x, y, x + 18, y + 18, (backgroundAlpha shl 24) or surfaceRgb)
        val border = if (selected) 0xFFFFD65A.toInt() else if (hovered) 0xFFFFFFFF.toInt()
        else if (eligible) {
            if (themed) GuiTheme.withOpacity(GuiTheme.CATEGORY_SELECTED, 0.85f) else 0xFFC5C7D2.toInt()
        } else 0xFFE07070.toInt()
        graphics.outline(x, y, InventoryButtonLayout.CELL_SIZE, InventoryButtonLayout.CELL_SIZE, border)
        if (placement.macroId() < 0 && !placement.hasTextAction()) {
            graphics.centeredText(Minecraft.getInstance().font, "?", x + 9, y + 5, 0xFFFFD65A.toInt())
        } else {
            drawAppearance(graphics, placement, x, y)
        }
        if (edit && macro == null && placement.macroId() >= 0) {
            graphics.fill(x, y, x + 18, y + 18, 0x88000000.toInt())
        }
    }

    private fun drawAppearance(graphics: GuiGraphicsExtractor, placement: InventoryButtonPlacement, x: Int, y: Int) {
        when (placement.appearance()) {
            InventoryButtonPlacement.Appearance.ITEM -> {
                val item = registeredItem(placement.value())
                if (item != Items.AIR) graphics.item(ItemStack(item), x + 1, y + 1)
                else graphics.centeredText(Minecraft.getInstance().font, "?", x + 9, y + 5, 0xFFFF7777.toInt())
            }
            InventoryButtonPlacement.Appearance.TEXT -> {
                var label = placement.value()
                if (JavaStringSemantics.isBlank(label)) label = "?"
                graphics.pose().pushMatrix()
                graphics.pose().translate((x + 1).toFloat(), (y + 4).toFloat())
                graphics.pose().scale(0.55f, 0.55f)
                graphics.centeredText(Minecraft.getInstance().font, trim(label, 26), 14, 8, 0xFFFFFFFF.toInt())
                graphics.pose().popMatrix()
            }
            InventoryButtonPlacement.Appearance.PNG -> drawPng(graphics, placement.value(), x + 1, y + 1)
        }
    }

    internal fun registeredItem(value: String?): Item {
        val id = Identifier.tryParse(value ?: "") ?: return Items.AIR
        if (!BuiltInRegistries.ITEM.keySet().contains(id)) return Items.AIR
        return BuiltInRegistries.ITEM.getValue(id) ?: Items.AIR
    }

    private fun drawPng(graphics: GuiGraphicsExtractor, fileName: String, x: Int, y: Int) {
        if (!InventoryButtonsModule.INSTANCE.isPngIconAllowed(fileName)) return
        val texture = pngTexture(fileName)
        if (texture == null) {
            graphics.centeredText(Minecraft.getInstance().font, "?", x + 8, y + 4, 0xFFFF7777.toInt())
            return
        }
        graphics.blit(
            RenderPipelines.GUI_TEXTURED, texture.id,
            x, y, 0f, 0f, 16, 16, texture.width, texture.height,
        )
    }

    private fun pngTexture(fileName: String): IconTexture? {
        val cached = PNG_TEXTURES[fileName]
        if (cached != null) return cached
        if (FAILED_PNGS.contains(fileName) || PNG_TEXTURES.size >= 128) return null
        val directory = InventoryButtonsModule.INSTANCE.iconDirectory().toAbsolutePath().normalize()
        val path = directory.resolve(fileName).normalize()
        if (!path.startsWith(directory)) return null
        try {
            val size = Files.size(path)
            if (size <= 0 || size > 4 * 1024 * 1024) throw IOException("PNG exceeds the 4 MiB icon limit")
            val image = Files.newInputStream(path).use { input -> NativeImage.read(input) }
            if (image.width < 1 || image.height < 1 || image.width > 1024 || image.height > 1024
                || image.width.toLong() * image.height.toLong() > 1_048_576L
            ) {
                image.close()
                throw IOException("PNG dimensions exceed the 1024×1024 icon limit")
            }
            val id = GeilerAddons.id("inventory_button_icons/${textureKey(fileName)}")
            Minecraft.getInstance().getTextureManager().register(
                id,
                DynamicTexture({ "GeilerAddons inventory icon $fileName" }, image),
            )
            val created = IconTexture(id, image.width, image.height)
            PNG_TEXTURES[fileName] = created
            return created
        } catch (_: IOException) {
            FAILED_PNGS.add(fileName)
            return null
        } catch (_: RuntimeException) {
            FAILED_PNGS.add(fileName)
            return null
        }
    }

    private fun textureKey(value: String): String {
        return geiler.addons.client.utility.Sha256.hex(value, 12)
    }

    private fun vanillaBounds(screen: AbstractContainerScreen<*>): List<InventoryButtonLayout.Bounds> {
        val left = left(screen)
        val top = top(screen)
        val result = ArrayList<InventoryButtonLayout.Bounds>()
        result.add(InventoryButtonLayout.inventoryBounds(left, top, imageWidth(screen), imageHeight(screen)))
        if (screen is AbstractRecipeBookScreen<*>) {
            val recipeBook = (screen as AbstractRecipeBookScreenAccess).`geileraddons$getRecipeBookComponent`()
            if (recipeBook.isVisible()) {
                val invoker = recipeBook as RecipeBookComponentAccess
                result.add(
                    InventoryButtonLayout.inventoryBounds(
                        invoker.`geileraddons$getXOrigin`(),
                        invoker.`geileraddons$getYOrigin`(),
                        RecipeBookComponent.IMAGE_WIDTH,
                        RecipeBookComponent.IMAGE_HEIGHT,
                    ),
                )
            }
        }
        return Collections.unmodifiableList(result)
    }

    private fun left(screen: AbstractContainerScreen<*>): Int =
        (screen as AbstractContainerScreenAccess).`geileraddons$getLeftPos`()

    private fun top(screen: AbstractContainerScreen<*>): Int =
        (screen as AbstractContainerScreenAccess).`geileraddons$getTopPos`()

    private fun imageWidth(screen: AbstractContainerScreen<*>): Int =
        (screen as AbstractContainerScreenAccess).`geileraddons$getImageWidth`()

    private fun imageHeight(screen: AbstractContainerScreen<*>): Int =
        (screen as AbstractContainerScreenAccess).`geileraddons$getImageHeight`()

    private fun buttonTooltip(
        placement: InventoryButtonPlacement,
        macro: MacroDefinition?,
        eligibility: InventoryButtonRules.Eligibility?,
        editSurface: Boolean,
    ): Component {
        val lines = ArrayList<String>()
        if (!JavaStringSemantics.isBlank(placement.hoverTooltip())) lines.add(placement.hoverTooltip())
        if (placement.hasTextAction()) {
            lines.add("Text action: ${placement.textAction()}")
            lines.add(if (placement.textAction()!!.startsWith("/")) "Sends a command" else "Sends a chat message")
        } else {
            lines.add(if (macro == null) "Unassigned button" else macro.name())
        }
        if (eligibility != null && !eligibility.eligible) lines.add(eligibility.reason ?: "null")
        else if (editSurface) lines.add("Click to select · drag or use Move to reposition")
        else lines.add(if (placement.hasTextAction()) "Click to send" else "Click to run")
        return Component.literal(java.lang.String.join("\n", lines))
    }

    private fun executeTextAction(placementId: Int, raw: String?) {
        val module = InventoryButtonsModule.INSTANCE
        val dispatch = InventoryButtonTextAction.parse(raw)
        if (dispatch == null) {
            module.recordTextActionDispatch(
                placementId, null, raw?.length ?: 0, InventoryButtonsModule.TextActionDispatchOutcome.EMPTY,
            )
            return
        }
        val minecraft = Minecraft.getInstance()
        val player = minecraft.player
        val connection = player?.connection
        if (connection == null) {
            module.recordTextActionDispatch(
                placementId, dispatch.kind, raw?.length ?: 0,
                InventoryButtonsModule.TextActionDispatchOutcome.NO_CONNECTION,
            )
            return
        }
        if (dispatch.kind == InventoryButtonTextAction.Kind.COMMAND) {
            connection.sendCommand(dispatch.payload!!)
            module.recordTextActionDispatch(
                placementId, dispatch.kind, raw?.length ?: 0,
                InventoryButtonsModule.TextActionDispatchOutcome.COMMAND_SUBMITTED,
            )
        } else {
            connection.sendChat(dispatch.payload!!)
            module.recordTextActionDispatch(
                placementId, dispatch.kind, raw?.length ?: 0,
                InventoryButtonsModule.TextActionDispatchOutcome.CHAT_SUBMITTED,
            )
        }
    }

    private fun screenWidth(): Int = Minecraft.getInstance().window.guiScaledWidth

    private fun screenHeight(): Int = Minecraft.getInstance().window.guiScaledHeight

    private fun trim(value: String?, maxWidth: Int): String = GuiTheme.fit(Minecraft.getInstance().font, value, maxWidth)

    private data class IconTexture(val id: Identifier, val width: Int, val height: Int)
}

