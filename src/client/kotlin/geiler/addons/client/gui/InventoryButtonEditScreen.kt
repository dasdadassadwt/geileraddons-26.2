package geiler.addons.client.gui

import geiler.addons.client.module.impl.InventoryButtonPlacement
import geiler.addons.client.module.impl.MacrosModule
import geiler.addons.client.module.impl.VisualModule
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

/**
 * The one editor for an inventory button: command, hover text, icon (item picker), a macro to run instead of a command,
 * and whether the click also closes the inventory. A command and a macro exclude each other, as they did in the old panel.
 */
class InventoryButtonEditScreen(
    private val parent: Screen?,
    initial: InventoryButtonPlacement?,
    private val onSave: (Result) -> Unit,
    private val onDelete: Runnable?,
) : Screen(Component.literal("Inventory Button")) {
    class Result(
        val macroId: Int,
        val command: String,
        val hover: String,
        val appearance: InventoryButtonPlacement.Appearance,
        val value: String,
        val closeInventory: Boolean,
    )

    private var macroId = initial?.macroId() ?: -1
    private var commandText = initial?.textAction().orEmpty()
    private var hoverText = initial?.hoverTooltip().orEmpty()
    private var appearance = initial?.appearance() ?: InventoryButtonPlacement.Appearance.ITEM
    private var iconValue = initial?.value() ?: "minecraft:stone"
    private var closeInventory = initial?.closeInventory() ?: false
    private var scroll = 0
    private var panel = GuiRect(0, 0, 1, 1)

    override fun isPauseScreen(): Boolean = false

    override fun init() {
        panel = panel()
        addRenderableWidget(box(panel.y + 36, "Command", commandText) { value ->
            commandText = value
            if (value.isNotBlank()) macroId = -1
        })
        addRenderableWidget(box(panel.y + 76, "Hover text", hoverText) { value -> hoverText = value })
    }

    private fun box(y: Int, label: String, initial: String, changed: (String) -> Unit): EditBox {
        val field = EditBox(font, panel.x + 12, y, panel.w - 24, 18, Component.literal(label))
        field.setMaxLength(256)
        field.setValue(initial)
        field.setResponder(changed)
        return field
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        VisualModule.INSTANCE.refreshTheme()
        panel = panel()
        graphics.fill(0, 0, width, height, GuiTheme.DIALOG_SHADE)
        GuiTheme.roundedRectBordered(
            graphics, panel.x, panel.y, panel.w, panel.h, GuiTheme.RADIUS,
            GuiTheme.PANEL_TOP, GuiTheme.PANEL_BOTTOM, GuiTheme.BORDER,
        )
        graphics.text(font, "Inventory Button", panel.x + 12, panel.y + 10, GuiTheme.TEXT_PRIMARY)
        graphics.text(font, "Command (/ sends a command, otherwise chat)", panel.x + 12, panel.y + 25, GuiTheme.TEXT_MUTED)
        graphics.text(font, "Hover text", panel.x + 12, panel.y + 65, GuiTheme.TEXT_MUTED)
        button(graphics, itemRect(), "Item Select", mouseX, mouseY)
        val select = itemRect()
        val stack = iconStack(iconValue)
        if (stack != null) graphics.item(stack, select.x + select.w + 8, select.y + 2)
        else graphics.text(font, iconValue.ifBlank { "?" }, select.x + select.w + 8, select.y + 6, GuiTheme.TEXT_MUTED)
        val tab = tabRect()
        GuiTheme.roundedRect(graphics, tab.x, tab.y, tab.w, tab.h, GuiTheme.RADIUS_SMALL, GuiTheme.CATEGORY_SELECTED)
        graphics.centeredText(font, "Macros", tab.x + tab.w / 2, tab.y + 3, GuiTheme.TEXT_ON_ACCENT)
        val toggle = toggleRect()
        graphics.outline(toggle.x, toggle.y, 10, 10, GuiTheme.TEXT_PRIMARY)
        if (closeInventory) graphics.fill(toggle.x + 2, toggle.y + 2, toggle.x + 8, toggle.y + 8, GuiTheme.TEXT_PRIMARY)
        graphics.text(font, "Close Current Inventory", toggle.x + 15, toggle.y + 1, GuiTheme.TEXT_PRIMARY)
        drawMacros(graphics, mouseX, mouseY)
        button(graphics, saveRect(), "Save", mouseX, mouseY)
        if (onDelete != null) button(graphics, deleteRect(), "Delete", mouseX, mouseY)
        button(graphics, cancelRect(), "Cancel", mouseX, mouseY)
        super.extractRenderState(graphics, mouseX, mouseY, partialTick)
    }

    private fun drawMacros(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val list = listRect()
        val macros = MacrosModule.INSTANCE.macros()
        scroll = scroll.coerceIn(0, maxOf(0, macros.size - ROWS))
        graphics.enableScissor(list.x, list.y, list.x + list.w, list.y + list.h)
        if (macros.isEmpty()) graphics.text(font, "No macros yet.", list.x + 4, list.y + 3, GuiTheme.TEXT_MUTED)
        for (row in 0 until ROWS) {
            val macro = macros.getOrNull(scroll + row) ?: break
            val y = list.y + row * ROW_HEIGHT
            val chosen = macro.id() == macroId
            val hover = list.contains(mouseX, mouseY) && mouseY >= y && mouseY < y + ROW_HEIGHT
            if (chosen || hover) {
                GuiTheme.roundedRect(
                    graphics, list.x, y, list.w, ROW_HEIGHT, GuiTheme.RADIUS_SMALL,
                    if (chosen) GuiTheme.CATEGORY_SELECTED else GuiTheme.CATEGORY_HOVER,
                )
            }
            graphics.text(
                font, GuiTheme.fit(font, macro.name(), list.w - 8), list.x + 4, y + 3,
                if (chosen || hover) GuiTheme.TEXT_ON_ACCENT else GuiTheme.TEXT_PRIMARY,
            )
        }
        graphics.disableScissor()
    }

    private fun button(graphics: GuiGraphicsExtractor, rect: GuiRect, label: String, mouseX: Int, mouseY: Int) {
        val hover = rect.contains(mouseX, mouseY)
        GuiTheme.roundedRect(
            graphics, rect.x, rect.y, rect.w, rect.h, GuiTheme.RADIUS_SMALL,
            if (hover) GuiTheme.BUTTON_HOVER else GuiTheme.BUTTON_BG,
        )
        graphics.centeredText(
            font, label, rect.x + rect.w / 2, rect.y + (rect.h - 8) / 2,
            if (hover) GuiTheme.TEXT_ON_ACCENT else GuiTheme.TEXT_PRIMARY,
        )
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val x = event.x().toInt()
        val y = event.y().toInt()
        if (event.button() == 0) {
            when {
                itemRect().contains(x, y) -> {
                    minecraft?.gui?.setScreen(
                        InventoryButtonPickerScreen(this, InventoryButtonPickerScreen.Mode.ITEM) { value ->
                            appearance = InventoryButtonPlacement.Appearance.ITEM
                            iconValue = value
                        },
                    )
                    return true
                }
                toggleRect().contains(x, y) || toggleLabelContains(x, y) -> {
                    closeInventory = !closeInventory
                    return true
                }
                listRect().contains(x, y) -> {
                    val macro = MacrosModule.INSTANCE.macros().getOrNull(scroll + (y - listRect().y) / ROW_HEIGHT)
                    if (macro != null) selectMacro(macro.id())
                    return true
                }
                saveRect().contains(x, y) -> {
                    save()
                    return true
                }
                onDelete != null && deleteRect().contains(x, y) -> {
                    minecraft?.gui?.setScreen(parent)
                    onDelete.run()
                    return true
                }
                cancelRect().contains(x, y) -> {
                    onClose()
                    return true
                }
            }
        }
        return super.mouseClicked(event, doubleClick)
    }

    private fun toggleLabelContains(x: Int, y: Int): Boolean {
        val toggle = toggleRect()
        return x >= toggle.x && x < toggle.x + 15 + font.width("Close Current Inventory") && y >= toggle.y && y < toggle.y + 10
    }

    private fun selectMacro(id: Int) {
        macroId = if (macroId == id) -1 else id
        if (macroId >= 0) {
            commandText = ""
            rebuildWidgets()
        }
    }

    private fun save() {
        val result = Result(macroId, commandText.trim(), hoverText.trim(), appearance, iconValue, closeInventory)
        minecraft?.gui?.setScreen(parent)
        onSave(result)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        if (!listRect().contains(mouseX.toInt(), mouseY.toInt())) return false
        scroll = (scroll - java.lang.Math.signum(scrollY).toInt()).coerceIn(0, maxOf(0, MacrosModule.INSTANCE.macros().size - ROWS))
        return true
    }

    override fun onClose() {
        minecraft?.gui?.setScreen(parent)
    }

    private fun iconStack(value: String): ItemStack? {
        val item = InventoryButtonOverlay.registeredItem(value)
        return if (item == Items.AIR) null else ItemStack(item)
    }

    private fun panel(): GuiRect {
        val panelWidth = minOf(320, maxOf(1, width - 20))
        val panelHeight = minOf(PANEL_HEIGHT, maxOf(1, height - 20))
        return GuiRect((width - panelWidth) / 2, (height - panelHeight) / 2, panelWidth, panelHeight)
    }

    private fun itemRect() = GuiRect(panel.x + 12, panel.y + 100, 90, 20)

    private fun tabRect() = GuiRect(panel.x + 12, panel.y + 128, 54, 14)

    private fun toggleRect() = GuiRect(panel.x + 78, panel.y + 130, 10, 10)

    private fun listRect() = GuiRect(panel.x + 12, panel.y + 146, panel.w - 24, ROWS * ROW_HEIGHT)

    private fun saveRect() = GuiRect(panel.x + 12, panel.y + panel.h - 30, 70, 20)

    private fun deleteRect() = GuiRect(panel.x + panel.w / 2 - 35, panel.y + panel.h - 30, 70, 20)

    private fun cancelRect() = GuiRect(panel.x + panel.w - 82, panel.y + panel.h - 30, 70, 20)

    private companion object {
        const val ROWS = 4
        const val ROW_HEIGHT = 14
        const val PANEL_HEIGHT = 146 + ROWS * ROW_HEIGHT + 42
    }
}
