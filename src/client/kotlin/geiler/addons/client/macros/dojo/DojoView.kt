package geiler.addons.client.macros.dojo

import java.util.Random

/**
 * Where the Dojo Macro's view rests while it is not aiming: ahead along the walk, a little below the horizon like a player looking
 * where they go - never straight down. Swiftness looks further down, enough to see the next wool block in front of the feet.
 */
object DojoView {
    const val IDLE_PITCH_MIN = 5f
    const val IDLE_PITCH_MAX = 16f
    const val SWIFT_PITCH_MIN = 35f
    const val SWIFT_PITCH_MAX = 50f

    /** The pitch for a share [t] (0 to 1) of the range: the share is drawn now and then, so the pitch drifts a little. */
    @JvmStatic
    fun pitch(t: Float, swiftness: Boolean): Float =
        if (swiftness) SWIFT_PITCH_MIN + t * (SWIFT_PITCH_MAX - SWIFT_PITCH_MIN) else IDLE_PITCH_MIN + t * (IDLE_PITCH_MAX - IDLE_PITCH_MIN)

    @JvmStatic
    fun idlePitch(random: Random): Float = pitch(random.nextFloat(), false)

    /** How far the resting view wanders off the walk heading, in degrees, so the camera is never frozen. */
    const val YAW_WANDER = 12f

    @JvmStatic
    fun yawWander(random: Random): Float = (random.nextFloat() * 2f - 1f) * YAW_WANDER
}
