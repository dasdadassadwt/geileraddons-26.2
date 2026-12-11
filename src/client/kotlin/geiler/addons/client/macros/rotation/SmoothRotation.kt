package geiler.addons.client.macros.rotation

import net.minecraft.world.phys.Vec3

/** Computes the yaw/pitch that looks from one point at another. Actual turning is done by [LookControl]. */
object SmoothRotation {
    /** Below this horizontal distance the yaw toward a point is mostly noise. */
    private const val VERTICAL_FLAT_DISTANCE = 0.75

    /** At or beyond this pitch (up or down) yaw barely changes where the view points; turning it only spins the camera. */
    private const val VERTICAL_PITCH = 82.0f

    @JvmStatic
    fun lookAt(from: Vec3, to: Vec3): LookAngles {
        val dx = to.x - from.x
        val dy = to.y - from.y
        val dz = to.z - from.z
        val horizontalDistance = Math.sqrt(dx * dx + dz * dz)
        val yaw = Math.toDegrees(Math.atan2(dz, dx)).toFloat() - 90.0f
        val pitch = (-Math.toDegrees(Math.atan2(dy, horizontalDistance))).toFloat()
        return LookAngles(yaw, pitch)
    }

    /**
     * [lookAt], but a near-vertical aim keeps [currentYaw]: straight up or down, the yaw would swing in circles.
     * [pitchRule] false keeps only the exact rule (a point less than 0.75 blocks off the vertical) for aims whose yaw
     * must stay exact, such as an etherwarp's.
     */
    @JvmStatic
    @JvmOverloads
    fun lookAtKeepingYaw(from: Vec3, to: Vec3, currentYaw: Float, pitchRule: Boolean = true): LookAngles =
        lookAtKeepingYaw(to.x - from.x, to.y - from.y, to.z - from.z, currentYaw, pitchRule)

    @JvmStatic
    @JvmOverloads
    fun lookAtKeepingYaw(dx: Double, dy: Double, dz: Double, currentYaw: Float, pitchRule: Boolean = true): LookAngles {
        val horizontalDistance = Math.sqrt(dx * dx + dz * dz)
        val pitch = (-Math.toDegrees(Math.atan2(dy, horizontalDistance))).toFloat()
        val yaw = if (horizontalDistance < VERTICAL_FLAT_DISTANCE) currentYaw else Math.toDegrees(Math.atan2(dz, dx)).toFloat() - 90.0f
        return LookAngles(if (pitchRule) holdYawNearVertical(yaw, pitch, currentYaw) else yaw, pitch)
    }

    /** [yaw] unless [pitch] is near vertical, then [currentYaw]. */
    @JvmStatic
    fun holdYawNearVertical(yaw: Float, pitch: Float, currentYaw: Float): Float =
        if (Math.abs(pitch) >= VERTICAL_PITCH) currentYaw else yaw

    @JvmRecord
    data class LookAngles(val yaw: Float, val pitch: Float)
}
