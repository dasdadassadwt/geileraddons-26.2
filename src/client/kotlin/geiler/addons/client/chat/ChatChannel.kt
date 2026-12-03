package geiler.addons.client.chat

import geiler.addons.client.utility.JavaStringSemantics

/** One filter in native chat history. Custom channels are built from saved rules. */
@ConsistentCopyVisibility
data class ChatChannel private constructor(
    private val idValue: String,
    private val nameValue: String,
    private val commandPrefixValue: String?,
    private val customValue: Boolean,
) {
    fun id(): String = idValue

    fun name(): String = nameValue

    fun commandPrefix(): String? = commandPrefixValue

    fun custom(): Boolean = customValue

    companion object {
        /** Null id becomes empty, a blank name falls back to the id, a blank prefix becomes null. */
        @JvmStatic
        fun of(id: String?, name: String?, commandPrefix: String?, custom: Boolean): ChatChannel {
            val idValue = id ?: ""
            return ChatChannel(
                idValue,
                if (name == null || JavaStringSemantics.isBlank(name)) idValue else name,
                if (commandPrefix == null || JavaStringSemantics.isBlank(commandPrefix)) null else commandPrefix,
                custom,
            )
        }

        @JvmField
        val ALL = ChatChannel("all", "All", "/ac", false)

        @JvmField
        val PARTY = ChatChannel("party", "Party", "/pc", false)

        @JvmField
        val GUILD = ChatChannel("guild", "Guild", "/gc", false)

        @JvmField
        val COOP = ChatChannel("coop", "Co-op", "/cc", false)

        @JvmField
        val PRIVATE = ChatChannel("private", "Private", "/r", false)

        @JvmField
        val VANILLA_SYSTEM = ChatChannel("vanilla", "Vanilla/System", null, false)

        @JvmStatic
        fun builtIns(): List<ChatChannel> = java.util.List.of(
            ALL,
            PARTY,
            GUILD,
            COOP,
            PRIVATE,
            VANILLA_SYSTEM,
        )
    }
}