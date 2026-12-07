package geiler.addons.client.macros.failsafe

/**
 * Shared configuration for the Failsafe Engine, populated every tick by [geiler.addons.client.macros.module.FailsafeEngineModule]
 * and read by macros that opt into server/world/player safety checks.
 */
class FailsafeConfig {
    @JvmField var enabled = true

    // Rotation check (with micro-correction ignore and transient snap-back grace window)
    @JvmField var rotationCheck = true
    @JvmField var ignoreRotationDegrees = 3.5
    @JvmField var rotationRevertToleranceDegrees = 4.0
    @JvmField var snapBackGraceMillis = 250L
    @JvmField var warnOnTransientRotation = true

    // Server-forced hotbar slot swap check (with transient snap-back grace window)
    @JvmField var slotSwapCheck = true
    @JvmField var warnOnTransientSlotSwap = true

    // GUI/screen open, unexpected server teleport, world change, death, and manual takeover
    @JvmField var stopOnScreenOpen = true
    @JvmField var unexpectedTeleportCheck = true
    @JvmField var unexpectedTeleportBlocks = 3.0
    @JvmField var expectedTeleportWindowMillis = 700L
    @JvmField var stopOnWorldChange = true
    @JvmField var stopOnDeath = true
    @JvmField var stopOnManualInput = true

    // Spectator / player staring alert (sustained gaze only; glances reset)
    @JvmField var watcherAlert = true
    @JvmField var watcherRadius = 28.0
    @JvmField var watcherConeDegrees = 18.0
    @JvmField var watcherSeconds = 4.0
    @JvmField var watcherCooldownSeconds = 12.0

    // Alert delivery
    @JvmField var playAlertSound = true
    @JvmField var alertSoundId = "minecraft:block.note_block.pling"
    @JvmField var alertVolume = 1.0f
    @JvmField var alertPitch = 1.2f
    @JvmField var showTitleAlert = true

    fun normalize() {
        ignoreRotationDegrees = ignoreRotationDegrees.coerceIn(0.0, 45.0)
        rotationRevertToleranceDegrees = rotationRevertToleranceDegrees.coerceIn(0.5, 30.0)
        snapBackGraceMillis = snapBackGraceMillis.coerceIn(50L, 2_000L)
        unexpectedTeleportBlocks = unexpectedTeleportBlocks.coerceIn(1.0, 64.0)
        expectedTeleportWindowMillis = expectedTeleportWindowMillis.coerceIn(150L, 3_000L)
        watcherRadius = watcherRadius.coerceIn(4.0, 64.0)
        watcherConeDegrees = watcherConeDegrees.coerceIn(4.0, 60.0)
        watcherSeconds = watcherSeconds.coerceIn(1.0, 30.0)
        watcherCooldownSeconds = watcherCooldownSeconds.coerceIn(2.0, 120.0)
        alertVolume = alertVolume.coerceIn(0.0f, 2.0f)
        alertPitch = alertPitch.coerceIn(0.5f, 2.0f)
    }

    companion object {
        private var active = FailsafeConfig()

        @JvmStatic
        fun current(): FailsafeConfig = active

        @JvmStatic
        fun use(config: FailsafeConfig) {
            active = config
        }
    }
}
