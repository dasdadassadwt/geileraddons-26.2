package geiler.addons.client.lod

/**
 * Which cache an island uses (plan section 4): `<serverGroup>/<mode>[/<slot>]`. The Alpha network has its own group
 * so unreleased changes there never overwrite the main network's islands.
 */
data class IslandKey(val serverGroup: String, val mode: String, val slot: String?) {
    /** Relative cache path; the slot is made file-safe (`own:Apple` becomes `own_Apple`). */
    fun path(): String = if (slot == null) "$serverGroup/$mode" else "$serverGroup/$mode/${slot.replace(UNSAFE, "_")}"

    private companion object {
        val UNSAFE = Regex("[^A-Za-z0-9_.-]")
    }
}

object IslandKeys {
    /** `alpha` for the Alpha network (`alpha.hypixel.net`), `main` for everything else. */
    @JvmStatic
    fun serverGroup(address: String?): String =
        if (address != null && address.lowercase(java.util.Locale.ROOT).trim().startsWith("alpha.")) "alpha" else "main"
}

/** Islands whose terrain is the same every visit (plan section 4). Procedural and unchecked islands are excluded. */
object IslandEligibility {
    private val ELIGIBLE = setOf(
        "hub", "dark_auction", "winter", "farming_1", "mining_1", "mining_2", "mining_3", "fishing_1", "lotus_atoll",
        "foraging_1", "foraging_2", "foraging_3", "combat_1", "combat_3", "crimson_isle", "dungeon_hub", "rift",
        "dynamic", "garden",
    )

    @JvmStatic
    fun eligible(mode: String?): Boolean = mode != null && mode in ELIGIBLE

    /** Private Island and Garden belong to a player, so their cache needs an own or guest slot. */
    @JvmStatic
    fun needsSlot(mode: String?): Boolean = mode == "dynamic" || mode == "garden"
}
