package geiler.addons.client.gui

import geiler.addons.client.discord.DiscordApi
import geiler.addons.client.discord.DiscordAttachments
import geiler.addons.client.discord.DiscordChannel
import geiler.addons.client.discord.DiscordCore
import geiler.addons.client.discord.DiscordEmoji
import geiler.addons.client.discord.DiscordImage
import geiler.addons.client.discord.DiscordMessage
import geiler.addons.client.discord.DiscordPlaced
import geiler.addons.client.discord.DiscordSeg
import geiler.addons.client.discord.DiscordThread
import geiler.addons.client.discord.DiscordTokenStore
import geiler.addons.client.discord.DiscordUpload
import geiler.addons.client.module.impl.DiscordChatModule
import geiler.addons.client.module.impl.VisualModule
import geiler.addons.client.net.RemoteImageCache
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.util.FormattedCharSequence
import net.minecraft.util.Util
import org.lwjgl.glfw.GLFW
import java.net.URI
import geiler.addons.client.voice.VoiceInput
import geiler.addons.client.voice.WhisperSetup
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.max
import kotlin.math.min
import java.util.Locale

/**
 * Discord Chat: channel list on the left, messages (or a forum's posts) in the middle, input with attachments at the
 * bottom. Mentions show names and emoji show as images. Paste an image (Ctrl+V), drop files on the window, pick a
 * screenshot, or open a file dialog. Messages refresh while the screen is open.
 */
class DiscordChatScreen(private val parent: Screen?) : Screen(Component.literal("Discord Chat")) {
    private val module = DiscordChatModule.INSTANCE
    private lateinit var input: EditBox
    private lateinit var tokenBox: EditBox
    private lateinit var guildBox: EditBox
    private lateinit var emojiSearch: EditBox

    private data class Rect(val x: Int, val y: Int, val w: Int, val h: Int) {
        fun contains(px: Double, py: Double): Boolean = px >= x && px < x + w && py >= y && py < y + h
        val right get() = x + w
        val bottom get() = y + h

        /** This rect cut to a scissored [view], so content scrolled out of sight takes no clicks. */
        fun clippedTo(view: Rect): Rect {
            val top = max(y, view.y)
            return Rect(x, top, w, min(bottom, view.bottom) - top)
        }
    }

    private val targets = ArrayList<Pair<Rect, () -> Unit>>()
    private var settingsOpen = false
    private var pickerOpen = false
    private var emojiOpen = false
    private var emojiTab = 0
    private var emojiScroll = 0
    private var emojiHover: String? = null
    private var tooltip: Pair<Rect, String>? = null
    private var suggestions: List<DiscordEmoji.Suggestion> = emptyList()
    private var suggestQuery: String? = null
    private var suggestIndex = 0
    private var dismissedQuery: String? = null
    private var lastPoll = 0L
    private var loadingOlder = false
    private val noOlder = HashSet<String>()

    override fun isPauseScreen(): Boolean = false

    private fun panel(): Rect {
        val w = min(width - 20, 760)
        val h = min(height - 20, 440)
        return Rect((width - w) / 2, (height - h) / 2, w, h)
    }

    private fun sidebar(p: Rect) = Rect(p.x + 6, p.y + 24, SIDEBAR_W, p.h - 30)
    private fun main(p: Rect) = Rect(p.x + SIDEBAR_W + 12, p.y + 24, p.w - SIDEBAR_W - 18, p.h - 30)
    private fun messageArea(m: Rect) = Rect(m.x, m.y + 14, m.w, m.h - 14 - (if (input.visible) INPUT_H else 0) -
        (if (pending.isEmpty() || !input.visible) 0 else CHIP_H + 2) - 4)

    override fun init() {
        val m = main(panel())
        input = EditBox(font, m.x, m.bottom - INPUT_H, m.w - 70, INPUT_H, Component.literal("Message"))
        input.setMaxLength(DiscordCore.MAX_CONTENT)
        input.setValue(draft)
        input.setResponder { draft = it }
        addRenderableWidget(input)
        val p = panel()
        tokenBox = EditBox(font, p.x + 30, p.y + 70, min(360, p.w - 60), 16, Component.literal("Bot token"))
        tokenBox.setMaxLength(120)
        tokenBox.setHint(Component.literal(if (DiscordTokenStore.token().isEmpty()) "Paste bot token" else "Saved: " + DiscordTokenStore.maskOrEmpty()))
        tokenBox.addFormatter { text, _ -> FormattedCharSequence.forward("•".repeat(text.length), Style.EMPTY) }
        addRenderableWidget(tokenBox)
        guildBox = EditBox(font, p.x + 30, p.y + 108, 180, 16, Component.literal("Server ID"))
        guildBox.setMaxLength(24)
        guildBox.setValue(DiscordTokenStore.guild())
        addRenderableWidget(guildBox)
        emojiSearch = EditBox(font, 0, 0, 160, 14, Component.literal("Search emoji"))
        emojiSearch.setHint(Component.literal("Search emoji"))
        emojiSearch.setMaxLength(32)
        emojiSearch.setResponder { emojiScroll = 0 }
        emojiSearch.visible = false
        addRenderableWidget(emojiSearch)
        settingsOpen = settingsOpen || DiscordTokenStore.token().isEmpty()
        updateWidgets()
        if (!settingsOpen && channels.isEmpty() && !loadingChannels) loadChannels()
        module.screenState = "open"
    }

    private fun selectedChannel(): DiscordChannel? = channels.firstOrNull { it.id == selected }

    /** The forum list is showing (a forum is selected and no post is open). */
    private fun forumList(): Boolean = selectedChannel()?.forum == true && openThread == null

    /** Whose messages are shown: the open forum post, or the selected text channel. */
    private fun viewKey(): String? = openThread?.id ?: selectedChannel()?.takeIf { !it.forum }?.id

    private fun canSend(): Boolean {
        val channel = selectedChannel() ?: return false
        if (sending) return false
        return when {
            !channel.forum -> channel.writable
            openThread != null -> channel.replyable && openThread?.locked != true
            else -> composing && channel.writable
        }
    }

    private fun updateWidgets() {
        input.visible = !settingsOpen && (!forumList() || composing)
        tokenBox.visible = settingsOpen
        guildBox.visible = settingsOpen
        val channel = selectedChannel()
        input.setEditable(canSend())
        input.setHint(Component.literal(when {
            channel == null -> "Pick a channel"
            composing && composeTitle == null -> "Title of the new post (Enter)"
            composing -> "First message of \"$composeTitle\" (Enter posts, Esc cancels)"
            openThread?.locked == true -> "This post is locked"
            openThread != null && !channel.replyable -> "You cannot reply in this forum"
            openThread != null -> "Reply in ${openThread?.name}  (Ctrl+V pastes images)"
            !channel.writable -> "You cannot send messages in #${channel.name}"
            else -> "Message #${channel.name}  (Ctrl+V pastes images)"
        }))
        setFocused(if (settingsOpen) tokenBox else input)
    }

    // ---- data ----------------------------------------------------------------------------------

    private fun loadChannels() {
        loadingChannels = true
        error = null
        DiscordApi.channels { guild, err ->
            loadingChannels = false
            if (guild != null) {
                channels = guild.channels
                channelNames = guild.channelNames
                roleNames = guild.roleNames
                guildEmojis = guild.emojis
                module.event("CHANNELS count=${channels.size} writable=${channels.count { it.writable }} forums=${channels.count { it.forum }}")
                if (selectedChannel() == null) selected = channels.firstOrNull { it.name.contains("general") }?.id ?: channels.firstOrNull()?.id
                if (minecraft.gui.screen() === this) updateWidgets()
            }
            error = err
        }
    }

    override fun tick() {
        super.tick()
        if (settingsOpen) return
        val channel = selectedChannel() ?: return
        val now = System.currentTimeMillis()
        if (forumList()) {
            if (!loadingThreads && now - (threadsAt[channel.id] ?: 0L) > THREAD_REFRESH_MS) loadThreads(channel.id)
            return
        }
        val key = viewKey() ?: return
        if (fetching) return
        if (now - lastPoll < module.pollMs() && messages.containsKey(key)) return
        lastPoll = now
        fetching = true
        val known = messages[key]
        DiscordApi.messages(key, known?.lastOrNull()?.id, null) { list, err ->
            fetching = false
            error = err
            if (list == null) return@messages
            val merged = DiscordCore.mergeNewer(messages[key] ?: emptyList(), list)
            if (known == null || list.isNotEmpty()) messages[key] = merged
        }
    }

    private fun loadThreads(forumId: String) {
        loadingThreads = true
        threadsAt[forumId] = System.currentTimeMillis()
        DiscordApi.threads(forumId) { list, err ->
            loadingThreads = false
            error = err
            if (list != null) {
                threads[forumId] = list
                module.event("THREADS count=${list.size} archived=${list.count { it.archived }}")
            }
        }
    }

    private fun loadOlder(key: String) {
        val current = messages[key] ?: return
        val first = current.firstOrNull() ?: return
        if (loadingOlder || !DiscordCore.canLoadOlder(current.size, key !in noOlder)) return
        loadingOlder = true
        DiscordApi.messages(key, null, first.id) { list, err ->
            loadingOlder = false
            error = err
            if (list == null) return@messages
            val merged = DiscordCore.mergeOlder(messages[key] ?: emptyList(), list)
            messages[key] = merged
            if (list.isEmpty() || merged.firstOrNull()?.id == first.id || merged.size >= DiscordCore.MAX_HISTORY) {
                noOlder.add(key)
            }
        }
    }

    /** Looks up a mentioned user the message did not name; each id once per session. */
    private fun requestUser(id: String) {
        if (id in userNames || !askedUsers.add(id) || askedUsers.size > MAX_USER_LOOKUPS) return
        DiscordApi.userName(id) { name, _ -> userNames[id] = name ?: "unknown-user" }
    }

    private fun send() {
        val channel = selectedChannel() ?: return
        if (!canSend()) return
        val text = DiscordEmoji.replace(input.value.trim(), DiscordEmoji.index, guildEmojis)
        if (composing && composeTitle == null) {
            if (text.isEmpty()) return
            composeTitle = text.take(100)
            input.setValue("")
            updateWidgets()
            return
        }
        if (text.isEmpty() && pending.isEmpty()) return
        DiscordCore.uploadProblem(pending)?.let { error = it; return }
        sending = true
        updateWidgets()
        val user = minecraft.user
        val files = pending.toList()
        val threadId = openThread?.id
        val title = if (composing) composeTitle else null
        DiscordApi.post(channel.id, user.name, user.profileId.toString(), text, files, threadId, title) { ok, err ->
            sending = false
            if (ok == true) {
                input.setValue("")
                pending.clear()
                lastPoll = 0L
                if (title != null) {
                    composing = false
                    composeTitle = null
                    threadsAt[channel.id] = 0L
                }
                module.event("SENT files=${files.size} chars=${text.length} thread=${threadId != null} newPost=${title != null}")
            }
            error = err
            if (minecraft.gui.screen() === this) updateWidgets()
        }
    }

    /** Spoken text goes into the message box for the player to check; it is never sent by itself. */
    private fun heard(result: VoiceInput.Result) {
        if (result.error != null) error = result.error
        val text = result.text ?: return
        val joined = if (draft.isBlank()) text else draft.trimEnd() + " " + text
        draft = joined.take(DiscordCore.MAX_CONTENT)
        val open = minecraft.gui.screen() as? DiscordChatScreen ?: return
        open.input.setValue(draft)
    }

    private fun attach(upload: DiscordUpload?, err: String?) {
        if (err != null) error = err
        if (upload == null) return
        if (pending.size >= DiscordCore.MAX_FILES) { error = "at most ${DiscordCore.MAX_FILES} files"; return }
        pending.add(upload)
        error = null
        module.event("ATTACH type=${upload.contentType} bytes=${upload.bytes.size}")
        DiscordCore.uploadProblem(pending)?.let { error = it }
    }

    override fun onFilesDrop(paths: List<Path>) {
        if (!canSend()) return
        for (path in paths.take(DiscordCore.MAX_FILES)) DiscordAttachments.fromPath(path, ::attach)
    }

    // ---- rich text -----------------------------------------------------------------------------

    private val wrapCache = HashMap<String, List<List<DiscordPlaced>>>()

    private fun richLines(msg: DiscordMessage, w: Int): List<List<DiscordPlaced>> {
        if (wrapCache.size > 800) wrapCache.clear()
        return wrapCache.getOrPut(msg.id + "@" + w + "@" + userNames.size) {
            val segs = DiscordCore.segments(msg.content, msg.mentions + userNames, roleNames, channelNames)
            segs.forEach { s -> s.ref?.let(::requestUser) }
            DiscordCore.layout(segs, w, font::width, EMOJI_W)
        }
    }

    /** One line of rich text (channel names, titles, authors), cut at [maxW]. */
    private val lineCache = HashMap<String, List<DiscordPlaced>>()

    private fun richLine(text: String): List<DiscordPlaced> {
        if (lineCache.size > 800) lineCache.clear()
        return lineCache.getOrPut(text) {
            DiscordCore.layout(DiscordCore.segments(text, emptyMap(), emptyMap(), emptyMap()), Int.MAX_VALUE / 2, font::width, EMOJI_W)
                .firstOrNull() ?: emptyList()
        }
    }

    private fun drawPlaced(graphics: GuiGraphicsExtractor, line: List<DiscordPlaced>, x: Int, y: Int, color: Int, maxW: Int = Int.MAX_VALUE) {
        for (p in line) {
            if (p.x + p.width > maxW) {
                if (p.x < maxW && p.seg.kind == DiscordSeg.Kind.TEXT) graphics.text(font, GuiTheme.fit(font, p.text, maxW - p.x), x + p.x, y, color, false)
                break
            }
            when (p.seg.kind) {
                DiscordSeg.Kind.TEXT -> graphics.text(font, p.text, x + p.x, y, color, false)
                DiscordSeg.Kind.MENTION -> {
                    GuiTheme.roundedRect(graphics, x + p.x, y - 1, p.width, 10, 2, MENTION_BG)
                    graphics.text(font, p.text, x + p.x + 1, y, MENTION_FG, false)
                }
                DiscordSeg.Kind.EMOJI -> {
                    val url = p.seg.url ?: continue
                    val img = emojis.fromUrl(url, url)
                    if (img != null) graphics.blit(RenderPipelines.GUI_TEXTURED, img.id, x + p.x, y - 1, 0f, 0f, 9, 9, img.width, img.height, img.width, img.height)
                    else if (emojis.failed(url)) graphics.text(font, p.seg.text, x + p.x, y, color, false)
                }
            }
        }
    }

    // ---- drawing -------------------------------------------------------------------------------

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        VisualModule.INSTANCE.refreshTheme()
        targets.clear()
        tooltip = null
        graphics.fill(0, 0, width, height, GuiTheme.DIALOG_SHADE)
        val p = panel()
        GuiTheme.roundedRectBordered(graphics, p.x, p.y, p.w, p.h, GuiTheme.RADIUS, GuiTheme.PANEL_TOP, GuiTheme.PANEL_BOTTOM, GuiTheme.BORDER)
        graphics.text(font, "Discord Chat", p.x + 10, p.y + 8, GuiTheme.TEXT_PRIMARY, false)
        button(graphics, p.right - 20, p.y + 5, "✕", mouseX, mouseY) { onClose() }
        val toggle = if (settingsOpen) "Back" else "Settings"
        button(graphics, p.right - 23 - buttonWidth(toggle, SETTINGS_ICON), p.y + 5, toggle, mouseX, mouseY, icon = SETTINGS_ICON) {
            settingsOpen = !settingsOpen
            if (!settingsOpen && channels.isEmpty()) loadChannels()
            updateWidgets()
        }
        if (settingsOpen) drawSettings(graphics, p, mouseX, mouseY) else {
            drawSidebar(graphics, sidebar(p), mouseX, mouseY)
            drawMain(graphics, main(p), mouseX, mouseY)
            if (emojiOpen) drawEmojiPicker(graphics, main(p), mouseX, mouseY)
            if (pickerOpen) drawPicker(graphics, p, mouseX, mouseY)
        }
        super.extractRenderState(graphics, mouseX, mouseY, partialTick)
        if (!pickerOpen && !emojiOpen) tooltip?.let { (anchor, label) -> drawTooltip(graphics, anchor, label) }
    }

    private fun buttonWidth(label: String, icon: String?): Int = font.width(label) + 8 + (if (icon == null) 0 else ICON + 2)

    /** A text button, with an emoji [icon] in front when given (its space stays empty until the image has loaded). */
    private fun button(graphics: GuiGraphicsExtractor, x: Int, y: Int, label: String, mouseX: Int, mouseY: Int, enabled: Boolean = true, icon: String? = null, run: () -> Unit): Rect {
        val r = Rect(x, y, buttonWidth(label, icon), 14)
        frame(graphics, r, mouseX, mouseY, enabled, run)
        if (icon != null) drawIcon(graphics, icon, r.x + 4, r.y + 2)
        graphics.text(font, label, r.right - 4 - font.width(label), r.y + 3, if (enabled) GuiTheme.TEXT_PRIMARY else GuiTheme.TEXT_MUTED, false)
        return r
    }

    /** An emoji-only button; [label] shows on hover, and [short] stands in while the image is not there. */
    private fun iconButton(graphics: GuiGraphicsExtractor, x: Int, y: Int, icon: String, label: String, short: String, mouseX: Int, mouseY: Int, enabled: Boolean, run: () -> Unit) {
        val r = Rect(x, y, ICON_BUTTON_W, 14)
        frame(graphics, r, mouseX, mouseY, enabled, run)
        if (!drawIcon(graphics, icon, r.x + (r.w - ICON) / 2, r.y + 2)) {
            val text = GuiTheme.fit(font, short, r.w - 2)
            graphics.text(font, text, r.x + (r.w - font.width(text)) / 2, r.y + 3, if (enabled) GuiTheme.TEXT_PRIMARY else GuiTheme.TEXT_MUTED, false)
        } else if (!enabled) graphics.fill(r.x, r.y, r.right, r.bottom, ICON_DIM)
        if (r.contains(mouseX.toDouble(), mouseY.toDouble())) tooltip = r to label
    }

    private fun frame(graphics: GuiGraphicsExtractor, r: Rect, mouseX: Int, mouseY: Int, enabled: Boolean, run: () -> Unit) {
        val hover = enabled && r.contains(mouseX.toDouble(), mouseY.toDouble())
        GuiTheme.roundedRect(graphics, r.x, r.y, r.w, r.h, 3, if (hover) GuiTheme.BUTTON_HOVER else GuiTheme.BUTTON_BG)
        if (enabled) targets.add(0, r to run)
    }

    private fun drawIcon(graphics: GuiGraphicsExtractor, icon: String, x: Int, y: Int): Boolean {
        val url = DiscordCore.twemojiUrl(icon)
        val img = emojis.fromUrl(url, url) ?: return false
        graphics.blit(RenderPipelines.GUI_TEXTURED, img.id, x, y, 0f, 0f, ICON, ICON, img.width, img.height, img.width, img.height)
        return true
    }

    private fun drawTooltip(graphics: GuiGraphicsExtractor, anchor: Rect, label: String) {
        val w = font.width(label) + 8
        val x = (anchor.x + (anchor.w - w) / 2).coerceIn(0, max(0, width - w))
        GuiTheme.roundedRectBordered(graphics, x, anchor.y - 15, w, 13, 3, GuiTheme.PANEL_TOP, GuiTheme.PANEL_BOTTOM, GuiTheme.BORDER)
        graphics.text(font, label, x + 4, anchor.y - 12, GuiTheme.TEXT_PRIMARY, false)
    }

    private fun drawSettings(graphics: GuiGraphicsExtractor, p: Rect, mouseX: Int, mouseY: Int) {
        val x = p.x + 30
        graphics.text(font, "Bot token (from the server owner; keep it private)", x, p.y + 58, GuiTheme.TEXT_SECONDARY, false)
        graphics.text(font, "Server ID", x, p.y + 96, GuiTheme.TEXT_SECONDARY, false)
        button(graphics, x, p.y + 132, "Save", mouseX, mouseY) {
            val typed = tokenBox.value.trim()
            DiscordTokenStore.save(typed.ifEmpty { DiscordTokenStore.token() }, guildBox.value)
            tokenBox.setValue("")
            tokenBox.setHint(Component.literal("Saved: " + DiscordTokenStore.maskOrEmpty()))
            resetData()
            status = "saved"
            module.event("TOKEN_SAVED set=${DiscordTokenStore.token().isNotEmpty()} guild=${DiscordTokenStore.guild()}")
        }
        button(graphics, x + 40, p.y + 132, "Test", mouseX, mouseY) {
            status = "testing..."
            DiscordApi.test { name, err -> status = if (name != null) "connected as $name" else "failed: $err" }
        }
        button(graphics, x + 80, p.y + 132, "Clear", mouseX, mouseY) {
            DiscordTokenStore.save("", guildBox.value)
            tokenBox.setHint(Component.literal("Paste bot token"))
            resetData()
            status = "token removed"
        }
        graphics.text(font, status, x + 130, p.y + 135, GuiTheme.TEXT_MUTED, false)
        graphics.text(font, "Voice Input (whisper.cpp)", x, p.y + 152, GuiTheme.TEXT_SECONDARY, false)
        val free = !WhisperSetup.busy
        val detect = button(graphics, x, p.y + 163, "Detect Whisper", mouseX, mouseY, free, DETECT_ICON) { module.detectWhisper() }
        button(graphics, detect.right + 4, p.y + 163, "Install Whisper", mouseX, mouseY, free, INSTALL_ICON) { module.installWhisper() }
        graphics.text(font, GuiTheme.fit(font, WhisperSetup.status, p.right - x - 10), x, p.y + 181, GuiTheme.TEXT_MUTED, false)
        val help = listOf(
            "Anyone with this token controls the bot. Only trusted players get it.",
            "Messages you send show your Minecraft name and skin face.",
            "The token is stored in config/geileraddons/discord-token.json, not in config profiles.",
            "Emoji images: Twemoji (CC-BY 4.0).",
        )
        for ((i, line) in help.withIndex()) graphics.text(font, line, x, p.y + 193 + i * 10, GuiTheme.TEXT_MUTED, false)
    }

    private fun resetData() {
        channels = emptyList()
        messages.clear()
        threads.clear()
        threadsAt.clear()
        openThread = null
        composing = false
        composeTitle = null
        noOlder.clear()
        closeOverlays()
    }

    /** Overlays belong to the channel they were opened in; a channel or post switch closes them. */
    private fun closeOverlays() {
        if (emojiOpen) closeEmojiPicker()
        pickerOpen = false
        suggestions = emptyList()
    }

    private fun drawSidebar(graphics: GuiGraphicsExtractor, s: Rect, mouseX: Int, mouseY: Int) {
        graphics.fill(s.x, s.y, s.right, s.bottom, GuiTheme.CARD_BG)
        if (channels.isEmpty()) {
            graphics.text(font, if (loadingChannels) "Loading..." else "No channels", s.x + 4, s.y + 4, GuiTheme.TEXT_MUTED, false)
            if (!loadingChannels) button(graphics, s.x + 4, s.y + 16, "Retry", mouseX, mouseY) { loadChannels() }
            return
        }
        graphics.enableScissor(s.x, s.y, s.right, s.bottom)
        var y = s.y + 3 - sideScroll
        var lastCategory: String? = "\u0000"
        for (c in channels) {
            if (c.category != lastCategory) {
                lastCategory = c.category
                if (c.category != null) {
                    y += 3
                    drawPlaced(graphics, richLine(c.category.uppercase(Locale.ROOT)), s.x + 3, y, GuiTheme.TEXT_MUTED, s.w - 6)
                    y += 11
                }
            }
            val r = Rect(s.x + 2, y, s.w - 4, 12)
            val hover = r.contains(mouseX.toDouble(), mouseY.toDouble()) && mouseY >= s.y && mouseY < s.bottom
            if (c.id == selected) GuiTheme.roundedRect(graphics, r.x, r.y, r.w, r.h, 2, GuiTheme.CATEGORY_SELECTED)
            else if (hover) GuiTheme.roundedRect(graphics, r.x, r.y, r.w, r.h, 2, GuiTheme.CARD_BG_HOVER)
            val color = if (c.id == selected) GuiTheme.TEXT_PRIMARY else if (c.writable || c.replyable) GuiTheme.TEXT_SECONDARY else GuiTheme.TEXT_MUTED
            val prefix = if (c.forum) "» " else "# "
            graphics.text(font, prefix, r.x + 3, r.y + 2, color, false)
            drawPlaced(graphics, richLine(c.name), r.x + 3 + font.width(prefix), r.y + 2, color, r.w - 6 - font.width(prefix))
            if (r.y + r.h > s.y && r.y < s.bottom) targets.add(r.clippedTo(s) to { selectChannel(c.id) })
            y += 13
        }
        sideHeight = y + sideScroll - s.y
        graphics.disableScissor()
    }

    private fun selectChannel(id: String) {
        if (selected == id && openThread == null) return
        selected = id
        closeOverlays()
        openThread = null
        composing = false
        composeTitle = null
        scroll = 0
        lastPoll = 0L
        module.event("CHANNEL_OPEN cached=${messages.containsKey(id)} forum=${selectedChannel()?.forum}")
        updateWidgets()
    }

    private fun openPost(thread: DiscordThread) {
        openThread = thread
        closeOverlays()
        composing = false
        scroll = 0
        lastPoll = 0L
        module.event("POST_OPEN cached=${messages.containsKey(thread.id)} archived=${thread.archived} locked=${thread.locked}")
        updateWidgets()
    }

    private fun drawHeader(graphics: GuiGraphicsExtractor, m: Rect, channel: DiscordChannel?, mouseX: Int, mouseY: Int): Int {
        var x = m.x
        val thread = openThread
        if (channel != null && channel.forum && (thread != null || composing)) {
            x = button(graphics, m.x, m.y - 1, "‹ Back", mouseX, mouseY) {
                closeOverlays()
                openThread = null
                composing = false
                composeTitle = null
                updateWidgets()
            }.right + 6
        }
        if (channel != null) {
            val prefix = if (channel.forum) "» " else "# "
            graphics.text(font, prefix, x, m.y + 2, GuiTheme.TEXT_PRIMARY, false)
            x += font.width(prefix)
            val name = richLine(channel.name)
            drawPlaced(graphics, name, x, m.y + 2, GuiTheme.TEXT_PRIMARY)
            x += name.lastOrNull()?.let { it.x + it.width } ?: 0
            val suffix = when {
                thread != null -> " › "
                composing -> " › new post" + (composeTitle?.let { ": $it" } ?: "")
                !channel.writable && !channel.forum -> "  (read-only)"
                else -> ""
            }
            graphics.text(font, suffix, x, m.y + 2, GuiTheme.TEXT_MUTED, false)
            x += font.width(suffix)
            if (thread != null) {
                val title = richLine(thread.name)
                drawPlaced(graphics, title, x, m.y + 2, GuiTheme.TEXT_PRIMARY, m.right - x - 150)
                x += min(title.lastOrNull()?.let { it.x + it.width } ?: 0, m.right - x - 150)
            }
            if (forumList() && !composing) {
                val newX = m.right - buttonWidth("New Post", POST_ICON)
                button(graphics, newX - 3 - buttonWidth("Refresh", REFRESH_ICON), m.y - 1, "Refresh", mouseX, mouseY, icon = REFRESH_ICON) { threadsAt[channel.id] = 0L }
                button(graphics, newX, m.y - 1, "New Post", mouseX, mouseY, channel.writable, POST_ICON) {
                    composing = true
                    composeTitle = null
                    updateWidgets()
                }
            }
        }
        return x
    }

    private fun drawMain(graphics: GuiGraphicsExtractor, m: Rect, mouseX: Int, mouseY: Int) {
        val channel = selectedChannel()
        val headerEnd = drawHeader(graphics, m, channel, mouseX, mouseY)
        val problem = error
        val statusRight = if (forumList() && !composing) m.right - 6 - buttonWidth("New Post", POST_ICON) - buttonWidth("Refresh", REFRESH_ICON) - 3 else m.right
        if (problem != null) {
            val text = GuiTheme.fit(font, "⚠ $problem", max(40, statusRight - headerEnd - 10))
            graphics.text(font, text, statusRight - font.width(text), m.y + 2, GuiTheme.TEXT_ERROR, false)
        } else if (sending) graphics.text(font, "Sending...", statusRight - 50, m.y + 2, GuiTheme.TEXT_MUTED, false)
        else if (readingClipboard) graphics.text(font, "Reading clipboard...", statusRight - 100, m.y + 2, GuiTheme.TEXT_MUTED, false)
        val area = messageArea(m)
        graphics.fill(area.x, area.y, area.right, area.bottom, GuiTheme.CARD_BG)
        if (forumList() && !composing) drawPosts(graphics, area, channel!!, mouseX, mouseY)
        else if (composing) graphics.text(font, if (composeTitle == null) "Type the title of your post below." else "Now write the first message, attach files if you like.",
            area.x + 6, area.y + 6, GuiTheme.TEXT_MUTED, false)
        else drawMessages(graphics, area, viewKey(), mouseX, mouseY)
        if (!input.visible) return
        if (pending.isNotEmpty()) {
            var x = m.x
            val y = area.bottom + 2
            for (upload in pending.toList()) {
                val label = GuiTheme.fit(font, upload.name, 110) + " (" + size(upload.bytes.size) + ") ✕"
                val r = button(graphics, x, y, label, mouseX, mouseY) { pending.remove(upload); error = null }
                x = r.right + 3
                if (x > m.right - 60) break
            }
        }
        input.setX(m.x)
        input.setY(m.bottom - INPUT_H)
        input.setWidth(m.w - 5 * (ICON_BUTTON_W + 3) - 3)
        val voice = VoiceInput.state
        val writable = canSend() && !(composing && composeTitle == null)
        val rowY = m.bottom - INPUT_H + 2
        fun slot(i: Int) = m.right - (5 - i) * (ICON_BUTTON_W + 3) + 3
        val (voiceIcon, voiceLabel, voiceShort) = when (voice) {
            VoiceInput.State.IDLE -> Triple("🎤", "Mic", "Mic")
            VoiceInput.State.RECORDING -> Triple("⏹", "Stop recording", "Stop")
            VoiceInput.State.TRANSCRIBING -> Triple("⏳", "Transcribing...", "...")
        }
        iconButton(
            graphics, slot(0), rowY, voiceIcon, voiceLabel, voiceShort, mouseX, mouseY,
            voice == VoiceInput.State.RECORDING || (voice == VoiceInput.State.IDLE && canSend()),
        ) { module.toggleVoice(::heard) }
        iconButton(graphics, slot(1), rowY, "😀", "Emoji", "Emo", mouseX, mouseY, canSend()) { openEmojiPicker() }
        iconButton(graphics, slot(2), rowY, "📎", "Attach file", "File", mouseX, mouseY, writable) { DiscordAttachments.pickFile(::attach) }
        iconButton(graphics, slot(3), rowY, "🖼", "Screenshots", "Pic", mouseX, mouseY, writable) { pickerOpen = true }
        val titleStep = composing && composeTitle == null
        iconButton(graphics, slot(4), rowY, if (titleStep) "➡" else "📨", if (titleStep) "Next" else "Send", if (titleStep) "Next" else "Send", mouseX, mouseY, canSend()) { send() }
        drawSuggestions(graphics, m, mouseX, mouseY)
    }

    // ---- emoji ---------------------------------------------------------------------------------

    private fun drawEmojiImage(graphics: GuiGraphicsExtractor, url: String, fallback: String, x: Int, y: Int, size: Int) {
        val img = emojis.fromUrl(url, url)
        if (img != null) graphics.blit(RenderPipelines.GUI_TEXTURED, img.id, x, y, 0f, 0f, size, size, img.width, img.height, img.width, img.height)
        else if (emojis.failed(url)) graphics.text(font, fallback, x, y + (size - 8) / 2, GuiTheme.TEXT_SECONDARY, false)
    }

    /** Autocomplete for `:name` while typing: up to 8 rows above the input; Tab, Enter or a click picks one. */
    private fun drawSuggestions(graphics: GuiGraphicsExtractor, m: Rect, mouseX: Int, mouseY: Int) {
        val q = if (input.visible && input.isFocused && !emojiOpen && !pickerOpen) DiscordEmoji.query(input.value, input.cursorPosition) else null
        if (q != suggestQuery) {
            suggestQuery = q
            suggestIndex = 0
            suggestions = if (q == null || q == dismissedQuery) emptyList() else DiscordEmoji.search(q, DiscordEmoji.index, guildEmojis, 8)
        }
        if (suggestions.isEmpty()) return
        val w = 200
        val h = suggestions.size * 12 + 4
        val box = Rect(m.x, m.bottom - INPUT_H - (if (pending.isEmpty()) 0 else CHIP_H + 2) - h - 2, w, h)
        GuiTheme.roundedRectBordered(graphics, box.x, box.y, box.w, box.h, 3, GuiTheme.PANEL_TOP, GuiTheme.PANEL_BOTTOM, GuiTheme.BORDER)
        for ((i, sug) in suggestions.withIndex()) {
            val r = Rect(box.x + 2, box.y + 2 + i * 12, w - 4, 12)
            if (i == suggestIndex || r.contains(mouseX.toDouble(), mouseY.toDouble())) GuiTheme.roundedRect(graphics, r.x, r.y, r.w, r.h, 2, GuiTheme.CARD_BG_HOVER)
            drawEmojiImage(graphics, sug.url, sug.emoji, r.x + 2, r.y + 1, 10)
            graphics.text(font, GuiTheme.fit(font, ":${sug.name}:", r.w - 18), r.x + 16, r.y + 2, GuiTheme.TEXT_PRIMARY, false)
            targets.add(0, r to { acceptSuggestion(sug) })
        }
    }

    private fun acceptSuggestion(sug: DiscordEmoji.Suggestion) {
        val (text, cursor) = DiscordEmoji.accept(input.value, input.cursorPosition, sug.name)
        input.setValue(text)
        input.setCursorPosition(cursor)
        input.setHighlightPos(cursor)
        setFocused(input)
        module.event("EMOJI_AUTOCOMPLETE custom=${sug.custom}")
    }

    private fun openEmojiPicker() {
        emojiOpen = true
        emojiSearch.visible = true
        emojiSearch.setValue("")
        emojiScroll = 0
        setFocused(emojiSearch)
    }

    private fun closeEmojiPicker() {
        emojiOpen = false
        emojiSearch.visible = false
        setFocused(input)
    }

    private fun pickEmoji(name: String, custom: Boolean) {
        closeEmojiPicker()
        if (!input.visible) return
        input.insertText(":$name: ")
        module.event("EMOJI_PICK custom=$custom")
    }

    /** Tabs: server emoji (when the server has any), then Discord's categories. */
    private fun emojiTabs(): List<String> = (if (guildEmojis.isEmpty()) emptyList() else listOf("server")) + DiscordEmoji.index.categories

    private fun emojiCells(): List<DiscordEmoji.Suggestion> {
        val q = emojiSearch.value.trim().trim(':')
        if (q.isNotEmpty()) return DiscordEmoji.search(q, DiscordEmoji.index, guildEmojis, 300)
        val tab = emojiTabs().getOrNull(emojiTab) ?: return emptyList()
        if (tab == "server") return guildEmojis.map { (name, token) ->
            DiscordEmoji.Suggestion(name, token, DiscordEmoji.customUrl(token), true)
        }
        return DiscordEmoji.index.entries.filter { it.category == tab && !it.tone }
            .map { DiscordEmoji.Suggestion(it.names.first(), it.emoji, DiscordCore.twemojiUrl(it.emoji), false) }
    }

    private fun drawEmojiPicker(graphics: GuiGraphicsExtractor, m: Rect, mouseX: Int, mouseY: Int) {
        val w = min(m.w, 300)
        val box = Rect(m.right - w, m.y + 14, w, m.h - 14 - INPUT_H - 4)
        // The picker owns the clicks over the message list.
        targets.removeIf { it.first.y < box.bottom && it.first.right > box.x && it.first.bottom > box.y }
        GuiTheme.roundedRectBordered(graphics, box.x, box.y, box.w, box.h, GuiTheme.RADIUS_SMALL, GuiTheme.PANEL_TOP, GuiTheme.PANEL_BOTTOM, GuiTheme.BORDER)
        emojiSearch.setX(box.x + 6)
        emojiSearch.setY(box.y + 5)
        emojiSearch.setWidth(box.w - 34)
        button(graphics, box.right - 22, box.y + 5, "✕", mouseX, mouseY) { closeEmojiPicker() }
        var tx = box.x + 6
        var ty = box.y + 23
        for ((i, tab) in emojiTabs().withIndex()) {
            val label = tab.replaceFirstChar { it.uppercase(Locale.ROOT) }
            val tw = font.width(label) + 6
            if (tx + tw > box.right - 6) { tx = box.x + 6; ty += 12 }
            val r = Rect(tx, ty, tw, 11)
            val active = i == emojiTab && emojiSearch.value.isBlank()
            GuiTheme.roundedRect(graphics, r.x, r.y, r.w, r.h, 2, if (active) GuiTheme.CATEGORY_SELECTED else if (r.contains(mouseX.toDouble(), mouseY.toDouble())) GuiTheme.CARD_BG_HOVER else GuiTheme.CARD_BG)
            graphics.text(font, label, r.x + 3, r.y + 2, if (active) GuiTheme.TEXT_PRIMARY else GuiTheme.TEXT_SECONDARY, false)
            targets.add(0, r to { emojiTab = i; emojiScroll = 0; emojiSearch.setValue("") })
            tx += tw + 3
        }
        val grid = Rect(box.x + 6, ty + 15, box.w - 12, box.bottom - ty - 15 - 14)
        val cells = emojiCells()
        val cols = max(1, grid.w / EMOJI_CELL)
        val rows = (cells.size + cols - 1) / cols
        emojiScroll = emojiScroll.coerceIn(0, max(0, rows * EMOJI_CELL - grid.h))
        emojiHover = null
        graphics.enableScissor(grid.x, grid.y, grid.right, grid.bottom)
        for ((i, cell) in cells.withIndex()) {
            val r = Rect(grid.x + (i % cols) * EMOJI_CELL, grid.y + (i / cols) * EMOJI_CELL - emojiScroll, EMOJI_CELL, EMOJI_CELL)
            if (r.bottom < grid.y || r.y > grid.bottom) continue
            val hover = r.contains(mouseX.toDouble(), mouseY.toDouble()) && mouseY >= grid.y && mouseY < grid.bottom
            if (hover) {
                GuiTheme.roundedRect(graphics, r.x, r.y, r.w, r.h, 3, GuiTheme.CARD_BG_HOVER)
                emojiHover = ":${cell.name}:"
            }
            drawEmojiImage(graphics, cell.url, cell.emoji, r.x + 2, r.y + 2, EMOJI_CELL - 4)
            if (r.bottom > grid.y && r.y < grid.bottom) targets.add(0, r.clippedTo(grid) to { pickEmoji(cell.name, cell.custom) })
        }
        graphics.disableScissor()
        if (cells.isEmpty()) graphics.text(font, "No emoji found.", grid.x + 2, grid.y + 4, GuiTheme.TEXT_MUTED, false)
        graphics.text(font, emojiHover ?: "${cells.size} emoji", grid.x, box.bottom - 11, GuiTheme.TEXT_MUTED, false)
    }

    private fun drawPosts(graphics: GuiGraphicsExtractor, area: Rect, forum: DiscordChannel, mouseX: Int, mouseY: Int) {
        val list = threads[forum.id]
        if (list == null || list.isEmpty()) {
            graphics.text(font, if (list == null) "Loading posts..." else "No posts yet.", area.x + 6, area.y + 6, GuiTheme.TEXT_MUTED, false)
            return
        }
        postScroll = postScroll.coerceIn(0, max(0, list.size * POST_H - area.h + 4))
        graphics.enableScissor(area.x, area.y, area.right, area.bottom)
        for ((i, t) in list.withIndex()) {
            val r = Rect(area.x + 3, area.y + 3 + i * POST_H - postScroll, area.w - 6, POST_H - 2)
            if (r.bottom < area.y || r.y > area.bottom) continue
            val hover = r.contains(mouseX.toDouble(), mouseY.toDouble()) && mouseY >= area.y && mouseY < area.bottom
            GuiTheme.roundedRect(graphics, r.x, r.y, r.w, r.h, 3, if (hover) GuiTheme.CARD_BG_HOVER else GuiTheme.BUTTON_BG)
            drawPlaced(graphics, richLine(t.name), r.x + 6, r.y + 4, GuiTheme.TEXT_PRIMARY, r.w - 12)
            val info = "${t.messages} message${if (t.messages == 1) "" else "s"}" + (if (t.archived) " · archived" else "") + (if (t.locked) " · locked" else "")
            graphics.text(font, info, r.x + 6, r.y + 15, GuiTheme.TEXT_MUTED, false)
            if (r.y >= area.y - r.h && r.y < area.bottom) targets.add(r.clippedTo(area) to { openPost(t) })
        }
        graphics.disableScissor()
    }

    private fun size(bytes: Int): String = if (bytes >= 1024 * 1024) "%.1f MB".format(Locale.ROOT, bytes / 1048576.0) else "${max(1, bytes / 1024)} KB"

    private fun imageBox(img: DiscordImage, maxW: Int): Pair<Int, Int> {
        val w0 = if (img.width > 0) img.width else 160
        val h0 = if (img.height > 0) img.height else 90
        val scale = min(1.0, min(maxW.toDouble() / w0, IMAGE_MAX_H.toDouble() / h0))
        return max(1, (w0 * scale).toInt()) to max(1, (h0 * scale).toInt())
    }

    private fun height(msg: DiscordMessage, textW: Int): Int =
        (if (msg.replyTo != null) 10 else 0) + 11 + richLines(msg, textW).size * 10 + msg.images.sumOf { imageBox(it, min(textW, IMAGE_MAX_W)).second + 3 } + 5

    private fun drawMessages(graphics: GuiGraphicsExtractor, area: Rect, key: String?, mouseX: Int, mouseY: Int) {
        val list = key?.let { messages[it] }
        if (list == null) {
            graphics.text(font, if (key == null) "" else "Loading messages...", area.x + 6, area.y + 6, GuiTheme.TEXT_MUTED, false)
            return
        }
        val textX = area.x + 26
        val textW = area.right - textX - 6
        val total = list.sumOf { height(it, textW) }
        scroll = scroll.coerceIn(0, max(0, total - area.h + 4))
        if (scroll >= total - area.h - 20 && total > area.h) loadOlder(key)
        graphics.enableScissor(area.x, area.y, area.right, area.bottom)
        var bottom = area.bottom - 2 + scroll
        for (msg in list.asReversed()) {
            val h = height(msg, textW)
            val top = bottom - h
            bottom = top
            if (top > area.bottom) continue
            if (top + h < area.y) break
            var y = top + 3
            msg.replyTo?.let {
                graphics.text(font, "↪ replying to ", textX, y, GuiTheme.TEXT_MUTED, false)
                drawPlaced(graphics, richLine(it), textX + font.width("↪ replying to "), y, GuiTheme.TEXT_MUTED, textW - 70)
                y += 10
            }
            avatars.fromUrl(msg.avatarUrl, msg.avatarUrl)?.let {
                graphics.blit(RenderPipelines.GUI_TEXTURED, it.id, area.x + 5, y, 0f, 0f, 16, 16, it.width, it.height, it.width, it.height)
            } ?: graphics.fill(area.x + 5, y, area.x + 21, y + 16, GuiTheme.BUTTON_BG)
            val nameColor = if (msg.webhook) MINECRAFT_NAME else GuiTheme.TEXT_PRIMARY
            val name = richLine(msg.author)
            drawPlaced(graphics, name, textX, y, nameColor, textW - 40)
            val nameW = min(name.lastOrNull()?.let { it.x + it.width } ?: 0, textW - 40)
            graphics.text(font, TIME.format(Instant.ofEpochMilli(msg.timeMs)), textX + nameW + 6, y, GuiTheme.TEXT_MUTED, false)
            y += 11
            for (line in richLines(msg, textW)) {
                drawPlaced(graphics, line, textX, y, GuiTheme.TEXT_SECONDARY)
                y += 10
            }
            for (img in msg.images) {
                val (w, ih) = imageBox(img, min(textW, IMAGE_MAX_W))
                val loaded = images.fromUrl(img.url, DiscordCore.scaledUrl(img, IMAGE_MAX_W))
                if (loaded != null) graphics.blit(RenderPipelines.GUI_TEXTURED, loaded.id, textX, y, 0f, 0f, w, ih, loaded.width, loaded.height, loaded.width, loaded.height)
                else {
                    graphics.fill(textX, y, textX + w, y + ih, GuiTheme.BUTTON_BG)
                    if (images.failed(img.url)) graphics.text(font, "image (click to open)", textX + 4, y + 4, GuiTheme.TEXT_MUTED, false)
                }
                val r = Rect(textX, y, w, ih)
                if (r.y < area.bottom && r.bottom > area.y) targets.add(r.clippedTo(area) to { open(img.url) })
                y += ih + 3
            }
        }
        graphics.disableScissor()
    }

    private fun open(url: String) {
        try { Util.getPlatform().openUri(URI.create(url)) } catch (_: Exception) { }
    }

    private fun drawPicker(graphics: GuiGraphicsExtractor, p: Rect, mouseX: Int, mouseY: Int) {
        val box = Rect(p.x + 40, p.y + 30, p.w - 80, p.h - 60)
        graphics.fill(p.x, p.y, p.right, p.bottom, 0x80000000.toInt())
        GuiTheme.roundedRectBordered(graphics, box.x, box.y, box.w, box.h, GuiTheme.RADIUS_SMALL, GuiTheme.PANEL_TOP, GuiTheme.PANEL_BOTTOM, GuiTheme.BORDER)
        // The overlay owns the clicks: drop the targets drawn below it.
        targets.clear()
        graphics.text(font, "Pick a screenshot", box.x + 8, box.y + 7, GuiTheme.TEXT_PRIMARY, false)
        button(graphics, box.right - 20, box.y + 4, "✕", mouseX, mouseY) { pickerOpen = false }
        val shots = shotList ?: DiscordAttachments.screenshots(12).also { shotList = it }
        if (shots.isEmpty()) graphics.text(font, "No screenshots yet (F2 takes one).", box.x + 8, box.y + 24, GuiTheme.TEXT_MUTED, false)
        val cols = 4
        val cellW = (box.w - 16 - (cols - 1) * 6) / cols
        val cellH = cellW * 9 / 16
        for ((i, path) in shots.withIndex()) {
            val r = Rect(box.x + 8 + (i % cols) * (cellW + 6), box.y + 22 + (i / cols) * (cellH + 16), cellW, cellH)
            if (r.bottom + 12 > box.bottom) break
            val thumb = thumbs.fromFile(path.toString(), path)
            if (thumb != null) graphics.blit(RenderPipelines.GUI_TEXTURED, thumb.id, r.x, r.y, 0f, 0f, r.w, r.h, thumb.width, thumb.height, thumb.width, thumb.height)
            else graphics.fill(r.x, r.y, r.right, r.bottom, GuiTheme.BUTTON_BG)
            if (r.contains(mouseX.toDouble(), mouseY.toDouble())) GuiTheme.roundedRectOutline(graphics, r.x - 1, r.y - 1, r.w + 2, r.h + 2, 2, GuiTheme.SELECTION_OUTLINE)
            graphics.text(font, GuiTheme.fit(font, path.fileName.toString(), r.w), r.x, r.bottom + 2, GuiTheme.TEXT_MUTED, false)
            targets.add(r to { pickerOpen = false; shotList = null; DiscordAttachments.fromPath(path, ::attach) })
        }
    }

    // ---- input ---------------------------------------------------------------------------------

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (event.button() == 0) {
            targets.firstOrNull { it.first.contains(event.x(), event.y()) }?.let { it.second(); return true }
            if (pickerOpen) return true
        }
        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        val p = panel()
        if (sidebar(p).contains(mouseX, mouseY)) {
            sideScroll = (sideScroll - (scrollY * 13).toInt()).coerceIn(0, max(0, sideHeight - sidebar(p).h))
            return true
        }
        if (emojiOpen && main(p).contains(mouseX, mouseY) && mouseX >= main(p).right - min(main(p).w, 300)) {
            emojiScroll = max(0, emojiScroll - (scrollY * EMOJI_CELL).toInt())
            return true
        }
        if (main(p).contains(mouseX, mouseY)) {
            if (forumList()) postScroll = max(0, postScroll - (scrollY * POST_H).toInt())
            else scroll = max(0, scroll + (scrollY * 20).toInt())
            return true
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
    }

    /** Ctrl+V: text goes into the input; with no text on the clipboard, an image (Snipping Tool, Print) or copied file is attached. */
    private fun paste(): Boolean {
        val text = minecraft.keyboardHandler.clipboard
        if (text.isNotEmpty()) {
            if (!input.isFocused) {
                setFocused(input)
                input.insertText(text)
                return true
            }
            return false
        }
        if (!canSend() || readingClipboard) return true
        readingClipboard = true
        DiscordAttachments.fromClipboard { upload, err ->
            readingClipboard = false
            module.event("CLIPBOARD result=${DiscordAttachments.lastClipboard} found=${upload != null}")
            attach(upload, err)
        }
        return true
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
            when {
                pickerOpen -> pickerOpen = false
                emojiOpen -> closeEmojiPicker()
                suggestions.isNotEmpty() -> { dismissedQuery = suggestQuery; suggestions = emptyList() }
                composing -> { composing = false; composeTitle = null; input.setValue(""); updateWidgets() }
                else -> onClose()
            }
            return true
        }
        if (emojiOpen && emojiSearch.isFocused && (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER)) {
            emojiCells().firstOrNull()?.let { pickEmoji(it.name, it.custom) }
            return true
        }
        if (!settingsOpen && input.visible && input.isFocused && suggestions.isNotEmpty()) {
            when (event.key()) {
                GLFW.GLFW_KEY_UP -> { suggestIndex = (suggestIndex - 1 + suggestions.size) % suggestions.size; return true }
                GLFW.GLFW_KEY_DOWN -> { suggestIndex = (suggestIndex + 1) % suggestions.size; return true }
                GLFW.GLFW_KEY_TAB, GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                    suggestions.getOrNull(suggestIndex)?.let(::acceptSuggestion)
                    return true
                }
            }
        }
        if (!settingsOpen && input.visible && !emojiOpen) {
            if (input.isFocused && (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER)) {
                send()
                return true
            }
            if (event.key() == GLFW.GLFW_KEY_V && event.hasControlDown() && paste()) return true
        }
        return super.keyPressed(event)
    }

    override fun onClose() {
        minecraft.gui.setScreen(parent)
    }

    override fun removed() {
        module.screenState = "closed"
        // Closing the screen stops listening; nothing keeps recording unseen.
        if (VoiceInput.state == VoiceInput.State.RECORDING) VoiceInput.cancel()
        super.removed()
    }

    companion object {
        private const val SIDEBAR_W = 130
        private const val INPUT_H = 18
        private const val CHIP_H = 14
        private const val POST_H = 28
        private const val EMOJI_W = 10
        private const val EMOJI_CELL = 20
        private const val ICON = 10
        private const val ICON_BUTTON_W = 24
        private const val ICON_DIM = 0x80000000.toInt()
        private const val SETTINGS_ICON = "⚙"
        private const val REFRESH_ICON = "🔄"
        private const val POST_ICON = "📝"
        private const val DETECT_ICON = "🔍"
        private const val INSTALL_ICON = "⬇"
        private const val IMAGE_MAX_W = 240
        private const val IMAGE_MAX_H = 135
        private const val MAX_MESSAGES = 300
        private const val MAX_USER_LOOKUPS = 200
        private const val THREAD_REFRESH_MS = 20_000L
        private const val MINECRAFT_NAME = -11_141_291 // 0xFF55FF55
        private const val MENTION_BG = 0x405865F2
        private const val MENTION_FG = -3_552_773 // 0xFFC9C9FB
        private val TIME = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())

        @JvmField val images = RemoteImageCache("discord_image", IMAGE_MAX_W, 40, square = false, threads = 4)
        private val avatars = RemoteImageCache("discord_avatar", 32, 64, square = true, threads = 4)
        private val emojis = RemoteImageCache("discord_emoji", 36, 512, square = false, threads = 6)
        private val thumbs = RemoteImageCache("discord_thumb", 160, 12, square = false, threads = 2)

        // Kept for the game session, so reopening shows the last channel at once.
        private var channels: List<DiscordChannel> = emptyList()
        private var channelNames: Map<String, String> = emptyMap()
        private var roleNames: Map<String, String> = emptyMap()
        private var guildEmojis: Map<String, String> = emptyMap()
        private val userNames = HashMap<String, String>()
        private val askedUsers = HashSet<String>()
        private var selected: String? = null
        private var openThread: DiscordThread? = null
        private val threads = HashMap<String, List<DiscordThread>>()
        private val threadsAt = HashMap<String, Long>()
        private val messages = HashMap<String, List<DiscordMessage>>()
        private val pending = ArrayList<DiscordUpload>()
        private var draft = ""
        private var composing = false
        private var composeTitle: String? = null
        private var loadingChannels = false
        private var loadingThreads = false
        private var fetching = false
        private var sending = false
        private var readingClipboard = false
        private var error: String? = null
        private var status = ""
        private var scroll = 0
        private var postScroll = 0
        private var sideScroll = 0
        private var sideHeight = 0
        private var shotList: List<Path>? = null
    }
}
