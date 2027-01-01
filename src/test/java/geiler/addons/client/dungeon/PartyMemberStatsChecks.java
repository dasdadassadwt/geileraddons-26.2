package geiler.addons.client.dungeon;

import geiler.addons.client.gui.ScaledItems;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/** Offline checks for the shared party member lookup queue, the stat suffix and the scaled item texture size. */
public final class PartyMemberStatsChecks {
	private PartyMemberStatsChecks() {
	}

	public static void run() {
		List<String> started = new ArrayList<>();
		List<Consumer<DungeonStats>> pending = new ArrayList<>();
		AtomicLong now = new AtomicLong(1_000_000L);
		PartyMemberStats lookup = new PartyMemberStats((name, done) -> {
			started.add(name);
			pending.add(done);
		}, now::get);

		lookup.want(List.of("A", "B", "C"));
		equal(List.of("a"), started, "one lookup in flight");
		lookup.prioritize(List.of("C", "A"));
		pending.get(0).accept(stats());
		equal(List.of("a", "c"), started, "the hovered party jumps the queue, the one in flight is not repeated");
		pending.get(1).accept(null);
		pending.get(2).accept(stats());
		equal(List.of("a", "c", "b"), started, "then the rest of the page");
		require(lookup.get("A") != null && lookup.get("A").getStats() != null, "a result is remembered");
		require(lookup.get("c") != null && lookup.get("c").getStats() == null, "a failure is remembered too");
		lookup.want(List.of("A", "B", "C"));
		equal(3, started.size(), "fresh entries are not fetched again");
		now.addAndGet(61_000L);
		lookup.want(List.of("A", "C"));
		equal("c", started.get(3), "a failure is retried after a minute, a result is still fresh");
		pending.get(3).accept(stats());
		now.addAndGet(5 * 60_000L);
		lookup.want(List.of("A", "B"));
		equal("a", started.get(4), "a result expires after five minutes");
		lookup.drop();
		pending.get(4).accept(stats());
		equal(5, started.size(), "closing the menu drops what was still queued");

		PartyMemberStats.Choice all = new PartyMemberStats.Choice(true, true, true, true, true);
		equal("C42|12.3k|8.2|MP 1450|5:12", text(new PartyMemberStats.Entry(stats(), 0L), DungeonFloor.F7, all), "every stat");
		equal("no PB", text(new PartyMemberStats.Entry(stats(), 0L), DungeonFloor.M7,
			new PartyMemberStats.Choice(false, false, false, false, true)), "no personal best on that floor");
		equal("MP 1450", text(new PartyMemberStats.Entry(stats(), 0L), DungeonFloor.F7,
			new PartyMemberStats.Choice(false, false, false, true, false)), "each stat toggles on its own");
		equal("…", text(null, DungeonFloor.F7, all), "loading");
		equal("?", text(new PartyMemberStats.Entry(null, 0L), DungeonFloor.F7, all), "lookup failed");
		equal("", text(null, DungeonFloor.F7, new PartyMemberStats.Choice(false, false, false, false, false)), "nothing enabled");

		equal(4, ScaledItems.textureScale(2, 2f, 0f, 0f, 2f), "2x item at GUI scale 2");
		equal(3, ScaledItems.textureScale(2, 1.5f, 0f, 0f, 1.5f), "1.5x item at GUI scale 2");
		equal(0, ScaledItems.textureScale(3, 1f, 0f, 0f, 1f), "unscaled items keep the atlas");
		equal(0, ScaledItems.textureScale(3, 0.5f, 0f, 0f, 0.5f), "shrunk items keep the atlas");
		equal(0, ScaledItems.textureScale(3, 1.4f, 1.4f, -1.4f, 1.4f), "rotated items keep the atlas");
		equal(0, ScaledItems.textureScale(3, 2f, 0f, 0f, 1.2f), "stretched items keep the atlas");

		// Parallel queue dispatches up to maxInFlight lookups at once and invokes prefetch once per newly queued batch.
		List<String> parallelStarted = new ArrayList<>();
		List<List<String>> prefetched = new ArrayList<>();
		PartyMemberStats parallel = new PartyMemberStats((name, done) -> parallelStarted.add(name), now::get, 3, prefetched::add);
		parallel.want(List.of("P1", "P2", "P3", "P4"));
		equal(List.of("p1", "p2", "p3"), parallelStarted, "parallel queue starts up to maxInFlight immediately");
		equal(1, prefetched.size(), "prefetch receives the newly queued batch");
		System.out.println("Party member stats checks passed");
	}

	private static String text(PartyMemberStats.Entry entry, DungeonFloor floor, PartyMemberStats.Choice choice) {
		return PartyMemberStats.parts(entry, floor, choice).stream().map(PartyMemberStats.Part::getText).collect(Collectors.joining("|"));
	}

	private static DungeonStats stats() {
		return new DungeonStats("A", new UUID(0, 1), 42, null, Map.of(), 0.0, 12_300L, 1_500L, 1450, 0L, false,
			EnumSet.noneOf(DungeonStats.Gear.class), EnumSet.noneOf(DungeonStats.Gear.class),
			Map.of(DungeonFloor.F7, 312L), EnumSet.allOf(DungeonStats.DataField.class));
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}

	private static void equal(Object expected, Object actual, String label) {
		if (!java.util.Objects.equals(expected, actual)) throw new AssertionError(label + ": expected " + expected + ", got " + actual);
	}
}
