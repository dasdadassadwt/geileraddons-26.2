package geiler.addons.client.spin

import kotlin.math.floor

/**
 * The pure rules of the other games (`/ga plinko`, `/ga roulette`, `/ga coinflip`) on top of the wheel's entries: which
 * entry wins, where the coin, the ball and the roulette ball end up. Every game picks its winner with
 * [SpinWheelRules.pick], so the chances mean the same everywhere.
 */
object GamblingRules {
    const val PLINKO_ROWS = 9

    /** The entry at [armed] when it can still win, else a weighted pick for [roll] in [0, 1). */
    @JvmStatic
    fun choose(entries: List<SpinEntry>, armed: Int, roll: Double): Int =
        if (armed in entries.indices && entries[armed].chance > 0) armed else SpinWheelRules.pick(entries, roll)

    // ---- coin ----

    /** A coin has two faces: the first two entries. Fewer than two entries cannot be flipped. */
    @JvmStatic
    fun coinFaces(entries: List<SpinEntry>): List<SpinEntry> = entries.take(2)

    /** The winning face (0 or 1) for [roll]; the two chances are weighed against each other. */
    @JvmStatic
    fun coinPick(entries: List<SpinEntry>, roll: Double): Int {
        val faces = coinFaces(entries)
        if (faces.size < 2) return -1
        val total = faces[0].chance + faces[1].chance
        if (total <= 1e-9) return if (roll < 0.5) 0 else 1
        return if (roll * total < faces[0].chance) 0 else 1
    }

    /** The face (0 or 1) that is turned to the viewer at [angleDeg]: the coin is face 0 at 0 and flips every 180 degrees. */
    @JvmStatic
    fun visibleFace(angleDeg: Double): Int = Math.floorMod(floor((angleDeg + 90.0) / 180.0).toLong(), 2L).toInt()

    /** The total flip angle of a toss that lands [face] up after at least [turns] full turns. */
    @JvmStatic
    fun coinAngle(face: Int, turns: Int): Double = (turns * 2 + face) * 180.0

    // ---- plinko ----

    /** Where the ball lands, 0..1 across the bucket strip: inside the winner's bucket, away from its edges. */
    @JvmStatic
    fun bucketTarget(entries: List<SpinEntry>, winner: Int, inside: Double): Double {
        val start = SpinWheelRules.startAngle(entries, winner) / 360.0
        return start + entries[winner].chance / 100.0 * (0.1 + 0.8 * inside.coerceIn(0.0, 1.0))
    }

    /**
     * Where the ball bounces off each peg row: [rows] + 1 values from the drop at 0.5 to [target] (0..1 across the board).
     * [jitter] (-1..1 each, [rows] values) wobbles the way down and fades out, so the last bounce always lands on [target].
     */
    @JvmStatic
    fun plinkoPath(target: Double, rows: Int, jitter: DoubleArray): DoubleArray {
        val path = DoubleArray(rows + 1)
        path[0] = 0.5
        for (row in 1 until rows) {
            val t = row.toDouble() / rows
            val smooth = t * t * (3 - 2 * t)
            val wobble = jitter.getOrElse(row - 1) { 0.0 }.coerceIn(-1.0, 1.0) * 0.16 * (1 - t)
            path[row] = (0.5 + (target - 0.5) * smooth + wobble).coerceIn(0.03, 0.97)
        }
        path[rows] = target
        return path
    }

    /** Ball position at [progress] (0..1) of its fall: x across the board, y down it, both 0..1, and a hop above each peg. */
    @JvmStatic
    fun plinkoBall(path: DoubleArray, progress: Double): DoubleArray {
        val rows = path.size - 1
        val p = fall(progress.coerceIn(0.0, 1.0)) * rows
        val row = minOf(floor(p).toInt(), rows - 1)
        val u = p - row
        val x = path[row] + (path[row + 1] - path[row]) * u
        val hop = 4 * u * (1 - u) * 0.45
        return doubleArrayOf(x, (row + u) / rows - hop / rows)
    }

    /** Pegs hit between two progress values: one per row boundary the ball crosses. */
    @JvmStatic
    fun pegsPassed(rows: Int, before: Double, after: Double): Int =
        floor(fall(after.coerceIn(0.0, 1.0)) * rows).toInt() - floor(fall(before.coerceIn(0.0, 1.0)) * rows).toInt()

    /** Gravity: the ball speeds up as it falls. */
    private fun fall(progress: Double): Double = 0.45 * progress + 0.55 * progress * progress

    // ---- roulette ----

    /**
     * The ball's angle on the wheel's rim, in degrees clockwise: it circles against the wheel and slows until it rests
     * in the middle of the winner's pocket ([winnerCenterDeg] in the wheel's own frame) whatever the wheel's turn is.
     */
    @JvmStatic
    fun rouletteBallAngle(wheelRotation: Double, winnerCenterDeg: Double, progress: Double, orbits: Int): Double =
        wheelRotation + winnerCenterDeg - (1.0 - SpinWheelRules.ease(progress)) * orbits * 360.0

    enum class RouletteColor { GREEN, RED, BLACK }

    /** Numbers in the order they sit on a European wheel, clockwise from the zero. */
    private val WHEEL_ORDER = intArrayOf(
        0, 32, 15, 19, 4, 21, 2, 25, 17, 34, 6, 27, 13, 36, 11, 30, 8, 23, 10,
        5, 24, 16, 33, 1, 20, 14, 31, 9, 22, 18, 29, 7, 28, 12, 35, 3, 26,
    )
    private val RED = setOf(1, 3, 5, 7, 9, 12, 14, 16, 18, 19, 21, 23, 25, 27, 30, 32, 34, 36)

    /** The 37 pockets of `/ga roulette` as wheel entries with equal chances, so the wheel's rules spin it unchanged. */
    @JvmStatic
    fun roulettePockets(): MutableList<SpinEntry> = WHEEL_ORDER.mapTo(ArrayList()) { SpinEntry(it.toString(), 100.0 / WHEEL_ORDER.size) }

    @JvmStatic
    fun rouletteColor(number: Int): RouletteColor = when (number) {
        0 -> RouletteColor.GREEN
        in RED -> RouletteColor.RED
        else -> RouletteColor.BLACK
    }

    /** Every outside bet [number] wins, for settling bets between friends: `Black · Odd · 1-18 · 2nd dozen · 2nd column`. */
    @JvmStatic
    fun rouletteBets(number: Int): String {
        if (number == 0) return "Green"
        val color = if (rouletteColor(number) == RouletteColor.RED) "Red" else "Black"
        val parity = if (number % 2 == 0) "Even" else "Odd"
        val half = if (number <= 18) "1-18" else "19-36"
        val dozen = ORDINALS[(number - 1) / 12]
        val column = ORDINALS[(number - 1) % 3]
        return "$color \u00b7 $parity \u00b7 $half \u00b7 $dozen dozen \u00b7 $column column"
    }

    private val ORDINALS = arrayOf("1st", "2nd", "3rd")

    /** The middle of entry [index], in the wheel's frame. */
    @JvmStatic
    fun pocketCenter(entries: List<SpinEntry>, index: Int): Double = SpinWheelRules.startAngle(entries, index) + entries[index].chance * 1.8
}
