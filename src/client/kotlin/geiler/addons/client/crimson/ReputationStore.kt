package geiler.addons.client.crimson

import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.ModPaths

/** Daily quest state per Skyblock profile in `crimson-reputation.json`. Client thread only. */
object ReputationStore {
    class Day(
        var faction: String = "",
        var quests: MutableList<ReputationRules.Quest> = mutableListOf(),
        var bosses: MutableSet<String> = mutableSetOf(),
        var kuudra: MutableSet<Int> = mutableSetOf(),
    ) {
        fun clearDay() {
            quests.clear()
            bosses.clear()
            kuudra.clear()
        }
    }

    class Saved(var profile: String = "default", var profiles: MutableMap<String, Day> = mutableMapOf())

    private var saved: Saved? = null
    private var written: String? = null

    private fun data(): Saved = saved ?: (
        ClientJsonFile.read(path(), Saved::class.java) ?: Saved()
        ).also { saved = it }

    private fun path() = ModPaths.fileOrNull("crimson-reputation.json")

    fun current(): Day = data().let { it.profiles.getOrPut(it.profile) { Day() } }

    /** The `Profile ID:` chat line names whose day [current] is. */
    fun useProfile(id: String) {
        if (data().profile == id) return
        data().profile = id
        save()
    }

    /** Writes only when something changed. */
    fun save() {
        val file = path() ?: return
        if (ClientJsonFile.isLoadFailed(file)) return
        val json = ClientJsonFile.GSON.toJson(data())
        if (json == written) return
        written = json
        ClientJsonFile.writeAsync(file, json)
    }
}
