package geiler.addons.client.cosmetics;

import org.joml.Vector3f;

import java.util.List;

/** The broken, cyber, spiked, rune and dual halos (HALO slot). */
public final class HaloChecks {
	private static final CosmeticStyle[] STYLES = {CosmeticStyle.BROKEN_HALO, CosmeticStyle.CYBER_HALO,
		CosmeticStyle.SPIKED_HALO, CosmeticStyle.ORBITING_RUNES, CosmeticStyle.DUAL_HALO};

	private HaloChecks() { }

	public static void run() {
		check(CosmeticSlot.HALO.styles().size() == 6, "the halo slot has the plain halo and five new ones");
		for (CosmeticStyle style : STYLES) {
			CosmeticProfileCodec.Result result = CosmeticProfileCodec.parse(
				"{\"cosmetics\":{\"halo\":{\"style\":\"" + style.getId() + "\"}}}");
			check(result.problems().isEmpty() && result.loadout().piece(CosmeticSlot.HALO).style() == style,
				"hosted halo style " + style.getId() + " parses");
			checkPlacement(style);
		}
		checkBrokenGap();
		CosmeticProfileCodec.Result legacy = CosmeticProfileCodec.parse("{\"cosmetics\":{\"halo\":{}}}");
		check(legacy.problems().isEmpty() && legacy.loadout().piece(CosmeticSlot.HALO).style() == CosmeticStyle.HALO,
			"an old hosted halo without a style is still the plain halo");
	}

	private static List<CosmeticRig.Placement> place(CosmeticStyle style, float seconds) {
		return CosmeticRig.place(CosmeticLoadout.of(List.of(CosmeticPiece.of(style))), CosmeticRig.Motion.standing(seconds, 5));
	}

	/** Above the head, on the head anchor, bounded in count and size, and the main ring moves smoothly. */
	private static void checkPlacement(CosmeticStyle style) {
		for (float seconds = 0f; seconds < 30f; seconds += 0.37f) {
			List<CosmeticRig.Placement> placements = place(style, seconds);
			check(!placements.isEmpty() && placements.size() <= HaloRig.MAX_PLACEMENTS,
				style + " places a bounded number of parts (" + placements.size() + ")");
			Vector3f v = new Vector3f();
			for (CosmeticRig.Placement p : placements) {
				check(p.anchor() == CosmeticRig.Anchor.HEAD, style + " follows the head");
				float[] pos = p.vertexPositions();
				for (int i = 0; i < pos.length; i += 3) {
					p.transform().transformPosition(pos[i], pos[i + 1], pos[i + 2], v);
					check(Float.isFinite(v.x) && v.y < -3f && v.y > -30f && Math.abs(v.x) < 16f && Math.abs(v.z) < 16f,
						style + " stays above the head and near it (" + v + " at t=" + seconds + ")");
				}
			}
			Vector3f a = ringCenterPoint(place(style, seconds));
			Vector3f b = ringCenterPoint(place(style, seconds + 0.01f));
			// The cyber halo's glitch jump is meant to snap; everything else glides.
			check(a.distance(b) < (style == CosmeticStyle.CYBER_HALO ? 1f : 0.3f), style + " ring moves smoothly at t=" + seconds);
		}
	}

	private static Vector3f ringCenterPoint(List<CosmeticRig.Placement> placements) {
		CosmeticRig.Placement ring = placements.get(0);
		float[] pos = ring.vertexPositions();
		return ring.transform().transformPosition(pos[0], pos[1], pos[2], new Vector3f());
	}

	private static void checkBrokenGap() {
		float[] pos = HaloModels.INSTANCE.getBROKEN_RING().positions;
		boolean gap = true;
		for (int i = 0; i < pos.length; i += 3) {
			if (pos[i] > 3f && Math.abs(pos[i + 2]) < 0.5f) gap = false;
		}
		check(gap, "the broken halo has a gap on its +x side");
		for (VoxelMesh mesh : List.of(HaloModels.INSTANCE.getBROKEN_RING(), HaloModels.INSTANCE.getCYBER_RING(),
			HaloModels.INSTANCE.getSPIKED_RING(), HaloModels.INSTANCE.getDUAL_RING(), HaloModels.INSTANCE.getWING())) {
			check(mesh.faceCount() > 20 && mesh.faceCount() < 6000, "halo mesh is detailed and cheap (" + mesh.faceCount() + " faces)");
		}
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
