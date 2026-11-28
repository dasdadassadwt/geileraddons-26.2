package geiler.addons.client.visual;

import java.util.List;

public final class MainMenuScenesChecks {
	private MainMenuScenesChecks() { }

	public static void run() {
		check(PanoramaMath.SCENES.equals(List.of("Desert", "Ocean", "Beach", "Forest", "Clouds", "Fluid")),
			"the scene choices keep the desert first");
		check(PanoramaMath.sceneIndex("Desert") == 0 && PanoramaMath.sceneIndex("Clouds") == 4
			&& PanoramaMath.sceneIndex("Fluid") == 5 && PanoramaMath.sceneIndex("nonsense") == 0,
			"scene indexes match the shader and an unknown scene is the desert");
		check(PanoramaMath.sceneCameraHeight(1, 0.0) > 2f && PanoramaMath.sceneCameraHeight(4, 0.0) > 80f,
			"the ocean camera skims the waves and the clouds camera flies above the layer");
		check(PanoramaMath.sceneCameraHeight(2, 0.0, 1.5f) > PanoramaMath.sceneCameraHeight(2, 0.0, 1f)
			&& PanoramaMath.sceneCameraHeight(2, 0.0, 0.5f) == PanoramaMath.sceneCameraHeight(2, 0.0, 1f)
			&& PanoramaMath.sceneCameraHeight(1, 0.0, 1.5f) == PanoramaMath.sceneCameraHeight(1, 0.0, 1f),
			"only taller beach islands lift the beach camera");

		// Scene settings fill the three vec4s after the dune style: colour rgb plus one number each.
		float[] out = new float[PanoramaMath.PARAM_FLOATS];
		PanoramaMath.DesertLook look = new PanoramaMath.DesertLook(0xFF000000, 0xFF000000, 0xFF000000, 0xFF000000,
			PanoramaMath.DuneStyle.Companion.getDEFAULT(), 1, 0xFF102030, 0xFF405060, 0xFF708090, 1.5f, 0.75f, 1.25f);
		PanoramaMath.writeParams(out, 1f, 1f, 10, 100, PanoramaMath.camera(1.0), 0xFF000000, 0xFF000000, 0xFF000000, look);
		check(PanoramaMath.PARAM_FLOATS == 64, "the block has sixteen vec4s");
		check(Math.abs(out[52] - 0x10 / 255f) < 1e-6 && out[55] == 1.5f
			&& Math.abs(out[56] - 0x40 / 255f) < 1e-6 && out[59] == 0.75f
			&& Math.abs(out[60] - 0x70 / 255f) < 1e-6 && out[63] == 1.25f, "scene colours and numbers land in SceneA to SceneC");
		PanoramaMath.writeParams(out, 1f, 1f, 10, 100, PanoramaMath.camera(1.0), 0xFF000000, 0xFF000000, 0xFF000000,
			PanoramaMath.DesertLook.Companion.getDEFAULT());
		check(out[55] == 1f && out[59] == 1f && out[63] == 1f, "without scene settings every scene number is neutral");

		FluidSim sim = new FluidSim(32, 18);
		sim.splat(8f, 9f, 40f, 0f, 1f, 0.5f, 0.2f, 2f);
		check(sim.dye[0][sim.index(8, 9)] > 0.5f, "a splat adds dye");
		for (int i = 0; i < 20; i++) sim.step(1f / 30f, 0.6f, 20);
		check(sim.maxDivergence() < 0.5f, "the projection keeps the flow nearly divergence-free");
		float right = 0f;
		float left = 0f;
		for (int y = 1; y <= 18; y++) {
			for (int x = 1; x <= 4; x++) left += sim.dye[0][sim.index(x, y)];
			for (int x = 11; x <= 20; x++) right += sim.dye[0][sim.index(x, y)];
		}
		check(right > left, "dye pushed to the right drifts right");
		boolean finite = true;
		for (float value : sim.dye[0]) finite &= Float.isFinite(value) && value >= -1e-3f && value <= 1.6f;
		check(finite, "dye stays finite and bounded");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("MainMenuScenesChecks: " + message);
	}
}
