package geiler.addons.client.hunting;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Offline checks for the Shards menu of Hunting Methods: the bundled list, the search and the price sort. */
public final class HuntingShardsChecks {
	private HuntingShardsChecks() { }

	public static void main(String[] args) { run(); }

	public static void run() {
		checkBundledList();
		checkView();
	}

	private static void checkBundledList() {
		List<HuntingShards.Shard> all = HuntingShards.all();
		require(all.size() == 105, "bundled shard count, was " + all.size());
		require(all.stream().map(HuntingShards.Shard::getShardId).distinct().count() == all.size(), "shard ids are unique");
		for (HuntingShards.Shard s : all) {
			require(s.getShardId().matches("SHARD_[A-Z0-9_]{1,40}"), "bazaar id " + s.getShardId());
			require(!s.getTools().isEmpty() && Set.of("Black Hole", "Lasso", "Fishing Net").containsAll(s.getTools()), "only direct catches: " + s.getName());
			require(s.getOther().stream().noneMatch(o -> o.contains("Charm") || o.contains("Capsule")), "no Charm or Critter Capsule: " + s.getName());
		}
		require(all.stream().allMatch(s -> s.getOther().stream().noneMatch(o -> o.contains("Honeycomb"))) && all.stream().noneMatch(s -> s.getName().equals("Stag Beetle")), "Honeycomb shards are left out");
		for (HuntingShards.Method m : HuntingShards.Method.values()) require(all.stream().anyMatch(m::matches), "filter finds shards: " + m);
		require(all.stream().noneMatch(s -> s.getName().equals("Chameleon")), "tree-gift-only shards are left out");
		HuntingShards.Shard grizzly = all.stream().filter(s -> s.getName().equals("Grizzly Bear")).findFirst().orElseThrow();
		require(grizzly.getTools().equals(List.of("Black Hole", "Lasso")), "a shard lists every tool");
	}

	private static void checkView() {
		List<HuntingShards.Shard> shards = List.of(
			new HuntingShards.Shard("A", "Drowned", List.of("Black Hole"), List.of("Seacurse", "Tidetot"), List.of()),
			new HuntingShards.Shard("B", "Cod", List.of("Fishing Net"), List.of(), List.of()),
			new HuntingShards.Shard("C", "Fly", List.of("Lasso"), List.of("Fly"), List.of("Fusing Bug Family.")));
		Map<String, ShardPrice> prices = Map.of("A", new ShardPrice(50, 100), "B", new ShardPrice(80, 90), "C", new ShardPrice(0, 0));
		require(ids(shards, prices, "", HuntingShards.Column.OFFER, true).equals(List.of("A", "B", "C")), "offer, high to low");
		require(ids(shards, prices, "", HuntingShards.Column.OFFER, false).equals(List.of("B", "A", "C")), "offer, low to high, no price last");
		require(ids(shards, prices, "", HuntingShards.Column.INSTA, true).equals(List.of("B", "A", "C")), "insta sorts by its own price");
		require(ids(shards, prices, "", HuntingShards.Column.SHARD, false).equals(List.of("B", "A", "C")), "name, A to Z");
		require(ids(shards, Map.of(), "", HuntingShards.Column.OFFER, true).size() == 3, "shards show before prices load");
		require(ids(shards, prices, " seaCURSE ", HuntingShards.Column.OFFER, true).equals(List.of("A")), "search finds a mob name");
		require(ids(shards, prices, "cod", HuntingShards.Column.OFFER, true).equals(List.of("B")), "a shard without mobs is found by its name");
		require(ids(shards, prices, "nothing", HuntingShards.Column.OFFER, true).isEmpty(), "no match");
		require(filtered(shards, prices, HuntingShards.Method.LASSO).equals(List.of("C")), "one method");
		require(filtered(shards, prices, HuntingShards.Method.LASSO, HuntingShards.Method.FISHING_NET).equals(List.of("B", "C")), "several methods show shards of any of them");
		require(filtered(shards, prices, HuntingShards.Method.FUSION).equals(List.of("C")), "other sources filter too");
	}

	private static List<String> filtered(List<HuntingShards.Shard> shards, Map<String, ShardPrice> prices, HuntingShards.Method... methods) {
		return HuntingShards.view(shards, prices, "", Set.of(methods), HuntingShards.Column.OFFER, true).stream().map(r -> r.getShard().getShardId()).toList();
	}

	private static List<String> ids(List<HuntingShards.Shard> shards, Map<String, ShardPrice> prices, String query, HuntingShards.Column column, boolean descending) {
		return HuntingShards.view(shards, prices, query, Set.of(), column, descending).stream().map(r -> r.getShard().getShardId()).toList();
	}

	private static void require(boolean ok, String what) {
		if (!ok) throw new AssertionError("HuntingShards: " + what);
	}
}
