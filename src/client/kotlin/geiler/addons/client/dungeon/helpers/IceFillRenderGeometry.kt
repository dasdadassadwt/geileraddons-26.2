package geiler.addons.client.dungeon.helpers

import kotlin.jvm.JvmRecord
import kotlin.jvm.JvmSuppressWildcards

/** World-space point for the observed Ice Fill path. */
@JvmSuppressWildcards
class IceFillRenderGeometry private constructor() {
    @JvmRecord
    data class Point(val x: Double, val y: Double, val z: Double) {
        override fun toString(): String = "Point[x=$x, y=$y, z=$z]"
    }
}
