package geiler.addons.client.macros.failsafe

import geiler.addons.client.tree.ChatText
import java.util.Locale
import java.util.regex.Pattern

/**
 * Pure Hypixel chat failsafe evaluator covering:
 * 1. Server events / Limbo / Evacuation / Disconnect / Unexpected transfer (`STOP`) and Scheduled Reboot / Game Update (`LOBBY_HOP`).
 * 2. Hypixel staff rank prefixes (`[ADMIN]`, `[GM]`, `[MOD]`, `[HELPER]`, `[OWNER]`, `[STAFF]`) -> `STOP`.
 * 3. Incoming Direct Messages (`From ...:`) -> `STOP` (outgoing `To ...:` ignored).
 * 4. Own IGN mentions in **public All Chat only** -> `STOP` (explicitly ignores Party/Guild/Co-op/Officer channels,
 *    own outgoing chat, and SkyBlock system/loot/capture/mod lines).
 * 5. Configurable suspicious keyword filter on player-authored All Chat lines -> `WARN` or `STOP`.
 */
object FailsafeChatRules {
    data class ParsedChat(
        val channel: String,
        val rankTag: String?,
        val speaker: String,
        val body: String,
    )

    private val STAFF_PREFIX_PATTERN = Pattern.compile("\\[(?:ADMIN|GM|MOD|HELPER|OWNER|STAFF)\\]", Pattern.CASE_INSENSITIVE)
    private val INCOMING_DM_PATTERN = Pattern.compile("^From\\s+(?:\\[([^\\]]+)\\]\\s*)?([A-Za-z0-9_]{1,16}):\\s*(.*)$")
    private val OUTGOING_DM_PATTERN = Pattern.compile("^To\\s+(?:\\[[^\\]]+\\]\\s*)?[A-Za-z0-9_]{1,16}:\\s*.*$")
    private val NON_ALL_CHANNEL_PATTERN = Pattern.compile("^(?:Party|Guild|Co-op|Officer)\\s*>\\s*(.*)$", Pattern.CASE_INSENSITIVE)
    private val ALL_CHAT_PATTERN = Pattern.compile(
        "^(?:\\[\\d+\\]\\s*)?(?:[^\\w\\[\\]:\\s]{1,3}\\s*)?(?:\\[([A-Za-z0-9+_ -]{1,20})\\]\\s*)?([A-Za-z0-9_]{1,16}):\\s+(.+)$",
    )

    private val HARD_STOP_SERVER_EVENTS = arrayOf(
        "you were spawned in limbo",
        "/limbo for more information",
        "a kick occurred in your connection",
        "an exception occurred in your connection",
        "you have been disconnected",
        "evacuating to hub",
        "server closing",
    )

    private val SYSTEM_LINE_EXCLUSIONS = arrayOf(
        "spawned by:",
        "you caught",
        "profile id:",
        "bazaar",
        "auction",
        "killed by",
        "[npc]",
        "[boss]",
        "[important]",
        "[skyblock]",
        "capture!",
    )

    private val NON_PLAYER_RANK_TAGS = setOf(
        "npc", "boss", "bazaar", "auction", "important", "skyblock",
        "tiki macro", "geileraddons", "failsafe", "watchdog", "announcement",
    )

    private val NON_PLAYER_SPEAKERS = setOf(
        "tip", "note", "warning", "error", "info", "server", "system",
        "reward", "drop", "loot", "quest", "objective", "ability", "cooldown",
        "from", "to", "important", "notice", "alert",
    )

    @JvmStatic
    @JvmOverloads
    fun evaluate(
        rawLine: String?,
        localPlayerName: String?,
        expectingServerTransfer: Boolean,
        config: FailsafeConfig,
    ): FailsafeEvent? {
        if (!config.enabled || rawLine.isNullOrBlank()) return null
        val plain = ChatText.plain(rawLine).trim()
        if (plain.isEmpty()) return null

        // Never react to our own mod or failsafe chat echoes.
        if (plain.startsWith("[Tiki Macro]", ignoreCase = true) ||
            plain.startsWith("[GeilerAddons]", ignoreCase = true) ||
            plain.startsWith("[Failsafe]", ignoreCase = true)
        ) {
            return null
        }

        val lower = plain.lowercase(Locale.ROOT)
        val parsed = parseChatLine(plain)

        // 1. Server events: Limbo / Kick / Exception / Evacuation / Unexpected transfer -> STOP; Reboot / Update -> LOBBY_HOP.
        if (config.chatServerEventsCheck) {
            for (needle in HARD_STOP_SERVER_EVENTS) {
                if (lower.contains(needle)) {
                    return FailsafeEvent(FailsafeVerdict.STOP, "chat_server_event", "server event: $plain")
                }
            }
            if (!expectingServerTransfer && lower.startsWith("sending to server ")) {
                return FailsafeEvent(FailsafeVerdict.STOP, "chat_unexpected_transfer", "unexpected server transfer: $plain")
            }
            val isServerNotice = parsed == null
            if (lower.contains("this server will restart soon") ||
                (isServerNotice && (lower.contains("scheduled reboot") || lower.contains("game update")))
            ) {
                return FailsafeEvent(FailsafeVerdict.LOBBY_HOP, "chat_server_reboot", "server reboot notice: $plain")
            }
        }

        // 2. Staff prefix detection ([ADMIN], [GM], [MOD], [HELPER], [OWNER], [STAFF]) -> STOP.
        if (config.chatStaffCheck && STAFF_PREFIX_PATTERN.matcher(plain).find()) {
            return FailsafeEvent(FailsafeVerdict.STOP, "chat_staff", "staff message detected: $plain")
        }

        // Ignore outgoing whispers completely.
        if (OUTGOING_DM_PATTERN.matcher(plain).matches()) return null

        // 3. Incoming Direct Messages (From ...:) -> STOP.
        if (parsed != null && parsed.channel == "DM") {
            if (config.chatDmCheck) {
                return FailsafeEvent(
                    FailsafeVerdict.STOP,
                    "chat_dm",
                    "direct message from ${parsed.speaker}: ${parsed.body}",
                )
            }
            return null
        }

        // Everything below strictly applies to public All Chat from OTHER players (never Party/Guild/Co-op/Officer,
        // never own messages, never SkyBlock system/loot/capture lines).
        if (parsed == null || parsed.channel != "ALL") return null
        if (!localPlayerName.isNullOrBlank() && parsed.speaker.equals(localPlayerName, ignoreCase = true)) {
            return null
        }

        // 4. Own IGN mention in All Chat (case-insensitive word-boundary match) -> STOP.
        if (config.chatMentionCheck && !localPlayerName.isNullOrBlank()) {
            val mentionPattern = Pattern.compile(
                "(?i)(?<![A-Za-z0-9_])" + Pattern.quote(localPlayerName) + "(?![A-Za-z0-9_])",
            )
            if (mentionPattern.matcher(parsed.body).find()) {
                return FailsafeEvent(
                    FailsafeVerdict.STOP,
                    "chat_mention",
                    "mentioned by ${parsed.speaker} in All Chat: ${parsed.body}",
                )
            }
        }

        // 5. Suspicious keyword filter on player-authored All Chat lines -> WARN or STOP.
        if (config.chatKeywordCheck && config.chatKeywords.isNotBlank()) {
            val matched = findMatchingKeyword(parsed.body, config.chatKeywords)
            if (matched != null) {
                val verdict = if (config.chatKeywordStopsMacro) FailsafeVerdict.STOP else FailsafeVerdict.WARN
                return FailsafeEvent(
                    verdict,
                    "chat_keyword",
                    "suspicious chat keyword '$matched' from ${parsed.speaker}: ${parsed.body}",
                )
            }
        }

        return null
    }

    /** Parses incoming DM, Party/Guild/Co-op/Officer, or public All Chat lines; returns null for system lines. */
    @JvmStatic
    fun parseChatLine(plain: String): ParsedChat? {
        if (plain.isBlank()) return null

        // Incoming DM: `From [MVP+] Name: msg` or `From Name: msg`
        val dm = INCOMING_DM_PATTERN.matcher(plain)
        if (dm.matches()) {
            return ParsedChat("DM", dm.group(1), dm.group(2), dm.group(3).trim())
        }

        // Outgoing DM is not an incoming player line.
        if (OUTGOING_DM_PATTERN.matcher(plain).matches()) return null

        // Non-All channels (`Party >`, `Guild >`, `Co-op >`, `Officer >`) are explicitly separated so All-Chat checks ignore them.
        val chan = NON_ALL_CHANNEL_PATTERN.matcher(plain)
        if (chan.matches()) {
            val prefix = plain.substringBefore(">").trim().uppercase(Locale.ROOT)
            val rest = chan.group(1).trim()
            val colon = rest.indexOf(':')
            val speaker = if (colon > 0) rest.substring(0, colon).trim() else ""
            val body = if (colon >= 0) rest.substring(colon + 1).trim() else rest
            return ParsedChat(prefix, null, speaker, body)
        }

        // Reject known SkyBlock system / loot / NPC / boss lines before matching All Chat.
        val lower = plain.lowercase(Locale.ROOT)
        for (excl in SYSTEM_LINE_EXCLUSIONS) {
            if (lower.contains(excl)) return null
        }

        val all = ALL_CHAT_PATTERN.matcher(plain)
        if (!all.matches()) return null
        val rank = all.group(1)?.trim()
        val speaker = all.group(2).trim()
        val body = all.group(3).trim()
        if (rank != null && rank.lowercase(Locale.ROOT) in NON_PLAYER_RANK_TAGS) return null
        if (rank == null && !plain.startsWith("[") && speaker.lowercase(Locale.ROOT) in NON_PLAYER_SPEAKERS) return null
        return ParsedChat("ALL", rank, speaker, body)
    }

    private fun findMatchingKeyword(body: String, keywordList: String): String? {
        for (raw in keywordList.split(',')) {
            val kw = raw.trim()
            if (kw.isEmpty()) continue
            val isWordOnly = kw.all { it.isLetterOrDigit() || it == '_' }
            val regex = if (isWordOnly) {
                "(?i)(?<![A-Za-z0-9_])" + Pattern.quote(kw) + "(?![A-Za-z0-9_])"
            } else {
                val endBoundary = if (kw.last().isLetterOrDigit() || kw.last() == '_') "(?![A-Za-z0-9_])" else ""
                "(?i)(?<![A-Za-z0-9_])" + Pattern.quote(kw) + endBoundary
            }
            if (Pattern.compile(regex).matcher(body).find()) return kw
        }
        return null
    }
}
