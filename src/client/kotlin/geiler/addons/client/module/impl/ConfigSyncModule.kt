package geiler.addons.client.module.impl

import geiler.addons.client.config.ConfigSync
import geiler.addons.client.config.ConfigSyncRules
import geiler.addons.client.config.ModConfig
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.gui.GuiTheme
import geiler.addons.client.module.ModuleAction
import geiler.addons.client.module.ModulePreview
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.utility.ChatNotice
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component

/**
 * Config Sync buttons. The toggle is mirrored into `~/.geileraddons/config-sync.json` next to the token, because the
 * launch download runs before config.json is read. Connect turns the module on.
 */
class ConfigSyncModule private constructor(vararg actions: ModuleAction) : Module(
    "Config Sync",
    "Back up this mod's config and any instance folders you pick to a secret GitHub Gist: download at launch, upload when the game closes.",
    Category.MISCELLANEOUS,
    false,
    *actions,
), ModulePreview {
    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 200L, 384)

    init {
        group(SettingGroup(GROUP, *actions))
    }

    // Live status under the buttons: the running stage with a progress bar, or the last result.
    override fun previewGroupName(): String = GROUP
    override fun previewHeight(width: Int, availableHeight: Int): Int = 40

    override fun previewLines(font: Font, width: Int): List<Component> = listOf(Component.literal(ConfigSync.panelLine()))

    override fun drawPreview(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int, width: Int, height: Int): Boolean {
        val fraction = ConfigSync.panelFraction()
        val color = if (ConfigSync.stage == ConfigSyncRules.Stage.FAILED) GuiTheme.TEXT_ERROR else GuiTheme.TEXT_PRIMARY
        val lines = font.split(Component.literal(ConfigSync.panelLine()), width).take(if (fraction == null) 3 else 2)
        lines.forEachIndexed { i, line -> graphics.text(font, line, x, y + i * 10, color, false) }
        if (fraction != null) {
            val barY = y + height - 6
            graphics.fill(x, barY, x + width, barY + 4, GuiTheme.SLIDER_TRACK)
            graphics.fill(x, barY, x + (width * fraction).toInt(), barY + 4, GuiTheme.SLIDER_FILL)
        }
        return true
    }

    override fun showsKeybindControl(): Boolean = false

    override fun onEnable() {
        ConfigSync.setEnabled(true)
        diagnostics.enable("connected=${ConfigSync.connected()} gist=${ConfigSync.gistId().ifEmpty { "none" }} ready=${ConfigSync.sessionReady}")
    }

    override fun onDisable() {
        ConfigSync.setEnabled(false)
        diagnostics.disable()
    }

    fun tick() {
        if (isEnabled()) {
            diagnostics.advance()
            ConfigSync.drainEvents { diagnostics.event(it) }
            diagnostics.statusOnChange(200L) {
                "connected=${ConfigSync.connected()} ready=${ConfigSync.sessionReady} gist=${ConfigSync.gistId().ifEmpty { "none" }} " +
                    "last=${ConfigSync.lastSyncedShort()} requests=${ConfigSync.requests} failures=${ConfigSync.failures}"
            }
        }
        val notice = ConfigSync.pendingNotice ?: return
        if (Minecraft.getInstance().player == null) return
        ConfigSync.pendingNotice = null
        say(notice)
    }

    private fun connectFromClipboard() {
        val text = Minecraft.getInstance().keyboardHandler.clipboard.trim()
        if (!ConfigSyncRules.plausibleToken(text)) {
            say("Copy your GitHub token first (starts with ghp_ or github_pat_), then click Connect.")
            return
        }
        setEnabled(true)
        say("Checking the token with GitHub…")
        ConfigSync.connect(text) { reply(it) }
    }

    private fun uploadNow() {
        ModConfig.flushNow()
        say("Uploading…")
        ConfigSync.uploadNow { reply(it) }
    }

    private fun status() {
        say(
            if (!ConfigSync.connected()) "Not connected. Copy a GitHub token with Gists access, then click Connect."
            else "Connected. Gist ${ConfigSync.gistId().ifEmpty { "not created yet" }}. Uploads this session: " +
                "${if (ConfigSync.sessionReady) "on" else "off"}. Last: ${ConfigSync.lastResult()}",
        )
    }

    private fun reply(text: String) = Minecraft.getInstance().execute { say(text) }

    private fun say(text: String) {
        ChatNotice.send("Config Sync: $text")
    }

    companion object {
        private const val GROUP = "GitHub Gist"

        @JvmField
        val INSTANCE: ConfigSyncModule = ConfigSyncModule(
            ModuleAction("Connect", "Reads a GitHub token from the clipboard, checks it, and saves it to ~/.geileraddons.", Runnable { INSTANCE.connectFromClipboard() }),
            ModuleAction("Choose Folders", "Pick which files and folders of this instance sync, including other mods' configs.", Runnable {
                val mc = Minecraft.getInstance()
                mc.gui.setScreen(geiler.addons.client.gui.ConfigSyncFolderScreen(mc.gui.screen()))
            }),
            ModuleAction("Status", "Shows whether sync is connected and the last result.", Runnable { INSTANCE.status() }),
            ModuleAction("Upload Now", "Uploads the current config now instead of waiting for the game to close.", Runnable { INSTANCE.uploadNow() }),
            ModuleAction("Download Next Launch", "Replaces this PC's config with the GitHub copy at the next start.", Runnable { INSTANCE.say(ConfigSync.downloadOnNextLaunch()) }),
            ModuleAction("Disconnect", "Removes the token from this PC. The Gist on GitHub is kept.", Runnable { INSTANCE.say(ConfigSync.disconnect()); INSTANCE.setEnabled(false) }),
        )
    }
}
