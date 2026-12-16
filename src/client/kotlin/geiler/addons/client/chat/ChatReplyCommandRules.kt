package geiler.addons.client.chat

import geiler.addons.client.party.PartyMember
import geiler.addons.client.party.PartySnapshot
import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.BuiltInAliases
import geiler.addons.client.utility.JavaStringSemantics
import java.util.ArrayList
import java.util.Locale
import java.util.Optional
import java.util.regex.Pattern

/** Channel-aware parsing and routing rules for local and incoming chat commands. */
object ChatReplyCommandRules {
    enum class Command {
        HELP,
        COORDS,
        COIN_FLIP,
        EIGHT_BALL,
        DICE,
        PING,
        TPS,
        FPS,
        TIME,
        LOBBY,
        HOLDING,
        PARTY_TRANSFER,
        PARTY_WARP,
        PARTY_ALLINVITE,
        PARTY_BOOP,
        PARTY_KICK,
        PARTY_PROMOTE,
        PARTY_DEMOTE,
        PARTY_KICK_OFFLINE,
        PARTY_QUEUE_INSTANCE,
        PRIVATE_INVITE,
        PARTY_DOWNTIME,
        PARTY_UNDOWNTIME,
        PARTY_REINVITE,
        CUSTOM_REPLY,
        DIANA,
    }

    data class LocalPartyTransfer(private val targetValue: String?) {
        fun target(): String? = targetValue

        override fun toString(): String = "LocalPartyTransfer[target=$targetValue]"
    }

    data class LocalActionRequest(private val entryValue: ChatReplyEntry?, private val argumentsValue: String?) {
        fun entry(): ChatReplyEntry? = entryValue
        fun arguments(): String? = argumentsValue

        override fun toString(): String = "LocalActionRequest[entry=$entryValue, arguments=$argumentsValue]"
    }

    @ConsistentCopyVisibility
    data class Request private constructor(
        private val channelValue: ChatChannel?,
        private val senderValue: String?,
        private val commandValue: Command?,
        private val argumentValue: String?,
        private val responseValue: String?,
        private val replyChannelValue: ChatChannel?,
        private val attachedValue: String,
    ) {
        fun channel(): ChatChannel? = channelValue
        fun sender(): String? = senderValue
        fun command(): Command? = commandValue
        fun argument(): String? = argumentValue
        fun response(): String? = responseValue
        fun replyChannel(): ChatChannel? = replyChannelValue

        /** Text typed after a custom reply's trigger (`!greet Alex` gives `Alex`); empty when there is none. */
        fun attached(): String = attachedValue

        companion object {
            /** The reply goes back to [replyChannel], or to [channel] when it is null. */
            @JvmStatic
            fun of(
                channel: ChatChannel?,
                sender: String?,
                command: Command?,
                argument: String?,
                response: String?,
                replyChannel: ChatChannel?,
            ): Request = of(channel, sender, command, argument, response, replyChannel, "")

            @JvmStatic
            fun of(
                channel: ChatChannel?,
                sender: String?,
                command: Command?,
                argument: String?,
                response: String?,
                replyChannel: ChatChannel?,
                attached: String,
            ): Request = Request(channel, sender, command, argument, response, replyChannel ?: channel, attached)

            @JvmStatic
            fun of(
                channel: ChatChannel?,
                sender: String?,
                command: Command?,
                argument: String?,
                response: String?,
            ): Request = of(channel, sender, command, argument, response, channel)
        }
    }

    private const val MAX_CHAT_LENGTH = 512
    private const val MAX_PREFIX_LENGTH = 4
    private const val MAX_HELP_LENGTH = 170

    private val CHANNEL_LINE = Pattern.compile(
        "(?i)^(party|guild|co-?op)\\s*>\\s*(?:\\[[^]]+]\\s*)*([a-z0-9_]{1,16})(?:\\s+[\u1243\u2692]|\\s+\\[[^]]*])?\\s*:\\s*(.*)$",
    )
    private val PRIVATE_LINE = Pattern.compile(
        "(?i)^from\\s+(?:\\[[^]]+]\\s*)*([a-z0-9_]{1,16})\\s*:\\s*(.*)$",
    )
    private val OFFICER_LINE = Pattern.compile("(?i)^officer\\s*>.*$")
    private val USERNAME = ChatStringSemantics.MINECRAFT_USERNAME
    private val WHITESPACE = Pattern.compile("\\s+")
    private val QUEUE_INSTANCE_COMMANDS = setOf(
        "f1", "f2", "f3", "f4", "f5", "f6", "f7",
        "m1", "m2", "m3", "m4", "m5", "m6", "m7",
        "t1", "t2", "t3", "t4", "t5",
    )

    /** Built-in commands that take no argument in any channel; every built-in name lives in one of these tables. */
    private val ANYWHERE_COMMANDS = mapOf(
        "help" to Command.HELP, "h" to Command.HELP,
        "coords" to Command.COORDS, "co" to Command.COORDS,
        "cf" to Command.COIN_FLIP, "8ball" to Command.EIGHT_BALL, "dice" to Command.DICE,
        "ping" to Command.PING, "tps" to Command.TPS, "fps" to Command.FPS, "time" to Command.TIME,
        "lobby" to Command.LOBBY, "location" to Command.LOBBY, "holding" to Command.HOLDING,
    )
    private val PARTY_NO_ARGUMENT = mapOf(
        "warp" to Command.PARTY_WARP, "w" to Command.PARTY_WARP,
        "allinvite" to Command.PARTY_ALLINVITE, "allinv" to Command.PARTY_ALLINVITE,
        "kickoffline" to Command.PARTY_KICK_OFFLINE, "ko" to Command.PARTY_KICK_OFFLINE,
        "reinv" to Command.PARTY_REINVITE, "reinvite" to Command.PARTY_REINVITE,
        "undt" to Command.PARTY_UNDOWNTIME, "undowntime" to Command.PARTY_UNDOWNTIME,
    )
    private val PARTY_TARGET = mapOf(
        "boop" to Command.PARTY_BOOP, "kick" to Command.PARTY_KICK, "k" to Command.PARTY_KICK,
        "promote" to Command.PARTY_PROMOTE, "demote" to Command.PARTY_DEMOTE,
    )
    /**
     * Diana party commands by word, answered from the Diana Profit Tracker. Checked after the custom replies, so a
     * reply with the same name keeps working; only `since` takes a word after it.
     */
    private val DIANA_COMMANDS: Map<String, String> = listOf(
        "chim" to listOf("chim", "chimera", "chims", "chimeras", "book", "books"),
        "inq" to listOf("inq", "inqs", "inquisitor", "inquis"),
        "king" to listOf("king", "kings"),
        "manti" to listOf("manti", "mantis"),
        "sphinx" to listOf("sphinx", "sphinxs"),
        "relic" to listOf("relic", "relics"),
        "stick" to listOf("stick", "sticks"),
        "since" to listOf("since"),
        "burrow" to listOf("burrow", "burrows"),
        "mob" to listOf("mob", "mobs"),
    ).flatMap { (command, words) -> words.map { it to command } }.toMap()
    private val BUILTIN_NAMES: Set<String> = ANYWHERE_COMMANDS.keys + PARTY_NO_ARGUMENT.keys + PARTY_TARGET.keys +
        QUEUE_INSTANCE_COMMANDS + setOf("inv", "invite", "dt", "downtime", "pt", "ptme", "transfer")

    /** True when [name] (already lower case) is handled by a built-in reply command, so a custom reply may not use it. */
    @JvmStatic
    fun isBuiltinName(name: String): Boolean = name in BUILTIN_NAMES

    @JvmStatic
    fun parse(rawChat: String?, configuredPrefix: String?): Optional<ChatReplyCommandRules.Request> =
        parse(rawChat, configuredPrefix, emptyList())

    @JvmStatic
    fun parse(
        rawChat: String?,
        configuredPrefix: String?,
        customReplies: List<ChatReplyEntry?>?,
    ): Optional<ChatReplyCommandRules.Request> {
        val prefix = normalizePrefix(configuredPrefix)
        if (prefix == null || rawChat == null || rawChat.length > MAX_CHAT_LENGTH) return Optional.empty()
        val line = ChatText.stripForMatch(rawChat)
        if (OFFICER_LINE.matcher(line).matches()) return Optional.empty()

        val channel: ChatChannel
        val replyChannel: ChatChannel
        val sender: String
        val body: String
        val channelLine = CHANNEL_LINE.matcher(line)
        if (channelLine.matches()) {
            channel = when (channelLine.group(1).lowercase(Locale.ROOT).replace("-", "")) {
                "party" -> ChatChannel.PARTY
                "guild" -> ChatChannel.GUILD
                else -> ChatChannel.COOP
            }
            sender = channelLine.group(2)
            body = channelLine.group(3)
            replyChannel = channel
        } else {
            val privateLine = PRIVATE_LINE.matcher(line)
            if (!privateLine.matches()) return Optional.empty()
            channel = ChatChannel.PRIVATE
            sender = privateLine.group(1)
            body = privateLine.group(2)
            replyChannel = channel
        }

        val commandText = JavaStringSemantics.stripLeading(body)
        if (!commandText.startsWith(prefix)) return Optional.empty()
        val remainder = JavaStringSemantics.trim(commandText.substring(prefix.length))
        if (remainder.isEmpty()) return Optional.empty()
        val parts = WHITESPACE.split(remainder, 0)
        val name = parts[0].lowercase(Locale.ROOT)
        ANYWHERE_COMMANDS[name]?.let { return noArgument(parts, channel, replyChannel, sender, it) }
        if ((name == "inv" || name == "invite") && channel == ChatChannel.PRIVATE && parts.size == 1) {
            return Optional.of(Request.of(channel, sender, Command.PRIVATE_INVITE, null, null, replyChannel))
        }
        if (channel == ChatChannel.PARTY) {
            PARTY_NO_ARGUMENT[name]?.let { return noArgument(parts, channel, replyChannel, sender, it) }
            PARTY_TARGET[name]?.let { return partyTargetRequest(parts, channel, replyChannel, sender, it) }
            if (name == "dt" || name == "downtime") return Optional.of(
                Request.of(channel, sender, Command.PARTY_DOWNTIME, downtimeReason(remainder, parts[0]), null, replyChannel),
            )
            if (name in QUEUE_INSTANCE_COMMANDS && parts.size == 1) {
                return Optional.of(Request.of(channel, sender, Command.PARTY_QUEUE_INSTANCE, name, null, replyChannel))
            }
        }
        if (name == "pt" || name == "ptme" || name == "transfer") {
            if (channel != ChatChannel.PARTY || parts.size > 2 ||
                parts.size == 2 && !USERNAME.matcher(parts[1]).matches()
            ) return Optional.empty()
            // Party transfer aliases default to the requesting member when no target is supplied.
            return Optional.of(
                ChatReplyCommandRules.Request.of(
                    channel,
                    sender,
                    ChatReplyCommandRules.Command.PARTY_TRANSFER,
                    if (parts.size == 2) parts[1] else sender,
                    null,
                    replyChannel,
                ),
            )
        }
        if (customReplies != null) {
            for (entry in customReplies) {
                if (entry == null || !entry.enabled() || !entry.isValid() ||
                    entry.mode() != ChatReplyEntry.Mode.TEXT_REPLY || entry.command() != name
                ) continue
                // Replies that begin with the active prefix would recursively trigger this handler.
                if (entry.response().startsWith(prefix)) return Optional.empty()
                return Optional.of(
                    ChatReplyCommandRules.Request.of(
                        channel,
                        sender,
                        ChatReplyCommandRules.Command.CUSTOM_REPLY,
                        name,
                        entry.response(),
                        replyChannel,
                        remainder.substring(parts[0].length).trim(),
                    ),
                )
            }
        }
        val diana = DIANA_COMMANDS[name]
        if (channel == ChatChannel.PARTY && diana != null && (parts.size == 1 || diana == "since" && parts.size == 2)) {
            return Optional.of(
                Request.of(channel, sender, Command.DIANA, diana, null, replyChannel, if (parts.size == 2) parts[1] else ""),
            )
        }
        return Optional.empty()
    }

    /** Recognizes a locally typed action row; this parser is never used for received chat messages. */
    @JvmStatic
    fun parseLocalAction(
        input: String?,
        configuredPrefix: String?,
        entries: List<ChatReplyEntry?>?,
    ): Optional<ChatReplyCommandRules.LocalActionRequest> {
        val prefix = normalizePrefix(configuredPrefix)
        if (prefix == null || input == null || input.length > MAX_CHAT_LENGTH) return Optional.empty()
        val text = JavaStringSemantics.stripLeading(input)
        if (!text.startsWith(prefix)) return Optional.empty()
        val remainder = JavaStringSemantics.stripLeading(text.substring(prefix.length))
        if (remainder.isEmpty()) return Optional.empty()
        val parts = WHITESPACE.split(remainder, 2)
        val name = parts[0].lowercase(Locale.ROOT)
        val arguments = if (parts.size == 2) JavaStringSemantics.trim(parts[1]) else ""
        var unsafeInput = false
        for (current in input) {
            val type = Character.getType(current)
            if (Character.isISOControl(current) ||
                type == Character.LINE_SEPARATOR.toInt() ||
                type == Character.PARAGRAPH_SEPARATOR.toInt() ||
                current == '\u00a7'
            ) {
                unsafeInput = true
                break
            }
        }
        val safeArguments = if (unsafeInput) null else arguments
        if (entries == null) return Optional.empty()
        for (entry in entries) {
            if (entry != null && entry.isValid() && entry.mode() == ChatReplyEntry.Mode.LOCAL_ACTION &&
                entry.command() == name
            ) {
                return Optional.of(ChatReplyCommandRules.LocalActionRequest(entry, safeArguments))
            }
        }
        return Optional.empty()
    }

    /** Parses a locally typed Party transfer command before it is sent as ordinary chat. */
    @JvmStatic
    fun parseLocalPartyTransfer(
        input: String?,
        configuredPrefix: String?,
    ): Optional<ChatReplyCommandRules.LocalPartyTransfer> {
        val prefix = normalizePrefix(configuredPrefix)
        if (prefix == null || input == null || input.length > MAX_CHAT_LENGTH) return Optional.empty()
        val text = JavaStringSemantics.stripLeading(input)
        if (!text.startsWith(prefix)) return Optional.empty()
        val remainder = JavaStringSemantics.trim(text.substring(prefix.length))
        if (remainder.isEmpty()) return Optional.empty()
        val parts = WHITESPACE.split(remainder, 0)
        if (parts.size != 2 || !isPartyTransferName(parts[0]) || !USERNAME.matcher(parts[1]).matches()) {
            return Optional.empty()
        }
        return Optional.of(ChatReplyCommandRules.LocalPartyTransfer(parts[1]))
    }

    /** Recognizes local help with the same configurable prefix as incoming chat replies. */
    @JvmStatic
    fun isLocalHelpCommand(input: String?, configuredPrefix: String?): Boolean {
        val prefix = normalizePrefix(configuredPrefix)
        if (prefix == null || input == null || input.length > MAX_CHAT_LENGTH) return false
        val text = JavaStringSemantics.stripLeading(input)
        if (!text.startsWith(prefix)) return false
        val remainder = JavaStringSemantics.trim(text.substring(prefix.length))
        if (remainder.isEmpty()) return false
        val parts = WHITESPACE.split(remainder, 0)
        val name = parts[0].lowercase(Locale.ROOT)
        return parts.size == 1 && (name == "help" || name == "h")
    }

    /** Recognizes malformed local transfer attempts too, so they are not leaked as chat text. */
    @JvmStatic
    fun isLocalPartyTransferTrigger(input: String?, configuredPrefix: String?): Boolean {
        val prefix = normalizePrefix(configuredPrefix)
        if (prefix == null || input == null || input.length > MAX_CHAT_LENGTH) return false
        val text = JavaStringSemantics.stripLeading(input)
        if (!text.startsWith(prefix)) return false
        val remainder = JavaStringSemantics.trim(text.substring(prefix.length))
        return remainder.isNotEmpty() && isPartyTransferName(WHITESPACE.split(remainder, 2)[0])
    }

    @JvmStatic
    fun incomingPrivateSender(rawChat: String?): Optional<String> {
        if (rawChat == null || rawChat.length > MAX_CHAT_LENGTH) return Optional.empty()
        val matcher = PRIVATE_LINE.matcher(ChatText.stripForMatch(rawChat))
        return if (matcher.matches()) Optional.of(matcher.group(1)) else Optional.empty()
    }

    /** Resolves explicit local whisper commands whose target can replace the server's /r target. */
    @JvmStatic
    fun outgoingWhisperTarget(command: String?): Optional<String> {
        if (command == null || command.length > MAX_CHAT_LENGTH) return Optional.empty()
        var text = JavaStringSemantics.trim(command)
        if (text.startsWith("/")) text = JavaStringSemantics.stripLeading(text.substring(1))
        val parts = WHITESPACE.split(text, 0)
        if (parts.size < 2) return Optional.empty()
        val alias = parts[0].lowercase(Locale.ROOT)
        if (alias !in listOf("msg", "message", "tell", "whisper", "w", "m") ||
            !USERNAME.matcher(parts[1]).matches()
        ) return Optional.empty()
        return Optional.of(parts[1])
    }

    @JvmStatic
    fun privateReplyRecipientMatches(
        request: ChatReplyCommandRules.Request?,
        observedCounterpart: String?,
    ): Boolean = request != null && (!ChatChannel.PRIVATE.equals(request.channel()) ||
        observedCounterpart != null && request.sender()!!.equals(observedCounterpart, ignoreCase = true))

    /**
     * Every party action is open to any sender; only an enabled blocklist vetoes. The allowlist arguments are legacy
     * (the Party Commands allowlist was removed) and are ignored.
     */
    @JvmStatic
    fun remotePartyActionAllowed(
        request: Request?,
        allowlistEnabled: Boolean,
        allowlist: List<String?>?,
        blocklistEnabled: Boolean,
        blocklist: List<String?>?,
    ): Boolean = request != null && isRemotePartyAction(request.command()) &&
        ChatChannel.PARTY.equals(request.channel()) &&
        ChatReplyConfigRules.senderAllowed(request.sender(), false, allowlist, blocklistEnabled, blocklist)

    /** `party invite <sender>` for a private `!inv`; the sender is re-validated as a plain username. */
    @JvmStatic
    fun privateInviteCommand(request: Request?): Optional<String> =
        if (request != null && request.command() == Command.PRIVATE_INVITE && ChatChannel.PRIVATE.equals(request.channel()) &&
            request.sender() != null && USERNAME.matcher(request.sender()!!).matches()
        ) Optional.of("party invite ${request.sender()}") else Optional.empty()

    @JvmStatic
    fun isPartyAction(command: Command?): Boolean = command != null && command in PARTY_ACTIONS

    @JvmStatic
    fun isRemotePartyAction(command: Command?): Boolean = command != null && command in REMOTE_PARTY_ACTIONS

    @JvmStatic
    fun requiresPartyLeader(command: Command?): Boolean = command != null && command in LEADER_PARTY_ACTIONS

    /** Resolves only fixed, allowlisted party actions against a fresh roster at execution time. */
    @JvmStatic
    fun partyActionCommand(
        request: Request?,
        party: PartySnapshot?,
        freshRoster: Boolean,
        localPlayerName: String?,
    ): Optional<String> {
        if (request == null || !isPartyAction(request.command()) || !ChatChannel.PARTY.equals(request.channel()) ||
            party == null || !party.inParty() || !freshRoster || !contains(party.members(), request.sender())
        ) return Optional.empty()
        val command = request.command()!!
        if (requiresPartyLeader(command) && !party.isLeader(localPlayerName)) return Optional.empty()
        val target = request.argument()?.let { resolvePartyTarget(party.members(), it) }
        return when (command) {
            Command.PARTY_TRANSFER -> {
                if (target == null || sameIgnoreCase(target.name(), localPlayerName)) Optional.empty()
                else Optional.of("party transfer ${target.name()}")
            }
            Command.PARTY_WARP -> Optional.of("party warp")
            Command.PARTY_ALLINVITE -> Optional.of("party settings allinvite")
            Command.PARTY_BOOP -> {
                val name = request.argument()?.takeIf { USERNAME.matcher(it).matches() }
                name?.let { Optional.of("boop $it") } ?: Optional.empty()
            }
            Command.PARTY_KICK ->
                if (target == null || sameIgnoreCase(target.name(), localPlayerName)) Optional.empty()
                else Optional.of("party kick ${target.name()}")
            Command.PARTY_PROMOTE ->
                if (target == null || sameIgnoreCase(target.name(), localPlayerName)) Optional.empty()
                else Optional.of("party promote ${target.name()}")
            Command.PARTY_DEMOTE ->
                if (target == null || sameIgnoreCase(target.name(), localPlayerName)) Optional.empty()
                else Optional.of("party demote ${target.name()}")
            Command.PARTY_KICK_OFFLINE -> Optional.of("party kickoffline")
            Command.PARTY_QUEUE_INSTANCE -> {
                val instance = request.argument()?.lowercase(Locale.ROOT)
                    ?.takeIf { it in QUEUE_INSTANCE_COMMANDS }
                instance?.let { BuiltInAliases.command(it) }?.let { Optional.of(it) } ?: Optional.empty()
            }
            else -> Optional.empty()
        }
    }

    /**
     * The command for a request that arrived as `Party > name: !cmd`. The prefix is trusted: no fresh roster or roster
     * membership is needed (Odin does the same). Leader-only actions run only when the local player is the known leader;
     * with an unknown leader they do nothing, as in Odin.
     */
    @JvmStatic
    fun incomingPartyActionCommand(request: Request?, party: PartySnapshot?, localPlayerName: String?): Optional<String> {
        if (request == null || !isPartyAction(request.command()) || !ChatChannel.PARTY.equals(request.channel())) {
            return Optional.empty()
        }
        val command = request.command()!!
        if (requiresPartyLeader(command) &&
            !(party != null && party.inParty() && party.leaderName() != null && party.isLeader(localPlayerName))
        ) return Optional.empty()
        val argument = request.argument()
        val target = if (argument == null) null else {
            (if (party != null && party.inParty()) resolvePartyTarget(party.members(), argument)?.name() else null)
                ?: argument.takeIf { USERNAME.matcher(it).matches() }
        }
        fun targeted(verb: String): Optional<String> =
            if (target == null || sameIgnoreCase(target, localPlayerName)) Optional.empty()
            else Optional.of("party $verb $target")
        return when (command) {
            Command.PARTY_TRANSFER -> targeted("transfer")
            Command.PARTY_KICK -> targeted("kick")
            Command.PARTY_PROMOTE -> targeted("promote")
            Command.PARTY_DEMOTE -> targeted("demote")
            Command.PARTY_WARP -> Optional.of("party warp")
            Command.PARTY_ALLINVITE -> Optional.of("party settings allinvite")
            Command.PARTY_KICK_OFFLINE -> Optional.of("party kickoffline")
            Command.PARTY_BOOP -> target?.let { Optional.of("boop $it") } ?: Optional.empty()
            Command.PARTY_QUEUE_INSTANCE -> argument?.lowercase(Locale.ROOT)?.takeIf { it in QUEUE_INSTANCE_COMMANDS }
                ?.let { BuiltInAliases.command(it) }?.let { Optional.of(it) } ?: Optional.empty()
            else -> Optional.empty()
        }
    }

    /** The words after `!dt`, kept as typed but limited to printable text and 60 characters; null when empty. */
    private fun downtimeReason(remainder: String, commandWord: String): String? {
        val printable = remainder.substring(commandWord.length).filter { it.code >= 0x20 && !Character.isISOControl(it) && it != '\u00a7' }
        return JavaStringSemantics.trim(JavaStringSemantics.trim(printable).take(60)).ifEmpty { null }
    }

    private fun noArgument(
        parts: Array<String>,
        channel: ChatChannel,
        replyChannel: ChatChannel,
        sender: String,
        command: ChatReplyCommandRules.Command,
    ): Optional<ChatReplyCommandRules.Request> = if (parts.size == 1) {
        Optional.of(ChatReplyCommandRules.Request.of(channel, sender, command, null, null, replyChannel))
    } else {
        Optional.empty()
    }

    private fun partyTargetRequest(
        parts: Array<String>,
        channel: ChatChannel,
        replyChannel: ChatChannel,
        sender: String,
        command: Command,
    ): Optional<Request> {
        if (parts.size > 2) return Optional.empty()
        val target = if (parts.size == 2) parts[1] else sender
        if (!USERNAME.matcher(target).matches()) return Optional.empty()
        return Optional.of(Request.of(channel, sender, command, target, null, replyChannel))
    }

    private fun isPartyTransferName(value: String?): Boolean =
        value != null && (value.equals("pt", ignoreCase = true) ||
            value.equals("ptme", ignoreCase = true) || value.equals("transfer", ignoreCase = true))

    /** A safe short prefix keeps settings from turning chat text into a command string. */
    @JvmStatic
    fun normalizePrefix(configuredPrefix: String?): String? {
        if (configuredPrefix == null) return null
        val prefix = JavaStringSemantics.trim(configuredPrefix)
        if (prefix.isEmpty() || prefix.length > MAX_PREFIX_LENGTH) return null
        for (current in prefix) {
            if (Character.isWhitespace(current) || Character.isISOControl(current) ||
                current == '/' || current == '\\' || current == '\u00a7'
            ) return null
        }
        return prefix
    }

    /** Resolves a transfer only against a fresh, complete roster and a current local-leader state. */
    @JvmStatic
    fun partyTransferCommand(
        request: ChatReplyCommandRules.Request?,
        party: PartySnapshot?,
        freshRoster: Boolean,
        localPlayerName: String?,
    ): Optional<String> = if (request?.command() == Command.PARTY_TRANSFER) {
        partyActionCommand(request, party, freshRoster, localPlayerName)
    } else {
        Optional.empty()
    }

    @JvmStatic
    fun helpText(prefix: String?, channel: ChatChannel?): String? = helpText(prefix, channel, emptyList())

    @JvmStatic
    fun helpText(
        prefix: String?,
        channel: ChatChannel?,
        customReplies: List<ChatReplyEntry?>?,
    ): String? {
        val lines = helpLines(prefix, channel, customReplies) ?: return null
        return lines.joinToString("\n")
    }

    /** Full help listing split into safe single-message lines for local display and chat replies. */
    @JvmStatic
    fun helpLines(
        prefix: String?,
        channel: ChatChannel?,
        customReplies: List<ChatReplyEntry?>?,
    ): List<String>? {
        val safePrefix = normalizePrefix(prefix)
        if (safePrefix == null || channel == null) return null
        val commands = ArrayList<String>().apply {
            addAll(
                listOf(
                    safePrefix + "help/" + safePrefix + "h",
                    safePrefix + "coords/" + safePrefix + "co",
                    safePrefix + "cf",
                    safePrefix + "8ball",
                    safePrefix + "dice",
                    safePrefix + "ping",
                    safePrefix + "tps",
                    safePrefix + "fps",
                    safePrefix + "time",
                    safePrefix + "lobby",
                    safePrefix + "holding",
                    safePrefix + "pt [username] (Party leader)",
                    safePrefix + "ptme [username] (Party leader)",
                    safePrefix + "transfer [username] (Party leader)",
                    safePrefix + "warp (Party leader)",
                    safePrefix + "allinvite (Party leader)",
                    safePrefix + "boop [username] (Party only)",
                    safePrefix + "kick [username] (Party leader)",
                    safePrefix + "promote [username] (Party leader)",
                    safePrefix + "demote [username] (Party leader)",
                    safePrefix + "kickoffline (Party leader)",
                    safePrefix + "f1-f7/m1-m7/t1-t5 (queue, Party leader)",
                    safePrefix + "dt [reason]/" + safePrefix + "undt (Party, downtime reminder)",
                    safePrefix + "reinvite (Party)",
                    safePrefix + "inv (Private)",
                ),
            )
        }
        if (customReplies != null) {
            for (entry in customReplies) {
                if (entry != null && entry.enabled() && entry.isValid()) {
                    commands.add(
                        safePrefix + entry.command() +
                            if (entry.mode() == ChatReplyEntry.Mode.LOCAL_ACTION) " <args> (local action)" else "",
                    )
                }
            }
        }
        val lines = ArrayList<String>()
        var line = StringBuilder("Commands:")
        for (command in commands) {
            var separator = if (line.length == "Commands:".length) " " else ", "
            if (line.length + separator.length + command.length > MAX_HELP_LENGTH) {
                lines.add(line.toString())
                line = StringBuilder("Commands (continued):")
                separator = " "
            }
            line.append(separator).append(command)
        }
        if (line.isNotEmpty()) lines.add(line.toString())
        return java.util.List.copyOf(lines)
    }

    @JvmStatic
    fun senderAllowed(
        sender: String?,
        allowlistEnabled: Boolean,
        allowlist: List<String?>?,
        blocklistEnabled: Boolean,
        blocklist: List<String?>?,
    ): Boolean = ChatReplyConfigRules.senderAllowed(
        sender,
        allowlistEnabled,
        allowlist,
        blocklistEnabled,
        blocklist,
    )

    @JvmStatic
    fun isBuiltInName(name: String?): Boolean = ChatReplyConfigRules.isReservedCommand(name)

    /** Odin-compatible integer block-coordinate representation for !coords and !co. */
    @JvmStatic
    fun coordinateText(blockX: Int, blockY: Int, blockZ: Int): String =
        "x: $blockX, y: $blockY, z: $blockZ"

    /** Formats the local island snapshot and explicitly marks the unavailable server instance. */
    @JvmStatic
    fun lobbyLocationText(islandLabel: String?): String =
        if (islandLabel.isNullOrBlank()) "Current island unavailable · lobby/instance unavailable"
        else "Current island: $islandLabel · lobby/instance unavailable"

    /** Returns the slashless command, or null if this channel cannot carry a reply. */
    @JvmStatic
    fun replyCommand(channel: ChatChannel?, message: String?): String? {
        if (channel == null || message == null || JavaStringSemantics.isBlank(message) ||
            message.length > MAX_HELP_LENGTH
        ) return null
        for (current in message) {
            val type = Character.getType(current)
            if (current == '\u00a7' || Character.isISOControl(current) ||
                type == Character.LINE_SEPARATOR.toInt() || type == Character.PARAGRAPH_SEPARATOR.toInt()
            ) return null
        }
        var prefix = channel.commandPrefix()
        if (prefix == null || JavaStringSemantics.isBlank(prefix)) return null
        prefix = JavaStringSemantics.trim(prefix)
        if (prefix.startsWith("/")) prefix = prefix.substring(1)
        if (JavaStringSemantics.isBlank(prefix) || prefix.length > 80 || prefix.startsWith("/")) return null
        for (current in prefix) {
            if (Character.isISOControl(current) || current == '\u00a7' || current == ';' || current == '|') return null
        }
        val command = "$prefix $message"
        return if (command.length <= 256) command else null
    }

    private fun contains(members: List<PartyMember?>?, name: String?): Boolean =
        name != null && members != null && members.any { member ->
            member != null && sameIgnoreCase(member.name(), name)
        }

    private fun resolvePartyTarget(members: List<PartyMember?>, partialName: String): PartyMember? {
        val exact = members.firstOrNull { member -> sameIgnoreCase(member?.name(), partialName) }
        if (exact != null) return exact
        val matches = members.filter { member ->
            val name = member?.name()
            name != null && name.startsWith(partialName, ignoreCase = true)
        }
        return matches.singleOrNull()
    }

    /** Uses Java's locale-independent String.equalsIgnoreCase for source-compatible matching. */
    private fun sameIgnoreCase(first: String?, second: String?): Boolean =
        first != null && second != null && first.equals(second, ignoreCase = true)

    private val PARTY_ACTIONS = setOf(
        Command.PARTY_TRANSFER, Command.PARTY_WARP, Command.PARTY_ALLINVITE, Command.PARTY_BOOP,
        Command.PARTY_KICK, Command.PARTY_PROMOTE, Command.PARTY_DEMOTE, Command.PARTY_KICK_OFFLINE,
        Command.PARTY_QUEUE_INSTANCE,
    )
    private val REMOTE_PARTY_ACTIONS = PARTY_ACTIONS
    private val LEADER_PARTY_ACTIONS = setOf(
        Command.PARTY_TRANSFER, Command.PARTY_WARP, Command.PARTY_ALLINVITE, Command.PARTY_KICK,
        Command.PARTY_PROMOTE, Command.PARTY_DEMOTE, Command.PARTY_KICK_OFFLINE, Command.PARTY_QUEUE_INSTANCE,
    )

}
