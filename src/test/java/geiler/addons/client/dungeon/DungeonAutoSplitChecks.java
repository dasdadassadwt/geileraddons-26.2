package geiler.addons.client.dungeon;

import geiler.addons.client.dungeon.DungeonRoomOverlayGeometry.Cell;
import geiler.addons.client.dungeon.DungeonRoomOverlayGeometry.Direction;
import geiler.addons.client.dungeon.DungeonRoomOverlayGeometry.ObservedExit;
import geiler.addons.client.dungeon.DungeonRoomOverlayGeometry.Room;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Offline checks for the Dungeon Map auto split: fixed blood-rush jobs, sides, balance and determinism. */
public final class DungeonAutoSplitChecks {
	private DungeonAutoSplitChecks() { }

	public static void main(String[] args) { run(); }

	private static final DungeonMapGeometry.RoomType N = DungeonMapGeometry.RoomType.ROOM;

	/**
	 * A 6-wide corridor along z = 0 plus a row below:
	 * x: 0=Entrance 1 2 3 4 5=Blood on z=0; rooms below each of x=1..4 on z=1.
	 */
	private static List<Room> map() {
		List<Room> rooms = new ArrayList<>();
		rooms.add(room("E", DungeonMapGeometry.RoomType.ENTRANCE, 0, 0, 0, Direction.EAST));
		for (int x = 1; x <= 4; x++) rooms.add(room("r" + x, N, x, 0, 3, Direction.WEST, Direction.EAST, Direction.SOUTH));
		rooms.add(room("B", DungeonMapGeometry.RoomType.BLOOD, 5, 0, 0, Direction.WEST));
		for (int x = 1; x <= 4; x++) rooms.add(room("d" + x, N, x, 1, 2, Direction.NORTH));
		return rooms;
	}

	private static Room room(String id, DungeonMapGeometry.RoomType type, int x, int z, int secrets, Direction... exits) {
		return room(id, type, x, z, secrets, true, exits);
	}

	/** exitsKnown=false is what the live map gives: door pixels are known, the full exit list never is. */
	private static Room room(String id, DungeonMapGeometry.RoomType type, int x, int z, int secrets, boolean exitsKnown,
			Direction... exits) {
		Cell cell = Cell.of(x, z, type, id);
		List<ObservedExit> list = new ArrayList<>();
		for (Direction d : exits) list.add(ObservedExit.of(cell, d));
		return Room.of(id, id, type, List.of(cell), list, exitsKnown, true, DungeonRoomOverlayGeometry.RoomVisibility.OBSERVED, secrets, "");
	}

	public static void run() {
		Map<String, Set<DungeonClass>> split = DungeonAutoSplit.split(map());
		require(split.get("B").equals(Set.of(DungeonClass.MAGE)), "only Mage is shown on blood");
		require(split.get("r4").equals(Set.of(DungeonClass.MAGE)), "Mage takes the first room outside blood");
		require(!split.containsKey("E"), "the entrance belongs to nobody");
		for (String id : List.of("r1", "d1")) {
			Set<DungeonClass> owner = split.get(id);
			require(Set.of(DungeonClass.BERSERK, DungeonClass.TANK).containsAll(owner),
				id + " near the entrance goes to Berserk or Tank: " + split);
		}
		for (String id : List.of("d4")) {
			Set<DungeonClass> owner = split.get(id);
			require(owner.equals(Set.of(DungeonClass.ARCHER)) || owner.equals(Set.of(DungeonClass.HEALER)),
				id + " near blood goes to Archer or Healer");
		}
		require(split.size() == map().size() - 1, "every room but the entrance has an owner");

		List<Room> shuffled = new ArrayList<>(map());
		Collections.reverse(shuffled);
		require(DungeonAutoSplit.split(shuffled).equals(split), "room order does not change the result");

		List<Room> noBlood = new ArrayList<>(map());
		noBlood.removeIf(r -> r.type() == DungeonMapGeometry.RoomType.BLOOD);
		Map<String, Set<DungeonClass>> partial = DungeonAutoSplit.split(noBlood);
		require(partial.get("d4").equals(Set.of(DungeonClass.MAGE)),
			"without blood the farthest known room stands in for it");
		require(!partial.isEmpty() && !partial.containsKey("E"), "a map that is not fully loaded still splits");
		List<Room> noEntrance = new ArrayList<>(map());
		noEntrance.removeIf(r -> r.type() == DungeonMapGeometry.RoomType.ENTRANCE);
		require(DungeonAutoSplit.split(noEntrance).isEmpty(), "no split until the entrance is on the map");

		wallsAreNotDoors();
		puzzleTime();
		perClassSpeedsAndClearedRooms();
		simulatedMaps();
	}

	private static void perClassSpeedsAndClearedRooms() {
		Cell cell = Cell.of(0, 0, N, "r");
		Room uncleared = Room.of("r", "r", N, List.of(cell), List.of(), true, true,
			DungeonRoomOverlayGeometry.RoomVisibility.OBSERVED, 4, "");
		Room green = Room.of("g", "g", N, List.of(cell), List.of(), true, true,
			DungeonRoomOverlayGeometry.RoomVisibility.OBSERVED, 4, "GREEN");
		Room whiteZero = Room.of("w", "w", N, List.of(cell), List.of(), true, true,
			DungeonRoomOverlayGeometry.RoomVisibility.OBSERVED, 0, "WHITE");
		Room whiteSecretsLeft = Room.of("ws", "ws", N, List.of(cell), List.of(), true, true,
			DungeonRoomOverlayGeometry.RoomVisibility.OBSERVED, 4, "WHITE");
		require(!DungeonAutoSplit.isRoomCleared(uncleared), "room without checkmark is not cleared");
		require(DungeonAutoSplit.isRoomCleared(green), "green checkmark room is cleared");
		require(DungeonAutoSplit.isRoomCleared(whiteZero), "white checkmark 0-secret room is cleared");
		require(!DungeonAutoSplit.isRoomCleared(whiteSecretsLeft), "white checkmark room with secrets remaining is not fully cleared");

		// Per-class speed scaling: faster class takes strictly less seconds for the same room.
		double fast = DungeonAutoSplit.weightFor(uncleared, new DungeonAutoSplit.ClassSpeed(1.0, 2.0));
		double slow = DungeonAutoSplit.weightFor(uncleared, new DungeonAutoSplit.ClassSpeed(4.0, 5.0));
		require(fast == 6.0 && slow == 21.0, "per-class weight: fast=" + fast + " slow=" + slow);

		// Uniform custom speeds produce a valid deterministic split, and asymmetric speeds give the faster class more rooms.
		DungeonAutoSplit.ClassSpeeds asymmetric = new DungeonAutoSplit.ClassSpeeds(Map.of(
			DungeonClass.BERSERK, new DungeonAutoSplit.ClassSpeed(0.5, 1.0),
			DungeonClass.TANK, new DungeonAutoSplit.ClassSpeed(6.0, 8.0),
			DungeonClass.ARCHER, new DungeonAutoSplit.ClassSpeed(2.0, 3.0),
			DungeonClass.HEALER, new DungeonAutoSplit.ClassSpeed(2.0, 3.0)));
		Map<String, Set<DungeonClass>> asymSplit = DungeonAutoSplit.split(map(), Map.of(), 0, 0, asymmetric);
		long berserkRooms = asymSplit.values().stream().filter(s -> s.contains(DungeonClass.BERSERK)).count();
		long tankRooms = asymSplit.values().stream().filter(s -> s.contains(DungeonClass.TANK)).count();
		require(berserkRooms >= tankRooms, "faster Berserk takes at least as many rooms as much slower Tank: " + berserkRooms + " vs " + tankRooms);
	}

	/**
	 * Live map rooms: E-a-B on z=0 with doors; w below a only touches it through a wall and has its only door to x
	 * (no door to anything else). w and x must not become anyone's job through the wall.
	 */
	private static void wallsAreNotDoors() {
		List<Room> rooms = List.of(
			room("E", DungeonMapGeometry.RoomType.ENTRANCE, 0, 0, 0, false, Direction.EAST),
			room("a", N, 1, 0, 2, false, Direction.WEST, Direction.EAST),
			room("B", DungeonMapGeometry.RoomType.BLOOD, 2, 0, 0, false, Direction.WEST),
			room("w", N, 1, 1, 3, false, Direction.EAST),
			room("x", N, 2, 1, 3, false, Direction.WEST));
		Map<String, Set<DungeonClass>> split = DungeonAutoSplit.split(rooms);
		require(!split.containsKey("w") && !split.containsKey("x"), "a wall is not a door: " + split);
		require(split.get("a").equals(Set.of(DungeonClass.MAGE)), "the door-linked room is still split: " + split);
	}

	/** Puzzles cost their solve time on top of the room: Ice Fill (20 s x 0.6) costs more than Three Weirdos (5 s x 0.6). */
	private static void puzzleTime() {
		Cell cell = Cell.of(0, 0, DungeonMapGeometry.RoomType.PUZZLE, "p");
		Room ice = Room.of("p", "Ice Fill", DungeonMapGeometry.RoomType.PUZZLE, List.of(cell), List.of(), false, true,
			DungeonRoomOverlayGeometry.RoomVisibility.OBSERVED, 0, "");
		Room weirdos = Room.of("p", "Three Weirdos", DungeonMapGeometry.RoomType.PUZZLE, List.of(cell), List.of(), false,
			true, DungeonRoomOverlayGeometry.RoomVisibility.OBSERVED, 0, "");
		require(DungeonAutoSplit.weight(ice) == 15 && DungeonAutoSplit.weight(weirdos) == 6,
			"puzzle time: " + DungeonAutoSplit.weight(ice) + " " + DungeonAutoSplit.weight(weirdos));
	}

	/**
	 * Each class walks to all its rooms from its start (entrance for Berserk and Tank, blood for the rest) through doors
	 * and cleared rooms, and its rooms (with its start) form one cluster: each next door to or one room away from
	 * another. Returns the widest spread of one clearer's rooms (largest grid walking distance between two).
	 */
	private static int requireWalkable(long seed, Map<String, Set<DungeonClass>> split,
			Map<Integer, java.util.EnumSet<Direction>> doors, int size) {
		String entrance = "c0", blood = "c" + (size * size - 1);
		int most = 0;
		for (DungeonClass c : DungeonClass.values()) {
			boolean bloodPair = c == DungeonClass.MAGE || c == DungeonClass.ARCHER || c == DungeonClass.HEALER;
			Set<String> own = new java.util.HashSet<>();
			split.forEach((id, owners) -> { if (owners.contains(c)) own.add(id); });
			if (own.isEmpty()) continue;
			String start = bloodPair ? blood : entrance;
			Set<String> walkable = new java.util.HashSet<>(split.keySet());
			walkable.add(entrance);
			Set<String> reached = walk(start, walkable, doors, size);
			require(reached.containsAll(own), "seed " + seed + ": " + c + " has rooms it cannot walk to: "
				+ own.stream().filter(id -> !reached.contains(id)).toList());
			// Rooms everyone walks through (entrance, blood, Mage room) join a class's rooms; Archer and Healer leap, so
			// their area needs no start.
			Set<String> starts = new java.util.HashSet<>(List.of(entrance, blood));
			split.forEach((id, owners) -> { if (owners.equals(Set.of(DungeonClass.MAGE))) starts.add(id); });
			Set<String> cluster = new java.util.HashSet<>(own);
			cluster.addAll(starts);
			Set<String> near = new java.util.HashSet<>(Set.of(own.iterator().next()));
			java.util.ArrayDeque<String> queue = new java.util.ArrayDeque<>(near);
			while (!queue.isEmpty()) {
				for (String n : neighbours(queue.poll(), doors, size)) {
					if (cluster.contains(n) && near.add(n)) queue.add(n);
					for (String m : neighbours(n, doors, size)) if (cluster.contains(m) && near.add(m)) queue.add(m);
				}
			}
			Set<String> far = new java.util.HashSet<>(own);
			far.removeAll(near);
			far.removeAll(starts);
			require(far.isEmpty(), "seed " + seed + ": " + c + " has rooms away from its area: " + far);
			if (c == DungeonClass.MAGE) continue;
			int minSum = Integer.MAX_VALUE, maxSum = Integer.MIN_VALUE, minDiff = Integer.MAX_VALUE, maxDiff = Integer.MIN_VALUE;
			for (String id : own) {
				int i = Integer.parseInt(id.substring(1)), x = i % size, z = i / size;
				minSum = Math.min(minSum, x + z); maxSum = Math.max(maxSum, x + z);
				minDiff = Math.min(minDiff, x - z); maxDiff = Math.max(maxDiff, x - z);
			}
			most = Math.max(most, Math.max(maxSum - minSum, maxDiff - minDiff));
		}
		return most;
	}

	private static final List<DungeonClass> CLEARERS =
		List.of(DungeonClass.BERSERK, DungeonClass.TANK, DungeonClass.ARCHER, DungeonClass.HEALER);

	/**
	 * Every clearer gets work; returns whether the busiest is within 20% of the least busy (seconds, with the blood rush
	 * and shared rooms counted as the split counts them).
	 */
	private static boolean requireBalanced(long seed, Map<String, Set<DungeonClass>> split, List<Room> rooms) {
		Map<DungeonClass, Double> load = DungeonAutoSplit.loads(split, rooms);
		double max = 0, min = Double.MAX_VALUE;
		for (DungeonClass c : CLEARERS) {
			double v = load.getOrDefault(c, 0.0);
			max = Math.max(max, v);
			min = Math.min(min, v);
		}
		require(min > 0, "seed " + seed + ": a clearer gets no work " + load + "\n" + grid(split, rooms));
		return max <= min * 1.2;
	}

	/** Owners pinned from an earlier, smaller map stay; the rooms that appear later are split around them. */
	private static void requirePinsKept(long seed, List<Room> full) {
		List<Room> early = new ArrayList<>();
		for (Room r : full) {
			Cell cell = r.footprint().get(0);
			if (cell.x() + cell.z() <= 5 || r.type() == DungeonMapGeometry.RoomType.BLOOD) early.add(r);
		}
		Map<String, Set<DungeonClass>> first = DungeonAutoSplit.split(early);
		Map<String, Set<DungeonClass>> pins = new java.util.HashMap<>();
		for (Room r : early) {
			Set<DungeonClass> owners = first.get(r.id());
			if (owners != null) for (Cell c : r.footprint()) pins.put(c.x() + "," + c.z(), owners);
		}
		Map<String, Set<DungeonClass>> later = DungeonAutoSplit.split(full, pins);
		first.forEach((id, owners) -> require(owners.equals(later.get(id)),
			"seed " + seed + ": " + id + " changed owner when more of the map opened"));
		require(later.size() == full.size() - 1, "seed " + seed + ": the later rooms all get an owner");
	}

	/** Owner letter, weight and doors (E/S) per cell, for a failure message. */
	private static String grid(Map<String, Set<DungeonClass>> split, List<Room> rooms) {
		StringBuilder out = new StringBuilder();
		for (int z = 0; z < 6; z++) {
			StringBuilder below = new StringBuilder();
			for (int x = 0; x < 6; x++) {
				Room r = null;
				for (Room room : rooms) if (room.footprint().get(0).x() == x && room.footprint().get(0).z() == z) r = room;
				if (r == null) { out.append("  .  "); below.append("     "); continue; }
				Set<DungeonClass> o = split.get(r.id());
				String tag = r.type() == DungeonMapGeometry.RoomType.ENTRANCE ? "E" : o == null ? "?" : o.size() > 1 ? "*"
					: o.iterator().next().name().substring(0, 1);
				boolean east = false, south = false;
				for (ObservedExit e : r.exits()) { east |= e.direction() == Direction.EAST; south |= e.direction() == Direction.SOUTH; }
				out.append(tag).append(DungeonAutoSplit.weight(r)).append(east ? " -" : "  ");
				if (DungeonAutoSplit.weight(r) < 10) out.append(' ');
				below.append(south ? "|    " : "     ");
			}
			out.append('\n').append(below).append('\n');
		}
		return out.toString();
	}

	private static List<String> neighbours(String id, Map<Integer, java.util.EnumSet<Direction>> doors, int size) {
		int at = Integer.parseInt(id.substring(1));
		List<String> out = new ArrayList<>();
		for (Direction d : doors.get(at)) out.add("c" + ((at / size + d.dz()) * size + at % size + d.dx()));
		return out;
	}

	private static Set<String> walk(String start, Set<String> allowed, Map<Integer, java.util.EnumSet<Direction>> doors,
			int size) {
		Set<String> seen = new java.util.HashSet<>();
		java.util.ArrayDeque<String> queue = new java.util.ArrayDeque<>();
		seen.add(start);
		queue.add(start);
		while (!queue.isEmpty()) {
			int at = Integer.parseInt(queue.poll().substring(1));
			for (Direction d : doors.get(at)) {
				String next = "c" + ((at / size + d.dz()) * size + at % size + d.dx());
				if (allowed.contains(next) && seen.add(next)) queue.add(next);
			}
		}
		return seen;
	}

	/**
	 * Simulated 6x6 dungeons (random spanning-tree doors, entrance and blood in far corners): the full map (illegal map)
	 * and a partly explored one (legal map, rooms within a few doors of the entrance) must both split.
	 */
	private static void simulatedMaps() {
		int balanced = 0;
		for (long seed = 1; seed <= 40; seed++) {
			java.util.Random random = new java.util.Random(seed);
			int size = 6;
			java.util.Map<Integer, java.util.EnumSet<Direction>> doors = new java.util.HashMap<>();
			for (int i = 0; i < size * size; i++) doors.put(i, java.util.EnumSet.noneOf(Direction.class));
			boolean[] seen = new boolean[size * size];
			java.util.ArrayDeque<Integer> stack = new java.util.ArrayDeque<>();
			seen[0] = true;
			stack.push(0);
			while (!stack.isEmpty()) {
				int at = stack.peek();
				List<Direction> options = new ArrayList<>();
				for (Direction d : Direction.values()) {
					int nx = at % size + d.dx(), nz = at / size + d.dz();
					if (nx >= 0 && nz >= 0 && nx < size && nz < size && !seen[nz * size + nx]) options.add(d);
				}
				if (options.isEmpty()) { stack.pop(); continue; }
				Direction d = options.get(random.nextInt(options.size()));
				int next = (at / size + d.dz()) * size + at % size + d.dx();
				doors.get(at).add(d);
				for (Direction back : Direction.values())
					if (back.dx() == -d.dx() && back.dz() == -d.dz()) doors.get(next).add(back);
				seen[next] = true;
				stack.push(next);
			}
			List<Room> full = new ArrayList<>();
			for (int i = 0; i < size * size; i++) {
				DungeonMapGeometry.RoomType type = i == 0 ? DungeonMapGeometry.RoomType.ENTRANCE
					: i == size * size - 1 ? DungeonMapGeometry.RoomType.BLOOD : N;
				full.add(room("c" + i, type, i % size, i / size, random.nextInt(6), false,
					doors.get(i).toArray(new Direction[0])));
			}
			Map<String, Set<DungeonClass>> all = DungeonAutoSplit.split(full);
			require(all.size() == full.size() - 1, "seed " + seed + ": the full map gives every room but the entrance an owner");
			requireWalkable(seed, all, doors, size);
			if (requireBalanced(seed, all, full)) balanced++;
			requirePinsKept(seed, full);
			for (DungeonClass c : List.of(DungeonClass.MAGE, DungeonClass.ARCHER, DungeonClass.HEALER, DungeonClass.BERSERK,
					DungeonClass.TANK)) {
				require(all.values().stream().anyMatch(o -> o.contains(c)), "seed " + seed + ": " + c + " gets rooms");
			}
			List<Room> legal = new ArrayList<>();
			for (Room r : full) {
				Cell cell = r.footprint().get(0);
				if (cell.x() + cell.z() <= 4) legal.add(r);
			}
			require(!DungeonAutoSplit.split(legal).isEmpty(), "seed " + seed + ": a partly explored map splits");
			requireBloodPredicted(seed, legal, size);
		}
		// Measured 2026-11-28 with the user's tuner values (compact areas weigh more than even work): 6 of 40 within 20%.
		require(balanced >= 5, "only " + balanced + " of 40 maps split within 20%");
	}

	/**
	 * With the grid size, a partly explored map without blood takes an unseen cell far from the entrance as blood
	 * (Mage only), and every seen room but the entrance a door reaches gets a job.
	 */
	private static void requireBloodPredicted(long seed, List<Room> legal, int size) {
		List<Room> seen = new ArrayList<>(legal);
		seen.removeIf(r -> r.type() == DungeonMapGeometry.RoomType.BLOOD);
		Map<String, Set<DungeonClass>> split = DungeonAutoSplit.split(seen, Map.of(), size, size);
		// The split lists blood first; Mage also takes the room in front of it.
		String blood = split.keySet().iterator().next();
		require(split.get(blood).equals(Set.of(DungeonClass.MAGE)) && blood.startsWith("unseen:"),
			"seed " + seed + ": blood predicted on an unseen cell: " + blood);
		String[] xz = blood.substring("unseen:".length()).split(",");
		require(Integer.parseInt(xz[0]) + Integer.parseInt(xz[1]) > 4, "seed " + seed + ": predicted blood is far: " + blood);
		for (Room r : seen)
			if (r.type() != DungeonMapGeometry.RoomType.ENTRANCE && !r.exits().isEmpty())
				require(split.containsKey(r.id()), "seed " + seed + ": " + r.id() + " gets a job with predicted blood");
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
