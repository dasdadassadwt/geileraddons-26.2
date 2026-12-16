package geiler.addons.client.module.impl;

import geiler.addons.client.module.impl.HideSpamModule.Line;

/** Focused behavior checks for the Hide Spam chat rules. */
public final class HideSpamChecks {
	private HideSpamChecks() { }

	public static void main(String[] args) {
		check(HideSpamModule.match("This ability is on cooldown for 5s.") == Line.COOLDOWN
			&& HideSpamModule.match("This ability is on cooldown for 1.5s.") == Line.COOLDOWN
			&& HideSpamModule.match("No more charges, next one in 3s!") == Line.COOLDOWN,
			"ability cooldown lines match");
		check(HideSpamModule.match("There are blocks in the way!") == Line.BLOCKS, "blocks in the way matches");
		check(HideSpamModule.match("Your Implosion hit 1 enemy for 1,234,567.8 damage.") == Line.DAMAGE
			&& HideSpamModule.match("Your Molten Wave hit 12 enemies for 25,000 damage.") == Line.DAMAGE
			&& HideSpamModule.match("Your Spirit Sceptre hit 3 enemies for 900 damage.") == Line.DAMAGE,
			"ability damage lines match singular and plural with comma numbers");
		check(HideSpamModule.match("You healed yourself for 120 health!") == Line.HEAL_BREAKER
			&& HideSpamModule.match("Steve_1 healed you for 1,200 health!") == Line.HEAL_BREAKER,
			"heal lines match");
		check(HideSpamModule.match("A mystical force prevents you from digging that block!") == Line.HEAL_BREAKER
			&& HideSpamModule.match("A mystical force prevents you digging in this room!") == Line.HEAL_BREAKER
			&& HideSpamModule.match("A mystical force prevents you digging there!") == Line.HEAL_BREAKER
			&& HideSpamModule.match("You don't have enough charges to break this block right now!") == Line.HEAL_BREAKER,
			"dungeon breaker lines match");
		check(HideSpamModule.match("+5 Kill Combo") == Line.COMBO
			&& HideSpamModule.match("+5 Kill Combo +3% ✯ Magic Find") == Line.COMBO
			&& HideSpamModule.match("+5 Kill Combo +10 coins per kill") == Line.COMBO
			&& HideSpamModule.match("+5 Kill Combo +2☯ Combat Wisdom") == Line.COMBO
			&& HideSpamModule.match("Your Kill Combo has expired! You reached a 50 Kill Combo!") == Line.COMBO,
			"kill combo lines match");
		check(HideSpamModule.match("Warped from the Spawn Teleport Pad to the Hub Teleport Pad!") == Line.TELEPORT_PAD
			&& HideSpamModule.match("This Teleport Pad does not have a destination set!") == Line.TELEPORT_PAD,
			"teleport pad lines match");
		check(HideSpamModule.match("Mimic Killed!") == Line.MIMIC
			&& HideSpamModule.match("Party > Steve: Mimic dead!") == Line.MIMIC
			&& HideSpamModule.match("$SKYTILS-DUNGEON-SCORE-MIMIC$") == Line.MIMIC
			&& HideSpamModule.match("The Mimic Killed! soon") == null,
			"mimic lines match");
		check(HideSpamModule.match("Autopet equipped your [Lvl 100] Tiger! VIEW RULE") == Line.AUTOPET
			&& HideSpamModule.match("Autopet equipped your [Lvl 100] Tiger!") == null,
			"autopet line needs the VIEW RULE tail");
		check(HideSpamModule.match("New day! Your Lottery buff changed!") == Line.LOTTERY
			&& HideSpamModule.match("New buff: Gain +5 Fig Fortune.") == Line.LOTTERY
			&& HideSpamModule.match("You can disable this messaging by toggling Lottery in your /hotf!") == Line.LOTTERY,
			"lottery lines match");
		check(HideSpamModule.match("New day! Your Sky Mall buff changed!") == Line.SKY_MALL
			&& HideSpamModule.match("New buff: Gain +20 Mining Speed.") == Line.SKY_MALL
			&& HideSpamModule.match("New buff: -10% Pickaxe Ability cooldowns.") == Line.SKY_MALL
			&& HideSpamModule.match("You can disable this messaging by toggling Sky Mall in your /hotm!") == Line.SKY_MALL,
			"sky mall lines match");
		check(HideSpamModule.match("DUNGEON BUFF! Steve found a Blessing of Power V! (1m 23s)") == Line.BLESSING
			&& HideSpamModule.match("DUNGEON BUFF! A Blessing of Wisdom II was found! (4m 2s)") == Line.BLESSING
			&& HideSpamModule.match("Granted you +6 ❁ Strength & +4 ☠ Crit Damage.") == Line.BLESSING
			&& HideSpamModule.match("Also granted you +120 ❤ Health and +12% Healing.") == Line.BLESSING
			&& HideSpamModule.match("A Blessing of Life was picked up!") == Line.BLESSING
			&& HideSpamModule.match("Party > Steve: Blessing of Power V") == null
			&& HideSpamModule.match("[MVP+] Steve: Granted you +6 Strength & +4 Crit Damage.") == null,
			"blessing announcement lines match, player chat passes");
		check(HideSpamModule.match("[MVP+] Steve: This ability is on cooldown for 5s.") == null
			&& HideSpamModule.match("This ability is on cooldown for soon.") == null
			&& HideSpamModule.match("Your Implosion hit enemies for damage.") == null
			&& HideSpamModule.match("There are blocks in the way") == null
			&& HideSpamModule.match("You healed yourself for 5 health! Nice") == null
			&& HideSpamModule.match("") == null,
			"player chat and near-miss lines pass");

		// Shapes from the live chat log (2026-12-06), with and without the stacking counter.
		for (String attunement : new String[] {"ASHEN", "AURIC", "SPIRIT", "CRYSTAL"}) {
			check(HideSpamModule.match("Strike using the " + attunement + " attunement on your dagger!") == Line.ATTUNEMENT_STRIKE
				&& HideSpamModule.match("Strike using the " + attunement + " attunement on your dagger! (x2)") == Line.ATTUNEMENT_STRIKE,
				attunement + " strike matches");
		}
		check(HideSpamModule.match("Strike using the FIERY attunement on your dagger!") == null
			&& HideSpamModule.match("Strike using the ASHEN attunement on your dagger! (2)") == null,
			"an unknown attunement or a bad counter passes");
		check(HideSpamModule.match("You earned 1,539 GEXP + 12 Event EXP from playing SkyBlock!") == Line.GEXP
			&& HideSpamModule.match("You earned 125 GEXP from playing SkyBlock!") == Line.GEXP
			&& HideSpamModule.match("You earned GEXP from playing SkyBlock!") == null,
			"GEXP lines match with and without Event EXP");
		check(HideSpamModule.match("[Sacks] +1,407 items. (Last 19s.)") == Line.SACKS
			&& HideSpamModule.match("[Sacks] +1 item. (Last 5s.)") == Line.SACKS
			&& HideSpamModule.match("[Sacks] +1 item. (Last 5s.) (x2)") == Line.SACKS
			&& HideSpamModule.match("[Sacks] +1,039 items, -960 items. (Last 11s.)") == Line.SACKS
			&& HideSpamModule.match("[Sacks] -1 item. (Last 4s.)") == Line.SACKS
			&& HideSpamModule.match("[MVP+] Steve: [Sacks] +1 item. (Last 5s.)") == null,
			"sacks lines match, player chat passes");
		check(HideSpamModule.match("Your Slayer Kill gave you 250 HP healing for 5 seconds!") == Line.SLAYER_HEAL
			&& HideSpamModule.match("Your Slayer Kill gave you 1,250 HP healing for 10 seconds! (x3)") == Line.SLAYER_HEAL,
			"slayer heal lines match");
		check(HideSpamModule.match("You took 1,500 true damage from Quazii's beam!") == Line.TRUE_DAMAGE
			&& HideSpamModule.match("You took 400 true damage from Typhoeus's fire! (x2)") == Line.TRUE_DAMAGE
			&& HideSpamModule.match("You took 90 true damage from a fire pit!") == Line.TRUE_DAMAGE
			&& HideSpamModule.match("[MVP+] Steve: You took 90 true damage from a fire pit!") == null,
			"true damage lines match any source");

		// Diana: spade, burrow and burrow loot lines (wording from SBO's MessageHider and tracker).
		check(HideSpamModule.match("Follow the arrows!") == Line.SPADE
			&& HideSpamModule.match("Couldn't find an appropriate burrow, try again!") == Line.SPADE,
			"spade lines match");
		check(HideSpamModule.match("You dug out a Griffin Burrow! (1/4)") == Line.BURROWS
			&& HideSpamModule.match("You finished the Griffin burrow chain! (4/4)") == Line.BURROWS
			&& HideSpamModule.match("Defeat all the burrow defenders in order to dig it!") == Line.BURROWS
			&& HideSpamModule.match("Uh oh! You dug out a Minos Hunter!") == Line.BURROWS
			&& HideSpamModule.match("Woah! You dug out a Sphinx!") == Line.BURROWS
			&& HideSpamModule.match("[MVP+] Steve: Uh oh! You dug out a Minos Hunter!") == null,
			"burrow and dug-out mob lines match");
		check(HideSpamModule.match("RARE DROP! You dug out a Griffin Feather!") == Line.BURROW_LOOT
			&& HideSpamModule.match("RARE DROP! You dug out a Mythos Fragment!") == Line.BURROW_LOOT
			&& HideSpamModule.match("Wow! You dug out 12,500 coins!") == Line.BURROW_LOOT
			&& HideSpamModule.match("RARE DROP! You dug out a Minos Relic!") == null
			&& HideSpamModule.match("[MVP+] Steve: Wow! You dug out 12,500 coins!") == null,
			"common burrow loot matches, rare drops and player chat pass");

		HideSpamModule module = HideSpamModule.INSTANCE;
		check(module.booleanSettings().size() == 19
			&& module.booleanSettings().stream().filter(s -> s.value()).count() == 16,
			"the sixteen original toggles default on, the three Diana toggles off");
		check(!module.isEnabled() && !module.shouldHide("There are blocks in the way!"),
			"Hide Spam is off by default and hides nothing while off");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
