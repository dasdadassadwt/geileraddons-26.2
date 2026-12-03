package geiler.addons.client.utility

import geiler.addons.client.chat.ChatStringSemantics
import geiler.addons.client.utility.ClientJsonFile
import java.nio.file.Path
import java.util.ArrayList
import java.util.LinkedHashMap
import java.util.Locale

/** Saved watch-list API used by Lobby Sniper and its local editor: persistence and validation live here. */
class LobbySniperStore private constructor(private val file: Path) {
    private constructor() : this(
        ModPaths.dir().resolve("lobby-sniper-targets.json"),
    )

    private val entries = LinkedHashMap<String, Entry>()
    private var loaded = false
    private var legacyTextImported = false
    @Synchronized
    fun entries(): List<Entry> {
        loadIfNeeded()
        return java.util.List.copyOf(entries.values.sortedBy { key(it.playerName()) })
    }

    @Synchronized
    fun find(playerName: String?): Entry? {
        loadIfNeeded()
        return if (playerName == null) null else entries[key(playerName)]
    }

    @Synchronized
    fun put(playerName: String?, enabled: Boolean, title: String?): Boolean {
        loadIfNeeded()
        val cleanName = playerName?.trim { it <= ' ' } ?: ""
        val cleanTitle = sanitizeTitle(title) ?: return false
        if (!USERNAME.matcher(cleanName).matches()) return false
        val targetKey = key(cleanName)
        if (!entries.containsKey(targetKey) && entries.size >= MAX_TARGETS) return false
        entries[targetKey] = Entry(cleanName, enabled, cleanTitle)
        save()
        return true
    }

    @Synchronized
    fun remove(playerName: String?): Boolean {
        loadIfNeeded()
        if (playerName == null || entries.remove(key(playerName)) == null) return false
        save()
        return true
    }

    /** Imports the legacy comma/newline list once, keeping any entries already saved in the editor. */
    @Synchronized
    fun importLegacyTargets(text: String?) {
        loadIfNeeded()
        if (legacyTextImported) return
        legacyTextImported = true
        for (name in LobbyTargetWatchState.parseTargets(text)) {
            if (entries.size >= MAX_TARGETS) break
            entries.putIfAbsent(key(name), Entry(name, true, ""))
        }
        save()
    }

    private var loadFailed = false

    private fun loadIfNeeded() {
        if (loaded) return
        loaded = true
        val result = ClientJsonFile.readResult(file, Data::class.java)
        if (result.exists && !result.valid()) {
            loadFailed = true
            return
        }
        loadFailed = false
        val data = result.value ?: return
        legacyTextImported = data.legacyTextImported == true
        val targets = data.targets ?: return
        for (target in targets) {
            if (target == null) continue
            val rawName = target.playerName ?: continue
            val cleanName = rawName.trim { it <= ' ' }
            if (!USERNAME.matcher(cleanName).matches()) continue
            val title = sanitizeTitle(target.title) ?: continue
            entries.putIfAbsent(
                key(cleanName),
                Entry(cleanName, target.enabled != false, title),
            )
            if (entries.size >= MAX_TARGETS) break
        }
    }

    private fun save() {
        if (loadFailed) return
        val data = Data()
        data.legacyTextImported = legacyTextImported
        val targets = ArrayList<EntryData?>(entries.size)
        for (entry in entries.values) {
            targets.add(EntryData().also {
                it.playerName = entry.playerName()
                it.enabled = entry.enabled()
                it.title = entry.title()
            })
        }
        data.targets = targets
        ClientJsonFile.writeAsync(file, ClientJsonFile.GSON.toJson(data))
    }

    private fun sanitizeTitle(title: String?): String? {
        if (title == null) return ""
        val clean = title.replace('\r', ' ').replace('\n', ' ').trim { it <= ' ' }
        if (clean.length > MAX_TITLE_LENGTH) return null
        for (character in clean) {
            if (Character.isISOControl(character)) return null
        }
        return clean
    }

    private fun key(name: String): String = name.trim { it <= ' ' }.lowercase(Locale.ROOT)

    companion object {
        @JvmField
        val INSTANCE = LobbySniperStore()

        const val MAX_TARGETS = 128
        const val MAX_TITLE_LENGTH = 96

        private val USERNAME = ChatStringSemantics.MINECRAFT_USERNAME

        /** Isolated file seam for the Java check harness; production uses [INSTANCE]. */
        @JvmStatic
        @JvmName("forPathChecks")
        internal fun forPathChecks(file: Path): LobbySniperStore = LobbySniperStore(file)
    }

    /** Immutable entry value with the same Java accessor names as the former record. */
    data class Entry(
        private val name: String,
        private val targetEnabled: Boolean,
        private val customTitle: String,
    ) {
        fun playerName(): String = name

        fun enabled(): Boolean = targetEnabled

        fun title(): String = customTitle
    }

    /** Persisted Gson shape; keep the public field names stable for existing local data. */
    class Data {
        @JvmField
        var legacyTextImported: Boolean? = null

        @JvmField
        var targets: MutableList<EntryData?>? = ArrayList()
    }

    class EntryData {
        @JvmField
        var playerName: String? = null

        @JvmField
        var enabled: Boolean? = null

        @JvmField
        var title: String? = null
    }
}
