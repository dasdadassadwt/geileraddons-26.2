package geiler.addons.client.dungeon.helpers

import kotlin.jvm.JvmRecord
import kotlin.jvm.JvmStatic
import kotlin.jvm.JvmSuppressWildcards

/** Pure render gating/projection for observed TP Maze links; coordinates are already world-space. */
@JvmSuppressWildcards
class DungeonTpMazeRenderGeometry private constructor() {
    enum class PadStyle { VISITED, SINGLE_CANDIDATE, MULTIPLE_CANDIDATES, UNKNOWN }

    @JvmRecord
    data class Point(val x: Double, val y: Double, val z: Double) {
        override fun toString(): String = "Point[x=$x, y=$y, z=$z]"
    }

    @JvmRecord
    data class Segment(val from: Point?, val to: Point?) {
        override fun toString(): String = "Segment[from=$from, to=$to]"
    }

    companion object {
        /** Odin's pad colors distinguish visited pads from one or several remaining view candidates. */
        @JvmStatic
        fun padStyle(visited: Boolean, candidate: Boolean, remainingCandidates: Int): PadStyle = when {
            visited -> PadStyle.VISITED
            !candidate || remainingCandidates <= 0 -> PadStyle.UNKNOWN
            remainingCandidates == 1 -> PadStyle.SINGLE_CANDIDATE
            else -> PadStyle.MULTIPLE_CANDIDATES
        }

        /** Only the confirmed single route is drawn through walls; hints and visited pads stay occluded. */
        @JvmStatic
        fun depthTested(style: PadStyle?): Boolean = style != PadStyle.SINGLE_CANDIDATE

        /** The cyan camera-to-pad hint remains occluded; only the green single-candidate pad is through-wall. */
        @JvmStatic
        fun tracerDepthTested(): Boolean = true

        /** Keeps the camera endpoint on its view ray; the caller supplies the portal target height. */
        @JvmStatic
        fun cameraToPadTracer(from: DungeonTpMazeRules.Position?, to: DungeonTpMazeRules.Position?): Segment? {
            if (from == null || to == null || !from.finite() || !to.finite()) return null
            return Segment(Point(from.x, from.y, from.z), Point(to.x, to.y, to.z))
        }
    }
}
