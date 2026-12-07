package geiler.addons.client.gui

import geiler.addons.client.account.TokenLogin
import geiler.addons.client.cosmetics.MojangAccount
import geiler.addons.client.module.impl.VisualModule
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.network.chat.Component
import org.lwjgl.glfw.GLFW

/**
 * Signs the running game into another Microsoft account from a pasted session token. In memory only: a restart
 * restores the launcher's account and no refresh token is kept. Fetch token copies the current token to the clipboard
 * and shows when it expires; Login looks the pasted token up at Mojang and, on success, switches the account.
 */
class SessionScreen(private val parent: Screen?) : Screen(Component.literal("Session")) {
    private lateinit var tokenBox: EditBox
    private lateinit var loginButton: Button
    private var status = ""
    private var statusColor = GuiTheme.TEXT_MUTED

    public override fun init() {
        val saved = if (::tokenBox.isInitialized) tokenBox.value else ""
        val fieldWidth = minOf(width - 40, 420)
        val x = (width - fieldWidth) / 2
        val y = height / 2 - 30
        tokenBox = addRenderableWidget(EditBox(font, x, y, fieldWidth, 20, Component.literal("Session token")))
        tokenBox.setMaxLength(4096)
        tokenBox.setHint(Component.literal("Paste a session token"))
        tokenBox.value = saved
        val half = (fieldWidth - 6) / 2
        loginButton = addRenderableWidget(
            Button.builder(Component.literal("Login")) { login() }.bounds(x, y + 28, half, 20).build(),
        )
        addRenderableWidget(
            Button.builder(Component.literal("Fetch token")) { fetch() }.bounds(x + half + 6, y + 28, fieldWidth - half - 6, 20).build(),
        )
        addRenderableWidget(
            Button.builder(Component.literal("Done")) { onClose() }.bounds(x, y + 56, fieldWidth, 20).build(),
        )
    }

    override fun isPauseScreen(): Boolean = false

    private fun fetch() {
        val token = MojangAccount.token()
        minecraft.keyboardHandler.setClipboard(token)
        status = TokenLogin.preview(token)
        statusColor = GuiTheme.TEXT_MUTED
    }

    private fun login() {
        val token = tokenBox.value.trim()
        if (token.isEmpty()) {
            status = "Paste a token first."
            statusColor = GuiTheme.TEXT_ERROR
            return
        }
        loginButton.active = false
        status = "Logging in…"
        statusColor = GuiTheme.TEXT_MUTED
        TokenLogin.login(token) { result ->
            loginButton.active = true
            when (result) {
                is TokenLogin.Result.Ok -> {
                    status = "Logged in as ${result.name}"
                    statusColor = LOGGED_IN
                }
                TokenLogin.Result.Denied -> {
                    status = "Token rejected (401). Check it and try again."
                    statusColor = GuiTheme.TEXT_ERROR
                }
                is TokenLogin.Result.Error -> {
                    status = result.message
                    statusColor = GuiTheme.TEXT_ERROR
                }
            }
        }
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        VisualModule.INSTANCE.refreshTheme()
        graphics.fill(0, 0, width, height, GuiTheme.DIALOG_SHADE)
        graphics.centeredText(font, "Session", width / 2, height / 2 - 56, GuiTheme.TEXT_PRIMARY)
        if (status.isNotEmpty()) {
            graphics.centeredText(font, GuiTheme.fit(font, status, width - 40), width / 2, height / 2 + 2, statusColor)
        }
        graphics.centeredText(font, "In-memory only — restarting restores the launcher's account.", width / 2, height - 28, GuiTheme.TEXT_MUTED)
        graphics.centeredText(font, "No refresh token is stored.", width / 2, height - 18, GuiTheme.TEXT_MUTED)
        super.extractRenderState(graphics, mouseX, mouseY, partialTick)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
            onClose()
            return true
        }
        return super.keyPressed(event)
    }

    override fun onClose() {
        minecraft.gui.setScreen(parent)
    }

    private companion object {
        /** A green that reads as success on the dialog shade, independent of the theme accent. */
        const val LOGGED_IN = 0xFF5ED17E.toInt()
    }
}
