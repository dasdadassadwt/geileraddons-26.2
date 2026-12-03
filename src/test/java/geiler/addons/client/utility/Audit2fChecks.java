package geiler.addons.client.utility;

import com.google.gson.JsonParser;
import geiler.addons.client.cosmetics.RigMath;
import geiler.addons.client.dungeon.DungeonContextLifecycleRules;
import geiler.addons.client.dungeon.f7.TerminalTaskLine;
import geiler.addons.client.gui.GuiTheme;
import geiler.addons.client.gui.InventorySurfaces;
import geiler.addons.client.hunting.AttributeShards;
import geiler.addons.client.macros.sim.EtherwarpMath;
import geiler.addons.client.macros.sim.EtherwarpRules;
import geiler.addons.client.module.impl.GyroWandRules;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Offline verification checks for Audit 2026-12-01 Batch 2F shared cores
 * (C-33..C-39, M-92..M-97).
 */
public final class Audit2fChecks {
	private Audit2fChecks() {
	}

	public static void run() {
		checkPlatform();
		checkCappedInputStream();
		checkClientMathAndEtherwarp();
		checkRigMath();
		checkSkyblockEligibility();
		checkAttributeShards();
		checkTerminalTaskLine();
		checkBossSegments();
		checkGuiPrimitives();
	}

	private static void checkPlatform() {
		assertTrue(Platform.isWindows("Windows 11"), "Windows 11 should be detected");
		assertTrue(Platform.isWindows("WINDOWS"), "uppercase WINDOWS should be detected");
		assertTrue(Platform.isWindows("win32"), "win32 should be detected");
		assertFalse(Platform.isWindows("Linux"), "Linux should not be Windows");
		assertFalse(Platform.isWindows("Mac OS X"), "macOS should not be Windows");
		assertFalse(Platform.isWindows(""), "empty os.name should not be Windows");
	}

	private static void checkCappedInputStream() {
		byte[] payload = "0123456789".getBytes(StandardCharsets.UTF_8);

		try (var stream = new HttpFetch.CappedInputStream(new ByteArrayInputStream(payload), 10L, true)) {
			byte[] read = stream.readAllBytes();
			assertEquals(10, read.length, "strict CappedInputStream should read exact limit");
		} catch (IOException e) {
			throw new AssertionError("strict CappedInputStream should not throw at exact limit", e);
		}

		boolean threw = false;
		try (var stream = new HttpFetch.CappedInputStream(new ByteArrayInputStream(payload), 5L, true)) {
			stream.readAllBytes();
		} catch (IOException expected) {
			threw = true;
		}
		assertTrue(threw, "strict CappedInputStream should throw when stream exceeds limit");

		try (var stream = new HttpFetch.CappedInputStream(new ByteArrayInputStream(payload), 5L, false)) {
			byte[] read = stream.readAllBytes();
			assertEquals(5, read.length, "soft CappedInputStream should truncate at limit");
			assertEquals("01234", new String(read, StandardCharsets.UTF_8), "soft CappedInputStream content");
		} catch (IOException e) {
			throw new AssertionError("soft CappedInputStream should not throw", e);
		}
	}

	private static void checkClientMathAndEtherwarp() {
		assertNear(0.0, ClientMath.wrapDegrees(360.0), 1e-6, "wrapDegrees(360)");
		assertNear(-170.0, ClientMath.wrapDegrees(190.0), 1e-6, "wrapDegrees(190)");
		assertNear(170.0, ClientMath.wrapDegrees(-190.0), 1e-6, "wrapDegrees(-190)");
		assertNear(-170.0f, ClientMath.wrapDegrees(190.0f), 1e-5, "wrapDegrees(190f)");

		assertNear(0.0, ClientMath.yawTo(0.0, 1.0), 1e-6, "south yaw is 0");
		assertNear(90.0, ClientMath.yawTo(-1.0, 0.0), 1e-6, "west yaw is 90");

		assertNear(3.0, ClientMath.segmentDistance2d(0.0, 3.0, -5.0, 0.0, 5.0, 0.0), 1e-6, "segment midpoint distance");
		assertNear(5.0, ClientMath.segmentDistance2d(10.0, 0.0, 0.0, 0.0, 5.0, 0.0), 1e-6, "segment endpoint distance");

		assertNear(10.0, ClientMath.catmullRom(0.0, 10.0, 20.0, 30.0, 0.0), 1e-6, "catmullRom t=0");
		assertNear(20.0, ClientMath.catmullRom(0.0, 10.0, 20.0, 30.0, 1.0), 1e-6, "catmullRom t=1");
		assertNear(15.0, ClientMath.catmullRom(0.0, 10.0, 20.0, 30.0, 0.5), 1e-6, "catmullRom linear midpoint");
		assertNear(15.0f, ClientMath.catmullRom(0f, 10f, 20f, 30f, 0.5f), 1e-5, "catmullRom float midpoint");

		assertEquals(EtherwarpMath.range(0), EtherwarpRules.distance(0), "etherwarp base range");
		assertEquals(EtherwarpMath.range(4), EtherwarpRules.distance(4), "etherwarp 4 tuners");
		assertEquals(EtherwarpMath.range(10), EtherwarpRules.distance(10), "etherwarp capped at MAX_TUNERS=4");
		assertEquals(GyroWandRules.eyeHeight(false, true), EtherwarpRules.eyeHeight(false, true), "sneaking eyeHeight");
		assertEquals(GyroWandRules.eyeHeight(true, false), EtherwarpRules.eyeHeight(true, false), "swimming eyeHeight");
		assertEquals(GyroWandRules.eyeHeight(false, false), EtherwarpRules.eyeHeight(false, false), "standing eyeHeight");

		long h1 = ClientMath.fnv1aMix(ClientMath.FNV1A_OFFSET, 42L);
		long h2 = ClientMath.fnv1aMix(ClientMath.FNV1A_OFFSET, 43L);
		assertTrue(h1 != h2, "FNV-1a mix should differentiate inputs");
	}

	private static void checkRigMath() {
		assertNear(0.25f, RigMath.fract(3.25f), 1e-5, "fract positive");
		assertNear(0.75f, RigMath.fract(-0.25f), 1e-5, "fract negative");
		assertNear(0.0f, RigMath.smooth(0.0f), 1e-5, "smooth(0)");
		assertNear(0.5f, RigMath.smooth(0.5f), 1e-5, "smooth(0.5)");
		assertNear(1.0f, RigMath.smooth(1.0f), 1e-5, "smooth(1)");
		float[] n = RigMath.crossDiagonals(0, 0, 0, 1, 0, 0, 1, 1, 0, 0, 1, 0, new float[3]);
		assertNear(0f, n[0], 1e-5, "crossDiagonals x");
		assertNear(0f, n[1], 1e-5, "crossDiagonals y");
		assertTrue(Math.abs(n[2]) > 0.5f, "crossDiagonals z non-zero");
	}

	private static void checkSkyblockEligibility() {
		UUID real = UUID.randomUUID(); // version 4
		UUID npc = UUID.nameUUIDFromBytes("HypixelNPC".getBytes(StandardCharsets.UTF_8)); // version 3
		assertTrue(SkyblockEligibility.isRealPlayer(real), "UUID v4 should be real player");
		assertFalse(SkyblockEligibility.isRealPlayer(npc), "UUID v3 should not be real player");
		assertFalse(SkyblockEligibility.isRealPlayer(null), "null UUID should not be real player");
	}

	private static void checkAttributeShards() {
		String sample = """
			{
			  "attributes": [
			    {"shardId": "C1", "bazaarName": "SHARD_TEST", "displayName": "Test Shard", "rarity": "RARE"}
			  ],
			  "attribute_levelling": {
			    "rare": [1, 2, 4]
			  }
			}
			""";
		var catalog = AttributeShards.parse(JsonParser.parseString(sample).getAsJsonObject());
		assertEquals("SHARD_TEST", catalog.getBazaarByShardId().get("C1"), "bazaarByShardId");
		assertEquals("SHARD_TEST", catalog.getBazaarByDisplayName().get("Test Shard"), "bazaarByDisplayName");
		assertEquals(3, catalog.getLevellingCosts().get("RARE").size(), "levellingCosts");
	}

	private static void checkTerminalTaskLine() {
		var m1 = TerminalTaskLine.parse("Steve activated a terminal! (3/7)");
		assertTrue(m1 != null, "valid terminal line should parse");
		assertEquals("Steve", m1.player(), "player");
		assertEquals("terminal", m1.kind(), "kind");
		assertEquals(3, m1.done(), "done");
		assertEquals(7, m1.total(), "total");

		var m2 = TerminalTaskLine.parse("Alex completed a device! (1/8)");
		assertTrue(m2 != null, "valid device line should parse");
		assertEquals("device", m2.kind(), "device kind");

		assertTrue(TerminalTaskLine.parse("The gate has been destroyed!") == null, "gate line should not parse as task");
		assertTrue(TerminalTaskLine.parse(null) == null, "null should not parse");
	}

	private static void checkBossSegments() {
		assertTrue(DungeonContextLifecycleRules.BOSS_SEGMENTS.contains("GOLDOR"), "GOLDOR in BOSS_SEGMENTS");
		assertFalse(DungeonContextLifecycleRules.BOSS_SEGMENTS.contains("BLOOD_OPEN"), "BLOOD_OPEN not in BOSS_SEGMENTS");
		assertTrue(DungeonContextLifecycleRules.POST_CLEAR_SEGMENTS.contains("BLOOD_OPEN"), "BLOOD_OPEN in POST_CLEAR_SEGMENTS");
	}

	private static void checkGuiPrimitives() {
		int color = 0xFF336699;
		assertEquals(GuiTheme.withOpacity(color, 0.5f), InventorySurfaces.fade(color, 0.5f),
			"InventorySurfaces.fade should match GuiTheme.withOpacity");
	}

	private static void assertTrue(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}

	private static void assertFalse(boolean condition, String message) {
		if (condition) throw new AssertionError(message);
	}

	private static void assertEquals(Object expected, Object actual, String message) {
		if (expected == null ? actual != null : !expected.equals(actual)) {
			throw new AssertionError(message + " expected=" + expected + " actual=" + actual);
		}
	}

	private static void assertNear(double expected, double actual, double eps, String message) {
		if (Math.abs(expected - actual) > eps) {
			throw new AssertionError(message + " expected=" + expected + " actual=" + actual);
		}
	}
}
