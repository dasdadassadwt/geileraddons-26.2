package geiler.addons.client.module.impl

import java.util.ArrayList
import java.util.LinkedHashMap
import java.util.UUID
import java.util.function.Function

/**
 * Latches confirmed dungeon mob highlights onto the mob body itself (`entityId` + `UUID`) until
 * the mob dies, despawns, or the dungeon resets.
 *
 * Removing or changing a separate ArmorStand nameplate never drops a living latched mob. When a
 * live mob leaves Hypixel's entity-tracking range, its `UUID` stays in [knownByUuid] for the run
 * so re-entering range re-latches it on spawn without waiting for a nameplate rescan.
 */
class DungeonMobHighlightRegistry {
    companion object {
        const val MAX_LIVE = 512
        const val MAX_KNOWN_UUIDS = 512

        /**
         * Picks the single render group for a latched mob so one entity never draws in two groups
         * at once. Starred minibosses prefer Miniboss styling and only fall back to Starred when
         * Minibosses are turned off.
         */
        @JvmStatic
        fun resolveRenderGroup(
            kind: Kind?,
            starred: Boolean,
            starredEnabled: Boolean,
            minibossEnabled: Boolean,
            onlyStarredMinibosses: Boolean,
            felsEnabled: Boolean,
            highlightStarredFels: Boolean,
        ): RenderGroup? = when (kind) {
            Kind.SHADOW_ASSASSIN -> if (minibossEnabled) RenderGroup.MINIBOSS else null
            Kind.MINIBOSS -> when {
                minibossEnabled && (!onlyStarredMinibosses || starred) -> RenderGroup.MINIBOSS
                !minibossEnabled && starredEnabled && starred -> RenderGroup.STARRED
                else -> null
            }
            Kind.FEL -> if (felsEnabled && highlightStarredFels && starred) RenderGroup.FEL else null
            Kind.STARRED -> if (starredEnabled && starred) RenderGroup.STARRED else null
            null -> null
        }
    }

    enum class Kind(val priority: Int) {
        STARRED(1),
        FEL(2),
        MINIBOSS(3),
        SHADOW_ASSASSIN(4),
    }

    enum class RenderGroup { STARRED, FEL, MINIBOSS }

    enum class LiveStatus { ALIVE, DEAD, MISSING_OR_MISMATCH }

    @JvmRecord
    data class Entry(
        val entityId: Int,
        val uuid: UUID,
        val kind: Kind,
        val starred: Boolean,
        val label: String,
    ) {
        fun fullShadowAssassin(): Boolean = kind == Kind.SHADOW_ASSASSIN
    }

    private data class KnownIdentity(val kind: Kind, val starred: Boolean, val label: String)

    private val live = LinkedHashMap<Int, Entry>()
    private val knownByUuid = LinkedHashMap<UUID, KnownIdentity>()

    private var latchedTotal = 0L
    private var promotions = 0L
    private var uuidReentries = 0L
    private var deathsPruned = 0L
    private var missingPruned = 0L
    private var removedLive = 0L
    private var nameplateRemovalsIgnored = 0L

    /**
     * Latches or monotonically upgrades a live mob body. Never downgrades [Kind] or clears
     * [starred] once observed for the same UUID.
     */
    fun latch(entityId: Int, uuid: UUID?, kind: Kind?, starred: Boolean, label: String?): Entry? {
        if (entityId < 0 || uuid == null || kind == null) return null
        val safeLabel = label ?: ""
        val existingAtId = live[entityId]
        val existingSameUuid = if (existingAtId != null && existingAtId.uuid == uuid) existingAtId else null
        if (existingAtId != null && existingAtId.uuid != uuid) {
            live.remove(entityId)
            missingPruned++
        }
        val known = knownByUuid[uuid]
        val baseKind = highestKind(existingSameUuid?.kind, known?.kind)
        val mergedKind = highestKind(baseKind, kind)!!
        val mergedStarred = starred || existingSameUuid?.starred == true || known?.starred == true
        val mergedLabel = chooseLabel(mergedKind, kind, safeLabel, existingSameUuid, known)

        val next = Entry(entityId, uuid, mergedKind, mergedStarred, mergedLabel)
        if (existingSameUuid == next) return existingSameUuid

        // Ensure one UUID never stays registered under an older entity ID.
        if (existingSameUuid == null) {
            live.entries.removeIf { entry -> entry.value.uuid == uuid && entry.key != entityId }
        }
        live[entityId] = next
        knownByUuid[uuid] = KnownIdentity(mergedKind, mergedStarred, mergedLabel)
        if (existingSameUuid == null && known == null) {
            latchedTotal++
        } else if (existingSameUuid != null && (mergedKind != existingSameUuid.kind || mergedStarred != existingSameUuid.starred)) {
            promotions++
        }
        trimOldest(live, MAX_LIVE)
        trimOldest(knownByUuid, MAX_KNOWN_UUIDS)
        return next
    }

    /** Immediately restores a latched live highlight when a previously tracked UUID re-enters range. */
    fun onEntitySpawn(entityId: Int, uuid: UUID?): Entry? {
        if (entityId < 0 || uuid == null) return null
        val known = knownByUuid[uuid] ?: return null
        val existing = live[entityId]
        if (existing != null && existing.uuid == uuid) return existing
        live.entries.removeIf { entry -> entry.value.uuid == uuid || entry.key == entityId }
        val restored = Entry(entityId, uuid, known.kind, known.starred, known.label)
        live[entityId] = restored
        uuidReentries++
        trimOldest(live, MAX_LIVE)
        return restored
    }

    /**
     * Removes a live mob body when the server removes it. If [confirmedDead] is false (for example,
     * the mob only left Hypixel's entity-tracking range), its UUID remains in [knownByUuid] so
     * walking back re-highlights it immediately.
     */
    fun onBodyRemoved(entityId: Int, confirmedDead: Boolean): Boolean {
        val removed = live.remove(entityId) ?: return false
        removedLive++
        if (confirmedDead) {
            knownByUuid.remove(removed.uuid)
            deathsPruned++
        }
        return true
    }

    fun recordNameplateRemovalIgnored() {
        nameplateRemovalsIgnored++
    }

    /** O(latched) tick check: evicts dead mobs (including UUID memory) and stale/reused IDs. */
    fun prune(statusOf: Function<Entry, LiveStatus?>?) {
        if (statusOf == null || live.isEmpty()) return
        val iterator = live.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next().value
            when (statusOf.apply(entry) ?: LiveStatus.MISSING_OR_MISMATCH) {
                LiveStatus.ALIVE -> continue
                LiveStatus.DEAD -> {
                    iterator.remove()
                    knownByUuid.remove(entry.uuid)
                    deathsPruned++
                }
                LiveStatus.MISSING_OR_MISMATCH -> {
                    iterator.remove()
                    missingPruned++
                }
            }
        }
    }

    fun isLatched(entityId: Int): Boolean = live.containsKey(entityId)

    fun isLatchedWithKindAtLeast(entityId: Int, minimum: Kind): Boolean {
        val current = live[entityId] ?: return false
        return current.kind.priority >= minimum.priority
    }

    fun entry(entityId: Int): Entry? = live[entityId]

    fun entries(): List<Entry> = ArrayList(live.values)

    fun liveCount(): Int = live.size

    fun knownUuidCount(): Int = knownByUuid.size

    fun clear() {
        live.clear()
        knownByUuid.clear()
        latchedTotal = 0L
        promotions = 0L
        uuidReentries = 0L
        deathsPruned = 0L
        missingPruned = 0L
        removedLive = 0L
        nameplateRemovalsIgnored = 0L
    }

    fun diagnostics(): String =
        "live=${live.size}, knownUuids=${knownByUuid.size}, latched=$latchedTotal" +
            ", promotions=$promotions, reentries=$uuidReentries, deaths=$deathsPruned" +
            ", missingOrMismatch=$missingPruned, removed=$removedLive" +
            ", ignoredStandRemovals=$nameplateRemovalsIgnored"

    private fun highestKind(first: Kind?, second: Kind?): Kind? = when {
        first == null -> second
        second == null -> first
        second.priority > first.priority -> second
        else -> first
    }

    private fun chooseLabel(
        mergedKind: Kind,
        incomingKind: Kind,
        incomingLabel: String,
        existing: Entry?,
        known: KnownIdentity?,
    ): String {
        if (incomingKind == mergedKind && incomingLabel.isNotBlank()) return incomingLabel
        if (existing != null && existing.kind == mergedKind && existing.label.isNotBlank()) return existing.label
        if (known != null && known.kind == mergedKind && known.label.isNotBlank()) return known.label
        if (incomingLabel.isNotBlank()) return incomingLabel
        if (existing != null && existing.label.isNotBlank()) return existing.label
        return known?.label ?: ""
    }

    private fun <K, V> trimOldest(map: LinkedHashMap<K, V>, max: Int) {
        while (map.size > max) {
            val iterator = map.keys.iterator()
            if (!iterator.hasNext()) break
            iterator.next()
            iterator.remove()
        }
    }
}
