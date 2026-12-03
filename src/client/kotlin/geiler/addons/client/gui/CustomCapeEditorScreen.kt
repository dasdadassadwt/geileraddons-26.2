package geiler.addons.client.gui

import com.mojang.blaze3d.platform.NativeImage
import geiler.addons.client.config.ModConfig
import geiler.addons.client.cosmetics.CosmeticSlot
import geiler.addons.client.cosmetics.CosmeticStyle
import geiler.addons.client.cosmetics.CustomCapeCrop
import geiler.addons.client.cosmetics.CustomCapeStore
import geiler.addons.client.module.impl.CosmeticsModule
import geiler.addons.client.module.impl.VisualModule
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundEvents
import org.lwjgl.glfw.GLFW
import java.nio.file.Path
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Interactive Custom Cape framing editor and local cape library manager.
 * - Upload an image via file picker, Ctrl+V clipboard paste, or drag-and-drop onto the window.
 * - Drag directly on the 10:16 cape canvas to pan, scroll or drag sliders to zoom, and toggle Fill/Fit/Flip/Lining.
 * - Manage up to [CustomCapeStore.MAX_CAPES] saved capes locally and equip immediately.
 */
class CustomCapeEditorScreen(private val parent: Screen?) : Screen(Component.literal("Custom Cape Editor")) {
    private data class Rect(val x: Int, val y: Int, val w: Int, val h: Int) {
        fun contains(px: Double, py: Double): Boolean = px >= x && px < x + w && py >= y && py < y + h
        val right get() = x + w
        val bottom get() = y + h
    }

    private enum class SliderKind { ZOOM, OFFSET_X, OFFSET_Y }

    private val targets = ArrayList<Pair<Rect, () -> Unit>>()
    private val sliderTracks = ArrayList<Pair<Rect, SliderKind>>()
    private var draggingSlider: SliderKind? = null
    private var draggingTrack: Rect? = null
    private var draggingCanvas = false
    private var lastCanvasBox: Rect? = null
    private var statusMessage = "Drag image to reposition · Scroll to zoom · Drop file or Ctrl+V"
    private var statusError = false

    private var previewTexId: Identifier? = null
    private var previewTex: DynamicTexture? = null
    private var previewGen = -1L

    override fun isPauseScreen(): Boolean = false

    private fun panel(): Rect {
        val w = min(width - 24, 560)
        val h = min(height - 24, 350)
        return Rect((width - w) / 2, (height - h) / 2, w, h)
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        VisualModule.INSTANCE.refreshTheme()
        CustomCapeStore.ensureLoaded()
        targets.clear()
        sliderTracks.clear()

        graphics.fill(0, 0, width, height, GuiTheme.DIALOG_SHADE)
        val p = panel()
        GuiTheme.roundedRectBordered(graphics, p.x, p.y, p.w, p.h, GuiTheme.RADIUS,
            GuiTheme.PANEL_TOP, GuiTheme.PANEL_BOTTOM, GuiTheme.BORDER)

        // Header bar
        val back = Rect(p.x + 10, p.y + 8, 18 + font.width("Custom Cape Editor"), 14)
        graphics.text(font, "‹  Custom Cape Editor", back.x, back.y + 3,
            if (back.contains(mouseX.toDouble(), mouseY.toDouble())) GuiTheme.TEXT_PRIMARY else GuiTheme.TEXT_SECONDARY, false)
        targets.add(back to { onClose() })

        val libCount = "${CustomCapeStore.list().size}/${CustomCapeStore.MAX_CAPES} saved"
        graphics.text(font, libCount, p.right - 10 - font.width(libCount), back.y + 3, GuiTheme.TEXT_MUTED, false)

        // Left: 10:16 live cape framing canvas
        val canvasH = min(230, p.h - 86)
        val canvasW = (canvasH * 10) / 16
        val canvasBox = Rect(p.x + 18, p.y + 34, canvasW, canvasH)
        lastCanvasBox = canvasBox
        GuiTheme.roundedRectBordered(graphics, canvasBox.x - 3, canvasBox.y - 3, canvasBox.w + 6, canvasBox.h + 6,
            GuiTheme.RADIUS_SMALL, GuiTheme.CARD_BG, GuiTheme.CARD_BG, GuiTheme.BORDER)

        val texId = activePreviewTexture()
        if (texId != null) {
            blitCanvas(graphics, texId, canvasBox)
            // Subtle rule-of-thirds guide lines while dragging
            if (draggingCanvas) {
                val guide = 0x55FFFFFF
                graphics.fill(canvasBox.x + canvasBox.w / 3, canvasBox.y, canvasBox.x + canvasBox.w / 3 + 1, canvasBox.bottom, guide)
                graphics.fill(canvasBox.x + canvasBox.w * 2 / 3, canvasBox.y, canvasBox.x + canvasBox.w * 2 / 3 + 1, canvasBox.bottom, guide)
                graphics.fill(canvasBox.x, canvasBox.y + canvasBox.h / 3, canvasBox.right, canvasBox.y + canvasBox.h / 3 + 1, guide)
                graphics.fill(canvasBox.x, canvasBox.y + canvasBox.h * 2 / 3, canvasBox.right, canvasBox.y + canvasBox.h * 2 / 3 + 1, guide)
            }
        } else {
            graphics.centeredText(font, "No image yet", canvasBox.x + canvasBox.w / 2, canvasBox.y + canvasBox.h / 2 - 10, GuiTheme.TEXT_MUTED)
            graphics.centeredText(font, "Upload or Drop", canvasBox.x + canvasBox.w / 2, canvasBox.y + canvasBox.h / 2 + 4, GuiTheme.TEXT_MUTED)
        }
        graphics.centeredText(font, "10:16 Cape Frame", canvasBox.x + canvasBox.w / 2, canvasBox.bottom + 8, GuiTheme.TEXT_MUTED)

        // Right column: controls & saved library
        val rx = canvasBox.right + 18
        val rw = p.right - rx - 14
        var y = p.y + 32

        // Row 1: Upload + Paste + Equip
        val bw = (rw - 12) / 3
        drawButton(graphics, Rect(rx, y, bw, 18), "Upload Image…", mouseX, mouseY, accent = true) {
            setStatus("Opening file dialog…", false)
            CustomCapeStore.pickFileAsync { entry, err -> onImportResult(entry, err) }
        }
        drawButton(graphics, Rect(rx + bw + 6, y, bw, 18), "Paste (Ctrl+V)", mouseX, mouseY) {
            pasteClipboard()
        }
        val worn = CosmeticsModule.INSTANCE.worn(CosmeticSlot.CAPE) == CosmeticStyle.CUSTOM_CAPE
        drawButton(graphics, Rect(rx + (bw + 6) * 2, y, rw - (bw + 6) * 2, 18),
            if (worn) "✔ Equipped" else "Equip Cape", mouseX, mouseY, accent = worn) {
            CosmeticsModule.INSTANCE.slot(CosmeticSlot.CAPE).style.setValue(CosmeticStyle.CUSTOM_CAPE.id)
            CosmeticsModule.INSTANCE.note("UI EQUIP custom_cape")
            setStatus("Custom Cape equipped!", false)
            click()
        }
        y += 26

        // Framing controls for the active cape
        val active = CustomCapeStore.active()
        val tr = active?.transform ?: CustomCapeCrop.Transform.DEFAULT

        // Row 2: Fill / Fit / Flip H / Reset
        val modeW = (rw - 18) / 4
        drawButton(graphics, Rect(rx, y, modeW, 16), "Fill", mouseX, mouseY, accent = tr.fitMode == CustomCapeCrop.FitMode.FILL) {
            mutateActive { it.copy(fitMode = CustomCapeCrop.FitMode.FILL) }
        }
        drawButton(graphics, Rect(rx + modeW + 6, y, modeW, 16), "Fit", mouseX, mouseY, accent = tr.fitMode == CustomCapeCrop.FitMode.FIT) {
            mutateActive { it.copy(fitMode = CustomCapeCrop.FitMode.FIT) }
        }
        drawButton(graphics, Rect(rx + (modeW + 6) * 2, y, modeW, 16), if (tr.flipX) "Flip: ON" else "Flip H",
            mouseX, mouseY, accent = tr.flipX) {
            mutateActive { it.copy(flipX = !it.flipX) }
        }
        drawButton(graphics, Rect(rx + (modeW + 6) * 3, y, rw - (modeW + 6) * 3, 16), "Reset", mouseX, mouseY) {
            mutateActive { CustomCapeCrop.Transform.DEFAULT }
        }
        y += 24

        // Sliders: Zoom, Horizontal (X), Vertical (Y)
        y = drawSlider(graphics, rx, y, rw, "Zoom", String.format(Locale.ROOT, "%.2fx", tr.zoom),
            (tr.zoom - CustomCapeCrop.MIN_ZOOM) / (CustomCapeCrop.MAX_ZOOM - CustomCapeCrop.MIN_ZOOM), SliderKind.ZOOM)
        y = drawSlider(graphics, rx, y, rw, "Horizontal (X)", String.format(Locale.ROOT, "%+.0f%%", tr.offsetX * 100f),
            (tr.offsetX + CustomCapeCrop.MAX_OFFSET) / (2f * CustomCapeCrop.MAX_OFFSET), SliderKind.OFFSET_X)
        y = drawSlider(graphics, rx, y, rw, "Vertical (Y)", String.format(Locale.ROOT, "%+.0f%%", tr.offsetY * 100f),
            (tr.offsetY + CustomCapeCrop.MAX_OFFSET) / (2f * CustomCapeCrop.MAX_OFFSET), SliderKind.OFFSET_Y)

        // Lining mode row
        val liningRow = Rect(rx, y, rw, 16)
        graphics.text(font, "Inner Lining", liningRow.x, liningRow.y + 4, GuiTheme.TEXT_SECONDARY, false)
        val liningBtn = Rect(liningRow.right - 96, liningRow.y, 96, 16)
        drawButton(graphics, liningBtn, tr.innerStyle.label, mouseX, mouseY) {
            mutateActive { it.copy(innerStyle = it.innerStyle.next()) }
        }
        y += 24

        // Saved custom capes library strip
        graphics.text(font, "Saved Capes", rx, y, GuiTheme.TEXT_PRIMARY, false)
        if (active != null) {
            val delBtn = Rect(rx + rw - 52, y - 2, 52, 14)
            drawButton(graphics, delBtn, "Delete", mouseX, mouseY) {
                CustomCapeStore.delete(active.id)
                setStatus("Removed '${active.name}'", false)
                click()
            }
        }
        y += 16

        val list = CustomCapeStore.list()
        if (list.isEmpty()) {
            graphics.text(font, "Upload an image to add it to your library.", rx, y + 6, GuiTheme.TEXT_MUTED, false)
        } else {
            var cx = rx
            var cy = y
            val maxBottom = p.bottom - 26
            for (entry in list) {
                val label = GuiTheme.fit(font, entry.name, 96)
                val chipW = font.width(label) + 12
                if (cx + chipW > rx + rw) {
                    cx = rx
                    cy += 18
                }
                if (cy + 14 > maxBottom) break
                val chip = Rect(cx, cy, chipW, 14)
                val sel = active?.id == entry.id
                GuiTheme.roundedRect(graphics, chip.x, chip.y, chip.w, chip.h, 4,
                    if (sel) GuiTheme.SLIDER_FILL else if (chip.contains(mouseX.toDouble(), mouseY.toDouble())) GuiTheme.CARD_BG_HOVER else GuiTheme.CARD_BG)
                graphics.text(font, label, chip.x + 6, chip.y + 3, if (sel) GuiTheme.TEXT_ON_ACCENT else GuiTheme.TEXT_PRIMARY, false)
                targets.add(chip to {
                    CustomCapeStore.select(entry.id)
                    setStatus("Selected '${entry.name}'", false)
                    click()
                })
                cx += chipW + 5
            }
        }

        // Bottom status bar
        graphics.text(font, GuiTheme.fit(font, statusMessage, p.w - 24), p.x + 12, p.bottom - 16,
            if (statusError) 0xFFFF6B6B.toInt() else GuiTheme.TEXT_MUTED, false)

        super.extractRenderState(graphics, mouseX, mouseY, partialTick)
    }

    private fun drawButton(
        graphics: GuiGraphicsExtractor,
        rect: Rect,
        label: String,
        mouseX: Int,
        mouseY: Int,
        accent: Boolean = false,
        onClick: () -> Unit,
    ) {
        val hovered = rect.contains(mouseX.toDouble(), mouseY.toDouble())
        val bg = when {
            accent -> GuiTheme.SLIDER_FILL
            hovered -> GuiTheme.CARD_BG_HOVER
            else -> GuiTheme.CARD_BG
        }
        GuiTheme.roundedRectBordered(graphics, rect.x, rect.y, rect.w, rect.h, 4, bg, bg, GuiTheme.BORDER)
        graphics.centeredText(font, GuiTheme.fit(font, label, rect.w - 6), rect.x + rect.w / 2, rect.y + (rect.h - 8) / 2,
            if (accent) GuiTheme.TEXT_ON_ACCENT else GuiTheme.TEXT_PRIMARY)
        targets.add(rect to onClick)
    }

    private fun drawSlider(
        graphics: GuiGraphicsExtractor,
        x: Int,
        y: Int,
        w: Int,
        label: String,
        valueText: String,
        fraction: Float,
        kind: SliderKind,
    ): Int {
        val clamped = fraction.coerceIn(0f, 1f)
        graphics.text(font, label, x, y, GuiTheme.TEXT_SECONDARY, false)
        graphics.text(font, valueText, x + w - font.width(valueText), y, GuiTheme.TEXT_PRIMARY, false)
        val track = Rect(x, y + 12, w, 4)
        graphics.fill(track.x, track.y, track.right, track.bottom, GuiTheme.SLIDER_TRACK)
        val filled = track.x + (track.w * clamped).toInt()
        graphics.fill(track.x, track.y, filled, track.bottom, GuiTheme.SLIDER_FILL)
        graphics.fill(filled - 2, track.y - 3, filled + 2, track.bottom + 3,
            if (draggingSlider == kind) GuiTheme.TEXT_PRIMARY else GuiTheme.SWITCH_KNOB)
        sliderTracks.add(Rect(track.x, track.y - 5, track.w, track.h + 10) to kind)
        return y + 24
    }

    private fun activePreviewTexture(): Identifier? {
        val surface = CustomCapeStore.activeSurface() ?: return null
        val gen = CustomCapeStore.generation
        if (previewTex != null && previewGen == gen) return previewTexId
        val tex = previewTex ?: run {
            val id = Identifier.fromNamespaceAndPath("geileraddons", "cosmetics/custom_cape_editor_preview")
            val created = DynamicTexture({ "GeilerAddons custom cape preview" },
                NativeImage(CustomCapeCrop.OUT_WIDTH, CustomCapeCrop.OUT_HEIGHT, true))
            minecraft.textureManager.register(id, created)
            previewTexId = id
            previewTex = created
            created
        }
        val pixels = tex.pixels ?: return previewTexId
        val w = min(surface.width, pixels.width)
        val h = min(surface.height, pixels.height)
        for (y in 0 until h) {
            val row = y * surface.width
            for (x in 0 until w) pixels.setPixel(x, y, surface.argb[row + x])
        }
        tex.upload()
        previewGen = gen
        return previewTexId
    }

    private fun blitCanvas(graphics: GuiGraphicsExtractor, id: Identifier, box: Rect) {
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(box.x.toFloat(), box.y.toFloat())
        pose.scale(box.w / CustomCapeCrop.OUT_WIDTH.toFloat(), box.h / CustomCapeCrop.OUT_HEIGHT.toFloat())
        graphics.blit(RenderPipelines.GUI_TEXTURED, id, 0, 0, 0f, 0f,
            CustomCapeCrop.OUT_WIDTH, CustomCapeCrop.OUT_HEIGHT, CustomCapeCrop.OUT_WIDTH, CustomCapeCrop.OUT_HEIGHT)
        pose.popMatrix()
    }

    private fun mutateActive(save: Boolean = true, fn: (CustomCapeCrop.Transform) -> CustomCapeCrop.Transform) {
        val active = CustomCapeStore.active() ?: run {
            setStatus("Upload an image first.", true)
            return
        }
        CustomCapeStore.updateTransform(active.id, fn(active.transform), save)
    }

    private fun onImportResult(entry: CustomCapeStore.Entry?, error: String?) {
        if (entry != null) {
            CosmeticsModule.INSTANCE.slot(CosmeticSlot.CAPE).style.setValue(CosmeticStyle.CUSTOM_CAPE.id)
            setStatus("Loaded '${entry.name}' — drag to position!", false)
            click()
        } else if (error != null) {
            setStatus(error, true)
        }
    }

    private fun pasteClipboard() {
        setStatus("Reading clipboard…", false)
        CustomCapeStore.importClipboardAsync { entry, err -> onImportResult(entry, err) }
    }

    private fun setStatus(msg: String, error: Boolean) {
        statusMessage = msg
        statusError = error
    }

    // ---- Input handling -------------------------------------------------------------------------

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (event.button() == 0) {
            val canvas = lastCanvasBox
            if (canvas != null && canvas.contains(event.x(), event.y()) && CustomCapeStore.active() != null) {
                draggingCanvas = true
                return true
            }
            for ((track, kind) in sliderTracks) {
                if (track.contains(event.x(), event.y())) {
                    draggingSlider = kind
                    draggingTrack = track
                    applySlider(event.x(), save = false)
                    return true
                }
            }
            for ((rect, action) in targets) {
                if (rect.contains(event.x(), event.y())) {
                    action()
                    return true
                }
            }
        }
        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseDragged(event: MouseButtonEvent, dragX: Double, dragY: Double): Boolean {
        if (draggingCanvas) {
            val canvas = lastCanvasBox
            if (canvas != null && canvas.w > 0 && canvas.h > 0) {
                val dx = (dragX / canvas.w).toFloat() * 2f
                val dy = (dragY / canvas.h).toFloat() * 2f
                mutateActive(save = false) { it.copy(offsetX = it.offsetX + dx, offsetY = it.offsetY + dy) }
            }
            return true
        }
        if (draggingSlider != null) {
            applySlider(event.x(), save = false)
            return true
        }
        return super.mouseDragged(event, dragX, dragY)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (draggingCanvas || draggingSlider != null) {
            draggingCanvas = false
            draggingSlider = null
            draggingTrack = null
            CustomCapeStore.saveToDisk()
            return true
        }
        return super.mouseReleased(event)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        val canvas = lastCanvasBox
        if (canvas != null && canvas.contains(mouseX, mouseY) && CustomCapeStore.active() != null) {
            val factor = if (scrollY > 0) 1.1f else 1f / 1.1f
            mutateActive(save = true) { it.copy(zoom = it.zoom * factor) }
            return true
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
            onClose()
            return true
        }
        if (event.key() == GLFW.GLFW_KEY_V && event.hasControlDown()) {
            pasteClipboard()
            return true
        }
        return super.keyPressed(event)
    }

    override fun onFilesDrop(paths: List<Path>) {
        val file = paths.firstOrNull() ?: return
        setStatus("Importing dropped image…", false)
        CustomCapeStore.importFileAsync(file) { entry, err -> onImportResult(entry, err) }
    }

    private fun applySlider(mouseX: Double, save: Boolean) {
        val track = draggingTrack ?: return
        val kind = draggingSlider ?: return
        val frac = ((mouseX - track.x) / max(1, track.w)).toFloat().coerceIn(0f, 1f)
        mutateActive(save = save) { t ->
            when (kind) {
                SliderKind.ZOOM -> t.copy(zoom = CustomCapeCrop.MIN_ZOOM + frac * (CustomCapeCrop.MAX_ZOOM - CustomCapeCrop.MIN_ZOOM))
                SliderKind.OFFSET_X -> t.copy(offsetX = -CustomCapeCrop.MAX_OFFSET + frac * (2f * CustomCapeCrop.MAX_OFFSET))
                SliderKind.OFFSET_Y -> t.copy(offsetY = -CustomCapeCrop.MAX_OFFSET + frac * (2f * CustomCapeCrop.MAX_OFFSET))
            }
        }
    }

    override fun onClose() {
        minecraft.gui.setScreen(parent)
    }

    override fun removed() {
        CustomCapeStore.saveToDisk()
        ModConfig.save()
        previewTexId?.let { minecraft.textureManager.release(it) }
        previewTexId = null
        previewTex = null
        super.removed()
    }

    private fun click() {
        minecraft.soundManager.play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f))
    }
}
