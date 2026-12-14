package geiler.addons.client.cosmetics;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Verifies the flat-plane textured wings (12), smooth textured capes/cloaks (11 + custom),
 * smooth UV-mapped skirts (6), dual-channel compositor, Chroma HSV cycling, and new pets (Kitsune, Wither,
 * Enderman, Creeper).
 */
public final class TexturedCosmeticsChecks {
	private TexturedCosmeticsChecks() { }

	public static void run() {
		checkAllWingAssetsAndPanels();
		checkChromaCycle();
		checkAllCapeAssets();
		checkAllSkirtAssets();
		checkDualChannelCompositorBounds();
		checkColorPresets();
		checkNewPets();
	}

	private static void checkAllWingAssetsAndPanels() {
		List<CosmeticStyle> wings = CosmeticSlot.WINGS.styles();
		check(wings.size() == 12, "twelve wings are registered (7 redesigned + 5 new), got " + wings.size());
		for (CosmeticStyle style : wings) {
			FlatWingModels.WingPanels panels = FlatWingModels.panels(style);
			check(panels.base.quadCount() == 5, style + " uses a smooth 5-strip flat curved plane");
			CosmeticTextureCache.PixelSurface surface = CosmeticTextureCache.resolve(panels.base, style.getColor(), style.getColor2());
			check(surface != null && surface.width == 256 && surface.height == 256,
				style + " resolves a 256x256 texture surface");
			int opaque = 0;
			for (int argb : surface.argb) if ((argb >>> 24) > 32) opaque++;
			check(opaque > 1500 && opaque < 256 * 256 - 2000,
				style + " has a clear alpha silhouette (" + opaque + " visible pixels)");
			if (panels.glow != null) {
				CosmeticTextureCache.PixelSurface g = CosmeticTextureCache.resolve(panels.glow, style.getColor(), style.getColor2());
				check(g != null && g.width == 256 && g.height == 256, style + " glow overlay resolves cleanly");
			}
			if (panels.glowB != null) {
				CosmeticTextureCache.PixelSurface gb = CosmeticTextureCache.resolve(panels.glowB, style.getColor(), style.getColor2());
				check(gb != null && gb.width == 256 && gb.height == 256, style + " secondary glow overlay resolves cleanly");
			}
			// Verify valid UVs in [0, 1] and flat side-profile depth
			for (float uv : panels.base.uvs) check(uv >= 0f && uv <= 1f, style + " UVs stay in [0, 1]");
			List<CosmeticRig.Placement> placed = CosmeticRig.place(
				CosmeticLoadout.of(List.of(CosmeticPiece.of(style))), CosmeticRig.Motion.standing(1.2f, 5));
			check(placed.size() >= 2, style + " places left and right wing panels");
			// Menu card software rasterizer produces visible output
			int[] card = CosmeticIcons.pixels(CosmeticPiece.of(style), 64, 0.8f);
			int drawn = 0;
			for (int px : card) if ((px >>> 24) > 0) drawn++;
			check(drawn > 200, style + " renders a visible card icon (" + drawn + " px)");
		}
	}

	private static void checkChromaCycle() {
		CosmeticPiece chroma = CosmeticPiece.of(CosmeticStyle.CHROMA_WINGS);
		Set<Integer> colors = new HashSet<>();
		for (int i = 0; i < 12; i++) {
			int rgb = FlatWingRig.chromaColor(chroma, CosmeticRig.Motion.standing(i * 0.6f, 3));
			colors.add(rgb);
		}
		check(colors.size() >= 8, "Chroma Wings smoothly cycles through rainbow hues (" + colors.size() + " distinct hues)");
		CosmeticPiece custom = new CosmeticPiece(CosmeticStyle.CHROMA_WINGS, 0x112233, 0x000000, 1f, 0f, 0f, 1f);
		check(FlatWingRig.chromaColor(custom, CosmeticRig.Motion.standing(2.5f, 3)) == 0x112233,
			"overriding Chroma Wings color locks it to the player's chosen color");
	}

	private static void checkAllCapeAssets() {
		List<CosmeticStyle> capes = CosmeticSlot.CAPE.styles().stream().filter(s -> s.getTextureHash() == null).toList();
		check(capes.size() == 12, "twelve capes registered (3 classic + 8 cloaks + custom), got " + capes.size());
		for (CosmeticStyle style : capes) {
			CapeRig.CapeModel model = CapeRig.model(style);
			CosmeticTextureCache.PixelSurface surface = CosmeticTextureCache.resolve(model.base, style.getColor(), style.getColor2());
			check(surface != null && surface.width >= 160 && surface.height >= 256,
				style + " resolves a crisp cape surface (" + (surface == null ? "null" : surface.width + "x" + surface.height) + ")");
			if (model.glowA != null) {
				check(CosmeticTextureCache.resolve(model.glowA, style.getColor(), style.getColor2()) != null,
					style + " glowA texture resolves");
			}
			if (model.glowB != null) {
				check(CosmeticTextureCache.resolve(model.glowB, style.getColor(), style.getColor2()) != null,
					style + " glowB texture resolves");
			}
		}
		// Dragon Cloak presets (Obsidian, Ice, Fire) produce distinct composited surfaces
		int obs = CapeRig.colorAt(CosmeticStyle.DRAGON_CLOAK, false, 10, 16, 0x1E162B, 0xA855F7);
		int ice = CapeRig.colorAt(CosmeticStyle.DRAGON_CLOAK, false, 10, 16, 0x5E86A8, 0xEAF6FF);
		int fire = CapeRig.colorAt(CosmeticStyle.DRAGON_CLOAK, false, 10, 16, 0x6B2214, 0xFFB72B);
		check(obs != ice && ice != fire && obs != fire, "Dragon Cloak recolors cleanly across Obsidian, Ice, and Fire");
	}

	private static void checkAllSkirtAssets() {
		for (CosmeticStyle style : CosmeticSlot.SKIRT.styles()) {
			SkirtModel model = SkirtGeometry.model(style);
			CosmeticTextureCache.PixelSurface surface = CosmeticTextureCache.resolve(model.mesh, style.getColor(), style.getColor2());
			int expectedH = model.fullTorso ? 256 : 128;
			check(surface != null && surface.width == 256 && surface.height == expectedH,
				style + " resolves its 256x" + expectedH + " smooth cloth texture");
		}
	}

	private static void checkDualChannelCompositorBounds() {
		for (int i = 0; i < CosmeticTextureCache.MAX_COMPOSITE_CACHE + 20; i++) {
			CosmeticTextureCache.compositeDual("wings/angel", (i * 4099) & 0xFFFFFF, (i * 7919) & 0xFFFFFF);
		}
		check(CosmeticTextureCache.compositeCacheSize() <= CosmeticTextureCache.MAX_COMPOSITE_CACHE,
			"composite texture cache stays bounded at <= " + CosmeticTextureCache.MAX_COMPOSITE_CACHE);
	}

	private static void checkColorPresets() {
		check(CosmeticStyle.DRAGON_CLOAK.presets().size() == 3, "Dragon Cloak exposes Obsidian, Ice, Fire presets");
		check(CosmeticStyle.KITSUNE.presets().size() == 4, "Kitsune exposes Purple, Red, Blue Neon and Blossom presets");
		check(CosmeticStyle.GREEN_NEON_DRAGON_WINGS.presets().size() == 4, "Neon Dragon Wings exposes 4 neon color presets");
		check(CosmeticStyle.WEDDING_DRESS.presets().size() == 6, "Wedding Dress exposes 6 bridal/evening color presets");
	}

	private static void checkNewPets() {
		for (CosmeticStyle pet : List.of(CosmeticStyle.KITSUNE, CosmeticStyle.WITHER_PET, CosmeticStyle.ENDERMAN_PET, CosmeticStyle.CREEPER_PET)) {
			List<CosmeticRig.Placement> placed = CosmeticRig.place(
				CosmeticLoadout.of(List.of(CosmeticPiece.of(pet))), CosmeticRig.Motion.standing(1.4f, 7));
			check(placed.size() >= 6 && placed.size() < 40, pet + " places articulated parts (" + placed.size() + ")");
			int[] card = CosmeticIcons.pixels(CosmeticPiece.of(pet), 64, 0.8f);
			int drawn = 0;
			for (int px : card) if ((px >>> 24) > 0) drawn++;
			check(drawn > 250, pet + " renders a visible card icon (" + drawn + " px)");
		}
		// Kitsune must include glowing neon overlays (Kind.GLOW) and multiple fanned tails
		List<CosmeticRig.Placement> kit = CosmeticRig.place(
			CosmeticLoadout.of(List.of(CosmeticPiece.of(CosmeticStyle.KITSUNE))), CosmeticRig.Motion.standing(1f, 3));
		long glows = kit.stream().filter(p -> p.kind() == CosmeticRig.Kind.GLOW).count();
		check(glows >= 6, "Kitsune draws emissive neon markings on head, paws, and 3 tails (" + glows + " glow placements)");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
