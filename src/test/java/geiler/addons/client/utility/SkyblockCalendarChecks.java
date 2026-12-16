package geiler.addons.client.utility;

/** Offline checks for the shared SkyBlock calendar: year and the election year the Diana Mayor view counts by. */
public final class SkyblockCalendarChecks {
	private SkyblockCalendarChecks() {
	}

	public static void run() {
		long epoch = 1_560_275_700_000L;
		long yearMs = 446_400_000L;
		long electionOffset = 105_600_000L;
		require(SkyblockCalendar.year(epoch) == 1 && SkyblockCalendar.year(epoch + yearMs) == 2, "year 1 at the epoch, 2 one year later");
		require(SkyblockCalendar.year(epoch + yearMs - 1) == 1, "the last ms of year 1 is year 1");
		require(SkyblockCalendar.electionYear(epoch + electionOffset - 1) == 0, "before the first election end");
		require(SkyblockCalendar.electionYear(epoch + electionOffset) == 1, "election ends Late Spring 27 of year 1");
		require(SkyblockCalendar.electionYear(epoch + yearMs + electionOffset - 1) == 1, "year 2 before its election is still term 1");
		require(SkyblockCalendar.electionYear(epoch + yearMs + electionOffset) == 2, "year 2 election starts term 2");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
