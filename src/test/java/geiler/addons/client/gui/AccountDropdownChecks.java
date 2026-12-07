package geiler.addons.client.gui;

import geiler.addons.client.gui.AccountDropdownState.AttachOutcome;
import geiler.addons.client.gui.AccountDropdownState.AttachmentTracker;
import geiler.addons.client.gui.AccountDropdownState.ClickAction;
import geiler.addons.client.gui.AccountDropdownState.ClickDecision;
import java.util.ArrayList;
import java.util.List;

/** Offline checks for AccountDropdown click routing and re-init/resize attachment lifecycle. */
public final class AccountDropdownChecks {
	private AccountDropdownChecks() { }

	public static void run() {
		checkClickRouting();
		checkReinitWithoutWidgetClear();
		checkResizeWhileOpenAndDisable();
		checkTitleScreenClearAndReattach();
	}

	private static void checkClickRouting() {
		ClickDecision openClick = AccountDropdownState.routeClick(false, true, -1, true);
		require(openClick.getAction() == ClickAction.TOGGLE_SELECTED && !openClick.getAllowScreenClick(),
			"primary click on header toggles directly and consumes the event so earlier widgets cannot steal it");

		ClickDecision closeHeader = AccountDropdownState.routeClick(true, true, -1, true);
		require(closeHeader.getAction() == ClickAction.TOGGLE_SELECTED && !closeHeader.getAllowScreenClick(),
			"primary click on header while open toggles closed directly");

		ClickDecision rightClickClosed = AccountDropdownState.routeClick(false, true, -1, false);
		require(rightClickClosed.getAction() == ClickAction.PASS_THROUGH && rightClickClosed.getAllowScreenClick(),
			"non-primary click on closed header passes through");

		ClickDecision rightClickOpen = AccountDropdownState.routeClick(true, true, -1, false);
		require(rightClickOpen.getAction() == ClickAction.CONSUME && !rightClickOpen.getAllowScreenClick(),
			"non-primary click on open header is consumed without closing");

		ClickDecision passClosed = AccountDropdownState.routeClick(false, false, -1, true);
		require(passClosed.getAction() == ClickAction.PASS_THROUGH && passClosed.getAllowScreenClick(),
			"click elsewhere while closed passes through");

		ClickDecision pickRow = AccountDropdownState.routeClick(true, false, 1, true);
		require(pickRow.getAction() == ClickAction.CLICK_ROW && pickRow.getRowIndex() == 1 && !pickRow.getAllowScreenClick(),
			"click on a dropdown row targets that row and consumes the event");

		ClickDecision outsideOpen = AccountDropdownState.routeClick(true, false, -1, true);
		require(outsideOpen.getAction() == ClickAction.CLOSE && !outsideOpen.getAllowScreenClick(),
			"click outside an open dropdown closes it and consumes the event");
	}

	/**
	 * Models JoinMultiplayerScreen: `repositionElements()` keeps existing widgets while Fabric's `beforeInit`
	 * clears per-screen mouse events. Returning from a sub-screen or resizing must leave exactly one live dropdown.
	 */
	private static void checkReinitWithoutWidgetClear() {
		FakeScreen multiplayer = new FakeScreen();
		multiplayer.widgets.add("ServerSelectionList");
		AttachmentTracker<FakeScreen, FakeDropdown> tracker = new AttachmentTracker<>();

		AttachOutcome first = initCycle(multiplayer, tracker, false, true);
		require(first.getAttached() && !first.getReplaced(), "first init attaches without replacing");
		require(countSelected(multiplayer.widgets) == 1, "one selected widget after first init");

		// Leave screen (e.g. Direct Connect / Edit / Disconnected) -> onRemove closes open list.
		FakeDropdown d1 = tracker.current(multiplayer);
		require(d1 != null, "first dropdown tracked");
		d1.open(multiplayer);
		tracker.onRemove(multiplayer, d -> { d.close(multiplayer); return kotlin.Unit.INSTANCE; });
		require(!d1.open && d1.rows.isEmpty(), "onRemove closes open rows and clears held state");
		require(countSelected(multiplayer.widgets) == 1, "selected widget remains until re-init");

		// Return to the same JoinMultiplayerScreen instance (repositionElements does NOT clear widgets).
		AttachOutcome second = initCycle(multiplayer, tracker, false, true);
		require(second.getAttached() && second.getReplaced(), "re-init reports replacement");
		require(countSelected(multiplayer.widgets) == 1, "stale selected widget was removed before re-attach");

		FakeDropdown d2 = tracker.current(multiplayer);
		require(d2 != null && d2 != d1, "fresh dropdown is attached");
		require(multiplayer.widgets.contains(d2.selected) && !multiplayer.widgets.contains(d1.selected),
			"only the live dropdown's selected widget is on the screen");

		// Clicking header and then row 1 works via the single live allowMouseClick handler (ServerSelectionList cannot steal).
		require(multiplayer.click(true, -1, true) == ClickAction.TOGGLE_SELECTED, "header click toggles live dropdown");
		require(d2.open && !d1.open, "live dropdown opened, old dropdown stayed dead");
		require(multiplayer.click(false, 1, true) == ClickAction.CLICK_ROW, "row 1 click reaches live dropdown");
		require(d2.switchedRow == 1 && !d2.open, "row 1 switched account and closed dropdown");
	}

	private static void checkResizeWhileOpenAndDisable() {
		FakeScreen multiplayer = new FakeScreen();
		multiplayer.widgets.add("ServerSelectionList");
		AttachmentTracker<FakeScreen, FakeDropdown> tracker = new AttachmentTracker<>();

		initCycle(multiplayer, tracker, false, true);
		FakeDropdown d1 = tracker.current(multiplayer);
		require(d1 != null, "dropdown attached");
		d1.open(multiplayer);
		require(multiplayer.widgets.size() == 4, "list + selected + 2 open rows");

		// Resize while open (no onRemove fires): beforeInit must clear open rows and old selected.
		AttachOutcome resized = initCycle(multiplayer, tracker, false, true);
		require(resized.getAttached() && resized.getReplaced(), "resize replaces open dropdown");
		require(!d1.open && d1.rows.isEmpty(), "old open rows were closed on resize");
		require(multiplayer.widgets.size() == 2 && countSelected(multiplayer.widgets) == 1,
			"no orphaned rows or duplicate selected widgets after resize");

		// Module disabled before returning to JoinMultiplayerScreen: old widget must be cleaned up.
		AttachOutcome disabled = initCycle(multiplayer, tracker, false, false);
		require(!disabled.getAttached() && disabled.getReplaced(), "disabled re-init detaches prior dropdown");
		require(tracker.current(multiplayer) == null && countSelected(multiplayer.widgets) == 0,
			"no widgets left behind when disabled");
		require(multiplayer.widgets.size() == 1 && multiplayer.widgets.get(0).equals("ServerSelectionList"),
			"vanilla widgets untouched");
	}

	private static void checkTitleScreenClearAndReattach() {
		FakeScreen title = new FakeScreen();
		AttachmentTracker<FakeScreen, FakeDropdown> tracker = new AttachmentTracker<>();

		AttachOutcome first = initCycle(title, tracker, true, true);
		require(first.getAttached() && !first.getReplaced(), "title first init");
		AttachOutcome second = initCycle(title, tracker, true, true);
		require(second.getAttached() && second.getReplaced(), "title re-init cleanly replaces even with clearWidgets");
		require(countSelected(title.widgets) == 1, "one selected widget on title screen");
	}

	private static AttachOutcome initCycle(
		FakeScreen screen,
		AttachmentTracker<FakeScreen, FakeDropdown> tracker,
		boolean clearsWidgets,
		boolean enabled
	) {
		// Mirrors Fabric ScreenMixin.beforeInit -> Screen.repositionElements -> ScreenMixin.afterInit.
		screen.allowMouseClick = null;
		tracker.beforeInit(screen, d -> { d.detach(screen); return kotlin.Unit.INSTANCE; });
		if (clearsWidgets) screen.widgets.clear();
		return tracker.afterInit(screen, enabled, d -> { d.detach(screen); return kotlin.Unit.INSTANCE; }, () -> {
			FakeDropdown dropdown = new FakeDropdown();
			dropdown.attach(screen);
			return dropdown;
		});
	}

	private static int countSelected(List<String> widgets) {
		int count = 0;
		for (String w : widgets) {
			if (w.startsWith("selected#")) count++;
		}
		return count;
	}

	private static final class FakeScreen {
		final List<String> widgets = new ArrayList<>();
		java.util.function.Function<ClickInput, ClickAction> allowMouseClick;

		ClickAction click(boolean overSelected, int rowIndex, boolean primary) {
			if (allowMouseClick == null) return ClickAction.PASS_THROUGH;
			return allowMouseClick.apply(new ClickInput(overSelected, rowIndex, primary));
		}
	}

	private record ClickInput(boolean overSelected, int rowIndex, boolean primary) { }

	private static final class FakeDropdown {
		private static int nextId = 1;
		final String selected = "selected#" + nextId++;
		final List<String> rows = new ArrayList<>();
		boolean open;
		int switchedRow = -1;

		void attach(FakeScreen screen) {
			screen.widgets.add(selected);
			screen.allowMouseClick = input -> {
				ClickDecision decision = AccountDropdownState.routeClick(open, input.overSelected, input.rowIndex, input.primary);
				switch (decision.getAction()) {
					case TOGGLE_SELECTED -> {
						if (open) close(screen); else open(screen);
					}
					case CLICK_ROW -> {
						switchedRow = decision.getRowIndex();
						close(screen);
					}
					case CLOSE -> close(screen);
					case CONSUME, PASS_THROUGH -> { }
				}
				return decision.getAction();
			};
		}

		void open(FakeScreen screen) {
			open = true;
			rows.clear();
			rows.add("row#0");
			rows.add("row#1");
			screen.widgets.addAll(rows);
		}

		void close(FakeScreen screen) {
			open = false;
			screen.widgets.removeAll(rows);
			rows.clear();
		}

		void detach(FakeScreen screen) {
			close(screen);
			screen.widgets.remove(selected);
		}
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError("AccountDropdown: " + message);
	}
}
