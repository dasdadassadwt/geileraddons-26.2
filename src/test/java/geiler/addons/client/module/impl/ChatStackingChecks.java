package geiler.addons.client.module.impl;

public final class ChatStackingChecks {
	private ChatStackingChecks() { }

	public static void run() {
		ChatStackLogic logic = new ChatStackLogic(60_000L, 4);
		check(logic.observe("Hello", 0L) == 1, "a new line starts a stack of one");
		check(logic.observe("Hello", 59_999L) == 2 && logic.observe("Hello", 119_000L) == 3,
			"a repeat within 60 seconds of the last copy stacks");
		check(logic.observe("Hello", 179_001L) == 1, "a repeat after more than 60 seconds starts over");
		check(logic.observe("Other", 179_002L) == 1 && logic.observe("Hello", 179_003L) == 2,
			"lines in between do not break a stack");
		check(ChatStackLogic.label("Hello", 1).equals("Hello") && ChatStackLogic.label("Hello", 3).equals("Hello (x3)"),
			"the shown text of a stack ends in its counter");
		check(!ChatStackLogic.stackable("") && !ChatStackLogic.stackable("   ")
			&& !ChatStackLogic.stackable("▬▬▬▬▬▬▬▬") && !ChatStackLogic.stackable("-----------")
			&& ChatStackLogic.stackable("You sold Wheat x64"), "blank and separator lines never stack");
		ChatStackLogic small = new ChatStackLogic(60_000L, 2);
		small.observe("a", 0L);
		small.observe("b", 1L);
		small.observe("c", 2L);
		check(small.size() == 2 && small.observe("a", 3L) == 1, "the tracker keeps a bounded number of lines");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("ChatStackingChecks: " + message);
	}
}
