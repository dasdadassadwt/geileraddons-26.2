package geiler.addons.client.macro;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import geiler.addons.client.config.MacroStepConfigCodec;

import java.util.List;

/** Round-trip and rule checks for the nodes and fields added to the macro editor. */
public final class MacroEditorNodeChecks {
	private MacroEditorNodeChecks() {
	}

	public static void run() {
		checkNumberHelpers();
		checkNewNodesRoundTrip();
		checkSharedFieldsRoundTrip();
		checkControlNodesRoundTrip();
		checkRandomSplitIsAContainer();
		checkRoundThreeNodes();
		checkVariableScan();
		checkOldDataStillLoads();
	}

	private static void checkNumberHelpers() {
		assertEquals("5", MacroFlowRules.formatNumber(5.0), "a whole number prints without .0");
		assertEquals("2.5", MacroFlowRules.formatNumber(2.5), "a fraction keeps its digits");
		assertEquals("10000000", MacroFlowRules.formatNumber(1.0E7), "a large whole number prints in plain digits");
		assertEquals(1234.0, MacroFlowRules.parseFirstNumber("Purse: 1,234 coins"), "thousands commas are dropped");
		assertEquals(1_200_000.0, MacroFlowRules.parseFirstNumber("worth 1.2M"), "an m suffix scales by a million");
		assertEquals(null, MacroFlowRules.parseFirstNumber("no digits here"), "no digits means no number");
		assertEquals(null, MacroFlowRules.parseFirstNumber(null), "null text means no number");
	}

	private static List<MacroStep> roundTrip(List<MacroStep> steps) {
		JsonArray encoded = MacroStepConfigCodec.encode(steps);
		// A deep copy proves the decoder does not depend on objects shared with the encoder.
		return MacroStepConfigCodec.decode(encoded.deepCopy());
	}

	private static void checkNewNodesRoundTrip() {
		MacroStep.LookAtMob look = new MacroStep.LookAtMob();
		look.setMobName("Treasure Hoarder");
		look.setEntityType("zombie");
		look.setRange(24.0);
		look.setMaxMillis(750);
		look.setStoreName("target");
		look.setOnMissing(MacroStep.LookAtMob.OnMissing.WAIT_THEN_STOP);

		MacroStep.Etherwarp warp = new MacroStep.Etherwarp();
		warp.setX(-120);
		warp.setY(71);
		warp.setZ(340);
		warp.setMaxMillis(6_000);

		MacroStep.RandomSplit split = new MacroStep.RandomSplit();
		split.setMode(MacroStep.RandomSplit.Mode.PICK_ONE);
		split.setStoreIndex("picked");
		split.branches().get(0).setWeight(3.0);
		split.branches().get(0).steps().add(new MacroStep.Chat("/warp hub"));
		split.branches().get(1).setWeightVariable("odds");
		split.branches().get(1).setCondition(new MacroCondition.World(true));
		split.branches().get(1).steps().add(new MacroStep.Log());

		MacroStep.ReadValue read = new MacroStep.ReadValue();
		read.setSource(MacroStep.ReadValue.Source.SIDEBAR_LINE_NUMBER);
		read.setSlotId(4);
		read.setName("purse");

		MacroStep.Log log = new MacroStep.Log();
		log.setText("count is ${n}");

		List<MacroStep> out = roundTrip(List.of(look, warp, split, read, log,
			new MacroStep.Break(), new MacroStep.Continue(), new MacroStep.Return()));
		assertEquals(8, out.size(), "every new node survives a save and load");

		MacroStep.LookAtMob look2 = (MacroStep.LookAtMob) out.get(0);
		assertEquals("Treasure Hoarder", look2.mobName(), "look at mob keeps its name filter");
		assertEquals("zombie", look2.entityType(), "look at mob keeps its type filter");
		assertEquals(24.0, look2.range(), "look at mob keeps its range");
		assertEquals(750, look2.maxMillis(), "look at mob keeps its time limit");
		assertEquals("target", look2.storeName(), "look at mob keeps the variable it stores into");
		assertEquals(MacroStep.LookAtMob.OnMissing.WAIT_THEN_STOP, look2.onMissing(), "look at mob keeps its missing-mob choice");

		MacroStep.Etherwarp warp2 = (MacroStep.Etherwarp) out.get(1);
		assertEquals(-120, warp2.x(), "etherwarp keeps x");
		assertEquals(71, warp2.y(), "etherwarp keeps y");
		assertEquals(340, warp2.z(), "etherwarp keeps z");
		assertEquals(6_000, warp2.maxMillis(), "etherwarp keeps its time limit");

		MacroStep.RandomSplit split2 = (MacroStep.RandomSplit) out.get(2);
		assertEquals(2, split2.branches().size(), "random split keeps its branches");
		assertEquals(3.0, split2.branches().get(0).weight(), "a branch keeps its weight");
		assertEquals("odds", split2.branches().get(1).weightVariable(), "a branch keeps its weight variable");
		assertTrue(split2.branches().get(1).condition() instanceof MacroCondition.World, "a branch keeps its condition");
		assertEquals(null, split2.branches().get(0).condition(), "a branch without a condition stays unconditional");
		assertEquals(1, split2.branches().get(0).steps().size(), "a branch keeps its blocks");
		assertEquals("picked", split2.storeIndex(), "random split keeps the variable for the picked number");

		MacroStep.ReadValue read2 = (MacroStep.ReadValue) out.get(3);
		assertEquals(MacroStep.ReadValue.Source.SIDEBAR_LINE_NUMBER, read2.source(), "read keeps its source");
		assertEquals(4, read2.slotId(), "read keeps its line or slot");
		assertEquals("purse", read2.name(), "read keeps its variable");
		assertEquals("count is ${n}", ((MacroStep.Log) out.get(4)).text(), "log keeps its text");
		assertTrue(out.get(5) instanceof MacroStep.Break && out.get(6) instanceof MacroStep.Continue
			&& out.get(7) instanceof MacroStep.Return, "break, continue and return survive a save and load");

		split.setMode(MacroStep.RandomSplit.Mode.SHUFFLE_ALL);
		assertEquals(MacroStep.RandomSplit.Mode.SHUFFLE_ALL,
			((MacroStep.RandomSplit) roundTrip(List.of(split)).get(0)).mode(), "shuffle mode survives a save and load");
	}

	private static void checkSharedFieldsRoundTrip() {
		MacroStep.Chat chat = new MacroStep.Chat("hi");
		chat.setDisabled(true);
		assertTrue(roundTrip(List.of(chat)).get(0).disabled(), "a disabled block stays disabled");
		assertTrue(!roundTrip(List.of(new MacroStep.Chat("hi"))).get(0).disabled(), "a block is enabled by default");

		MacroStep.Wait wait = new MacroStep.Wait(0, 0);
		wait.setMode(MacroStep.Wait.Mode.CONDITION);
		wait.setCondition(new MacroCondition.World(true));
		wait.setTimeoutMillis(4_000);
		wait.setContinueOnTimeout(true);
		MacroStep.Wait wait2 = (MacroStep.Wait) roundTrip(List.of(wait)).get(0);
		assertEquals(4_000, wait2.timeoutMillis(), "a wait keeps its timeout");
		assertTrue(wait2.continueOnTimeout(), "a wait keeps continue-on-timeout");

		MacroStep.UpdateVariable update = new MacroStep.UpdateVariable();
		update.setOperation(MacroStep.UpdateVariable.Operation.RANDOM);
		update.setAmount(2.0);
		update.setAmountMax(9.0);
		MacroStep.UpdateVariable update2 = (MacroStep.UpdateVariable) roundTrip(List.of(update)).get(0);
		assertEquals(MacroStep.UpdateVariable.Operation.RANDOM, update2.operation(), "random operation survives a save and load");
		assertEquals(9.0, update2.amountMax(), "random upper end survives a save and load");
		for (MacroStep.UpdateVariable.Operation operation : MacroStep.UpdateVariable.Operation.values()) {
			update.setOperation(operation);
			assertEquals(operation, ((MacroStep.UpdateVariable) roundTrip(List.of(update)).get(0)).operation(),
				"update variable operation " + operation + " survives a save and load");
		}

		MacroStep.IfElse gate = new MacroStep.IfElse(new MacroCondition.Slot(12, true, true));
		MacroCondition.Slot slot = (MacroCondition.Slot) ((MacroStep.IfElse) roundTrip(List.of(gate)).get(0)).condition();
		assertTrue(slot.requireItem(), "a slot condition keeps its item requirement");
		assertEquals(12, slot.slotId(), "a slot condition keeps its slot");

		MacroCondition.Variable contains = new MacroCondition.Variable("name", MacroCondition.Variable.Operator.CONTAINS,
			MacroValue.literal(MacroValue.Type.TEXT, "abc"));
		MacroCondition.Variable contains2 = (MacroCondition.Variable) ((MacroStep.IfElse) roundTrip(
			List.of(new MacroStep.IfElse(contains))).get(0)).condition();
		assertEquals(MacroCondition.Variable.Operator.CONTAINS, contains2.operator(), "contains operator survives a save and load");
	}

	private static void checkControlNodesRoundTrip() {
		MacroStep.RunControl control = new MacroStep.RunControl();
		control.setAction(MacroStep.RunControl.Action.TOGGLE_MODULE);
		control.setMacroId(7);
		control.setModuleName("Tiki Helper");
		MacroStep.HotbarItem hotbar = new MacroStep.HotbarItem();
		hotbar.setName("Aspect of the Void");
		hotbar.setRequired(false);
		MacroStep.LookAtBlock block = new MacroStep.LookAtBlock();
		block.setX(-5);
		block.setY(70);
		block.setZ(12);
		block.setMaxMillis(900);
		MacroStep.ReadValue clock = new MacroStep.ReadValue();
		clock.setSource(MacroStep.ReadValue.Source.RUN_SECONDS);

		List<MacroStep> copy = roundTrip(List.of(control, hotbar, block, clock));
		MacroStep.RunControl copiedControl = (MacroStep.RunControl) copy.get(0);
		assertEquals(MacroStep.RunControl.Action.TOGGLE_MODULE, copiedControl.action(), "run control keeps its action");
		assertEquals(7, copiedControl.macroId(), "run control keeps its macro");
		assertEquals("Tiki Helper", copiedControl.moduleName(), "run control keeps its module name");
		MacroStep.HotbarItem copiedHotbar = (MacroStep.HotbarItem) copy.get(1);
		assertEquals("Aspect of the Void", copiedHotbar.name(), "hotbar item keeps its name");
		assertTrue(!copiedHotbar.required(), "hotbar item keeps required off");
		MacroStep.LookAtBlock copiedBlock = (MacroStep.LookAtBlock) copy.get(2);
		assertEquals(-5, copiedBlock.x(), "look at block keeps x");
		assertEquals(70, copiedBlock.y(), "look at block keeps y");
		assertEquals(12, copiedBlock.z(), "look at block keeps z");
		assertEquals(900, copiedBlock.maxMillis(), "look at block keeps the hold time");
		assertEquals(MacroStep.ReadValue.Source.RUN_SECONDS, ((MacroStep.ReadValue) copy.get(3)).source(),
			"the run clock source round-trips");
		MacroStep.ReadValue capture = new MacroStep.ReadValue();
		capture.setSource(MacroStep.ReadValue.Source.CHAT_CAPTURE);
		capture.setPattern("Coins: ([\\d,]+)");
		capture.setSlotId(1);
		MacroStep.InventoryClick doubleClick = new MacroStep.InventoryClick();
		doubleClick.setDoubleClick(true);
		List<MacroStep> more = roundTrip(List.of(capture, doubleClick, new MacroStep.InventoryClick()));
		assertEquals("Coins: ([\\d,]+)", ((MacroStep.ReadValue) more.get(0)).pattern(), "the chat capture pattern round-trips");
		assertEquals(1, ((MacroStep.ReadValue) more.get(0)).slotId(), "the chat capture group round-trips");
		assertTrue(((MacroStep.InventoryClick) more.get(1)).doubleClick(), "double click round-trips");
		assertTrue(!((MacroStep.InventoryClick) more.get(2)).doubleClick(), "old click data loads without double click");
		block.setMaxMillis(5);
		assertEquals(50, block.maxMillis(), "look at block clamps its hold time");
		control.setMacroId(-9);
		assertEquals(-1, control.macroId(), "run control clamps a negative macro id");
	}

	private static void checkRandomSplitIsAContainer() {
		MacroStep.RandomSplit split = new MacroStep.RandomSplit();
		MacroStep.IfElse inner = new MacroStep.IfElse(new MacroCondition.World(true));
		split.branches().get(0).steps().add(inner);
		assertTrue(MacroTreeRules.containsDescendantList(split, inner.thenSteps()),
			"a random split branch counts as a place that holds blocks");
		assertEquals(1, MacroTreeRules.subtreeDepth(split), "random split nesting counts toward the depth limit");
	}

	private static void checkRoundThreeNodes() {
		MacroStep.RandomSplit parallel = new MacroStep.RandomSplit();
		parallel.setMode(MacroStep.RandomSplit.Mode.PARALLEL);
		parallel.setWaitForAll(false);
		parallel.branches().get(0).steps().add(new MacroStep.Chat("/a"));
		MacroStep.RandomSplit attempt = new MacroStep.RandomSplit();
		attempt.setMode(MacroStep.RandomSplit.Mode.TRY_ON_ERROR);
		MacroStep.InventoryClick drop = new MacroStep.InventoryClick();
		drop.setAction(MacroStep.InventoryClick.Action.SWAP_HOTBAR);
		drop.setHotbarSlot(4);
		MacroStep.TypeText type = new MacroStep.TypeText();
		type.setText("hello ${name}");
		type.setClearFirst(false);
		type.setPressEnter(true);

		List<MacroStep> copy = roundTrip(List.of(parallel, attempt, drop, type, new MacroStep.RandomSplit()));
		MacroStep.RandomSplit copiedParallel = (MacroStep.RandomSplit) copy.get(0);
		assertEquals(MacroStep.RandomSplit.Mode.PARALLEL, copiedParallel.mode(), "parallel mode round-trips");
		assertTrue(!copiedParallel.waitForAll(), "waitForAll off round-trips");
		assertEquals(MacroStep.RandomSplit.Mode.TRY_ON_ERROR, ((MacroStep.RandomSplit) copy.get(1)).mode(), "try mode round-trips");
		MacroStep.InventoryClick copiedDrop = (MacroStep.InventoryClick) copy.get(2);
		assertEquals(MacroStep.InventoryClick.Action.SWAP_HOTBAR, copiedDrop.action(), "inventory action round-trips");
		assertEquals(4, copiedDrop.hotbarSlot(), "hotbar slot round-trips");
		MacroStep.TypeText copiedType = (MacroStep.TypeText) copy.get(3);
		assertEquals("hello ${name}", copiedType.text(), "type text keeps its text");
		assertTrue(!copiedType.clearFirst(), "type text keeps clear-first off");
		assertTrue(copiedType.pressEnter(), "type text keeps press enter");
		assertTrue(((MacroStep.RandomSplit) copy.get(4)).waitForAll(), "an old split loads with wait-for-all on");
		drop.setHotbarSlot(40);
		assertEquals(9, drop.hotbarSlot(), "hotbar slot clamps to 9");
		assertTrue(MacroTreeRules.containsDescendantList(parallel, parallel.branches().get(0).steps()),
			"parallel branches count as places that hold blocks");
	}

	private static void checkVariableScan() {
		assertEquals(List.of("a", "b"), MacroVariableScan.templateNames("x ${a} y ${b} ${a} ${global:c}"),
			"template names are unique and skip globals");
		MacroStep.UpdateVariable set = new MacroStep.UpdateVariable();
		set.setName("count");
		MacroStep.ReadValue read = new MacroStep.ReadValue();
		read.setName("coins");
		MacroStep.Chat chat = new MacroStep.Chat("${count} ${coins} ${missing} ${input}");
		MacroStep.IfElse branch = new MacroStep.IfElse(new MacroCondition.World(true));
		branch.thenSteps().add(set);
		java.util.Set<String> written = MacroVariableScan.writtenLocals(List.of(branch, read, chat), List.of("input"));
		assertTrue(written.contains("count"), "a nested write counts");
		assertTrue(written.contains("coins"), "a read-into-variable counts as a write");
		assertTrue(written.contains("input"), "a block input counts as a write");
		assertEquals(List.of("missing"), MacroVariableScan.unsetLocals(chat, written), "only the never-set name is reported");
		MacroStep.Chat plain = new MacroStep.Chat("hello");
		assertTrue(MacroVariableScan.unsetLocals(plain, written).isEmpty(), "plain text has nothing unset");
	}

	private static void checkOldDataStillLoads() {
		JsonObject old = new JsonObject();
		old.addProperty("type", "update_variable");
		old.addProperty("operation", "ADD");
		old.addProperty("amount", 3.0);
		JsonArray array = new JsonArray();
		array.add(old);
		MacroStep.UpdateVariable loaded = (MacroStep.UpdateVariable) MacroStepConfigCodec.decode(array).get(0);
		assertEquals(MacroStep.UpdateVariable.Operation.ADD, loaded.operation(), "a saved add step loads unchanged");
		assertEquals(3.0, loaded.amount(), "a saved amount loads unchanged");
		assertTrue(!loaded.disabled(), "a saved block without the disabled field loads enabled");

		JsonObject slotCondition = new JsonObject();
		slotCondition.addProperty("type", "slot");
		slotCondition.addProperty("slotId", 5);
		JsonObject ifStep = new JsonObject();
		ifStep.addProperty("type", "if");
		ifStep.add("condition", slotCondition);
		JsonArray ifArray = new JsonArray();
		ifArray.add(ifStep);
		MacroCondition.Slot oldSlot = (MacroCondition.Slot) ((MacroStep.IfElse) MacroStepConfigCodec.decode(ifArray).get(0)).condition();
		assertTrue(!oldSlot.requireItem(), "a saved slot condition keeps its old meaning (no item required)");
	}

	private static void assertTrue(boolean value, String label) {
		if (!value) throw new AssertionError(label);
	}

	private static void assertEquals(Object expected, Object actual, String label) {
		if (expected == null ? actual != null : !expected.equals(actual)) {
			throw new AssertionError(label + " (expected " + expected + " but was " + actual + ")");
		}
	}
}
