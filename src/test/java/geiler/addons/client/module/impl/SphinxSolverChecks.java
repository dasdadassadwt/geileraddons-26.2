package geiler.addons.client.module.impl;

import java.util.Map;
import kotlin.jvm.functions.Function1;
import net.minecraft.network.chat.Component;

/** Sphinx Solver: question lookup, the right choice, the auto answer delay and the highlighted line. */
public final class SphinxSolverChecks {
	private SphinxSolverChecks() { }

	private static final String QUESTION = "How many floors are there in The Catacombs?";
	private static final Function1<String, String> QUESTIONS = Map.of(QUESTION, "7")::get;

	public static void run() {
		SphinxSolverModule module = SphinxSolverModule.INSTANCE;
		require(!module.isEnabled() && module.category() == geiler.addons.client.module.Category.EVENTS,
			"off by default, in the Diana category");
		require(module.getClickAnywhere().value() && !module.getAutoAnswer().value(), "Click Anywhere on, Auto Answer off");
		require(module.getMinDelay().intValue() <= module.getMaxDelay().intValue(), "default delays are a range");

		require(SphinxSolverModule.choiceIndex("A) 7", "7") == 0 && SphinxSolverModule.choiceIndex("C) Dark Auction", "dark auction") == 2
			&& SphinxSolverModule.choiceIndex("B) 5", "7") == -1 && SphinxSolverModule.choiceIndex("D) 7", "7") == -1
			&& SphinxSolverModule.choiceIndex("[MVP+] Steve: B) 7", "7") == -1,
			"choice lines give A=0, B=1, C=2 only for the answer");

		module.read("B) 7", QUESTIONS, 0L);
		require(module.getChoice() == -1, "a choice line without a known question is ignored");
		module.read("Question", QUESTIONS, 0L);
		module.read(QUESTION, QUESTIONS, 0L);
		module.read("A) 5", QUESTIONS, 0L);
		module.read("B) 7", QUESTIONS, 0L);
		module.read("C) 9", QUESTIONS, 0L);
		require(module.getChoice() == 1 && module.dueAt() == 0L, "the right answer is choice B, no auto answer while it is off");

		Component line = Component.literal("   B) 7");
		require(module.style(line) == line, "nothing is restyled while the module is off");
		module.setEnabled(true);
		try {
			require(module.getChoice() == -1, "turning the module on starts without a question");
			module.read(QUESTION, QUESTIONS, 0L);
			module.read("B) 7", QUESTIONS, 0L);
			Component styled = module.style(line);
			require(styled != line && "   B) 7".equals(styled.getString()), "the right line is restyled, text kept");
			require(module.style(Component.literal("   A) 5")).getString().equals("   A) 5"), "a wrong line keeps its text");
			require(!module.onChatClick(1), "only a left click answers");

			module.read("Right answer!", QUESTIONS, 0L);
			require(module.getChoice() == -1, "an answered question is cleared");

			module.getAutoAnswer().setValue(true);
			try {
				module.read("Question\n" + QUESTION + "\n   A) 7\n   B) 5\n   C) 9", QUESTIONS, 1_000L);
				long due = module.dueAt();
				require(module.getChoice() == 0, "a question block in one message is read line by line");
				require(due >= 1_000L + module.getMinDelay().intValue() && due <= 1_000L + module.getMaxDelay().intValue(),
					"auto answer waits between Min Delay and Max Delay");
				module.onWorldChanged();
				require(module.getChoice() == -1 && module.dueAt() == 0L, "a world change drops the question");
			} finally {
				module.getAutoAnswer().setValue(false);
			}
			require(!module.onChatClick(0), "a click without a question does nothing");
		} finally {
			module.setEnabled(false);
		}
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
