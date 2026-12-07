package geiler.addons.client.module.impl

import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleAction
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.module.SettingGroup

/**
 * Dev tool for recording secret routes. The recorder itself lives in [SecretRoutesModule] because its block,
 * item and sound hooks share that module's room session; this module holds the controls and gates them.
 */
class SecretRouteRecorderModule private constructor(spec: ModuleSettingsSpec.Spec, actions: Actions) : Module(
    "Secret Route Recorder",
    "Record your own secret routes room by room and export them as a route file. Needs Secret Routes on.",
    Category.DEV,
    false,
    *(spec.settings + actions.all).toTypedArray(),
) {
    private class Actions {
        val toggleRecording = ModuleAction("Start / Stop Recording", "Start recording a route in the current room, or stop and buffer it.") {
            val routes = SecretRoutesModule.INSTANCE
            if (routes.recorder.recording) routes.stopRecording() else routes.startRecording()
        }
        val markBat = ModuleAction("Mark Bat Secret", "Record a bat secret above your current position while recording.") {
            SecretRoutesModule.INSTANCE.markBatSecret()
        }
        val markExit = ModuleAction("Mark Exit & Stop", "Record an exit waypoint at your position and stop recording.") {
            SecretRoutesModule.INSTANCE.markExitAndStop()
        }
        val exportRoutes = ModuleAction("Export Recorded Routes", "Write buffered recorded routes to config/geileraddons/secretroutes/routes/.") {
            SecretRoutesModule.INSTANCE.exportRecordedRoutes(null)
        }
        val all = listOf(toggleRecording, markBat, markExit, exportRoutes)
    }

    private val variantNumber = spec.slider("recordingVariantNumber")
    private val exportFile = spec.text("recordingExportFile")
    private val hudOnlyWhenRecording = spec.toggle("hudOnlyWhenRecording")
    private val diagnostics = moduleDiagnostics(Category.DEV, 4, 100L, 256)

    init {
        group(*(spec.groups + SettingGroup.folded("Controls", *actions.all.toTypedArray())).toTypedArray())
    }

    override fun onEnable() {
        diagnostics.enable("variant=${variantNumber.intValue()} file=${exportFile.value()} hudOnlyWhenRecording=${hudOnlyWhenRecording.value()} routes=${SecretRoutesModule.INSTANCE.isEnabled()}")
    }

    override fun onDisable() {
        val routes = SecretRoutesModule.INSTANCE
        val wasRecording = routes.recorder.recording
        if (wasRecording) routes.recorder.cancel()
        diagnostics.event("DISABLE cancelledRecording=$wasRecording")
        diagnostics.disable()
    }

    companion object {
        @JvmField
        val INSTANCE = SecretRouteRecorderModule(ModuleSettingsSpec.of("Secret Route Recorder"), Actions())

        @JvmStatic
        fun variantNumber(): Int = INSTANCE.variantNumber.intValue()

        @JvmStatic
        fun exportFile(): String = INSTANCE.exportFile.value()

        /** The Secret Routes HUD hides outside recording only while this module is on and the option is set. */
        @JvmStatic
        fun hudOnlyWhenRecording(): Boolean = INSTANCE.isEnabled() && INSTANCE.hudOnlyWhenRecording.value()
    }
}
