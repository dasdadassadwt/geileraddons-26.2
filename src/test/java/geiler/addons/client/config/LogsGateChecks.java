package geiler.addons.client.config;

import java.util.List;
import java.util.Set;

/** Offline checks for the Logs module gate and the old-session retention rule. */
public final class LogsGateChecks {
	private LogsGateChecks() { }

	public static void main(String[] arguments) {
		run();
		System.out.println("Logs gate checks passed");
	}

	public static void run() {
		checkGate();
		checkRetention();
	}

	private static void checkGate() {
		Set<String> off = Set.of("Noisy");
		DiagnosticsGate.setForChecks(false, name -> true);
		check(!DiagnosticsGate.allows("Quiet"), "Logs module off: no module writes diagnostics");
		DiagnosticsGate.setForChecks(true, name -> !off.contains(name));
		check(DiagnosticsGate.allows("Quiet"), "Logs on: a module with its toggle on writes");
		check(!DiagnosticsGate.allows("Noisy"), "Logs on, module toggle off: that module does not write");
		DiagnosticsGate.setForChecks(false, name -> true);
	}

	private static void checkRetention() {
		List<String> names = List.of(
			"2026-12-18_17-21-35-299", "2026-12-17_10-00-00-001", "2026-12-16_10-00-00-001",
			"2026-12-15_10-00-00-001", "2026-12-14_10-00-00-001", "2026-12-18_17-21-35-299-1",
			"notes", "backup-2026", "2026-12-01");
		List<String> stale = LogRetention.staleSessions(names, "2026-12-18_17-21-35-299-1", 3);
		check(stale.equals(List.of("2026-12-16_10-00-00-001", "2026-12-15_10-00-00-001", "2026-12-14_10-00-00-001")),
			"keeps the current session plus the 2 newest others, got " + stale);
		check(!stale.contains("2026-12-18_17-21-35-299-1"), "never deletes the current session");
		check(!stale.contains("notes") && !stale.contains("backup-2026") && !stale.contains("2026-12-01"),
			"names that do not match the session pattern are untouched");
		List<String> noCurrent = LogRetention.staleSessions(names, null, 3);
		check(noCurrent.size() == 3 && !noCurrent.contains("2026-12-18_17-21-35-299-1"),
			"without a current session the 3 newest are kept, got " + noCurrent);
		check(LogRetention.staleSessions(List.of("2026-12-18_17-21-35-299"), null, 3).isEmpty(),
			"fewer sessions than the limit are all kept");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
