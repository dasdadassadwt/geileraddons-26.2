package geiler.addons.client.diana;

/** Offline checks for burrow particle signatures and the burrow map. */
public final class BurrowMapChecks {
	private BurrowMapChecks() {
	}

	public static void run() {
		particles();
		map();
	}

	private static void particles() {
		require(BurrowParticles.classify("enchanted_hit", 4, 0.01f, 0.5f, 0.1f, 0.5f) == BurrowParticles.Kind.START, "Enchanted Hit 4 is a start burrow");
		require(BurrowParticles.classify("crit", 3, 0.01f, 0.5f, 0.1f, 0.5f) == BurrowParticles.Kind.MOB, "Crit 3 is a mob burrow");
		require(BurrowParticles.classify("dripping_lava", 2, 0.01f, 0.35f, 0.1f, 0.35f) == BurrowParticles.Kind.TREASURE, "Dripping Lava 2 is a treasure burrow");
		require(BurrowParticles.classify("enchant", 5, 0.05f, 0.5f, 0.4f, 0.5f) == BurrowParticles.Kind.FOOTPRINT, "Enchant 5 is the footprint");
		require(BurrowParticles.classify("crit", 1, 0f, 0.05f, 0f, 0.05f) == BurrowParticles.Kind.FOOTSTEP, "Crit 1 is a footstep");
		require(BurrowParticles.classify("dripping_lava", 2, -0.5f, 0f, 0f, 0f) == null, "the spade trail is not a burrow");
		require(BurrowParticles.classify("crit", 3, 0.01f, 0.5f, 0.2f, 0.5f) == null, "another spread is not a burrow");
		require(BurrowParticles.classify("enchanted_hit", 4, 0.01f, 0.5000001f, 0.099999f, 0.5f) == BurrowParticles.Kind.START, "spreads compare at 2 decimals");
	}

	private static void map() {
		BurrowMap map = new BurrowMap();
		map.onParticle(BurrowParticles.Kind.START, 10.4, 71.2, -20.7, 0);
		require(map.size() == 1, "a typed particle adds a burrow");
		BurrowMap.Burrow b = map.at(10, 70, -21);
		require(b != null && b.getKind() == BurrowParticles.Kind.START, "the burrow is the block under the particle");
		map.onParticle(BurrowParticles.Kind.FOOTSTEP, 30.5, 71.0, 30.5, 0);
		require(map.size() == 1, "a footstep alone never adds a burrow");
		map.onParticle(BurrowParticles.Kind.FOOTPRINT, 30.5, 71.5, 30.5, 0);
		require(map.size() == 2 && map.at(30, 70, 30).getKind() == null, "a footprint adds a burrow of unknown kind");
		map.onParticle(BurrowParticles.Kind.TREASURE, 30.5, 71.2, 30.5, 100);
		require(map.at(30, 70, 30).getKind() == BurrowParticles.Kind.TREASURE, "a typed particle sets the kind of an unknown burrow");

		map.onSmoke(10.5, 71.0, -20.5, 1_000);
		require(map.at(10, 70, -21) == null, "Large Smoke at a burrow removes it");
		map.onParticle(BurrowParticles.Kind.START, 10.5, 71.2, -20.5, 1_500);
		require(map.at(10, 70, -21) == null, "a late particle within 1 s of the smoke does not bring it back");
		map.onParticle(BurrowParticles.Kind.START, 10.5, 71.2, -20.5, 2_100);
		require(map.at(10, 70, -21) != null, "after 1 s a burrow at the block is new");

		BurrowMap dig = new BurrowMap();
		dig.onParticle(BurrowParticles.Kind.MOB, 0.5, 71, 0.5, 0);
		dig.onParticle(BurrowParticles.Kind.MOB, 3.5, 71, 0.5, 0);
		require(dig.onDig(2.9, 71, 0.5, false, 0) != null && dig.at(3, 70, 0) == null && dig.at(0, 70, 0) != null, "a dig removes the nearest burrow");
		require(dig.onDig(50, 71, 50, true, 0) == null && dig.size() == 1, "a dig farther than 4 blocks removes nothing");

		BurrowMap old = new BurrowMap();
		old.onParticle(BurrowParticles.Kind.MOB, 0.5, 71, 0.5, 0);
		old.onParticle(BurrowParticles.Kind.MOB, 100.5, 71, 0.5, 0);
		old.expire(29_000, 0, 71, 0, true);
		require(old.size() == 2, "particles may pause under 30 s");
		old.expire(31_000, 0, 71, 0, true);
		require(old.at(0, 70, 0) == null, "a burrow in range with no particles for 30 s is gone");
		require(old.at(100, 70, 0) != null, "a burrow out of particle range is kept");
		old.clear();
		require(old.size() == 0, "clear empties the map");

		BurrowMap mob = new BurrowMap();
		mob.onParticle(BurrowParticles.Kind.MOB, 0.5, 71, 0.5, 0);
		require(mob.onDig(0, 71, 0, true, 100) != null && mob.size() == 1 && mob.at(0, 70, 0).getClickAgain(), "a dug mob burrow stays");
		require(mob.onSmoke(0.5, 71.0, 0.5, 200) == null && mob.size() == 1, "the smoke of the spawn does not remove it");
		mob.expire(60_000, 0, 71, 0, true);
		require(mob.size() == 1, "nor does a fight without particles");
		require(mob.onDig(0, 71, 0, false, 61_000) != null && mob.size() == 0, "the second click removes it");
		mob.onParticle(BurrowParticles.Kind.MOB, 0.5, 71, 0.5, 70_000);
		mob.onSmoke(0.5, 71.0, 0.5, 71_000);
		mob.onDig(0, 71, 0, true, 71_100);
		require(mob.size() == 1 && mob.at(0, 70, 0).getClickAgain(), "smoke just before the mob line is taken back");
		require(mob.onSmoke(0.5, 71.0, 0.5, 90_000) != null && mob.onSmoke(0.5, 71.0, 0.5, 90_100) == null, "later smoke removes it once");

		BurrowMap held = new BurrowMap();
		held.onParticle(BurrowParticles.Kind.MOB, 0.5, 71, 0.5, 0);
		require(!held.expire(31_000, 0, 71, 0, false) && held.size() == 1, "without a spade in hand nothing expires");
		held.expire(60_000, 0, 71, 0, true);
		require(held.size() == 1, "the clock restarts while the spade is away");
		held.expire(62_000, 0, 71, 0, true);
		require(held.size() == 0, "with the spade out 30 s without particles removes it");

		BurrowMap merge = new BurrowMap();
		merge.onParticle(BurrowParticles.Kind.TREASURE, 30.5, 71.2, 30.5, 0);
		merge.onParticle(BurrowParticles.Kind.START, 31.5, 71.2, 30.5, 0);
		require(merge.size() == 1 && merge.getMerged() == 1 && merge.at(30, 70, 30).getKind() == BurrowParticles.Kind.START,
			"a particle one block off is the same burrow");
		merge.onParticle(BurrowParticles.Kind.FOOTSTEP, 29.5, 71.0, 30.5, 500);
		require(merge.size() == 1 && merge.at(30, 70, 30).getLastSeenMs() == 500, "a footstep one block off keeps it alive");
		merge.onParticle(BurrowParticles.Kind.MOB, 32.6, 71.2, 30.5, 600);
		require(merge.size() == 2, "two blocks off is another burrow");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
