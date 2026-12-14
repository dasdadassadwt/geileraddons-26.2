package geiler.addons.client.party

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import geiler.addons.client.tree.ChatText
import java.util.Locale

/**
 * Pure Shitter List data model, normalization, merge (one entry per reporter per target; repeat adds overwrite),
 * pagination (max 5 per page), and JSON parsing.
 */
object ShitterListRules {
    const val PAGE_SIZE = 5
    const val MAX_REASON_LEN = 180
    const val MAX_PLAYERS = 20_000
    const val MAX_ENTRIES_PER_PLAYER = 500

    private val UUID_HEX = Regex("^[0-9a-f]{32}$")
    private val IGN = Regex("^[A-Za-z0-9_]{1,16}$")
    private val PARTY_JOIN = Regex("^.*?([A-Za-z0-9_]{1,16}) joined the party\\.$")
    private val DUNGEON_JOIN = Regex(
        "^Party Finder > (?:\\[[^]]*]\\s*)?([A-Za-z0-9_]{1,16}) joined the dungeon group! \\([^)]+\\)$",
    )

    class Entry {
        @JvmField var reporterUuid: String = ""
        @JvmField var reporterName: String = ""
        @JvmField var reason: String = ""
        @JvmField var updatedAt: Long = 0L

        companion object {
            @JvmStatic
            fun of(reporterUuid: String, reporterName: String, reason: String, updatedAt: Long): Entry = Entry().also {
                it.reporterUuid = normalizeReporterKey(reporterUuid, reporterName)
                it.reporterName = reporterName.trim().take(16)
                it.reason = sanitizeReason(reason)
                it.updatedAt = updatedAt
            }
        }
    }

    class PlayerRecord {
        @JvmField var targetUuid: String = ""
        @JvmField var targetName: String = ""
        /** Keyed by normalized reporter key so each reporter has at most one entry per target player. */
        @JvmField var entries: LinkedHashMap<String, Entry> = LinkedHashMap()

        fun sortedEntries(): List<Entry> = entries.values
            .sortedWith(compareByDescending<Entry> { it.updatedAt }.thenBy { it.reporterName.lowercase(Locale.ROOT) })
    }

    /** Persisted local + cached shared state in `config/geileraddons/shitter-list.json`. */
    class StoreData {
        @JvmField var local: LinkedHashMap<String, PlayerRecord> = LinkedHashMap()
        @JvmField var shared: LinkedHashMap<String, PlayerRecord> = LinkedHashMap()
        @JvmField var sharedUpdatedAt: Long = 0L
        @JvmField var etag: String = ""
        @JvmField var lastApiUrl: String = ""
    }

    class Page<T>(
        val items: List<T>,
        val page: Int,
        val totalPages: Int,
        val totalItems: Int,
    ) {
        fun hasPrev(): Boolean = page > 1
        fun hasNext(): Boolean = page < totalPages
    }

    @JvmStatic
    fun normalizeUuid(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val clean = raw.trim().replace("-", "").lowercase(Locale.ROOT)
        return if (UUID_HEX.matches(clean)) clean else null
    }

    @JvmStatic
    fun isValidIgn(name: String?): Boolean = name != null && IGN.matches(name.trim())

    @JvmStatic
    fun targetKey(uuid: String?, name: String): String =
        normalizeUuid(uuid) ?: "name:${name.trim().lowercase(Locale.ROOT)}"

    @JvmStatic
    fun normalizeReporterKey(uuid: String?, name: String): String =
        normalizeUuid(uuid) ?: "name:${name.trim().lowercase(Locale.ROOT)}"

    @JvmStatic
    fun sanitizeReason(raw: String): String =
        ChatText.stripSection(raw).replace('\r', ' ').replace('\n', ' ').trim().take(MAX_REASON_LEN)

    /** Adds or overwrites [reporterName]'s single entry for [targetName] inside [map]. Returns true if overwritten. */
    @JvmStatic
    fun upsert(
        map: MutableMap<String, PlayerRecord>,
        targetUuid: String?,
        targetName: String,
        reporterUuid: String?,
        reporterName: String,
        reason: String,
        nowMs: Long,
    ): Boolean {
        val cleanReason = sanitizeReason(reason)
        if (cleanReason.isEmpty() || !isValidIgn(targetName)) return false
        val key = targetKey(targetUuid, targetName)
        // Migrate any earlier offline name-only key for the same IGN once a UUID is known.
        val nameOnlyKey = "name:${targetName.trim().lowercase(Locale.ROOT)}"
        if (key != nameOnlyKey && map.containsKey(nameOnlyKey)) {
            val migrated = map.remove(nameOnlyKey)
            if (migrated != null) {
                val dest = map.getOrPut(key) { PlayerRecord().also { it.targetUuid = key; it.targetName = targetName.trim() } }
                for ((rk, e) in migrated.entries) dest.entries.putIfAbsent(rk, e)
            }
        }
        val record = map.getOrPut(key) {
            PlayerRecord().also {
                it.targetUuid = normalizeUuid(targetUuid) ?: ""
                it.targetName = targetName.trim()
            }
        }
        if (targetName.isNotBlank()) record.targetName = targetName.trim()
        normalizeUuid(targetUuid)?.let { record.targetUuid = it }
        val rKey = normalizeReporterKey(reporterUuid, reporterName)
        // Also overwrite an earlier name-keyed entry from the same reporter.
        val nameRKey = "name:${reporterName.trim().lowercase(Locale.ROOT)}"
        var existed = record.entries.containsKey(rKey)
        if (rKey != nameRKey && record.entries.remove(nameRKey) != null) existed = true
        record.entries[rKey] = Entry.of(rKey, reporterName, cleanReason, nowMs)
        return existed
    }

    /** Removes [reporterName]'s own entry for [targetUuid]/[targetName] from [map]. Returns true if removed. */
    @JvmStatic
    fun removeReporterEntry(
        map: MutableMap<String, PlayerRecord>,
        targetUuid: String?,
        targetName: String,
        reporterUuid: String?,
        reporterName: String,
    ): Boolean {
        val keys = listOfNotNull(
            normalizeUuid(targetUuid),
            "name:${targetName.trim().lowercase(Locale.ROOT)}",
        ).distinct()
        val rKeys = listOfNotNull(
            normalizeUuid(reporterUuid),
            "name:${reporterName.trim().lowercase(Locale.ROOT)}",
        ).distinct()
        var removed = false
        for (k in keys) {
            val rec = map[k] ?: continue
            for (rk in rKeys) {
                if (rec.entries.remove(rk) != null) removed = true
            }
            if (rec.entries.isEmpty()) map.remove(k)
        }
        // Fallback match by targetName if UUID wasn't known at removal time.
        if (!removed) {
            val iter = map.entries.iterator()
            while (iter.hasNext()) {
                val rec = iter.next().value
                if (!rec.targetName.equals(targetName.trim(), ignoreCase = true)) continue
                for (rk in rKeys) {
                    if (rec.entries.remove(rk) != null) removed = true
                }
                if (rec.entries.isEmpty()) iter.remove()
            }
        }
        return removed
    }

    /** Merges shared and local entries for one player; if the same reporter appears in both, newer wins. */
    @JvmStatic
    fun mergedRecord(data: StoreData, targetUuid: String?, targetName: String?): PlayerRecord? {
        val normUuid = normalizeUuid(targetUuid)
        val lowerName = targetName?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        val matches = ArrayList<PlayerRecord>(4)

        fun collectFrom(source: Map<String, PlayerRecord>) {
            if (normUuid != null) source[normUuid]?.let(matches::add)
            if (lowerName != null) {
                source["name:$lowerName"]?.let { if (it !in matches) matches.add(it) }
                for (rec in source.values) {
                    if (rec !in matches && rec.targetName.equals(lowerName, ignoreCase = true)) matches.add(rec)
                }
            }
        }
        collectFrom(data.shared)
        collectFrom(data.local)
        if (matches.isEmpty()) return null

        val merged = PlayerRecord()
        merged.targetUuid = normUuid ?: matches.firstOrNull { it.targetUuid.isNotEmpty() }?.targetUuid.orEmpty()
        merged.targetName = targetName?.takeIf { it.isNotBlank() }
            ?: matches.firstOrNull { it.targetName.isNotBlank() }?.targetName.orEmpty()
        for (rec in matches) {
            for ((rKey, entry) in rec.entries) {
                val existing = merged.entries[rKey]
                if (existing == null || entry.updatedAt >= existing.updatedAt) {
                    merged.entries[rKey] = entry
                }
            }
        }
        return if (merged.entries.isEmpty()) null else merged
    }

    /** All unique flagged players merged across shared + local, newest updated first. */
    @JvmStatic
    fun allMergedPlayers(data: StoreData): List<PlayerRecord> {
        val byKey = LinkedHashMap<String, PlayerRecord>()
        fun addAll(source: Map<String, PlayerRecord>) {
            for ((key, rec) in source) {
                if (rec.entries.isEmpty()) continue
                val destKey = normalizeUuid(rec.targetUuid) ?: key
                val dest = byKey.getOrPut(destKey) {
                    PlayerRecord().also {
                        it.targetUuid = rec.targetUuid
                        it.targetName = rec.targetName
                    }
                }
                if (rec.targetName.isNotBlank()) dest.targetName = rec.targetName
                for ((rk, entry) in rec.entries) {
                    val prev = dest.entries[rk]
                    if (prev == null || entry.updatedAt >= prev.updatedAt) dest.entries[rk] = entry
                }
            }
        }
        addAll(data.shared)
        addAll(data.local)
        return byKey.values.sortedByDescending { rec -> rec.entries.values.maxOfOrNull { it.updatedAt } ?: 0L }
    }

    /** Slices [items] into 1-based pages of at most [pageSize] items (default 5). */
    @JvmStatic
    @JvmOverloads
    fun <T> paginate(items: List<T>, requestedPage: Int, pageSize: Int = PAGE_SIZE): Page<T> {
        val size = pageSize.coerceAtLeast(1)
        if (items.isEmpty()) return Page(emptyList(), 1, 1, 0)
        val totalPages = (items.size + size - 1) / size
        val page = requestedPage.coerceIn(1, totalPages)
        val start = (page - 1) * size
        val end = minOf(items.size, start + size)
        return Page(items.subList(start, end), page, totalPages, items.size)
    }

    /** Extracts a joining player's name from Hypixel party or Party Finder join lines. */
    @JvmStatic
    fun joinedPlayerFromChat(plain: String): String? {
        val trimmed = plain.trim()
        DUNGEON_JOIN.matchEntire(trimmed)?.let { return it.groupValues[1] }
        PARTY_JOIN.matchEntire(trimmed)?.let { return it.groupValues[1] }
        return null
    }

    /** Parses the GitHub remote endpoint config JSON (`{"apiUrl": "https://..."}`). */
    @JvmStatic
    fun parseRemoteConfigUrl(json: String?): String? {
        if (json.isNullOrBlank()) return null
        return try {
            val obj = JsonParser.parseString(json).asJsonObject
            val url = obj.get("apiUrl")?.takeIf { it.isJsonPrimitive }?.asString?.trim() ?: return null
            if (url.startsWith("https://")) url.trimEnd('/') else null
        } catch (_: Exception) {
            null
        }
    }

    /** Parses the Worker's `GET /list` JSON response into a map of [PlayerRecord] keyed by normalized UUID. */
    @JvmStatic
    fun parseRemoteList(json: String?): LinkedHashMap<String, PlayerRecord>? {
        if (json.isNullOrBlank()) return null
        return try {
            val root = JsonParser.parseString(json).asJsonObject
            val playersObj = root.getAsJsonObject("players") ?: return LinkedHashMap()
            val out = LinkedHashMap<String, PlayerRecord>()
            for ((rawUuid, elem) in playersObj.entrySet()) {
                if (out.size >= MAX_PLAYERS) break
                if (!elem.isJsonObject) continue
                val pObj = elem.asJsonObject
                val uuid = normalizeUuid(rawUuid) ?: continue
                val name = pObj.get("name")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
                val entriesArr = pObj.getAsJsonArray("entries") ?: continue
                val record = PlayerRecord().also {
                    it.targetUuid = uuid
                    it.targetName = name
                }
                for (item in entriesArr) {
                    if (record.entries.size >= MAX_ENTRIES_PER_PLAYER) break
                    if (!item.isJsonObject) continue
                    val eObj: JsonObject = item.asJsonObject
                    val rUuid = eObj.get("reporterUuid")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                    val rName = eObj.get("reporterName")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                    val reason = eObj.get("reason")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                    val updatedAt = eObj.get("updatedAt")?.takeIf { it.isJsonPrimitive }?.asLong ?: 0L
                    val clean = sanitizeReason(reason)
                    if (clean.isEmpty() || rName.isBlank()) continue
                    val rKey = normalizeReporterKey(rUuid, rName)
                    record.entries[rKey] = Entry.of(rKey, rName, clean, updatedAt)
                }
                if (record.entries.isNotEmpty()) out[uuid] = record
            }
            out
        } catch (_: Exception) {
            null
        }
    }
}
