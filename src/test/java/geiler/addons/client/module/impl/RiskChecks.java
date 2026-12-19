package geiler.addons.client.module.impl;

import geiler.addons.client.gui.RiskBadge;
import geiler.addons.client.macro.MacroCondition;
import geiler.addons.client.macro.MacroDefinition;
import geiler.addons.client.macro.MacroRisk;
import geiler.addons.client.macro.MacroStep;
import geiler.addons.client.module.Category;
import geiler.addons.client.module.Module;
import geiler.addons.client.module.Risk;

/** Offline checks for the warning triangles: the fixed module table, macro grading and the badge shape. */
public final class RiskChecks {
	private RiskChecks() { }

	private static Module named(String name) {
		return new Module(name, "check", Category.MISCELLANEOUS, false) { };
	}

	public static void run() {
		check(named("Auto Experiments").risk() == Risk.YELLOW && named("Auto Croesus").risk() == Risk.YELLOW,
			"automation helpers are yellow");
		check(named("Auto i4").risk() == Risk.RED && named("Tiki Macro").risk() == Risk.RED && named("Rotation Engine").risk() == Risk.RED,
			"aim and movement automation is red");
		check(named("Secret Routes").risk() == Risk.NONE && named("Tiki Helper").risk() == Risk.NONE, "legit helpers carry no triangle");

		check(MacroRisk.node(new MacroStep.Chat("x"), Risk.YELLOW) == Risk.YELLOW && MacroRisk.node(new MacroStep.Chat("x"), Risk.NONE) == Risk.NONE
			&& MacroRisk.node(new MacroStep.Wait(1, 2), Risk.YELLOW) == Risk.NONE, "only action blocks of a yellow macro carry the triangle");

		check(RiskBadge.rowWidth(0) == 1 && RiskBadge.rowWidth(7) == RiskBadge.WIDTH, "the triangle grows from a point to the full width");

		MacroDefinition one = new MacroDefinition(1);
		one.steps().add(new MacroStep.Chat("hi"));
		one.steps().add(new MacroStep.Wait(10, 20));
		check(MacroRisk.of(one) == Risk.NONE, "one action plus a wait is not risky");
		one.steps().add(new MacroStep.Command("/x"));
		check(MacroRisk.of(one) == Risk.YELLOW, "two actions in a row are yellow");

		MacroDefinition branches = new MacroDefinition(2);
		MacroStep.IfElse branch = new MacroStep.IfElse(new MacroCondition.Always(true));
		branch.thenSteps().add(new MacroStep.Chat("a"));
		branch.elseSteps().add(new MacroStep.Chat("b"));
		branches.steps().add(branch);
		check(MacroRisk.of(branches) == Risk.NONE, "actions in separate if branches do not add up");

		MacroDefinition loop = new MacroDefinition(3);
		MacroStep.Repeat repeat = new MacroStep.Repeat(false, 5);
		repeat.steps().add(new MacroStep.Chat("a"));
		loop.steps().add(repeat);
		check(MacroRisk.of(loop) == Risk.YELLOW, "one action in a loop that runs several times is yellow");

		MacroDefinition aim = new MacroDefinition(4);
		aim.steps().add(new MacroStep.LookAtMob());
		check(MacroRisk.of(aim) == Risk.RED, "a macro that aims is red");
		aim.setEnabled(false);
		check(MacroRisk.highest(java.util.List.of(one, aim)) == Risk.YELLOW, "a switched-off macro does not raise the module");
		playerEsp();
	}

	/** Player ESP's pure filters live next to the risk checks to keep one small registration. */
	static void playerEsp() {
		java.util.Set<String> only = PlayerEspModule.parseNames("Alice, bob;CAROL");
		check(only.equals(java.util.Set.of("alice", "bob", "carol")), "names split on comma, semicolon and space, lower case");
		check(PlayerEspModule.nameAllowed(java.util.Set.of(), "Anyone") && PlayerEspModule.nameAllowed(only, "BOB")
			&& !PlayerEspModule.nameAllowed(only, "Dave"), "an empty name list allows everyone, else only the listed names");
		check(PlayerEspModule.islandAllowed(java.util.Set.of(), "HUB") && PlayerEspModule.islandAllowed(java.util.Set.of("HUB"), "HUB")
			&& !PlayerEspModule.islandAllowed(java.util.Set.of("HUB"), "GARDEN"), "no islands selected means every island");
		check(PlayerEspModule.INSTANCE.booleanSettings().stream().anyMatch(b -> b.name().equals("Hub")), "an island switch exists per island");
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("RiskChecks: " + message);
	}
}
