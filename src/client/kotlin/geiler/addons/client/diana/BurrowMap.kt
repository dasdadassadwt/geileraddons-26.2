package geiler.addons.client.diana

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import kotlin.math.floor

/**
 * The burrows found from particles, by block (the block under the particle). Pure state driven with plain numbers so
 * the offline checks can run it; times are milliseconds.
 */
class BurrowMap {
    class Burrow internal constructor(val x: Int, val y: Int, val z: Int) {
        /** Null until a typed particle shows: a footprint alone proves a burrow but not its kind. */
        var kind: BurrowParticles.Kind? = null
            internal set
        var lastSeenMs: Long = 0
            internal set

        fun distanceSq(px: Double, py: Double, pz: Double): Double {
            val dx = x + 0.5 - px
            val dy = y + 1.0 - py
            val dz = z + 0.5 - pz
            return dx * dx + dy * dy + dz * dz
        }
    }

    private val burrows = Long2ObjectOpenHashMap<Burrow>()
    private val removedAt = Long2LongOpenHashMap()

    fun size(): Int = burrows.size

    fun burrows(): Collection<Burrow> = burrows.values

    fun at(x: Int, y: Int, z: Int): Burrow? = burrows.get(key(x, y, z))

    /** A burrow particle at (x, y, z); true when the map changed in a way a waypoint shows. */
    fun onParticle(kind: BurrowParticles.Kind, x: Double, y: Double, z: Double, nowMs: Long): Boolean {
        val bx = floor(x).toInt()
        val by = floor(y).toInt() - 1
        val bz = floor(z).toInt()
        val key = key(bx, by, bz)
        if (removedAt.containsKey(key)) {
            if (nowMs - removedAt.get(key) <= RECENTLY_REMOVED_MS) return false
            removedAt.remove(key)
        }
        if (kind == BurrowParticles.Kind.FOOTSTEP) {
            burrows.get(key)?.lastSeenMs = nowMs
            return false
        }
        var burrow = burrows.get(key)
        var changed = false
        if (burrow == null) {
            burrow = Burrow(bx, by, bz)
            burrows.put(key, burrow)
            changed = true
        }
        burrow.lastSeenMs = nowMs
        if (kind.typed && burrow.kind != kind) {
            burrow.kind = kind
            changed = true
        }
        return changed
    }

    /** Large Smoke at (x, y, z): the burrow under it was dug or went away. */
    fun onSmoke(x: Double, y: Double, z: Double, nowMs: Long): Burrow? {
        val key = key(floor(x).toInt(), floor(y).toInt() - 1, floor(z).toInt())
        removedAt.put(key, nowMs)
        return burrows.remove(key)
    }

    /** A dig chat line with the player at (px, py, pz): removes the nearest burrow within [DIG_RANGE] blocks. */
    fun onDig(px: Double, py: Double, pz: Double): Burrow? {
        var best: Burrow? = null
        var bestSq = DIG_RANGE * DIG_RANGE
        for (b in burrows.values) {
            val d = b.distanceSq(px, py, pz)
            if (d <= bestSq) {
                best = b
                bestSq = d
            }
        }
        if (best != null) burrows.remove(key(best.x, best.y, best.z))
        return best
    }

    /** Drops burrows within particle range of the player that showed nothing for [GONE_MS]; true when any went. */
    fun expire(nowMs: Long, px: Double, py: Double, pz: Double): Boolean {
        val range = SHOWN_RANGE * SHOWN_RANGE
        return burrows.values.removeIf { nowMs - it.lastSeenMs > GONE_MS && it.distanceSq(px, py, pz) <= range }
    }

    fun clear() {
        burrows.clear()
        removedAt.clear()
    }

    companion object {
        /** A dig chat line belongs to a burrow this close to the player. */
        const val DIG_RANGE = 4.0

        /** The server shows burrow particles within this range (SBO `BurrowParticleClock.SHOWN_RANGE`). */
        const val SHOWN_RANGE = 31.0

        private const val GONE_MS = 30_000L
        private const val RECENTLY_REMOVED_MS = 1_000L

        private fun key(x: Int, y: Int, z: Int): Long =
            (x.toLong() and 0x1FFFFF shl 33) or (z.toLong() and 0x1FFFFF shl 12) or (y.toLong() and 0xFFF)
    }
}
