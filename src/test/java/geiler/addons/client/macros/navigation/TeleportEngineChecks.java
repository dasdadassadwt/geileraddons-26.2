package geiler.addons.client.macros.navigation;

/** The shared teleport core keeps the timing the Pathfinder, Area Killer and Tiki Macro have always had. */
public final class TeleportEngineChecks {
	private TeleportEngineChecks() { }

	public static void run() {
		TeleportProfile d = TeleportProfile.DEFAULT;
		check(d.getSneakTicks() == 3, "the default warp crouches three ticks");
		check(d.getGapJitter(), "the default gap draws a random");
		check(!d.getCreditHeldCrouch() && !d.getKeepCrouchAfterLanding(), "the default never reuses a crouch");

		TeleportProfile c = TeleportProfile.CHAIN;
		check(!c.getGapJitter(), "a chain has no random on the gap");
		check(c.getCreditHeldCrouch() && c.getKeepCrouchAfterLanding(), "a chain keeps the crouch between warps");

		check(TeleportGap.minMillis(true, 2, 4, 0.0) == 200L, "no jitter: the warp gap is its ticks");
		check(TeleportGap.minMillis(true, 2, 4, 1.0) == 300L, "full jitter adds two ticks");

		check(TeleportEngine.landed(1.5, 12.0), "moving 1.5 blocks is a landing of a long warp");
		check(!TeleportEngine.landed(1.4, 12.0), "less is not");
		check(TeleportEngine.landed(1.0, 2.0), "a short warp lands at half its length");
		check(!TeleportEngine.timedOut(30, 0), "thirty ticks is still waiting");
		check(TeleportEngine.timedOut(31, 0), "past thirty ticks the click did nothing");
		check(!TeleportEngine.timedOut(34, 2), "ping adds two ticks each way");
		check(TeleportEngine.timedOut(35, 2), "and no more");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
