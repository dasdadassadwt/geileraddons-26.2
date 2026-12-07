package geiler.addons.client.slayer

/**
 * Which mob body a name stand belongs to. Re-picking the nearest body every scan let a mob walking past the boss take
 * its label (and its box, attunement and health bar). Now a pairing sticks while its body stays a candidate, and a new
 * one prefers the body spawned just before the stand (Hypixel spawns a mob, then its name stands) over a nearer one.
 */
object SlayerPairingRules {
    /** How far below the stand's entity id the mob's own id may be. */
    const val MAX_ID_GAP = 3

    /** A body that passed the caller's type and radius filter; [distanceSq] is from `Nameplates.labelDistanceSqr`. */
    class Candidate(val id: Int, val distanceSq: Double)

    /** The body id for the stand [labelId], given last scan's body [previous] (-1 for none); -1 when nothing fits. */
    @JvmStatic
    fun pick(labelId: Int, previous: Int, candidates: List<Candidate>): Int {
        if (candidates.isEmpty()) return -1
        if (previous >= 0 && candidates.any { it.id == previous }) return previous
        val adjacent = candidates.filter { labelId - it.id in 1..MAX_ID_GAP }.maxByOrNull { it.id }
        if (adjacent != null) return adjacent.id
        return candidates.minBy { it.distanceSq }.id
    }
}
