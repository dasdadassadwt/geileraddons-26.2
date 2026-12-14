package geiler.addons.client.worldpaint

import geiler.addons.client.config.ModConfig
import geiler.addons.client.farming.GardenProfileStore
import geiler.addons.client.gui.BlockPickerScreen
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.lod.IslandIdentityRules
import geiler.addons.client.lod.IslandKey
import geiler.addons.client.lod.IslandKeyRules
import geiler.addons.client.lod.IslandWorker
import geiler.addons.client.macros.area.PaintBrush
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleAction
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.Setting
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.module.TextSetting
import geiler.addons.client.scoreboard.ScoreboardSnapshotCapture
import geiler.addons.client.utility.ChatNotice
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.core.SectionPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.gizmos.Gizmos
import net.minecraft.resources.Identifier
import net.minecraft.world.level.block.Block
import net.minecraft.world.phys.Vec3

/**
 * Repaints ground blocks on screen only: the chunk mesher reads through [WorldPaintStore], while the world, collision
 * and everything sent to the server keep the real blocks.
 */
class WorldPaintModule private constructor(private val createAction: ModuleAction) : Module(
    "World Paint",
    "Repaints ground blocks on your screen only, per island. The server never sees it.",
    Category.VISUAL,
    createAction,
) {
    private constructor() : this(
        ModuleAction("New Paint Here", "Pick a block and add a paint for the island you are on.", Runnable { INSTANCE.createEntry() }),
    )

    /** The settings of one paint, kept so the menu edits the same objects from frame to frame. */
    private class View(val key: String, val id: Int, entry: WorldPaintEntry) {
        val name = TextSetting("Name", entry.name, 32)
        val shown = BooleanSetting("Show", entry.shown)
        val radius = NumberSetting("Brush Size", 1f, MAX_RADIUS.toFloat(), entry.radius.toFloat(), true)
        val masked = BooleanSetting("Mask: Only Replace Listed Blocks", entry.masked)
        var confirmDelete = false
    }

    private val views = HashMap<String, View>()
    private val diagnostics = moduleDiagnostics(Category.VISUAL)
    private var currentKey: String? = null
    private var currentReason = "unknown"

    /** The entry being painted with, on [currentKey]; null outside paint mode. */
    private var painting: Int? = null
    private var shapeHintShown = false
    private var ticks = 0

    override fun groups(): List<SettingGroup> = buildList {
        add(SettingGroup(null, createAction))
        for (key in WorldPaintStore.keys().sortedBy { it != currentKey }) {
            val layer = WorldPaintStore.layer(key) ?: continue
            add(
                SettingGroup(
                    islandLabel(key), null, key != currentKey, emptyList(),
                    layer.entries().map { group(key, it) }, false, "world-paint:$key",
                ),
            )
        }
    }

    private fun group(key: String, entry: WorldPaintEntry): SettingGroup {
        val view = views.getOrPut("$key#${entry.id}") { View(key, entry.id, entry) }
        val title = entry.name.ifBlank { "Paint ${entry.id}" }
        val rows = ArrayList<Setting>()
        rows.add(ModuleAction("Paint", "Close the menu and paint with these blocks.", Runnable { startPainting(view) }))
        rows.add(
            ModuleAction(
                "Add Or Swap Block", "One block per shape: picking the same shape swaps it, another shape is added.",
                Runnable { addBlock(view) },
            ),
        )
        for (block in entry.blocks) {
            val label = "${WorldPaintRules.shapeName(block)}: ${block.name.string}"
            rows.add(
                ModuleAction(
                    if (entry.blocks.size > 1) "$label  (click to remove)" else label,
                    "What blocks of this shape are painted with.", Runnable { removeBlock(view, block) },
                ),
            )
        }
        rows.add(view.masked)
        if (view.masked.value()) {
            rows.add(
                ModuleAction(
                    "Add Block To Mask", "Only listed blocks are replaced. With none listed, every fitting block is.",
                    Runnable { pickBlock { block -> changeBlocks(view) { it.allow(block) } } },
                ),
            )
            for (block in entry.mask) {
                rows.add(
                    ModuleAction(
                        "Replaces: ${block.name.string}  (click to remove)", "Remove from the mask.",
                        Runnable { changeBlocks(view) { it.disallow(block) } },
                    ),
                )
            }
        }
        rows.add(view.radius)
        rows.add(view.name)
        rows.add(ModuleAction(if (view.confirmDelete) "Click Again To Delete" else "Delete", Runnable { delete(view) }))
        return SettingGroup.switched(title, view.shown, *rows.toTypedArray()).keyed("world-paint:$key#${entry.id}")
    }

    private fun islandLabel(key: String): String {
        val part = key.split('/')
        val mode = part.getOrElse(1) { "" }
        val name = if (mode == "singleplayer") "Singleplayer" else Island.fromMode(mode).label()
        val alpha = if (part[0] == "alpha") " (Alpha)" else ""
        val slot = part.getOrNull(2)?.let { " - profile ${it.removePrefix("own_").take(4)}" }.orEmpty()
        return name + alpha + slot
    }

    private fun createEntry() {
        refreshIsland(Minecraft.getInstance())
        val key = currentKey ?: return ChatNotice.send(refusal())
        val layer = WorldPaintStore.layer(key) ?: return ChatNotice.send("This island's paint file does not load; a backup was kept.")
        if (layer.entries().size >= WorldPaintLayer.MAX_ENTRIES) return ChatNotice.send("This island already has ${WorldPaintLayer.MAX_ENTRIES} paints.")
        pickBlock { block ->
            layer.addEntry("Paint ${layer.entries().size + 1}", block, DEFAULT_RADIUS)
            WorldPaintStore.touched(key)
            if (!isEnabled()) switchOn()
            publish()
        }
    }

    private fun addBlock(view: View) = pickBlock { block -> changeBlocks(view) { it.put(block) } }

    private fun removeBlock(view: View, block: Block) = changeBlocks(view) { it.remove(block) }

    private fun changeBlocks(view: View, change: (WorldPaintEntry) -> Unit) {
        val layer = WorldPaintStore.loaded(view.key) ?: return
        change(layer.entry(view.id) ?: return)
        layer.publish()
        WorldPaintStore.touched(view.key)
        if (layer === WorldPaintStore.visible()) dirty(layer.sectionsOf(view.id))
    }

    private fun pickBlock(picked: (Block) -> Unit) {
        val client = Minecraft.getInstance()
        client.gui.setScreen(BlockPickerScreen(client.gui.screen()) { id ->
            val block = Identifier.tryParse(id)?.let { BuiltInRegistries.BLOCK.getValue(it) } ?: return@BlockPickerScreen
            if (WorldPaintRules.paintable(block)) picked(block) else ChatNotice.send("${block.name.string} cannot be used as paint.")
        })
    }

    private fun delete(view: View) {
        if (!view.confirmDelete) {
            view.confirmDelete = true
            return
        }
        val layer = WorldPaintStore.loaded(view.key) ?: return
        if (painting == view.id && currentKey == view.key) stopPainting()
        val touched = layer.removeEntry(view.id)
        views.remove("${view.key}#${view.id}")
        WorldPaintStore.touched(view.key)
        if (layer === WorldPaintStore.visible()) dirty(touched)
    }

    private fun startPainting(view: View) {
        val client = Minecraft.getInstance()
        refreshIsland(client)
        if (view.key != currentKey) return ChatNotice.send("Go to ${islandLabel(view.key)} to use this paint.")
        val entry = WorldPaintStore.loaded(view.key)?.entry(view.id) ?: return
        if (!isEnabled()) switchOn()
        PaintBrush.stop()
        view.shown.setValue(true)
        sync()
        painting = view.id
        shapeHintShown = false
        client.gui.setScreen(null)
        ChatNotice.send("Painting with ${entry.blocks.joinToString { it.name.string }} (brush size ${entry.radius}).")
        ChatNotice.send("Right click: paint. Sneak + right click: erase. Press Esc or open any menu to finish.")
        ChatNotice.send("Aim at a floor, wall or ceiling. Each block changes into this paint's block of the same shape.")
        if (entry.limit().isNotEmpty()) ChatNotice.send("Mask on: only replaces ${entry.limit().joinToString { it.name.string }}.")
        diagnostics.event("PAINT start island=${view.key} entry=${view.id}")
    }

    private fun stopPainting(say: Boolean = true) {
        val id = painting ?: return
        painting = null
        WorldPaintStore.saveAll()
        if (say) ChatNotice.send("Painting finished.")
        diagnostics.event("PAINT stop entry=$id cells=${WorldPaintStore.visible()?.size() ?: 0}")
    }

    /** `Minecraft.startUseItem` HEAD: true when the click was the brush's, so no use is ever sent to the server. */
    fun onUse(): Boolean {
        val id = painting ?: return false
        val client = Minecraft.getInstance()
        if (!client.isSameThread || client.gui.screen() != null) return false
        val player = client.player ?: return false
        val level = client.level ?: return false
        val key = currentKey ?: return false
        val layer = WorldPaintStore.visible() ?: return false
        val entry = layer.entry(id) ?: return false
        val hit = WorldPaintBrush.aim(client) ?: return true
        val centre = hit.blockPos
        val changes = HashMap<Long, WorldPaintCell?>()
        var ground = 0
        if (player.isShiftKeyDown) {
            WorldPaintBrush.forEachInDisc(centre, hit.direction, entry.radius) { pos -> if (layer.cellAt(pos.asLong()) != null) changes[pos.asLong()] = null }
        } else {
            val cells = WorldPaintBrush.surface(level, centre, hit.direction, entry.radius)
            ground = cells.size
            for (pos in cells) {
                val real = level.getBlockState(pos)
                if (entry.blockFor(real) != null) changes[pos.asLong()] = WorldPaintCell(real.block, entry.id)
            }
        }
        val touched = layer.edit(changes)
        if (touched.isNotEmpty()) {
            WorldPaintStore.touched(key)
            dirty(touched)
            diagnostics.event("STAMP at=${centre.x},${centre.y},${centre.z} ground=$ground changed=${changes.size} total=${layer.size()}")
        } else if (ground > 0 && changes.isEmpty() && !shapeHintShown) {
            shapeHintShown = true
            ChatNotice.send("Nothing here fits this paint: check its block shapes and mask.")
        }
        if (layer.size() >= WorldPaintLayer.MAX_CELLS) ChatNotice.send("This island's paint is full (${WorldPaintLayer.MAX_CELLS} blocks).")
        return true
    }

    /** Every client tick, on or off: menu edits are applied and saved either way. */
    fun tick() {
        sync()
        WorldPaintStore.tick()
        val client = Minecraft.getInstance()
        // Also with the module off while a menu is open, so the page unfolds the island you are on.
        if ((isEnabled() || client.gui.screen() != null) && ticks++ % ISLAND_CHECK_TICKS == 0) refreshIsland(client)
        if (!isEnabled()) return
        if (painting != null) {
            val screen = client.gui.screen()
            if (screen != null && screen !is ChatScreen) stopPainting() else drawRing(client)
        }
        diagnostics.advance()
        diagnostics.status { suppressed ->
            "island=${currentKey ?: "-"} reason=$currentReason cells=${WorldPaintStore.visible()?.size() ?: 0} " +
                "painting=${painting ?: "none"} sodium=${sodium()} suppressedEvents=$suppressed"
        }
    }

    /** Applies what the menu changed in the settings to the paints. */
    private fun sync() {
        for (view in views.values) {
            val layer = WorldPaintStore.loaded(view.key) ?: continue
            val entry = layer.entry(view.id) ?: continue
            val name = view.name.value()
            val radius = view.radius.intValue()
            val shown = view.shown.value()
            val masked = view.masked.value()
            if (entry.name == name && entry.radius == radius && entry.shown == shown && entry.masked == masked) continue
            val repaint = entry.shown != shown || entry.masked != masked
            entry.masked = masked
            entry.name = name
            entry.radius = radius
            entry.shown = shown
            WorldPaintStore.touched(view.key)
            if (!repaint) continue
            layer.publish()
            if (layer === WorldPaintStore.visible()) dirty(layer.sectionsOf(view.id))
        }
    }

    private fun refreshIsland(client: Minecraft) {
        val key: IslandKey?
        if (client.hasSingleplayerServer()) {
            key = IslandKey("local", "singleplayer", null)
            currentReason = "singleplayer"
        } else {
            val title = ScoreboardSnapshotCapture.sidebarText(client.level?.scoreboard).lineSequence().firstOrNull()
            val resolution = IslandKeyRules.resolve(
                client.currentServer?.ip, HypixelModApi.currentIsland().mode(), GardenProfileStore.profileId(),
                IslandIdentityRules.guestHint(title),
            )
            key = resolution.key
            currentReason = resolution.reason
        }
        val path = key?.path()
        if (path == currentKey) return
        stopPainting()
        currentKey = path
        diagnostics.event("ISLAND key=${path ?: "-"} reason=$currentReason")
        publish()
    }

    private fun refusal(): String = when (currentReason) {
        "guest" -> "Guest islands cannot be painted."
        "no-profile" -> "Your SkyBlock profile is not known yet. Switch islands once and try again."
        else -> "This place cannot be painted: it changes between visits, or you are not on a SkyBlock island."
    }

    /** Puts the current island's paint in front of the mesher and rebuilds what it covers. */
    private fun publish() {
        val before = WorldPaintStore.visible()
        val after = if (isEnabled()) currentKey?.let { WorldPaintStore.layer(it) } else null
        WorldPaintStore.show(currentKey, after)
        if (before === after) return
        before?.let { dirty(it.sections()) }
        after?.let { dirty(it.sections()) }
    }

    /** Only loaded chunks in render distance are rebuilt; the rest are built with the paint when they appear. */
    private fun dirty(sections: Set<Long>) {
        IslandWorker.repaint(sections)
        val level = Minecraft.getInstance().level ?: return
        for (key in sections) level.setSectionDirtyWithNeighbors(SectionPos.x(key), SectionPos.y(key), SectionPos.z(key))
    }

    private fun drawRing(client: Minecraft) {
        val id = painting ?: return
        val entry = WorldPaintStore.visible()?.entry(id) ?: return
        val hit = WorldPaintBrush.aim(client) ?: return
        val face = hit.direction
        val across = WorldPaintBrush.across(face.axis)
        val along = WorldPaintBrush.along(face.axis)
        // The middle of the ring: just off the face looked at.
        val middle = Vec3.atCenterOf(hit.blockPos).add(face.stepX * 0.6, face.stepY * 0.6, face.stepZ * 0.6)
        var previous: Vec3? = null
        for (i in 0..RING_STEPS) {
            val angle = i * 2.0 * Math.PI / RING_STEPS
            val at = middle
                .with(across, middle.get(across) + Math.cos(angle) * (entry.radius + 0.5))
                .with(along, middle.get(along) + Math.sin(angle) * (entry.radius + 0.5))
            previous?.let { Gizmos.line(it, at, RING_COLOR, 2.0f).setAlwaysOnTop() }
            previous = at
        }
    }

    private fun switchOn() {
        setEnabled(true)
        ModConfig.markDirty()
    }

    override fun onEnable() {
        diagnostics.enable("sodium=${sodium()}")
        // The island stays known: switching on from the Paint button must not look like an island change.
        ticks = 0
        publish()
    }

    override fun onDisable() {
        stopPainting(false)
        publish()
        WorldPaintStore.saveAll()
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        stopPainting(false)
        currentKey = null
        ticks = 0
        // The old level is gone: nothing to rebuild.
        WorldPaintStore.show(null, null)
        WorldPaintStore.saveAll()
    }

    private fun sodium(): Boolean = net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("sodium")

    override fun isActive(): Boolean = isEnabled() && !sodium()

    override fun inactiveReason(): String? = if (sodium()) "World Paint does not work with Sodium yet" else null

    companion object {
        const val MAX_RADIUS = 16
        private const val DEFAULT_RADIUS = 4
        private const val ISLAND_CHECK_TICKS = 10
        private const val RING_STEPS = 28
        private const val RING_COLOR = -1

        @JvmField
        val INSTANCE = WorldPaintModule()
    }
}
