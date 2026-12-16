package geiler.addons.client.presentation

import geiler.addons.client.party.ShitterListRules
import net.minecraft.client.Minecraft
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * The GeilerAddons users who share the prefix. Filled once per session from the sync list (`sync/SyncService`);
 * there is no network code here.
 */
object ModUserRegistry {
    private val revisionCounter = AtomicLong(1L)

    private class Snapshot(
        val uuidToName: Map<String, String>,
        val namesLower: Set<String>,
        val revision: Long,
    ) {
        companion object {
            val EMPTY = Snapshot(emptyMap(), emptySet(), 0L)
        }
    }

    private class CachedKnownNames(
        val snapshotRevision: Long,
        val localNameLower: String?,
        val names: Set<String>,
    )

    @Volatile private var snapshot: Snapshot = Snapshot.EMPTY
    @Volatile private var cachedKnownNames: CachedKnownNames = CachedKnownNames(-1L, null, emptySet())

    @JvmStatic
    fun revision(): Long = snapshot.revision

    /** Replaces the user list (uuid to name). Called from the sync thread; readers see the new list atomically. */
    @JvmStatic
    fun setUsers(users: Map<String, String>) {
        val clean = LinkedHashMap<String, String>(users.size)
        for ((k, v) in users) {
            val uuid = normalizeUuid(k) ?: continue
            val name = v.trim()
            if (isValidIgn(name)) clean[uuid] = name
        }
        publishSnapshot(clean)
    }

    @JvmStatic
    fun isModUser(uuid: UUID?, username: String?): Boolean {
        val normUuid = uuid?.let { normalizeUuid(it.toString()) }
        val lowerName = username?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
        val local = localIdentity()
        if (local != null) {
            if (normUuid != null && normUuid == local.first) return true
            if (lowerName != null && lowerName == local.second.lowercase(Locale.ROOT)) return true
        }
        val snap = snapshot
        if (normUuid != null && snap.uuidToName.containsKey(normUuid)) return true
        if (lowerName != null && snap.namesLower.contains(lowerName)) return true
        return false
    }

    @JvmStatic
    fun knownUsernamesLower(): Set<String> {
        val snap = snapshot
        val localLower = localIdentity()?.second?.lowercase(Locale.ROOT)
        val cached = cachedKnownNames
        if (cached.snapshotRevision == snap.revision && cached.localNameLower == localLower) {
            return cached.names
        }
        val merged = if (localLower == null || snap.namesLower.contains(localLower)) {
            snap.namesLower
        } else {
            val combined = HashSet<String>(snap.namesLower.size + 1)
            combined.addAll(snap.namesLower)
            combined.add(localLower)
            java.util.Set.copyOf(combined)
        }
        cachedKnownNames = CachedKnownNames(snap.revision, localLower, merged)
        return merged
    }

    @JvmStatic
    fun normalizeUuid(raw: String?): String? = ShitterListRules.normalizeUuid(raw)

    @JvmStatic
    fun isValidIgn(raw: String?): Boolean = ShitterListRules.isValidIgn(raw)

    /** Offline check helper: replaces the in-memory snapshot. */
    @JvmStatic
    fun setUsersForChecks(users: Map<String, String>) = setUsers(users)

    private fun publishSnapshot(users: Map<String, String>) {
        val mapCopy = java.util.Map.copyOf(users)
        val lower = HashSet<String>(mapCopy.size)
        for (name in mapCopy.values) lower.add(name.lowercase(Locale.ROOT))
        val rev = revisionCounter.incrementAndGet()
        snapshot = Snapshot(mapCopy, java.util.Set.copyOf(lower), rev)
    }

    /** The local player's normalized uuid and name, or null before a client exists (offline checks). */
    private fun localIdentity(): Pair<String, String>? {
        val mc: Minecraft? = try {
            Minecraft.getInstance()
        } catch (_: Throwable) {
            null
        }
        val user: net.minecraft.client.User = mc?.user ?: return null
        val name: String = user.name.trim()
        val normUuid = normalizeUuid(user.profileId.toString()) ?: return null
        if (!isValidIgn(name)) return null
        return normUuid to name
    }
}
