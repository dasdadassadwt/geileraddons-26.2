package geiler.addons.client.chat

import geiler.addons.client.mixin.ChatComponentPresentationAccessor
import geiler.addons.client.module.impl.ChatChannelsModule
import geiler.addons.client.module.impl.PartyCommandsModule
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.ChatComponent
import net.minecraft.client.multiplayer.chat.GuiMessage
import net.minecraft.client.multiplayer.chat.GuiMessageSource
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MessageSignature
import java.util.ArrayDeque
import java.util.IdentityHashMap
import java.util.function.Predicate
import kotlin.jvm.JvmStatic
import kotlin.jvm.Synchronized

/** Client-thread channel filter state for vanilla chat. Message text is never written to disk. */
class ChatChannelsBackend private constructor() {
    companion object {
        private const val MAX_LOCAL_CHANNEL_OVERRIDES = 128
        private val localChannelOverrides = IdentityHashMap<Component, String>()
        private val localChannelOverrideOrder = ArrayDeque<Component>()
        private var selectedChannelId = ChatChannel.ALL.id()
        private var capturedMessageCount = 0
        private var nativeFilterRevision = 0L
        private var filterChatComponent: ChatComponent? = null
        private var lastFilterEnabled = false
        private var lastFilterChannelId: String? = null
        private var insertingNativeMessage: ChatComponent? = null
        private var scrollBeforeNativeInsert = 0
        private var newMessageFlagBeforeNativeInsert = false

        @JvmStatic
        @Synchronized
        fun onIncoming(original: Component?, signature: MessageSignature?, source: GuiMessageSource?) {
            if (original == null || !isActive()) return
            if (capturedMessageCount < Int.MAX_VALUE) capturedMessageCount++
        }

        @JvmStatic
        @Synchronized
        fun capturedMessageCount(): Int = capturedMessageCount

        @JvmStatic
        @Synchronized
        fun channels(): List<ChatChannel> = channelsLocked()

        @JvmStatic
        @Synchronized
        fun channel(id: String?): ChatChannel = channelLocked(id)

        @JvmStatic
        @Synchronized
        fun selectedChannel(): ChatChannel = channelLocked(selectedChannelId)

        @JvmStatic
        @Synchronized
        fun selectChannel(id: String?) {
            selectedChannelId = channelLocked(id).id()
        }

        @JvmStatic
        fun isActive(): Boolean = ChatChannelsModule.INSTANCE.isEnabled()

        /** Rebuilds the native chat line list when its local channel filter changes. */
        @JvmStatic
        @Synchronized
        fun refreshVisibleMessageFilter(chat: ChatComponent?) {
            if (chat == null) return
            val enabled = ChatChannelsModule.INSTANCE.isEnabled()
            val channelId = if (enabled) channelLocked(selectedChannelId).id() else ChatChannel.ALL.id()
            val selectionChanged = filterChatComponent === chat && enabled &&
                (!lastFilterEnabled || !java.util.Objects.equals(lastFilterChannelId, channelId))
            if (filterChatComponent === chat && lastFilterEnabled == enabled &&
                java.util.Objects.equals(lastFilterChannelId, channelId)) return
            chat.setVisibleMessageFilter(Predicate { message -> ChatChannelsBackend.shouldShowVanillaMessage(message) })
            if (selectionChanged) chat.resetChatScroll()
            nativeFilterRevision++
            filterChatComponent = chat
            lastFilterEnabled = enabled
            lastFilterChannelId = channelId
        }

        @JvmStatic
        @Synchronized
        fun nativeFilterRevision(): Long = nativeFilterRevision

        @JvmStatic
        @Synchronized
        fun shouldShowVanillaMessage(message: GuiMessage?): Boolean = shouldShowVanillaMessageLocked(message)

        /** Keeps vanilla's bounded message storage even when the current channel does not display a line. */
        @JvmStatic
        @Synchronized
        fun beginNativeMessageInsertion(chat: ChatComponent?) {
            if (chat == null) return
            insertingNativeMessage = chat
            val access = chat as ChatComponentPresentationAccessor
            scrollBeforeNativeInsert = access.`geileraddons$scrollbarPosition`()
            newMessageFlagBeforeNativeInsert = access.`geileraddons$newMessageSinceScroll`()
        }

        /** Filters a newly stored line after vanilla has retained it for later tab changes. */
        @JvmStatic
        @Synchronized
        fun finishNativeMessageInsertion(chat: ChatComponent?) {
            if (chat == null || insertingNativeMessage !== chat) return
            insertingNativeMessage = null
            if (!ChatChannelsModule.INSTANCE.isEnabled() || ChatChannel.ALL.id() == channelLocked(selectedChannelId).id()) return
            val access = chat as ChatComponentPresentationAccessor
            val nativeMessages = access.`geileraddons$allMessages`()
            if (nativeMessages.isEmpty() || shouldShowVanillaMessageLocked(nativeMessages[0])) return

            access.`geileraddons$setScrollbarPosition`(0)
            chat.setVisibleMessageFilter(Predicate { message -> ChatChannelsBackend.shouldShowVanillaMessage(message) })
            val maxScroll = maxOf(0, access.`geileraddons$trimmedMessages`().size - access.`geileraddons$linesPerPage`())
            access.`geileraddons$setScrollbarPosition`(minOf(scrollBeforeNativeInsert, maxScroll))
            access.`geileraddons$setNewMessageSinceScroll`(newMessageFlagBeforeNativeInsert)
            nativeFilterRevision++
        }

        /** Marks a local system line for the channel that owns it while retaining vanilla rendering. */
        @JvmStatic
        @Synchronized
        fun routeLocalMessage(component: Component?, channelId: String?) {
            if (component == null) return
            routeLocalMessageLocked(component, channelId)
        }

        @JvmStatic
        @Synchronized
        fun showHelp() {
            val mc = Minecraft.getInstance()
            val originId = ChatChannelHelpRouting.localOriginId(ChatChannelsModule.INSTANCE.isEnabled(), selectedChannelId)
            val selected = channelLocked(originId)
            val prefix = ChatReplyCommandRules.normalizePrefix(PartyCommandsModule.INSTANCE.commandPrefix().value())
            val lines = ChatReplyCommandRules.helpLines(prefix, selected,
                ChatChannelsLocalStore.instance().enabledChatReplies()) ?: listOf("Chat command prefix is invalid.")
            val gui = mc.gui ?: return
            for (line in lines) {
                val message = Component.literal(line)
                routeLocalMessageLocked(message, selected.id())
                gui.hud.getChat().addClientSystemMessage(message)
            }
        }

        /** Hands a local line's channel to the component that replaces it (the chat stacker adds a counter to a copy). */
        @JvmStatic
        @Synchronized
        fun carryLocalRoute(from: Component?, to: Component?) {
            if (from == null || to == null || from === to) return
            val channelId = localChannelOverrides[from] ?: return
            routeLocalMessageLocked(to, channelId)
        }

        @JvmStatic
        @Synchronized
        fun clearForDisconnect() {
            capturedMessageCount = 0
            localChannelOverrides.clear()
            localChannelOverrideOrder.clear()
            nativeFilterRevision++
            filterChatComponent = null
        }

        private fun channelsLocked(): List<ChatChannel> = ChatChannel.builtIns()

        private fun channelLocked(id: String?): ChatChannel {
            for (channel in channelsLocked()) if (channel.id() == id) return channel
            return ChatChannel.ALL
        }

        private fun shouldShowVanillaMessageLocked(message: GuiMessage?): Boolean {
            if (insertingNativeMessage != null) return true
            if (message == null || !ChatChannelsModule.INSTANCE.isEnabled()) return true
            val selectedId = channelLocked(selectedChannelId).id()
            return ChatChannelFilterRules.isVisible(selectedId, channelForVanillaMessageLocked(message).id())
        }

        private fun channelForVanillaMessageLocked(message: GuiMessage?): ChatChannel {
            if (message == null) return ChatChannel.VANILLA_SYSTEM
            val component = message.content()
            val override = localChannelOverrides[component]
            return if (override == null) ChatChannelClassifier.classify(component.string) else channelLocked(override)
        }

        private fun routeLocalMessageLocked(component: Component, channelId: String?) {
            val normalized = channelLocked(channelId).id()
            if (localChannelOverrides.put(component, normalized) == null) localChannelOverrideOrder.addLast(component)
            while (localChannelOverrideOrder.size > MAX_LOCAL_CHANNEL_OVERRIDES) {
                localChannelOverrides.remove(localChannelOverrideOrder.removeFirst())
            }
        }
    }
}
