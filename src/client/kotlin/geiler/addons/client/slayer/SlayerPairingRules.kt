package geiler.addons.client.slayer

/**
 * Which mob body a name stand belongs to. Hypixel spawns a mob, then its name stands, so the body spawned just before
 * the stand is its own: that pairing is permanent, even while the body is out of reach or already dead (re-picking let
 * a dying boss's label box a bystander for as long as the bystander lived). Without such a body the pairing is a guess
 * from position and size, kept while its body stays a candidate and dropped as soon as the real one shows up.
 */
object SlayerPairingRules {
    /** How far below the stand's entity id the mob's own id may be. */
    const val MAX_ID_GAP = 3

    /**
     * A body that passed the caller's type and radius filter; [distanceSq] is from `Nameplates.labelDistanceSqr`.
     * A caller whose target outgrows the mobs around it passes its hitbox [size].
     */
    class Candidate(val id: Int, val distanceSq: Double, val size: Double) {
        constructor(id: Int, distanceSq: Double) : this(id, distanceSq, 0.0)
    }

    /** Whether [bodyId] is the mob spawned just before the stand [labelId]. */
    @JvmStatic
    fun adjacent(labelId: Int, bodyId: Int): Boolean = labelId - bodyId in 1..MAX_ID_GAP

    /** The body id for the stand [labelId], given last scan's body [previous] (-1 for none); -1 when nothing fits. */
    @JvmStatic
    fun pick(labelId: Int, previous: Int, candidates: List<Candidate>): Int {
        if (previous >= 0 && adjacent(labelId, previous)) return previous
        val own = candidates.filter { adjacent(labelId, it.id) }.maxByOrNull { it.id }
        if (own != null) return own.id
        if (previous >= 0 && candidates.any { it.id == previous }) return previous
        return candidates.minWithOrNull(compareByDescending<Candidate> { it.size }.thenBy { it.distanceSq })?.id ?: -1
    }

    /**
     * Mobs that hiding leaves drawn: what they draw is a boss effect, not a body. A Guardian draws the damage-area beam,
     * and an invisible mob draws only what hangs off it.
     */
    @JvmStatic
    fun keepsDrawn(guardian: Boolean, invisible: Boolean): Boolean = guardian || invisible

    /** A name stand belongs to the nearest mob up to [MAX_ID_GAP] ids below it; it is hidden along with that mob. */
    @JvmStatic
    fun hidesNameTag(standId: Int, isMob: java.util.function.IntPredicate, visible: Set<Int>): Boolean {
        for (gap in 1..MAX_ID_GAP) {
            val id = standId - gap
            if (isMob.test(id)) return id !in visible
        }
        return false
    }
}
