package geiler.addons.client.presentation;

import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Show Arm With Item: the fist is placed on the grip point of the item as it is finally drawn, seen from the camera. */
public final class ItemArmAnchorChecks {
	private ItemArmAnchorChecks() { }

	public static void run() {
		Vector3f right = ItemArmAnchor.fist(1f);
		Vector3f left = ItemArmAnchor.fist(-1f);
		check(right.isFinite() && right.x > 0f && right.z < 0f, "the idle right fist is in front of the camera, to the right: " + right);
		check(close(left, new Vector3f(-right.x, right.y, right.z)), "the left fist mirrors the right one");

		Matrix4f hand = new Matrix4f().translate(0.56f, -0.52f, -0.72f);
		Matrix4f display = new Matrix4f(hand).translate(0.07f, 0.2f, 0.07f).rotateY(-1.57f).rotateZ(0.44f).scale(0.68f)
			.translate(-0.5f, -0.5f, -0.5f);
		check(onGrip(hand, display, 1f), "the fist lines up with the grip");
		Vector3f resting = offset(hand, display, 1f, 1f);

		// A swing, eat or stab turns the hand and the item together: the arm keeps its place in the hand.
		Matrix4f motion = new Matrix4f().translate(-0.2f, 0.1f, -0.3f).rotateX(-0.4f).rotateY(0.4f);
		Matrix4f movedHand = new Matrix4f(motion).mul(hand);
		Matrix4f movedItem = new Matrix4f(motion).mul(display);
		check(onGrip(movedHand, movedItem, 1f) && !close(offset(movedHand, movedItem, 1f, 1f), resting),
			"the fist stays on the grip through an item animation");

		Matrix4f small = new Matrix4f(display).translate(0.5f, 0.5f, 0.5f).scale(0.3f).translate(-0.5f, -0.5f, -0.5f);
		check(onGrip(hand, small, 1f) && !close(offset(hand, small, 1f, 1f), resting), "a smaller item pulls the hand along");
		check(onGrip(hand, small, 1f, 0.3f), "an arm sized with the item still holds it");
		// The camera's rotation sits in front of every pose; it must not move the arm.
		Matrix4f camera = new Matrix4f().rotateY(2.3f).rotateX(0.5f);
		check(ItemArmAnchor.place(camera, new Matrix4f(camera).mul(hand), new Matrix4f(camera).mul(display), 1f, 1f)
			.offset.distance(resting) < 1.0e-4f, "looking around does not move the arm");
		Matrix4f cube = new Matrix4f(hand).rotateY(0.785f).scale(0.4f).translate(-0.5f, -0.5f, -0.5f);
		Vector3f held = ItemArmAnchor.grip(cube, true, 1f);
		Vector3f middle = cube.transformPosition(new Vector3f(0.5f, 0.25f, 0.5f));
		check(Math.abs(held.x - middle.x - 0.4f * 0.7071f) < 1.0e-3f && Math.abs(held.y - middle.y) < 1.0e-5f
			&& Math.abs(ItemArmAnchor.grip(cube, true, -1f).x - middle.x + 0.4f * 0.7071f) < 1.0e-3f,
			"a block is held low on its outer side, whichever hand: " + held);
		check(onGrip(new Matrix4f().translate(-0.56f, -0.52f, -0.72f), display, -1f), "the left main hand too");
		check(ItemArmAnchor.place(new Matrix4f(), new Matrix4f().scale(0f), display, 1f, 1f) == null, "a hand scaled to nothing draws no arm");
		check(ItemArmAnchor.place(new Matrix4f(), hand, new Matrix4f().translate(0f, 0f, 1f), 1f, 1f) == null, "nor an item behind the camera");
	}

	private static boolean onGrip(Matrix4f hand, Matrix4f item, float side) {
		return onGrip(hand, item, side, 1f);
	}

	private static boolean onGrip(Matrix4f hand, Matrix4f item, float side, float scale) {
		ItemArmAnchor.Placement placement = ItemArmAnchor.place(new Matrix4f(), hand, item, side, scale);
		if (placement == null) return false;
		Vector3f fist = hand.transformPosition(ItemArmAnchor.fist(side).mul(placement.scale).add(placement.offset));
		Vector3f grip = ItemArmAnchor.grip(item);
		// Same point on screen, nearer than the item so the hand covers it, and sized as at the empty hand's own depth.
		return fist.z > grip.z && fist.z < 0f
			&& Math.abs(placement.scale / scale - fist.z / ItemArmAnchor.fist(side).z) < 1.0e-4f
			&& Math.abs(fist.x / fist.z - grip.x / grip.z) < 1.0e-4f && Math.abs(fist.y / fist.z - grip.y / grip.z) < 1.0e-4f;
	}

	private static Vector3f offset(Matrix4f hand, Matrix4f item, float side, float scale) {
		return ItemArmAnchor.place(new Matrix4f(), hand, item, side, scale).offset;
	}

	private static boolean close(Vector3f a, Vector3f b) {
		return a.distance(b) < 1.0e-4f;
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
