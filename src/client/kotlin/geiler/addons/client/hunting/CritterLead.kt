package geiler.addons.client.hunting

import net.minecraft.world.phys.Vec3

/**
 * Where a critter will be relative to now, as one point every [STRIDE] ticks. A fresh guess is made each tick from
 * positions that hop, turn and stutter, so on its own it jumps about; [towards] moves the shown lead a share of the
 * way instead, which cancels the jitter and still follows a real change within a few ticks.
 */
class CritterLead(private val points: List<Vec3>) {
    fun at(ticks: Double): Vec3 {
        val position = (ticks / STRIDE).coerceIn(0.0, points.lastIndex.toDouble())
        val index = position.toInt()
        return points[index].lerp(points[minOf(index + 1, points.lastIndex)], position - index)
    }

    fun towards(next: CritterLead, share: Double): CritterLead =
        CritterLead(List(maxOf(points.size, next.points.size)) {
            val ticks = it * STRIDE.toDouble()
            at(ticks).lerp(next.at(ticks), share)
        })

    companion object {
        const val STRIDE = 4

        @JvmField
        val STILL = CritterLead(listOf(Vec3.ZERO))
    }
}
