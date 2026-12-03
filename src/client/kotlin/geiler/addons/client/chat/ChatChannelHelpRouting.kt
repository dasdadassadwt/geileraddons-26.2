package geiler.addons.client.chat

import geiler.addons.client.utility.JavaStringSemantics

/** Local help follows the selected channel tab. */
object ChatChannelHelpRouting {
    /** Local help follows the selected tab only when channel tabs are enabled. */
    @JvmStatic
    fun localOriginId(channelTabsEnabled: Boolean, selectedChannelId: String?): String {
        if (!channelTabsEnabled) return ChatChannel.ALL.id()
        return selectedChannelId?.takeIf { !JavaStringSemantics.isBlank(it) } ?: ChatChannel.ALL.id()
    }
}
