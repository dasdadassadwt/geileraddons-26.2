package geiler.addons.client.cosmetics;

import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.List;

/** Pizza on a Stick (HAT slot): model budget, hanging slice, pendulum physics and the zombie arm pose. */
public final class PizzaRodChecks {
	private PizzaRodChecks() { }

	public static void run() {
		checkCatalog();
		checkBudget();
		checkHangsDown();
		checkPendulum();
		checkPose();
		checkOutOfReach();
		checkSpeedZero();
	}

	private static void check(boolean ok, String what) {
		if (!ok) throw new AssertionError("PizzaRodChecks: " + what);
	}

	private static List<CosmeticRig.Placement> place(CosmeticPiece piece, float seconds) {
		return CosmeticRig.place(CosmeticLoadout.of(List.of(piece)), CosmeticRig.Motion.standing(seconds, 7));
	}

	private static void checkCatalog() {
		CosmeticStyle style = CosmeticStyle.byId(CosmeticSlot.HAT, "pizza_rod");
		check(style == CosmeticStyle.PIZZA_ROD, "pizza_rod is a HAT style");
		check(CosmeticStyle.byLabel("Pizza on a Stick") == CosmeticStyle.PIZZA_ROD, "label resolves");
		CosmeticLoadout builtIn = BuiltInCosmetics.LOADOUTS.get("ich_liebe_pizza1");
		check(builtIn != null && builtIn.piece(CosmeticSlot.HAT) != null
			&& builtIn.piece(CosmeticSlot.HAT).style() == CosmeticStyle.PIZZA_ROD, "Ich_liebe_Pizza1 has Pizza on a Stick built in");
		for (String key : BuiltInCosmetics.LOADOUTS.keySet()) check(key.equals(key.toLowerCase(java.util.Locale.ROOT)), "built-in keys are lower case");
	}

	/** The most detailed cosmetic still has to stay cheap with many players: bounded draws and faces. */
	private static void checkBudget() {
		CosmeticPiece piece = CosmeticPiece.of(CosmeticStyle.PIZZA_ROD);
		int maxPlacements = 0;
		int maxFaces = 0;
		for (int i = 0; i < 60; i++) {
			List<CosmeticRig.Placement> placements = place(piece, i * 0.137f);
			int faces = 0;
			for (CosmeticRig.Placement p : placements) faces += p.mesh().faceCount();
			maxPlacements = Math.max(maxPlacements, placements.size());
			maxFaces = Math.max(maxFaces, faces);
		}
		check(maxPlacements >= 14 && maxPlacements <= 64, "placement count bounded (" + maxPlacements + ")");
		check(maxFaces <= 9000, "face budget (" + maxFaces + ")");
		check(PizzaRodModels.SLICE.faceCount() > 300, "slice is detailed (" + PizzaRodModels.SLICE.faceCount() + " faces)");
	}

	/** Whatever the head pitch, the string hangs straight down in the parent (body) frame when the swing is zero. */
	private static void checkHangsDown() {
		CosmeticPiece piece = CosmeticPiece.of(CosmeticStyle.PIZZA_ROD);
		for (float pitch : new float[] {-1.2f, -0.5f, 0f, 0.4f, 1.0f}) {
			PizzaRodMotion.Pose pose = PizzaRodMotion.Pose.still(pitch);
			Matrix4f head = new Matrix4f().rotateX(pitch);
			Vector3f tip = head.transformPosition(PizzaRodRig.tip(piece, pose).transformPosition(new Vector3f()));
			Vector3f slice = head.transformPosition(PizzaRodRig.slice(piece, pose).transformPosition(new Vector3f()));
			check(slice.y > tip.y + 4f, "slice hangs below the rod tip at pitch " + pitch);
			check(Math.abs(slice.z - tip.z) < 0.01f && Math.abs(slice.x - tip.x) < 0.01f,
				"string is vertical at pitch " + pitch + " (" + tip + " -> " + slice + ")");
		}
		// Rest pose: the slice hangs in front of the face, top at about eye-to-mouth height.
		Matrix4f s = PizzaRodRig.slice(piece, PizzaRodMotion.Pose.still(0f));
		Vector3f crust = s.transformPosition(new Vector3f(0f, 1.5f, 0f));
		check(crust.z < -10f && crust.z > -22f, "slice hangs in front of the face (z " + crust.z + ")");
		check(crust.y > -5.5f && crust.y < -1.5f, "crust sits between eye and mouth height (y " + crust.y + ")");
	}

	/** A walking start then stop swings the slice forward, it decays, and a teleport or long pause resets calmly. */
	private static void checkPendulum() {
		int id = 424242;
		PizzaRodMotion.forget(id);
		float t = 0f;
		double z = 0;
		float maxFore = 0f;
		float maxAbs = 0f;
		for (int i = 0; i < 240; i++) { // 2 s walking south (+z, yaw 0 = facing +z)
			t += 1f / 120f;
			z += 4.3 / 120.0;
			PizzaRodMotion.update(id, t, 0, 64, z, 0f, 1f, false);
		}
		for (int i = 0; i < 120; i++) { // sudden stop
			t += 1f / 120f;
			PizzaRodMotion.update(id, t, 0, 64, z, 0f, 0f, false);
			PizzaRodMotion.Pose p = PizzaRodMotion.pose(id);
			maxFore = Math.max(maxFore, p.swingFore());
			maxAbs = Math.max(maxAbs, Math.abs(p.swingFore()) + Math.abs(p.swingSide()));
		}
		check(maxFore > 0.12f, "stopping swings the slice forward (" + maxFore + ")");
		check(maxAbs < 1.3f, "swing stays bounded (" + maxAbs + ")");
		for (int i = 0; i < 1200; i++) {
			t += 1f / 60f;
			PizzaRodMotion.update(id, t, 0, 64, z, 0f, 0f, false);
		}
		check(Math.abs(PizzaRodMotion.pose(id).swingFore()) < 0.08f, "swing settles while standing");
		PizzaRodMotion.update(id, t + 0.016f, 500, 64, 500, 0f, 0f, false); // teleport
		check(Math.abs(PizzaRodMotion.pose(id).swingFore()) < 0.1f, "teleport does not fling the slice");
		float rod = 0f;
		for (int i = 0; i < 60; i++) { // jump: head rises fast
			t += 1f / 60f;
			PizzaRodMotion.update(id, t, 500, 64 + Math.min(1.2, i * 0.08), 500, 0f, 0f, true);
			rod = Math.max(rod, Math.abs(PizzaRodMotion.pose(id).bend()));
		}
		check(rod > 0.03f && rod < 0.6f, "a jump bends the rod a bounded amount (" + rod + ")");
		PizzaRodMotion.forget(id);
	}

	private static void checkPose() {
		float lowest = 9f;
		float highest = -9f;
		for (int i = 0; i < 400; i++) {
			PizzaRodBody.Arms a = PizzaRodBody.arms(i * 0.05f, 0f, 0f);
			lowest = Math.min(lowest, Math.min(a.rightX(), a.leftX()));
			highest = Math.max(highest, Math.max(a.rightX(), a.leftX()));
			check(a.rightY() <= 0.05f && a.leftY() >= -0.05f, "arms aim inward toward the slice");
		}
		check(lowest > -2.3f && highest < -1.0f, "ground arms point forward like a zombie (" + lowest + ".." + highest + ")");
		check(highest - lowest > 0.45f, "arms flail (" + (highest - lowest) + ")");
		PizzaRodBody.Arms ground = PizzaRodBody.arms(1f, 0f, 0f);
		PizzaRodBody.Arms air = PizzaRodBody.arms(1f, 0f, 1f);
		check(air.rightX() + air.leftX() < ground.rightX() + ground.leftX() - 1f, "jumping raises the arms toward the slice");
		PizzaRodBody.Arms a0 = PizzaRodBody.arms(1f, 0f, 0f);
		PizzaRodBody.Arms a1 = PizzaRodBody.arms(1f + (float) Math.PI, 0f, 0f);
		check(Math.abs(a0.rightX() - a1.leftX()) < 0.25f, "left and right alternate half a cycle apart");
		check(PizzaRodBody.lean(1f, 0f) > PizzaRodBody.lean(0f, 0f) + 0.1f, "walking leans toward the pizza");
		check(PizzaRodBody.headWeight(0f, 0f) > 0.3f && PizzaRodBody.headWeight(1f, 0f) < 0.05f, "head tracks only while idle");
	}

	/** Fingertips at the most stretched flail never reach the slice while standing. */
	private static void checkOutOfReach() {
		Matrix4f slice = PizzaRodRig.slice(CosmeticPiece.of(CosmeticStyle.PIZZA_ROD), PizzaRodMotion.Pose.still(0f));
		float sliceBack = slice.transformPosition(new Vector3f(0f, 5f, 1f)).z; // back face of the slice body
		for (int i = 0; i < 200; i++) {
			PizzaRodBody.Arms a = PizzaRodBody.arms(i * 0.07f, 0f, 0f);
			for (int side = 0; side < 2; side++) {
				float x = side == 0 ? a.rightX() : a.leftX();
				float y = side == 0 ? a.rightY() : a.leftY();
				float lunge = side == 0 ? a.rightLunge() : a.leftLunge();
				Vector3f hand = new Matrix4f().translate(side == 0 ? -5f : 5f, 2f, -lunge).rotateY(y).rotateX(x)
					.transformPosition(new Vector3f(0f, 12f, 0f));
				check(hand.z > sliceBack + 0.5f, "hand stays just out of reach (hand z " + hand.z + ", slice " + sliceBack + ")");
			}
		}
		check(sliceBack > -18f, "slice is not far away either (" + sliceBack + ")");
	}

	private static void checkSpeedZero() {
		CosmeticPiece b = CosmeticPiece.of(CosmeticStyle.PIZZA_ROD);
		CosmeticPiece frozen = new CosmeticPiece(b.style(), b.color(), b.color2(), b.size(), b.up(), b.back(), 0f);
		List<CosmeticRig.Placement> p0 = place(frozen, 0.3f);
		List<CosmeticRig.Placement> p1 = place(frozen, 2.9f);
		check(p0.size() == p1.size(), "speed 0: same parts");
		for (int i = 0; i < p0.size(); i++) {
			check(p0.get(i).transform().equals(p1.get(i).transform(), 1e-4f), "speed 0 freezes part " + i);
		}
	}
}
