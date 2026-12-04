package geiler.addons.client.gui

import geiler.addons.client.cosmetics.MinecraftSkins
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.EditBox

/** The skin view of the Cosmetics menu: the saved skins, adding one, and wearing or resetting the real account skin. */
class SkinPanel(private val font: Font) {
    /** The Remove or Reset button waiting for its second click. */
    private var armed: Any? = null
    var name = ""

    /** Draws from [y] down, reports each button to [target] and returns the height used. */
    fun draw(graphics: GuiGraphicsExtractor, x: Int, y: Int, w: Int, mouseX: Int, mouseY: Int, nameBox: EditBox,
        nameVisible: (Int) -> Boolean, target: (Int, Int, Int, Int, () -> Unit) -> Unit): Int {
        fun button(label: String, bx: Int, by: Int, bw: Int, arm: Any?, action: () -> Unit) {
            val hovered = mouseX in bx until bx + bw && mouseY in by until by + 16
            GuiTheme.roundedRect(graphics, bx, by, bw, 16, 4, if (hovered) GuiTheme.BUTTON_HOVER else GuiTheme.CARD_BG)
            graphics.text(font, GuiTheme.fit(font, label, bw - 4), bx + (bw - minOf(font.width(label), bw - 4)) / 2, by + 4,
                if (MinecraftSkins.busy) GuiTheme.TEXT_MUTED else GuiTheme.TEXT_PRIMARY, false)
            target(bx, by, bw, 16) {
                if (arm == null) {
                    armed = null
                    action()
                } else if (armed == arm) {
                    armed = null
                    action()
                } else {
                    armed = arm
                }
            }
        }

        var row = y
        button("Pick PNG", x, row, 62, null) { MinecraftSkins.pickFile() }
        nameBox.x = x + 68
        nameBox.y = row
        nameBox.width = maxOf(40, w - 68 - 78)
        nameBox.visible = nameVisible(row)
        button("Copy Player", x + w - 72, row, 72, null) { MinecraftSkins.copyPlayer(name.trim()) }
        row += 20
        graphics.text(font, GuiTheme.fit(font, MinecraftSkins.status, w), x, row + 2, GuiTheme.TEXT_MUTED, false)
        row += 16

        val entries = MinecraftSkins.entries()
        if (entries.isEmpty()) {
            graphics.text(font, GuiTheme.fit(font, "No saved skins yet. Add one above or drop a PNG here.", w), x, row + 4, GuiTheme.TEXT_MUTED, false)
            row += ROW
        }
        // A copy: Remove changes the list from a click on a target made here.
        for (entry in entries.toList()) {
            GuiTheme.roundedRect(graphics, x, row, w, ROW - 3, GuiTheme.RADIUS_SMALL, GuiTheme.CARD_BG)
            face(graphics, MinecraftSkins.face(entry.id), x + 3, row + 1)
            graphics.text(font, GuiTheme.fit(font, entry.name, maxOf(20, w - 170)), x + 24, row + 5, GuiTheme.TEXT_PRIMARY, false)
            button(if (armed == "remove:${entry.id}") "Sure?" else "Remove", x + w - 50, row + 1, 48, "remove:${entry.id}") {
                MinecraftSkins.remove(entry)
            }
            button("Wear", x + w - 90, row + 1, 36, null) { MinecraftSkins.wear(entry) }
            button(if (entry.slim) "Slim" else "Classic", x + w - 140, row + 1, 46, null) { MinecraftSkins.toggleVariant(entry) }
            row += ROW
        }
        row += 4
        button(if (armed == RESET) "Click again to reset" else "Reset To Default Skin", x, row, minOf(w, 130), RESET) {
            MinecraftSkins.reset()
        }
        return row + 20 - y
    }

    /** The 8x8 head front, each pixel drawn as a 2x2 square. */
    private fun face(graphics: GuiGraphicsExtractor, face: IntArray?, x: Int, y: Int) {
        if (face == null) return
        for (i in 0 until 64) {
            val px = x + i % 8 * 2
            val py = y + i / 8 * 2
            graphics.fill(px, py, px + 2, py + 2, face[i])
        }
    }

    private companion object {
        const val ROW = 21
        const val RESET = "reset"
    }
}
