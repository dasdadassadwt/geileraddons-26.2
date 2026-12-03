package geiler.addons.client.gui

import geiler.addons.client.config.ConfigSync
import geiler.addons.client.config.ConfigSyncRules
import geiler.addons.client.module.impl.VisualModule
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.concurrent.CompletableFuture
import kotlin.math.sign
import java.util.Locale

/**
 * Config Sync folder browser: walks the instance folder, a tick box per file and folder. Ticking a folder takes
 * everything in it (also files added later); opening it lets the player untick parts. Save hands the selection to
 * [ConfigSync.setSelection]; Escape and Cancel discard it.
 */
class ConfigSyncFolderScreen(private val parent: Screen?) : Screen(Component.literal("Choose Folders")) {
    private class Entry(val name: String, val path: String, val dir: Boolean, val size: Long, val locked: Boolean)

    private var sel = ConfigSync.selection()
    private var dir = ""
    private var scroll = 0
    private var entries: List<Entry> = emptyList()
    private var listError = ""
    @Volatile private var total = "Counting…"
    @Volatile private var overLimit = false
    private var measureRun = 0

    override fun isPauseScreen(): Boolean = false

    override fun init() {
        open(dir)
        remeasure()
    }

    private fun open(path: String) {
        dir = path
        scroll = 0
        listError = ""
        entries = try {
            Files.list(ConfigSync.root.resolve(path)).use { stream ->
                stream.filter { !Files.isSymbolicLink(it) }.map { file ->
                    val name = file.fileName.toString()
                    val rel = if (path.isEmpty()) name else "$path/$name"
                    val isDir = Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)
                    val locked = if (isDir) ConfigSyncRules.blocked(rel) else !ConfigSyncRules.isSynced(rel)
                    Entry(name, rel, isDir, if (isDir) 0L else runCatching { Files.size(file) }.getOrDefault(0L), locked)
                }.toList()
            }.sortedWith(compareBy<Entry>({ !it.dir }, { it.name.lowercase(Locale.ROOT) }))
        } catch (error: Exception) {
            listError = "Cannot read this folder: ${error.javaClass.simpleName}"
            emptyList()
        }
    }

    /** Counts the selection off the client thread; only the latest run may write the footer. */
    private fun remeasure() {
        val run = ++measureRun
        val snapshot = sel
        total = "Counting…"
        CompletableFuture.supplyAsync { runCatching { ConfigSyncRules.measure(ConfigSync.root, snapshot) } }.thenAcceptAsync({ result ->
            if (run != measureRun) return@thenAcceptAsync
            result.onSuccess {
                // Zip usually shrinks text configs a lot; raw bytes over the limit only warn.
                overLimit = it[1] > ConfigSyncRules.MAX_ZIP_BYTES
                total = "Selected: ${it[0]} files, ${kb(it[1])} (Gist limit ${kb(ConfigSyncRules.MAX_ZIP_BYTES.toLong())} zipped)"
            }.onFailure {
                overLimit = true
                total = "Selected: ${it.message ?: it.javaClass.simpleName}"
            }
        }, Minecraft.getInstance())
    }

    private fun toggle(path: String) {
        sel = ConfigSyncRules.toggle(sel, path)
        remeasure()
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        VisualModule.INSTANCE.refreshTheme()
        val panel = panel()
        graphics.fill(0, 0, width, height, GuiTheme.DIALOG_SHADE)
        GuiTheme.roundedRectBordered(graphics, panel.x, panel.y, panel.w, panel.h, GuiTheme.RADIUS,
            GuiTheme.PANEL_TOP, GuiTheme.PANEL_BOTTOM, GuiTheme.BORDER)
        graphics.text(font, "Choose Folders", panel.x + 10, panel.y + 9, GuiTheme.TEXT_PRIMARY)
        val crumb = "Instance" + (if (dir.isEmpty()) "" else " / " + dir.replace("/", " / "))
        graphics.text(font, GuiTheme.fit(font, crumb, panel.w - 80), panel.x + 10, panel.y + 21, GuiTheme.TEXT_MUTED)
        if (dir.isNotEmpty()) button(graphics, upRect(), "Up", mouseX, mouseY)

        val view = viewRect()
        val rows = maxOf(1, view.h / ROW)
        scroll = scroll.coerceIn(0, maxOf(0, entries.size - rows))
        graphics.enableScissor(view.x, view.y, view.x + view.w, view.y + view.h)
        for (index in scroll until minOf(entries.size, scroll + rows)) {
            val entry = entries[index]
            val y = view.y + (index - scroll) * ROW
            val hover = !entry.locked && mouseX >= view.x && mouseX < view.x + view.w && mouseY >= y && mouseY < y + ROW
            if (hover) GuiTheme.roundedRect(graphics, view.x, y, view.w - 4, ROW - 1, GuiTheme.RADIUS_SMALL, GuiTheme.CARD_BG_HOVER)
            if (!entry.locked) tickBox(graphics, view.x + 5, y + 5, ConfigSyncRules.tick(entry.path, sel))
            val color = if (entry.locked) GuiTheme.TEXT_MUTED else GuiTheme.TEXT_PRIMARY
            graphics.text(font, GuiTheme.fit(font, entry.name + if (entry.dir) "/" else "", view.w - 130), view.x + 22, y + 6, color)
            val right = when {
                entry.locked -> "never synced"
                entry.dir -> "open ›"
                else -> kb(entry.size)
            }
            graphics.text(font, right, view.x + view.w - 10 - font.width(right), y + 6, GuiTheme.TEXT_MUTED)
        }
        graphics.disableScissor()
        if (listError.isNotEmpty()) graphics.text(font, listError, view.x + 8, view.y + 8, GuiTheme.TEXT_ERROR)
        else if (entries.isEmpty()) graphics.text(font, "Empty folder.", view.x + 8, view.y + 8, GuiTheme.TEXT_MUTED)

        graphics.text(font, GuiTheme.fit(font, total, panel.w - 180), panel.x + 10, panel.y + panel.h - 21,
            if (overLimit) GuiTheme.TEXT_WARN else GuiTheme.TEXT_MUTED)
        button(graphics, saveRect(), "Save", mouseX, mouseY)
        button(graphics, cancelRect(), "Cancel", mouseX, mouseY)
        super.extractRenderState(graphics, mouseX, mouseY, partialTick)
    }

    private fun tickBox(graphics: GuiGraphicsExtractor, x: Int, y: Int, tick: ConfigSyncRules.Tick) {
        graphics.fill(x, y, x + 10, y + 10, GuiTheme.BORDER)
        graphics.fill(x + 1, y + 1, x + 9, y + 9, GuiTheme.CARD_BG)
        when (tick) {
            ConfigSyncRules.Tick.ON -> graphics.fill(x + 2, y + 2, x + 8, y + 8, GuiTheme.SLIDER_FILL)
            ConfigSyncRules.Tick.PARTIAL -> graphics.fill(x + 2, y + 4, x + 8, y + 6, GuiTheme.SLIDER_FILL)
            ConfigSyncRules.Tick.OFF -> Unit
        }
    }

    private fun button(graphics: GuiGraphicsExtractor, rect: GuiRect, label: String, mouseX: Int, mouseY: Int) {
        val hover = rect.contains(mouseX, mouseY)
        GuiTheme.roundedRect(graphics, rect.x, rect.y, rect.w, rect.h, GuiTheme.RADIUS_SMALL,
            if (hover) GuiTheme.CATEGORY_SELECTED else GuiTheme.CATEGORY_HOVER)
        graphics.text(font, label, rect.x + (rect.w - font.width(label)) / 2, rect.y + 5,
            if (hover) GuiTheme.TEXT_ON_ACCENT else GuiTheme.TEXT_PRIMARY)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (event.button() != 0) return super.mouseClicked(event, doubleClick)
        val x = event.x().toInt()
        val y = event.y().toInt()
        when {
            dir.isNotEmpty() && upRect().contains(x, y) -> open(dir.substringBeforeLast('/', ""))
            saveRect().contains(x, y) -> {
                ConfigSync.setSelection(sel)
                close()
            }
            cancelRect().contains(x, y) -> close()
            viewRect().contains(x, y) -> {
                val entry = entries.getOrNull(scroll + (y - viewRect().y) / ROW) ?: return true
                if (entry.locked) return true
                // The tick box toggles; the rest of a folder row opens it.
                if (entry.dir && x >= viewRect().x + 20) open(entry.path) else toggle(entry.path)
            }
            else -> return super.mouseClicked(event, doubleClick)
        }
        return true
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        scroll = maxOf(0, scroll - sign(scrollY).toInt() * 3)
        return true
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (event.key() == org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) {
            close()
            return true
        }
        return super.keyPressed(event)
    }

    /** Escape discards: unlike a tick list, a wrong selection can push or pull other mods' files. */
    override fun onClose() = close()

    private fun close() {
        measureRun++
        minecraft?.gui?.setScreen(parent)
    }

    private fun kb(bytes: Long): String = if (bytes < 1024) "$bytes B" else "${bytes / 1024} KB"

    private fun panel(): GuiRect {
        val w = minOf(560, maxOf(1, width - 20))
        val h = minOf(400, maxOf(1, height - 20))
        return GuiRect((width - w) / 2, (height - h) / 2, w, h)
    }

    private fun viewRect(): GuiRect = panel().let { GuiRect(it.x + 8, it.y + 36, it.w - 16, it.h - 36 - 30) }
    private fun upRect(): GuiRect = panel().let { GuiRect(it.x + it.w - 58, it.y + 8, 50, 18) }
    private fun saveRect(): GuiRect = panel().let { GuiRect(it.x + it.w - 128, it.y + it.h - 26, 58, 18) }
    private fun cancelRect(): GuiRect = panel().let { GuiRect(it.x + it.w - 66, it.y + it.h - 26, 58, 18) }

    private companion object {
        const val ROW = 20
    }
}
