package geiler.addons.client.party

/** A read-only view of the transient party state. */
@ConsistentCopyVisibility
data class PartySnapshot private constructor(
    private val membersValue: List<PartyMember>,
    private val leaderNameValue: String?,
    private val inPartyValue: Boolean,
    private val generationValue: Long,
) {
    fun members(): List<PartyMember> = membersValue
    fun leaderName(): String? = leaderNameValue
    fun inParty(): Boolean = inPartyValue
    fun generation(): Long = generationValue
    fun isLeader(localName: String?): Boolean = PartyModelInterop.isLeader(this, localName)

    companion object {
        @JvmStatic
        fun of(
            members: List<PartyMember>,
            leaderNameValue: String?,
            inPartyValue: Boolean,
            generationValue: Long,
        ): PartySnapshot = PartySnapshot(
            java.util.List.copyOf(members),
            leaderNameValue,
            inPartyValue,
            generationValue,
        )
    }
}
