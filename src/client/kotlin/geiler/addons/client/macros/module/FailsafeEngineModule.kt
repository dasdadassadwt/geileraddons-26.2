package geiler.addons.client.macros.module

import geiler.addons.client.macros.failsafe.FailsafeConfig
import geiler.addons.client.macros.failsafe.MacroFailsafeHub
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.Setting
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.module.TextSetting

/**
 * Shared Failsafe Engine settings module under Macros -> Engine (always active, like Rotation Engine).
 * Copies all thresholds into [FailsafeConfig.current] every tick so Tiki Macro and future macros share one failsafe core.
 */
class FailsafeEngineModule private constructor(private val c: Carrier) : Module(
    "Failsafe Engine",
    "Shared safety checks for macros: zero-autocorrect rotation freeze, verified teleports, rubberband and velocity guards, packet-level menu stops, mana dry-fire pause, chat/DM/staff triggers, upgraded watcher/stalker alerts, and Tiki sanity guards.",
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
            SettingGroup(
                "Rotation",
                c.rotationCheck, c.ignoreRotationDeg, c.bigRotationDeg, c.revertToleranceDeg,
                c.snapBackGraceMs, c.postRevertPauseMs, c.warnTransientRot,
            ),
            SettingGroup(
                "Movement & Physics",
                c.unexpectedTpCheck, c.unexpectedTpBlocks, c.verifyExpectedTp, c.expectedTpToleranceBlocks,
                c.rubberbandCheck, c.rubberbandCount, c.rubberbandStopsMacro,
                c.velocityCheck, c.velocityHoriz, c.velocityUp,
                c.outOfBoundsGuard, c.stopOnWorldChange, c.stopOnDeath,
            ),
            SettingGroup(
                "Hotbar & Menus",
                c.slotSwapCheck, c.warnTransientSlot, c.packetScreenStop, c.stopOnScreen, c.stopOnManualInput,
            ),
            SettingGroup(
                "Resources & Chat",
                c.manaDryFireGuard, c.manaPauseBelow, c.manaResumeAbove, c.manaMaxPauseMs,
                c.chatServerEventsCheck, c.chatStaffCheck, c.chatDmCheck, c.chatMentionCheck,
                c.chatKeywordCheck, c.chatKeywordStopsMacro, c.chatKeywords,
            ),
            SettingGroup(
                "Watchers & Stalkers",
                c.watcherAlert, c.watcherAnvilAlert, c.watcherRadius, c.watcherConeDeg,
                c.watcherSeconds, c.watcherStopSeconds, c.watcherCooldownSeconds,
                c.stalkerAlert, c.stalkerRadius, c.stalkerEscalation,
                c.shadowingAlert, c.popInAlert, c.hoverWatcherAlert,
            ),
            SettingGroup(
                "Tiki Sanity",
                c.tikiPuzzleSanityGuard, c.tikiPuzzleMaxClicks, c.tikiCombatSanityGuard, c.stopOnTikiAnomaly,
            ),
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
        f.bigRotationDegrees = c.bigRotationDeg.value().toDouble()
        f.rotationRevertToleranceDegrees = c.revertToleranceDeg.value().toDouble()
        f.snapBackGraceMillis = c.snapBackGraceMs.value().toLong()
        f.postRevertResumeDelayMs = c.postRevertPauseMs.value().toLong()
        f.warnOnTransientRotation = c.warnTransientRot.rawValue()

        f.unexpectedTeleportCheck = c.unexpectedTpCheck.rawValue()
        f.unexpectedTeleportBlocks = c.unexpectedTpBlocks.value().toDouble()
        f.verifyExpectedTeleport = c.verifyExpectedTp.rawValue()
        f.expectedTeleportToleranceBlocks = c.expectedTpToleranceBlocks.value().toDouble()
        f.rubberbandCheck = c.rubberbandCheck.rawValue()
        f.rubberbandCount = c.rubberbandCount.value().toInt()
        f.rubberbandStopsMacro = c.rubberbandStopsMacro.rawValue()
        f.velocityCheck = c.velocityCheck.rawValue()
        f.velocityHorizontalThreshold = c.velocityHoriz.value().toDouble()
        f.velocityUpwardThreshold = c.velocityUp.value().toDouble()
        f.outOfBoundsGuard = c.outOfBoundsGuard.rawValue()
        f.stopOnWorldChange = c.stopOnWorldChange.rawValue()
        f.stopOnDeath = c.stopOnDeath.rawValue()

        f.slotSwapCheck = c.slotSwapCheck.rawValue()
        f.warnOnTransientSlotSwap = c.warnTransientSlot.rawValue()
        f.packetScreenStop = c.packetScreenStop.rawValue()
        f.stopOnScreenOpen = c.stopOnScreen.rawValue()
        f.stopOnManualInput = c.stopOnManualInput.rawValue()

        f.manaDryFireGuard = c.manaDryFireGuard.rawValue()
        f.manaPauseBelow = c.manaPauseBelow.value().toInt()
        f.manaResumeAbove = c.manaResumeAbove.value().toInt()
        f.manaMaxPauseMillis = c.manaMaxPauseMs.value().toLong()
        f.chatServerEventsCheck = c.chatServerEventsCheck.rawValue()
        f.chatStaffCheck = c.chatStaffCheck.rawValue()
        f.chatDmCheck = c.chatDmCheck.rawValue()
        f.chatMentionCheck = c.chatMentionCheck.rawValue()
        f.chatKeywordCheck = c.chatKeywordCheck.rawValue()
        f.chatKeywordStopsMacro = c.chatKeywordStopsMacro.rawValue()
        f.chatKeywords = c.chatKeywords.value()

        f.watcherAlert = c.watcherAlert.rawValue()
        f.watcherAnvilAlert = c.watcherAnvilAlert.rawValue()
        f.watcherRadius = c.watcherRadius.value().toDouble()
        f.watcherConeDegrees = c.watcherConeDeg.value().toDouble()
        f.watcherSeconds = c.watcherSeconds.value().toDouble()
        f.watcherStopSeconds = c.watcherStopSeconds.value().toDouble()
        f.watcherCooldownSeconds = c.watcherCooldownSeconds.value().toDouble()
        f.stalkerAlert = c.stalkerAlert.rawValue()
        f.stalkerRadius = c.stalkerRadius.value().toDouble()
        f.stalkerEscalation = c.stalkerEscalation.value()
        f.shadowingAlert = c.shadowingAlert.rawValue()
        f.popInAlert = c.popInAlert.rawValue()
        f.hoverWatcherAlert = c.hoverWatcherAlert.rawValue()

        f.tikiPuzzleSanityGuard = c.tikiPuzzleSanityGuard.rawValue()
        f.tikiPuzzleMaxUnresponsiveClicks = c.tikiPuzzleMaxClicks.value().toInt()
        f.tikiCombatSanityGuard = c.tikiCombatSanityGuard.rawValue()
        f.stopOnTikiAnomaly = c.stopOnTikiAnomaly.rawValue()

        f.playAlertSound = c.playSound.rawValue()
        f.showTitleAlert = c.titleAlert.rawValue()
        f.alertVolume = c.alertVolume.value()
        f.alertPitch = c.alertPitch.value()
        f.normalize()
    }

    private fun summary(): String =
        "enabled=${config.enabled} rot=${config.rotationCheck}(ignore<=${config.ignoreRotationDegrees}deg big>=${config.bigRotationDegrees}deg grace=${config.snapBackGraceMillis}ms pause=${config.postRevertResumeDelayMs}ms) " +
            "tp=${config.unexpectedTeleportCheck}(>${config.unexpectedTeleportBlocks}m verify=${config.verifyExpectedTeleport}) rb=${config.rubberbandCheck}(${config.rubberbandCount}) vel=${config.velocityCheck} " +
            "pktMenu=${config.packetScreenStop} mana=${config.manaDryFireGuard} chat=(srv=${config.chatServerEventsCheck},staff=${config.chatStaffCheck},dm=${config.chatDmCheck},ign=${config.chatMentionCheck}) " +
            "watcher=${config.watcherAlert}(anvil=${config.watcherAnvilAlert} stalker=${config.stalkerAlert}/${config.stalkerEscalation})"

    private class Carrier {
        val enabled = BooleanSetting("Failsafes enabled", true)

        // Rotation
        val rotationCheck = BooleanSetting("Server rotation check", true)
        val ignoreRotationDeg = NumberSetting("Ignore rotation below", "Ignore rotation below (deg)", 0.0f, 20.0f, 3.5f)
        val bigRotationDeg = NumberSetting("Big rotation freeze (deg)", 10.0f, 180.0f, 35.0f, true)
        val revertToleranceDeg = NumberSetting("Snap-back tolerance", "Snap-back tolerance (deg)", 0.5f, 15.0f, 4.0f)
        val snapBackGraceMs = NumberSetting("Snap-back grace (ms)", 50.0f, 1500.0f, 250.0f, true)
        val postRevertPauseMs = NumberSetting("Post-revert resume pause (ms)", 0.0f, 1000.0f, 250.0f, true)
        val warnTransientRot = BooleanSetting("Warn on snap-back rotation", true)

        // Movement & Physics
        val unexpectedTpCheck = BooleanSetting("Unexpected teleport check", true)
        val unexpectedTpBlocks = NumberSetting("Unexpected teleport (blocks)", 1.0f, 32.0f, 3.0f)
        val verifyExpectedTp = BooleanSetting("Verify expected TP destination", true)
        val expectedTpToleranceBlocks = NumberSetting("Expected TP tolerance (blocks)", 2.0f, 16.0f, 6.0f)
        val rubberbandCheck = BooleanSetting("Rubberband storm check", true)
        val rubberbandCount = NumberSetting("Rubberband trigger count", 2.0f, 10.0f, 4.0f, true)
        val rubberbandStopsMacro = BooleanSetting("Rubberband storm stops macro", true)
        val velocityCheck = BooleanSetting("Unexpected velocity check", true)
        val velocityHoriz = NumberSetting("Velocity horizontal threshold", 0.2f, 2.0f, 0.55f)
        val velocityUp = NumberSetting("Velocity upward threshold", 0.25f, 2.0f, 0.65f)
        val outOfBoundsGuard = BooleanSetting("Out-of-bounds guard", true)
        val stopOnWorldChange = BooleanSetting("Stop on unexpected world change", true)
        val stopOnDeath = BooleanSetting("Stop on death", true)

        // Hotbar & Menus
        val slotSwapCheck = BooleanSetting("Hotbar slot swap check", true)
        val warnTransientSlot = BooleanSetting("Warn on snap-back slot", true)
        val packetScreenStop = BooleanSetting("Packet-level screen/book/sign stop", true)
        val stopOnScreen = BooleanSetting("Stop on menu open", true)
        val stopOnManualInput = BooleanSetting("Stop on manual key input", true)

        // Resources & Chat
        val manaDryFireGuard = BooleanSetting("Mana dry-fire pause", true)
        val manaPauseBelow = NumberSetting("Pause mana below", 0.0f, 400.0f, 60.0f, true)
        val manaResumeAbove = NumberSetting("Resume mana above", 20.0f, 800.0f, 150.0f, true)
        val manaMaxPauseMs = NumberSetting("Mana max pause (ms)", 2000.0f, 20000.0f, 8000.0f, true)
        val chatServerEventsCheck = BooleanSetting("Limbo/Evacuate stop & Reboot hop", true)
        val chatStaffCheck = BooleanSetting("Staff prefix stop", true)
        val chatDmCheck = BooleanSetting("Chat DM monitor", true)
        val chatMentionCheck = BooleanSetting("Chat IGN mention (All Chat)", true)
        val chatKeywordCheck = BooleanSetting("Suspicious chat keywords", true)
        val chatKeywordStopsMacro = BooleanSetting("Suspicious keyword stops macro", false)
        val chatKeywords = TextSetting("Chat keyword list", FailsafeConfig.DEFAULT_CHAT_KEYWORDS, 200)

        // Watchers & Stalkers
        val watcherAlert = BooleanSetting("Player watching alert", true)
        val watcherAnvilAlert = BooleanSetting("Watcher anvil sound + title", true)
        val watcherRadius = NumberSetting("Watcher radius", "Watcher radius (blocks)", 6.0f, 64.0f, 28.0f, true)
        val watcherConeDeg = NumberSetting("Watcher look cone", "Watcher look cone (deg)", 5.0f, 45.0f, 18.0f, true)
        val watcherSeconds = NumberSetting("Watcher stare duration", "Watcher stare duration (s)", 1.0f, 20.0f, 4.0f)
        val watcherStopSeconds = NumberSetting("Prolonged stare escalate (s)", 0.0f, 30.0f, 0.0f)
        val watcherCooldownSeconds = NumberSetting("Watcher alert cooldown", "Watcher alert cooldown (s)", 2.0f, 60.0f, 12.0f, true)
        val stalkerAlert = BooleanSetting("Multi-spot follower alert", true)
        val stalkerRadius = NumberSetting("Follower spot radius (blocks)", 8.0f, 48.0f, 24.0f, true)
        val stalkerEscalation = ChoiceSetting(
            "Stalker escalation",
            "WARN",
            mapOf("WARN" to "Warn", "LOBBY_HOP" to "Lobby Hop", "STOP" to "Stop"),
            "WARN",
            "LOBBY_HOP",
            "STOP",
        )
        val shadowingAlert = BooleanSetting("Trajectory shadowing alert", true)
        val popInAlert = BooleanSetting("Sudden pop-in alert", true)
        val hoverWatcherAlert = BooleanSetting("Hovering observer alert", true)

        // Tiki Sanity
        val tikiPuzzleSanityGuard = BooleanSetting("Puzzle unresponsive skull guard", true)
        val tikiPuzzleMaxClicks = NumberSetting("Puzzle max unresponsive clicks", 5.0f, 20.0f, 10.0f, true)
        val tikiCombatSanityGuard = BooleanSetting("Combat entity anomaly guard", true)
        val stopOnTikiAnomaly = BooleanSetting("Stop on Tiki combat anomaly", true)

        // Alerts
        val playSound = BooleanSetting("Play alert sound", true)
        val titleAlert = BooleanSetting("Show title alert", true)
        val alertVolume = NumberSetting("Alert volume", 0.0f, 2.0f, 1.0f)
        val alertPitch = NumberSetting("Alert pitch", 0.5f, 2.0f, 1.2f)

        fun all(): Array<Setting> = arrayOf(
            enabled,
            rotationCheck, ignoreRotationDeg, bigRotationDeg, revertToleranceDeg, snapBackGraceMs, postRevertPauseMs, warnTransientRot,
            unexpectedTpCheck, unexpectedTpBlocks, verifyExpectedTp, expectedTpToleranceBlocks,
            rubberbandCheck, rubberbandCount, rubberbandStopsMacro,
            velocityCheck, velocityHoriz, velocityUp, outOfBoundsGuard, stopOnWorldChange, stopOnDeath,
            slotSwapCheck, warnTransientSlot, packetScreenStop, stopOnScreen, stopOnManualInput,
            manaDryFireGuard, manaPauseBelow, manaResumeAbove, manaMaxPauseMs,
            chatServerEventsCheck, chatStaffCheck, chatDmCheck, chatMentionCheck, chatKeywordCheck, chatKeywordStopsMacro, chatKeywords,
            watcherAlert, watcherAnvilAlert, watcherRadius, watcherConeDeg, watcherSeconds, watcherStopSeconds, watcherCooldownSeconds,
            stalkerAlert, stalkerRadius, stalkerEscalation, shadowingAlert, popInAlert, hoverWatcherAlert,
            tikiPuzzleSanityGuard, tikiPuzzleMaxClicks, tikiCombatSanityGuard, stopOnTikiAnomaly,
            playSound, titleAlert, alertVolume, alertPitch,
        )
    }

    companion object {
        private val TOOLTIPS: Map<String, String> = mapOf(
            "Failsafes enabled" to "Master switch for all shared Failsafe Engine checks.",
            "Server rotation check" to "Immediately freezes camera & inputs on unexpected server rotations (zero autocorrect); stops if the server does not snap back within the grace window.",
            "Ignore rotation below" to "Server rotations at or below this angle (e.g. 0.1 or 3 degrees) are ignored completely.",
            "Big rotation freeze (deg)" to "Angle threshold considered a major forced rotation event.",
            "Snap-back tolerance" to "How close a subsequent server packet must return to the pre-flip angle to count as a transient snap-back.",
            "Snap-back grace (ms)" to "How long to wait for a server snap-back packet before stopping the macro.",
            "Post-revert resume pause (ms)" to "Humanized reaction pause kept after a transient snap-back before look & movement resume.",
            "Warn on snap-back rotation" to "When a server rotation snaps back via server packet, emit a warning and resume after the pause.",
            "Verify expected TP destination" to "Checks that AOTV/Etherwarp landings match the aimed target/ray instead of blindly accepting any teleport inside the click window.",
            "Rubberband storm check" to "Detects repeated small server position pullbacks (0.35m..TP threshold) within 4 seconds.",
            "Unexpected velocity check" to "Stops on unexpected server knockback/launch outside active combat, recent damage, and warps.",
            "Out-of-bounds guard" to "Stops if moved outside Torrhus Canyon bounds or past hard Y limits (Y < 85 or Y > 225).",
            "Hotbar slot swap check" to "Watches server-forced hotbar slot changes. An instant server revert warns and continues; a sustained change stops.",
            "Warn on snap-back slot" to "Emit a warning when the server swaps your hotbar slot and immediately swaps it back.",
            "Packet-level screen/book/sign stop" to "Immediately freezes and stops on server container, book, or sign-editor packets (never suppressed by warp grace).",
            "Stop on menu open" to "Fallback tick check that stops whenever any screen or inventory menu opens.",
            "Stop on manual key input" to "Stop cleanly when you press a physical movement or action key.",
            "Unexpected teleport check" to "Stop and alert on a server teleport that was not caused by the macro's own AOTV/Etherwarp or lobby hop.",
            "Mana dry-fire pause" to "Pauses travel clicks when mana/soulflow runs dry, resumes on recovery, or stops if depleted past max pause.",
            "Limbo/Evacuate stop & Reboot hop" to "Stops on Limbo/kick/evacuation/unexpected transfer and smoothly lobby-hops on Scheduled Reboot / Game Update.",
            "Staff prefix stop" to "Stops immediately if a Hypixel staff tag ([ADMIN], [GM], [MOD], [HELPER], [OWNER], [STAFF]) appears in chat.",
            "Chat DM monitor" to "Stops immediately on incoming whispers (From ...:); outgoing To ...: messages are ignored.",
            "Chat IGN mention (All Chat)" to "Stops if another player mentions your IGN in public All Chat (ignores Party/Guild/Co-op/Officer, own chat, and system lines).",
            "Suspicious chat keywords" to "Alerts (or stops if toggled) when another player uses suspicious words in public All Chat.",
            "Player watching alert" to "Alerts (without stopping) when another real player steadily stares at you; quick glances are ignored.",
            "Watcher anvil sound + title" to "Uses the unmistakable anvil sound + prominent Title banner for all watcher/stalker/pop-in/hover alerts.",
            "Multi-spot follower alert" to "Alerts with anvil + title when the same player follows you across 2+ distinct spots (>= 18m apart).",
            "Stalker escalation" to "Action taken if the same player keeps stalking across 3+ spots (or prolonged stare if enabled).",
            "Trajectory shadowing alert" to "Alerts when a player moves with you within 20m while you travel >= 25m over >= 12s (ignores AFK bystanders).",
            "Sudden pop-in alert" to "Alerts if a player suddenly appears within 10m without approaching from > 15m (ignores spawn & world load).",
            "Hovering observer alert" to "Alerts if a nearby player hovers >= 2.5m above ground with near-zero vertical velocity for >= 3s.",
            "Puzzle unresponsive skull guard" to "Aborts and warns (stops on 2nd hit in 60s) if 10+ puzzle clicks produce zero skull state change.",
            "Combat entity anomaly guard" to "Detects invincible zero-damage Tikis, sudden >12m entity teleports, or abnormal max HP.",
        )

        @JvmField
        val INSTANCE = FailsafeEngineModule(Carrier())
    }
}
