package geiler.addons.client.presentation

/** Holds the name, size and cosmetics profiles of other players, filled once per session by the sync list. */
class PlayerPresentationProfileStore private constructor() {
    @Volatile
    private var currentProfiles = PlayerPresentationProfiles.empty()

    fun current(): PlayerPresentationProfiles = currentProfiles

    fun set(profiles: PlayerPresentationProfiles) {
        currentProfiles = profiles
    }

    companion object {
        @JvmField
        val INSTANCE = PlayerPresentationProfileStore()
    }
}
