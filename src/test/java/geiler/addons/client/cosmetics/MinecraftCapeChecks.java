package geiler.addons.client.cosmetics;

import java.awt.image.BufferedImage;
import java.util.HashSet;
import java.util.Locale;

/** Minecraft capes: the catalog table, the profile answer and cutting a cape texture into the cape box layout. */
public final class MinecraftCapeChecks {
	private MinecraftCapeChecks() { }

	public static void run() {
		var hashes = new HashSet<String>();
		int count = 0;
		for (CosmeticStyle style : CosmeticSlot.CAPE.styles()) {
			if (style.getTextureHash() == null) continue;
			count++;
			check(style.getTextureHash().matches("[0-9a-f]{56,64}") && hashes.add(style.getTextureHash())
				&& style.getId().startsWith("mc_"), "every Minecraft cape has its own texture id: " + style);
		}
		check(count >= 45, "the Minecraft capes are listed: " + count);
		CosmeticStyle vanilla = CosmeticStyle.byId(CosmeticSlot.CAPE, "mc_vanilla");
		check(vanilla != null, "Vanilla Cape is listed");

		String url = "http://textures.minecraft.net/texture/" + vanilla.getTextureHash();
		var owned = MinecraftCapeRules.parseProfile("{\"capes\":[{\"id\":\"abc-1\",\"state\":\"ACTIVE\",\"url\":\"" + url
			+ "\",\"alias\":\"Something\"},{\"id\":\"abc-2\",\"state\":\"INACTIVE\",\"url\":\"x\",\"alias\":\"migrator\"},{\"state\":\"ACTIVE\"}]}");
		check(owned != null && owned.size() == 2 && owned.get(0).getActive() && !owned.get(1).getActive(), "owned capes are read with their state");
		check(MinecraftCapeRules.find(owned, vanilla) == owned.get(0), "a cape is recognised by its texture id");
		check(MinecraftCapeRules.find(owned, CosmeticStyle.byId(CosmeticSlot.CAPE, "mc_migrator")) == owned.get(1), "or by its alias, any case");
		check(MinecraftCapeRules.find(owned, CosmeticStyle.byId(CosmeticSlot.CAPE, "mc_pan")) == null
			&& MinecraftCapeRules.find(owned, CosmeticStyle.ROYAL_CAPE) == null, "other capes are not owned");
		check(MinecraftCapeRules.parseProfile("nope") == null && MinecraftCapeRules.parseProfile("{}") == null, "a broken answer owns nothing");
		check("{\"capeId\":\"abc-1\"}".equals(MinecraftCapeRules.equipBody("abc-1")), "the equip request body");

		BufferedImage image = new BufferedImage(64, 32, BufferedImage.TYPE_INT_ARGB);
		image.setRGB(1, 1, 0xFFFF0000);
		image.setRGB(12, 1, 0xFF00FF00);
		var surface = MinecraftCapeRules.surface(image);
		check(surface != null && surface.width == 10 && surface.height == 32 && surface.argb[0] == 0xFFFF0000
			&& surface.argb[16 * 10] == 0xFF00FF00, "the outer face is stacked over the lining");
		check(MinecraftCapeRules.surface(new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB)) == null
			&& MinecraftCapeRules.surface(new BufferedImage(22, 17, BufferedImage.TYPE_INT_ARGB)) != null, "only cape layouts are accepted");
		check(CapeRig.model(vanilla).base.textureKey.equals("mojang_cape:" + vanilla.getTextureHash().toLowerCase(Locale.ROOT)),
			"a Minecraft cape draws its downloaded texture");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
