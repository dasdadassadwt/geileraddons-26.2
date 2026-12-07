package geiler.addons.client.gui

import geiler.addons.client.cosmetics.MinecraftSkinRules
import geiler.addons.client.cosmetics.MinecraftSkins
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.EditBox
import net.minecraft.network.chat.Component

/**
 * The skin view of the Cosmetics menu: adding skins (PNG, a player's skin, the one you wear now), then the saved skins as a
 * grid of cards like the cosmetics, each showing the whole skin. Clicking a card wears it on the real account; its
 * buttons switch the arm width, rename it or remove it.
 */
class SkinPanel(private val font: Font) {
    /** The Remove or Reset button waiting for its second click. */
    private var armed: Any? = null
    var name = ""

    /** The saved skin whose new name is typed in the name box, or null while the box takes a player name. */
    private var renaming: MinecraftSkins.Entry? = null
    private var hint = ""

    /** The card under the mouse last frame, and the last one clicked; the big preview shows the first, else the second. */
    private var hovered: MinecraftSkins.Entry? = null
    private var picked: MinecraftSkins.Entry? = null

    fun previewed(): MinecraftSkins.Entry? = (hovered ?: picked)?.takeIf { it in MinecraftSkins.entries() }

    /**
     * Draws from [y] down, reports each button to [target] and returns the height used. Cards outside [clipTop] ..
     * [clipBottom] are not drawn.
     */
    fun draw(graphics: GuiGraphicsExtractor, x: Int, y: Int, w: Int, mouseX: Int, mouseY: Int, nameBox: EditBox,
        clipTop: Int, clipBottom: Int, nameVisible: (Int) -> Boolean, target: (Int, Int, Int, Int, () -> Unit) -> Unit): Int {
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

        val entries = MinecraftSkins.entries()
        hovered = null
        val editing = renaming?.takeIf { it in entries }
        renaming = editing
        val wantedHint = if (editing != null) "New name" else "Player name"
        if (hint != wantedHint) {
            hint = wantedHint
            nameBox.setHint(Component.literal(wantedHint))
        }

        var row = y
        button("Pick PNG", x, row, 62, null) { MinecraftSkins.pickFile() }
        nameBox.x = x + 68
        nameBox.y = row
        nameBox.width = maxOf(40, w - 68 - 78)
        nameBox.visible = nameVisible(row)
        if (editing != null) {
            button("Rename", x + w - 72, row, 72, null) {
                MinecraftSkins.rename(editing, name)
                stopRenaming(nameBox)
            }
        } else {
            button("Copy Player", x + w - 72, row, 72, null) { MinecraftSkins.copyPlayer(name.trim()) }
        }
        row += 20
        button("Save Current Skin", x, row, 104, null) { MinecraftSkins.saveCurrent() }
        button(if (armed == RESET) "Click again to reset" else "Reset To Default Skin", x + 110, row, minOf(w - 110, 130), RESET) {
            MinecraftSkins.reset()
        }
        row += 20
        graphics.text(font, GuiTheme.fit(font, MinecraftSkins.status, w), x, row + 2, GuiTheme.TEXT_MUTED, false)
        row += 16

        if (entries.isEmpty()) {
            graphics.text(font, GuiTheme.fit(font, "No saved skins yet. Add one above or drop a PNG here.", w), x, row + 4, GuiTheme.TEXT_MUTED, false)
            return row + 16 - y
        }
        val columns = maxOf(1, (w + GAP) / (CARD_W + GAP))
        // A copy: Remove changes the list from a click on a target made here.
        for ((index, entry) in entries.toList().withIndex()) {
            val cx = x + (index % columns) * (CARD_W + GAP)
            val cy = row + (index / columns) * (CARD_H + GAP)
            if (cy + CARD_H < clipTop || cy > clipBottom) continue
            val worn = MinecraftSkins.wornId == entry.id
            val hovered = mouseY in clipTop until clipBottom && mouseX in cx until cx + CARD_W && mouseY in cy until cy + CARD_H
            val fill = if (hovered) GuiTheme.CARD_BG_HOVER else if (worn) GuiTheme.CARD_BG_ENABLED else GuiTheme.CARD_BG
            GuiTheme.roundedRectBordered(graphics, cx, cy, CARD_W, CARD_H, GuiTheme.RADIUS_SMALL, fill, fill,
                if (worn || entry === editing) GuiTheme.CARD_BORDER_ENABLED else GuiTheme.CARD_BORDER)
            if (hovered) this.hovered = entry
            val player = Minecraft.getInstance().player
            val texture = MinecraftSkins.texture(entry.id)
            // The 3D model draws outside the menu's clip, so a card cut by the list edge shows the flat view.
            if (player != null && texture != null && cy + 2 >= clipTop && cy + 68 <= clipBottom) {
                val yaw = (System.currentTimeMillis() % TURN_MS) * 360f / TURN_MS
                PlayerModelPreview.draw(graphics, player, cx + 4, cy + 2, cx + CARD_W - 4, cy + 68, 29, yaw, 0f, texture, entry.slim)
            } else {
                doll(graphics, MinecraftSkins.front(entry.id), cx + (CARD_W - MinecraftSkinRules.FRONT_W * DOLL) / 2, cy + 4)
            }
            graphics.centeredText(font, GuiTheme.fit(font, entry.name, CARD_W - 6), cx + CARD_W / 2, cy + 71,
                if (worn) GuiTheme.SLIDER_FILL else GuiTheme.TEXT_PRIMARY)
            // Buttons first, so their clicks are not taken by the card.
            val by = cy + CARD_H - 19
            button(if (entry.slim) "Slim" else "Wide", cx + 3, by, 23, null) { MinecraftSkins.toggleVariant(entry) }
            button("Name", cx + 27, by, 24, null) {
                if (renaming === entry) {
                    stopRenaming(nameBox)
                } else {
                    renaming = entry
                    nameBox.value = entry.name
                }
            }
            val remove = "remove:${entry.id}"
            button(if (armed == remove) "Sure" else "Del", cx + 52, by, 23, remove) { MinecraftSkins.remove(entry) }
            target(cx, cy, CARD_W, CARD_H) {
                armed = null
                picked = entry
                if (!MinecraftSkins.busy) MinecraftSkins.wear(entry)
            }
        }
        val rows = (entries.size + columns - 1) / columns
        return row + rows * (CARD_H + GAP) - y
    }

    private fun stopRenaming(nameBox: EditBox) {
        renaming = null
        nameBox.value = ""
    }

    /** The skin's front view, each pixel drawn as a [DOLL] x [DOLL] square. */
    private fun doll(graphics: GuiGraphicsExtractor, front: IntArray?, x: Int, y: Int) {
        if (front == null) return
        // shortcut: one fill per pixel (at most 512 per visible card); upload a texture per skin if the grid gets slow.
        for (i in front.indices) {
            val argb = front[i]
            if (argb ushr 24 == 0) continue
            val px = x + i % MinecraftSkinRules.FRONT_W * DOLL
            val py = y + i / MinecraftSkinRules.FRONT_W * DOLL
            graphics.fill(px, py, px + DOLL, py + DOLL, argb)
        }
    }

    private companion object {
        const val RESET = "reset"
        const val CARD_W = 78
        const val CARD_H = 101
        const val GAP = 8
        const val DOLL = 2
        /** One slow turn of a card's 3D player. */
        const val TURN_MS = 8000L
    }
}
