package geiler.addons.client.diana;

import geiler.addons.client.entity.RareMob;
import java.util.List;
import java.util.Set;

/** Offline checks for Diana mob names, own mobs, the hittable lynx, shared mob messages and kill times. */
public final class DianaMobsChecks {
	private DianaMobsChecks() {
	}

	public static void run() {
		names();
		ownMobs();
		lynx();
		share();
		killTimes();
	}

	private static void names() {
		Set<String> common = Set.of("Minos Champion", "Harpy", "Gaia Construct");
		require("Minos Inquisitor".equals(DianaMobs.classify("[Lv750] ✯ Minos Inquisitor 40M/40M❤", common)), "a rare mob is read from its name tag");
		require("Minos Champion".equals(DianaMobs.classify("[Lv310] Corrupted Minos Champion 1.2M/2M❤", common)), "a common mob loses its Corrupted prefix");
		require(DianaMobs.LYNX.equals(DianaMobs.classify("[Lv300] Bagheera 2M/2M❤", common)), "either cat of the pair is a Siamese Lynx");
		require("King Minos".equals(DianaMobs.classify("12 Hits", common)), "King Minos shows only his hits for a while");
		require(DianaMobs.classify("Minos Champion", common) == null, "a tag without health is not a mob");
		require("Minos Inquisitor".equals(DianaMobs.classify("Minos Inquisitor", common))
			&& "Minos Inquisitor".equals(DianaMobs.classify("[Lv750] Minos Inquisitor", common)), "a rare mob needs no health on its tag");
		require("Sphinx".equals(DianaMobs.classify("Sphinx", common)) && "Manticore".equals(DianaMobs.classify("Manticore 5M/5M❤", common)), "the other rare mobs too");
		require(DianaMobs.classify("King Minos", common) != null, "King Minos by name");
		require(DianaMobs.classify("[Lv5] Zombie 100/100❤", common) == null, "other Hub mobs are not Diana mobs");
		require("Minotaur".equals(DianaMobs.mobFromDigLine("Oi! You dug out a Minotaur!", Set.of("Minotaur"))), "a dig line names its mob");
		require(DianaMobs.LYNX.equals(DianaMobs.mobFromDigLine("You dug out Siamese Lynxes!", common)), "the lynx pair too");
		require("Minos Inquisitor".equals(DianaMobs.mobFromDigLine("You dug out a Minos Inquisitor!", common)), "and rare mobs");
		require(DianaMobs.mobFromDigLine("Wow! You dug out 12,345 coins!", common) == null
			&& DianaMobs.mobFromDigLine("You dug out a Griffin Burrow! (2/4)", common) == null, "coins and burrows are not mobs");
		require(DianaMobs.hasShuriken("[Lv750] ✯ Minos Inquisitor 40M/40M❤"), "the star marks a used shuriken");
		require(!DianaMobs.hasShuriken("[Lv750] Minos Inquisitor 40M/40M❤"), "no star, no shuriken");
		require(DianaMobs.rareOf("Minos Inquisitor") == RareMob.MINOS_INQUISITOR && DianaMobs.rareOf("Harpy") == null, "rare mobs by name");
	}

	private static void ownMobs() {
		DianaMobs.OwnDigs digs = new DianaMobs.OwnDigs();
		digs.onDug("Harpy", 0, 0, 10_000, false);
		require(!digs.claim("Minos Champion", 1, 1, 10_500), "a different mob is not the one dug");
		require(!digs.claim("Harpy", 30, 0, 10_500), "a mob far from the dig is someone else's");
		require(digs.claim("Harpy", 2, 3, 10_500), "the mob by the dig is yours");
		require(!digs.claim("Harpy", 2, 3, 10_600), "one dig gives one mob");
		digs.onDug(DianaMobs.LYNX, 0, 0, 20_000, false);
		require(digs.claim(DianaMobs.LYNX, 1, 0, 20_200) && digs.claim(DianaMobs.LYNX, 0, 1, 20_200), "a lynx dig gives both cats");
		digs.onDug("Harpy", 0, 0, 30_000, false);
		require(!digs.claim("Harpy", 0, 0, 34_000), "a mob seen 4 s after the dig is not from it");
		digs.onDug("Minos Inquisitor", 0, 0, 50_000, true);
		require(digs.claim("Minos Inquisitor", 15, 0, 65_000), "a cocoon hatches up to 20 s later and 20 blocks away");
	}

	private static void lynx() {
		List<double[]> cats = List.of(new double[] {0, 70, 0}, new double[] {4, 70, 0});
		require(DianaMobs.pickCat(0.3, 72, 0.2, cats) == 0, "the particle sits on the nearer cat");
		require(DianaMobs.pickCat(10, 72, 0, cats) == -1, "a particle far from both cats is no one's");
		List<double[]> close = List.of(new double[] {0, 70, 0}, new double[] {0.1, 70, 0});
		require(DianaMobs.pickCat(0.05, 71, 0, close) == -1, "two cats too close to tell apart pick neither");
	}

	private static void share() {
		require("x: 10, y: 70, z: -5 | Minos Inquisitor".equals(DianaShare.format(10, 70, -5, RareMob.MINOS_INQUISITOR)), "the shared message format");
		DianaShare.Received r = DianaShare.parse("Party > [MVP+] Bob: x: 10, y: 70, z: -5 | Minos Inquisitor");
		require(r != null && "Bob".equals(r.getSender()) && r.getMob() == RareMob.MINOS_INQUISITOR && r.getX() == 10 && r.getZ() == -5 && r.getParty(),
			"a party share is read with its sender and mob");
		r = DianaShare.parse("[MVP+] Ann: [SBO] x: -20, y: 72, z: 33 | Manticore");
		require(r != null && r.getMob() == RareMob.MANTICORE && !r.getParty(), "a tagged all chat share is read");
		r = DianaShare.parse("Party > Bob: x: 1, y: 70, z: 2 | Inq");
		require(r != null && r.getMob() == RareMob.MINOS_INQUISITOR, "short mob names are read");
		require(DianaShare.parse("Party > Bob: x: 1, y: 70, z: 2") == null, "coordinates without a Diana mob are not a share");
		require("Bob".equals(DianaShare.deadSender("Party > [VIP] Bob: Inquisitor dead!")), "a dead line names its sender");
		require("Bob".equals(DianaShare.deadSender("Party > Bob: Rare Diana Mob dead!")), "the general dead line too");
		require("Bob".equals(DianaShare.deadSender("Party > Bob: King Minos dead! Killed in 41.2s")), "the kill time line counts as dead");
		require(DianaShare.deadSender("Party > Bob: the inquisitor is not dead") == null, "other lines are not");
	}

	private static void killTimes() {
		KillTimes times = new KillTimes();
		times.start(RareMob.KING_MINOS, 1_000);
		require(times.finish(RareMob.KING_MINOS, 5_000, false) == null, "a mob that left your range has no kill time");
		times.start(RareMob.KING_MINOS, 1_000);
		KillTimes.Kill k = times.finish(RareMob.KING_MINOS, 46_200, true);
		require(k != null && k.getMs() == 45_200 && k.isBest() && k.getPreviousBestMs() == null, "the first kill is a personal best");
		times.start(RareMob.KING_MINOS, 0);
		k = times.finish(RareMob.KING_MINOS, 50_000, true);
		require(k != null && !k.isBest() && k.getPreviousBestMs() == 45_200L, "a slower kill keeps the best");
		require(times.finish(RareMob.KING_MINOS, 60_000, true) == null, "no timer, no kill");
		require("45.2s".equals(KillTimes.format(45_200)) && "1m 5.0s".equals(KillTimes.format(65_000)), "kill times read as seconds and minutes");
		times.start(RareMob.SPHINX, 0);
		times.cancel(RareMob.SPHINX);
		require(times.finish(RareMob.SPHINX, 9_000, true) == null, "a cocooned mob's timer is dropped");
	}

	private static void require(boolean ok, String message) {
		if (!ok) throw new AssertionError(message);
	}
}
