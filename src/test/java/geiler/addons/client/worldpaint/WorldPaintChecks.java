package geiler.addons.client.worldpaint;

import geiler.addons.client.utility.ClientJsonFile;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** World Paint: which block may repaint which, the layer's edits and file, and the chunk-mesh hook. */
public final class WorldPaintChecks {
	private WorldPaintChecks() { }

	public static void run() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
		shapes();
		originalOnly();
		touchedSections();
		severalBlocks();
		mask();
		surfaces();
		fileRoundTrip();
		badFileIsKept();
		mixinRegistered();
		farTerrain();
	}

	private static void shapes() {
		BlockState stone = Blocks.STONE.defaultBlockState();
		check(WorldPaintRules.painted(stone, Blocks.STONE_BRICKS) == Blocks.STONE_BRICKS.defaultBlockState(), "a full block repaints a full block");
		check(WorldPaintRules.painted(stone, Blocks.OAK_STAIRS) == null, "stairs never repaint a full block");

		BlockState stairs = Blocks.COBBLESTONE_STAIRS.defaultBlockState()
			.setValue(StairBlock.FACING, Direction.WEST).setValue(StairBlock.HALF, Half.TOP).setValue(StairBlock.WATERLOGGED, true);
		BlockState painted = WorldPaintRules.painted(stairs, Blocks.STONE_BRICK_STAIRS);
		check(painted != null && painted.getBlock() == Blocks.STONE_BRICK_STAIRS, "stairs repaint stairs");
		check(painted.getValue(StairBlock.FACING) == Direction.WEST && painted.getValue(StairBlock.HALF) == Half.TOP
			&& painted.getValue(StairBlock.WATERLOGGED), "stairs keep facing, half and water");
		check(WorldPaintRules.painted(stairs, Blocks.STONE_BRICKS) == null, "a full block never repaints stairs");

		BlockState slab = Blocks.COBBLESTONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP);
		BlockState paintedSlab = WorldPaintRules.painted(slab, Blocks.STONE_BRICK_SLAB);
		check(paintedSlab != null && paintedSlab.getValue(SlabBlock.TYPE) == SlabType.TOP, "slabs keep their half");

		check(WorldPaintRules.painted(Blocks.OAK_FENCE.defaultBlockState(), Blocks.SPRUCE_FENCE) != null, "a fence repaints a fence");
		check(WorldPaintRules.painted(Blocks.OAK_FENCE.defaultBlockState(), Blocks.COBBLESTONE_WALL) == null, "a wall never repaints a fence");
		check(WorldPaintRules.painted(Blocks.AIR.defaultBlockState(), Blocks.STONE) == null, "air is never painted");
		check(WorldPaintRules.painted(Blocks.CHEST.defaultBlockState(), Blocks.CHEST) == null, "a block with a block entity is never painted");
		check(!WorldPaintRules.paintable(Blocks.CHEST) && !WorldPaintRules.paintable(Blocks.AIR) && WorldPaintRules.paintable(Blocks.STONE),
			"only plain blocks can be picked");
	}

	private static void originalOnly() {
		WorldPaintLayer layer = new WorldPaintLayer();
		WorldPaintEntry gold = layer.addEntry("Floor", Blocks.GOLD_BLOCK, 4);
		BlockPos pos = new BlockPos(-5, 70, 12);
		BlockState stone = Blocks.STONE.defaultBlockState();
		check(layer.apply(pos, stone) == stone, "an empty layer changes nothing");
		layer.edit(one(pos, new WorldPaintCell(Blocks.STONE, gold.getId())));
		check(layer.apply(pos, stone).getBlock() == Blocks.GOLD_BLOCK, "the painted block shows the paint");
		BlockState ore = Blocks.DIAMOND_ORE.defaultBlockState();
		check(layer.apply(pos, ore) == ore, "another block at a painted spot shows as it is");
		check(layer.apply(pos.above(), stone) == stone, "an unpainted spot is untouched");
		gold.setShown(false);
		layer.publish();
		check(layer.apply(pos, stone) == stone, "a hidden entry shows nothing");
		gold.setShown(true);
		gold.put(Blocks.DIRT);
		layer.publish();
		check(layer.apply(pos, stone).getBlock() == Blocks.DIRT, "a new block repaints the entry's cells");
	}

	/** A paint holds one block per shape: picking another shape adds it and never makes painted cells vanish. */
	private static void severalBlocks() {
		WorldPaintLayer layer = new WorldPaintLayer();
		WorldPaintEntry entry = layer.addEntry("Path", Blocks.GOLD_BLOCK, 4);
		BlockPos full = new BlockPos(0, 70, 0);
		BlockPos step = new BlockPos(1, 70, 0);
		BlockState stone = Blocks.STONE.defaultBlockState();
		BlockState stairs = Blocks.COBBLESTONE_STAIRS.defaultBlockState();
		layer.edit(one(full, new WorldPaintCell(Blocks.STONE, entry.getId())));
		layer.edit(one(step, new WorldPaintCell(Blocks.COBBLESTONE_STAIRS, entry.getId())));
		entry.put(Blocks.STONE_BRICK_STAIRS);
		layer.publish();
		check(entry.getBlocks().size() == 2, "another shape is added, not swapped: " + entry.getBlocks());
		check(layer.apply(full, stone).getBlock() == Blocks.GOLD_BLOCK, "full blocks keep their paint");
		check(layer.apply(step, stairs).getBlock() == Blocks.STONE_BRICK_STAIRS, "stairs take the stair block");
		entry.put(Blocks.DIRT);
		layer.publish();
		check(entry.getBlocks().size() == 2 && entry.getBlocks().get(0) == Blocks.DIRT, "the same shape swaps in place");
		entry.remove(Blocks.DIRT);
		layer.publish();
		check(layer.apply(full, stone) == stone, "without a block for its shape a cell shows as it is");
		entry.put(Blocks.GOLD_BLOCK);
		layer.publish();
		check(layer.apply(full, stone).getBlock() == Blocks.GOLD_BLOCK, "and is still painted when one is added again");
		check(entry.blockFor(stairs) == Blocks.STONE_BRICK_STAIRS && entry.blockFor(Blocks.OAK_FENCE.defaultBlockState()) == null,
			"the brush picks by shape");
		WorldPaintLayer back = WorldPaintLayer.parse(layer.serialize());
		check(back != null && back.entry(entry.getId()).getBlocks().equals(entry.getBlocks()), "every block survives the file");
	}

	/** A mask narrows what a paint replaces; narrowing or widening it never loses painted cells. */
	private static void mask() {
		WorldPaintLayer layer = new WorldPaintLayer();
		WorldPaintEntry entry = layer.addEntry("Path", Blocks.GOLD_BLOCK, 4);
		BlockPos pos = new BlockPos(0, 70, 0);
		BlockState stone = Blocks.STONE.defaultBlockState();
		BlockState dirt = Blocks.DIRT.defaultBlockState();
		layer.edit(one(pos, new WorldPaintCell(Blocks.STONE, entry.getId())));
		check(!entry.getMasked(), "the mask is off for a new paint");
		entry.allow(Blocks.DIRT);
		entry.allow(Blocks.DIRT);
		layer.publish();
		check(layer.apply(pos, stone).getBlock() == Blocks.GOLD_BLOCK && entry.blockFor(stone) != null, "listed blocks do nothing while the mask is off");
		entry.setMasked(true);
		layer.publish();
		check(entry.getMask().equals(List.of(Blocks.DIRT)), "a mask block is listed once: " + entry.getMask());
		check(entry.blockFor(dirt) == Blocks.GOLD_BLOCK && entry.blockFor(stone) == null, "the brush skips what the mask leaves out");
		check(layer.apply(pos, stone) == stone, "a painted cell outside the mask shows as it is");
		WorldPaintLayer back = WorldPaintLayer.parse(layer.serialize());
		check(back != null && back.entry(entry.getId()).getMasked() && back.entry(entry.getId()).getMask().equals(List.of(Blocks.DIRT))
			&& back.size() == 1, "the mask survives the file");
		entry.setMasked(false);
		layer.publish();
		check(layer.apply(pos, stone).getBlock() == Blocks.GOLD_BLOCK, "switching the mask off replaces every fitting block again");
		entry.setMasked(true);
		entry.disallow(Blocks.DIRT);
		layer.publish();
		check(layer.apply(pos, stone).getBlock() == Blocks.GOLD_BLOCK, "a mask with nothing listed limits nothing");
		check(WorldPaintLayer.parse("GAPAINT 1\n? true minecraft:stone\n") == null, "a mask without a paint refuses the file");
	}

	/** The brush paints the face it is aimed at: floors, walls and ceilings. */
	private static void surfaces() {
		Map<BlockPos, BlockState> world = new HashMap<>();
		BlockState stone = Blocks.STONE.defaultBlockState();
		for (int x = -6; x <= 6; x++) {
			for (int z = -6; z <= 6; z++) world.put(new BlockPos(x, 0, z), stone);
			for (int y = 1; y <= 8; y++) world.put(new BlockPos(x, y, 5), stone);
			for (int z = -6; z <= 4; z++) world.put(new BlockPos(x, 9, z), stone);
		}
		BlockGetter level = new BlockGetter() {
			@Override public BlockState getBlockState(BlockPos pos) { return world.getOrDefault(pos, Blocks.AIR.defaultBlockState()); }
			@Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
			@Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
			@Override public int getHeight() { return 384; }
			@Override public int getMinY() { return -64; }
		};
		List<BlockPos> floor = WorldPaintBrush.INSTANCE.surface(level, new BlockPos(0, 0, 0), Direction.UP, 2);
		check(floor.size() == 13 && floor.stream().allMatch(pos -> pos.getY() == 0), "a floor disc: " + floor);
		List<BlockPos> wall = WorldPaintBrush.INSTANCE.surface(level, new BlockPos(0, 4, 5), Direction.NORTH, 2);
		check(wall.size() == 13 && wall.stream().allMatch(pos -> pos.getZ() == 5), "a wall disc: " + wall);
		List<BlockPos> ceiling = WorldPaintBrush.INSTANCE.surface(level, new BlockPos(0, 9, 0), Direction.DOWN, 2);
		check(ceiling.size() == 13 && ceiling.stream().allMatch(pos -> pos.getY() == 9), "a ceiling disc: " + ceiling);
	}

	private static void touchedSections() {
		WorldPaintLayer layer = new WorldPaintLayer();
		int first = layer.addEntry("A", Blocks.DIRT, 4).getId();
		int second = layer.addEntry("B", Blocks.GOLD_BLOCK, 4).getId();
		BlockPos a = new BlockPos(1, 1, 1);
		BlockPos b = new BlockPos(40, 1, 1);
		WorldPaintCell cell = new WorldPaintCell(Blocks.STONE, first);
		Set<Long> touched = layer.edit(one(a, cell));
		check(touched.equals(Set.of(SectionPos.asLong(0, 0, 0))), "an edit names its section only: " + touched);
		check(layer.edit(one(a, cell)).isEmpty(), "painting the same again touches nothing");
		layer.edit(one(b, new WorldPaintCell(Blocks.STONE, second)));
		check(layer.size() == 2 && layer.sections().size() == 2, "two cells in two sections");
		check(layer.sectionsOf(second).equals(Set.of(SectionPos.asLong(2, 0, 0))), "an entry names its own sections");
		check(layer.removeEntry(second).equals(Set.of(SectionPos.asLong(2, 0, 0))), "deleting an entry names what it removed");
		check(layer.size() == 1 && layer.entries().size() == 1 && layer.sections().size() == 1, "its cells and empty section go");
		check(layer.edit(one(a, null)).equals(Set.of(SectionPos.asLong(0, 0, 0))) && layer.size() == 0, "erasing names the section");
	}

	private static void fileRoundTrip() {
		WorldPaintLayer layer = new WorldPaintLayer();
		WorldPaintEntry path = layer.addEntry("Hub path north", Blocks.DIRT, 7);
		path.setShown(false);
		WorldPaintEntry steps = layer.addEntry("Steps", Blocks.OAK_STAIRS, 2);
		Map<Long, WorldPaintCell> changes = new HashMap<>();
		changes.put(new BlockPos(-100, -20, 300).asLong(), new WorldPaintCell(Blocks.STONE, path.getId()));
		changes.put(new BlockPos(7, 64, -7).asLong(), new WorldPaintCell(Blocks.COBBLESTONE_STAIRS, steps.getId()));
		layer.edit(changes);
		WorldPaintLayer back = WorldPaintLayer.parse(layer.serialize());
		check(back != null && back.size() == 2 && back.entries().size() == 2, "entries and cells survive the file");
		WorldPaintEntry read = back.entry(path.getId());
		check(read != null && read.getName().equals("Hub path north") && read.getBlocks().equals(List.of(Blocks.DIRT))
			&& read.getRadius() == 7 && !read.getShown(), "an entry keeps name, block, size and switch");
		WorldPaintCell cell = back.cellAt(new BlockPos(-100, -20, 300).asLong());
		check(cell != null && cell.getOriginal() == Blocks.STONE && cell.getEntry() == path.getId(), "negative coordinates and blocks survive");
		check(WorldPaintLayer.parse("nonsense") == null, "another file is refused");
		check(WorldPaintLayer.parse("GAPAINT 1\n@ 1 minecraft:not_a_block 4 true x\n") == null, "an unknown block refuses the file");
		check(WorldPaintLayer.parse("GAPAINT 1\n1 2 3\n") == null, "a cell before its blocks refuses the file");
		check(WorldPaintLayer.parse("GAPAINT 1\n= minecraft:stone 9\n") == null, "cells of a missing entry refuse the file");
	}

	private static void badFileIsKept() {
		try {
			Path dir = Files.createTempDirectory("worldpaint");
			Path file = dir.resolve("main_hub.paint");
			Files.writeString(file, "broken");
			check(WorldPaintStore.read(file) == null, "a broken file does not load");
			check(ClientJsonFile.isLoadFailed(file), "a broken file is latched so it is never overwritten");
			try (var list = Files.list(dir)) {
				check(list.anyMatch(path -> path.getFileName().toString().endsWith(".bak")), "a broken file is copied aside");
			}
			check(WorldPaintStore.read(dir.resolve("main_park.paint")) != null, "a missing file is an empty layer");
		} catch (IOException error) {
			check(false, "temporary files: " + error);
		}
	}

	private static void farTerrain() {
		geiler.addons.client.lod.IslandData island = new geiler.addons.client.lod.IslandData("main/hub");
		int stone = island.paletteId("minecraft:stone");
		int packed = geiler.addons.client.lod.ShellExtractor.pack(3, 5, 7, geiler.addons.client.lod.ShellExtractor.FACE_UP);
		geiler.addons.client.lod.ChunkRecord record = new geiler.addons.client.lod.ChunkRecord(
			-1, 2, 4, new long[1], new int[] {packed}, new int[] {stone}, new int[1]);
		WorldPaintLayer layer = new WorldPaintLayer();
		check(geiler.addons.client.lod.LodPaint.painted(record, island, layer, state -> 0) == record, "unpainted far chunks are not copied");
		int id = layer.addEntry("A", Blocks.GOLD_BLOCK, 4).getId();
		layer.edit(one(new BlockPos(-13, 69, 39), new WorldPaintCell(Blocks.STONE, id)));
		geiler.addons.client.lod.ChunkRecord painted = geiler.addons.client.lod.LodPaint.painted(record, island, layer, state -> 7);
		check(island.paletteName(painted.getStates()[0]).equals("minecraft:gold_block") && painted.getTints()[0] == 7,
			"far terrain shows the paint");
		check(record.getStates()[0] == stone, "the cached record keeps the server's block");
	}

	private static void mixinRegistered() {
		try {
			String mixin = Files.readString(Path.of("src", "client", "java", "geiler", "addons", "client", "mixin", "RenderSectionRegionPaintMixin.java"));
			String registry = Files.readString(Path.of("src", "client", "resources", "geileraddons.client.mixins.json"));
			check(mixin.contains("RenderSectionRegion.class") && mixin.contains("WorldPaintStore.apply("), "the chunk mesh reads through the paint");
			check(registry.contains("\"RenderSectionRegionPaintMixin\""), "the paint mixin is registered");
		} catch (IOException error) {
			check(false, "paint mixin sources readable: " + error);
		}
	}

	private static Map<Long, WorldPaintCell> one(BlockPos pos, WorldPaintCell cell) {
		Map<Long, WorldPaintCell> changes = new HashMap<>();
		changes.put(pos.asLong(), cell);
		return changes;
	}

	private static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError("WorldPaint: " + message);
	}
}
