package geiler.addons.client.gui

import geiler.addons.client.config.ModConfig
import geiler.addons.client.cosmetics.CosmeticIcons
import geiler.addons.client.cosmetics.CosmeticPiece
import geiler.addons.client.cosmetics.CosmeticSlot
import geiler.addons.client.cosmetics.CosmeticStyle
import geiler.addons.client.cosmetics.CustomCapeStore
import geiler.addons.client.cosmetics.MinecraftCapes
import java.nio.file.Path
import geiler.addons.client.module.ColorSetting
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.impl.CosmeticsModule
import geiler.addons.client.module.impl.VisualModule
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.world.entity.LivingEntity
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundEvents
import org.lwjgl.glfw.GLFW
import kotlin.math.max
import kotlin.math.min

/**
 * The Cosmetics menu (Click GUI top-bar wing button): your player on the left, a card per cosmetic on the
 * right. Clicking a card wears or removes it (a tick marks what you wear); its gear opens that slot's
 * settings. Pictures are drawn by [geiler.addons.client.cosmetics.CosmeticIconRenderer] in your colors.
 */
class CosmeticsScreen(private val parent: Screen?) : Screen(Component.literal("Cosmetics")) {
    private val module = CosmeticsModule.INSTANCE
    private var settingsScroll = 0

    /** The card list keeps its scroll across a slot's settings and across reopening the menu. */
    private var scroll: Int
        get() = if (wardrobeView) wardrobeScroll else if (skinView) skinScroll else if (editing == null) cardScroll else settingsScroll
        set(value) {
            if (wardrobeView) wardrobeScroll = value
            else if (skinView) skinScroll = value else if (editing == null) cardScroll = value else settingsScroll = value
        }
    /** The Wardrobe (saved outfit presets) view in place of the cards. */
    private var wardrobeView = false
    private var wardrobeScroll = 0
    private var wardrobeNameBox: EditBox? = null
    private val wardrobePanel by lazy { WardrobePanel(font) }
    /** The account skin view in place of the cards. */
    private var skinView = false
    private var skinScroll = 0
    private var skinNameBox: EditBox? = null
    private val skinPanel by lazy { SkinPanel(font) }
    private var contentHeight = 0
    private var editing: CosmeticSlot? = null
    private var dragging: NumberSetting? = null

    /** The color whose picker is dropped down under its row, its hit boxes as drawn last frame, and the held part. */
    private var openColor: ColorSetting? = null
    private var pickerSquare: Rect? = null
    private var pickerHue: Rect? = null
    /** While a picker part is held: true the saturation square, false the hue bar. */
    private var heldSquare: Boolean? = null
    private var hexBox: EditBox? = null
    private var syncingHex = false
    private var dragTrack: Rect? = null

    /** The scrollbar track and thumb as drawn last frame (null when everything fits); [barGrab] is where the thumb was taken. */
    private var barTrack: Rect? = null
    private var barThumb: Rect? = null
    private var barGrab: Int? = null

    /** The categories the player opened; every category starts collapsed. */
    private val openSections = HashSet<String>()

    /** Preview turn (degrees) set by dragging the player; [turning] while the drag is held. */
    private var turning = false
    private val icons = HashMap<CosmeticStyle, Icon>()

    private class Icon(val id: Identifier, val texture: DynamicTexture, var piece: CosmeticPiece?, var customGen: Long = -1L)

    private data class Rect(val x: Int, val y: Int, val w: Int, val h: Int) {
        fun contains(px: Double, py: Double): Boolean = px >= x && px < x + w && py >= y && py < y + h
        val right get() = x + w
        val bottom get() = y + h
    }

    /** Hit targets collected while drawing, so clicks match exactly what is on screen. */
    private val targets = ArrayList<Pair<Rect, () -> Unit>>()

    /** Index of the first target drawn inside the scissored content box; those only take clicks inside it. */
    private var contentTargetsFrom = 0
    private val sliders = ArrayList<Pair<Rect, NumberSetting>>()

    override fun isPauseScreen(): Boolean = false

    // ---- layout ---------------------------------------------------------------------------------

    private fun panel(): Rect {
        val w = min(width - 24, 600)
        val h = min(height - 24, 360)
        return Rect((width - w) / 2, (height - h) / 2, w, h)
    }

    private fun previewBox(panel: Rect): Rect = Rect(panel.x + 10, panel.y + 30, (panel.w * 0.3f).toInt(), panel.h - 40)

    private fun contentBox(panel: Rect): Rect {
        val preview = previewBox(panel)
        return Rect(preview.right + 10, panel.y + 30, panel.right - preview.right - 20, panel.h - 40)
    }

    override fun init() {
        MinecraftCapes.install()
        MinecraftCapes.refresh()
        val box = addRenderableWidget(EditBox(font, 0, 0, 60, 14, Component.literal("Hex color")))
        box.setMaxLength(6)
        box.visible = false
        box.setResponder { value ->
            val rgb = if (value.length == 6) value.toIntOrNull(16) else null
            if (!syncingHex && rgb != null) openColor?.set((rgb shr 16) and 0xFF, (rgb shr 8) and 0xFF, rgb and 0xFF, 255)
        }
        hexBox = box
        val name = addRenderableWidget(EditBox(font, 0, 0, 60, 16, Component.literal("Player name")))
        // Room for a saved skin's new name; Copy Player checks player names itself.
        name.setMaxLength(32)
        name.value = skinPanel.name
        name.setHint(Component.literal("Player name"))
        name.setResponder { skinPanel.name = it }
        name.visible = false
        skinNameBox = name
        val preset = addRenderableWidget(EditBox(font, 0, 0, 60, 16, Component.literal("Preset name")))
        preset.setMaxLength(geiler.addons.client.cosmetics.WardrobeRules.MAX_NAME)
        preset.value = wardrobePanel.name
        preset.setResponder { wardrobePanel.name = it }
        preset.visible = false
        wardrobeNameBox = preset
    }

    // ---- drawing --------------------------------------------------------------------------------

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        VisualModule.INSTANCE.refreshTheme()
        targets.clear()
        sliders.clear()
        pickerSquare = null
        pickerHue = null
        hexBox?.visible = false
        skinNameBox?.visible = false
        wardrobeNameBox?.visible = false
        if (editing == null) closePicker()
        graphics.fill(0, 0, width, height, GuiTheme.DIALOG_SHADE)
        val panel = panel()
        GuiTheme.roundedRectBordered(graphics, panel.x, panel.y, panel.w, panel.h, GuiTheme.RADIUS,
            GuiTheme.PANEL_TOP, GuiTheme.PANEL_BOTTOM, GuiTheme.BORDER)
        val back = Rect(panel.x + 10, panel.y + 8, 14 + font.width("Cosmetics"), 14)
        graphics.text(font, "‹  Cosmetics", back.x, back.y + 3,
            if (back.contains(mouseX.toDouble(), mouseY.toDouble())) GuiTheme.TEXT_PRIMARY else GuiTheme.TEXT_SECONDARY, false)
        targets.add(back to {
            if (wardrobeView) wardrobeView = false else if (skinView) skinView = false else if (editing != null) editing = null else onClose()
        })
        if (skinView) {
            val note = "Changes your real skin; everyone sees it"
            graphics.text(font, note, panel.right - 10 - font.width(note), back.y + 3, GuiTheme.TEXT_MUTED, false)
        }
        val skin = Rect(back.right + 14, back.y, font.width("Skin  ›") + 10, 14)
        GuiTheme.roundedRect(graphics, skin.x, skin.y, skin.w, skin.h, 4,
            if (skin.contains(mouseX.toDouble(), mouseY.toDouble())) GuiTheme.BUTTON_HOVER else GuiTheme.CARD_BG)
        graphics.text(font, "Skin  ›", skin.x + 5, skin.y + 3, GuiTheme.TEXT_PRIMARY, false)
        targets.add(skin to {
            editing = null
            wardrobeView = false
            skinView = !skinView
        })
        val wardrobe = Rect(skin.right + 6, back.y, font.width("Wardrobe  ›") + 10, 14)
        GuiTheme.roundedRect(graphics, wardrobe.x, wardrobe.y, wardrobe.w, wardrobe.h, 4,
            if (wardrobe.contains(mouseX.toDouble(), mouseY.toDouble())) GuiTheme.BUTTON_HOVER else GuiTheme.CARD_BG)
        graphics.text(font, "Wardrobe  ›", wardrobe.x + 5, wardrobe.y + 3, GuiTheme.TEXT_PRIMARY, false)
        targets.add(wardrobe to {
            editing = null
            skinView = false
            wardrobeView = !wardrobeView
            module.note("UI WARDROBE open=$wardrobeView")
        })
        val clear = Rect(wardrobe.right + 6, back.y, font.width("Clear") + 10, 14)
        GuiTheme.roundedRect(graphics, clear.x, clear.y, clear.w, clear.h, 4,
            if (clear.contains(mouseX.toDouble(), mouseY.toDouble())) GuiTheme.BUTTON_HOVER else GuiTheme.CARD_BG)
        graphics.text(font, "Clear", clear.x + 5, clear.y + 3, GuiTheme.TEXT_PRIMARY, false)
        targets.add(clear to {
            val worn = CosmeticSlot.entries.filter { module.worn(it) != null }
            for (slot in worn) changeWorn(slot) { module.takeOff(slot) }
            module.note("UI CLEAR_ALL slots=${worn.size}")
        })

        drawPreview(graphics, previewBox(panel), mouseX, mouseY)
        val content = contentBox(panel)
        // Clamp with last frame's height before drawing, so a resize or slot switch never draws one frame past the end.
        scroll = scroll.coerceIn(0, max(0, contentHeight - content.h))
        contentTargetsFrom = targets.size
        graphics.enableScissor(content.x, content.y, content.right, content.bottom)
        val editingSlot = editing
        contentHeight = if (wardrobeView) drawWardrobe(graphics, content, mouseX, mouseY)
        else if (skinView) drawSkins(graphics, content, mouseX, mouseY)
        else if (editingSlot == null) drawCards(graphics, content, mouseX, mouseY)
        else drawSettings(graphics, content, editingSlot, mouseX, mouseY)
        graphics.disableScissor()
        scroll = scroll.coerceIn(0, max(0, contentHeight - content.h))
        barTrack = null
        barThumb = null
        if (contentHeight > content.h) {
            val barH = max(16, content.h * content.h / contentHeight)
            val barY = content.y + (content.h - barH) * scroll / max(1, contentHeight - content.h)
            // A wider hit area than the drawn bar, so it is easy to grab and drag.
            val track = Rect(content.right + 1, content.y, 8, content.h)
            val thumb = Rect(track.x, barY, track.w, barH)
            val active = barGrab != null || thumb.contains(mouseX.toDouble(), mouseY.toDouble())
            graphics.fill(content.right + 3, barY, content.right + 7, barY + barH, if (active) GuiTheme.TEXT_SECONDARY else GuiTheme.SCROLLBAR)
            barTrack = track
            barThumb = thumb
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick)
    }

    private fun drawSkins(graphics: GuiGraphicsExtractor, box: Rect, mouseX: Int, mouseY: Int): Int {
        val nameBox = skinNameBox ?: return 0
        // The name box is a real widget drawn outside the scissor, so it only shows while its whole row is inside.
        return skinPanel.draw(graphics, box.x, box.y - scroll, box.w, mouseX, mouseY, nameBox, box.y, box.bottom,
            { row -> row >= box.y && row + 16 <= box.bottom }) { x, y, w, h, action -> targets.add(Rect(x, y, w, h) to action) }
    }

    private fun drawWardrobe(graphics: GuiGraphicsExtractor, box: Rect, mouseX: Int, mouseY: Int): Int {
        val nameBox = wardrobeNameBox ?: return 0
        return wardrobePanel.draw(graphics, box.x, box.y - scroll, box.w, mouseX, mouseY, nameBox, box.y, box.bottom,
            { row -> row >= box.y && row + 16 <= box.bottom }) { x, y, w, h, action -> targets.add(Rect(x, y, w, h) to action) }
    }

    private fun drawPreview(graphics: GuiGraphicsExtractor, box: Rect, mouseX: Int, mouseY: Int) {
        GuiTheme.roundedRect(graphics, box.x, box.y, box.w, box.h, GuiTheme.RADIUS_SMALL, GuiTheme.CARD_BG)
        val player = minecraft.player
        val toggleRow = Rect(box.x + 8, box.bottom - 22, box.w - 16, 14)
        if (player == null) {
            graphics.centeredText(font, "Join a world to see", box.x + box.w / 2, box.y + box.h / 2 - 10, GuiTheme.TEXT_MUTED)
            graphics.centeredText(font, "your player here", box.x + box.w / 2, box.y + box.h / 2, GuiTheme.TEXT_MUTED)
        } else {
            val area = Rect(box.x + 4, box.y + 6, box.w - 8, toggleRow.y - box.y - 10)
            val scale = (min(area.h / 2.4f, area.w / 1.2f)).toInt().coerceAtLeast(10)
            drawPlayer(graphics, area, scale, player)
            graphics.centeredText(font, "Drag to turn", box.x + box.w / 2, toggleRow.y - 12, GuiTheme.TEXT_MUTED)
        }
        val hosted = module.showHostedSetting()
        graphics.text(font, GuiTheme.fit(font, "Show others' cosmetics", toggleRow.w - 26), toggleRow.x, toggleRow.y + 3,
            GuiTheme.TEXT_SECONDARY, false)
        GuiTheme.toggleSwitch(graphics, toggleRow.right - 20, toggleRow.y + 1, 20, 12, hosted.value())
        targets.add(toggleRow to {
            hosted.setValue(!hosted.value())
            module.note("UI SHOW_HOSTED ${hosted.value()}")
        })
    }

    /**
     * The player like [InventoryScreen.extractEntityInInventoryFollowsMouse], but turned by dragging ([previewYaw],
     * [previewPitch]) instead of following the mouse; head and body face the same way.
     */
    private fun drawPlayer(graphics: GuiGraphicsExtractor, area: Rect, scale: Int, player: LivingEntity) {
        // In the skin view, the hovered or last clicked saved skin is shown on your player.
        val saved = if (skinView) skinPanel.previewed() else null
        PlayerModelPreview.draw(graphics, player, area.x, area.y, area.right, area.bottom, scale, previewYaw, previewPitch,
            saved?.let { geiler.addons.client.cosmetics.MinecraftSkins.texture(it.id) }, saved?.slim == true)
    }

    /**
     * The categories, each a dropdown that starts collapsed: a section per slot (Capes split into the mod's own and the
     * official Minecraft ones), then the body sliders. Returns the content height.
     */
    private fun drawCards(graphics: GuiGraphicsExtractor, box: Rect, mouseX: Int, mouseY: Int): Int {
        val columns = max(1, (box.w + CARD_GAP) / (CARD_W + CARD_GAP))
        var y = box.y - scroll
        val sections = CosmeticSlot.entries.flatMap { slot ->
            if (slot != CosmeticSlot.CAPE) listOf(slot.label to slot.styles())
            else slot.styles().partition { it.textureHash == null }.let { (own, minecraft) -> listOf("Capes" to own, "Minecraft Capes" to minecraft) }
        }
        for ((label, styles) in sections) {
            if (styles.isEmpty()) continue
            val open = sectionHeader(graphics, box, y, label, styles.size, mouseX, mouseY)
            y += SECTION_H
            if (!open) continue
            for ((index, style) in styles.withIndex()) {
                val card = Rect(box.x + (index % columns) * (CARD_W + CARD_GAP), y + (index / columns) * (CARD_H + CARD_GAP), CARD_W, CARD_H)
                drawCard(graphics, card, style, box, mouseX, mouseY)
            }
            y += ((styles.size + columns - 1) / columns) * (CARD_H + CARD_GAP) + 4
        }
        if (sectionHeader(graphics, box, y, "Body", 0, mouseX, mouseY)) {
            y += SECTION_H + 2
            y = slider(graphics, box, y, module.chestSetting(), "Chest", mouseX, mouseY)
            y = slider(graphics, box, y, module.waistSetting(), "Waist", mouseX, mouseY)
            y = slider(graphics, box, y, module.bellySetting(), "Belly", mouseX, mouseY)
        } else {
            y += SECTION_H
        }
        return y + scroll - box.y + 4
    }

    /** A category's dropdown row; a click opens or closes it. Returns whether it is open. */
    private fun sectionHeader(graphics: GuiGraphicsExtractor, box: Rect, y: Int, label: String, count: Int, mouseX: Int, mouseY: Int): Boolean {
        val open = label in openSections
        val row = Rect(box.x, y, box.w, SECTION_H - 3)
        if (row.bottom < box.y || row.y > box.bottom) return open
        val hovered = mouseY >= box.y && mouseY < box.bottom && row.contains(mouseX.toDouble(), mouseY.toDouble())
        GuiTheme.roundedRect(graphics, row.x, row.y, row.w, row.h, GuiTheme.RADIUS_SMALL, if (hovered) GuiTheme.CARD_BG_HOVER else GuiTheme.CARD_BG)
        graphics.text(font, (if (open) "▾  " else "▸  ") + label, row.x + 6, row.y + (row.h - 8) / 2, GuiTheme.TEXT_PRIMARY, false)
        if (count > 0) {
            val text = count.toString()
            graphics.text(font, text, row.right - 6 - font.width(text), row.y + (row.h - 8) / 2, GuiTheme.TEXT_MUTED, false)
        }
        targets.add(Rect(row.x, max(row.y, box.y), row.w, min(row.bottom, box.bottom) - max(row.y, box.y)) to {
            if (!openSections.remove(label)) openSections.add(label)
            module.note("UI SECTION $label open=${label in openSections}")
            click()
        })
        return open
    }

    private fun drawCard(graphics: GuiGraphicsExtractor, card: Rect, style: CosmeticStyle, clip: Rect, mouseX: Int, mouseY: Int) {
        if (card.bottom < clip.y || card.y > clip.bottom) return
        // Worn includes a piece the hosted profile gives you, so you can see it and take it off.
        val worn = module.worn(style.slot) == style
        val inClip = mouseY >= clip.y && mouseY < clip.bottom
        val hovered = inClip && card.contains(mouseX.toDouble(), mouseY.toDouble())
        GuiTheme.roundedRectBordered(graphics, card.x, card.y, card.w, card.h, GuiTheme.RADIUS_SMALL,
            if (hovered) GuiTheme.CARD_BG_HOVER else if (worn) GuiTheme.CARD_BG_ENABLED else GuiTheme.CARD_BG,
            if (hovered) GuiTheme.CARD_BG_HOVER else if (worn) GuiTheme.CARD_BG_ENABLED else GuiTheme.CARD_BG,
            if (worn) GuiTheme.CARD_BORDER_ENABLED else GuiTheme.CARD_BORDER)
        blitIcon(graphics, icon(style), card.x + (card.w - ICON_SHOWN) / 2, card.y + 4, ICON_SHOWN)
        graphics.centeredText(font, GuiTheme.fit(font, style.label, card.w - 6), card.x + card.w / 2, card.y + ICON_SHOWN + 7,
            GuiTheme.TEXT_PRIMARY)
        // The tick below the name marks what you wear.
        val owned = MinecraftCapes.owns(style)
        val tick = if (worn) if (owned) "✔ Worn · Owned" else "✔ Worn" else if (owned) "Owned · Wear" else "Wear"
        graphics.centeredText(font, tick, card.x + card.w / 2, card.y + ICON_SHOWN + 19,
            if (worn) GuiTheme.SLIDER_FILL else GuiTheme.TEXT_MUTED)
        val gear = Rect(card.right - 15, card.y + 3, 12, 12)
        val gearHovered = inClip && gear.contains(mouseX.toDouble(), mouseY.toDouble())
        if (gearHovered) GuiTheme.roundedRect(graphics, gear.x - 1, gear.y - 1, gear.w + 2, gear.h + 2, 3, GuiTheme.BUTTON_HOVER)
        blitTinted(graphics, GEAR, gear.x, gear.y, gear.w, if (gearHovered) GuiTheme.TEXT_ON_ACCENT else GuiTheme.TEXT_MUTED)
        if (!inClip) return
        // Gear first, so its click is not taken by the card.
        targets.add(Rect(gear.x, max(gear.y, clip.y), gear.w, gear.h) to {
            editing = style.slot
            scroll = 0
            module.note("UI SETTINGS ${style.slot.id}")
        })
        targets.add(Rect(card.x, max(card.y, clip.y), card.w, min(card.bottom, clip.bottom) - max(card.y, clip.y)) to {
            changeWorn(style.slot) { module.toggle(style) }
            click()
        })
    }

    /** Runs a menu click; wearing or taking off an owned Minecraft cape also changes the account's active cape. */
    private fun changeWorn(slot: CosmeticSlot, click: () -> Unit) {
        val before = module.worn(slot)
        click()
        if (slot == CosmeticSlot.CAPE) MinecraftCapes.onClicked(before, module.worn(slot))
    }

    /** One slot's settings: style chips, colors, size, offsets and speed. */
    private fun drawSettings(graphics: GuiGraphicsExtractor, box: Rect, slot: CosmeticSlot, mouseX: Int, mouseY: Int): Int {
        val settings = module.slot(slot)
        var y = box.y - scroll
        graphics.text(font, "${slot.label} settings", box.x, y + 2, GuiTheme.TEXT_PRIMARY, false)
        y += 16
        var x = box.x
        val hosted = module.hostedPiece(slot)
        val worn = module.worn(slot)
        // "Hosted" goes back to the piece the hosted profile gives you; "None" then switches it off.
        val chips = listOf<CosmeticStyle?>(null) + slot.styles()
        val labels = chips.map { it?.label ?: "None" }.toMutableList()
        if (hosted != null) labels.add("Hosted (${hosted.style.label})")
        for ((index, label) in labels.withIndex()) {
            val style = chips.getOrNull(index)
            val hostedChip = index >= chips.size
            val chip = Rect(x, y, font.width(label) + 12, 14)
            if (chip.right > box.right) {
                x = box.x
                y += 18
            }
            val placed = Rect(x, y, chip.w, chip.h)
            val selected = if (hostedChip) settings.style.value() == CosmeticsModule.NONE else worn == style &&
                !(style != null && hosted != null && settings.selected() == null)
            GuiTheme.roundedRect(graphics, placed.x, placed.y, placed.w, placed.h, 4,
                if (selected) GuiTheme.SLIDER_FILL else if (placed.contains(mouseX.toDouble(), mouseY.toDouble())) GuiTheme.CARD_BG_HOVER else GuiTheme.CARD_BG)
            graphics.text(font, label, placed.x + 6, placed.y + 3, if (selected) GuiTheme.TEXT_ON_ACCENT else GuiTheme.TEXT_PRIMARY, false)
            targets.add(placed to {
                changeWorn(slot) {
                    when {
                        hostedChip -> settings.style.setValue(CosmeticsModule.NONE)
                        style == null -> module.takeOff(slot)
                        else -> settings.style.setValue(style.id)
                    }
                }
                module.note("UI STYLE ${slot.id}=${settings.style.value()}")
                click()
            })
            x += placed.w + 6
        }
        y += 22
        // Custom Cape editor button in Cape settings
        if (slot == CosmeticSlot.CAPE) {
            val btn = Rect(box.x, y, box.w, 18)
            val hovered = btn.contains(mouseX.toDouble(), mouseY.toDouble())
            GuiTheme.roundedRectBordered(graphics, btn.x, btn.y, btn.w, btn.h, 4,
                if (hovered) GuiTheme.SLIDER_FILL else GuiTheme.CARD_BG,
                if (hovered) GuiTheme.SLIDER_FILL else GuiTheme.CARD_BG, GuiTheme.BORDER)
            val label = "Upload / Edit Custom Cape… (${CustomCapeStore.list().size} saved)"
            graphics.centeredText(font, label, btn.x + btn.w / 2, btn.y + 5,
                if (hovered) GuiTheme.TEXT_ON_ACCENT else GuiTheme.TEXT_PRIMARY)
            targets.add(btn to {
                click()
                minecraft.gui.setScreen(CustomCapeEditorScreen(this))
            })
            y += 24
            graphics.text(font, GuiTheme.fit(font, MinecraftCapes.status, box.w), box.x, y, GuiTheme.TEXT_MUTED, false)
            y += 14
        }
        // Quick 1-click color presets (Dragon Cloak Obsidian/Ice/Fire, Kitsune Neon/Blossom, Neon Dragon Wings)
        val presets = worn?.presets().orEmpty()
        if (presets.isNotEmpty()) {
            graphics.text(font, "Color Presets", box.x, y + 2, GuiTheme.TEXT_SECONDARY, false)
            y += 14
            var px = box.x
            for (preset in presets) {
                val chipW = font.width(preset.label) + 22
                if (px + chipW > box.right) {
                    px = box.x
                    y += 18
                }
                val chip = Rect(px, y, chipW, 14)
                val hovered = chip.contains(mouseX.toDouble(), mouseY.toDouble())
                GuiTheme.roundedRect(graphics, chip.x, chip.y, chip.w, chip.h, 4,
                    if (hovered) GuiTheme.CARD_BG_HOVER else GuiTheme.CARD_BG)
                graphics.fill(chip.x + 4, chip.y + 3, chip.x + 12, chip.y + 11, (0xFF shl 24) or preset.color2)
                graphics.text(font, preset.label, chip.x + 16, chip.y + 3, GuiTheme.TEXT_PRIMARY, false)
                targets.add(chip to {
                    settings.styleColors.setValue(false)
                    settings.color.set((preset.color shr 16) and 0xFF, (preset.color shr 8) and 0xFF, preset.color and 0xFF, 255)
                    settings.color2.set((preset.color2 shr 16) and 0xFF, (preset.color2 shr 8) and 0xFF, preset.color2 and 0xFF, 255)
                    module.note("UI PRESET ${slot.id}=${preset.label}")
                    click()
                })
                px += chipW + 6
            }
            y += 20
        }
        val row = Rect(box.x, y, box.w, 14)
        graphics.text(font, "Use Style Colors", row.x, row.y + 3, GuiTheme.TEXT_SECONDARY, false)
        GuiTheme.toggleSwitch(graphics, row.right - 22, row.y + 1, 20, 12, settings.styleColors.value())
        targets.add(row to { settings.styleColors.setValue(!settings.styleColors.value()) })
        y += 20
        if (!settings.styleColors.value()) {
            y = swatch(graphics, box, y, settings.color, "Color", mouseX, mouseY)
            y = swatch(graphics, box, y, settings.color2, "Second Color", mouseX, mouseY)
        }
        y = slider(graphics, box, y, settings.size, "Size", mouseX, mouseY)
        y = slider(graphics, box, y, settings.up, "Height", mouseX, mouseY)
        y = slider(graphics, box, y, settings.back, "Depth", mouseX, mouseY)
        y = slider(graphics, box, y, settings.speed, settings.speedLabel, mouseX, mouseY)
        return y + scroll - box.y + 4
    }

    private fun togglePicker(color: ColorSetting) {
        val opening = openColor !== color
        closePicker()
        if (opening) {
            openColor = color
            syncHex(color)
        }
        click()
    }

    private fun closePicker() {
        val color = openColor ?: return
        module.note("UI COLOR ${color.name()}=${hex(color)}")
        openColor = null
        heldSquare = null
        hexBox?.visible = false
        setFocused(null)
    }

    private fun hex(color: ColorSetting): String = "%06X".format(java.util.Locale.ROOT, color.opaqueArgb() and 0xFFFFFF)

    private fun syncHex(color: ColorSetting) {
        syncingHex = true
        try { hexBox?.setValue(hex(color)) } finally { syncingHex = false }
    }

    /** The dropped-down picker under a color row; returns the y below it. */
    private fun picker(graphics: GuiGraphicsExtractor, box: Rect, y: Int, color: ColorSetting): Int {
        val square = Rect(box.x, y, min(box.w, PICKER_W), 64)
        val hue = Rect(box.x, square.bottom + 5, square.w, 8)
        ColorPickerPalette.saturationSquare(graphics, square.x, square.y, square.w, square.h, color)
        ColorPickerPalette.hueBar(graphics, hue.x, hue.y, hue.w, hue.h, color)
        pickerSquare = square
        pickerHue = hue
        val hexY = hue.bottom + 6
        graphics.text(font, "Hex", box.x, hexY + 3, GuiTheme.TEXT_MUTED, false)
        val field = hexBox
        if (field != null) {
            field.setPosition(box.x + 24, hexY)
            val content = contentBox(panel())
            // Widgets draw outside the scissor, so the field only shows while it is fully inside the list.
            field.visible = hexY >= content.y && hexY + 14 <= content.bottom
            if (!field.isFocused && !field.value.equals(hex(color), ignoreCase = true)) syncHex(color)
        }
        return hexY + 20
    }

    private fun applyPicker(mouseX: Double, mouseY: Double) {
        val color = openColor ?: return
        val square = pickerSquare
        val hue = pickerHue
        if (heldSquare == true && square != null) {
            ColorPickerPalette.applySquare(color, mouseX, mouseY, square.x, square.y, square.w, square.h)
        } else if (heldSquare == false && hue != null) {
            ColorPickerPalette.applyHue(color, mouseX, hue.x, hue.w)
        }
        syncHex(color)
    }

    private fun swatch(graphics: GuiGraphicsExtractor, box: Rect, y: Int, color: ColorSetting, label: String, mouseX: Int, mouseY: Int): Int {
        val row = Rect(box.x, y, box.w, 16)
        graphics.text(font, label, row.x, row.y + 4, GuiTheme.TEXT_SECONDARY, false)
        val chip = Rect(row.right - 40, row.y + 1, 38, 14)
        GuiTheme.roundedRectBordered(graphics, chip.x, chip.y, chip.w, chip.h, 3, color.opaqueArgb(), color.opaqueArgb(),
            if (chip.contains(mouseX.toDouble(), mouseY.toDouble())) GuiTheme.TEXT_PRIMARY else GuiTheme.BORDER)
        targets.add(row to { togglePicker(color) })
        return if (openColor === color) picker(graphics, box, y + 20, color) else y + 20
    }

    private fun slider(graphics: GuiGraphicsExtractor, box: Rect, y: Int, setting: NumberSetting, label: String, mouseX: Int, mouseY: Int): Int {
        graphics.text(font, label, box.x, y + 2, GuiTheme.TEXT_SECONDARY, false)
        val value = setting.display()
        graphics.text(font, value, box.right - font.width(value), y + 2, GuiTheme.TEXT_PRIMARY, false)
        val track = Rect(box.x, y + 14, box.w, 4)
        graphics.fill(track.x, track.y, track.right, track.bottom, GuiTheme.SLIDER_TRACK)
        val filled = track.x + (track.w * setting.fraction()).toInt()
        graphics.fill(track.x, track.y, filled, track.bottom, GuiTheme.SLIDER_FILL)
        graphics.fill(filled - 2, track.y - 3, filled + 2, track.bottom + 3,
            if (dragging === setting) GuiTheme.TEXT_PRIMARY else GuiTheme.SWITCH_KNOB)
        sliders.add(Rect(track.x, track.y - 5, track.w, track.h + 10) to setting)
        return y + 26
    }

    // ---- icons ----------------------------------------------------------------------------------

    /** The style's card picture, re-rendered only when its colors or shape settings change. */
    private fun icon(style: CosmeticStyle): Icon {
        val piece = module.slot(style.slot).piece(style)
        val existing = icons[style]?.takeIf { val img = it.texture.pixels; img != null && !img.isClosed }
        val gen = when {
            style == CosmeticStyle.CUSTOM_CAPE -> CustomCapeStore.generation
            style.textureHash != null -> MinecraftCapes.generation
            else -> -1L
        }
        if (existing != null && existing.piece == piece && existing.customGen == gen) return existing
        val icon = existing ?: run {
            val id = Identifier.fromNamespaceAndPath("geileraddons", CosmeticIcons.cardTexturePath(style))
            val texture = DynamicTexture({ "GeilerAddons cosmetic card ${style.slot.id}/${style.id}" }, ICON_SIZE, ICON_SIZE, true)
            minecraft.textureManager.register(id, texture)
            Icon(id, texture, null, -1L).also { icons[style] = it }
        }
        val pixels = CosmeticIcons.pixels(piece, ICON_SIZE, 0.6f)
        val image = icon.texture.pixels ?: return icon
        for (y in 0 until ICON_SIZE) for (x in 0 until ICON_SIZE) image.setPixel(x, y, pixels[y * ICON_SIZE + x])
        icon.texture.upload()
        icon.piece = piece
        icon.customGen = gen
        return icon
    }

    private fun blitIcon(graphics: GuiGraphicsExtractor, icon: Icon, x: Int, y: Int, size: Int) {
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(x.toFloat(), y.toFloat())
        pose.scale(size / ICON_SIZE.toFloat(), size / ICON_SIZE.toFloat())
        graphics.blit(RenderPipelines.GUI_TEXTURED, icon.id, 0, 0, 0f, 0f, ICON_SIZE, ICON_SIZE, ICON_SIZE, ICON_SIZE)
        pose.popMatrix()
    }

    private fun blitTinted(graphics: GuiGraphicsExtractor, texture: Identifier, x: Int, y: Int, size: Int, color: Int) {
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(x.toFloat(), y.toFloat())
        pose.scale(size / GEAR_SIZE.toFloat(), size / GEAR_SIZE.toFloat())
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture, 0, 0, 0f, 0f, GEAR_SIZE, GEAR_SIZE, GEAR_SIZE, GEAR_SIZE, color)
        pose.popMatrix()
    }

    // ---- input ----------------------------------------------------------------------------------

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (event.button() == 0) {
            val track = barTrack
            val thumb = barThumb
            if (track != null && thumb != null && track.contains(event.x(), event.y())) {
                // Grab the thumb where it was clicked; a click on the track centers the thumb there.
                barGrab = if (thumb.contains(event.x(), event.y())) event.y().toInt() - thumb.y else thumb.h / 2
                dragBar(event.y())
                return true
            }
            val preview = previewBox(panel())
            if (minecraft.player != null && preview.contains(event.x(), event.y()) && event.y() < preview.bottom - 26) {
                turning = true
                return true
            }
            for ((track, setting) in sliders) {
                if (track.contains(event.x(), event.y()) && contentBox(panel()).contains(event.x(), event.y())) {
                    dragging = setting
                    dragTrack = track
                    drag(event.x())
                    return true
                }
            }
            val inContent = contentBox(panel()).contains(event.x(), event.y())
            val onSquare = pickerSquare?.contains(event.x(), event.y()) == true
            if (inContent && (onSquare || pickerHue?.contains(event.x(), event.y()) == true)) {
                heldSquare = onSquare
                applyPicker(event.x(), event.y())
                return true
            }
            for ((index, target) in targets.withIndex()) {
                val (rect, action) = target
                if (index >= contentTargetsFrom && !inContent) continue
                if (rect.contains(event.x(), event.y())) {
                    action()
                    return true
                }
            }
        }
        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseDragged(event: MouseButtonEvent, dragX: Double, dragY: Double): Boolean {
        if (heldSquare != null) {
            applyPicker(event.x(), event.y())
            return true
        }
        if (dragging != null) {
            drag(event.x())
            return true
        }
        if (barGrab != null) {
            dragBar(event.y())
            return true
        }
        if (turning) {
            previewYaw = ((previewYaw - dragX.toFloat() * 1.5f) % 360f + 360f) % 360f
            previewPitch = (previewPitch - dragY.toFloat() * 0.6f).coerceIn(-30f, 30f)
            return true
        }
        return super.mouseDragged(event, dragX, dragY)
    }

    /** Scrolls so the thumb's grabbed point sits under the mouse. */
    private fun dragBar(mouseY: Double) {
        val track = barTrack ?: return
        val thumb = barThumb ?: return
        val grab = barGrab ?: return
        val room = track.h - thumb.h
        if (room <= 0) return
        val fraction = ((mouseY - grab - track.y) / room).coerceIn(0.0, 1.0)
        scroll = (fraction * max(0, contentHeight - track.h)).toInt()
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (heldSquare != null) {
            heldSquare = null
            return true
        }
        if (barGrab != null || turning) {
            barGrab = null
            turning = false
            return true
        }
        val setting = dragging
        if (setting != null) {
            module.note("UI SLIDER ${setting.name()}=${setting.display()}")
            dragging = null
            dragTrack = null
            return true
        }
        return super.mouseReleased(event)
    }

    private fun drag(mouseX: Double) {
        val track = dragTrack ?: return
        dragging?.setFraction(((mouseX - track.x) / track.w).toFloat().coerceIn(0f, 1f))
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        if (contentBox(panel()).contains(mouseX, mouseY)) {
            scroll = max(0, scroll - (scrollY * 18).toInt())
            return true
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
            if (openColor != null) {
                closePicker()
            } else if (wardrobeView) {
                wardrobeView = false
            } else if (skinView) {
                skinView = false
            } else if (editing != null) {
                editing = null
            } else {
                onClose()
            }
            return true
        }
        if (skinNameBox?.isFocused == true && (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER)) {
            geiler.addons.client.cosmetics.MinecraftSkins.copyPlayer(skinPanel.name.trim())
            return true
        }
        return super.keyPressed(event)
    }

    override fun onFilesDrop(paths: List<Path>) {
        val file = paths.firstOrNull() ?: return
        if (skinView) return geiler.addons.client.cosmetics.MinecraftSkins.importFile(file)
        CustomCapeStore.importFileAsync(file) { entry, _ ->
            if (entry != null) {
                module.slot(CosmeticSlot.CAPE).style.setValue(CosmeticStyle.CUSTOM_CAPE.id)
                minecraft.gui.setScreen(CustomCapeEditorScreen(this))
            }
        }
    }

    override fun onClose() {
        minecraft.gui.setScreen(parent)
    }

    override fun removed() {
        ModConfig.save()
        val textures = minecraft.textureManager
        for (icon in icons.values) textures.release(icon.id)
        icons.clear()
        super.removed()
    }

    private fun click() {
        minecraft.soundManager.play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f))
    }

    private companion object {
        /** Remembered for the game session, like the preview's turn. */
        var cardScroll = 0
        var previewYaw = 0f
        var previewPitch = 0f

        const val CARD_W = 78
        const val PICKER_W = 160
        const val CARD_H = 94
        const val CARD_GAP = 8
        /** A category dropdown row and the space under it. */
        const val SECTION_H = 21
        const val ICON_SIZE = 96
        const val ICON_SHOWN = 62
        const val GEAR_SIZE = 128
        val GEAR: Identifier = Identifier.fromNamespaceAndPath("geileraddons", "textures/gui/octicon-gear-16.png")
    }
}
