package geiler.addons.client.module.impl;

import geiler.addons.client.module.Category;
import geiler.addons.client.tree.TreeStats;
import geiler.addons.client.tree.TreeTracker;
import geiler.addons.client.tree.TreeType;
import geiler.addons.client.tree.ChatSuppressor;
import geiler.addons.client.tree.ChatText;
import geiler.addons.client.tree.TreeFelled;

import java.lang.reflect.Constructor;

/** Focused parity checks for Tree Tracker's Java API, persisted settings, and module behavior. */
public final class TreeTrackerChecks {
	private TreeTrackerChecks() {
	}

	public static void main(String[] arguments) throws Exception {
		checkIdentityAndJavaEntrypoints();
		checkSharedChatTextAndSuppression();
		checkPersistedSessionInterop();
		System.out.println("Tree Tracker checks passed");
	}

	private static void checkSharedChatTextAndSuppression() {
		assertEquals("Helix Tree", ChatText.plain("\u00a7aHelix\u00a0Tree"),
			"plain chat cleanup drops legacy formatting and normalizes nonbreaking spaces");
		assertEquals("Fig Tree", ChatText.stripForMatch("\u2007\u00a7cFig\u00a0Tree\ue000"),
			"exact-match cleanup removes invisible glyphs and trims normalized whitespace");
		assertEquals("Fig Tree", ChatText.stripForMatch("\u0001Fig Tree\u0001"),
			"exact-match cleanup preserves the frozen Java String.trim behavior");
		assertEquals(TreeType.FIG, TreeType.fromMessage("\u00a7cYou cut 40% of the Fig Tree."),
			"formatted gift lines still resolve to their tree type");
		if (!TreeFelled.matches("\u00a7cTIMBER! You felled the entire Fig Tree!")) {
			throw new AssertionError("formatted tree-felled lines must remain detectable");
		}
		if (!ChatSuppressor.Decision.class.isRecord()) {
			throw new AssertionError("Java callers retain the chat suppression decision record");
		}

		String rule = "\u25ac".repeat(8);
		ChatSuppressor suppressor = new ChatSuppressor();
		ChatSuppressor.Decision opening = suppressor.accept(rule, true, true);
		assertEquals(ChatSuppressor.Action.HOLD, opening.action(), "gift separators remain held until classified");
		if (!suppressor.holding()) throw new AssertionError("the opening gift separator must be retained");
		ChatSuppressor.Decision header = suppressor.accept("TREE GIFT", true, true);
		if (header.emitHeld() || header.action() != ChatSuppressor.Action.HIDE) {
			throw new AssertionError("a gift header must discard its held separator and be hidden");
		}
		assertEquals(ChatSuppressor.Action.HIDE, suppressor.accept("gift detail", true, true).action(),
			"gift-block lines remain hidden");
		assertEquals(ChatSuppressor.Action.HIDE, suppressor.accept(rule, true, true).action(),
			"the gift-block closing separator remains hidden");
		assertEquals(ChatSuppressor.Action.SHOW, suppressor.accept("ordinary", true, true).action(),
			"chat suppression exits a completed gift block");

		ChatSuppressor release = new ChatSuppressor();
		release.accept(rule, true, true);
		ChatSuppressor.Decision ordinary = release.accept("ordinary", true, false);
		if (!ordinary.emitHeld() || ordinary.action() != ChatSuppressor.Action.SHOW) {
			throw new AssertionError("a non-gift line must release the held separator unchanged");
		}
		release.accept(rule, true, true);
		if (!release.endOfTick() || release.holding()) {
			throw new AssertionError("an unresolved separator must be released and cleared at tick end");
		}
	}

	private static void checkIdentityAndJavaEntrypoints() {
		TreeTrackerModule module = TreeTrackerModule.INSTANCE;
		if (!module.name().equals("Foraging Profit Tracker")
			|| !module.configName().equals("Tree Tracker")
			|| module.category() != Category.FORAGING
			|| module.defaultEnabled()
			|| !module.hud.id().equals("tree_tracker")) {
			throw new AssertionError("the foraging tracker keeps Tree Tracker's saved name, HUD id and default");
		}
		if (module.tracker() == null || module.tracker() != module.tracker()) {
			throw new AssertionError("The Java-visible tracker() entrypoint is not stable");
		}
	}

	private static void checkPersistedSessionInterop() throws Exception {
		Constructor<TreeTrackerModule> constructor = TreeTrackerModule.class.getDeclaredConstructor();
		constructor.setAccessible(true);
		TreeTrackerModule module = constructor.newInstance();
		TreeStats stats = module.tracker().stats(TreeType.MANGROVE);
		stats.restore(3, 4500, 7, 12000);
		assertEquals(3, stats.rawSessionCount(), "Java restore() must retain the saved session count");
		assertEquals(4500L, stats.rawSessionMillis(), "Java restore() must retain the saved session time");
		assertEquals(7, stats.rawStoredCount(), "Java restore() must retain stored totals");
		assertEquals(12000L, stats.rawStoredMillis(), "Java restore() must retain stored elapsed time");

		module.rollOverLoadedSession();
		assertEquals(0, stats.rawSessionCount(), "loaded-session rollover must clear the active session");
		assertEquals(10, stats.rawStoredCount(), "loaded-session rollover must credit session gifts to totals");
		assertEquals(16500L, stats.rawStoredMillis(), "loaded-session rollover must credit session time to totals");
	}

	private static void assertEquals(long expected, long actual, String label) {
		if (actual != expected) throw new AssertionError(label + ": expected " + expected + ", got " + actual);
	}

	private static void assertEquals(Object expected, Object actual, String label) {
		if (!expected.equals(actual)) throw new AssertionError(label + ": expected " + expected + ", got " + actual);
	}
}
