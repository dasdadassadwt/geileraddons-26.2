package geiler.addons.client.module.impl;

import geiler.addons.client.module.Category;
import geiler.addons.client.module.Setting;

import java.util.List;

/** Offline checks for Legacy Textures' rules and its module declaration. */
public final class LegacyTexturesChecks {
	private LegacyTexturesChecks() { }

	public static void run() {
		// Pack models: a model outside minecraft (and outside this mod) or any custom model data marks a pack item.
		check(LegacyTexturesRules.isPackModel("hypixel", false) && LegacyTexturesRules.isPackModel("skyblock", false),
			"a model in a server pack namespace is a pack model");
		check(!LegacyTexturesRules.isPackModel("minecraft", false) && !LegacyTexturesRules.isPackModel(null, false)
			&& !LegacyTexturesRules.isPackModel("geileraddons", false), "vanilla, absent and this mod's own models are not pack models");
		check(LegacyTexturesRules.isPackModel("minecraft", true) && LegacyTexturesRules.isPackModel(null, true),
			"custom model data marks a pack item even with a vanilla model");

		// Server address: Hypixel or a subdomain, port ignored, no look-alike hosts.
		check(LegacyTexturesRules.isHypixelAddress("mc.hypixel.net") && LegacyTexturesRules.isHypixelAddress("HYPIXEL.NET:25565")
			&& LegacyTexturesRules.isHypixelAddress("hypixel.net"), "Hypixel addresses are recognised");
		check(!LegacyTexturesRules.isHypixelAddress("hypixel.net.evil.com") && !LegacyTexturesRules.isHypixelAddress("nothypixel.net")
			&& !LegacyTexturesRules.isHypixelAddress(null) && !LegacyTexturesRules.isHypixelAddress(""),
			"look-alike and empty addresses are not Hypixel");

		// Groups: heads before armor (a skull is also equippable), then weapons and tools, then everything else.
		check(LegacyTexturesRules.groupOf(true, true, false) == LegacyTexturesRules.Group.HEADS
			&& LegacyTexturesRules.groupOf(true, false, false) == LegacyTexturesRules.Group.ARMOR
			&& LegacyTexturesRules.groupOf(false, false, true) == LegacyTexturesRules.Group.WEAPONS
			&& LegacyTexturesRules.groupOf(false, false, false) == LegacyTexturesRules.Group.OTHER, "items sort into four groups");

		// Fallbacks: placeholder base items (including paper) take a matching vanilla look or keep the pack texture (never paper).
		check("minecraft:iron_sword".equals(LegacyTexturesRules.fallbackItem("HYPERION_SWORD", "minecraft:barrier"))
			&& "minecraft:iron_helmet".equals(LegacyTexturesRules.fallbackItem("DIVAN_HELMET", "minecraft:paper"))
			&& "minecraft:iron_pickaxe".equals(LegacyTexturesRules.fallbackItem("DIVAN_DRILL", "minecraft:paper"))
			&& LegacyTexturesRules.fallbackItem("SOMETHING_ODD", "minecraft:paper") == null
			&& LegacyTexturesRules.fallbackItem("SOMETHING_ODD", "minecraft:barrier") == null,
			"placeholder items match known equipment keywords or return null instead of paper");
		check(LegacyTexturesRules.fallbackItem("HYPERION_SWORD", "minecraft:iron_sword") == null
			&& LegacyTexturesRules.fallbackItem("", "minecraft:barrier") == null, "a real base item or an empty id gets no fallback");

		// Pack-keep categories: abiphones, talismans/accessories, power/reforge stones, furniture, shards, etc.
		check(LegacyTexturesRules.keepsPackLook("item/abiphones/flip_plus/abiphone_flip_plus_lunar")
			&& LegacyTexturesRules.keepsPackLook("item/reforge_stones/dragon_claw")
			&& LegacyTexturesRules.keepsPackLook("item/uncategorized/foo", "CAMPFIRE_TALISMAN_21")
			&& !LegacyTexturesRules.keepsPackLook("item/uncategorized/hyperion", "HYPERION")
			&& !LegacyTexturesRules.keepsPackLook(null),
			"Abiphone, reforge stone and talisman models keep their pack look");
		check("minecraft:tnt".equals(LegacyTexturesRules.enchantedItem("SUPERBOOM_TNT")) && LegacyTexturesRules.enchantedItem("HYPERION") == null,
			"Superboom TNT looks like enchanted vanilla TNT");

		// Full decision: NEU vanilla wins, real base item remaps, unmatched paper keeps pack texture.
		check(LegacyTexturesRules.decide("minecraft:paper", "HYPERION", "item/uncategorized/hyperion", "minecraft:iron_sword")
				.equals(new LegacyTexturesRules.Decision(LegacyTexturesRules.Action.REMAP, "minecraft:iron_sword")),
			"paper item with NEU vanilla item remaps to that vanilla item");
		check(LegacyTexturesRules.decide("minecraft:paper", "SOME_NEW_GADGET", "item/uncategorized/gadget", null)
				.getAction() == LegacyTexturesRules.Action.KEEP_PACK,
			"unmatched paper item keeps the Hypixel pack texture instead of turning into paper");
		check(LegacyTexturesRules.decide("minecraft:paper", "ABIPHONE_XIV", "item/abiphones/xiv/abiphone_xiv_black", "minecraft:player_head")
				.getAction() == LegacyTexturesRules.Action.KEEP_PACK,
			"Abiphone keeps its Hypixel pack texture");
		check(LegacyTexturesRules.decide("minecraft:paper", "SUPERBOOM_TNT", "item/uncategorized/superboom", null)
				.equals(new LegacyTexturesRules.Decision(LegacyTexturesRules.Action.REMAP_ENCHANTED, "minecraft:tnt")),
			"Superboom TNT remaps to enchanted TNT");

		// Module declaration: off by default, blockServerPack defaults off so unmatched items can inherit pack textures.
		LegacyTexturesModule module = LegacyTexturesModule.INSTANCE;
		check("Legacy Textures".equals(module.name()) && module.category() == Category.VISUAL && !module.defaultEnabled(),
			"Legacy Textures is a Visual module that is off by default");
		check(List.of("Block Server Pack", "Old Item Models", "Weapons And Tools", "Armor", "Heads", "Other Items")
				.equals(module.booleanSettings().stream().map(Setting::name).toList())
			&& !module.booleanSettings().get(0).value()
			&& module.booleanSettings().subList(1, 6).stream().allMatch(s -> s.value()),
			"six switches: Block Server Pack defaults off, the five model switches default on");
		check(!module.shouldBlockPack("mc.hypixel.net") && !module.oldModelsActive(), "the module changes nothing while it is off");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new IllegalStateException("LegacyTexturesChecks: " + message);
	}
}
