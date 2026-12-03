package geiler.addons.client.module.impl;

import geiler.addons.client.carnival.CarnivalFruit;
import geiler.addons.client.dungeon.SecretHitboxRules;
import geiler.addons.client.itemlist.SlotSearch;
import geiler.addons.client.utility.SkullTextures;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

/** Offline checks for Batch 4B performance fixes (C-18..C-21, C-23, M-63..M-91). */
public final class Audit4bChecks {
	private Audit4bChecks() {
	}

	public static void run() {
		checkSkullTexturesCache();
		checkNoRenderPoofParticle();
		checkSlotSearchMatches();
	}

	private static void checkSkullTexturesCache() {
		SkullTextures.clearCachesForTest();
		String hash = "2f24ed6875304fa4a1f0c785b2cb6a6a72563e9f3e24ea55e18178452119aa66";
		String json = "{\"textures\":{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/" + hash + "\"}}}";
		String encoded = Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));

		String firstHash = SkullTextures.textureHash(encoded);
		String secondHash = SkullTextures.textureHash(encoded);
		if (!hash.equals(firstHash) || !hash.equals(secondHash)) {
			throw new AssertionError("Expected cached skull texture hash " + hash + ", got " + firstHash + " / " + secondHash);
		}
		if (!hash.equals(CarnivalFruit.textureHash(encoded))) {
			throw new AssertionError("Expected CarnivalFruit.textureHash to delegate to SkullTextures");
		}
		if (!NoRenderRules.isSoulWeaverTexture(encoded)) {
			throw new AssertionError("Expected NoRenderRules.isSoulWeaverTexture to match Soul Weaver hash");
		}
		if (SkullTextures.decodeBase64("!!!not-base64!!!") != null) {
			throw new AssertionError("Expected invalid base64 to return null");
		}
		if (SkullTextures.textureHash("!!!not-base64!!!") != null) {
			throw new AssertionError("Expected invalid base64 textureHash to return null");
		}
		if (SecretHitboxRules.skullKindFromTextures("!!!not-base64!!!") != null) {
			throw new AssertionError("Expected invalid base64 skullKindFromTextures to return null");
		}
	}

	private static void checkNoRenderPoofParticle() {
		if (!NoRenderRules.isPoofParticle(1, 0.0f, 0.05f, -0.05f, 0.01f)) {
			throw new AssertionError("Expected valid poof particle to match");
		}
		if (NoRenderRules.isPoofParticle(1, 0.0f, 0.0f, 0.05f, 0.05f)) {
			throw new AssertionError("Expected zero-axis offset not to match poof particle");
		}
		if (NoRenderRules.isPoofParticle(2, 0.0f, 0.05f, 0.05f, 0.05f)) {
			throw new AssertionError("Expected count != 1 not to match poof particle");
		}
	}

	private static void checkSlotSearchMatches() {
		List<String> terms = SlotSearch.terms("hyperion \"wither impact\"");
		if (!SlotSearch.matches(terms, "Heroic Hyperion", List.of("Ability: Wither Impact"))) {
			throw new AssertionError("Expected SlotSearch to match name + lore case-insensitively");
		}
		if (SlotSearch.matches(terms, "Heroic Hyperion", List.of("Ability: Implosion"))) {
			throw new AssertionError("Expected SlotSearch to reject missing quoted term");
		}
	}
}
