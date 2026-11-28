package geiler.addons.client.dungeon.helpers;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;

/** Offline coverage for strict Tic Tac Toe board recognition, minimax, and room transforms. */
public final class DungeonTicTacToeRulesChecks {
	private DungeonTicTacToeRulesChecks() { }

	public static void main(String[] args) { run(); }

	public static void run() {
		checkJavaBoundary();
		checkImmediateWin();
		checkNecessaryBlock();
		checkDeterministicTie();
		checkTurnAndTerminalBoards();
		checkRejectedBoards();
		checkPredictionRemoved();
		checkRoomTransforms();
	}

	private static void checkJavaBoundary() {
		checkStatic("cellAt", DungeonTicTacToeRules.Cell.class, int.class, int.class, int.class);
		checkStatic("positionForCell", DungeonTicTacToeRules.Position.class, DungeonTicTacToeRules.Cell.class);
		checkStatic("toWorld", DungeonTicTacToeRules.Position.class, DungeonTicTacToeRules.Position.class,
			DungeonTicTacToeRules.Position.class, DungeonRoomRotation.Rotation.class);
		checkStatic("toRoom", DungeonTicTacToeRules.Position.class, DungeonTicTacToeRules.Position.class,
			DungeonTicTacToeRules.Position.class, DungeonRoomRotation.Rotation.class);
		checkStatic("worldPositionForCell", DungeonTicTacToeRules.Position.class,
			DungeonTicTacToeRules.Cell.class, DungeonTicTacToeRules.Position.class,
			DungeonRoomRotation.Rotation.class);
		checkStatic("analyze", DungeonTicTacToeRules.Analysis.class, List.class);
		checkRecord(DungeonTicTacToeRules.Cell.class, new String[] { "row", "column" }, int.class, int.class);
		checkRecord(DungeonTicTacToeRules.Position.class, new String[] { "x", "y", "z" },
			int.class, int.class, int.class);
		checkRecord(DungeonTicTacToeRules.Piece.class, new String[] { "x", "y", "z", "mapColor" },
			int.class, int.class, int.class, int.class);
		checkValueClass(DungeonTicTacToeRules.Analysis.class,
			new String[] { "status", "rejection", "observedPieces", "xCount", "oCount", "turn", "suggestedCell" },
			DungeonTicTacToeRules.Status.class, DungeonTicTacToeRules.Rejection.class,
			int.class, int.class, int.class, DungeonTicTacToeRules.Turn.class, DungeonTicTacToeRules.Cell.class);
		checkNormalizedValues();
		require(java.util.Arrays.equals(DungeonTicTacToeRules.Status.values(),
			new DungeonTicTacToeRules.Status[] { DungeonTicTacToeRules.Status.READY,
				DungeonTicTacToeRules.Status.REJECTED, DungeonTicTacToeRules.Status.FINISHED,
				DungeonTicTacToeRules.Status.NOT_O_TURN }),
			"the solver retains Java enum ordering");
		try {
			Field xColor = DungeonTicTacToeRules.class.getDeclaredField("X_MAP_COLOR");
			Field oColor = DungeonTicTacToeRules.class.getDeclaredField("O_MAP_COLOR");
			require(Modifier.isStatic(xColor.getModifiers()) && Modifier.isFinal(xColor.getModifiers())
				&& xColor.getInt(null) == 114 && Modifier.isStatic(oColor.getModifiers())
				&& Modifier.isFinal(oColor.getModifiers()) && oColor.getInt(null) == 33,
				"the calibrated map colors retain their Java constants");
		} catch (ReflectiveOperationException exception) {
			throw new AssertionError("the solver's Java color constants are preserved", exception);
		}
	}

	private static void checkStatic(String name, Class<?> result, Class<?>... parameters) {
		try {
			Method method = DungeonTicTacToeRules.class.getDeclaredMethod(name, parameters);
			require(Modifier.isStatic(method.getModifiers()) && method.getReturnType() == result,
				"the solver retains its Java static method and return descriptor: " + name);
		} catch (NoSuchMethodException exception) {
			throw new AssertionError("the solver lost Java method " + name, exception);
		}
	}

	private static void checkRecord(Class<?> record, String[] names, Class<?>... types) {
		var components = record.getRecordComponents();
		require(record.isRecord() && components.length == names.length && components.length == types.length,
			record.getSimpleName() + " retains its Java record metadata");
		for (int index = 0; index < names.length; index++) {
			require(components[index].getName().equals(names[index]) && components[index].getType() == types[index],
				record.getSimpleName() + " retains record component " + index);
		}
	}

	private static void checkValueClass(Class<?> value, String[] names, Class<?>... types) {
		require(!value.isRecord(), value.getSimpleName() + " keeps constructor normalization without record metadata");
		try {
			var constructor = value.getConstructor(types);
			require(Modifier.isPublic(constructor.getModifiers()),
				value.getSimpleName() + " retains a public Java constructor");
			for (int index = 0; index < names.length; index++) {
				require(value.getMethod(names[index]).getReturnType() == types[index],
					value.getSimpleName() + " retains accessor " + names[index]);
			}
		} catch (ReflectiveOperationException exception) {
			throw new AssertionError(value.getSimpleName() + " Java value API changed", exception);
		}
	}

	private static void checkNormalizedValues() {
		var normalized = new DungeonTicTacToeRules.Analysis(null, null, -1, -2, 3, null,
			new DungeonTicTacToeRules.Cell(-1, 0));
		require(normalized.status() == DungeonTicTacToeRules.Status.REJECTED
			&& normalized.rejection() == DungeonTicTacToeRules.Rejection.UNAVAILABLE
			&& normalized.observedPieces() == 0 && normalized.xCount() == 0 && normalized.oCount() == 3
			&& normalized.turn() == DungeonTicTacToeRules.Turn.UNKNOWN && normalized.suggestedCell() == null,
			"Analysis retains null/default normalization, nonnegative counters, and invalid-cell removal");
		var analysis = new DungeonTicTacToeRules.Analysis(DungeonTicTacToeRules.Status.READY,
			DungeonTicTacToeRules.Rejection.NONE, 3, 2, 1, DungeonTicTacToeRules.Turn.O,
			new DungeonTicTacToeRules.Cell(0, 1));
		var equalAnalysis = new DungeonTicTacToeRules.Analysis(DungeonTicTacToeRules.Status.READY,
			DungeonTicTacToeRules.Rejection.NONE, 3, 2, 1, DungeonTicTacToeRules.Turn.O,
			new DungeonTicTacToeRules.Cell(0, 1));
		var expectedAnalysis = new ExpectedAnalysis(DungeonTicTacToeRules.Status.READY,
			DungeonTicTacToeRules.Rejection.NONE, 3, 2, 1, DungeonTicTacToeRules.Turn.O,
			new DungeonTicTacToeRules.Cell(0, 1));
		require(analysis.equals(equalAnalysis) && equalAnalysis.equals(analysis)
			&& analysis.hashCode() == expectedAnalysis.hashCode()
			&& analysis.toString().equals("Analysis[status=READY, rejection=NONE, observedPieces=3, xCount=2, "
				+ "oCount=1, turn=O, suggestedCell=Cell[row=0, column=1]]"),
			"Analysis retains record-style value equality, hash codes, and diagnostic text");

	}

	private record ExpectedAnalysis(DungeonTicTacToeRules.Status status, DungeonTicTacToeRules.Rejection rejection,
		int observedPieces, int xCount, int oCount, DungeonTicTacToeRules.Turn turn,
		DungeonTicTacToeRules.Cell suggestedCell) { }

	private static void checkImmediateWin() {
		var analysis = DungeonTicTacToeRules.analyze(List.of(
			piece(0, 0, 'X'), piece(0, 1, 'X'), piece(2, 2, 'X'),
			piece(1, 0, 'O'), piece(1, 1, 'O')));
		require(analysis.status() == DungeonTicTacToeRules.Status.READY
			&& new DungeonTicTacToeRules.Cell(1, 2).equals(analysis.suggestedCell()),
			"O takes its immediate winning move");
	}

	private static void checkNecessaryBlock() {
		var analysis = DungeonTicTacToeRules.analyze(List.of(
			piece(0, 0, 'X'), piece(0, 1, 'X'), piece(2, 2, 'X'),
			piece(1, 1, 'O'), piece(2, 1, 'O')));
		require(analysis.status() == DungeonTicTacToeRules.Status.READY
			&& new DungeonTicTacToeRules.Cell(0, 2).equals(analysis.suggestedCell()),
			"O blocks X's only immediate winning threat");
	}

	private static void checkDeterministicTie() {
		var pieces = List.of(piece(1, 1, 'X'));
		var first = DungeonTicTacToeRules.analyze(pieces);
		var second = DungeonTicTacToeRules.analyze(pieces);
		require(first.suggestedCell() != null && first.suggestedCell().equals(second.suggestedCell())
			&& first.suggestedCell().equals(new DungeonTicTacToeRules.Cell(0, 0)),
			"equally scored moves use stable row-major tie breaking");
	}

	private static void checkTurnAndTerminalBoards() {
		var xTurn = DungeonTicTacToeRules.analyze(List.of());
		require(xTurn.status() == DungeonTicTacToeRules.Status.NOT_O_TURN
			&& xTurn.turn() == DungeonTicTacToeRules.Turn.X && xTurn.suggestedCell() == null,
			"the solver does not guide when X is to move");
		var xWin = DungeonTicTacToeRules.analyze(List.of(
			piece(0, 0, 'X'), piece(0, 1, 'X'), piece(0, 2, 'X'),
			piece(1, 0, 'O'), piece(1, 1, 'O')));
		require(xWin.status() == DungeonTicTacToeRules.Status.FINISHED
			&& xWin.suggestedCell() == null, "a valid winning board has no suggested move");
		var draw = DungeonTicTacToeRules.analyze(List.of(
			piece(0, 0, 'X'), piece(0, 1, 'O'), piece(0, 2, 'X'),
			piece(1, 0, 'X'), piece(1, 1, 'O'), piece(1, 2, 'O'),
			piece(2, 0, 'O'), piece(2, 1, 'X'), piece(2, 2, 'X')));
		require(draw.status() == DungeonTicTacToeRules.Status.FINISHED
			&& draw.suggestedCell() == null, "a full draw board has no suggested move");
	}

	private static void checkRejectedBoards() {
		var unknown = DungeonTicTacToeRules.analyze(List.of(new DungeonTicTacToeRules.Piece(8, 72, 17, 7)));
		require(unknown.rejection() == DungeonTicTacToeRules.Rejection.UNKNOWN_MARK
			&& unknown.suggestedCell() == null,
			"unknown map colors are rejected");
		var duplicate = DungeonTicTacToeRules.analyze(List.of(
			piece(0, 0, 'X'), piece(0, 0, 'O')));
		require(duplicate.rejection() == DungeonTicTacToeRules.Rejection.DUPLICATE_SQUARE,
			"two observed pieces cannot claim one board square");
		var outOfRange = DungeonTicTacToeRules.analyze(List.of(
			new DungeonTicTacToeRules.Piece(9, 72, 17, DungeonTicTacToeRules.X_MAP_COLOR)));
		require(outOfRange.rejection() == DungeonTicTacToeRules.Rejection.OUT_OF_RANGE
			&& outOfRange.suggestedCell() == null && duplicate.suggestedCell() == null,
			"occupied frames outside the calibrated cells are rejected");
		var illegalCounts = DungeonTicTacToeRules.analyze(List.of(
			piece(0, 0, 'X'), piece(0, 1, 'X')));
		require(illegalCounts.rejection() == DungeonTicTacToeRules.Rejection.ILLEGAL_COUNTS,
			"illegal alternating X/O counts are rejected");
	}

	private static void checkPredictionRemoved() {
		for (var method : DungeonTicTacToeRules.class.getMethods())
			require(!method.getName().equals("predict"), "the machine-move prediction API is removed");
		for (var nested : DungeonTicTacToeRules.class.getClasses())
			require(!nested.getSimpleName().startsWith("Prediction"), "no Prediction types remain");
		for (var field : geiler.addons.client.module.impl.DungeonPuzzleSolversModule.class.getFields())
			require(!field.getName().equals("ticTacToePrediction"), "the Predict Machine Moves setting is removed");
	}

	private static void checkRoomTransforms() {
		var clay = new DungeonTicTacToeRules.Position(101, 64, -203);
		for (DungeonRoomRotation.Rotation rotation : DungeonRoomRotation.Rotation.values()) {
			for (int row = 0; row < 3; row++) {
				for (int column = 0; column < 3; column++) {
					var cell = new DungeonTicTacToeRules.Cell(row, column);
					var room = DungeonTicTacToeRules.positionForCell(cell);
					var world = DungeonTicTacToeRules.toWorld(room, clay, rotation);
					var observedRoom = DungeonTicTacToeRules.toRoom(world, clay, rotation);
					require(room.equals(observedRoom), "Tic Tac Toe cell survives " + rotation + " room transform");
					require(cell.equals(DungeonTicTacToeRules.cellAt(observedRoom.x(), observedRoom.y(), observedRoom.z())),
						"transformed frame resolves to its original cell for " + rotation);
				}
			}
		}
	}

	private static DungeonTicTacToeRules.Piece piece(int row, int column, char mark) {
		var position = DungeonTicTacToeRules.positionForCell(new DungeonTicTacToeRules.Cell(row, column));
		int color = mark == 'X' ? DungeonTicTacToeRules.X_MAP_COLOR : DungeonTicTacToeRules.O_MAP_COLOR;
		return new DungeonTicTacToeRules.Piece(position.x(), position.y(), position.z(), color);
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
