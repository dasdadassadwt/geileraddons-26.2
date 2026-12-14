package geiler.addons.client.module.impl

import geiler.addons.client.discord.DiscordApi
import geiler.addons.client.discord.DiscordTokenStore
import geiler.addons.client.gui.DiscordChatScreen
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleAction
import geiler.addons.client.module.TextSetting
import geiler.addons.client.utility.ChatNotice
import geiler.addons.client.utility.LocalPaths
import geiler.addons.client.voice.VoiceInput
import geiler.addons.client.voice.VoiceRules
import geiler.addons.client.voice.WhisperSetup
import geiler.addons.client.voice.WhisperSetupRules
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
    private val voiceLanguage: TextSetting,
    voiceDetect: ModuleAction,
    voiceInstall: ModuleAction,
    voiceProgram: ModuleAction,
    voiceModel: ModuleAction,
    voicePath: ModuleAction,
) : Module(
    "Discord Chat",
    "Read and write the Discord server's channels in game, with screenshots. Needs a bot token (ask the server owner).",
    Category.MISCELLANEOUS,
    false,
    chatButton, pollSeconds, open, voiceLanguage, voiceDetect, voiceInstall, voiceProgram, voiceModel, voicePath,
) {
    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 200L, 384)
    private var opens = 0
    private var installClickMs = 0L
    private var started = false

    /** Updated by the screen for the status line. */
    @JvmField var screenState = "closed"

    init {
        group(
            SettingGroup("Discord", chatButton, pollSeconds, open),
            SettingGroup("Voice Input", null, false, listOf(voiceLanguage, voiceDetect, voiceInstall, voiceProgram, voiceModel, voicePath), emptyList()),
        )
    }

    /** Always in force: Discord Chat has no switch; the top-bar Discord icon is its entry (see ClickGuiScreenCategoryBehavior). */
    override fun isEnabled(): Boolean = true

    override fun showsToggleControl(): Boolean = false

    override fun showsKeybindControl(): Boolean = false

    /** Starts once even when a saved config had the old switch off, so [onEnable] may never have run. */
    private fun ensureStarted() {
        if (started) return
        started = true
        DiscordApi.logger = { diagnostics.event(it) }
        diagnostics.enable("chatButton=${chatButton.value()} poll=${pollSeconds.value()}s tokenSet=${DiscordTokenStore.token().isNotEmpty()} " +
            "guild=${DiscordTokenStore.guild()}")
    }

    override fun onEnable() = ensureStarted()

    override fun onDisable() {
        started = false
        DiscordApi.logger = {}
        diagnostics.disable()
    }

    fun pollMs(): Long = (pollSeconds.value() * 1000f).toLong().coerceAtLeast(2000L)

    fun event(text: String) = diagnostics.event(text)

    /** The mic button: starts a recording, or ends the running one. [done] gets the text, or the reason there is none. */
    fun toggleVoice(done: (VoiceInput.Result) -> Unit) {
        if (VoiceInput.state != VoiceInput.State.IDLE) {
            VoiceInput.stop()
            return
        }
        val model = LocalPaths.get(VOICE_MODEL)
        if (model == null) {
            done(VoiceInput.Result(null, "No Whisper model linked. Press Detect or Install in Settings.", 0))
            return
        }
        val program = LocalPaths.get(VOICE_PROGRAM)
        event("VOICE_START customProgram=${program != null}")
        VoiceInput.start(program ?: "whisper-cli", model, VoiceRules.language(voiceLanguage.value())) {
            event("VOICE_END audioMs=${it.audioMs} chars=${it.text?.length ?: 0} error=${it.error}")
            done(it)
        }
    }

    /** Finds whisper.cpp on this PC and links what it finds. */
    fun detectWhisper() {
        if (WhisperSetup.busy) return say(WhisperSetup.status)
        WhisperSetup.detect(LocalPaths.get(VOICE_PROGRAM), LocalPaths.get(VOICE_MODEL)) { link("DETECT", it) }
    }

    /** Downloads and links whisper.cpp and the base model; the first click only says what will be downloaded. */
    fun installWhisper() {
        if (WhisperSetup.busy) return say(WhisperSetup.status)
        if (!WhisperSetup.installSupported()) return say("Install works on Windows x64 only. Install whisper.cpp yourself, then press Detect.")
        val now = System.currentTimeMillis()
        if (!WhisperSetupRules.confirmed(installClickMs, now)) {
            installClickMs = now
            return say("Click Install again within 10 s to download about 157 MB from github.com and huggingface.co.")
        }
        installClickMs = 0L
        event("WHISPER_INSTALL_START")
        say("Downloading Whisper...")
        WhisperSetup.install { link("INSTALL", it) }
    }

    private fun link(what: String, result: WhisperSetup.Result) {
        result.program?.let { LocalPaths.set(VOICE_PROGRAM, it.toString()) }
        result.model?.let { LocalPaths.set(VOICE_MODEL, it.toString()) }
        event("WHISPER_${what}_END program=${result.program != null} model=${result.model?.fileName} ms=${result.ms} error=${result.error}")
        say(
            when {
                result.error != null -> "Whisper ${what.lowercase(java.util.Locale.ROOT)} failed: ${result.error}"
                result.program != null && result.model != null -> "Whisper linked (${result.model.fileName}). The Mic button is ready."
                result.program != null -> "Found whisper-cli, but no model. Press Install."
                result.model != null -> "Found a model, but no whisper-cli. Press Install."
                else -> "Whisper was not found. Press Install."
            },
        )
    }

    private fun say(text: String) {
        WhisperSetup.status = text
        ChatNotice.send("Voice Input: $text")
    }

    fun tick() {
        ensureStarted()
        diagnostics.advance()
        diagnostics.status {
            "tokenSet=${DiscordTokenStore.token().isNotEmpty()} screen=$screenState opens=$opens requests=${DiscordApi.requests} " +
                "failures=${DiscordApi.failures} queued=${DiscordApi.queued} rateLimited=${DiscordApi.rateLimited} " +
                "images=${DiscordChatScreen.images.loaded} imageFailures=${DiscordChatScreen.images.failures} suppressedEvents=$it"
        }
    }

    fun open() {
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
        open()
        return 1
    }

    fun registerScreenEvents() {
        ScreenEvents.AFTER_INIT.register { _, screen, width, _ ->
            if (screen !is ChatScreen || !chatButton.value()) return@register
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
        private const val VOICE_PROGRAM = "voice.program"
        private const val VOICE_MODEL = "voice.model"

        @JvmField
        val INSTANCE: DiscordChatModule = DiscordChatModule(
            BooleanSetting("Chat Button", true),
            NumberSetting("Refresh Seconds", 2f, 30f, 3f, true),
            ModuleAction("Open", "Open Discord Chat (also /ga discord).", Runnable { INSTANCE.open() }),
            TextSetting("Voice Language", "Voice Language (auto, en, de, ...)", "auto", 4),
            ModuleAction("Detect Whisper", "Find whisper.cpp and a model on this PC and link them.") { INSTANCE.detectWhisper() },
            ModuleAction("Install Whisper", "Download whisper.cpp and the base model (about 157 MB, Windows x64) and link them. Click twice.") {
                INSTANCE.installWhisper()
            },
            ModuleAction("Choose Whisper Program", "The whisper-cli program of whisper.cpp; not needed when it is on your PATH.") {
                LocalPaths.choose(VOICE_PROGRAM, "Select whisper-cli") { ChatNotice.send("Voice Input: Whisper program set.") }
            },
            ModuleAction("Choose Whisper Model", "A whisper.cpp model file such as ggml-base.bin.") {
                LocalPaths.choose(VOICE_MODEL, "Select Whisper Model") { ChatNotice.send("Voice Input: Whisper model set.") }
            },
            ModuleAction("Use Whisper From PATH", "Forget the chosen Whisper program.") { LocalPaths.set(VOICE_PROGRAM, null) },
        )
    }
}
