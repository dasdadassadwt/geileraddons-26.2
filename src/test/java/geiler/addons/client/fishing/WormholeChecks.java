package geiler.addons.client.fishing;

import geiler.addons.client.location.Island;
import java.util.List;
import net.minecraft.world.phys.Vec3;

/** Offline checks for the Wormhole Finder's arrow matching. */
public final class WormholeChecks {
	private WormholeChecks() {
	}

	public static void main(String[] arguments) {
		run();
	}

	public static void run() {
		var holes = List.of(new Vec3(10, 64, 0), new Vec3(0, 64, 10), new Vec3(10, 64, 1));
		var origin = new Vec3(0, 64, 0);
		require(new Vec3(10, 64, 0).equals(WormholeRules.match(origin, 1, 0, holes)), "points along +x at the hole straight ahead");
		require(new Vec3(0, 64, 10).equals(WormholeRules.match(origin, 0, 5, holes)), "the direction length does not matter");
		require(WormholeRules.match(origin, -1, 0, holes) == null, "nothing behind");
		require(WormholeRules.match(origin, 1, 1, holes) == null, "45 degrees off is outside the tolerance");
		require(WormholeRules.match(origin, 0, 0, holes) == null, "no direction, no match");
		require(WormholeRules.wormholes(Island.LOTUS_ATOLL).size() == 23 && WormholeRules.wormholes(Island.CRIMSON_ISLE).size() == 16
			&& WormholeRules.wormholes(Island.HUB).isEmpty(), "wormhole spots per island");
		require(WormholeRules.isFroggles("FROGGLES_GOLD") && !WormholeRules.isFroggles("FROGGLES"), "Froggles ids");
		System.out.println("Wormhole checks passed");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
