package geiler.addons.client.module.impl

import geiler.addons.client.discord.DiscordApi
import geiler.addons.client.discord.DiscordTokenStore
import geiler.addons.client.gui.DiscordChatScreen
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleAction
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.SettingGroup
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.Screens
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.ComponentPath
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.navigation.FocusNavigationEvent
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.network.chat.Component

/**
 * Discord Chat: read and write the server's public channels from inside the game (button top right of the chat
 * screen, or `/ga discord`). Uses a bot token the player enters in the screen's settings; posts go through a webhook
 * so each message shows the player's Minecraft name and skin face.
 */
class DiscordChatModule private constructor(
    private val chatButton: BooleanSetting,
    private val pollSeconds: NumberSetting,
    open: ModuleAction,
) : Module(
    "Discord Chat",
    "Read and write the Discord server's channels in game, with screenshots. Needs a bot token (ask the server owner).",
    Category.MISCELLANEOUS,
    false,
    chatButton, pollSeconds, open,
) {
    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 200L, 384)
    private var opens = 0

    /** Updated by the screen for the status line. */
    @JvmField var screenState = "closed"

    init {
        group(SettingGroup("Discord", chatButton, pollSeconds, open))
    }

    override fun onEnable() {
        DiscordApi.logger = { diagnostics.event(it) }
        diagnostics.enable("chatButton=${chatButton.value()} poll=${pollSeconds.value()}s tokenSet=${DiscordTokenStore.token().isNotEmpty()} " +
            "guild=${DiscordTokenStore.guild()}")
    }

    override fun onDisable() {
        DiscordApi.logger = {}
        diagnostics.disable()
    }

    fun pollMs(): Long = (pollSeconds.value() * 1000f).toLong().coerceAtLeast(2000L)

    fun event(text: String) = diagnostics.event(text)

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        diagnostics.status {
            "tokenSet=${DiscordTokenStore.token().isNotEmpty()} screen=$screenState opens=$opens requests=${DiscordApi.requests} " +
                "failures=${DiscordApi.failures} queued=${DiscordApi.queued} rateLimited=${DiscordApi.rateLimited} " +
                "images=${DiscordChatScreen.images.loaded} imageFailures=${DiscordChatScreen.images.failures} suppressedEvents=$it"
        }
    }

    fun open() {
        if (!isEnabled()) return
        val mc = Minecraft.getInstance()
        mc.execute { mc.gui.setScreen(screen(mc.gui.screen())) }
    }

    /** The chat screen, counted in the diagnostics; the Click GUI's Discord button opens it with its close animation. */
    fun screen(parent: net.minecraft.client.gui.screens.Screen?): DiscordChatScreen {
        opens++
        return DiscordChatScreen(parent)
    }

    /** `/ga discord`. */
    fun command(): Int {
        if (!isEnabled()) {
            Minecraft.getInstance().gui.hud.getChat().addClientSystemMessage(Component.literal("§cEnable Discord Chat (Miscellaneous) first."))
            return 0
        }
        open()
        return 1
    }

    fun registerScreenEvents() {
        ScreenEvents.AFTER_INIT.register { _, screen, width, _ ->
            if (screen !is ChatScreen || !isEnabled() || !chatButton.value()) return@register
            Screens.getWidgets(screen).add(MouseOnlyButton(width - 52, 4, 48, 14, Component.literal("Discord")) { open() })
            diagnostics.event("BUTTON_ADDED focusable=false")
        }
    }

    /**
     * Click-only button. A focusable one took the chat's Up key (screen arrow navigation runs before chat history),
     * so Enter then opened Discord Chat instead of sending the recalled command.
     */
    private class MouseOnlyButton(x: Int, y: Int, w: Int, h: Int, text: Component, press: Button.OnPress) :
        Button.Plain(x, y, w, h, text, press, Button.CreateNarration { it.get() }) {
        override fun nextFocusPath(event: FocusNavigationEvent): ComponentPath? = null
    }

    companion object {
        @JvmField
        val INSTANCE: DiscordChatModule = DiscordChatModule(
            BooleanSetting("Chat Button", true),
            NumberSetting("Refresh Seconds", 2f, 30f, 3f, true),
            ModuleAction("Open", "Open Discord Chat (also /ga discord).", Runnable { INSTANCE.open() }),
        )
    }
}
