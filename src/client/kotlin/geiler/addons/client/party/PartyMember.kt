package geiler.addons.client.party

import geiler.addons.client.dungeon.DungeonClass
import java.util.UUID

/** Immutable party-member data shared by the dungeon modules. */
data class PartyMember(
    private val nameValue: String?,
    private val uuidValue: UUID?,
    private val dungeonClassValue: DungeonClass?,
) {
    fun name(): String? = nameValue
    fun uuid(): UUID? = uuidValue
    fun dungeonClass(): DungeonClass? = dungeonClassValue
    fun withUuid(value: UUID?): PartyMember = PartyModelInterop.withUuid(this, value)
    fun withClass(value: DungeonClass?): PartyMember = PartyModelInterop.withClass(this, value)

    override fun toString(): String =
        "PartyMember[name=$nameValue, uuid=$uuidValue, dungeonClass=$dungeonClassValue]"
}
