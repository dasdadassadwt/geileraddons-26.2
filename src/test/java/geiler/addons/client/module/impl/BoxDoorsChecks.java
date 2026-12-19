package geiler.addons.client.module.impl;

import geiler.addons.client.dungeon.DungeonDoorTracker;
import geiler.addons.client.dungeon.BloodDoorTraceRules;
import geiler.addons.client.dungeon.DungeonClass;
import geiler.addons.client.utility.JavaStringSemantics;
import geiler.addons.client.module.SettingGroup;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Blocks;

import java.util.List;
import java.util.Set;

/** Focused offline checks for Box Doors highlight selection and legacy setting compatibility. */
public final class BoxDoorsChecks {
	private BoxDoorsChecks() { }

	public static void run() {
		keyDoorRouteRules();
		recordedRunReplay();
		fairyEntryDoor();
		openedDoorState();
		doorScansUseLoadedChunks();
		moduleLocalRecordAbi();
		moduleLocalRecordValueSemantics();
		closedDoorSourceStates();
		closedDoorGate();
		bloodRushTabClassRows();
		visibleGroupsAndLegacySettings();
	}

	/** Door layouts are the ones world scans recorded in real runs. */
	private static void keyDoorRouteRules() {
		int[] rooms = BoxDoorsRouteRules.roomIds(java.util.Map.of(9, "Atlas", 15, "Atlas", 2, "Fairy"));
		check(rooms[9] == 9 && rooms[15] == 9 && rooms[2] == 2 && rooms[8] == 8,
			"tiles sharing a room name are one room and unnamed tiles stand alone");
		int[] single = BoxDoorsRouteRules.roomIds(java.util.Map.of());

		var d7 = observedWither(7, 13, 1);
		var d13 = observedWither(13, 19, 2);
		var d19 = observedWither(19, 20, 3);
		var d20 = observedWither(20, 21, 4);
		var d21 = observedWither(21, 27, 5);
		var blood = observedBlood(27, 28);
		var chain = BoxDoorsRouteRules.order(List.of(d20, blood, d7, d21, d13, d19), single, -1, 28, -1);
		check(chain.getDoors().equals(List.of(d7, d13, d19, d20, d21, blood)) && chain.getFairyAt() == -1,
			"key doors are ordered from the Entrance side to the Blood door");

		var far = observedWither(8, 9, 11);
		var a = observedWither(0, 1, 12);
		var b = observedWither(0, 6, 13);
		var c = observedWither(6, 12, 14);
		var end = observedBlood(12, 18);
		var split = BoxDoorsRouteRules.order(List.of(c, far, end, a, b), single, 2, 18, -1);
		check(split.getDoors().equals(List.of(far, a, b, c, end)) && split.getFairyAt() == 1,
			"the chain is joined across the Fairy room when neither of its doors is a key door");

		var none = java.util.Set.<DungeonDoorTracker.Door>of();
		check(BoxDoorsRouteRules.fairyCenter(List.of(9)).x == -88.5 && BoxDoorsRouteRules.fairyCenter(List.of(9, 10)).x == -72.5
			&& BoxDoorsRouteRules.fairyCenter(List.of()) == null, "the Fairy waypoint is the middle of the room's tiles");
		check(routeTarget(split, single, 9, false, none).getDoor() == far,
			"the closed key door on the current room is the target");
		check(routeTarget(split, single, 8, false, java.util.Set.of(far)).getDoor() == null,
			"with no key door on the room and the Fairy room next, the target is the Fairy room");
		check(routeTarget(split, single, 14, false, none).getDoor() == far,
			"off the path with an earlier door closed, the Fairy room is not yet the next step");
		check(routeTarget(split, single, 14, true, java.util.Set.of(far)).getDoor() == a
			&& routeTarget(split, single, 2, false, java.util.Set.of(far)).getDoor() == a,
			"in or after the Fairy room the next unopened door is the target");
		check(routeTarget(split, single, 6, false, none).getDoor() == c,
			"between two closed doors the one towards Blood wins");
		check(routeTarget(split, single, 9, false, java.util.Set.of(end)) == null,
			"an opened Blood door ends the route");
		var noBlood = BoxDoorsRouteRules.order(List.of(far), single, 2, -1, -1);
		check(routeTarget(noBlood, single, 8, false, none).getDoor() == far
			&& routeTarget(noBlood, single, 14, false, none).getDoor() == null
			&& routeTarget(noBlood, single, 14, true, none) == null,
			"without a Blood door the target is the room's own door, else an unvisited Fairy room");
	}

	/** The run of 2026-12-19 22:12: Entrance 4, green door 4-10, Fairy 1, Blood 18; the Fairy entry opens at the start. */
	private static void recordedRunReplay() {
		int[] rooms = BoxDoorsRouteRules.roomIds(java.util.Map.of(0, "Left", 6, "Left", 8, "Long", 9, "Long",
			10, "Long", 11, "Long", 1, "Fairy", 4, "Entrance", 18, "Blood"));
		var first = observedWither(3, 9, 1);
		var second = observedWither(2, 3, 2);
		var fairyEntry = observedWither(1, 2, 3);
		var fairyExit = observedWither(0, 1, 4);
		var last = observedWither(6, 12, 5);
		var blood = observedBlood(12, 18);

		var early = BoxDoorsRouteRules.order(List.of(fairyEntry, fairyExit, second, first), rooms, 1, -1, 10);
		var rescanned = BoxDoorsRouteRules.order(List.of(second, first, fairyEntry, fairyExit), rooms, 1, -1, 10);
		check(early.getOrdered() && early.getFairyAt() == 3 && early.equals(rescanned)
			&& early.getDoors().equals(List.of(first, second, fairyEntry, fairyExit)),
			"before the Blood door is known the route starts at the green door and ignores the scan order");
		check(runTarget(early, rooms, 4, false, Set.of(fairyEntry)).getDoor() == first,
			"from the Entrance the tracer points at the first Wither door");
		var partial = BoxDoorsRouteRules.order(List.of(second, first), rooms, 1, -1, 10);
		check(runTarget(partial, rooms, 2, false, Set.of(first, second)).getDoor() == null
			&& runTarget(partial, rooms, 2, true, Set.of(first, second)) == null,
			"with every known door open and no Blood door yet, the Fairy room is next until it was visited");
		var unanchored = BoxDoorsRouteRules.order(List.of(second, first), rooms, 1, -1, -1);
		check(!unanchored.getOrdered() && unanchored.equals(BoxDoorsRouteRules.order(List.of(first, second), rooms, 1, -1, -1)),
			"without a green door the doors keep one stable order between rescans");

		var route = BoxDoorsRouteRules.order(List.of(blood, last, fairyExit, second, first, fairyEntry), rooms, 1, 18, 10);
		check(route.getDoors().equals(List.of(first, second, fairyEntry, fairyExit, last, blood)) && route.getFairyAt() == 3,
			"the whole route is ordered once the Blood door is known");
		check(runTarget(route, rooms, 10, false, Set.of(fairyEntry)).getDoor() == first, "long room: first door");
		check(runTarget(route, rooms, 3, false, Set.of(fairyEntry, first)).getDoor() == second, "next room: second door");
		check(runTarget(route, rooms, 2, false, Set.of(fairyEntry, first, second)).getDoor() == null, "then the Fairy room");
		check(runTarget(route, rooms, 1, true, Set.of(fairyEntry, first, second)).getDoor() == fairyExit, "then its exit door");
		check(runTarget(route, rooms, 0, true, Set.of(fairyEntry, first, second, fairyExit)).getDoor() == last,
			"a two-tile room uses the door on its other tile");
		check(runTarget(route, rooms, 12, true, Set.of(fairyEntry, first, second, fairyExit, last)).getDoor() == blood,
			"then the Blood door");
	}

	private static BoxDoorsRouteRules.Target runTarget(BoxDoorsRouteRules.Route route, int[] rooms, int cell,
		boolean fairyVisited, Set<DungeonDoorTracker.Door> opened) {
		return BoxDoorsRouteRules.target(route, rooms, cell, 1, fairyVisited, BoxDoorsRouteRules.pending(route, opened, null));
	}

	/** The run of 2026-12-19 22:30: green door 2-8, Fairy 12, Blood 31; 6-12 opens by itself when the run starts. */
	private static void fairyEntryDoor() {
		int[] rooms = BoxDoorsRouteRules.roomIds(java.util.Map.of(0, "Square", 1, "Square", 6, "Square", 7, "Square",
			12, "Fairy", 18, "Tall", 24, "Tall", 30, "Tall", 31, "Blood"));
		var first = observedWither(7, 8, 1);
		var entry = observedWither(6, 12, 2);
		var exit = observedWither(12, 18, 3);
		var blood = observedBlood(30, 31);
		var route = BoxDoorsRouteRules.order(List.of(exit, blood, entry, first), rooms, 12, 31, 8);
		var side = DungeonDoorTracker.Door.of(DungeonDoorTracker.Type.NORMAL, 12, 13, 0, 70, 0, 3, 4, 3);

		check(entryOf(route, List.of(side), rooms, false, Set.of(entry)) == entry,
			"the Wither door that opened by itself is the Fairy entry");
		check(BoxDoorsRouteRules.pending(route, Set.of(entry), entry).equals(List.of(first, entry, exit, blood)),
			"the opened Fairy entry is still shown in its place on the route");
		check(fairyTarget(route, rooms, 8, false, Set.of(entry), entry).getDoor() == first
			&& fairyTarget(route, rooms, 7, false, Set.of(entry, first), entry).getDoor() == entry,
			"after the first door the tracer points at the Fairy entry instead of the room's middle");
		check(entryOf(route, List.of(side), rooms, true, Set.of(entry, first)) == null
			&& BoxDoorsRouteRules.pending(route, Set.of(entry, first), null).equals(List.of(exit, blood))
			&& fairyTarget(route, rooms, 12, true, Set.of(entry, first), null).getDoor() == exit,
			"on entering the Fairy room the entry is dropped and its exit Wither door is next at once");
		check(entryOf(route, List.of(side), rooms, false, Set.of(entry, first, exit)) == null,
			"once a teammate opened the exit the entry is no longer shown");

		var late = BoxDoorsRouteRules.order(List.of(exit, blood, first), rooms, 12, 31, 8);
		var doorway = DungeonDoorTracker.Door.of(DungeonDoorTracker.Type.NORMAL, 6, 12, 0, 70, 0, 3, 4, 3);
		check(entryOf(late, List.of(side, doorway), rooms, false, Set.of(first)) == doorway
			&& BoxDoorsRouteRules.pending(late, Set.of(first), doorway).equals(List.of(doorway, exit, blood))
			&& fairyTarget(late, rooms, 8, false, Set.of(first), doorway).getDoor() == doorway,
			"an entry never seen closed falls back to the doorway from the room before the Fairy room");
		check(entryOf(late, List.of(side), rooms, false, Set.of(first)) == null
			&& fairyTarget(late, rooms, 8, false, Set.of(first), null).getDoor() == null,
			"with no known doorway the target stays the middle of the Fairy room");
		var direct = BoxDoorsRouteRules.order(List.of(exit, blood), rooms, 12, 31, 13);
		check(entryOf(direct, List.of(doorway, side), rooms, false, Set.of()) == side,
			"when the Fairy room is the first room the doorway from the green door's room is the entry");
	}

	private static DungeonDoorTracker.Door entryOf(BoxDoorsRouteRules.Route route, List<DungeonDoorTracker.Door> doorways,
		int[] rooms, boolean fairyVisited, Set<DungeonDoorTracker.Door> opened) {
		int startRoom = route.getFairyAt() == 0 ? 13 : 8;
		return BoxDoorsRouteRules.fairyEntry(route, doorways, rooms, 12, startRoom, fairyVisited, opened);
	}

	private static BoxDoorsRouteRules.Target fairyTarget(BoxDoorsRouteRules.Route route, int[] rooms, int cell,
		boolean fairyVisited, Set<DungeonDoorTracker.Door> opened, DungeonDoorTracker.Door entry) {
		return BoxDoorsRouteRules.target(route, rooms, cell, 12, fairyVisited, BoxDoorsRouteRules.pending(route, opened, entry));
	}

	private static void openedDoorState() {
		var door = observedWither(0, 1, 4).identity();
		var opened = new java.util.HashSet<DungeonDoorTracker.DoorIdentity>();
		BoxDoorsRouteRules.updateOpened(opened, door, BloodDoorTraceRules.DoorPresence.UNKNOWN);
		check(opened.isEmpty(), "a known door in an unloaded chunk still counts as closed");
		BoxDoorsRouteRules.updateOpened(opened, door, BloodDoorTraceRules.DoorPresence.OPEN);
		BoxDoorsRouteRules.updateOpened(opened, door, BloodDoorTraceRules.DoorPresence.UNKNOWN);
		check(opened.contains(door), "a door seen open stays open after its chunk unloads");
		BoxDoorsRouteRules.updateOpened(opened, door, BloodDoorTraceRules.DoorPresence.CLOSED);
		check(opened.isEmpty(), "a door that reads closed again is no longer opened");
	}

	/** ClientLevel.hasChunk always answers true, so an unloaded door would read as void air: an open door. */
	private static void doorScansUseLoadedChunks() {
		for (String file : List.of("dungeon/DungeonDoorTracker.kt", "dungeon/DungeonDoorBlockOverlayControllerCore.kt",
			"module/impl/DungeonDoorBlockReplacementModule.kt", "module/impl/BoxDoorsModule.kt")) {
			try {
				check(!java.nio.file.Files.readString(java.nio.file.Path.of("src/client/kotlin/geiler/addons/client/" + file))
					.contains("level.hasChunkAt("), file + " asks ClientChunks whether a chunk is loaded");
			} catch (java.io.IOException error) {
				throw new AssertionError(error);
			}
		}
	}

	private static BoxDoorsRouteRules.Target routeTarget(BoxDoorsRouteRules.Route route, int[] rooms, int cell,
		boolean fairyVisited, java.util.Set<DungeonDoorTracker.Door> opened) {
		return BoxDoorsRouteRules.target(route, rooms, cell, 2, fairyVisited, BoxDoorsRouteRules.pending(route, opened, null));
	}

	private static DungeonDoorTracker.Door observedBlood(int firstCell, int secondCell) {
		return DungeonDoorTracker.Door.of(DungeonDoorTracker.Type.BLOOD, firstCell, secondCell,
			300, 70, -300, 3, 4, 3);
	}

	private static void moduleLocalRecordValueSemantics() {
		BoxDoorsModule.BloodRushTabClassResolution classResolution =
			new BoxDoorsModule.BloodRushTabClassResolution(DungeonClass.TANK, "resolved");
		BoxDoorsModule.BloodRushTabClassResolution sameClassResolution =
			new BoxDoorsModule.BloodRushTabClassResolution(DungeonClass.TANK, "resolved");
		check(classResolution.equals(sameClassResolution)
			&& classResolution.hashCode() == sameClassResolution.hashCode()
			&& classResolution.playerClass() == DungeonClass.TANK
			&& "resolved".equals(classResolution.resolution()),
			"Blood Rush class resolution keeps the old record's component accessors and value equality");
		check(classResolution.toString().equals(
			"BloodRushTabClassResolution[playerClass=TANK, resolution=resolved]"),
			"Blood Rush class resolution keeps the old record component names and string form");
		check(!classResolution.equals(new BoxDoorsModule.BloodRushTabClassResolution(DungeonClass.MAGE, "resolved"))
			&& !classResolution.equals(new BoxDoorsModule.BloodRushTabClassResolution(DungeonClass.TANK, "other")),
			"each Blood Rush class resolution component participates in equality");
		BoxDoorsModule.BloodRushTabClassResolution nullableResolution =
			new BoxDoorsModule.BloodRushTabClassResolution(null, null);
		check(nullableResolution.playerClass() == null && nullableResolution.resolution() == null
			&& nullableResolution.toString().equals(
				"BloodRushTabClassResolution[playerClass=null, resolution=null]"),
			"Blood Rush class resolution preserves nullable record components");

	}

	private static void moduleLocalRecordAbi() {
		checkRecordShape(BoxDoorsModule.BloodRushTabClassResolution.class,
			"playerClass,resolution", DungeonClass.class, String.class);
	}

	private static void checkRecordShape(Class<?> recordType, String expectedComponents,
		Class<?>... expectedComponentTypes) {
		check(recordType.isRecord(), recordType.getSimpleName() + " retains Java record metadata");
		java.lang.reflect.RecordComponent[] components = recordType.getRecordComponents();
		String actualComponents = java.util.Arrays.stream(components)
			.map(java.lang.reflect.RecordComponent::getName)
			.collect(java.util.stream.Collectors.joining(","));
		check(actualComponents.equals(expectedComponents), recordType.getSimpleName() + " keeps its record component ABI");
		Class<?>[] componentTypes = java.util.Arrays.stream(components)
			.map(java.lang.reflect.RecordComponent::getType)
			.toArray(Class<?>[]::new);
		check(expectedComponentTypes.length == 0
			|| java.util.Arrays.equals(componentTypes, expectedComponentTypes),
			recordType.getSimpleName() + " keeps its record component descriptors");
		try {
			java.lang.reflect.Constructor<?> canonical = recordType.getDeclaredConstructor(componentTypes);
			check(java.util.Arrays.equals(canonical.getParameterTypes(), componentTypes),
				recordType.getSimpleName() + " keeps its canonical constructor descriptor");
		} catch (NoSuchMethodException missingCanonicalConstructor) {
			check(false, recordType.getSimpleName() + " keeps its canonical constructor descriptor");
		}
		for (int index = 0; index < components.length; index++) {
			java.lang.reflect.RecordComponent component = components[index];
			java.lang.reflect.Method accessor = component.getAccessor();
			check(accessor.getName().equals(component.getName()) && accessor.getParameterCount() == 0
				&& accessor.getReturnType().equals(componentTypes[index]),
				recordType.getSimpleName() + " keeps accessor descriptor for " + component.getName());
		}
	}

	private static void bloodRushTabClassRows() {
		checkBloodRushTabClass("[12] [MVP+] ExamplePlayer (Tank 36)", DungeonClass.TANK,
			"a numbered tab row resolves Tank");
		checkBloodRushTabClass("[MVP+] ExamplePlayer (Healer 42)", DungeonClass.HEALER,
			"a tab row without a numbered prefix resolves Healer");
		checkBloodRushTabClass("ExamplePlayer (Mage)", DungeonClass.MAGE,
			"a plain tab row resolves Mage without a level");
		checkBloodRushTabClass("[VIP] ExamplePlayer (Berserk 38)", DungeonClass.BERSERK,
			"a ranked tab row resolves Berserk");
		checkBloodRushTabClass("[MVP++] ExamplePlayer (Archer 41)", DungeonClass.ARCHER,
			"a ranked tab row resolves Archer");
		checkBloodRushTabClass("\u2003[MVP+] ExamplePlayer (Mage 42)\u2003", DungeonClass.MAGE,
			"tab class parsing preserves Java String.strip handling for Unicode whitespace");

		var nonBreakingSpaceWrapped = BoxDoorsModule.parseBloodRushClassFromTabLine(
			"\u00a0[MVP+] ExamplePlayer (Tank 36)\u00a0");
		check(nonBreakingSpaceWrapped.playerClass() == null
			&& nonBreakingSpaceWrapped.resolution().equals("tab-row-unrecognized"),
			"tab parsing keeps Java String.strip behavior for nonbreaking spaces");
		var nonBreakingSpaceClass = BoxDoorsModule.parseBloodRushClassFromTabLine(
			"ExamplePlayer (\u00a0Tank 36)");
		check(nonBreakingSpaceClass.playerClass() == null
			&& nonBreakingSpaceClass.resolution().equals("tab-class-unrecognized"),
			"class parsing does not trim nonbreaking spaces that Java String.strip preserves");

		String paddedBloodDoorOpen = JavaStringSemantics.trim(
			geiler.addons.client.tree.ChatText.plain("\u0001The BLOOD DOOR has been opened!\u0001"));
		check(paddedBloodDoorOpen.equalsIgnoreCase("The BLOOD DOOR has been opened!"),
			"Blood door-open chat normalization retains Java String.trim handling for low controls");

		var dead = BoxDoorsModule.parseBloodRushClassFromTabLine("[MVP+] ExamplePlayer (DEAD)");
		check(dead.playerClass() == null && dead.resolution().equals("resolved-dead-row"),
			"dead tab rows remain unresolved for the fail-closed class filter");
		var unknownClass = BoxDoorsModule.parseBloodRushClassFromTabLine("ExamplePlayer (Paladin 20)");
		check(unknownClass.playerClass() == null && unknownClass.resolution().equals("tab-class-unrecognized"),
			"unknown tab classes remain unresolved");
		var missingClass = BoxDoorsModule.parseBloodRushClassFromTabLine("[MVP+] ExamplePlayer");
		check(missingClass.playerClass() == null && missingClass.resolution().equals("tab-row-unrecognized"),
			"tab rows without a class suffix remain unresolved");
	}

	private static void checkBloodRushTabClass(String row, DungeonClass expected, String message) {
		var parsed = BoxDoorsModule.parseBloodRushClassFromTabLine(row);
		check(parsed.playerClass() == expected && parsed.resolution().equals("resolved"), message);
	}

	private static DungeonDoorTracker.Door observedWither(int firstCell, int secondCell, int marker) {
		return DungeonDoorTracker.Door.of(DungeonDoorTracker.Type.WITHER, firstCell, secondCell,
			100 + marker, 70, -100 - marker, 3, 4, 3);
	}

	private static void closedDoorSourceStates() {
		var coal = Blocks.COAL_BLOCK.defaultBlockState();
		var redTerracotta = Blocks.DYED_TERRACOTTA.pick(DyeColor.RED).defaultBlockState();
		var glass = Blocks.GLASS.defaultBlockState();
		var barrier = Blocks.BARRIER.defaultBlockState();
		var air = Blocks.AIR.defaultBlockState();
		check(BoxDoorsHighlightRules.isDoorSourceState(DungeonDoorTracker.Type.WITHER, coal),
			"authoritative Coal Block keeps a Wither entrance closed while locally projected");
		check(BoxDoorsHighlightRules.isDoorSourceState(DungeonDoorTracker.Type.BLOOD, redTerracotta),
			"authoritative Red Terracotta keeps the Blood entrance closed while locally projected");
		check(!BoxDoorsHighlightRules.isDoorSourceState(DungeonDoorTracker.Type.WITHER, glass)
			&& !BoxDoorsHighlightRules.isDoorSourceState(DungeonDoorTracker.Type.BLOOD, glass),
			"the projected glass state is not mistaken for an open authoritative door");
		check(!BoxDoorsHighlightRules.isDoorSourceState(DungeonDoorTracker.Type.WITHER, barrier)
			&& !BoxDoorsHighlightRules.isDoorSourceState(DungeonDoorTracker.Type.BLOOD, barrier),
			"authoritative Barrier is treated as open rather than as a source block");
		check(!BoxDoorsHighlightRules.isDoorSourceState(DungeonDoorTracker.Type.WITHER, air)
			&& !BoxDoorsHighlightRules.isDoorSourceState(DungeonDoorTracker.Type.BLOOD, air),
			"authoritative air is treated as open");
		check(!BoxDoorsHighlightRules.isDoorSourceState(DungeonDoorTracker.Type.WITHER, redTerracotta)
			&& !BoxDoorsHighlightRules.isDoorSourceState(DungeonDoorTracker.Type.BLOOD, coal),
			"Blood and Wither source materials are not interchangeable");
	}

	private static void closedDoorGate() {
		var unloadedDoor = DungeonDoorTracker.Door.of(DungeonDoorTracker.Type.WITHER, 0, 1,
			0, 69, 0, 3, 4, 3, List.of(new BlockPos(1, 70, 1)));
		var unloadedPresence = BloodDoorTraceRules.doorPresence(unloadedDoor, DungeonDoorTracker.Type.WITHER,
			position -> false, position -> true);
		check(unloadedPresence == BloodDoorTraceRules.DoorPresence.UNKNOWN,
			"a retained door with unloaded source samples reports UNKNOWN rather than CLOSED");
	}

	private static void visibleGroupsAndLegacySettings() {
		var module = BoxDoorsModule.INSTANCE;
		SettingGroup highlights = module.groups().stream()
			.filter(group -> "Door Highlights".equals(group.name())).findFirst().orElse(null);
		check(highlights != null, "Box Doors retains its highlight settings section");
		if (highlights != null) {
			check(highlights.children().stream().map(SettingGroup::name).toList()
				.equals(List.of("Wither doors", "Blood doors")),
				"only Wither and Blood highlight groups are visible");
		}
		for (String key : List.of("Show Normal Doors", "Normal Door Fill", "Normal Door Outline",
			"Normal Doors Through Walls", "Show Glass Doors", "Glass Door Fill", "Glass Door Outline",
			"Glass Doors Through Walls", "Show Start Door", "Start Door Fill", "Start Door Outline",
			"Start Door Through Walls", "Filter by Blood Rush Class", "Tank", "Healer", "Mage",
			"Berserk", "Archer")) {
			check(module.booleanSettings().stream().anyMatch(setting -> setting.name().equals(key)),
				"legacy boolean config key remains loadable and saveable: " + key);
		}
		var classFilter = module.booleanSettings().stream()
			.filter(setting -> setting.name().equals("Filter by Blood Rush Class")).findFirst().orElse(null);
		check(classFilter != null && !classFilter.value(),
			"the Blood Rush class filter defaults off to preserve existing visibility");
		for (String key : List.of("Tank", "Healer", "Mage", "Berserk", "Archer")) {
			var classToggle = module.booleanSettings().stream()
				.filter(setting -> setting.name().equals(key)).findFirst().orElse(null);
			check(classToggle != null && classToggle.value(),
				"the " + key + " class toggle defaults on");
		}
		check(BoxDoorsModule.bloodRushClassAllowsVisuals(false, null, false),
			"filter-off preserves visuals when the local tab class is missing");
		check(!BoxDoorsModule.bloodRushClassAllowsVisuals(true, null, true),
			"filter-on fails closed when the local tab class is unresolved");
		for (DungeonClass dungeonClass : DungeonClass.values()) {
			check(BoxDoorsModule.bloodRushClassAllowsVisuals(true, dungeonClass, true)
				&& !BoxDoorsModule.bloodRushClassAllowsVisuals(true, dungeonClass, false),
				"the class filter shows selected " + dungeonClass + " and hides unchecked classes");
		}
		for (String key : List.of("Normal Door Fill Color", "Normal Door Outline Color",
			"Glass Door Fill Color", "Glass Door Outline Color", "Start Door Fill Color",
			"Start Door Outline Color")) {
			check(module.colorSettings().stream().anyMatch(setting -> setting.name().equals(key)),
				"legacy color config key remains loadable and saveable: " + key);
		}
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
