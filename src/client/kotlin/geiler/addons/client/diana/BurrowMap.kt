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

        /** When its mob was dug out, -1 before: it then waits for the second click. */
        internal var mobDugAtMs = -1L
        val clickAgain: Boolean get() = mobDugAtMs >= 0

        fun distanceSq(px: Double, py: Double, pz: Double): Double {
            val dx = x + 0.5 - px
            val dy = y + 1.0 - py
            val dz = z + 0.5 - pz
            return dx * dx + dy * dy + dz * dz
        }
    }

    private val burrows = Long2ObjectOpenHashMap<Burrow>()
    private val removedAt = Long2LongOpenHashMap()

    private var smoked: Burrow? = null
    private var smokedAtMs = 0L

    /** Particles folded into a burrow one block off, for diagnostics. */
    var merged = 0
        private set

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
        var burrow = burrows.get(key) ?: neighbour(bx, by, bz)?.also { merged++ }
        if (kind == BurrowParticles.Kind.FOOTSTEP) {
            burrow?.lastSeenMs = nowMs
            return false
        }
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

    private fun neighbour(x: Int, y: Int, z: Int): Burrow? {
        for (dx in -1..1) for (dy in -1..1) for (dz in -1..1) burrows.get(key(x + dx, y + dy, z + dz))?.let { return it }
        return null
    }

    /** Large Smoke at (x, y, z): the burrow under it was dug or went away. The smoke of its mob spawning is not that. */
    fun onSmoke(x: Double, y: Double, z: Double, nowMs: Long): Burrow? {
        val key = key(floor(x).toInt(), floor(y).toInt() - 1, floor(z).toInt())
        val burrow = burrows.get(key)
        if (burrow != null && burrow.clickAgain && nowMs - burrow.mobDugAtMs <= MOB_SPAWN_MS) return null
        removedAt.put(key, nowMs)
        if (burrow != null) {
            burrows.remove(key)
            smoked = burrow
            smokedAtMs = nowMs
        }
        return burrow
    }

    /**
     * A dig chat line with the player at (px, py, pz): removes the nearest burrow within [DIG_RANGE] blocks. With
     * [mobDug] it stays for the second click, taken back if its smoke came before the line.
     */
    fun onDig(px: Double, py: Double, pz: Double, mobDug: Boolean, nowMs: Long): Burrow? {
        val back = smoked?.takeIf { mobDug && nowMs - smokedAtMs <= MOB_SPAWN_MS && it.distanceSq(px, py, pz) <= DIG_RANGE * DIG_RANGE }
        if (back != null) {
            val key = key(back.x, back.y, back.z)
            removedAt.remove(key)
            burrows.put(key, back)
            smoked = null
        }
        var best: Burrow? = back
        var bestSq = DIG_RANGE * DIG_RANGE
        if (back == null) for (b in burrows.values) {
            val d = b.distanceSq(px, py, pz)
            if (d <= bestSq) {
                best = b
                bestSq = d
            }
        }
        if (best == null) return null
        if (mobDug && !best.clickAgain) {
            best.mobDugAtMs = nowMs
            best.lastSeenMs = nowMs
        } else burrows.remove(key(best.x, best.y, best.z))
        return best
    }

    /**
     * Drops burrows within particle range of the player that showed nothing for [GONE_MS]; true when any went. Particles
     * only come with a spade in hand, so without one the clock restarts instead.
     */
    fun expire(nowMs: Long, px: Double, py: Double, pz: Double, holdingSpade: Boolean): Boolean {
        val range = SHOWN_RANGE * SHOWN_RANGE
        if (!holdingSpade) {
            for (b in burrows.values) if (b.distanceSq(px, py, pz) <= range) b.lastSeenMs = nowMs
            return false
        }
        return burrows.values.removeIf { nowMs - it.lastSeenMs > (if (it.clickAgain) MOB_KEEP_MS else GONE_MS) && it.distanceSq(px, py, pz) <= range }
    }

    fun clear() {
        burrows.clear()
        removedAt.clear()
        smoked = null
    }

    companion object {
        /** A dig chat line belongs to a burrow this close to the player. */
        const val DIG_RANGE = 4.0

        /** The server shows burrow particles within this range (SBO `BurrowParticleClock.SHOWN_RANGE`). */
        const val SHOWN_RANGE = 31.0

        private const val GONE_MS = 30_000L
        private const val MOB_KEEP_MS = 5 * 60_000L

        /** Smoke this close to the mob's dig line belongs to the spawn. */
        private const val MOB_SPAWN_MS = 2_000L
        private const val RECENTLY_REMOVED_MS = 1_000L

        private fun key(x: Int, y: Int, z: Int): Long =
            (x.toLong() and 0x1FFFFF shl 33) or (z.toLong() and 0x1FFFFF shl 12) or (y.toLong() and 0xFFF)
    }
}
