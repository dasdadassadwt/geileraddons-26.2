package geiler.addons.client.friends

import com.mojang.brigadier.context.StringRange
import com.mojang.brigadier.suggestion.Suggestion
import com.mojang.brigadier.suggestion.Suggestions
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.module.Category
import geiler.addons.client.module.impl.GeneralModule
import geiler.addons.client.module.impl.ModuleDiagnostics
import geiler.addons.client.utility.ModPaths

/**
 * Friends Autofill: an always-on feature (switch in General settings, on by default). Remembers your Hypixel friends
 * from `/fl` pages and friend chat, and adds them to the Tab suggestions of commands that take a player name
 * (`/msg`, `/p invite`, `/visit`, ...). Names only, saved in `config/geileraddons/friends.json`. The server's own
 * suggestions stay; friends are merged in.
 */
object FriendsAutofill {
    const val NAME = "Friends Autofill"

    /** Hypixel's friend cap is 1000 (more with ranks); this bounds the file and the lookup. */
    private const val MAX_FRIENDS = 2000
    private const val MAX_SUGGESTIONS = 50

    private val diagnostics = ModuleDiagnostics(Category.MISCELLANEOUS, { NAME }, 8, 200L, 256)
    private val names = LinkedHashSet<String>()
    private var loaded = false
    private var diagnosticsOn = false
    private var parsed = 0
    private var merges = 0

    @JvmStatic
    fun isEnabled(): Boolean = GeneralModule.INSTANCE.friendsAutofill().value()

    /** Client tick: opens or closes the diagnostics with the General switch. */
    fun tick() {
        val on = isEnabled()
        if (on != diagnosticsOn) {
            diagnosticsOn = on
            if (on) {
                load()
                diagnostics.enable("friends=${names.size}")
            } else {
                diagnostics.disable()
            }
        }
        if (!on) return
        diagnostics.advance()
        diagnostics.statusOnChange { "friends=${names.size} parsedMessages=$parsed merges=$merges" }
    }

    /** Raw system chat text (colour codes and newlines intact) from the client chat hook (client thread). */
    fun onChatMessage(raw: String) {
        if (!isEnabled()) return
        val change = FriendListRules.parse(raw) ?: return
        load()
        parsed++
        // Hypixel names are case-insensitive: replace a stored spelling instead of keeping both.
        var changed = false
        for (name in change.added) {
            if (name in names) continue
            names.removeIf { it.equals(name, ignoreCase = true) }
            if (names.size < MAX_FRIENDS) changed = names.add(name) || changed
        }
        for (name in change.removed) changed = names.removeIf { it.equals(name, ignoreCase = true) } || changed
        diagnostics.event("FRIENDS added=${change.added.size} removed=${change.removed.size} total=${names.size}")
        if (changed) save()
    }

    /**
     * [server] with friend names merged in when [beforeCursor] is at a player-name slot; [server] itself otherwise.
     * Called by `CommandSuggestionsFriendsMixin` whenever the chat box suggestions update.
     */
    @JvmStatic
    fun merge(beforeCursor: String, server: Suggestions): Suggestions {
        if (!isEnabled()) return server
        val partial = FriendListRules.partial(beforeCursor) ?: return server
        load()
        val merged = withNames(beforeCursor, partial, names, server)
        if (merged === server) return server
        merges++
        diagnostics.statusOnChange { "friends=${names.size} parsedMessages=$parsed merges=$merges" }
        return merged
    }

    /** [server] plus the [candidates] that start with [partial], the word ending at the cursor; shared with /call. */
    fun withNames(beforeCursor: String, partial: String, candidates: Collection<String>, server: Suggestions): Suggestions {
        val found = FriendListRules.matches(candidates, partial, MAX_SUGGESTIONS)
        if (found.isEmpty()) return server
        val range = StringRange.between(beforeCursor.length - partial.length, beforeCursor.length)
        val own = Suggestions(range, found.map { Suggestion(range, it) })
        return if (server.isEmpty) own else Suggestions.merge(beforeCursor, listOf(server, own))
    }

    /** Whether [name] is on the saved friend list (any spelling case); used by the Compact Tab List marks. */
    fun isFriend(name: String): Boolean {
        load()
        return names.any { it.equals(name, ignoreCase = true) }
    }

    /** "Clear Friends" action in General settings. */
    fun clear() {
        load()
        names.clear()
        save()
        diagnostics.event("CLEARED")
    }

    private fun load() {
        if (loaded) return
        loaded = true
        path()?.let { ClientJsonFile.read(it, Saved::class.java) }?.names?.let { names.addAll(it.take(MAX_FRIENDS)) }
    }

    private fun save() {
        val saved = Saved().also { it.names.addAll(names) }
        path()?.let { ClientJsonFile.writeAsync(it, ClientJsonFile.GSON.toJson(saved)) }
    }

    private fun path() = ModPaths.fileOrNull("friends.json")

    class Saved {
        @JvmField var names: MutableList<String> = ArrayList()
    }
}
