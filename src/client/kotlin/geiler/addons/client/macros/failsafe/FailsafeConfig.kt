package geiler.addons.client.macros.failsafe

import java.util.Locale

/**
 * Shared configuration for the Failsafe Engine, populated every tick by
 * [geiler.addons.client.macros.module.FailsafeEngineModule] and read by macros that opt into
 * server/world/player/chat/resource safety checks.
 */
class FailsafeConfig {
    @JvmField var enabled = true

    // Rotation check (with micro-correction ignore, zero-autocorrect freeze, and post-revert pause)
    @JvmField var rotationCheck = true
    @JvmField var ignoreRotationDegrees = 3.5
    @JvmField var bigRotationDegrees = 35.0
    @JvmField var rotationRevertToleranceDegrees = 4.0
    @JvmField var snapBackGraceMillis = 250L
    @JvmField var postRevertResumeDelayMs = 250L
    @JvmField var warnOnTransientRotation = true

    // Server-forced hotbar slot swap check (with transient snap-back grace window)
    @JvmField var slotSwapCheck = true
    @JvmField var warnOnTransientSlotSwap = true

    // GUI/screen open (tick fallback + immediate packet-level container/book/sign stop)
    @JvmField var stopOnScreenOpen = true
    @JvmField var packetScreenStop = true

    // Teleport, rubberbanding, velocity, world change, bounds, death, and manual takeover
    @JvmField var unexpectedTeleportCheck = true
    @JvmField var unexpectedTeleportBlocks = 3.0
    @JvmField var expectedTeleportWindowMillis = 700L
    @JvmField var verifyExpectedTeleport = true
    @JvmField var expectedTeleportToleranceBlocks = 6.0
    @JvmField var rubberbandCheck = true
    @JvmField var rubberbandCount = 4
    @JvmField var rubberbandWindowMillis = 4_000L
    @JvmField var rubberbandStopsMacro = true
    @JvmField var velocityCheck = true
    @JvmField var velocityHorizontalThreshold = 0.55
    @JvmField var velocityUpwardThreshold = 0.65
    @JvmField var outOfBoundsGuard = true
    @JvmField var stopOnWorldChange = true
    @JvmField var stopOnDeath = true
    @JvmField var stopOnManualInput = true

    // Resource / mana dry-fire guard
    @JvmField var manaDryFireGuard = true
    @JvmField var manaPauseBelow = 60
    @JvmField var manaResumeAbove = 150
    @JvmField var manaMaxPauseMillis = 8_000L

    // Chat failsafes (server events/limbo/reboot, staff prefixes, DMs, All-Chat IGN mentions, keywords)
    @JvmField var chatServerEventsCheck = true
    @JvmField var chatStaffCheck = true
    @JvmField var chatDmCheck = true
    @JvmField var chatMentionCheck = true
    @JvmField var chatKeywordCheck = true
    @JvmField var chatKeywordStopsMacro = false
    @JvmField var chatKeywords = DEFAULT_CHAT_KEYWORDS

    // Upgraded watcher / stalker / follower / pop-in / hovering observer alerts
    @JvmField var watcherAlert = true
    @JvmField var watcherAnvilAlert = true
    @JvmField var watcherRadius = 28.0
    @JvmField var watcherConeDegrees = 18.0
    @JvmField var watcherSeconds = 4.0
    @JvmField var watcherStopSeconds = 0.0
    @JvmField var watcherCooldownSeconds = 12.0
    @JvmField var stalkerAlert = true
    @JvmField var stalkerRadius = 24.0
    @JvmField var stalkerSpotsToWarn = 2
    @JvmField var stalkerSpotsToEscalate = 3
    @JvmField var stalkerWindowSeconds = 90.0
    @JvmField var stalkerEscalation = "WARN"
    @JvmField var shadowingAlert = true
    @JvmField var popInAlert = true
    @JvmField var hoverWatcherAlert = true

    // Tiki entity & puzzle sanity guards
    @JvmField var tikiPuzzleSanityGuard = true
    @JvmField var tikiPuzzleMaxUnresponsiveClicks = 10
    @JvmField var tikiCombatSanityGuard = true
    @JvmField var stopOnTikiAnomaly = true

    // Alert delivery
    @JvmField var playAlertSound = true
    @JvmField var alertSoundId = "minecraft:block.note_block.pling"
    @JvmField var alertVolume = 1.0f
    @JvmField var alertPitch = 1.2f
    @JvmField var showTitleAlert = true

    fun normalize() {
        ignoreRotationDegrees = ignoreRotationDegrees.coerceIn(0.0, 45.0)
        bigRotationDegrees = bigRotationDegrees.coerceIn(10.0, 180.0)
        rotationRevertToleranceDegrees = rotationRevertToleranceDegrees.coerceIn(0.5, 30.0)
        snapBackGraceMillis = snapBackGraceMillis.coerceIn(50L, 2_000L)
        postRevertResumeDelayMs = postRevertResumeDelayMs.coerceIn(0L, 2_000L)
        unexpectedTeleportBlocks = unexpectedTeleportBlocks.coerceIn(1.0, 64.0)
        expectedTeleportWindowMillis = expectedTeleportWindowMillis.coerceIn(150L, 3_000L)
        expectedTeleportToleranceBlocks = expectedTeleportToleranceBlocks.coerceIn(2.0, 24.0)
        rubberbandCount = rubberbandCount.coerceIn(2, 12)
        rubberbandWindowMillis = rubberbandWindowMillis.coerceIn(1_000L, 15_000L)
        velocityHorizontalThreshold = velocityHorizontalThreshold.coerceIn(0.15, 4.0)
        velocityUpwardThreshold = velocityUpwardThreshold.coerceIn(0.20, 4.0)
        manaPauseBelow = manaPauseBelow.coerceIn(0, 1_000)
        manaResumeAbove = manaResumeAbove.coerceIn(manaPauseBelow, 5_000)
        manaMaxPauseMillis = manaMaxPauseMillis.coerceIn(2_000L, 30_000L)
        watcherRadius = watcherRadius.coerceIn(4.0, 64.0)
        watcherConeDegrees = watcherConeDegrees.coerceIn(4.0, 60.0)
        watcherSeconds = watcherSeconds.coerceIn(1.0, 30.0)
        watcherStopSeconds = watcherStopSeconds.coerceIn(0.0, 60.0)
        watcherCooldownSeconds = watcherCooldownSeconds.coerceIn(2.0, 120.0)
        stalkerRadius = stalkerRadius.coerceIn(6.0, 64.0)
        stalkerSpotsToWarn = stalkerSpotsToWarn.coerceIn(2, 8)
        stalkerSpotsToEscalate = stalkerSpotsToEscalate.coerceIn(stalkerSpotsToWarn, 10)
        stalkerWindowSeconds = stalkerWindowSeconds.coerceIn(15.0, 300.0)
        stalkerEscalation = when (stalkerEscalation.trim().uppercase(Locale.ROOT)) {
            "LOBBY_HOP", "LOBBY HOP", "HOP" -> "LOBBY_HOP"
            "STOP" -> "STOP"
            else -> "WARN"
        }
        tikiPuzzleMaxUnresponsiveClicks = tikiPuzzleMaxUnresponsiveClicks.coerceIn(4, 30)
        alertVolume = alertVolume.coerceIn(0.0f, 2.0f)
        alertPitch = alertPitch.coerceIn(0.5f, 2.0f)
    }

    companion object {
        const val DEFAULT_CHAT_KEYWORDS = "macro,bot,captcha,check,afk,hello?,you there"
        const val WATCHER_ANVIL_SOUND = "minecraft:block.anvil.land"

        private var active = FailsafeConfig()

        @JvmStatic
        fun current(): FailsafeConfig = active

        @JvmStatic
        fun use(config: FailsafeConfig) {
            active = config
        }
    }
}
