package geiler.addons.client.macros.module

import geiler.addons.client.macros.failsafe.FailsafeConfig
import geiler.addons.client.macros.failsafe.MacroFailsafeHub
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.Setting
import geiler.addons.client.module.SettingGroup

/**
 * Shared Failsafe Engine settings module under Macros -> Engine (always active, like Rotation Engine).
 * Copies all thresholds into [FailsafeConfig.current] every tick so Tiki Macro and future macros share one failsafe core.
 */
class FailsafeEngineModule private constructor(private val c: Carrier) : Module(
    "Failsafe Engine",
    "Shared safety checks for macros: snap-back tolerant rotation and hotbar-slot guards, menu-open and unexpected-teleport stops, and sustained player-watcher alerts.",
    Category.ENGINE,
    false,
    *c.all(),
) {
    private val config = FailsafeConfig()
    private val diagnostics = moduleDiagnostics(Category.ENGINE)
    private var diagnosticsStarted = false

    init {
        FailsafeConfig.use(config)
        MacroFailsafeHub.diagnostics = { line -> if (diagnosticsStarted) diagnostics.event(line) }
        group(
            SettingGroup("Master", c.enabled),
            SettingGroup("Rotation", c.rotationCheck, c.ignoreRotationDeg, c.revertToleranceDeg, c.snapBackGraceMs, c.warnTransientRot),
            SettingGroup("Hotbar & Menus", c.slotSwapCheck, c.warnTransientSlot, c.stopOnScreen, c.stopOnManualInput),
            SettingGroup("Movement & World", c.unexpectedTpCheck, c.unexpectedTpBlocks, c.stopOnWorldChange, c.stopOnDeath),
            SettingGroup("Watchers", c.watcherAlert, c.watcherRadius, c.watcherConeDeg, c.watcherSeconds, c.watcherCooldownSeconds),
            SettingGroup("Alerts", c.playSound, c.titleAlert, c.alertVolume, c.alertPitch),
        )
    }

    override fun showsToggleControl(): Boolean = false

    override fun showsKeybindControl(): Boolean = false

    /** Always active settings hub in Engine, matching RotationEngineModule. */
    override fun isEnabled(): Boolean = true

    override fun settingTooltip(setting: Setting): String? = TOOLTIPS[setting.name()]

    fun tick() {
        pull()
        if (!diagnosticsStarted) {
            diagnosticsStarted = true
            diagnostics.enable(summary())
        }
        diagnostics.advance()
        diagnostics.status { suppressed -> summary() + " suppressedEvents=$suppressed" }
    }

    private fun pull() {
        val f = config
        f.enabled = c.enabled.rawValue()
        f.rotationCheck = c.rotationCheck.rawValue()
        f.ignoreRotationDegrees = c.ignoreRotationDeg.value().toDouble()
        f.rotationRevertToleranceDegrees = c.revertToleranceDeg.value().toDouble()
        f.snapBackGraceMillis = c.snapBackGraceMs.value().toLong()
        f.warnOnTransientRotation = c.warnTransientRot.rawValue()
        f.slotSwapCheck = c.slotSwapCheck.rawValue()
        f.warnOnTransientSlotSwap = c.warnTransientSlot.rawValue()
        f.stopOnScreenOpen = c.stopOnScreen.rawValue()
        f.stopOnManualInput = c.stopOnManualInput.rawValue()
        f.unexpectedTeleportCheck = c.unexpectedTpCheck.rawValue()
        f.unexpectedTeleportBlocks = c.unexpectedTpBlocks.value().toDouble()
        f.stopOnWorldChange = c.stopOnWorldChange.rawValue()
        f.stopOnDeath = c.stopOnDeath.rawValue()
        f.watcherAlert = c.watcherAlert.rawValue()
        f.watcherRadius = c.watcherRadius.value().toDouble()
        f.watcherConeDegrees = c.watcherConeDeg.value().toDouble()
        f.watcherSeconds = c.watcherSeconds.value().toDouble()
        f.watcherCooldownSeconds = c.watcherCooldownSeconds.value().toDouble()
        f.playAlertSound = c.playSound.rawValue()
        f.showTitleAlert = c.titleAlert.rawValue()
        f.alertVolume = c.alertVolume.value()
        f.alertPitch = c.alertPitch.value()
        f.normalize()
    }

    private fun summary(): String =
        "enabled=${config.enabled} rot=${config.rotationCheck}(ignore<=${config.ignoreRotationDegrees}deg grace=${config.snapBackGraceMillis}ms) " +
            "slot=${config.slotSwapCheck} menu=${config.stopOnScreenOpen} tp=${config.unexpectedTeleportCheck}(>${config.unexpectedTeleportBlocks}m) " +
            "watcher=${config.watcherAlert}(r=${config.watcherRadius}m cone=${config.watcherConeDegrees}deg t=${config.watcherSeconds}s)"

    private class Carrier {
        val enabled = BooleanSetting("Failsafes enabled", true)

        val rotationCheck = BooleanSetting("Server rotation check", true)
        val ignoreRotationDeg = NumberSetting("Ignore rotation below", "Ignore rotation below (deg)", 0.0f, 20.0f, 3.5f)
        val revertToleranceDeg = NumberSetting("Snap-back tolerance", "Snap-back tolerance (deg)", 0.5f, 15.0f, 4.0f)
        val snapBackGraceMs = NumberSetting("Snap-back grace (ms)", 50.0f, 1500.0f, 250.0f, true)
        val warnTransientRot = BooleanSetting("Warn on snap-back rotation", true)

        val slotSwapCheck = BooleanSetting("Hotbar slot swap check", true)
        val warnTransientSlot = BooleanSetting("Warn on snap-back slot", true)
        val stopOnScreen = BooleanSetting("Stop on menu open", true)
        val stopOnManualInput = BooleanSetting("Stop on manual key input", true)

        val unexpectedTpCheck = BooleanSetting("Unexpected teleport check", true)
        val unexpectedTpBlocks = NumberSetting("Unexpected teleport (blocks)", 1.0f, 32.0f, 3.0f)
        val stopOnWorldChange = BooleanSetting("Stop on unexpected world change", true)
        val stopOnDeath = BooleanSetting("Stop on death", true)

        val watcherAlert = BooleanSetting("Player watching alert", true)
        val watcherRadius = NumberSetting("Watcher radius", "Watcher radius (blocks)", 6.0f, 64.0f, 28.0f, true)
        val watcherConeDeg = NumberSetting("Watcher look cone", "Watcher look cone (deg)", 5.0f, 45.0f, 18.0f, true)
        val watcherSeconds = NumberSetting("Watcher stare duration", "Watcher stare duration (s)", 1.0f, 20.0f, 4.0f)
        val watcherCooldownSeconds = NumberSetting("Watcher alert cooldown", "Watcher alert cooldown (s)", 2.0f, 60.0f, 12.0f, true)

        val playSound = BooleanSetting("Play alert sound", true)
        val titleAlert = BooleanSetting("Show title alert", true)
        val alertVolume = NumberSetting("Alert volume", 0.0f, 2.0f, 1.0f)
        val alertPitch = NumberSetting("Alert pitch", 0.5f, 2.0f, 1.2f)

        fun all(): Array<Setting> = arrayOf(
            enabled,
            rotationCheck, ignoreRotationDeg, revertToleranceDeg, snapBackGraceMs, warnTransientRot,
            slotSwapCheck, warnTransientSlot, stopOnScreen, stopOnManualInput,
            unexpectedTpCheck, unexpectedTpBlocks, stopOnWorldChange, stopOnDeath,
            watcherAlert, watcherRadius, watcherConeDeg, watcherSeconds, watcherCooldownSeconds,
            playSound, titleAlert, alertVolume, alertPitch,
        )
    }

    companion object {
        private val TOOLTIPS: Map<String, String> = mapOf(
            "Failsafes enabled" to "Master switch for all shared Failsafe Engine checks.",
            "Server rotation check" to "Watches server-forced camera rotations. Tiny corrections below the ignore threshold are ignored; larger flips wait for the snap-back grace window before stopping.",
            "Ignore rotation below" to "Server rotations at or below this angle (e.g. 0.1 or 3 degrees) are ignored completely.",
            "Snap-back tolerance" to "How close the camera must return to the pre-flip angle to count as an instant snap-back.",
            "Snap-back grace (ms)" to "How long to wait for a rotation flip or forced slot swap to snap back before stopping the macro.",
            "Warn on snap-back rotation" to "When a large server rotation instantly flips back, keep running and emit a warning.",
            "Hotbar slot swap check" to "Watches server-forced hotbar slot changes. An instant revert warns and continues; a sustained change stops and alerts.",
            "Warn on snap-back slot" to "Emit a warning when the server swaps your hotbar slot and immediately swaps it back.",
            "Stop on menu open" to "Stop and alert immediately whenever any screen or inventory menu opens.",
            "Stop on manual key input" to "Stop cleanly when you press a physical movement or action key.",
            "Unexpected teleport check" to "Stop and alert on a server teleport that was not caused by the macro's own AOTV/Etherwarp or lobby hop.",
            "Player watching alert" to "Alerts (without stopping) when another real player steadily looks at you for the stare duration; quick glances are ignored.",
        )

        @JvmField
        val INSTANCE = FailsafeEngineModule(Carrier())
    }
}
