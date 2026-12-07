package geiler.addons.client.farming

import geiler.addons.client.inventory.EquipmentRules
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.ModPaths

/**
 * Garden state kept per SkyBlock profile in `garden-profile.json` (SkyHanni keeps the same in its profile storage):
 * composter upgrades and empty time, the greenhouse growth stage, plot names, pests per plot, crop milestone counts. The `Profile ID:` chat line picks the
 * profile. Times are epoch milliseconds. Client thread only.
 */
object GardenProfileStore {
    class Garden(
        var composterUpgrades: MutableMap<String, Int> = mutableMapOf(),
        var composterEmptyAt: Long = 0L,
        var lowMatterQuietUntil: Long = 0L,
        var lowFuelQuietUntil: Long = 0L,
        var lastEmptyWarningAt: Long = 0L,
        var greenhouseNextCycleAt: Long = 0L,
        var plotNames: MutableMap<Int, String> = mutableMapOf(),
        var cropMilestones: MutableMap<String, Long> = mutableMapOf(),
        var lastGainedCrop: String? = null,
        var plotPests: MutableMap<Int, Int> = mutableMapOf(),
        var plotPestsUnknown: MutableSet<Int> = mutableSetOf(),
        var scoreboardPests: Int = 0,
        var sprays: MutableMap<Int, Spray> = mutableMapOf(),
        var activeVinyl: String? = null,
    )

    /** A plot's spray: type name, expiry (epoch ms) and whether its expiry was announced. */
    class Spray(var type: String = "", var expiresAt: Long = 0L, var notified: Boolean = false)

    class Saved(var profile: String = "default", var profiles: MutableMap<String, Garden> = mutableMapOf())

    private var saved: Saved? = null
    private var written: String? = null

    private fun data(): Saved = saved ?: (ClientJsonFile.read(path(), Saved::class.java) ?: Saved()).also {
        // Gson leaves fields of older files null; fill them so callers can trust the types.
        for (garden in it.profiles.values) {
            @Suppress("SENSELESS_COMPARISON")
            if (garden.composterUpgrades == null) garden.composterUpgrades = mutableMapOf()
            @Suppress("SENSELESS_COMPARISON")
            if (garden.plotNames == null) garden.plotNames = mutableMapOf()
            @Suppress("SENSELESS_COMPARISON")
            if (garden.cropMilestones == null) garden.cropMilestones = mutableMapOf()
            @Suppress("SENSELESS_COMPARISON")
            if (garden.plotPests == null) garden.plotPests = mutableMapOf()
            @Suppress("SENSELESS_COMPARISON")
            if (garden.plotPestsUnknown == null) garden.plotPestsUnknown = mutableSetOf()
            @Suppress("SENSELESS_COMPARISON")
            if (garden.sprays == null) garden.sprays = mutableMapOf()
        }
        saved = it
    }

    private fun path() = ModPaths.fileOrNull("garden-profile.json")

    @JvmStatic
    fun current(): Garden = data().let { it.profiles.getOrPut(it.profile) { Garden() } }

    /** The SkyBlock profile id from the last `Profile ID:` chat line, or `default` when none was seen yet. */
    @JvmStatic
    fun profileId(): String = data().profile

    @JvmStatic
    fun onChat(plain: String) {
        val id = EquipmentRules.profileId(plain) ?: return
        if (data().profile == id) return
        data().profile = id
        save()
    }

    /** Writes only when something changed. */
    @JvmStatic
    fun save() {
        val file = path() ?: return
        if (ClientJsonFile.isLoadFailed(file)) return
        val json = ClientJsonFile.GSON.toJson(data())
        if (json == written) return
        written = json
        ClientJsonFile.writeAsync(file, json)
    }
}
