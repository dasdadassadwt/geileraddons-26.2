package geiler.addons.client.config

import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint

/** Runs the Config Sync download before any mod initializes, so other mods read the synced files too. */
class ConfigSyncPreLaunch : PreLaunchEntrypoint {
    override fun onPreLaunch() = ConfigSync.pullOnLaunch()
}
