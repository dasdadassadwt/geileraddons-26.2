package geiler.addons.client.macros.dojo

import geiler.addons.client.dojo.DojoRules
import net.minecraft.util.Mth
import net.minecraft.world.phys.Vec3
import kotlin.math.abs

/**
 * Stops the Dojo Macro when the server moves or turns the player: a position packet that moved the player more than
 * [MOVE_BLOCKS] or turned the view more than [TURN_DEGREES]. The first seconds of a test are exempt, as the arena teleport
 * and cage set the player's place there.
 */
object DojoFailsafe {
    const val MOVE_BLOCKS = 1.0
    const val TURN_DEGREES = 1.0
    const val GRACE_MS = 3_000L

    /**
     * Whether a server move counts for the failsafe: only while the [running] test is still the [current] one in a [live] arena.
     * After CHALLENGE FAILED the server teleports the player out before the macro's next tick; that is the end of the test.
     */
    @JvmStatic
    fun applies(running: DojoRules.Test, current: DojoRules.Test, live: Boolean): Boolean = live && running == current

    /** Whether a stop for [reason] also switches the module off; otherwise the same test would begin again on the next tick. */
    @JvmStatic
    fun switchesOff(reason: String): Boolean =
        reason.startsWith("failsafe") || reason.startsWith("player input") || reason == "world change" || reason == "left the Crimson Isle"

    /** "teleport", "rotation" or null. */
    @JvmStatic
    fun trip(before: Vec3, after: Vec3, yawBefore: Float, yawAfter: Float, pitchBefore: Float, pitchAfter: Float, grace: Boolean): String? {
        if (grace) return null
        if (before.distanceTo(after) > MOVE_BLOCKS) return "teleport"
        if (abs(Mth.wrapDegrees(yawAfter - yawBefore)) > TURN_DEGREES || abs(pitchAfter - pitchBefore) > TURN_DEGREES) return "rotation"
        return null
    }
}
