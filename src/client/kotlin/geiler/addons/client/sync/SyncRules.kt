package geiler.addons.client.sync

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import geiler.addons.client.party.ShitterListRules
import geiler.addons.client.presentation.PlayerPresentationProfiles
import geiler.addons.client.utility.Sha256
import java.util.Locale

/**
 * Pure rules for the unified sync list (initial read when enabled, periodic read/write timer, and clean-exit flush):
 * parsing the shared list, what each toggle lets through, the upload body, when an upload is due, and timer jitter.
 * No Minecraft state in here.
 *
 * The profile shape, shared with `tools/shitter-worker/worker.js`:
 * `{prefix?: 1, alias?, color?: "#RRGGBB", gradient?: [...], anim?: speed, size?: [x,y,z], cos?: {slot: {...}}}`.
 * A missing key means "not shared".
 */
object SyncRules {
    const val MAX_USERS = 20_000
    const val MAX_REPORTS_PER_USER = 200
    const val MAX_ALIAS_CHARS = 64
    const val MIN_SIZE = 0.1f
    const val MAX_SIZE = 4.0f
    const val MAX_COSMETICS_CHARS = 2000
    const val MIN_INTERVAL_MINUTES = 3
    const val DEFAULT_INTERVAL_MINUTES = 3
    const val MAX_INTERVAL_MINUTES = 60
    const val JITTER_MAX_SECONDS = 15L

    /** Largest body the mod accepts, after gzip. About 2,500 users fit in 4 MiB; this leaves room to grow. */
    const val MAX_BODY_BYTES = 16 * 1024 * 1024

    enum class TickAction {
        SKIP,
        READ_ONLY,
        WRITE_AND_READ,
    }

    private val HEX_COLOR = Regex("^#[0-9A-Fa-f]{6}$")

    class Report(val targetUuid: String, val targetName: String, val reason: String, val updatedAt: Long)

    class User(val uuid: String, val name: String, val profile: JsonObject, val reports: List<Report>) {
        fun hasPrefix(): Boolean {
            val value = profile.get("prefix")
            return value != null && value.isJsonPrimitive && value.asJsonPrimitive.isNumber && value.asInt == 1
        }
    }

    /**
     * One switch per synced category. The mod keeps two sets: what you **share** (your own data goes up) and what you
     * **show** (other players' data is applied). Share off sends nothing; Show off hides other players' data.
     */
    class Toggles(
        @JvmField val cosmetics: Boolean,
        @JvmField val names: Boolean,
        @JvmField val size: Boolean,
        @JvmField val prefix: Boolean,
        @JvmField val shitter: Boolean,
    ) {
        fun any(): Boolean = cosmetics || names || size || prefix || shitter

        fun union(other: Toggles): Toggles = Toggles(
            cosmetics || other.cosmetics, names || other.names, size || other.size,
            prefix || other.prefix, shitter || other.shitter,
        )

        override fun equals(other: Any?): Boolean = other is Toggles &&
            cosmetics == other.cosmetics &&
            names == other.names &&
            size == other.size &&
            prefix == other.prefix &&
            shitter == other.shitter

        override fun hashCode(): Int {
            var h = if (cosmetics) 1 else 0
            h = 31 * h + if (names) 1 else 0
            h = 31 * h + if (size) 1 else 0
            h = 31 * h + if (prefix) 1 else 0
            h = 31 * h + if (shitter) 1 else 0
            return h
        }
    }

    /** Saved in `sync-state.json`: [pending] is set before an upload starts and cleared only when it succeeds. */
    class UploadState {
        @JvmField var pending: Boolean = false

        /** Set by the "Clear My Shared Data" button; the next close removes your row and reports from the server. */
        @JvmField var clear: Boolean = false
        @JvmField var lastHash: String = ""
        @JvmField var etag: String = ""
    }

    /** Parses `GET /sync`. A bad user is skipped and a malformed part of a good user is dropped; broken JSON gives null. */
    @JvmStatic
    fun parseList(json: String?): LinkedHashMap<String, User>? {
        if (json.isNullOrBlank()) return null
        return try {
            val root = JsonParser.parseString(json)
            if (!root.isJsonObject) return null
            val out = LinkedHashMap<String, User>()
            val usersElement = root.asJsonObject.get("users")
            if (usersElement == null || !usersElement.isJsonObject) return out
            for ((rawUuid, value) in usersElement.asJsonObject.entrySet()) {
                if (out.size >= MAX_USERS) break
                val uuid = ShitterListRules.normalizeUuid(rawUuid) ?: continue
                if (!value.isJsonObject) continue
                val obj = value.asJsonObject
                val name = text(obj.get("name"))?.trim() ?: continue
                if (!ShitterListRules.isValidIgn(name)) continue
                val profile = obj.get("profile")?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()
                out[uuid] = User(uuid, name, profile, parseReports(obj.get("reports")))
            }
            out
        } catch (_: Exception) {
            null
        }
    }

    private fun parseReports(element: JsonElement?): List<Report> {
        if (element == null || !element.isJsonArray) return emptyList()
        val out = ArrayList<Report>()
        for (item in element.asJsonArray) {
            if (out.size >= MAX_REPORTS_PER_USER) break
            if (!item.isJsonObject) continue
            val obj = item.asJsonObject
            val target = ShitterListRules.normalizeUuid(text(obj.get("t"))) ?: continue
            val targetName = text(obj.get("n"))?.trim() ?: continue
            if (!ShitterListRules.isValidIgn(targetName)) continue
            val reason = ShitterListRules.sanitizeReason(text(obj.get("r")).orEmpty())
            if (reason.isEmpty()) continue
            val updatedAt = obj.get("u")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong ?: 0L
            out.add(Report(target, targetName, reason, updatedAt))
        }
        return out
    }

    /** uuid to name of every user who shares the prefix. */
    @JvmStatic
    fun prefixUsers(users: Map<String, User>): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        for (user in users.values) if (user.hasPrefix()) out[user.uuid] = user.name
        return out
    }

    /**
     * The profiles to apply: other players through [show], and your own row through [show] plus [share], because it is
     * your own data coming back (the server's copy fills in what your settings leave empty).
     */
    @JvmStatic
    fun visibleEntries(
        users: Map<String, User>,
        show: Toggles,
        share: Toggles,
        ownUuid: String?,
    ): List<PlayerPresentationProfiles.Entry> {
        val own = show.union(share)
        val out = ArrayList<PlayerPresentationProfiles.Entry>()
        for (user in users.values) entryFor(user, if (user.uuid == ownUuid) own else show)?.let(out::add)
        return out
    }

    /** Everyone's reports when you show them, only your own when you just share, else none. */
    @JvmStatic
    fun visibleReports(
        users: Map<String, User>,
        show: Toggles,
        share: Toggles,
        ownUuid: String?,
    ): LinkedHashMap<String, ShitterListRules.PlayerRecord> = when {
        show.shitter -> sharedReports(users)
        share.shitter && ownUuid != null -> sharedReports(users.filterKeys { it == ownUuid })
        else -> LinkedHashMap()
    }

    /** The name, size and cosmetics a player shares, limited to the categories [toggles] lets through, or null if none. */
    @JvmStatic
    fun entryFor(user: User, toggles: Toggles): PlayerPresentationProfiles.Entry? {
        val profile = user.profile
        var alias: String? = null
        var color: Int? = null
        var gradient: List<Int> = emptyList()
        var animation: PlayerPresentationProfiles.Animation? = null
        if (toggles.names) {
            alias = text(profile.get("alias"))?.takeIf { validAlias(it) }
            gradient = colors(profile.get("gradient"))
            if (gradient.isEmpty()) color = hex(profile.get("color"))
            val speed = number(profile.get("anim"))
            if (gradient.isNotEmpty() && speed != null && speed >= PlayerPresentationProfiles.MIN_ANIMATION_SPEED &&
                speed <= PlayerPresentationProfiles.MAX_ANIMATION_SPEED
            ) {
                animation = PlayerPresentationProfiles.Animation(speed.toFloat())
            }
        }
        var size: FloatArray? = null
        if (toggles.size) size = sizes(profile.get("size"))
        var effect: String? = null
        if (toggles.cosmetics) {
            val cos = profile.get("cos")
            if (cos != null && cos.isJsonObject) {
                val wrapped = JsonObject().also { it.add("cosmetics", cos) }.toString()
                if (wrapped.length <= PlayerPresentationProfiles.MAX_EFFECT_METADATA_CHARS) {
                    effect = wrapped
                } else {
                    // Keep every cosmetic entry that fits within the bound instead of dropping the whole loadout.
                    val trimmed = JsonObject()
                    for ((slotKey, slotVal) in cos.asJsonObject.entrySet()) {
                        trimmed.add(slotKey, slotVal)
                        val candidate = JsonObject().also { it.add("cosmetics", trimmed) }.toString()
                        if (candidate.length > PlayerPresentationProfiles.MAX_EFFECT_METADATA_CHARS) {
                            trimmed.remove(slotKey)
                        }
                    }
                    if (trimmed.size() > 0) effect = JsonObject().also { it.add("cosmetics", trimmed) }.toString()
                }
            }
        }
        if (alias == null && color == null && gradient.isEmpty() && size == null && effect == null) return null
        return PlayerPresentationProfiles.Entry(
            user.name, alias, effect, size?.get(0), size?.get(1), size?.get(2), color, gradient, animation,
        )
    }

    /** Everyone's reports as `target uuid -> record`, the shape the Shitter List already reads. */
    @JvmStatic
    fun sharedReports(users: Map<String, User>): LinkedHashMap<String, ShitterListRules.PlayerRecord> {
        val out = LinkedHashMap<String, ShitterListRules.PlayerRecord>()
        for (user in users.values) {
            for (report in user.reports) {
                val record = out.getOrPut(report.targetUuid) {
                    ShitterListRules.PlayerRecord().also {
                        it.targetUuid = report.targetUuid
                        it.targetName = report.targetName
                    }
                }
                record.entries[user.uuid] = ShitterListRules.Entry.of(user.uuid, user.name, report.reason, report.updatedAt)
            }
        }
        return out
    }

    /** Your own shitter reports as uploaded: only entries with a known target uuid, newest [MAX_REPORTS_PER_USER], by uuid. */
    @JvmStatic
    fun ownReports(local: Map<String, ShitterListRules.PlayerRecord>, myUuid: String): List<Report> {
        val mine = ArrayList<Report>()
        for (record in local.values) {
            val target = ShitterListRules.normalizeUuid(record.targetUuid) ?: continue
            val entry = record.entries[myUuid] ?: continue
            mine.add(Report(target, record.targetName, entry.reason, entry.updatedAt))
        }
        return mine.sortedByDescending { it.updatedAt }.take(MAX_REPORTS_PER_USER).sortedBy { it.targetUuid }
    }

    /** The profile to upload: only what [toggles] shares. A gradient replaces the solid color. */
    @JvmStatic
    fun buildProfile(
        toggles: Toggles,
        alias: String?,
        color: Int?,
        gradient: List<Int>,
        animSpeed: Float?,
        size: FloatArray?,
        cosmetics: JsonObject?,
    ): JsonObject {
        val out = JsonObject()
        if (toggles.prefix) out.addProperty("prefix", 1)
        if (toggles.names) {
            alias?.trim()?.takeIf { validAlias(it) }?.let { out.addProperty("alias", it) }
            if (gradient.size >= 2) {
                val stops = JsonArray()
                for (stop in gradient.take(8)) stops.add(hexText(stop))
                out.add("gradient", stops)
                if (animSpeed != null) out.addProperty("anim", animSpeed)
            } else if (color != null) {
                out.addProperty("color", hexText(color))
            }
        }
        if (toggles.size && size != null && size.size == 3 && size.any { it != 1.0f } &&
            size.all { it in MIN_SIZE..MAX_SIZE }
        ) {
            val axes = JsonArray()
            for (axis in size) axes.add(JsonPrimitive(axis))
            out.add("size", axes)
        }
        if (toggles.cosmetics && cosmetics != null && cosmetics.size() > 0) out.add("cos", cosmetics)
        return out
    }

    /** Body of `POST /sync` that only removes your data from the server. */
    @JvmStatic
    fun clearBody(name: String, serverId: String): String {
        val body = JsonObject()
        body.addProperty("name", name)
        body.addProperty("serverId", serverId)
        body.addProperty("clear", true)
        return body.toString()
    }

    /**
     * Body of `POST /sync`. [reports] null leaves the server's copy of your reports alone; [clear] removes your old data
     * first, then writes this profile (one request even when you clear and share again in the same session).
     */
    @JvmStatic
    @JvmOverloads
    fun uploadBody(name: String, serverId: String, profile: JsonObject, reports: List<Report>?, clear: Boolean = false): String {
        val body = JsonObject()
        body.addProperty("name", name)
        body.addProperty("serverId", serverId)
        if (clear) body.addProperty("clear", true)
        body.add("profile", profile)
        if (reports != null) {
            val array = JsonArray()
            for (report in reports) {
                val item = JsonObject()
                item.addProperty("t", report.targetUuid)
                item.addProperty("n", report.targetName)
                item.addProperty("r", report.reason)
                array.add(item)
            }
            body.add("reports", array)
        }
        return body.toString()
    }

    /** Stable fingerprint of what an upload would send; a changed name counts as a change. */
    @JvmStatic
    @JvmOverloads
    fun payloadHash(profile: JsonObject, reports: List<Report>?, name: String = ""): String {
        val text = StringBuilder(name).append('|').append(profile.toString()).append('|')
        if (reports == null) {
            text.append('-')
        } else {
            for (report in reports) text.append(report.targetUuid).append(',').append(report.reason).append(';')
        }
        return Sha256.hex(text.toString())
    }

    /** Upload when something is shared and either it changed since the last good upload or the last one never finished. */
    @JvmStatic
    fun needsUpload(toggles: Toggles, state: UploadState, hash: String): Boolean =
        toggles.any() && (state.pending || state.lastHash != hash)

    /** A write is due for a clear request even when nothing is shared any more. */
    @JvmStatic
    fun needsClear(state: UploadState): Boolean = state.clear

    /** Clamps the user-configured sync interval to the allowed minimum (3 min) and maximum (60 min). */
    @JvmStatic
    fun clampIntervalMinutes(minutes: Int): Int = minutes.coerceIn(MIN_INTERVAL_MINUTES, MAX_INTERVAL_MINUTES)

    /**
     * Next periodic sync delay in milliseconds: [intervalMinutes] (clamped to 3..60) plus ±[JITTER_MAX_SECONDS] jitter.
     * [jitterUnitSigned] is a random value in [-1.0, 1.0].
     */
    @JvmStatic
    fun nextDelayMillis(intervalMinutes: Int, jitterUnitSigned: Double): Long {
        val baseMs = clampIntervalMinutes(intervalMinutes) * 60_000L
        val clampedJitter = if (jitterUnitSigned.isFinite()) jitterUnitSigned.coerceIn(-1.0, 1.0) else 0.0
        return baseMs + Math.round(clampedJitter * JITTER_MAX_SECONDS * 1_000L)
    }

    /** What a periodic sync tick should do given the current toggles, persisted upload state, and current payload hash. */
    @JvmStatic
    fun tickAction(show: Toggles, share: Toggles, state: UploadState, payloadHash: String?): TickAction = when {
        needsClear(state) -> TickAction.WRITE_AND_READ
        payloadHash != null && needsUpload(share, state, payloadHash) -> TickAction.WRITE_AND_READ
        show.any() || share.any() -> TickAction.READ_ONLY
        else -> TickAction.SKIP
    }

    private fun validAlias(alias: String): Boolean =
        alias.isNotBlank() && alias.length <= MAX_ALIAS_CHARS && alias.none { Character.isISOControl(it) || it == '§' }

    private fun text(element: JsonElement?): String? =
        if (element != null && element.isJsonPrimitive && element.asJsonPrimitive.isString) element.asString else null

    private fun number(element: JsonElement?): Double? {
        if (element == null || !element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) return null
        val value = element.asDouble
        return if (value.isFinite()) value else null
    }

    private fun hex(element: JsonElement?): Int? {
        val text = text(element) ?: return null
        return if (HEX_COLOR.matches(text)) text.substring(1).toInt(16) else null
    }

    private fun colors(element: JsonElement?): List<Int> {
        if (element == null || !element.isJsonArray) return emptyList()
        val array = element.asJsonArray
        if (array.size() < PlayerPresentationProfiles.MIN_GRADIENT_STOPS || array.size() > PlayerPresentationProfiles.MAX_GRADIENT_STOPS) {
            return emptyList()
        }
        val out = ArrayList<Int>(array.size())
        for (stop in array) out.add(hex(stop) ?: return emptyList())
        return out
    }

    private fun sizes(element: JsonElement?): FloatArray? {
        if (element == null || !element.isJsonArray || element.asJsonArray.size() != 3) return null
        val out = FloatArray(3)
        for (i in 0 until 3) {
            val value = number(element.asJsonArray[i])?.toFloat() ?: return null
            if (value < MIN_SIZE || value > MAX_SIZE) return null
            out[i] = value
        }
        return out
    }

    private fun hexText(rgb: Int): String = String.format(Locale.ROOT, "#%06X", rgb and 0xFFFFFF)
}
