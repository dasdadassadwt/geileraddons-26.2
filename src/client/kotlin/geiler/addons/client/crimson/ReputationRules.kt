package geiler.addons.client.crimson

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.util.Locale

/**
 * Crimson Isle daily quest facts, after SkyHanni's Reputation Helper and Rescue Mission waypoints (LGPL-2.1, behavior
 * and line formats only, rewritten here). Every text is matched without colour codes.
 */
object ReputationRules {
    enum class State(val label: String, val color: String) {
        ACCEPTED("Accepted", "§b"), READY("Ready to collect", "§a"), COLLECTED("Collected", "§7")
    }

    /** [menu] is the Town Board page the quest is claimed on. */
    enum class Kind(val label: String, val menu: String?) {
        FISHING("Trophy Fish", "Fishing"), RESCUE("Rescue Mission", "Rescue"), MINIBOSS("Mini Boss", "Miniboss"),
        FETCH("Item Fetch", "Fetch"), DOJO("Dojo Task", "Dojo"), KUUDRA("Kuudra Kill", "Kuudra"), UNKNOWN("§4Unknown", null);

        val counted: Boolean get() = this == FISHING || this == FETCH || this == MINIBOSS
    }

    /** One daily quest as saved; [name] is the Faction Quests widget row. */
    class Quest(var name: String = "", var state: State = State.ACCEPTED, var need: Int = 1, var have: Int = 0)

    class TabQuest(val done: Boolean, val name: String, val amount: Int)

    /** What a quest name means. [location] is a block position; [dojo] the test name; [tier] the Kuudra tier from 1. */
    class Info(val kind: Kind, val display: String, val location: DoubleArray?, val dojo: String? = null, val tier: Int = 0)

    val KUUDRA_TIERS = listOf("Basic", "Hot", "Burning", "Fiery", "Infernal")
    const val MAX_QUESTS = 5

    private val TAB = Regex("""^\s*([✖✔]) (.+?)(?: x([\d,]+))?\s*$""")
    private val FACTION = Regex("""^\s*(Mage|Barbarian) Reputation:""")
    private val KUUDRA_QUEST = Regex("""^Kill Kuudra (\w+) Tier$""")
    private val COMPLETED = Regex("""^You completed your (\w+) quest! Visit the Town Board to claim the rewards.*""")
    private val TROPHY = Regex("""TROPHY FISH! You caught an? ([\w -]+?) (?:BRONZE|SILVER|GOLD|DIAMOND)\b""")
    private val AMOUNT = Regex("""miniboss (\d)(?: times?!)?""")
    private val TIER_LETTERS = mapOf('Ⓢ' to "S", 'Ⓐ' to "A", 'Ⓑ' to "B", 'Ⓒ' to "C", 'Ⓓ' to "D")
    private val DOJO_POINTS = mapOf("S" to 1000, "A" to 800, "B" to 600, "C" to 400, "D" to 200)

    fun tabQuest(row: String): TabQuest? {
        val (mark, name, amount) = TAB.find(row)?.destructured ?: return null
        return TabQuest(mark == "✔", name, amount.replace(",", "").toIntOrNull() ?: 1)
    }

    fun faction(row: String): String? = FACTION.find(row)?.groupValues?.get(1)

    private fun section(data: JsonObject?, key: String): JsonObject? = data?.get(key) as? JsonObject

    /** The repo's `[x, y, z]`, shifted to the block the marker sits on. */
    fun location(entry: Any?): DoubleArray? {
        val at = (entry as? JsonObject)?.get("location") as? JsonArray ?: return null
        if (at.size() != 3) return null
        return doubleArrayOf(at[0].asDouble - 1, at[1].asDouble, at[2].asDouble - 1)
    }

    fun minibossNames(data: JsonObject?): List<String> = section(data, "MINIBOSS")?.keySet()?.toList().orEmpty()

    fun describe(name: String, data: JsonObject?): Info {
        section(data, "MINIBOSS")?.get(name)?.let { return Info(Kind.MINIBOSS, name, location(it)) }
        KUUDRA_QUEST.find(name)?.groupValues?.get(1)?.let { tierName ->
            val index = KUUDRA_TIERS.indexOfFirst { it.equals(tierName, ignoreCase = true) }
            if (index >= 0) {
                val entry = section(data, "KUUDRA")?.get(KUUDRA_TIERS[index])
                return Info(Kind.KUUDRA, kuudraName(index + 1), location(entry), tier = index + 1)
            }
        }
        if (" Rank " in name) {
            val test = name.substringBefore(" Rank ")
            section(data, "DOJO")?.get(test)?.let {
                val points = DOJO_POINTS[name.substringAfter(" Rank ").trim()] ?: 0
                return Info(Kind.DOJO, "$test §7(§e$points points§7)", location(it), dojo = test)
            }
        }
        for (kind in listOf(Kind.FISHING, Kind.RESCUE, Kind.FETCH)) {
            val entry = section(data, kind.name)?.get(name) ?: continue
            return Info(kind, if (kind == Kind.RESCUE) "Rescue the NPC" else name, location(entry))
        }
        return Info(Kind.UNKNOWN, name, null)
    }

    fun kuudraName(tier: Int): String = "Tier $tier (${KUUDRA_TIERS[tier - 1]})"

    /** Folds a widget row into [quests]; true when it was a sixth quest, which means a new day: everything is cleared. */
    fun accept(quests: MutableList<Quest>, row: TabQuest): Boolean {
        val known = quests.firstOrNull { it.name == row.name }
        if (known != null) {
            if (row.done && known.state == State.ACCEPTED) {
                known.state = State.READY
                known.have = known.need
            }
            return false
        }
        if (quests.size >= MAX_QUESTS) {
            quests.clear()
            return true
        }
        quests.add(Quest(row.name, if (row.done) State.READY else State.ACCEPTED, row.amount, if (row.done) row.amount else 0))
        return false
    }

    /** Sets a counted quest's progress; true when something changed. A collected quest never changes. */
    fun progress(quest: Quest, count: Int): Boolean {
        if (quest.state == State.COLLECTED) return false
        val have = count.coerceIn(0, quest.need)
        if (have == quest.have) return false
        quest.have = have
        quest.state = if (have == quest.need) State.READY else State.ACCEPTED
        return true
    }

    /** `dojo` or `rescue` for the quest-complete chat line. */
    fun completedKind(plain: String): String? = COMPLETED.find(plain.trim())?.groupValues?.get(1)?.lowercase(Locale.ROOT)

    fun downedBoss(plain: String, bosses: List<String>): String? {
        val line = plain.trim()
        return bosses.firstOrNull { line == "${it.uppercase(Locale.ROOT)} DOWN!" }
    }

    fun trophy(plain: String): String? = TROPHY.find(plain)?.takeIf { it.range.first <= 3 }?.groupValues?.get(1)

    fun minibossAmount(lore: String): Int? = AMOUNT.find(lore)?.groupValues?.get(1)?.toIntOrNull()

    fun rescueTier(itemName: String): String? {
        val name = itemName.trim()
        return if (name.endsWith("Rescue Mission")) TIER_LETTERS[name.firstOrNull()] else null
    }

    /** The key of the hostage course in `RescueMissionWaypoints`, under the faction's table; null when there is none. */
    fun courseKey(tier: String, faction: String, variant: String): String? = when {
        tier != "S" -> tier
        faction == "Mage" -> null
        else -> "S$variant"
    }

    /** `"x:y:z"` rows of a course. */
    fun points(rows: JsonArray): List<DoubleArray> = rows.mapNotNull { row ->
        val parts = row.asString.split(":").mapNotNull { it.toDoubleOrNull() }
        if (parts.size == 3) parts.toDoubleArray() else null
    }

    /** The hostage course: [current] is the platform last stood on, -1 until the player is at the start. */
    class Course(val points: List<DoubleArray>) {
        var current = -1
            private set
        private var shown = false

        fun reset() {
            current = -1
            shown = false
        }

        private fun distance(index: Int, x: Double, y: Double, z: Double): Double {
            val p = points[index]
            val dx = p[0] + 0.5 - x
            val dy = p[1] + 1.0 - y
            val dz = p[2] + 0.5 - z
            return Math.sqrt(dx * dx + dy * dy + dz * dz)
        }

        /** Advances from the player's position; true once the last platform is reached. */
        fun update(x: Double, y: Double, z: Double, onGround: Boolean): Boolean {
            if (points.isEmpty()) return false
            if (shown && onGround) for (i in points.indices) if (distance(i, x, y, z) < REACH) current = i
            val start = distance(0, x, y, z)
            if (start < REACH) {
                shown = true
                if (current < 0 && onGround) current = 0
            } else if (start > FORGET && current < 1) {
                shown = false
                current = -1
            }
            return current == points.size - 1
        }

        private companion object {
            const val REACH = 3.5
            const val FORGET = 15.0
        }
    }
}
