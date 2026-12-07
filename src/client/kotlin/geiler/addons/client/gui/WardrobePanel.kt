package geiler.addons.client.gui

import geiler.addons.client.cosmetics.WardrobePreset
import geiler.addons.client.cosmetics.WardrobePresets
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.EditBox
import net.minecraft.network.chat.Component

/**
 * The Wardrobe view of the Cosmetics menu: save what you wear now (styles, each slot's settings, body sliders) under a
 * name, then click a preset to wear it. Each row can be renamed or deleted (two clicks). Built like [SkinPanel].
 */
class WardrobePanel(private val font: Font) {
    private var armed: Any? = null
    var name = ""
    private var renaming: WardrobePreset? = null
    private var hint = ""

    fun draw(graphics: GuiGraphicsExtractor, x: Int, y: Int, w: Int, mouseX: Int, mouseY: Int, nameBox: EditBox,
        clipTop: Int, clipBottom: Int, nameVisible: (Int) -> Boolean, target: (Int, Int, Int, Int, () -> Unit) -> Unit): Int {
        fun button(label: String, bx: Int, by: Int, bw: Int, arm: Any?, action: () -> Unit) {
            val hovered = mouseX in bx until bx + bw && mouseY in by until by + 16
            GuiTheme.roundedRect(graphics, bx, by, bw, 16, 4, if (hovered) GuiTheme.BUTTON_HOVER else GuiTheme.CARD_BG)
            graphics.text(font, GuiTheme.fit(font, label, bw - 4), bx + (bw - minOf(font.width(label), bw - 4)) / 2, by + 4,
                GuiTheme.TEXT_PRIMARY, false)
            target(bx, by, bw, 16) {
                if (arm == null || armed == arm) {
                    armed = null
                    action()
                } else {
                    armed = arm
                }
            }
        }

        val presets = WardrobePresets.all()
        val editing = renaming?.takeIf { it in presets }
        renaming = editing
        val wantedHint = if (editing != null) "New name" else "Preset name"
        if (hint != wantedHint) {
            hint = wantedHint
            nameBox.setHint(Component.literal(wantedHint))
        }

        var row = y
        nameBox.x = x
        nameBox.y = row
        nameBox.width = maxOf(40, w - 86)
        nameBox.visible = nameVisible(row)
        if (editing != null) {
            button("Rename", x + w - 80, row, 80, null) {
                WardrobePresets.rename(editing, name)
                stop(nameBox)
            }
        } else {
            button("Save Current", x + w - 80, row, 80, null) {
                WardrobePresets.saveCurrent(name)
                stop(nameBox)
            }
        }
        row += 20
        graphics.text(font, GuiTheme.fit(font, WardrobePresets.status, w), x, row + 2, GuiTheme.TEXT_MUTED, false)
        row += 16
        if (presets.isEmpty()) {
            graphics.text(font, GuiTheme.fit(font, "No presets yet. Name one above and press Save Current.", w), x, row + 4, GuiTheme.TEXT_MUTED, false)
            return row + 16 - y
        }
        // A copy: Delete changes the list from a click on a target made here.
        for (preset in presets.toList()) {
            if (row + ROW >= clipTop && row <= clipBottom) {
                val hovered = mouseY in clipTop until clipBottom && mouseX in x until x + w && mouseY in row until row + ROW - 3
                GuiTheme.roundedRectBordered(graphics, x, row, w, ROW - 3, GuiTheme.RADIUS_SMALL,
                    if (hovered) GuiTheme.CARD_BG_HOVER else GuiTheme.CARD_BG, if (hovered) GuiTheme.CARD_BG_HOVER else GuiTheme.CARD_BG,
                    if (preset === editing) GuiTheme.CARD_BORDER_ENABLED else GuiTheme.CARD_BORDER)
                graphics.text(font, GuiTheme.fit(font, preset.name, w - 90), x + 6, row + 6, GuiTheme.TEXT_PRIMARY, false)
                // Buttons first, so their clicks are not taken by the row.
                button("Name", x + w - 78, row + 1, 36, null) {
                    if (renaming === preset) stop(nameBox) else {
                        renaming = preset
                        nameBox.value = preset.name
                    }
                }
                val delete = "delete:${System.identityHashCode(preset)}"
                button(if (armed == delete) "Sure" else "Del", x + w - 40, row + 1, 36, delete) { WardrobePresets.delete(preset) }
                target(x, row, w, ROW - 3) {
                    armed = null
                    WardrobePresets.equip(preset)
                }
            }
            row += ROW
        }
        return row - y
    }

    private fun stop(nameBox: EditBox) {
        renaming = null
        nameBox.value = ""
    }

    private companion object {
        const val ROW = 21
    }
}
