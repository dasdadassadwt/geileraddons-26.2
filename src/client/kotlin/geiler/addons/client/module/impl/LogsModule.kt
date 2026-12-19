package geiler.addons.client.module.impl

import geiler.addons.client.config.DiagnosticsGate
import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.config.LogRetention
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleManager
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.module.SettingGroup

/**
 * Master switch for module diagnostic logs. While it is off no module writes log files; while it is on every
 * module writes unless its own toggle (one per module that has diagnostics) is off. Old session folders are
 * deleted at startup whether or not this module is on.
 */
class LogsModule private constructor(private val s: Settings) : Module(
    "Logs",
    "Writes each module's diagnostic log to the logs folder. Off by default; old sessions are deleted automatically.",
    Category.DEV,
    false,
    s.deleteOld,
    *s.moduleToggles.values.toTypedArray(),
) {
    init {
        group(
            SettingGroup(null, s.deleteOld),
            SettingGroup("Module Logs", null, true, s.moduleToggles.values.toList(), emptyList()),
        )
    }

    override fun onEnable() {
        DiagnosticsGate.update(true, s::moduleOn)
        GeilerAddonsLog.refresh()
    }

    override fun onDisable() {
        DiagnosticsGate.update(false, s::moduleOn)
        GeilerAddonsLog.refresh()
    }

    private class Settings {
        val spec = ModuleSettingsSpec.of("Logs")
        val deleteOld = spec.toggle("deleteOld")

        /** One default-on toggle per module with diagnostics, keyed and named by the module name. */
        val moduleToggles: Map<String, BooleanSetting> = ModuleManager.modules()
            .filter { it.hasDiagnostics() }
            .sortedBy { it.name() }
            .associate { it.name() to BooleanSetting(it.name(), it.name(), true) }

        fun moduleOn(name: String): Boolean = moduleToggles[name]?.value() ?: true
    }

    companion object {
        @JvmField
        val INSTANCE = LogsModule(Settings())

        /** Deletes old session folders on a background thread; call once after the config is loaded. */
        fun pruneOldSessionsAsync() {
            if (!INSTANCE.s.deleteOld.value()) return
            Thread({
                LogRetention.prune(GeilerAddonsLog.logRoot(), GeilerAddonsLog.sessionDirectory()?.fileName?.toString())
            }, "GeilerAddons log cleanup").also { it.isDaemon = true }.start()
        }
    }
}
