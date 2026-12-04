package geiler.addons.client.dungeon.record;

import geiler.addons.client.dungeon.DungeonGuideNode;
import geiler.addons.client.macros.record.RecordLines;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Dungeon Auto Record: reading a recording back, the route draft and the walked path. */
public final class DungeonRunDraftChecks {
	private DungeonRunDraftChecks() { }

	private static final List<String> LINES = new ArrayList<>();
	private static long t;

	private static void tick(double x, double y, double z) {
		t += 50;
		LINES.add(RecordLines.tick(t, t / 50, x, y, z, 0, 0, "W", 0, false, null));
	}

	private static void event(String name, String info) {
		LINES.add(RecordLines.event(t, name, info));
	}

	public static void run() {
		event("meta", DungeonRunDraft.header("F7"));
		event("phase", "MAXOR");
		for (int i = 0; i < 10; i++) tick(i, 10, 0);
		event("click", DungeonRunDraft.clickInfo(false, 20, 11, 3, "lever", "ASPECT_OF_THE_VOID"));
		event("click", DungeonRunDraft.clickInfo(false, 20, 11, 3, "lever", ""));
		for (int i = 0; i < 25; i++) tick(30.5, 10, 0.5);
		tick(60.5, 10, 0.5);
		event("phase", "STORM");
		for (int i = 0; i < 3; i++) tick(61 + i, 10, 0);
		event("click", DungeonRunDraft.clickInfo(true, 70, 12, -4, "stone", ""));
		event("click", DungeonRunDraft.clickInfo(false, null, null, null, null, "BOW"));
		LINES.add("garbage {");

		var run = DungeonRunDraft.parse(LINES);
		check(run != null && run.getFloor().equals("F7") && run.getTicks().size() == 39, "the recording is read back, bad lines skipped");
		var steps = DungeonRunDraft.steps(run);
		check(steps.size() == 4, "one step per click spot, stand spot and teleport: " + steps);
		check(steps.get(0).getPhase().equals("MAXOR") && steps.get(0).getX() == 20 && steps.get(0).getLabel().equals("Right click lever"), "a block click");
		check(steps.get(1).getLabel().equals("Teleport from here") && steps.get(1).getX() == 9, "a jump marks where it started");
		check(steps.get(2).getLabel().equals("Stand here") && steps.get(2).getX() == 30 && steps.get(2).getY() == 9, "standing still marks the block below");
		check(steps.get(3).getPhase().equals("STORM") && steps.get(3).getLabel().equals("Left click stone"), "the next phase");

		var draft = DungeonRunDraft.nodes(run, Set.of("STORM"));
		check(draft.getNodes().stream().allMatch(n -> n.floor.equals("F7") && n.phase.equals("MAXOR")
			&& n.hasCondition(DungeonGuideNode.Condition.ENTER_RADIUS)), "drafted steps enter by radius");
		check(draft.getSkippedPhases().equals(List.of("STORM")), "a phase that already has steps is left alone");

		var path = DungeonRunDraft.path(run);
		check(path.size() >= 2 && path.get(0).size() >= 2, "the path breaks at the teleport: " + path.size());

		LINES.clear();
		t = 0;
		event("meta", DungeonRunDraft.header("M7"));
		event("phase", "MAXOR");
		for (int i = 0; i < 200; i++) event("click", DungeonRunDraft.clickInfo(false, i * 5, 0, 0, "stone", ""));
		check(DungeonRunDraft.steps(DungeonRunDraft.parse(LINES)).size() == 60, "a phase is capped");
		check(DungeonRunDraft.parse(List.of("nothing")) == null, "no header, no run");
		check(DungeonRunDraft.sessionsToDelete(List.of("a.0.jsonl", "b.0.jsonl", "b.1.jsonl", "c.0.jsonl", "x.txt"), 2).equals(List.of("a.0.jsonl")),
			"old runs are pruned, other files kept");
		check(DungeonRunDraft.latestSession(List.of("a.0.jsonl", "b.10.jsonl", "b.9.jsonl")).equals(List.of("b.9.jsonl", "b.10.jsonl")), "segments in order");
		check("teammate activated a lever! (1/2)".equals(DungeonRunDraft.keptChat("Bob activated a lever! (1/2)", "Me"))
			&& "self activated a terminal! (1/7)".equals(DungeonRunDraft.keptChat("Me activated a terminal! (1/7)", "Me"))
			&& "[BOSS] Maxor: self!".equals(DungeonRunDraft.keptChat("[BOSS] Maxor: Me!", "Me"))
			&& DungeonRunDraft.keptChat("Party > Bob: [BOSS] hi", "Me") == null
			&& DungeonRunDraft.keptChat("[MVP+] Bob: Me activated a lever! (1/2)", "Me") == null, "only boss and terminal lines, without names");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
