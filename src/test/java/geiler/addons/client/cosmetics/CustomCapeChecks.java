package geiler.addons.client.cosmetics;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/** Verifies Custom Cape cropping/pan/zoom/flip math and local library persistence & bounds. */
public final class CustomCapeChecks {
	private CustomCapeChecks() { }

	public static void run() throws Exception {
		checkCropFillFitPanZoomFlip();
		checkDownscaleBounds();
		checkStorePersistenceAndCap();
	}

	private static CosmeticTextureCache.PixelSurface makeQuadrantImage(int w, int h) {
		int[] px = new int[w * h];
		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				boolean right = x >= w / 2;
				boolean bottom = y >= h / 2;
				int rgb = (!right && !bottom) ? 0xFF2020 // top-left: red
					: (right && !bottom) ? 0x20FF20      // top-right: green
					: (!right) ? 0x2020FF                // bottom-left: blue
					: 0xFFFF20;                          // bottom-right: yellow
				px[y * w + x] = 0xFF000000 | rgb;
			}
		}
		return new CosmeticTextureCache.PixelSurface(w, h, px);
	}

	private static void checkCropFillFitPanZoomFlip() {
		CosmeticTextureCache.PixelSurface src = makeQuadrantImage(400, 200); // wide 2:1 landscape

		// Default FILL fills entire 200x320 cape without transparent pixels
		CosmeticTextureCache.PixelSurface fill = CustomCapeCrop.bake(src, CustomCapeCrop.Transform.DEFAULT);
		check(fill.width == CustomCapeCrop.OUT_WIDTH && fill.height == 2 * CustomCapeCrop.OUT_HEIGHT,
			"baked cape is a 200x320 (10:16) outer face stacked over its lining");
		int topLeft = fill.argb[10 * fill.width + 10];
		int topRight = fill.argb[10 * fill.width + (fill.width - 10)];
		check(((topLeft >> 16) & 0xFF) > 200 && ((topRight >> 8) & 0xFF) > 200, "top-left is red, top-right is green");

		// Flip horizontal swaps left and right halves
		CosmeticTextureCache.PixelSurface flipped = CustomCapeCrop.bake(src,
			new CustomCapeCrop.Transform(0f, 0f, 1f, true, CustomCapeCrop.FitMode.FILL, CustomCapeCrop.InnerStyle.DARKENED_MIRROR));
		int fLeft = flipped.argb[10 * flipped.width + 10];
		int fRight = flipped.argb[10 * flipped.width + (flipped.width - 10)];
		check(((fLeft >> 8) & 0xFF) > 200 && ((fRight >> 16) & 0xFF) > 200, "flipX mirrors horizontally");

		// Panning right shifts the red left quadrant across the center of the cape
		CosmeticTextureCache.PixelSurface panned = CustomCapeCrop.bake(src,
			new CustomCapeCrop.Transform(0.6f, 0f, 1f, false, CustomCapeCrop.FitMode.FILL, CustomCapeCrop.InnerStyle.DARKENED_MIRROR));
		int centerAfterPan = panned.argb[20 * panned.width + panned.width / 2];
		check(((centerAfterPan >> 16) & 0xFF) > 200 && ((centerAfterPan >> 8) & 0xFF) < 80,
			"positive offsetX shifts the left half over the cape center");

		// FIT mode keeps full width of a 2:1 image inside the narrow cape, padding top/bottom with opaque edge color
		CosmeticTextureCache.PixelSurface fit = CustomCapeCrop.bake(src,
			new CustomCapeCrop.Transform(0f, 0f, 1f, false, CustomCapeCrop.FitMode.FIT, CustomCapeCrop.InnerStyle.SOLID_EDGE));
		check((fit.argb[0] >>> 24) == 255, "FIT letterbox bars stay opaque");

		// Inner lining (Q-04): the lower half follows the chosen style
		int half = fill.width * CustomCapeCrop.OUT_HEIGHT;
		int outerPx = fill.argb[10 * fill.width + 10];
		int darkPx = fill.argb[half + 10 * fill.width + 10];
		check(((darkPx >> 16) & 0xFF) == ((outerPx >> 16) & 0xFF) * 55 / 100, "Dark Mirror lining repeats the artwork darkened");
		CosmeticTextureCache.PixelSurface charcoal = CustomCapeCrop.bake(src,
			new CustomCapeCrop.Transform(0f, 0f, 1f, false, CustomCapeCrop.FitMode.FILL, CustomCapeCrop.InnerStyle.SOLID_DARK));
		check(charcoal.argb[half + 5] == 0xFF1A1C24 && charcoal.argb[charcoal.argb.length - 1] == 0xFF1A1C24, "Charcoal lining is solid charcoal");
		CosmeticTextureCache.PixelSurface edge = CustomCapeCrop.bake(src,
			new CustomCapeCrop.Transform(0f, 0f, 1f, false, CustomCapeCrop.FitMode.FILL, CustomCapeCrop.InnerStyle.SOLID_EDGE));
		check(edge.argb[half + 5] == (0xFF000000 | CustomCapeCrop.sampleEdgeColor(src)), "Edge Color lining uses the source border color");
		TexturedMesh box = TexturedMesh.capeBox("k", TexturedMesh.TintMode.CUSTOM_CAPE, 10f, 16f, 1f, true);
		float maxOuterV = 0f, minInnerV = 1f;
		for (int i = 0; i < 4; i++) maxOuterV = Math.max(maxOuterV, box.uvs[i * 2 + 1]);
		for (int i = 4; i < 8; i++) minInnerV = Math.min(minInnerV, box.uvs[i * 2 + 1]);
		check(maxOuterV == 0.5f && minInnerV == 0.5f, "stacked cape box maps the outer face to the top half and the inner face to the lining");

		// Clamping bounds extreme zoom/pan values cleanly
		CustomCapeCrop.Transform clamped = new CustomCapeCrop.Transform(99f, -99f, 50f, false,
			CustomCapeCrop.FitMode.FILL, CustomCapeCrop.InnerStyle.DARKENED_MIRROR).clamped();
		check(clamped.offsetX() == CustomCapeCrop.MAX_OFFSET && clamped.offsetY() == -CustomCapeCrop.MAX_OFFSET
			&& clamped.zoom() == CustomCapeCrop.MAX_ZOOM, "transform clamps to safe bounds");
	}

	private static void checkDownscaleBounds() {
		CosmeticTextureCache.PixelSurface big = makeQuadrantImage(1200, 600);
		CosmeticTextureCache.PixelSurface small = CustomCapeCrop.downscale(big, CustomCapeCrop.MAX_STORED_SIDE);
		check(small.width == CustomCapeCrop.MAX_STORED_SIDE && small.height == 256,
			"oversized uploads downscale preserving aspect ratio (" + small.width + "x" + small.height + ")");
	}

	private static void checkStorePersistenceAndCap() throws Exception {
		Path temp = Files.createTempDirectory("geileraddons-custom-cape-test");
		try {
			CustomCapeStore.setRootForTests(temp);
			byte[] png = encodePng(makeQuadrantImage(128, 128));
			CustomCapeStore.ImportResult firstRes = CustomCapeStore.importBytes(png, "My Cool Cape!.png");
			check(firstRes.isSuccess() && firstRes.entry() != null, "first import succeeds: " + firstRes.error());
			CustomCapeStore.Entry first = firstRes.entry();
			check(first.getName().equals("My Cool Cape"), "filename sanitizes cleanly: " + first.getName());
			check(CustomCapeStore.list().size() == 1 && CustomCapeStore.active() != null
				&& CustomCapeStore.active().getId().equals(first.getId()), "imported cape becomes active");
			check(CustomCapeStore.activeSurface() != null && CustomCapeStore.activeSurface().width == CustomCapeCrop.OUT_WIDTH,
				"active custom cape bakes immediately");

			CustomCapeCrop.Transform customTr = new CustomCapeCrop.Transform(0.25f, -0.15f, 1.75f, true,
				CustomCapeCrop.FitMode.FIT, CustomCapeCrop.InnerStyle.SOLID_DARK);
			check(CustomCapeStore.updateTransform(first.getId(), customTr, true), "transform updates and saves");

			// Reload from disk in a fresh store state and confirm persistence!
			CustomCapeStore.setRootForTests(temp);
			check(CustomCapeStore.list().size() == 1 && CustomCapeStore.active() != null, "library reloads from library.json");
			CustomCapeCrop.Transform reloaded = CustomCapeStore.active().getTransform();
			check(Math.abs(reloaded.offsetX() - 0.25f) < 1e-4f && Math.abs(reloaded.zoom() - 1.75f) < 1e-4f
				&& reloaded.flipX() && reloaded.fitMode() == CustomCapeCrop.FitMode.FIT
				&& reloaded.innerStyle() == CustomCapeCrop.InnerStyle.SOLID_DARK, "framing transform persists across restart");

			// Invalid image bytes are rejected cleanly without corrupting state
			check(CustomCapeStore.importBytes(new byte[] {1, 2, 3, 4}, "broken.png").isFailure(), "garbage bytes are rejected");

			// Max library cap (24 capes) is enforced
			for (int i = 1; i < CustomCapeStore.MAX_CAPES; i++) {
				check(CustomCapeStore.importBytes(png, "Cape " + i).isSuccess(), "can save cape #" + i);
			}
			check(CustomCapeStore.importBytes(png, "Overflow").isFailure(), "library cap (" + CustomCapeStore.MAX_CAPES + ") is enforced");

			// Deleting active cape switches cleanly to another saved cape
			String toDelete = CustomCapeStore.active().getId();
			check(CustomCapeStore.delete(toDelete) && CustomCapeStore.list().size() == CustomCapeStore.MAX_CAPES - 1
				&& CustomCapeStore.active() != null && !CustomCapeStore.active().getId().equals(toDelete),
				"deleting the active cape falls back to another saved cape");
		} finally {
			CustomCapeStore.setRootForTests(null);
			try (var walk = Files.walk(temp)) {
				walk.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
					try { Files.deleteIfExists(p); } catch (Exception ignored) { }
				});
			}
		}
	}

	private static byte[] encodePng(CosmeticTextureCache.PixelSurface surface) throws Exception {
		BufferedImage img = CustomCapeCrop.toBufferedImage(surface);
		ByteArrayOutputStream baos = new ByteArrayOutputStream();
		ImageIO.write(img, "PNG", baos);
		return baos.toByteArray();
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
