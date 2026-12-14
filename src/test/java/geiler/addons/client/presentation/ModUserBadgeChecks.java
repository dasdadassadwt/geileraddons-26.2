package geiler.addons.client.presentation;

import geiler.addons.client.module.impl.GeneralModule;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Offline checks for the GeilerAddons mod-user registry and badge prefixing in nametags, tab, and chat. */
public final class ModUserBadgeChecks {
	private static final String GLYPH = ModUserBadge.BADGE_GLYPH;
	private static final UUID ALICE_UUID = UUID.fromString("01234567-89ab-cdef-0123-456789abcdef");
	private static final String ALICE_RAW = "0123456789abcdef0123456789abcdef";
	private static final UUID BOB_UUID = UUID.fromString("11111111-2222-3333-4444-555555555555");

	private ModUserBadgeChecks() { }

	public static void run() {
		boolean originalToggle = GeneralModule.INSTANCE.modUserIcon().value();
		try {
			GeneralModule.INSTANCE.modUserIcon().setValue(true);
			checkRegistryParsingAndRegistrationRules();
			checkNameTagDecorationAndAliasInterop();
			checkTabDecoration();
			checkChatDecorationWordBoundariesAndToggle();
		} finally {
			ModUserRegistry.setUsersForChecks(Map.of());
			GeneralModule.INSTANCE.modUserIcon().setValue(originalToggle);
		}
	}

	private static void checkRegistryParsingAndRegistrationRules() {
		String sample = "{\"version\":1,\"updatedAt\":12345,\"users\":{"
			+ "\"01234567-89ab-cdef-0123-456789abcdef\":\"Alice\","
			+ "\"bad-uuid\":\"Ignored\","
			+ "\"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\":\"Valid_User1\""
			+ "}}";
		LinkedHashMap<String, String> parsed = ModUserRegistry.parseRemoteUsers(sample);
		require(parsed != null && parsed.size() == 2, "valid entries parsed and bad UUID skipped");
		require("Alice".equals(parsed.get(ALICE_RAW)), "UUID normalized to 32-hex lowercase");
		require(ModUserRegistry.parseRemoteUsers("not json") == null, "malformed JSON returns null");

		require(!ModUserRegistry.needsRegistration(parsed, ALICE_UUID.toString(), "Alice"),
			"already-registered user with unchanged name needs no re-registration");
		require(ModUserRegistry.needsRegistration(parsed, ALICE_UUID.toString(), "AliceRenamed"),
			"renamed user triggers update registration");
		require(ModUserRegistry.needsRegistration(parsed, BOB_UUID.toString(), "Bob"),
			"missing user triggers one-time registration");
		require(!ModUserRegistry.needsRegistration(parsed, "invalid", "Bob"),
			"invalid UUID rejected");
	}

	private static void checkNameTagDecorationAndAliasInterop() {
		ModUserRegistry.setUsersForChecks(Map.of(ALICE_RAW, "Alice"));

		Component tag = Component.literal("[MVP+] ").withStyle(ChatFormatting.AQUA)
			.append(Component.literal("Alice").withStyle(ChatFormatting.AQUA));
		Component badged = ModUserBadge.decorateNameTag(ALICE_UUID, "Alice", tag);
		require(badged != null && ("[MVP+] " + GLYPH + " Alice").equals(badged.getString()),
			"nametag gets badge right before player name: " + (badged == null ? "null" : badged.getString()));

		Component twice = ModUserBadge.decorateNameTag(ALICE_UUID, "Alice", badged);
		require(twice != null && twice.getString().equals(badged.getString()),
			"nametag decoration is idempotent across siblings");

		Component nonMod = Component.literal("[VIP] Bob");
		require(ModUserBadge.decorateNameTag(BOB_UUID, "Bob", nonMod) == nonMod,
			"non-mod user nametag returned untouched with zero allocation");

		// Interop with PlayerNameTextTransform (alias + gradient) keeps the badge font and white color intact.
		PlayerPresentationProfiles.Entry profile = new PlayerPresentationProfiles.Entry(
			"Alice", "CoolAlice", null, null, null, null, null, List.of(0xFF5555, 0x55AAFF), null);
		Component presented = PlayerNameTextTransform.applyProfile(badged, "Alice", profile, true, true);
		require(presented != null && ("[MVP+] " + GLYPH + " CoolAlice").equals(presented.getString()),
			"PlayerNameTextTransform preserves badge before aliased name: " + (presented == null ? "null" : presented.getString()));
		require(hasBadgeFontStyle(presented), "badge glyph keeps geileraddons:mod_badge font and white color");
	}

	private static void checkTabDecoration() {
		ModUserRegistry.setUsersForChecks(Map.of(
			ALICE_RAW, "Alice",
			"22222222222222222222222222222222", "Farming"
		));

		// Vanilla server tab entry
		Component normal = Component.literal("[MVP+] Alice");
		Component badgedNormal = ModUserBadge.decorateTabPlayer(ALICE_UUID, "Alice", normal);
		require(badgedNormal != null && ("[MVP+] " + GLYPH + " Alice").equals(badgedNormal.getString()),
			"vanilla tab entry badged before username");

		// Hypixel SkyBlock fake `!A-b` player row
		Component sbPlayer = Component.literal("§8[§d250§8] §bAlice §e♲");
		Component badgedSb = ModUserBadge.decorateTabPlayer(BOB_UUID, "!A-b", sbPlayer);
		require(badgedSb != null && ("[250] " + GLYPH + " Alice ♲").equals(badgedSb.getString()),
			"SkyBlock fake tab player row badged cleanly: " + (badgedSb == null ? "null" : badgedSb.getString()));

		// Hypixel SkyBlock stat row with colon should NOT badge even if a user has IGN "Farming"
		Component sbStat = Component.literal("§eSkills: §aFarming 60");
		require(ModUserBadge.decorateTabPlayer(BOB_UUID, "!A-c", sbStat) == sbStat,
			"SkyBlock stat row is not badged");

		// Compact Tab List legacy string
		Component compact = ModUserBadge.decorateCompactTabLine(ALICE_UUID, "Alice", "§7[§a250§7] §bAlice");
		require(("[250] " + GLYPH + " Alice").equals(compact.getString()),
			"Compact Tab List line badged cleanly: " + compact.getString());
		require(hasBadgeFontStyle(compact), "Compact Tab List badge uses mod_badge font");
	}

	private static void checkChatDecorationWordBoundariesAndToggle() {
		ModUserRegistry.setUsersForChecks(Map.of(
			ALICE_RAW, "Alice",
			"33333333333333333333333333333333", "Ace"
		));

		HoverEvent hover = new HoverEvent.ShowText(Component.literal("Click to message"));
		Component hypixelChat = Component.literal("§b[MVP§c+§b] Alice§f: nice Place and Graceful run")
			.withStyle(Style.EMPTY.withHoverEvent(hover));
		Component decorated = ModUserBadge.decorateChat(hypixelChat);
		require(decorated != null
			&& ("[MVP+] " + GLYPH + " Alice: nice Place and Graceful run").equals(decorated.getString()),
			"chat badges exact username token and ignores substrings: " + (decorated == null ? "null" : decorated.getString()));
		require(hasBadgeFontStyle(decorated), "chat badge keeps mod_badge font");

		Component translated = Component.translatable("chat.type.text", Component.literal("Ace"), Component.literal("gg"));
		Component badgedTrans = ModUserBadge.decorateChat(translated);
		require(badgedTrans != null && badgedTrans.getString().contains(GLYPH + " Ace"),
			"translatable chat message badged");

		// Toggle off disables badges immediately and changes revision
		long revOn = ModUserBadge.chatPresentationRevision();
		GeneralModule.INSTANCE.modUserIcon().setValue(false);
		long revOff = ModUserBadge.chatPresentationRevision();
		require(revOn != revOff, "toggling Mod User Icon bumps chat presentation revision");
		require(ModUserBadge.decorateChat(hypixelChat) == hypixelChat, "toggle off disables chat badges");
		require(ModUserBadge.decorateNameTag(ALICE_UUID, "Alice", Component.literal("Alice")).getString().equals("Alice"),
			"toggle off disables nametag badges");
	}

	private static boolean hasBadgeFontStyle(Component component) {
		boolean[] matched = { false };
		component.visit((style, text) -> {
			if (text.contains(GLYPH)
				&& style.getFont().toString().contains("geileraddons:mod_badge")
				&& style.getColor() != null && style.getColor().getValue() == 0xFFFFFF
				&& Integer.valueOf(0).equals(style.getShadowColor())) {
				matched[0] = true;
				return Optional.of(Boolean.TRUE);
			}
			return Optional.empty();
		}, Style.EMPTY);
		return matched[0];
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError("ModUserBadgeChecks failed: " + message);
	}
}
