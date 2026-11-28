package geiler.addons.client.utility;

import net.minecraft.nbt.CompoundTag;

/** Checks for the shared helpers that replaced per-module copies (one implementation per behavior). */
public final class SharedHelperChecks {
	private SharedHelperChecks() { }

	public static void main(String[] args) {
		run();
	}

	public static void run() {
		romanNumerals();
		durationStylesKeepEachModuleLook();
		skyBlockIdReadsTheTagNotItsText();
		activeTimeClock();
	}

	private static void romanNumerals() {
		require(RomanNumerals.parse("XIV") == 14 && RomanNumerals.parse("XLIX") == 49 && RomanNumerals.parse("MCM") == 1900,
			"roman numerals parse");
		require(RomanNumerals.parse("") == null && RomanNumerals.parse("iv") == null && RomanNumerals.parse("X2") == null,
			"empty, lower-case and foreign characters are not numerals");
		require(RomanNumerals.format(4).equals("IV") && RomanNumerals.format(45).equals("XLV")
			&& RomanNumerals.format(0).equals("0"), "numbers format as standard numerals");
	}

	private static void durationStylesKeepEachModuleLook() {
		require(DurationText.clock(65L).equals("1:05"), "plain clock (dungeon stats, Spotify)");
		require(DurationText.clock(65L, true).equals("01:05"), "padded clock (Pest Tracker, foraging)");
		require(DurationText.clock(4500L, true).equals("75:00"), "padded clock without hours keeps counting minutes");
		require(DurationText.clock(3725L, true, true).equals("1:02:05") && DurationText.clock(125L, true, true).equals("02:05"),
			"hour clock (Tree Tracker, Area Killer)");
		require(DurationText.clock(3725L, false, true).equals("1:02:05") && DurationText.clock(125L, false, true).equals("2:05"),
			"unpadded hour clock (Mineshaft)");
		require(DurationText.clock(-5L).equals("0:00"), "negative time shows as zero");
		require(DurationText.ticks(65L).equals("3.3s") && DurationText.ticks(65L, false).equals("3.3")
			&& DurationText.seconds(-1.0).equals("0.0s"), "tick and second timers");
	}

	private static void skyBlockIdReadsTheTagNotItsText() {
		CompoundTag tag = new CompoundTag();
		tag.putString("aaa_filler", "x".repeat(6_000));
		tag.putString("id", "HYPERION");
		require(SkyblockItems.skyBlockId(tag).equals("HYPERION"), "the id is found however much other custom data comes first");
		CompoundTag legacy = new CompoundTag();
		CompoundTag attributes = new CompoundTag();
		attributes.putString("id", "ASPECT_OF_THE_END");
		legacy.put("ExtraAttributes", attributes);
		require(SkyblockItems.skyBlockId(legacy).equals("ASPECT_OF_THE_END"), "legacy ExtraAttributes ids still read");
		require(SkyblockItems.skyBlockId(new CompoundTag()).isEmpty(), "no id reads as empty");
	}

	private static void activeTimeClock() {
		ActiveTimeClock clock = new ActiveTimeClock();
		require(clock.tick(true, 1_000L) && clock.getSessionTime() == 0L, "the first active tick only starts the clock");
		require(!clock.tick(true, 3_000L) && clock.getSessionTime() == 2_000L && clock.getTotalTime() == 2_000L,
			"active time accumulates");
		clock.tick(false, 10_000L);
		clock.tick(true, 20_000L);
		require(clock.getSessionTime() == 2_000L, "inactive time is not counted");
		clock.resetSession(20_000L);
		clock.tick(true, 21_000L);
		require(clock.getSessionTime() == 1_000L && clock.getTotalTime() == 3_000L, "session reset keeps lifetime time");
		require(ActiveTimeClock.perHour(2, 3_600_000_000_000L) == 2.0 && ActiveTimeClock.perHour(0, 5L) == 0.0, "hourly rate");
		require(ActiveTimeClock.saturatedAdd(Long.MAX_VALUE - 1, 5L) == Long.MAX_VALUE, "time saturates instead of overflowing");
		ActiveTimeClock capped = new ActiveTimeClock(5_000L);
		capped.tick(true, 1_000L);
		capped.tick(true, 2_000L);
		capped.tick(true, 10_000L);
		capped.tick(true, 11_000L);
		require(capped.getSessionTime() == 2_000L, "a step over the max (a pause) is skipped, counting resumes after it");
		capped.setTotal(50L);
		require(capped.getTotalTime() == 50L && capped.getSessionTime() == 2_000L, "setTotal leaves the session alone");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
