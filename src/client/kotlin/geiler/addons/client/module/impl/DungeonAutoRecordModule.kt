package geiler.addons.client.module.impl

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import geiler.addons.client.dungeon.DungeonContextTracker
import geiler.addons.client.dungeon.DungeonGuideSegments
import geiler.addons.client.dungeon.DungeonGuideStore
import geiler.addons.client.dungeon.record.DungeonRunDraft
import geiler.addons.client.macros.record.RecordLines
import geiler.addons.client.macros.record.RecordingStore
import geiler.addons.client.module.Category
import geiler.addons.client.module.ColorSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleAction
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.utility.ChatNotice
import geiler.addons.client.utility.ModPaths
import geiler.addons.client.utility.SkyblockItems
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.HitResult
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

/**
 * Records your own boss fights (position, view, keys, slot, clicks and what they hit, phases, boss and terminal lines)
 * into local files, turns the last one into a Dungeon Guide draft and draws the path walked. It only reads client state;
 * nothing is sent anywhere and nothing in the game is changed. Format: `docs/dungeon-auto-record.md`.
 */
class DungeonAutoRecordModule private constructor(settings: Settings) : Module(
    "Dungeon Auto Record",
    "Records your boss fight locally from boss entry, drafts a Dungeon Guide route from the last run and shows the path " +
        "you walked. Nothing is sent anywhere. /ga dungeonrec draft|show|hide.",
    Category.F7,
    false,
    settings.pathColor,
    settings.draft,
    settings.show,
    settings.hide,
) {
    private class Settings {
        val pathColor = ColorSetting("Path Color", 85, 255, 255, 255)
        val draft = ModuleAction("Draft Route From Last Run", "Add Dungeon Guide steps for boss phases that have none.") { INSTANCE.draft() }
        val show = ModuleAction("Show Last Run Path", "Draw the path of the last recorded boss fight on its floor.") { INSTANCE.show() }
        val hide = ModuleAction("Hide Path", "Stop drawing the recorded path.") { INSTANCE.hide() }
    }

    private val pathColor = settings.pathColor
    private val diagnostics = moduleDiagnostics(Category.F7)
    private val reader = Executors.newSingleThreadExecutor { Thread(it, "geileraddons-dungeon-record").also { t -> t.isDaemon = true } }

    private var store: RecordingStore? = null
    private var startNanos = 0L
    private var ticks = 0L
    private var clicks = 0
    private var phase: String? = null
    /** The fight is over or could not be written; nothing starts again until the boss phase has ended. */
    private var done = false
    private var lastClick = ""
    private var lastClickTick = 0L

    private var path: List<List<DungeonRunDraft.Point>>? = null
    private var pathFloor = ""
    private var segmentsDrawn = 0

    private val dir: Path get() = ModPaths.dir().resolve("dungeon-recordings")

    override fun onEnable() {
        diagnostics.enable("limitMB=${MAX_BYTES / 1024 / 1024} keepRuns=$KEEP_RUNS localOnly=true")
    }

    override fun onDisable() {
        stop("disabled")
        path = null
        done = false
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        stop("world-changed")
        path = null
        phase = null
        done = false
    }

    override fun isActive(): Boolean = store != null

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val mc = Minecraft.getInstance()
        val boss = DungeonContextTracker.isBossPhase()
        if (!boss) {
            done = false
            stop("left-boss")
        } else if (store == null && !done && mc.player != null) {
            start()
        }
        val open = store
        val player = mc.player
        if (open != null && player != null) {
            ticks++
            val t = elapsed()
            val keys = player.input.keyPresses
            append(
                RecordLines.tick(
                    t, ticks, player.x, player.y, player.z, player.deltaMovement.x, player.deltaMovement.z,
                    RecordLines.keys(keys.forward(), keys.backward(), keys.left(), keys.right(), keys.jump(), keys.shift(), keys.sprint()),
                    player.inventory.selectedSlot, mc.options.keyAttack.isDown, null,
                ),
            )
            append(RecordLines.frame(t, player.yRot, player.xRot))
            if (ticks % FLUSH_TICKS == 0L) {
                try {
                    store?.flush()
                } catch (e: IOException) {
                    fail(e)
                }
            }
        }
        diagnostics.status { suppressed ->
            "recording=${store != null} boss=$boss phase=${phase ?: "none"} ticks=$ticks clicks=$clicks " +
                "bytes=${store?.bytes() ?: 0} pathShown=${path != null} segmentsDrawn=$segmentsDrawn suppressedEvents=$suppressed"
        }
    }

    fun onChatMessage(message: String) {
        if (!isEnabled()) return
        val floor = DungeonContextTracker.currentFloor() ?: return
        val own = Minecraft.getInstance().player?.gameProfile?.name ?: ""
        DungeonRunDraft.keptChat(message, own)?.let { append(RecordLines.event(elapsed(), "chat", it)) }
        val event = DungeonGuideSegments.fromChat(floor, message)
        if (event == null || event.independentCue) return
        phase = event.segmentId
        append(RecordLines.event(elapsed(), "phase", event.segmentId))
        if (event.segmentId == "COMPLETE" && store != null) {
            done = true
            stop("complete")
        }
    }

    /** From the head of the vanilla attack and use actions; records what the crosshair is on. */
    fun onClick(attack: Boolean) {
        if (store == null) return
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        val level = mc.level ?: return
        val hit = mc.hitResult
        val block = (hit as? BlockHitResult)?.takeIf { it.type == HitResult.Type.BLOCK }?.blockPos
        val id = if (block != null) {
            BuiltInRegistries.BLOCK.getKey(level.getBlockState(block).block).path
        } else {
            (hit as? EntityHitResult)?.entity?.let { BuiltInRegistries.ENTITY_TYPE.getKey(it.type).path }
        }
        val item = SkyblockItems.readTag(player.mainHandItem)?.let(SkyblockItems::skyBlockId) ?: ""
        val info = DungeonRunDraft.clickInfo(attack, block?.x, block?.y, block?.z, id, item)
        // A held use key repeats every few ticks; one line per press on the same thing is enough.
        val repeat = info == lastClick && ticks - lastClickTick <= REPEAT_TICKS
        lastClick = info
        lastClickTick = ticks
        if (repeat) return
        clicks++
        append(RecordLines.event(elapsed(), "click", info))
    }

    private fun elapsed(): Long = (System.nanoTime() - startNanos) / 1_000_000L

    private fun start() {
        val floor = DungeonContextTracker.currentFloor()?.displayName() ?: return
        try {
            Files.createDirectories(dir)
            for (name in DungeonRunDraft.sessionsToDelete(fileNames(), KEEP_RUNS - 1)) Files.deleteIfExists(dir.resolve(name))
            val session = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + "-" + floor
            store = RecordingStore(dir, session, MAX_BYTES, RecordLines.event(0L, "meta", DungeonRunDraft.header(floor)))
            startNanos = System.nanoTime()
            ticks = 0L
            clicks = 0
            lastClick = ""
            append(RecordLines.event(0L, "phase", phase ?: "BOSS_ENTRY"))
            diagnostics.event("RECORD_START floor=$floor phase=${phase ?: "BOSS_ENTRY"}")
            ChatNotice.send("Recording the $floor boss fight.")
        } catch (e: IOException) {
            fail(e)
        }
    }

    private fun stop(reason: String) {
        val open = store ?: return
        store = null
        try {
            open.append(RecordLines.event(elapsed(), "stop", reason))
            open.close()
        } catch (e: IOException) {
            diagnostics.event("RECORD_CLOSE_FAILED type=${e.javaClass.simpleName}")
        }
        diagnostics.event("RECORD_STOP reason=$reason ticks=$ticks clicks=$clicks")
        ChatNotice.send("Boss fight saved. /ga dungeonrec draft or show.")
    }

    private fun append(line: String) {
        try {
            store?.append(line)
        } catch (e: IOException) {
            fail(e)
        }
    }

    private fun fail(e: IOException) {
        try {
            store?.close()
        } catch (_: IOException) {
            // The write failure is the one reported.
        }
        store = null
        done = true
        diagnostics.event("RECORD_FAILED type=${e.javaClass.simpleName}")
        ChatNotice.send("Could not write the dungeon recording.")
    }

    private fun fileNames(): List<String> =
        if (!Files.isDirectory(dir)) emptyList() else Files.list(dir).use { files -> files.map { it.fileName.toString() }.toList() }

    /** Reads the newest run off the client thread and hands it back on it. */
    private fun withLatestRun(use: (DungeonRunDraft.Run) -> Unit) {
        if (store != null) {
            ChatNotice.send("Wait for the recording to end first.")
            return
        }
        reader.execute {
            val run = try {
                DungeonRunDraft.parse(DungeonRunDraft.latestSession(fileNames()).flatMap { Files.readAllLines(dir.resolve(it)) })
            } catch (_: Exception) {
                null
            }
            Minecraft.getInstance().execute {
                if (run == null) {
                    diagnostics.event("LOAD result=none")
                    ChatNotice.send("No readable boss fight recording yet.")
                } else use(run)
            }
        }
    }

    fun draft() = withLatestRun { run ->
        val filled = DungeonGuideStore.all().filter { it.floor == run.floor }.map { it.phase }.toSet()
        val draft = DungeonRunDraft.nodes(run, filled)
        draft.nodes.forEach(DungeonGuideStore::add)
        diagnostics.event("DRAFT floor=${run.floor} added=${draft.nodes.size} skippedPhases=${draft.skippedPhases.size}")
        val skipped = if (draft.skippedPhases.isEmpty()) "" else " Left alone (already have steps): ${draft.skippedPhases.joinToString(", ")}."
        ChatNotice.send("Added ${draft.nodes.size} steps to the ${run.floor} Dungeon Guide route.$skipped")
    }

    fun show() {
        if (!isEnabled()) return ChatNotice.send("Turn Dungeon Auto Record on to show a path.")
        withLatestRun { run ->
            if (!isEnabled()) return@withLatestRun
            path = DungeonRunDraft.path(run)
            pathFloor = run.floor
            diagnostics.event("PATH floor=${run.floor} pieces=${path?.size}")
            ChatNotice.send("Showing the ${run.floor} path during that floor's boss fight.")
        }
    }

    fun hide() {
        path = null
        ChatNotice.send("Recorded path hidden.")
    }

    fun render(context: LevelRenderContext) {
        segmentsDrawn = 0
        val pieces = path ?: return
        if (!isEnabled() || !DungeonContextTracker.isBossPhase() || DungeonContextTracker.currentFloor()?.displayName() != pathFloor) return
        val camera = Minecraft.getInstance().gameRenderer.mainCamera().position()
        val pose = context.poseStack()
        val buffers = WorldRenderBuffer.current()
        val color = pathColor.argb()
        for (piece in pieces) {
            for (i in 1 until piece.size) {
                val a = piece[i - 1]
                val b = piece[i]
                EspRenderer.renderLine(
                    pose, buffers,
                    a.x - camera.x, a.y + LIFT - camera.y, a.z - camera.z,
                    b.x - camera.x, b.y + LIFT - camera.y, b.z - camera.z,
                    color, 2.0f, false,
                )
                segmentsDrawn++
            }
        }
        if (segmentsDrawn > 0) GeilerAddonsRenderTypes.endBatches(buffers)
    }

    fun appendCommand(root: LiteralArgumentBuilder<FabricClientCommandSource>) {
        root.then(
            ClientCommands.literal("dungeonrec")
                .then(ClientCommands.literal("draft").executes { draft(); 1 })
                .then(ClientCommands.literal("show").executes { show(); 1 })
                .then(ClientCommands.literal("hide").executes { hide(); 1 }),
        )
    }

    companion object {
        private const val MAX_BYTES = 20L * 1024L * 1024L
        private const val KEEP_RUNS = 10
        private const val FLUSH_TICKS = 20L
        private const val REPEAT_TICKS = 5L
        private const val LIFT = 0.1

        @JvmField
        val INSTANCE = DungeonAutoRecordModule(Settings())
    }
}
