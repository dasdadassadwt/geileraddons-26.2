package geiler.addons.client.utility

/** SkyBlock time from the real clock: the year, and the mayor term (it starts when the election ends, Late Spring 27). */
object SkyblockCalendar {
    private const val EPOCH_MS = 1_560_275_700_000L
    private const val YEAR_MS = 446_400_000L
    private const val DAY_MS = 1_200_000L
    private const val ELECTION_END_MS = (2 * 31 + 26) * DAY_MS

    /** The SkyBlock year, 1 at the epoch. */
    @JvmStatic
    fun year(nowMs: Long): Int = ((nowMs - EPOCH_MS) / YEAR_MS).toInt() + 1

    /** The year of the latest election end, 0 before the first one. */
    @JvmStatic
    fun electionYear(nowMs: Long): Int = Math.floorDiv(nowMs - EPOCH_MS - ELECTION_END_MS, YEAR_MS).toInt() + 1
}
