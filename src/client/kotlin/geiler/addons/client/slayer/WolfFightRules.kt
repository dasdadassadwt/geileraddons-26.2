package geiler.addons.client.slayer

import java.util.Locale

/**
 * Pure rules for the Sven Packmaster Tier V fight (Packmaster Soul), checked offline with no Minecraft types.
 * Facts come from three recorded fights (see `docs/provenance/external-sources.md`): the boss possesses one of four
 * Alpha Chiefs and turns invisible; while invisible its body sits within one block of that chief, so the nearest chief
 * to the invisible body is the possessed one. The timer stand above the boss reads `Vulnerable (5s) Protected (80%)
 * <glyph>N mm:ss`, N being the Bloodfrenzy stacks.
 */
object WolfFightRules {
    enum class Chief(val display: String) { WARRIOR("Warrior"), RANGER("Ranger"), HOWLING("Howling"), EXPLOSIVE("Explosive") }

    enum class Phase { IDLE, CHOOSING, POSSESSING, VULNERABLE, POLTERAGE }

    /** Timer stand text: seconds left of Vulnerable (0 when absent), the Protected percent (0 when absent), Bloodfrenzy stacks. */
    class Timer(@JvmField val vulnerableSeconds: Int, @JvmField val protectedPercent: Int, @JvmField val stacks: Int)

    /** A chief's id and position, read from the live entity each tick. */
    class Pos(@JvmField val id: Int, @JvmField val x: Double, @JvmField val y: Double, @JvmField val z: Double)

    /** The boss sits this close (blocks) to the chief it possesses; seen under 1.0 in all recorded possessions. */
    const val POSSESS_RADIUS = 1.0

    /** A held possession is kept while the boss stays within this many blocks of its chief. */
    const val KEEP_RADIUS = 2.0

    /** Another chief must be this much closer before it can replace the held one. */
    const val SWITCH_MARGIN = 0.5

    /** ...and stay so for this many consecutive ticks. */
    const val SWITCH_TICKS = 2

    /** The boss health floor of the Polterage phase (33% of 60M). */
    const val POLTERAGE_HP = 19_800_000.0

    private val TIMER_END = Regex("(\\d{1,2}):(\\d{2})\\s*$")
    private val VULNERABLE = Regex("Vulnerable \\((\\d+)s\\)")
    private val PROTECTED = Regex("Protected \\((\\d+)%\\)")
    private val STACKS = Regex("\\s*(\\d+)")
    private val DEAD = Regex("\\s0(?:/\\S+)?❤\\s*$")
    private val MAX_HEALTH = Regex("/(\\d+(?:\\.\\d+)?)([kKmM]?)")
    private val HEALTH = Regex("(\\d+(?:\\.\\d+)?)([kKmM]?)/")

    /** A live Packmaster Soul name label (the Tier V boss); dead ones keep `0❤` for a moment, minibosses are not it. */
    @JvmStatic
    fun isBossLabel(plain: String?): Boolean =
        plain != null && plain.contains("Packmaster Soul") && !DEAD.containsMatchIn(plain)

    /** Which Alpha Chief a label names, or null; labels of dead chiefs (`0❤`) are not chiefs any more. */
    @JvmStatic
    fun chief(plain: String?): Chief? {
        if (plain.isNullOrEmpty() || DEAD.containsMatchIn(plain)) return null
        for (c in Chief.entries) if (plain.contains("${c.display} Wolf")) return c
        return null
    }

    /** The timer stand above the boss, or null when [plain] is not one. */
    @JvmStatic
    fun timer(plain: String?): Timer? {
        if (plain.isNullOrEmpty() || TIMER_END.find(plain) == null) return null
        val vulnerable = VULNERABLE.find(plain)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val shield = PROTECTED.find(plain)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val stacks = STACKS.find(plain)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        return Timer(vulnerable, shield, stacks)
    }

    /** The current health in a boss label such as `39.6M/60M❤`, or null. */
    @JvmStatic
    fun bossHealth(plain: String?): Double? {
        if (plain == null) return null
        val m = HEALTH.find(plain) ?: return null
        val value = m.groupValues[1].toDoubleOrNull() ?: return null
        return when (m.groupValues[2].lowercase(Locale.ROOT)) {
            "k" -> value * 1_000.0
            "m" -> value * 1_000_000.0
            else -> value
        }
    }

    /** The maximum health in a boss label such as `39.6M/60M❤` (60M), or null. */
    @JvmStatic
    fun bossMaxHealth(plain: String?): Double? {
        if (plain == null) return null
        val m = MAX_HEALTH.find(plain) ?: return null
        val value = m.groupValues[1].toDoubleOrNull() ?: return null
        return when (m.groupValues[2].lowercase(Locale.ROOT)) {
            "k" -> value * 1_000.0
            "m" -> value * 1_000_000.0
            else -> value
        }
    }

    @JvmStatic
    fun phase(
        bossInvisible: Boolean, chiefsAlive: Int, chiefsHidden: Int, timer: Timer?, bossHealth: Double?,
    ): Phase = when {
        bossInvisible -> Phase.POSSESSING
        timer != null && timer.vulnerableSeconds > 0 -> Phase.VULNERABLE
        chiefsAlive > 0 && chiefsHidden >= chiefsAlive -> Phase.CHOOSING
        bossHealth != null && bossHealth <= POLTERAGE_HP + 1.0 -> Phase.POLTERAGE
        else -> Phase.IDLE
    }

    /** First-cycle early warning: the chief the boss is visibly flying at, or -1 when the flight does not single one out. */
    @JvmStatic
    fun pickByHeading(fromX: Double, fromZ: Double, toX: Double, toZ: Double, chiefs: List<Pos>): Int {
        val mx = toX - fromX
        val mz = toZ - fromZ
        if (mx * mx + mz * mz < 0.4 * 0.4) return -1
        val heading = Math.atan2(mz, mx)
        var best = -1
        var bestAngle = Double.MAX_VALUE
        var second = Double.MAX_VALUE
        for (c in chiefs) {
            var diff = Math.abs(Math.atan2(c.z - toZ, c.x - toX) - heading)
            if (diff > Math.PI) diff = 2 * Math.PI - diff
            val degrees = Math.toDegrees(diff)
            if (degrees < bestAngle) {
                second = bestAngle
                bestAngle = degrees
                best = c.id
            } else if (degrees < second) {
                second = degrees
            }
        }
        return if (best >= 0 && bestAngle <= 20.0 && second >= bestAngle + 15.0) best else -1
    }

    /**
     * Which chief the invisible boss body sits on. Nearest chief within [POSSESS_RADIUS]; the held one stays while the boss is
     * within [KEEP_RADIUS], and another replaces it only after being clearly closer for [SWITCH_TICKS] ticks. Bunched chiefs
     * (one or two blocks apart) would otherwise flip a single frame.
     */
    class PossessionTracker {
        @JvmField var current = -1
        private var challenger = -1
        private var challengerTicks = 0

        fun reset() {
            current = -1
            challenger = -1
            challengerTicks = 0
        }

        fun update(bx: Double, by: Double, bz: Double, chiefs: List<Pos>): Int {
            var best: Pos? = null
            var bestD = Double.MAX_VALUE
            var held: Pos? = null
            var heldD = Double.MAX_VALUE
            for (c in chiefs) {
                val d = dist(bx, by, bz, c)
                if (d < bestD) { bestD = d; best = c }
                if (c.id == current) { held = c; heldD = d }
            }
            if (best == null || bestD > POSSESS_RADIUS) {
                if (held != null && heldD <= KEEP_RADIUS) return current
                reset()
                return -1
            }
            if (held == null || best.id == current) {
                current = best.id
                challenger = -1
                challengerTicks = 0
                return current
            }
            if (heldD <= bestD + SWITCH_MARGIN) {
                challenger = -1
                challengerTicks = 0
                return current
            }
            if (challenger == best.id) challengerTicks++ else { challenger = best.id; challengerTicks = 1 }
            if (challengerTicks >= SWITCH_TICKS) {
                current = best.id
                challenger = -1
                challengerTicks = 0
            }
            return current
        }

        private fun dist(x: Double, y: Double, z: Double, c: Pos): Double {
            val dx = c.x - x
            val dy = c.y - y
            val dz = c.z - z
            return Math.sqrt(dx * dx + dy * dy + dz * dz)
        }
    }
}
