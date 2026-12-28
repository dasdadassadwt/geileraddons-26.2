package geiler.addons.client.hunting;

import net.minecraft.world.phys.Vec3;

/** Offline checks for the Critter Capsule flight model: an aim must fly back to the critter it was solved for. */
public final class CapsuleFlightChecks {
	private static final Vec3 EYE = new Vec3(100.0, 70.0, -40.0);

	private CapsuleFlightChecks() {
	}

	public static void main(String[] arguments) {
		run();
	}

	public static void run() {
		Vec3 level = CapsuleFlight.point(EYE, new Vec3(1.0, 0.0, 0.0), 40.0);
		check(Math.abs(level.x - EYE.x - 33.93) < 0.01, "a level throw covers 33.93 blocks in 40 ticks");
		check(Math.abs(level.y - EYE.y + 15.53) < 0.01, "a level throw drops 15.53 blocks in 40 ticks");

		Vec3 still = Vec3.ZERO;
		meets(new Vec3(10.0, 0.0, 0.0), still, 0.0, "level");
		meets(new Vec3(25.0, -8.0, 12.0), still, 0.0, "below");
		meets(new Vec3(-12.0, 9.0, 5.0), still, 0.0, "above");
		meets(new Vec3(0.0, -6.0, 0.0), still, 0.0, "straight down");
		meets(new Vec3(1.0, -0.5, 0.0), still, 0.0, "point blank");
		meets(new Vec3(15.0, 0.0, 0.0), new Vec3(0.0, 0.0, 0.25), 0.0, "crossing");
		meets(new Vec3(15.0, 0.0, 0.0), new Vec3(0.2, 0.05, -0.1), 3.0, "running away with ping");

		CapsuleFlight.Aim flat = CapsuleFlight.aim(EYE, ticks -> EYE.add(20.0, 0.0, 0.0));
		check(flat.getDirection().y > 0.0 && flat.getDirection().y < 0.5, "the low arc is chosen and aims above the critter");
		check(CapsuleFlight.aim(EYE, ticks -> EYE.add(200.0, 0.0, 0.0)) == null, "out of reach has no aim");
		check(CapsuleFlight.aim(EYE, ticks -> EYE.add(20.0 + 2.0 * ticks, 0.0, 0.0)) == null, "a critter faster than the capsule has no aim");
		checkMotion();
		checkSteadyLead();
		checkSafariPicture();
		System.out.println("Capsule flight checks passed");
	}

	private static void checkMotion() {
		check(ahead(tick -> new Vec3(3.0, 5.0, 1.0), 20).length() < 1e-9, "a still critter is not led");
		check(ahead(tick -> new Vec3(0.2 * tick, 0.0, 0.0), 20).distanceTo(new Vec3(4.0, 0.0, 0.0)) < 1e-6, "a straight run is led straight");
		// Radius 4, 0.05 radians a tick: a straight lead ends up 1.9 blocks off after 20 ticks.
		java.util.function.IntFunction<Vec3> circle = tick -> new Vec3(4.0 * Math.cos(0.05 * tick), 0.0, 4.0 * Math.sin(0.05 * tick));
		Vec3 truth = circle.apply(12 + 20).subtract(circle.apply(12));
		check(ahead(circle, 20).distanceTo(truth) < 0.8, "a curve is led along the curve");
		check(ahead(tick -> new Vec3(tick < 12 ? 0.0 : 30.0, 0.0, 0.0), 20).length() < 1e-9, "a teleport is not a speed");
		check(ahead(tick -> new Vec3(0.0, tick % 4 == 0 ? 0.0 : 0.4, 0.0), 20).length() < 1e-9, "hopping on the spot is not led");
	}

	private static void checkSteadyLead() {
		CritterLead near = new CritterLead(java.util.List.of(Vec3.ZERO, new Vec3(1.0, 0.0, 0.0)));
		CritterLead far = new CritterLead(java.util.List.of(Vec3.ZERO, new Vec3(3.0, 0.0, 0.0)));
		CritterLead shown = near;
		double worst = 0.0;
		for (int tick = 0; tick < 60; tick++) {
			CritterLead next = shown.towards(tick % 2 == 0 ? far : near, 0.15);
			if (tick > 30) worst = Math.max(worst, next.at(4.0).distanceTo(shown.at(4.0)));
			shown = next;
		}
		check(worst < 0.25, "a guess jumping 2 blocks every tick barely moves the marker");
		shown = near;
		for (int tick = 0; tick < 10; tick++) shown = shown.towards(far, 0.15);
		check(shown.at(4.0).x > 2.5, "a real change is followed within half a second");
		check(CritterLead.STILL.at(17.0).length() == 0.0 && far.at(99.0).x == 3.0, "a lead ends at its last point");
	}

	/** The two bee nests labelled in the screenshot the map was made from: pixel in it, less the crop, over its width. */
	private static void checkSafariPicture() {
		onPicture(-0.5, 81.5, 60.5, (1525.5 - 756) / 1200, (468.5 - 16) / 1200);
		onPicture(-21.5, 68.5, 39.5, (1418.5 - 756) / 1200, (580.5 - 16) / 1200);
	}

	private static void onPicture(double x, double y, double z, double u, double v) {
		var at = SafariMapPicture.at(x, y, z);
		check(Math.abs(at.x - u) < 0.004 && Math.abs(at.y - v) < 0.004, "a known spot is where the picture shows it");
	}

	/** Expected movement over the next ticks for a critter seen at ticks 0 to 12. */
	private static Vec3 ahead(java.util.function.IntFunction<Vec3> seen, int ticks) {
		CritterMotion motion = new CritterMotion();
		for (int tick = 0; tick <= 12; tick++) motion.add(seen.apply(tick));
		Vec3 sum = Vec3.ZERO;
		for (Vec3 step : motion.steps().subList(0, ticks)) sum = sum.add(step);
		return sum;
	}

	private static void meets(Vec3 offset, Vec3 velocity, double delay, String name) {
		Vec3 target = EYE.add(offset);
		CapsuleFlight.Aim aim = CapsuleFlight.aim(EYE, ticks -> target.add(velocity.scale(ticks + delay)));
		check(aim != null, name + " has an aim");
		check(Math.abs(aim.getDirection().length() - 1.0) < 1e-6, name + " direction is a unit vector");
		Vec3 capsule = CapsuleFlight.point(EYE, aim.getDirection(), aim.getTicks());
		Vec3 critter = target.add(velocity.scale(aim.getTicks() + delay));
		check(capsule.distanceTo(critter) < 1e-3, name + " capsule meets the critter");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
