package geiler.addons.client.cosmetics;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import javax.imageio.ImageIO;

/** Skin changer: which PNGs are accepted, the profile answers and the upload body. */
public final class MinecraftSkinChecks {
	private MinecraftSkinChecks() { }

	public static void run() {
		BufferedImage classic = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
		classic.setRGB(54, 20, 0xFF112233);
		classic.setRGB(8, 8, 0xFFAA0000);
		classic.setRGB(41, 9, 0xFF00BB00);
		var skin = MinecraftSkinRules.read(png(classic));
		check(skin != null && !skin.getSlim(), "an opaque fourth arm column means classic");
		check(skin.getFace()[0] == 0xFFAA0000 && skin.getFace()[8 + 1] == 0xFF00BB00, "the face has the hat layer on top");
		classic.setRGB(20, 20, 0xFF0000CC);
		classic.setRGB(20, 52, 0xFF123456);
		int[] front = MinecraftSkinRules.read(png(classic)).getFront();
		int w = MinecraftSkinRules.FRONT_W;
		check(front.length == w * MinecraftSkinRules.FRONT_H && front[4] == 0xFFAA0000 && front[w + 5] == 0xFF00BB00,
			"the front view starts with the head, hat on top");
		check(front[8 * w + 4] == 0xFF0000CC && front[20 * w + 8] == 0xFF123456 && front[0] == 0,
			"body and left leg come from their own faces, and the space beside the head stays empty");
		BufferedImage old = new BufferedImage(64, 32, BufferedImage.TYPE_INT_ARGB);
		old.setRGB(4, 20, 0xFF010203);
		old.setRGB(7, 20, 0xFF040506);
		int[] oldFront = MinecraftSkinRules.read(png(old)).getFront();
		check(oldFront[20 * w + 4] == 0xFF010203 && oldFront[20 * w + 8] == 0xFF040506, "a 64x32 skin mirrors its right leg for the left");
		check(MinecraftSkinRules.read(png(new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB))).getSlim(), "an empty column means slim");
		check(!MinecraftSkinRules.read(png(new BufferedImage(64, 32, BufferedImage.TYPE_INT_ARGB))).getSlim(), "old skins are classic");
		check(MinecraftSkinRules.read(png(new BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB))) == null
			&& MinecraftSkinRules.read("no".getBytes(StandardCharsets.UTF_8)) == null
			&& MinecraftSkinRules.read(new byte[MinecraftSkinRules.MAX_BYTES + 1]) == null, "other files are refused");

		String url = "http://textures.minecraft.net/texture/abc123";
		var active = MinecraftSkinRules.activeSkin("{\"skins\":[{\"state\":\"INACTIVE\",\"url\":\"x\"},{\"state\":\"ACTIVE\",\"url\":\"" + url
			+ "\",\"variant\":\"SLIM\"}]}");
		check(active != null && active.getSlim() && active.getUrl().equals("https://textures.minecraft.net/texture/abc123"), "the worn skin is read");
		check(MinecraftSkinRules.activeSkin("{}") == null && MinecraftSkinRules.activeSkin("nope") == null, "a broken answer has none");

		String textures = Base64.getEncoder().encodeToString(("{\"textures\":{\"SKIN\":{\"url\":\"" + url
			+ "\",\"metadata\":{\"model\":\"slim\"}}}}").getBytes(StandardCharsets.UTF_8));
		var other = MinecraftSkinRules.sessionSkin("{\"properties\":[{\"name\":\"textures\",\"value\":\"" + textures + "\"}]}");
		check(other != null && other.getSlim() && other.getUrl().endsWith("/abc123"), "another player's skin is read");
		for (String bad : new String[] {"https://evil.example/texture/abc", "https://textures.minecraft.net.evil.example/texture/abc",
			"https://textures.minecraft.net/texture/../x", "file:///c:/x"}) {
			check(MinecraftSkinRules.textureUrl(bad) == null, "only Mojang textures are downloaded: " + bad);
		}
		check("0123456789abcdef0123456789abcdef".equals(MinecraftSkinRules.lookupId("{\"id\":\"0123456789abcdef0123456789abcdef\",\"name\":\"A\"}"))
			&& MinecraftSkinRules.lookupId("{\"id\":\"../x\"}") == null, "the name lookup");
		check(MinecraftSkinRules.isPlayerName("Notch_1") && !MinecraftSkinRules.isPlayerName("a/b") && !MinecraftSkinRules.isPlayerName("")
			&& !MinecraftSkinRules.isPlayerName("abcdefghijklmnopq"), "player names");

		byte[] body = MinecraftSkinRules.uploadBody("BOUND", true, new byte[] {1, 2, 3});
		String text = new String(body, StandardCharsets.ISO_8859_1);
		check(text.startsWith("--BOUND\r\nContent-Disposition: form-data; name=\"variant\"\r\n\r\nslim\r\n")
			&& text.contains("name=\"file\"; filename=\"skin.png\"\r\nContent-Type: image/png\r\n\r\n\u0001\u0002\u0003\r\n")
			&& text.endsWith("--BOUND--\r\n"), "the upload body");
		check(MinecraftSkinRules.id(new byte[] {1}).matches("[0-9a-f]{16}")
			&& !MinecraftSkinRules.id(new byte[] {1}).equals(MinecraftSkinRules.id(new byte[] {2})), "ids follow the bytes");
		check("My skin".equals(MinecraftSkinRules.cleanName(" My§ skin.png\n")) && "Skin".equals(MinecraftSkinRules.cleanName("  ")), "names are cleaned");
	}

	private static byte[] png(BufferedImage image) {
		try {
			var out = new ByteArrayOutputStream();
			ImageIO.write(image, "png", out);
			return out.toByteArray();
		} catch (IOException e) {
			throw new AssertionError(e);
		}
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
