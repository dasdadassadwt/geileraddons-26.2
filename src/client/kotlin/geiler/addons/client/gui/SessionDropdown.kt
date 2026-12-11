package geiler.addons.client.gui

import geiler.addons.client.account.TokenLogin
import geiler.addons.client.cosmetics.MojangAccount
import geiler.addons.client.module.impl.AccountSwitcherModule
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.fabricmc.fabric.api.client.screen.v1.Screens
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component

/**
 * The title screen's Session button; a click drops a panel under it to sign the running game into another Microsoft
 * account from a pasted session token. In memory only: a restart restores the launcher's account and no refresh token
 * is kept. The pasted token is only held while the panel is open. Fetch token copies the current token to the
 * clipboard and shows when it expires; Login looks the pasted token up at Mojang and, on success, switches the account.
 */
class SessionDropdown(private val screen: Screen) {
    private val header = Header()
    private var widgets = emptyList<AbstractWidget>()
    private var tokenBox: EditBox? = null
    private var loginButton: Button? = null
    private var open = false
    private var status = ""
    private var statusColor = GuiTheme.TEXT_MUTED
    private var panelX = 0
    private var panelY = 0
    private var panelWidth = 0

    fun attach() {
        header.setPosition(screen.width - MARGIN - HEADER_WIDTH, MARGIN)
        Screens.getWidgets(screen).add(header)
        // Route clicks ahead of the screen, like AccountDropdown, so other widgets cannot steal them from the panel.
        ScreenMouseEvents.allowMouseClick(screen).register { _, event ->
            val x = event.x()
            val y = event.y()
            val index = if (open) widgets.indexOfFirst { it.isMouseOver(x, y) } else -1
            // A click on the panel's backing or a disabled button is swallowed, not treated as a click outside.
            if (open && index < 0 && !header.isMouseOver(x, y) && inPanel(x, y)) return@register false
            val decision = AccountDropdownState.routeClick(open, header.isMouseOver(x, y), index, event.button() == 0)
            when (decision.action) {
                AccountDropdownState.ClickAction.TOGGLE_SELECTED -> header.mouseClicked(event, false)
                AccountDropdownState.ClickAction.CLICK_ROW -> {
                    val widget = widgets[decision.rowIndex]
                    screen.focused = widget
                    widget.mouseClicked(event, false)
                }
                AccountDropdownState.ClickAction.CLOSE -> close()
                AccountDropdownState.ClickAction.CONSUME, AccountDropdownState.ClickAction.PASS_THROUGH -> Unit
            }
            decision.allowScreenClick
        }
        // Again after the rest of the screen: the title screen draws its logo over its widgets.
        ScreenEvents.afterForeground(screen).register { _, graphics, mouseX, mouseY, partialTick ->
            if (!open) return@register
            graphics.nextStratum()
            graphics.fill(panelX - PAD, panelY - PAD, panelX + panelWidth + PAD, panelBottom() + PAD, GuiTheme.DIALOG_SHADE)
            widgets.forEach { it.extractRenderState(graphics, mouseX, mouseY, partialTick) }
            if (status.isNotEmpty()) {
                val font = Minecraft.getInstance().font
                graphics.text(font, GuiTheme.fit(font, status, panelWidth), panelX, statusY(), statusColor)
            }
        }
        ScreenEvents.remove(screen).register { close() }
    }

    private fun open() {
        open = true
        header.message = Component.literal("$LABEL ▲")
        status = ""
        val font = Minecraft.getInstance().font
        // From where the header is now: other mods move title screen widgets after they are added.
        panelWidth = minOf(PANEL_WIDTH, screen.width - 2 * MARGIN)
        panelX = maxOf(MARGIN, header.right - panelWidth)
        panelY = header.bottom + GAP + PAD
        val box = EditBox(font, panelX, panelY, panelWidth, ROW, Component.literal("Session token")).apply {
            setMaxLength(4096)
            setHint(Component.literal("Paste a session token"))
            setTooltip(Tooltip.create(Component.literal(NOTE)))
        }
        val half = (panelWidth - GAP) / 2
        val buttonY = panelY + ROW + GAP
        val login = Button.builder(Component.literal("Login")) { login() }.bounds(panelX, buttonY, half, ROW).build()
        val fetch = Button.builder(Component.literal("Fetch token")) { fetch() }
            .bounds(panelX + half + GAP, buttonY, panelWidth - half - GAP, ROW).build()
        tokenBox = box
        loginButton = login
        replaceWidgets(listOf(box, login, fetch))
        screen.focused = box
    }

    /** Drops the panel and with it the pasted token. */
    private fun close() {
        open = false
        header.message = Component.literal("$LABEL ▼")
        status = ""
        tokenBox = null
        loginButton = null
        replaceWidgets(emptyList())
    }

    private fun fetch() {
        val token = MojangAccount.token()
        Minecraft.getInstance().keyboardHandler.setClipboard(token)
        setStatus(TokenLogin.preview(token), GuiTheme.TEXT_MUTED)
    }

    private fun login() {
        val box = tokenBox ?: return
        val button = loginButton ?: return
        val token = box.value.trim()
        if (token.isEmpty()) {
            setStatus("Paste a token first.", GuiTheme.TEXT_ERROR)
            return
        }
        button.active = false
        setStatus("Logging in…", GuiTheme.TEXT_MUTED)
        TokenLogin.login(token) { result ->
            button.active = true
            if (result is TokenLogin.Result.Ok) AccountSwitcherModule.INSTANCE.refreshSelected(screen)
            // The panel was closed or reopened while waiting: the account switch above still applies, the text does not.
            if (button === loginButton) {
                when (result) {
                    is TokenLogin.Result.Ok -> setStatus("Logged in as ${result.name}", LOGGED_IN)
                    TokenLogin.Result.Denied -> setStatus("Token rejected (401). Check it and try again.", GuiTheme.TEXT_ERROR)
                    is TokenLogin.Result.Error -> setStatus(result.message, GuiTheme.TEXT_ERROR)
                }
            }
        }
    }

    private fun setStatus(text: String, color: Int) {
        status = text
        statusColor = color
    }

    private fun replaceWidgets(next: List<AbstractWidget>) {
        val all = Screens.getWidgets(screen)
        if (widgets.any { it === screen.focused }) screen.focused = null
        all.removeAll(widgets.toSet())
        all.addAll(next)
        widgets = next
    }

    private fun statusY(): Int = panelY + 2 * (ROW + GAP)

    private fun panelBottom(): Int = if (status.isEmpty()) panelY + 2 * ROW + GAP else statusY() + 8

    private fun inPanel(x: Double, y: Double): Boolean =
        x >= panelX - PAD && x < panelX + panelWidth + PAD && y >= panelY - PAD && y < panelBottom() + PAD

    /** The Session button; shows the arrow of the panel. */
    inner class Header : Button(
        0, 0, HEADER_WIDTH, ROW, Component.literal("$LABEL ▼"), Button.OnPress { if (open) close() else open() },
        Button.CreateNarration { it.get() },
    ) {
        public override fun extractContents(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
            extractDefaultSprite(graphics)
            extractDefaultLabel(graphics.textRendererForWidget(this, GuiGraphicsExtractor.HoveredTextEffects.NONE))
        }
    }

    private companion object {
        const val LABEL = "Session"
        const val MARGIN = 4
        const val HEADER_WIDTH = 100
        const val PANEL_WIDTH = 260
        const val ROW = 20
        const val GAP = 4
        const val PAD = 4
        const val NOTE = "In-memory only: restarting restores the launcher's account. No refresh token is stored."

        /** A green that reads as success on the dialog shade, independent of the theme accent. */
        const val LOGGED_IN = 0xFF5ED17E.toInt()
    }
}
