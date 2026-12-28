package geiler.addons.client.hunting

import net.minecraft.world.phys.Vec2
import net.minecraft.world.phys.Vec3

/**
 * Where a world position lies on `safari_map.png`. The picture is a screenshot taken straight down with Freecam, so it
 * has perspective: higher things sit further from the middle. Projecting through the same camera puts a marker exactly
 * on the spot it belongs to, which a flat scale could not.
 */
object SafariMapPicture {
    /** Compass direction that points up on the picture. */
    const val UP_YAW = -88.24f

    /** The camera's pose, from the Freecam log of that screenshot (yaw -88.24, pitch 88.56, 110 degree view). */
    private val CAMERA = Vec3(-54.77, 191.11, 3.52)
    private val RIGHT = Vec3(-0.030713, 0.0, 0.999528)
    private val UP = Vec3(0.999213, 0.025130, 0.030703)
    private val FORWARD = Vec3(0.025118, -0.999684, 0.000772)

    /** Focal length and the camera's centre, in widths of the cropped picture. */
    private const val FOCAL = 0.413414
    private const val CENTRE_U = 0.436667
    private const val CENTRE_V = 0.577083
    private const val MIN_DEPTH = 20.0

    /** Picture coordinates from 0 (left, top) to 1; outside that range is off the picture. */
    @JvmStatic
    fun at(x: Double, y: Double, z: Double): Vec2 {
        val offset = Vec3(x, y, z).subtract(CAMERA)
        val depth = maxOf(offset.dot(FORWARD), MIN_DEPTH)
        return Vec2(
            (CENTRE_U + FOCAL * offset.dot(RIGHT) / depth).toFloat(),
            (CENTRE_V - FOCAL * offset.dot(UP) / depth).toFloat(),
        )
    }
}
