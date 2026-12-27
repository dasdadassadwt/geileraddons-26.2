package geiler.addons.client.lod;

import geiler.addons.client.module.Category;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Offline checks for Island LODs: phase 0 rules (reach, far plane, fog, module) and the phase 1 pure core. */
public final class IslandLodChecks {
	private IslandLodChecks() { }

	public static void run() {
		reach();
		farPlane();
		fog();
		module();
		keysAndEligibility();
		shell();
		digest();
		storeRoundTrip();
		changeDetection();
		keepKnownBorders();
		identity();
		regionGrid();
		keyResolution();
		islandSwitch();
		writeSchedule();
		tickLoad();
		shellVolume();
		shortDigest();
		mesher();
		ambientOcclusion();
		directionCull();
		fade();
		meshOptions();
		handoff();
		handback();
		swapWhileTurningOrBuilding();
		meshOrder();
		noDistanceCap();
		customFog();
		vanillaFadeSkipped();
	}

	/** Vanilla fades new sections in from fog colour (white by day) in front of the far terrain; covered chunks skip it. */
	private static void vanillaFadeSkipped() {
		try {
			String mixin = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "java", "geiler", "addons",
				"client", "mixin", "RenderSectionLodFadeMixin.java"));
			String registry = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "resources",
				"geileraddons.client.mixins.json"));
			check(mixin.contains("\"getVisibility\"") && mixin.contains("FarTerrainRenderer.coversSection("),
				"section fade-in is skipped where far terrain covers the chunk");
			check(registry.contains("\"RenderSectionLodFadeMixin\""), "the fade-skip mixin is registered");
		} catch (java.io.IOException error) {
			check(false, "fade-skip mixin sources readable: " + error);
		}
	}

	/** Face Shading and Corner Shading settings: off leaves the colour at full tint. */
	private static void meshOptions() {
		int up = ShellExtractor.FACE_UP;
		int north = ShellExtractor.FACE_NORTH;
		ChunkRecord c = chunk(0, 0,
			new int[] {ShellExtractor.pack(5, 124, 5, up | north), ShellExtractor.pack(6, 125, 5, up), ShellExtractor.pack(5, 125, 6, up)},
			new int[] {0, 0, 0}, new int[3]);
		FarMesher.LayerMesh flat = FarMesher.mesh(0, 0, List.of(c), new FakeQuads(), new FarMesher.MeshOptions(false, false))
			.getLayers()[FarMesher.LAYER_SOLID];
		java.nio.ByteBuffer v = flat.getVertices().duplicate().order(java.nio.ByteOrder.nativeOrder());
		boolean allWhite = true;
		for (int q = 0; q < flat.getQuadCount() * 4; q++) allWhite &= v.getInt(q * FarMesher.VERTEX_BYTES + 12) == 0xFFFFFFFF;
		check(allWhite, "face and corner shading off: every untinted vertex keeps full brightness");
		FarMesher.LayerMesh aoOnly = FarMesher.mesh(0, 0, List.of(c), new FakeQuads(), new FarMesher.MeshOptions(false, true))
			.getLayers()[FarMesher.LAYER_SOLID];
		java.nio.ByteBuffer a = aoOnly.getVertices().duplicate().order(java.nio.ByteOrder.nativeOrder());
		int first = aoOnly.getFirsts()[RegionGrid.slotOf(0, 0) * 6 + FarMesher.DIR_UP] * 4 * FarMesher.VERTEX_BYTES;
		check((a.get(first + 2 * FarMesher.VERTEX_BYTES + 12) & 0xFF) == (int) (255 * 0.4f), "corner shading alone still darkens inner corners");
		int northFirst = aoOnly.getFirsts()[RegionGrid.slotOf(0, 0) * 6 + FarMesher.DIR_NORTH] * 4 * FarMesher.VERTEX_BYTES;
		check((a.get(northFirst + 12) & 0xFF) == 255, "face shading off: a north face is not dimmed to 0.8");
	}

	/** Handoff: far terrain stays until vanilla has shown the chunk for the hold time, then stays hidden while in range. */
	private static void handoff() {
		long hold = FarTerrainRules.HANDOFF_HOLD_MS;
		long s = FarTerrainRules.handoff(0L, true, true, 1000L);
		check(s == 1000L && !FarTerrainRules.handedOff(s), "first frame vanilla shows the chunk: far terrain stays (no gap)");
		s = FarTerrainRules.handoff(s, true, false, 1100L);
		check(s == 0L, "vanilla drops the chunk during the hold: the clock restarts");
		s = FarTerrainRules.handoff(0L, true, true, 2000L);
		s = FarTerrainRules.handoff(s, true, true, 2000L + hold - 1);
		check(!FarTerrainRules.handedOff(s), "still inside the hold");
		s = FarTerrainRules.handoff(s, true, true, 2000L + hold);
		check(FarTerrainRules.handedOff(s), "shown for the whole hold: far terrain hides");
		s = FarTerrainRules.handoff(s, true, false, 5000L);
		check(FarTerrainRules.handedOff(s), "a recompile or fade does not bring the far terrain back at once (no flicker)");
		s = FarTerrainRules.handoff(s, false, false, 6000L);
		check(s == 0L && !FarTerrainRules.handedOff(s), "out of range or unloaded: far terrain returns at once");
	}

	/** Vanilla chunks that stop drawing (fast flight, a missed section) hand the chunk back to the far terrain. */
	private static void swapWhileTurningOrBuilding() {
		check(FarTerrainRules.HANDOFF_HOLD_MS <= 300L, "the swap to real terrain is quick once a chunk is built");
		check(FarTerrainRules.holdWhileGrowing(1000L, 2, 3) == 0L, "a chunk still gaining sections starts its hold over");
		check(FarTerrainRules.holdWhileGrowing(1000L, 3, 3) == 1000L && FarTerrainRules.holdWhileGrowing(1000L, 3, 2) == 1000L,
			"a chunk that gains no section keeps its hold");
		check(FarTerrainRules.holdWhileGrowing(FarTerrainRules.HANDED_OFF, 2, 3) == FarTerrainRules.HANDED_OFF,
			"a late section does not bring far terrain back");
		check(FarTerrainRules.outOfView(FarTerrainRules.HANDED_OFF, true) == FarTerrainRules.HANDED_OFF,
			"turning away and back keeps real terrain");
		check(FarTerrainRules.outOfView(FarTerrainRules.HANDED_OFF, false) == 0L, "a chunk that unloads out of view goes back to far terrain");
		check(FarTerrainRules.outOfView(1000L, true) == 0L, "an unfinished hold starts over in view");
	}

	/** Regions no real terrain covers come first, then the nearest. */
	private static void meshOrder() {
		long near = 0L;
		long mid = 2L << 32;
		long far = 5L << 32;
		var dirty = new it.unimi.dsi.fastutil.longs.LongOpenHashSet(new long[] {near, mid, far});
		check(MeshOrder.next(dirty, 0, 0, key -> key == near) == mid, "the nearest uncovered region is meshed before a covered nearer one");
		check(MeshOrder.next(dirty, 0, 0, key -> false) == near && MeshOrder.next(dirty, 0, 0, key -> true) == near,
			"without a difference in cover the nearest goes first");
		long west = (-1L << 32) | 0xFFFFFFFFL;
		check(MeshOrder.next(new it.unimi.dsi.fastutil.longs.LongOpenHashSet(new long[] {west, far}), -1, -1, key -> true) == west,
			"negative region coordinates unpack correctly");
	}

	private static void handback() {
		long delay = FarTerrainRules.HANDBACK_DELAY_MS;
		check(delay == 500L, "far terrain returns after vanilla has not drawn the chunk for half a second");
		long s = FarTerrainRules.handoff(0L, true, true, 1000L);
		s = FarTerrainRules.handoff(s, true, true, 1000L + FarTerrainRules.HANDOFF_HOLD_MS);
		check(s == FarTerrainRules.HANDED_OFF, "the chunk is handed to vanilla");
		s = FarTerrainRules.handoff(s, true, false, 5000L);
		check(FarTerrainRules.handedOff(s), "the first frame vanilla stops drawing the chunk: far terrain waits");
		s = FarTerrainRules.handoff(s, true, false, 5000L + delay - 1);
		check(FarTerrainRules.handedOff(s), "still inside the handback delay");
		long recovered = FarTerrainRules.handoff(s, true, true, 5000L + delay - 1);
		check(recovered == FarTerrainRules.HANDED_OFF, "vanilla draws it again inside the delay: stays handed off");
		s = FarTerrainRules.handoff(s, true, false, 5000L + delay);
		check(s == 0L && !FarTerrainRules.handedOff(s), "vanilla gone for the whole delay: the far terrain draws again");
		long lost = FarTerrainRules.handoff(FarTerrainRules.HANDED_OFF, true, false, 7000L);
		check(FarTerrainRules.handoff(lost, false, false, 7100L) == 0L, "leaving the range resets a pending handback at once");
		check(FarTerrainRules.handoff(lost, true, false, 7000L + delay - 1) == lost,
			"the loss time is kept while vanilla stays gone");
	}

	/** Custom Fog: the player's own start and end, in blocks, replace the far pass fog band. */
	private static void customFog() {
		float[] normal = FarTerrainRules.customFog(256f, 1024f);
		check(normal[0] == 256f && normal[1] == 1024f, "a valid band passes through unchanged");
		float[] inverted = FarTerrainRules.customFog(500f, 100f);
		check(inverted[0] == 500f && inverted[1] == 501f, "an end at or before the start is pushed one block past it");
		float[] huge = FarTerrainRules.customFog(5000f, 6000f);
		check(huge[0] == 4095f && huge[1] == 4096f, "start is capped at 4095 and end at 4096 so the band stays valid");
		float[] negative = FarTerrainRules.customFog(-20f, 50f);
		check(negative[0] == 0f && negative[1] == 50f, "a negative start becomes 0");
		float[] broken = FarTerrainRules.customFog(Float.NaN, Float.POSITIVE_INFINITY);
		check(broken[0] == 0f && broken[1] == 256f, "a non-finite setting falls back to a 0..256 band instead of NaN fog");

		var module = IslandLodModule.INSTANCE;
		var toggle = module.booleanSettings().stream().filter(s -> s.name().equals("Custom Fog")).findFirst().orElse(null);
		var start = module.numberSettings().stream().filter(s -> s.name().equals("Fog Start")).findFirst().orElse(null);
		var end = module.numberSettings().stream().filter(s -> s.name().equals("Fog End")).findFirst().orElse(null);
		check(toggle != null && start != null && end != null, "Custom Fog, Fog Start and Fog End are settings of Island LODs");
		if (toggle == null || start == null || end == null) return;
		boolean savedToggle = toggle.value();
		float savedStart = start.value();
		float savedEnd = end.value();
		try {
			toggle.reset();
			start.reset();
			end.reset();
			check(!toggle.value() && start.value() == 256f && end.value() == 1024f
					&& start.min() == 0f && start.max() == 2048f && end.min() == 16f && end.max() == 4096f,
				"Custom Fog is off by default with a 256 to 1024 block band and sliders in blocks");
		} finally {
			toggle.setValue(savedToggle);
			start.setValue(savedStart);
			end.setValue(savedEnd);
		}
		var fade = module.booleanSettings().stream().filter(s -> s.name().equals("Fade In")).findFirst().orElse(null);
		check(fade != null, "Fade In is still a setting");
		if (fade != null) {
			boolean savedFade = fade.value();
			try {
				fade.reset();
				check(!fade.value(), "Fade In is off by default");
			} finally {
				fade.setValue(savedFade);
			}
		}
	}
	/** The Max Distance setting is gone: every cached region is drawn, whatever its distance. */
	private static void noDistanceCap() {
		check(FarTerrainRules.fadeVisibility(0L, false) == 1f, "fade-in off: a new region shows at once");
		check(IslandLodModule.INSTANCE.numberSettings().stream().noneMatch(setting -> setting.name().equals("Max Distance")),
			"Island LODs has no distance cap setting");
		try {
			String renderer = java.nio.file.Files.readString(java.nio.file.Path.of("src", "client", "kotlin", "geiler", "addons",
				"client", "lod", "FarTerrainRenderer.kt"));
			check(!renderer.contains("withinRange") && !renderer.contains("maxDistanceChunks"),
				"culling no longer compares a region against a distance cap");
		} catch (java.io.IOException error) {
			check(false, "far terrain renderer source readable: " + error);
		}
	}

	// ---- Phase 3: mesher and renderer rules ----

	/** A unit quad facing [dir] with the given layer; positions only need to be distinct for the checks. */
	private static FarMesher.QuadData quad(int dir, int layer, boolean tinted, boolean shade) {
		float[] pos = {0, 1, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0};
		float[] uv = {0.1f, 0.2f, 0.1f, 0.3f, 0.2f, 0.3f, 0.2f, 0.2f};
		return new FarMesher.QuadData(pos, uv, tinted, shade, layer, dir);
	}

	private static final class FakeQuads implements FarMesher.QuadSource {
		// palette: 0 stone (one cull quad per face), 1 grass (tinted top), 2 water (fluid top), 3 flower (loose quad)
		@Override public List<FarMesher.QuadData> faceQuads(int paletteId, int dir) {
			if (paletteId == 0) return List.of(quad(dir, FarMesher.LAYER_SOLID, false, true));
			if (paletteId == 1) return List.of(quad(dir, FarMesher.LAYER_SOLID, dir == FarMesher.DIR_UP, true));
			return List.of();
		}
		@Override public List<FarMesher.QuadData> looseQuads(int paletteId) {
			return paletteId == 3 ? List.of(quad(FarMesher.DIR_NORTH, FarMesher.LAYER_CUTOUT, false, false)) : List.of();
		}
		@Override public FarMesher.QuadData fluidTop(int paletteId) {
			return paletteId == 2 ? quad(FarMesher.DIR_UP, FarMesher.LAYER_TRANSLUCENT, true, true) : null;
		}
		@Override public float aoShade(int paletteId) {
			return paletteId == 0 || paletteId == 1 ? 0.2f : 1f;
		}
	}

	private static ChunkRecord chunk(int x, int z, int[] blocks, int[] states, int[] tints) {
		return new ChunkRecord(x, z, -4, new long[0], blocks, states, tints);
	}

	private static void mesher() {
		int up = ShellExtractor.FACE_UP;
		// Chunk (0,0): stone with only its top exposed at local 1,70,2 (y relative to section -4, so world y 6).
		ChunkRecord a = chunk(0, 0, new int[] {ShellExtractor.pack(1, 70, 2, up)}, new int[] {0}, new int[] {0});
		// Chunk (1,0): grass top (tinted), a flower, and two stacked water blocks (only the upper one shows its top).
		ChunkRecord b = chunk(1, 0,
			new int[] {ShellExtractor.pack(0, 70, 0, up | ShellExtractor.FACE_NORTH), ShellExtractor.pack(3, 71, 3, up),
				ShellExtractor.pack(5, 70, 5, up), ShellExtractor.pack(5, 71, 5, up)},
			new int[] {1, 3, 2, 2}, new int[] {0xFF336699, 0, 0xFF0000FF, 0xFF0000FF});
		FarMesher.RegionMesh mesh = FarMesher.mesh(0, 0, java.util.Arrays.asList(a, b), new FakeQuads());
		FarMesher.LayerMesh solid = mesh.getLayers()[FarMesher.LAYER_SOLID];
		check(solid != null && solid.getQuadCount() == 3, "stone top, grass top and grass north: three solid quads");
		int slotA = RegionGrid.slotOf(0, 0);
		int slotB = RegionGrid.slotOf(1, 0);
		check(solid.getCounts()[slotA * 6 + FarMesher.DIR_UP] == 1 && solid.getCounts()[slotB * 6 + FarMesher.DIR_UP] == 1
				&& solid.getCounts()[slotB * 6 + FarMesher.DIR_NORTH] == 1,
			"quads are counted per chunk slot and direction");
		check(solid.getFirsts()[slotB * 6 + FarMesher.DIR_UP] > solid.getFirsts()[slotA * 6 + FarMesher.DIR_UP]
				&& solid.getFirsts()[slotB * 6 + FarMesher.DIR_NORTH] == solid.getFirsts()[slotB * 6 + FarMesher.DIR_UP] + 1,
			"ranges are ordered by chunk slot, then direction, so hidden chunks and directions are contiguous");
		check(solid.getVertices().remaining() == 3 * 4 * FarMesher.VERTEX_BYTES, "28 bytes per vertex, four per quad");
		// First vertex of the stone quad: region origin 0, block x=1, y = -64 + 70 + 1 (quad at model y=1), z=2.
		java.nio.ByteBuffer v = solid.getVertices().duplicate().order(java.nio.ByteOrder.nativeOrder());
		check(v.getFloat(0) == 1f && v.getFloat(4) == 7f && v.getFloat(8) == 2f, "positions are relative to the region origin");
		check(v.getInt(12) == 0xFFFFFFFF, "an untinted top face is white (shade 1.0)");
		check(v.getShort(24) == 0 && v.getShort(26) == 240, "UV2 is sky light only (block 0, sky 15), so far terrain darkens at night like real terrain");
		// Grass top: tint 0x336699 times shade 1.0, stored as RGBA bytes.
		int grassTop = (solid.getFirsts()[slotB * 6 + FarMesher.DIR_UP]) * 4 * FarMesher.VERTEX_BYTES;
		check((v.get(grassTop + 12) & 0xFF) == 0x33 && (v.get(grassTop + 13) & 0xFF) == 0x66 && (v.get(grassTop + 14) & 0xFF) == 0x99,
			"a tinted quad carries the captured tint");
		int grassNorth = grassTop + 4 * FarMesher.VERTEX_BYTES;
		check((v.get(grassNorth + 12) & 0xFF) == (int) (255 * 0.8f), "an untinted north face is shaded 0.8");
		FarMesher.LayerMesh cutout = mesh.getLayers()[FarMesher.LAYER_CUTOUT];
		check(cutout != null && cutout.getQuadCount() == 1, "a loose quad (flower) is drawn once when the block is exposed");
		FarMesher.LayerMesh translucent = mesh.getLayers()[FarMesher.LAYER_TRANSLUCENT];
		check(translucent != null && translucent.getQuadCount() == 1, "water shows one top, never between stacked water blocks");
		check(mesh.getMinY() == -64 + 70 && mesh.getMaxY() == -64 + 72, "the region keeps its height range for culling");
		FarMesher.RegionMesh empty = FarMesher.mesh(5, 5, List.of(), new FakeQuads());
		check(empty.getLayers()[0] == null && empty.getLayers()[1] == null && empty.getLayers()[2] == null, "an empty region has no buffers");
	}

	/** Vanilla smooth-lighting occlusion: a stone top beside a wall (x+) and a wall (z+) darkens toward the inner corner. */
	private static void ambientOcclusion() {
		int up = ShellExtractor.FACE_UP;
		ChunkRecord c = chunk(0, 0,
			new int[] {ShellExtractor.pack(5, 124, 5, up), ShellExtractor.pack(6, 125, 5, up), ShellExtractor.pack(5, 125, 6, up)},
			new int[] {0, 0, 0}, new int[3]);
		FarMesher.LayerMesh solid = FarMesher.mesh(0, 0, List.of(c), new FakeQuads()).getLayers()[FarMesher.LAYER_SOLID];
		java.nio.ByteBuffer v = solid.getVertices().duplicate().order(java.nio.ByteOrder.nativeOrder());
		int first = solid.getFirsts()[RegionGrid.slotOf(0, 0) * 6 + FarMesher.DIR_UP] * 4 * FarMesher.VERTEX_BYTES;
		int[] red = new int[4];
		for (int i = 0; i < 4; i++) red[i] = v.get(first + i * FarMesher.VERTEX_BYTES + 12) & 0xFF;
		// quad() vertices: (x0,z0) (x0,z1) (x1,z1) (x1,z0)
		check(red[0] == 255, "an open corner keeps full brightness");
		check(red[1] == (int) (255 * 0.8f) && red[3] == (int) (255 * 0.8f), "a corner next to one full block is 0.8 (vanilla's four-sample average)");
		check(red[2] == (int) (255 * 0.4f), "an inner corner between two walls is 0.4, the diagonal counted as blocked");
		ChunkRecord lone = chunk(0, 0, new int[] {ShellExtractor.pack(5, 124, 5, up)}, new int[] {0}, new int[1]);
		FarMesher.LayerMesh open = FarMesher.mesh(0, 0, List.of(lone), new FakeQuads()).getLayers()[FarMesher.LAYER_SOLID];
		java.nio.ByteBuffer o = open.getVertices().duplicate().order(java.nio.ByteOrder.nativeOrder());
		check(o.getInt(12) == 0xFFFFFFFF && o.getInt(12 + 2 * FarMesher.VERTEX_BYTES) == 0xFFFFFFFF, "a face with nothing around it is unoccluded");
	}

	private static void directionCull() {
		int all = FarMesher.ALL_DIRECTIONS;
		int above = FarTerrainRules.visibleDirections(32, 200, 32, 0, 60, 0, 64, 100, 64);
		check((above & (1 << FarMesher.DIR_UP)) != 0 && (above & (1 << FarMesher.DIR_DOWN)) == 0,
			"from above, top faces show and bottom faces are skipped");
		check((above & (1 << FarMesher.DIR_NORTH)) != 0 && (above & (1 << FarMesher.DIR_EAST)) != 0,
			"inside the region's x and z span every side direction stays");
		int westOf = FarTerrainRules.visibleDirections(-100, 80, 32, 0, 60, 0, 64, 100, 64);
		check((westOf & (1 << FarMesher.DIR_EAST)) == 0 && (westOf & (1 << FarMesher.DIR_WEST)) != 0,
			"from the west, east-facing faces are skipped");
		int northOf = FarTerrainRules.visibleDirections(32, 80, -100, 0, 60, 0, 64, 100, 64);
		check((northOf & (1 << FarMesher.DIR_SOUTH)) == 0 && (northOf & (1 << FarMesher.DIR_NORTH)) != 0,
			"from the north, south-facing faces are skipped");
		check(FarTerrainRules.visibleDirections(32, 80, 32, 0, 60, 0, 64, 100, 64) == all, "inside the box nothing is skipped");
	}

	private static void fade() {
		check(FarTerrainRules.fadeVisibility(0L) == 0f && FarTerrainRules.fadeVisibility(200L) == 0.5f
				&& FarTerrainRules.fadeVisibility(10_000L) == 1f && FarTerrainRules.fadeVisibility(-5L) == 0f,
			"a new region fades in over 0.4 s");
		check(!FarTerrainRules.chunkShown(0, 0), "a loaded chunk vanilla has not compiled yet (server edge) keeps the far terrain");
		check(!FarTerrainRules.chunkShown(3, 1), "a chunk with a section still fading in from fog colour keeps the far terrain");
		check(FarTerrainRules.chunkShown(1, 0),
			"a chunk with drawn sections and none fading hides its far terrain, even if buried sections never compile");
		check(FarTerrainRules.uploadMore(0, 50L * 1024 * 1024) && FarTerrainRules.uploadMore(1, 1024)
				&& !FarTerrainRules.uploadMore(1, FarTerrainRules.UPLOAD_BYTES_PER_FRAME)
				&& !FarTerrainRules.uploadMore(FarTerrainRules.UPLOADS_PER_FRAME, 0),
			"uploads per frame stop at the byte budget, but the first one always goes");
	}

	// ---- Phase 2: capture and persistence ----

	private static void keyResolution() {
		IslandKeyRules.Resolution hub = IslandKeyRules.resolve("mc.hypixel.net", "hub", "default", false);
		check(hub.getKey() != null && hub.getKey().path().equals("main/hub"), "a static island resolves to group/mode");
		check(IslandKeyRules.resolve("mc.hypixel.net", "crystal_hollows", "p1", false).getKey() == null,
			"an ineligible island has no cache");
		check(IslandKeyRules.resolve("mc.hypixel.net", null, "p1", false).getKey() == null, "no mode, no cache");
		IslandKeyRules.Resolution own = IslandKeyRules.resolve("alpha.hypixel.net", "dynamic", "1234-abcd", false);
		check(own.getKey() != null && own.getKey().path().equals("alpha/dynamic/own_1234-abcd"),
			"the own Private Island is keyed by profile");
		check(IslandKeyRules.resolve("mc.hypixel.net", "garden", "default", false).getKey() == null
				&& IslandKeyRules.resolve("mc.hypixel.net", "garden", null, false).getKey() == null,
			"an own Garden without a known profile is not cached (it could be mixed into another profile)");
		IslandKeyRules.Resolution guest = IslandKeyRules.resolve("mc.hypixel.net", "dynamic", "p1", true);
		check(guest.getKey() == null && guest.getReason().equals("guest"),
			"a guest island is not cached until guest slots exist (phase 6)");
	}

	private static void islandSwitch() {
		IslandSwitch sw = new IslandSwitch(200L);
		check(!sw.update("main/hub", 0L) && sw.getActive() == null, "a new island waits for the debounce");
		check(!sw.update("main/hub", 150L), "still waiting before 200 ms");
		check(sw.update("main/hub", 200L) && "main/hub".equals(sw.getActive()), "switches once stable for 200 ms");
		check(!sw.update("main/hub", 400L), "no repeated switch while the island stays");
		check(!sw.update("main/winter", 500L) && !sw.update("main/hub", 600L) && !sw.update("main/hub", 900L)
				&& "main/hub".equals(sw.getActive()),
			"a short flicker to another island never switches");
		check(!sw.update(null, 1000L) && sw.update(null, 1200L) && sw.getActive() == null, "leaving also debounces");
	}

	private static void writeSchedule() {
		check(!WriteSchedule.due(false, 0L, 0L, 60_000L), "nothing changed, nothing written");
		check(!WriteSchedule.due(true, 10_000L, 10_000L, 14_999L), "waits 5 s after the last change");
		check(WriteSchedule.due(true, 10_000L, 10_000L, 15_000L), "writes 5 s after the last change");
		check(!WriteSchedule.due(true, 10_000L, 39_000L, 39_999L) && WriteSchedule.due(true, 10_000L, 39_000L, 40_000L),
			"an island that keeps changing is still written every 30 s");
	}

	private static void tickLoad() {
		TickLoad load = new TickLoad();
		for (int i = 0; i < 40; i++) load.record(20f);
		check(!load.busy(), "normal ticks allow capture");
		for (int i = 0; i < 40; i++) load.record(120f);
		check(load.busy(), "a run of slow ticks pauses capture");
		for (int i = 0; i < 80; i++) load.record(20f);
		check(!load.busy(), "capture resumes when ticks are fast again");
	}

	private static void shellVolume() {
		int sections = 1;
		int h = 16;
		short[][] center = {fullSection((short) 1)};
		short[][] east = {fullSection((short) 2)};
		short[][] north = {null};
		int[] volume = new int[ShellExtractor.volumeSize(h)];
		int unknown = ShellVolume.fill(volume, sections, center, north, null, null, east);
		check(unknown == (ShellVolume.SIDE_SOUTH | ShellVolume.SIDE_WEST), "missing neighbours are reported as unknown sides");
		check(volume[ShellExtractor.volumeIndex(3, 5, 7)] == 1, "the chunk itself is copied");
		check(volume[ShellExtractor.volumeIndex(16, 5, 7)] == 2, "the east border comes from the east neighbour's x=0");
		check(volume[ShellExtractor.volumeIndex(3, 5, -1)] == 0, "an all-air neighbour section reads as air");
		check(volume[ShellExtractor.volumeIndex(-1, 5, 7)] == ShellExtractor.UNKNOWN
				&& volume[ShellExtractor.volumeIndex(3, 5, 16)] == ShellExtractor.UNKNOWN,
			"a missing neighbour's border is unknown (counts as solid)");
		check(ShellVolume.sideToward(0, 0, 0, -1) == ShellVolume.SIDE_NORTH
				&& ShellVolume.sideToward(0, 0, 0, 1) == ShellVolume.SIDE_SOUTH
				&& ShellVolume.sideToward(0, 0, -1, 0) == ShellVolume.SIDE_WEST
				&& ShellVolume.sideToward(0, 0, 1, 0) == ShellVolume.SIDE_EAST
				&& ShellVolume.sideToward(0, 0, 1, 1) == 0,
			"side bits name the direction from a chunk to its neighbour");
	}

	private static void shortDigest() {
		int[] ints = new int[4096];
		short[] shorts = new short[4096];
		for (int i = 0; i < 4096; i++) {
			ints[i] = i % 3;
			shorts[i] = (short) (i % 3);
		}
		long[] hashes = {SectionDigest.nameHash("minecraft:air"), SectionDigest.nameHash("minecraft:stone"), SectionDigest.nameHash("minecraft:dirt")};
		check(SectionDigest.digest(shorts, hashes) == SectionDigest.digest(ints, hashes), "short and int section ids digest the same");
	}

	private static short[] fullSection(short id) {
		short[] ids = new short[4096];
		java.util.Arrays.fill(ids, id);
		return ids;
	}

	private static void keysAndEligibility() {
		check(IslandKeys.serverGroup("mc.hypixel.net").equals("main") && IslandKeys.serverGroup("alpha.hypixel.net").equals("alpha")
				&& IslandKeys.serverGroup(null).equals("main"),
			"the Alpha network gets its own server group");
		check(new IslandKey("main", "hub", null).path().equals("main/hub")
				&& new IslandKey("alpha", "dynamic", "own:Apple").path().equals("alpha/dynamic/own_Apple"),
			"key paths are group/mode[/slot] with file-safe slots");
		for (String mode : List.of("hub", "dark_auction", "winter", "farming_1", "mining_1", "mining_2", "mining_3",
				"fishing_1", "lotus_atoll", "foraging_1", "foraging_2", "foraging_3", "combat_1", "combat_3", "crimson_isle",
				"dungeon_hub", "rift", "dynamic", "garden")) {
			check(IslandEligibility.eligible(mode), "eligible island: " + mode);
		}
		for (String mode : new String[] {"crystal_hollows", "dungeon", "kuudra", "mineshaft", "safari", "", null}) {
			check(!IslandEligibility.eligible(mode), "ineligible island: " + mode);
		}
		check(IslandEligibility.needsSlot("dynamic") && IslandEligibility.needsSlot("garden") && !IslandEligibility.needsSlot("hub"),
			"only the Private Island and Garden need an owner slot");
	}

	/** A 16 x 4 x 16 test column with a one-block border: -1 outside the loaded world, 0 air, 1 stone, 2 stairs. */
	private static int[] volume(int height) {
		int[] v = new int[ShellExtractor.volumeSize(height)];
		java.util.Arrays.fill(v, ShellExtractor.UNKNOWN);
		for (int x = 0; x < 16; x++) for (int y = 0; y < height; y++) for (int z = 0; z < 16; z++) v[ShellExtractor.volumeIndex(x, y, z)] = 0;
		return v;
	}

	private static void set(int[] v, int height, int x, int y, int z, int state) {
		v[ShellExtractor.volumeIndex(x, y, z)] = state;
	}

	private static void shell() {
		boolean[] air = {true, false, false};
		boolean[] opaque = {false, true, false};
		int h = 4;
		// Flat: a full stone floor at y=0 and y=1 under air. Only the top layer is exposed, only upward;
		// the bottom layer touches the world floor (outside the height) and is exposed downward.
		int[] flat = volume(h);
		for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) {
			set(flat, h, x, 0, z, 1);
			set(flat, h, x, 1, z, 1);
		}
		ShellExtractor.Shell s = ShellExtractor.extract(flat, h, air, opaque);
		check(s.getBlocks().length == 512, "a two-layer floor stores its top and bottom layers only");
		int ups = 0;
		for (int packed : s.getBlocks()) {
			int y = ShellExtractor.unpackY(packed);
			int faces = ShellExtractor.unpackFaces(packed);
			if (y == 1) {
				check(faces == ShellExtractor.FACE_UP, "top layer exposes only its up face (border neighbours unknown count as solid)");
				ups++;
			}
		}
		check(ups == 256, "every top block is stored once");
		// Sealed pocket: an air cell inside a 3x3x3 stone cube exposes the inner faces of its six neighbours.
		int[] pocket = volume(h);
		for (int x = 4; x <= 6; x++) for (int y = 0; y <= 2; y++) for (int z = 4; z <= 6; z++) set(pocket, h, x, y, z, 1);
		set(pocket, h, 5, 1, 5, 0);
		ShellExtractor.Shell p = ShellExtractor.extract(pocket, h, air, opaque);
		boolean innerFound = false;
		for (int packed : p.getBlocks()) {
			if (ShellExtractor.unpackX(packed) == 5 && ShellExtractor.unpackY(packed) == 0 && ShellExtractor.unpackZ(packed) == 5) {
				innerFound = (ShellExtractor.unpackFaces(packed) & ShellExtractor.FACE_UP) != 0;
			}
		}
		check(innerFound, "a sealed pocket keeps its inner faces (no flood fill, as the plan accepts)");
		// Overhang: stone at y=2 over air exposes its down face.
		int[] over = volume(h);
		set(over, h, 8, 2, 8, 1);
		ShellExtractor.Shell o = ShellExtractor.extract(over, h, air, opaque);
		check(o.getBlocks().length == 1 && ShellExtractor.unpackFaces(o.getBlocks()[0]) == 0x3F, "a floating block exposes all six faces");
		// Partial block: stairs next to stone expose the stone face toward them; stairs never hide faces.
		int[] partial = volume(h);
		set(partial, h, 3, 0, 3, 1);
		set(partial, h, 4, 0, 3, 2);
		ShellExtractor.Shell q = ShellExtractor.extract(partial, h, air, opaque);
		for (int packed : q.getBlocks()) {
			if (ShellExtractor.unpackX(packed) == 3) {
				check((ShellExtractor.unpackFaces(packed) & ShellExtractor.FACE_EAST) != 0, "stone keeps its face toward a partial block");
			}
		}
		check(q.getBlocks().length == 2 && q.getStates()[0] != 0 && q.getStates()[1] != 0, "air is never stored");
		// Interior: a block surrounded by stone on all sides is not stored.
		int[] solid = volume(h);
		for (int x = 0; x < 16; x++) for (int y = 0; y < h; y++) for (int z = 0; z < 16; z++) set(solid, h, x, y, z, 1);
		for (int x = -1; x <= 16; x++) for (int z = -1; z <= 16; z++) for (int y = 0; y < h; y++) set(solid, h, x, y, z, 1);
		ShellExtractor.Shell full = ShellExtractor.extract(solid, h, air, opaque);
		for (int packed : full.getBlocks()) {
			int y = ShellExtractor.unpackY(packed);
			check(y == 0 || y == h - 1, "interior blocks of a solid column are never stored");
		}
		int packed = ShellExtractor.pack(15, 4000, 15, 0x3F);
		check(ShellExtractor.unpackX(packed) == 15 && ShellExtractor.unpackY(packed) == 4000 && ShellExtractor.unpackZ(packed) == 15
				&& ShellExtractor.unpackFaces(packed) == 0x3F,
			"packed position and faces round-trip");
	}

	private static void digest() {
		long stone = SectionDigest.nameHash("minecraft:stone");
		long dirt = SectionDigest.nameHash("minecraft:dirt");
		int[] a = new int[4096];
		int[] b = new int[4096];
		for (int i = 0; i < 4096; i++) {
			a[i] = i % 7 == 0 ? 1 : 0;
			b[i] = i % 7 == 0 ? 0 : 1;
		}
		long da = SectionDigest.digest(a, new long[] {stone, dirt});
		long db = SectionDigest.digest(b, new long[] {dirt, stone});
		check(da == db, "the digest is stable when the palette is reordered");
		b[100] = b[100] == 0 ? 1 : 0;
		check(da != SectionDigest.digest(b, new long[] {dirt, stone}), "one changed block changes the digest");
		check(SectionDigest.nameHash("minecraft:stone") == stone, "name hashes are deterministic");
		check(SectionDigest.stateName("minecraft:oak_stairs", Map.of("half", "bottom", "facing", "north"))
				.equals("minecraft:oak_stairs[facing=north,half=bottom]"),
			"state names list properties sorted, so the same state always has the same name");
	}

	private static ChunkRecord record(int x, int z, long digest, int[] blocks, int[] states) {
		return new ChunkRecord(x, z, -4, new long[] {digest}, blocks, states, new int[blocks.length]);
	}

	private static void storeRoundTrip() {
		IslandData data = new IslandData("main/hub");
		int stone = data.paletteId("minecraft:stone");
		int grass = data.paletteId("minecraft:grass_block[snowy=false]");
		check(data.paletteId("minecraft:stone") == stone, "a palette name is stored once");
		ChunkRecord r = new ChunkRecord(3, -7, -4, new long[] {11L, 22L},
			new int[] {ShellExtractor.pack(1, 2, 3, ShellExtractor.FACE_UP)}, new int[] {grass}, new int[] {0xFF79C05A});
		r.setChangeSessions(2);
		r.setVolatile(true);
		r.setUnknownSides(ShellVolume.SIDE_EAST);
		data.put(r);
		data.put(record(4, -7, 5L, new int[0], new int[0]));
		byte[] bytes = IslandStoreFormat.encode(data);
		IslandData back = IslandStoreFormat.decode(bytes);
		check(back != null && back.getKey().equals("main/hub") && back.chunkCount() == 2, "store round trip keeps key and chunks");
		ChunkRecord rb = back.get(3, -7);
		check(rb != null && rb.sameShell(r) && rb.getMinSection() == -4 && rb.getDigests()[1] == 22L && rb.getTints()[0] == 0xFF79C05A
				&& rb.getChangeSessions() == 2 && rb.getVolatile() && rb.getUnknownSides() == ShellVolume.SIDE_EAST,
			"store round trip keeps the shell, digests, tints and change counters");
		check(back.paletteName(rb.getStates()[0]).equals("minecraft:grass_block[snowy=false]"),
			"blocks are stored by name, never by numeric registry id");
		check(IslandStoreFormat.decode(new byte[] {1, 2, 3}) == null, "a corrupt file is ignored");
		byte[] wrong = bytes.clone();
		wrong[7] = (byte) (wrong[7] + 1);
		check(IslandStoreFormat.decode(wrong) == null, "a file from another format version is ignored");
		byte[] flipped = bytes.clone();
		flipped[flipped.length - 1] ^= 1;
		check(IslandStoreFormat.decode(flipped) == null, "a damaged checksum trailer is caught, never loaded as island data");
		data.put(record(3, -7, 99L, new int[0], new int[0]));
		check(data.chunkCount() == 2 && data.get(3, -7).getDigests()[0] == 99L, "a new capture overwrites; one version per chunk");
	}

	private static void changeDetection() {
		IslandData data = new IslandData("main/hub");
		int stone = data.paletteId("minecraft:stone");
		ChangeDetector.Session one = new ChangeDetector.Session(1L);
		int[] extracted = {0};
		int[] shellA = {ShellExtractor.pack(0, 0, 0, ShellExtractor.FACE_UP)};
		int[] shellB = {ShellExtractor.pack(0, 1, 0, ShellExtractor.FACE_UP)};
		check(ChangeDetector.apply(data, 0, 0, new long[] {1L}, () -> { extracted[0]++; return record(0, 0, 1L, shellA, new int[] {stone}); }, one)
				== ChangeDetector.Outcome.NEW, "an unknown chunk is added");
		check(ChangeDetector.apply(data, 0, 0, new long[] {1L}, () -> { extracted[0]++; return record(0, 0, 1L, shellA, new int[] {stone}); }, one)
				== ChangeDetector.Outcome.VERIFIED && extracted[0] == 1,
			"an equal digest verifies the chunk without extracting its shell (stage 1)");
		check(data.get(0, 0).getVerifiedSession() == 1L, "a verified chunk records the session");
		check(ChangeDetector.apply(data, 0, 0, new long[] {2L}, () -> record(0, 0, 2L, shellA, new int[] {stone}), one)
				== ChangeDetector.Outcome.HIDDEN_CHANGE && data.get(0, 0).getDigests()[0] == 2L && one.getChanged() == 0,
			"a change inside rock only refreshes the digest (stage 2)");
		check(ChangeDetector.apply(data, 0, 0, new long[] {3L}, () -> record(0, 0, 3L, shellB, new int[] {stone}), one)
				== ChangeDetector.Outcome.CHANGED && data.get(0, 0).sameShell(record(0, 0, 3L, shellB, new int[] {stone})),
			"a visible change overwrites the record");
		check(data.get(0, 0).getChangeSessions() == 1, "a change is counted once per session");
		ChangeDetector.apply(data, 0, 0, new long[] {4L}, () -> record(0, 0, 4L, shellA, new int[] {stone}), one);
		check(data.get(0, 0).getChangeSessions() == 1, "a second change in the same session is not counted again");
		for (long session = 2; session <= 3; session++) {
			ChangeDetector.Session s = new ChangeDetector.Session(session);
			int[] shell = session % 2 == 0 ? shellB : shellA;
			ChangeDetector.apply(data, 0, 0, new long[] {10L + session}, () -> record(0, 0, 0L, shell, new int[] {stone}), s);
		}
		check(data.get(0, 0).getVolatile(), "a chunk that changed in three sessions is volatile");

		// Torrhus Canyon: trees changed 12 of the first 28 chunks, and the cache of 351 was wiped down to 28.
		IslandData forest = new IslandData("main/foraging_3");
		int leaves = forest.paletteId("minecraft:oak_leaves");
		for (int x = 0; x < 351; x++) forest.put(record(x, 0, 1L, shellA, new int[] {leaves}));
		ChangeDetector.Session regrown = new ChangeDetector.Session(9L);
		for (int x = 0; x < 28; x++) {
			int chunk = x;
			ChangeDetector.apply(forest, chunk, 0, new long[] {2L}, () -> record(chunk, 0, 2L, shellB, new int[] {leaves}), regrown);
		}
		check(regrown.getChanged() == 28 && forest.chunkCount() == 351 && forest.get(350, 0).getDigests()[0] == 1L,
			"regrown trees replace their own chunks and never drop the rest of the island");
	}

	/** A re-capture beside an unloaded east neighbour keeps the east faces the stored record knew (review finding 1). */
	private static void keepKnownBorders() {
		int up = ShellExtractor.FACE_UP;
		int east = ShellExtractor.FACE_EAST;
		ChunkRecord stored = record(0, 0, 1L,
			new int[] {ShellExtractor.pack(15, 1, 4, east), ShellExtractor.pack(15, 3, 2, up | east), ShellExtractor.pack(15, 3, 4, up)},
			new int[] {0, 0, 0});
		// Unknown east counts as solid: the east faces vanish, and the block showing only its east face is dropped.
		ChunkRecord fresh = record(0, 0, 2L, new int[] {ShellExtractor.pack(15, 3, 2, up), ShellExtractor.pack(15, 3, 4, up)}, new int[] {0, 0});
		fresh.setUnknownSides(ShellVolume.SIDE_EAST);
		ChunkRecord kept = ChangeDetector.keepKnownBorders(fresh, stored, ShellVolume.SIDE_EAST, (position, state) -> true);
		check(kept.sameShell(stored), "unchanged border blocks keep their known faces, in extraction order, so nothing reads as changed");
		check(kept.getUnknownSides() == 0 && kept.getDigests()[0] == 2L, "the east side counts as known again and the fresh digest is kept");
		ChunkRecord missed = ChangeDetector.keepKnownBorders(fresh, stored, ShellVolume.SIDE_EAST, (position, state) -> false);
		check(missed.getBlocks().length == 2 && ShellExtractor.unpackFaces(missed.getBlocks()[0]) == (up | east),
			"a border block that changed is not brought back; one still there keeps its face");
		check(missed.getUnknownSides() == ShellVolume.SIDE_EAST, "a missed carry leaves the side unknown so the neighbour's load re-checks it");
		check(ChangeDetector.keepKnownBorders(fresh, stored, 0, (position, state) -> true) == fresh, "nothing lost, nothing merged");
	}

	private static Map<Long, Long> sig(long... pairs) {
		Map<Long, Long> map = new HashMap<>();
		for (int i = 0; i < pairs.length; i += 2) map.put(pairs[i], pairs[i + 1]);
		return map;
	}

	private static void identity() {
		Map<Long, Long> island = sig(1, 10, 2, 20, 3, 30, 4, 40, 5, 50);
		Map<String, Map<Long, Long>> slots = new HashMap<>();
		slots.put("guest:1", island);
		slots.put("guest:2", sig(1, 99, 2, 98, 3, 97, 4, 96, 5, 95));
		check("guest:1".equals(IslandIdentityRules.bestSlot(sig(1, 10, 2, 20, 3, 30, 4, 40, 5, 50), slots)), "the same island reuses its slot");
		check(IslandIdentityRules.bestSlot(sig(1, 11, 2, 21, 3, 31, 4, 41, 5, 51), slots) == null, "a different island gets a new slot");
		check("guest:1".equals(IslandIdentityRules.bestSlot(sig(1, 10, 2, 20, 3, 30, 4, 41, 5, 51, 6, 60), slots)),
			"partial overlap at or above 60 percent of compared chunks still matches");
		check(IslandIdentityRules.bestSlot(sig(1, 10, 2, 20, 3, 31, 4, 41, 5, 51), slots) == null, "40 percent overlap does not match");
		check(IslandIdentityRules.bestSlot(sig(1, 10, 9, 90), slots) == null, "too few compared chunks never match");
		Map<String, Long> used = new HashMap<>();
		for (int i = 0; i < 26; i++) used.put("guest:" + i, (long) i);
		check(IslandIdentityRules.evict(used, IslandIdentityRules.MAX_GUEST_SLOTS).equals(List.of("guest:0", "guest:1")),
			"the least recently used guest slots beyond 24 are evicted");
		check(IslandIdentityRules.ownSlot("Apple").equals("own:Apple"), "own slots are named by profile");
		check(IslandIdentityRules.guestHint("SKYBLOCK GUEST") && !IslandIdentityRules.guestHint("SKYBLOCK") && !IslandIdentityRules.guestHint(null),
			"the scoreboard GUEST title is only a hint for guest islands");
	}

	private static void regionGrid() {
		check(RegionGrid.regionOf(0) == 0 && RegionGrid.regionOf(3) == 0 && RegionGrid.regionOf(4) == 1 && RegionGrid.regionOf(-1) == -1
				&& RegionGrid.regionOf(-4) == -1 && RegionGrid.regionOf(-5) == -2,
			"chunks map to 4x4 regions, rounding down for negative chunks");
		check(RegionGrid.slotOf(5, -1) == 1 + 3 * 4 && RegionGrid.originBlock(-2) == -128, "slot and region origin");
		int[] first = {0, 6, 12, 18};
		int[] count = {6, 6, 6, 6};
		int[] out = new int[8];
		int n = RegionGrid.visibleRanges(first, count, new boolean[] {false, false, true, false}, out);
		check(n == 2 && out[0] == 0 && out[1] == 12 && out[2] == 18 && out[3] == 6, "visible chunk ranges merge when adjacent");
		check(RegionGrid.visibleRanges(new int[] {0, 6}, new int[] {6, 0}, new boolean[] {false, false}, out) == 1 && out[1] == 6,
			"empty ranges are never drawn");
		check(RegionGrid.vanillaDraws(10, 10, 0, 0, 12, true) && !RegionGrid.vanillaDraws(13, 0, 0, 0, 12, true)
				&& !RegionGrid.vanillaDraws(1, 1, 0, 0, 12, false),
			"vanilla draws a chunk only when it is loaded and inside the render distance");
	}

	private static void reach() {
		ChunkReach reach = new ChunkReach();
		check(reach.distinctChunks() == 0 && reach.widthChunks() == 0 && reach.depthChunks() == 0,
			"an empty reach has no chunks and no size");
		reach.add(0, 0);
		reach.add(5, -3);
		reach.add(5, -3);
		reach.add(-2, 7);
		check(reach.distinctChunks() == 3, "the same chunk seen twice counts once");
		check(reach.widthChunks() == 8 && reach.depthChunks() == 11, "size spans min to max inclusive on both axes");
		check(ChunkReach.chebyshev(0, 0, 5, -3) == 5 && ChunkReach.chebyshev(1, 1, -2, 7) == 6,
			"chunk distance is the larger of the two axis distances");
		reach.clear();
		check(reach.distinctChunks() == 0 && reach.widthChunks() == 0, "clear forgets the visit");
	}

	private static void farPlane() {
		check(FarTerrainRules.extendDepthFar(512f, 0f) == 512f, "no request keeps vanilla's far plane");
		check(FarTerrainRules.extendDepthFar(512f, 300f) == 512f, "a nearer request never shrinks the far plane");
		check(FarTerrainRules.extendDepthFar(512f, 900f) == 900f, "a farther request raises the far plane");
		check(FarTerrainRules.extendDepthFar(512f, Float.NaN) == 512f
				&& FarTerrainRules.extendDepthFar(512f, Float.POSITIVE_INFINITY) == 512f,
			"an invalid request is ignored");
		check(FarTerrainRules.extendDepthFar(512f, 1e7f) == FarTerrainRules.MAX_DEPTH_FAR,
			"the far plane is capped so depth precision survives");
		// A slope bias pushes grazing far faces back by blocks of depth, so hidden faces flicker through (distant jitter).
		check(FarTerrainRules.FAR_DEPTH_BIAS_SLOPE == 0f, "far terrain depth bias has no slope term");
		// Float reverse-Z: one constant step is 2^-23 of the depth value, so the push is a fixed fraction of distance.
		double step = Math.abs(FarTerrainRules.FAR_DEPTH_BIAS_CONSTANT) * Math.pow(2, -23);
		check(FarTerrainRules.FAR_DEPTH_BIAS_CONSTANT < 0f && step * 256 >= 0.001 && step * 1024 <= 0.25,
			"constant bias pushes far terrain back by 0.001 to 0.25 blocks across its range");
	}

	private static void fog() {
		float[] kept = FarTerrainRules.renderDistanceFog(112f, 128f, 100f);
		check(kept[0] == 112f && kept[1] == 128f, "fog that already reaches far enough is kept");
		float[] pushed = FarTerrainRules.renderDistanceFog(112f, 128f, 600f);
		check(pushed[1] == 600f && pushed[0] == 584f, "pushed fog ends at the request and keeps vanilla's fade width");
		float[] none = FarTerrainRules.renderDistanceFog(112f, 128f, Float.NaN);
		check(none[0] == 112f && none[1] == 128f, "an invalid request keeps vanilla fog");
		float[] haze = FarTerrainRules.atmosphericFog(0f, 1024f, 2000f);
		check(haze[0] == 0f && haze[1] == 2000f, "air haze ends at the request so far terrain is not fully fogged");
		float[] rain = FarTerrainRules.atmosphericFog(100f, 200f, 1000f);
		check(rain[0] == 500f && rain[1] == 1000f, "air haze keeps its shape when stretched");
		float[] near = FarTerrainRules.atmosphericFog(0f, 1024f, 600f);
		check(near[0] == 0f && near[1] == 1024f, "air haze that already reaches far enough is kept");
		float[] bad = FarTerrainRules.atmosphericFog(0f, 1024f, Float.NaN);
		check(bad[0] == 0f && bad[1] == 1024f, "an invalid request keeps vanilla air haze");
	}

	private static void module() {
		IslandLodModule module = IslandLodModule.INSTANCE;
		check("Island LODs".equals(module.name()) && module.category() == Category.VISUAL && !module.defaultEnabled(),
			"Island LODs is a Visual module that is off by default, like every module");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new IllegalStateException("IslandLodChecks: " + message);
	}
}
