package geiler.addons.client.tablist;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;

/** Offline checks for the Compact Tab List core: text, player sorting, custom names, footer and columns. */
public final class CompactTabListChecks {
	private CompactTabListChecks() {
	}

	public static void main(String[] arguments) {
		run();
	}

	public static void run() {
		checkLegacyAndTypes();
		checkSortAndNames();
		checkFooter();
		checkLayoutAndFireSales();
		System.out.println("Compact Tab List checks passed");
	}

	private static final String ZED = "§8[§b100§8] §bZed";
	private static final String ALICE = "§8[§b50§8] §c[MVP§d+§c] §cAlice §7♲";
	private static final String BOB = "§8[§a300§8] §7bob §aⒷ";

	private static CompactTabList.Options options(CompactTabList.Sort sort, boolean hideRank, boolean hideEmblem, boolean brackets) {
		return new CompactTabList.Options(sort, false, hideRank, hideEmblem, false, brackets, false, false, false, false);
	}

	private static CompactTabList.Context context() {
		return new CompactTabList.Context(false, false, name -> CompactTabList.Social.OTHER, name -> 0);
	}

	private static List<String> tab() {
		List<String> tab = new ArrayList<>(List.of("§a§lPlayers (3)", ZED, ALICE, BOB, ""));
		while (tab.size() < 20) tab.add(" §7Filler " + tab.size());
		return tab;
	}

	private static void checkLegacyAndTypes() {
		Component line = Component.literal("Area: ").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
			.append(Component.literal("Hub").withStyle(ChatFormatting.GREEN));
		require(CompactTabList.INSTANCE.legacy(line).equals("§b§lArea: §r§a§lHub"), "a component becomes legacy text per styled piece (children keep the parent bold)");
		require(CompactTabList.INSTANCE.legacyLines(Component.literal("a\nb").withStyle(ChatFormatting.RED)).equals(List.of("§ca", "§cb")),
			"each line keeps the color it starts in");
		require(CompactTabList.INSTANCE.typeOf(ZED) == CompactTabList.Type.PLAYER, "a [level] name row is a player");
		require(CompactTabList.INSTANCE.typeOf(" §7Foo") == CompactTabList.Type.TEXT, "an indented row is text");
		require(CompactTabList.INSTANCE.typeOf("§b§lArea: §aHub") == CompactTabList.Type.SUB_TITLE, "anything else is a sub-title");
		require("Zed".equals(new CompactTabList.Line(ZED, CompactTabList.Type.PLAYER, null).username()), "the face is looked up by the name");
	}

	private static void checkSortAndNames() {
		var data = new java.util.HashMap<String, CompactTabList.PlayerData>();
		List<String> sorted = CompactTabList.INSTANCE.sort(tab(), options(CompactTabList.Sort.NAME, false, false, false), context(), data);
		require(sorted.subList(0, 4).equals(List.of("§a§lPlayers (3)", ALICE, BOB, ZED)), "Name (Abc) sorts the player rows: " + sorted);
		require(sorted.size() == 20 && sorted.get(4).isEmpty(), "the rows after the players stay");
		List<String> levels = CompactTabList.INSTANCE.sort(tab(), options(CompactTabList.Sort.SB_LEVEL, false, false, false), context(),
			new java.util.HashMap<>());
		require(levels.subList(1, 4).equals(List.of(BOB, ZED, ALICE)), "SB Level sorts highest first");
		List<String> profile = CompactTabList.INSTANCE.sort(tab(), options(CompactTabList.Sort.PROFILE_TYPE, false, false, false), context(),
			new java.util.HashMap<>());
		require(profile.get(1).equals(ALICE) && profile.get(2).equals(BOB), "Ironman before bingo before the rest");
		var alice = data.get(ALICE);
		require(alice.getName().equals("Alice") && alice.getIronman() && alice.getSbLevel() == 50, "ranked name, level and ironman are read");
		require(data.get(BOB).getBingoLevel() == 1, "the bingo rank comes from the emblem color");
		require(CompactTabList.INSTANCE.customName(alice, options(CompactTabList.Sort.RANK, false, false, false), context())
			.equals("§8[§b50§8] §r§c[MVP§d+§c] §cAlice §r§7♲"), "default custom name keeps level, rank and emblem");
		require(CompactTabList.INSTANCE.customName(alice, options(CompactTabList.Sort.RANK, true, true, true), context())
			.equals("§b50 §r§bAlice §r§7♲"), "hidden rank color, emblem and brackets");
		require(CompactTabList.INSTANCE.customName(data.get(BOB), options(CompactTabList.Sort.RANK, false, true, false), context())
			.equals("§8[§a300§8] §r§7bob"), "a hidden bingo emblem without the rank number shows nothing");
		var keep = new CompactTabList.Context(true, false, name -> CompactTabList.Social.OTHER, name -> 0);
		require(CompactTabList.INSTANCE.sort(tab(), options(CompactTabList.Sort.NAME, false, false, false), keep, new java.util.HashMap<>())
			.equals(tab()), "dungeons and Kuudra keep the order");
	}

	private static List<String> footer() {
		return List.of("", "§a§lActive Effects", "§7You have 3 active effects. Use \"/effects\" to see them!", "",
			"§d§lCookie Buff", "§7Not active! Obtain booster cookies from the community", "§7shop in the hub.", "",
			"§a§lUpgrades", "§eWardrobe Slots IV§r§7 5 Days", "", "§eSTORE.HYPIXEL.NET");
	}

	private static void checkFooter() {
		var column = CompactTabList.INSTANCE.footerColumn(footer());
		require(column != null && column.getTitle().equals("§2§lOther"), "the footer becomes the Other column");
		require(column.getLines().equals(List.of("", "§a§lActive Effects: §e3", "", "§d§lCookie Buff", "§7 Not Active", "",
			"§a§lUpgrades", " §eWardrobe Slots IV", "§e§r§7 5 Days")), "effects, cookie and upgrades are compacted: " + column.getLines());
		var god = CompactTabList.INSTANCE.footerColumn(List.of("§a§lActive Effects", "§7You have a God Potion active! 12 Hours"));
		require(god.getLines().equals(List.of("§a§lActive Effects:", " §cGod Potion§r: 12 Hours")), "a God Potion shows its timer");
	}

	private static void checkLayoutAndFireSales() {
		var layout = CompactTabList.INSTANCE.layout(tab(), footer(), options(CompactTabList.Sort.NAME, false, false, false), context());
		var first = layout.getColumns().get(0);
		require(layout.getPlayers() == 3 && first.get(0).getType() == CompactTabList.Type.TITLE
			&& first.get(0).getText().equals("§a§lPlayers (3)"), "a column starts with its title");
		require(first.get(1).getText().equals(ALICE) && first.get(1).getCustomName() != null, "players carry their custom name");
		require(first.stream().anyMatch(l -> l.getText().equals("§2§lOther")), "the Other column follows after a spacer");
		require(layout.getColumns().stream().allMatch(c -> c.size() <= CompactTabList.MAX_LINES), "no column is longer than 22 lines");
		var lines = List.of(
			new CompactTabList.Line("§6§lFire Sales: §r§f(1)", CompactTabList.Type.SUB_TITLE, null),
			new CompactTabList.Line(" §fSome Skin", CompactTabList.Type.TEXT, null),
			new CompactTabList.Line("§b§lArea: §aHub", CompactTabList.Type.SUB_TITLE, null),
			new CompactTabList.Line(" §fBar", CompactTabList.Type.TEXT, null));
		require(CompactTabList.INSTANCE.dropFireSales(lines, true).equals(lines.subList(2, 4)), "Hide Fire Sale Adverts drops the section");
		require(CompactTabList.INSTANCE.dropFireSales(lines, false).equals(lines), "off keeps it");
	}

	private static void require(boolean ok, String what) {
		if (!ok) throw new AssertionError(what);
	}
}
