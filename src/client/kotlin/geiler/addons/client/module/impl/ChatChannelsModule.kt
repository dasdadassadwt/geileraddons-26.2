package geiler.addons.client.module.impl

import geiler.addons.client.chat.ChatChannelTabs
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module

/** Vanilla chat-entry tabs that filter local history and prefix ordinary outgoing messages. */
class ChatChannelsModule private constructor() : Module(
    "Chat Channels",
    "Captures channel history and adds clickable tabs above vanilla chat.",
    Category.MISCELLANEOUS,
    false,
) {
    // The Chat module logs the live tab and message counts; this source records when channels turn on and off.
    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 100L, 256)

    override fun configName(): String = "Chat Channels"

    override fun onEnable() = diagnostics.enable("selectedTab=${ChatChannelTabs.selected()}")

    override fun onDisable() = diagnostics.disable()

    companion object {
        @JvmField
        val INSTANCE = ChatChannelsModule()

        /** The selected tab is session-only and intentionally returns to All when the client restarts. */
        @JvmStatic
        fun selectedTab(): ChatChannelTabs.Tab = ChatChannelTabs.selected()
    }
}
