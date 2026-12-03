package geiler.addons.client.chat

import geiler.addons.client.utility.JavaStringSemantics

/** Pure selection rules for the native chat history filter. */
object ChatChannelFilterRules {
    @JvmStatic
    fun isVisible(selectedChannelId: String?, messageChannelId: String?): Boolean =
        selectedChannelId == null || JavaStringSemantics.isBlank(selectedChannelId) ||
            selectedChannelId == ChatChannel.ALL.id() ||
            selectedChannelId == messageChannelId
}
