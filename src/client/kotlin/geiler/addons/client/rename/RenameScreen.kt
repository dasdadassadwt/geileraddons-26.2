package geiler.addons.client.rename

import geiler.addons.client.gui.GuiColorPickerScreen
import geiler.addons.client.gui.GuiTheme
import geiler.addons.client.gui.ItemPickerScreen
import geiler.addons.client.itemlist.ItemListRepository
import geiler.addons.client.module.impl.AnyRenameModule
import geiler.addons.client.module.impl.VisualModule
import geiler.addons.client.utility.ChatNotice
import geiler.addons.client.utility.SkullTextures
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.components.MultiLineEditBox
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack

/**
 * Editor for one item override. Basic holds the name and its look, Advanced the icon and tooltip. Every edit writes straight
 * into [working], so rebuilding the widgets (tab switch, colour picker, resize) never loses text. Colours are picked from
 * swatches or the shared [GuiColorPickerScreen]; the saved format is the same `&` markup and hex text as before.
 */
class RenameScreen(private val parent: Screen?, private val target: ItemStack) : Screen(Component.literal("Item Rename")) {
    private enum class Tab { BASIC, ADVANCED }
    private enum class TextKey { NAME, RARITY, LORE }

    private val real = RenameApplier.original(target)
    private val uuid = SkyblockItems.itemUuid(real)
    private val skyId = SkyblockItems.skyBlockId(real)
    private var working: RenameOverride = (AnyRenameModule.INSTANCE.existing(target)?.copy() ?: RenameOverride())
        .also { if (uuid.isEmpty()) it.allOfType = true }
    private var tab = Tab.BASIC
    private var textKey = TextKey.NAME
    private var lastCustom = 0xFFFFFF
    private var preview: ItemStack = ItemStack.EMPTY
    private var previewLines: List<Component> = emptyList()
    private var previewWidth = 0
    private var dirty = true
    private var panelX = 0
    private var panelY = 0
    private var nameBox: EditBox? = null
    private var iconBox: EditBox? = null
    private var rarityBox: EditBox? = null
    private var hideBox: EditBox? = null
    private var loreBox: MultiLineEditBox? = null
    private var glintButton: Button? = null
    private var loreModeButton: Button? = null
    private var scopeButton: Button? = null
    private var rainbowButton: Button? = null
    private var clearGradientButton: Button? = null
    private var clearDyeButton: Button? = null
    private val flagButtons = ArrayList<Button>()

    override fun isPauseScreen(): Boolean = false

    private val x get() = panelX + 12
    private val w get() = PANEL_W - 24
    private val fx get() = x + LABEL_W
    private val fw get() = w - LABEL_W
    private fun rowY(i: Int) = panelY + CONTENT_TOP + i * ROW
    private fun panelH() = if (tab == Tab.BASIC) BASIC_H else ADVANCED_H
    private fun paletteY() = if (tab == Tab.BASIC) rowY(1) else rowY(6) + LORE_EXTRA
    private fun gradientY() = rowY(3)
    private fun dyeY() = rowY(5) + LORE_EXTRA

    override fun init() {
        nameBox = null
        iconBox = null
        rarityBox = null
        hideBox = null
        loreBox = null
        rainbowButton = null
        clearGradientButton = null
        clearDyeButton = null
        glintButton = null
        loreModeButton = null
        flagButtons.clear()
        val side = width >= PANEL_W + GAP + PREVIEW_W + 8
        panelX = if (side) (width - PANEL_W - GAP - PREVIEW_W) / 2 else (width - PANEL_W) / 2
        panelY = maxOf(4, (height - panelH()) / 2)
        tabButton("Basic", Tab.BASIC, x)
        tabButton("Advanced", Tab.ADVANCED, x + 74)
        if (tab == Tab.BASIC) initBasic() else initAdvanced()
        initFooter()
        refreshLabels()
        dirty = true
        setInitialFocus(textWidget(textKey) ?: nameBox ?: iconBox ?: return)
    }

    private fun initBasic() {
        nameBox = box(rowY(0), fw, "Type the new name", working.name, MAX_FIELD) { working.name = it }
        val tips = listOf("Bold", "Italic", "Underline", "Strikethrough", "Obfuscated (scrambled letters)")
        for (i in 0 until 5) {
            val button = Button.builder(Component.empty()) { flip(i) }.bounds(fx + i * 24, rowY(2), 22, 18)
                .tooltip(Tooltip.create(Component.literal("${tips[i]}: applies to the whole name"))).build()
            flagButtons.add(addRenderableWidget(button))
        }
        glintButton = addRenderableWidget(
            Button.builder(Component.empty()) { working.glint = next(RenameOverride.GLINT_MODES, working.glint); changed() }
                .bounds(fx + 124, rowY(2), fw - 124, 18)
                .tooltip(Tooltip.create(Component.literal("Enchantment shine: Keep leaves it as it is, On adds it, Off removes it.")))
                .build(),
        )
        rainbowButton = addRenderableWidget(
            Button.builder(Component.literal("Rainbow")) { working.gradient = "rainbow"; changed() }
                .bounds(fx + fw - 104, gradientY(), 58, 18)
                .tooltip(Tooltip.create(Component.literal("Rainbow gradient. Click a colour square to start editing it."))).build(),
        )
        clearGradientButton = addRenderableWidget(
            Button.builder(Component.literal("Clear")) { working.gradient = ""; changed() }
                .bounds(fx + fw - 42, gradientY(), 42, 18).build(),
        )
    }

    private fun initAdvanced() {
        iconBox = box(rowY(0), fw - 52, "minecraft:diamond_sword or head:Player", working.icon, MAX_LONG_FIELD) { working.icon = it }
        iconBox!!.setTooltip(Tooltip.create(Component.literal(
            "An item id (minecraft:diamond_sword), a player head (head:Name) or a skin texture (texture:<base64>). " +
                "Pick… chooses a SkyBlock item.",
        )))
        addRenderableWidget(Button.builder(Component.literal("Pick…")) { openIconPicker() }.bounds(fx + fw - 48, rowY(0), 48, 18).build())
        val lore = MultiLineEditBox.builder().setX(fx).setY(rowY(1)).setPlaceholder(Component.literal("Lore lines, one per row"))
            .build(font, fw, ROW + LORE_EXTRA - 4, Component.literal("Lore"))
        lore.setCharacterLimit(MAX_LONG_FIELD)
        lore.setValue(working.lore.replace('|', '\n'))
        lore.setValueListener { value ->
            val wasEmpty = working.lore.isEmpty()
            working.lore = value.replace("\r", "").replace('\n', '|')
            // Keep hides typed lines, so the first line typed switches to showing them
            if (wasEmpty && working.lore.isNotEmpty() && working.loreMode == "Keep") working.loreMode = "Append"
            changed()
        }
        loreBox = addRenderableWidget(lore)
        loreModeButton = addRenderableWidget(
            Button.builder(Component.empty()) { working.loreMode = next(RenameOverride.LORE_MODES, working.loreMode); changed() }
                .bounds(fx, rowY(2) + LORE_EXTRA, fw, 18)
                .tooltip(Tooltip.create(Component.literal(
                    "Original lore: your lines are not shown. Original + your lines: yours go below. Only your lines: replaces the lore.",
                ))).build(),
        )
        rarityBox = box(rowY(3) + LORE_EXTRA, fw, "Replaces the last lore line, e.g. &d&lMYTHIC", working.rarityLine, MAX_FIELD) {
            working.rarityLine = it
        }
        hideBox = box(rowY(4) + LORE_EXTRA, fw, "Words, comma separated, e.g. Reforge, Kills", working.hide, MAX_FIELD) {
            working.hide = it
        }
        hideBox!!.setTooltip(Tooltip.create(Component.literal("Lore lines that contain any of these words are hidden.")))
        clearDyeButton = addRenderableWidget(
            Button.builder(Component.literal("Clear")) { working.dye = -1; changed() }.bounds(fx + 20, dyeY(), 42, 18).build(),
        )
    }

    private fun initFooter() {
        val footY = panelY + panelH() - 26
        scopeButton = addRenderableWidget(
            Button.builder(Component.empty()) { if (uuid.isNotEmpty()) working.allOfType = !working.allOfType; changed() }
                .bounds(x, footY, 92, 18).build(),
        )
        val bw = (w - 96 - 16) / 5
        var bx = x + 96
        for ((label, action) in listOf<Pair<String, () -> Unit>>(
            "Save" to ::save, "Reset" to ::reset, "Copy" to ::copy, "Paste" to ::paste, "Cancel" to ::onClose,
        )) {
            addRenderableWidget(Button.builder(Component.literal(label)) { action() }.bounds(bx, footY, bw, 18).build())
            bx += bw + 4
        }
    }

    private fun tabButton(label: String, t: Tab, bx: Int) {
        val button = addRenderableWidget(
            Button.builder(Component.literal(label)) { tab = t; textKey = if (t == Tab.BASIC) TextKey.NAME else TextKey.RARITY; rebuildWidgets() }
                .bounds(bx, panelY + 38, 70, 16).build(),
        )
        button.active = tab != t
    }

    private fun box(y: Int, bw: Int, hint: String, value: String, max: Int, set: (String) -> Unit): EditBox {
        val field = EditBox(font, fx, y, bw, 18, Component.literal(hint))
        field.setMaxLength(max)
        field.setHint(Component.literal(hint).withStyle(ChatFormatting.DARK_GRAY))
        field.setValue(value)
        field.setResponder { set(it); dirty = true }
        return addRenderableWidget(field)
    }

    private fun textWidget(key: TextKey): AbstractWidget? = when (key) {
        TextKey.NAME -> nameBox
        TextKey.RARITY -> rarityBox
        TextKey.LORE -> loreBox
    }

    /** Puts [code] at the cursor of the colour target field and focuses it, so typing goes on after the colour. */
    private fun insert(code: String) {
        val field = textWidget(textKey) ?: return
        setFocused(field)
        when (field) {
            is EditBox -> field.insertText(code)
            is MultiLineEditBox -> code.forEach { field.charTyped(CharacterEvent(it.code)) }
        }
    }

    private fun flip(i: Int) {
        when (i) {
            0 -> working.bold = !working.bold
            1 -> working.italic = !working.italic
            2 -> working.underline = !working.underline
            3 -> working.strike = !working.strike
            else -> working.obfuscated = !working.obfuscated
        }
        changed()
    }

    private fun next(options: List<String>, current: String): String = options[(options.indexOf(current) + 1) % options.size]

    private fun changed() {
        dirty = true
        refreshLabels()
    }

    private fun refreshLabels() {
        val on = booleanArrayOf(working.bold, working.italic, working.underline, working.strike, working.obfuscated)
        val styles = listOf(ChatFormatting.BOLD, ChatFormatting.ITALIC, ChatFormatting.UNDERLINE, ChatFormatting.STRIKETHROUGH, null)
        val letters = listOf("B", "I", "U", "S", "O")
        for (i in flagButtons.indices) {
            var text = Component.literal(letters[i]).withStyle(if (on[i]) ChatFormatting.YELLOW else ChatFormatting.GRAY)
            styles[i]?.let { text = text.withStyle(it) }
            flagButtons[i].message = text
        }
        glintButton?.message = Component.literal("Glint: ${working.glint}")
        loreModeButton?.message = Component.literal("Shows: " + when (working.loreMode) {
            "Replace" -> "only your lines"
            "Append" -> "original + your lines"
            else -> "original lore"
        })
        val rainbow = isRainbow()
        rainbowButton?.active = !rainbow
        clearGradientButton?.active = working.gradient.isNotEmpty()
        clearDyeButton?.active = working.dye >= 0
        scopeButton?.let {
            it.message = Component.literal(if (working.allOfType) "All of type" else "This item")
            it.active = uuid.isNotEmpty()
            it.setTooltip(Tooltip.create(Component.literal(
                if (uuid.isEmpty()) "This item has no uuid, so the change applies to every $skyId."
                else if (working.allOfType) "Applies to every $skyId. Click to change only this one item."
                else "Applies to this one item. Click to change every $skyId.",
            )))
        }
    }

    private fun isRainbow() = working.gradient.trim().equals("rainbow", ignoreCase = true)

    private fun gradientChips(): List<Int> = if (isRainbow()) RenameText.RAINBOW.toList() else RenameText.gradientColors(working.gradient)

    private fun fill(o: RenameOverride) {
        if (uuid.isEmpty()) o.allOfType = true
        working = o
        rebuildWidgets()
    }

    private fun save() {
        AnyRenameModule.INSTANCE.save(target, working)
        minecraft?.gui?.setScreen(parent)
    }

    private fun reset() {
        AnyRenameModule.INSTANCE.reset(target, true)
        minecraft?.gui?.setScreen(parent)
    }

    private fun copy() {
        Minecraft.getInstance().keyboardHandler.clipboard = RenameStore.export(working)
        ChatNotice.send("Override copied to the clipboard.")
    }

    private fun paste() {
        val imported = RenameStore.importOverride(Minecraft.getInstance().keyboardHandler.clipboard)
        if (imported == null) ChatNotice.send("The clipboard does not hold a valid Item Rename string.") else fill(imported)
    }

    private fun pickColor(title: String, rgb: Int, apply: (Int) -> Unit) {
        minecraft?.gui?.setScreen(GuiColorPickerScreen(this, title, 0xFF000000.toInt() or rgb, false) { argb ->
            apply(argb and 0xFFFFFF)
            dirty = true
        })
    }

    private fun openIconPicker() {
        minecraft?.gui?.setScreen(ItemPickerScreen(this, "Pick an icon", emptyList(), 1) { ids ->
            val compiled = ItemListRepository.compiled
            val entry = ids.firstOrNull()?.let { compiled?.byId?.get(it) }
            if (compiled != null && entry != null) working.icon = iconFor(compiled.stacks.get(entry))
        })
    }

    /** The icon text for [stack]: its head skin, else its item model. */
    private fun iconFor(stack: ItemStack): String {
        val texture = SkullTextures.headTexture(stack)
        if (texture.isNotEmpty()) return "texture:$texture"
        return (stack.get(DataComponents.ITEM_MODEL) ?: BuiltInRegistries.ITEM.getKey(stack.item)).toString()
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val mx = event.x()
        val my = event.y()
        val button = event.button()
        val swatch = hitRow(mx, my, paletteY(), PALETTE_SIZE)
        if (button == 0 && swatch >= 0) {
            if (swatch < RenameText.LEGACY.size) insert(RenameText.colorCode(RenameText.LEGACY[swatch]))
            else pickColor("Text colour", lastCustom) { rgb -> lastCustom = rgb; insert(RenameText.colorCode(rgb)) }
            return true
        }
        if (tab == Tab.BASIC) {
            val chips = gradientChips()
            val chip = hitRow(mx, my, gradientY(), minOf(chips.size + 1, MAX_STOPS))
            if (chip >= 0) {
                val list = chips.toMutableList()
                if (chip < list.size && button == 1) {
                    list.removeAt(chip)
                    working.gradient = RenameText.gradientText(list)
                    changed()
                } else if (button == 0) {
                    pickColor("Gradient colour", list.getOrElse(chip) { lastCustom }) { rgb ->
                        if (chip < list.size) list[chip] = rgb else list.add(rgb)
                        working.gradient = RenameText.gradientText(list)
                    }
                }
                return true
            }
        } else if (button == 0 && inside(mx, my, fx, dyeY(), SWATCH, 18)) {
            pickColor("Dye colour", if (working.dye >= 0) working.dye else 0xA06540) { rgb -> working.dye = rgb }
            return true
        }
        return super.mouseClicked(event, doubleClick)
    }

    /** The index of the swatch under the mouse in a row of [count] swatches starting at [fx], or -1. */
    private fun hitRow(mx: Double, my: Double, y: Int, count: Int): Int {
        if (my < y || my >= y + 18 || mx < fx) return -1
        val i = ((mx - fx) / SWATCH).toInt()
        return if (i < count && mx < fx + i * SWATCH + SWATCH - 2) i else -1
    }

    private fun inside(mx: Double, my: Double, rx: Int, ry: Int, rw: Int, rh: Int) = mx >= rx && mx < rx + rw && my >= ry && my < ry + rh

    override fun onClose() {
        minecraft?.gui?.setScreen(parent)
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        VisualModule.INSTANCE.refreshTheme()
        trackTextTarget()
        if (dirty) {
            preview = RenameApplier.preview(real, working)
            previewLines = buildList {
                add(preview.hoverName)
                preview.get(DataComponents.LORE)?.lines()?.let { addAll(it.take(MAX_PREVIEW_LINES)) }
            }
            previewWidth = previewLines.maxOf { font.width(it) }
            dirty = false
        }
        graphics.fill(0, 0, width, height, GuiTheme.DIALOG_SHADE)
        GuiTheme.roundedRectBordered(
            graphics, panelX, panelY, PANEL_W, panelH(), GuiTheme.RADIUS,
            GuiTheme.PANEL_TOP, GuiTheme.PANEL_BOTTOM, GuiTheme.BORDER,
        )
        graphics.text(font, "Item Rename · ${GuiTheme.fit(font, real.hoverName.string, 200)}", x, panelY + 10, GuiTheme.TEXT_MUTED)
        graphics.text(font, preview.hoverName, x, panelY + 24, GuiTheme.TEXT_PRIMARY)
        val ix = panelX + PANEL_W - 30
        val iy = panelY + 8
        graphics.item(preview, ix, iy)
        drawLabels(graphics)
        drawPalette(graphics, mouseX, mouseY)
        if (tab == Tab.BASIC) drawGradient(graphics, mouseX, mouseY) else drawDye(graphics, mouseX, mouseY)
        super.extractRenderState(graphics, mouseX, mouseY, partialTick)
        drawPreview(graphics, mouseX, mouseY, ix, iy)
    }

    /** Remembers which text field colour swatches write into: the last focused one that takes colour codes. */
    private fun trackTextTarget() {
        val focused = focused ?: return
        TextKey.entries.firstOrNull { textWidget(it) === focused }?.let { textKey = it }
    }

    private fun drawLabels(graphics: GuiGraphicsExtractor) {
        val labels = if (tab == Tab.BASIC) {
            listOf("Name" to rowY(0), "Colour" to rowY(1), "Style" to rowY(2), "Gradient" to rowY(3))
        } else {
            listOf(
                "Icon" to rowY(0), "Lore" to rowY(1), "Lore mode" to rowY(2) + LORE_EXTRA, "Rarity line" to rowY(3) + LORE_EXTRA,
                "Hide lines" to rowY(4) + LORE_EXTRA, "Dye" to dyeY(), "Colour" to paletteY(),
            )
        }
        for ((label, y) in labels) graphics.text(font, label, x, y + 5, GuiTheme.TEXT_MUTED)
        if (tab == Tab.BASIC) graphics.text(font, "Click a colour to put it at the text cursor.", fx, rowY(4), GuiTheme.TEXT_MUTED)
    }

    private fun drawPalette(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val y = paletteY()
        for (i in 0 until PALETTE_SIZE) {
            val sx = fx + i * SWATCH
            val hover = inside(mouseX.toDouble(), mouseY.toDouble(), sx, y, SWATCH - 2, 18)
            if (i < RenameText.LEGACY.size) {
                swatch(graphics, sx, y + 3, RenameText.LEGACY[i], hover)
                if (hover) graphics.setTooltipForNextFrame(font, Component.literal(RenameText.COLOR_NAMES[i] + targetText()), mouseX, mouseY)
            } else {
                customSwatch(graphics, sx, y + 3, hover)
                if (hover) graphics.setTooltipForNextFrame(font, Component.literal("Custom colour…" + targetText()), mouseX, mouseY)
            }
        }
    }

    private fun targetText(): String = when (textKey) {
        TextKey.NAME -> " · into the name"
        TextKey.RARITY -> " · into the rarity line"
        TextKey.LORE -> " · into the lore"
    }

    private fun drawGradient(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val chips = gradientChips()
        val y = gradientY()
        for (i in 0 until minOf(chips.size + 1, MAX_STOPS)) {
            val sx = fx + i * SWATCH
            val hover = inside(mouseX.toDouble(), mouseY.toDouble(), sx, y, SWATCH - 2, 18)
            if (i < chips.size) {
                swatch(graphics, sx, y + 3, chips[i], hover)
                if (hover) {
                    graphics.setTooltipForNextFrame(
                        font, Component.literal("Click to change, right-click to remove"), mouseX, mouseY,
                    )
                }
            } else {
                customSwatch(graphics, sx, y + 3, hover)
                if (hover) {
                    graphics.setTooltipForNextFrame(
                        font, Component.literal("Add a gradient colour. It colours letters that have no colour code."), mouseX, mouseY,
                    )
                }
            }
        }
    }

    private fun drawDye(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val y = dyeY()
        val hover = inside(mouseX.toDouble(), mouseY.toDouble(), fx, y, SWATCH, 18)
        if (working.dye >= 0) swatch(graphics, fx, y + 3, working.dye, hover) else customSwatch(graphics, fx, y + 3, hover)
        graphics.text(font, "Leather armour and potions", fx + 68, y + 5, GuiTheme.TEXT_MUTED)
        if (hover) graphics.setTooltipForNextFrame(font, Component.literal("Pick the dye colour"), mouseX, mouseY)
    }

    private fun swatch(graphics: GuiGraphicsExtractor, sx: Int, sy: Int, rgb: Int, hover: Boolean) {
        graphics.fill(sx, sy, sx + 12, sy + 12, 0xFF000000.toInt() or rgb)
        graphics.outline(sx - 1, sy - 1, 14, 14, if (hover) 0xFFFFFFFF.toInt() else GuiTheme.BORDER)
    }

    /** The "+" swatch that opens the colour picker. */
    private fun customSwatch(graphics: GuiGraphicsExtractor, sx: Int, sy: Int, hover: Boolean) {
        graphics.fill(sx, sy, sx + 12, sy + 12, 0xFF22252F.toInt())
        graphics.outline(sx - 1, sy - 1, 14, 14, if (hover) 0xFFFFFFFF.toInt() else GuiTheme.BORDER)
        graphics.centeredText(font, "+", sx + 6, sy + 2, 0xFFFFFFFF.toInt())
    }

    /** The full tooltip beside the panel when it fits, else on hovering the item. */
    private fun drawPreview(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, ix: Int, iy: Int) {
        val cardX = panelX + PANEL_W + GAP
        val cardW = previewWidth + 12
        if (cardX + cardW <= width - 4) {
            val cardH = previewLines.size * 10 + 18
            GuiTheme.roundedRectBordered(
                graphics, cardX, panelY, cardW, cardH, GuiTheme.RADIUS_SMALL, 0xF0100010.toInt(), 0xF0100010.toInt(), GuiTheme.BORDER,
            )
            var ly = panelY + 6
            for ((i, line) in previewLines.withIndex()) {
                graphics.text(font, line, cardX + 6, ly, 0xFFFFFFFF.toInt())
                ly += if (i == 0) 12 else 10
            }
        } else if (mouseX >= ix && mouseX < ix + 16 && mouseY >= iy && mouseY < iy + 16) {
            graphics.setComponentTooltipForNextFrame(font, previewLines, mouseX, mouseY)
        }
    }

    private companion object {
        const val PANEL_W = 340
        const val LABEL_W = 64
        const val CONTENT_TOP = 62
        const val ROW = 22
        const val LORE_EXTRA = 22
        const val BASIC_H = 196
        const val ADVANCED_H = 268
        const val GAP = 8
        const val PREVIEW_W = 170
        const val SWATCH = 14
        const val PALETTE_SIZE = 17
        const val MAX_STOPS = 9
        const val MAX_FIELD = 256
        const val MAX_PREVIEW_LINES = 30

        /** Icon (`texture:<base64>`) and lore are stored up to 4096 characters by RenameOverride (M-57). */
        const val MAX_LONG_FIELD = 4096
    }
}
