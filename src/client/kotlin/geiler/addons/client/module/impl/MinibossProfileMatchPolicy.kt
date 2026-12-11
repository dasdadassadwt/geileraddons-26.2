package geiler.addons.client.module.impl

import java.util.LinkedHashSet
import java.util.Locale
import java.util.UUID

/** Pure policy for keeping reviewed skin matches separate from exact NPC profile names. */
object MinibossProfileMatchPolicy {
    enum class MatchSource { EXACT_PROFILE_NAME, REVIEWED_APPEARANCE }

    /** A short-lived snapshot made from the current client and verified party roster. */
    @ConsistentCopyVisibility
    data class IdentitySnapshot private constructor(
        private val localId: UUID?,
        private val normalizedLocalPlayerName: String,
        private val normalizedPartyPlayerIds: Set<UUID>,
        private val normalizedPartyPlayerNames: Set<String>,
    ) {
        fun localPlayerId(): UUID? = localId
        fun localPlayerName(): String = normalizedLocalPlayerName
        fun partyPlayerIds(): Set<UUID> = normalizedPartyPlayerIds
        fun partyPlayerNames(): Set<String> = normalizedPartyPlayerNames

        fun identifies(playerId: UUID?, playerName: String?): Boolean {
            val normalizedName = normalize(playerName)
            return (playerId != null && (playerId == localId || normalizedPartyPlayerIds.contains(playerId)))
                || (normalizedName.isNotEmpty()
                    && (normalizedName == normalizedLocalPlayerName || normalizedPartyPlayerNames.contains(normalizedName)))
        }

        companion object {
            @JvmStatic
            fun of(
                localPlayerId: UUID?,
                localPlayerName: String?,
                partyPlayerIds: Set<UUID>?,
                partyPlayerNames: Set<String>?,
            ): IdentitySnapshot = IdentitySnapshot(
                localPlayerId,
                normalize(localPlayerName),
                copyIds(partyPlayerIds),
                copyNames(partyPlayerNames),
            )

            @JvmStatic
            fun empty(): IdentitySnapshot = IdentitySnapshot(null, "", emptySet(), emptySet())
        }
    }

    @JvmStatic
    fun allows(
        source: MatchSource?, profileId: UUID?, profileName: String?, identities: IdentitySnapshot?,
    ): Boolean {
        if (source == MatchSource.EXACT_PROFILE_NAME) return true
        return source == MatchSource.REVIEWED_APPEARANCE
            && (identities == null || !identities.identifies(profileId, profileName))
    }

    /** Equipment signatures identify Shadow Assassins independently of UUID version. */
    @JvmStatic
    fun allowsShadowAssassinEquipmentFallback(
        profileId: UUID?, profileName: String?, identities: IdentitySnapshot?,
    ): Boolean = identities == null || !identities.identifies(profileId, profileName)

    private fun copyIds(values: Set<UUID?>?): Set<UUID> {
        if (values.isNullOrEmpty()) return emptySet()
        val copy = LinkedHashSet<UUID>()
        for (value in values) if (value != null) copy.add(value)
        return java.util.Set.copyOf(copy)
    }

    private fun copyNames(values: Set<String?>?): Set<String> {
        if (values.isNullOrEmpty()) return emptySet()
        val copy = LinkedHashSet<String>()
        for (value in values) {
            val normalized = normalize(value)
            if (normalized.isNotEmpty()) copy.add(normalized)
        }
        return java.util.Set.copyOf(copy)
    }

    private fun normalize(value: String?): String = value?.trim()?.lowercase(Locale.ROOT) ?: ""
}
