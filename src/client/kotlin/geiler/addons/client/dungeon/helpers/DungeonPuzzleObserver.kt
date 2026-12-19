package geiler.addons.client.dungeon.helpers

import geiler.addons.client.dungeon.DungeonContextTracker
import geiler.addons.client.dungeon.DungeonFloor
import geiler.addons.client.dungeon.DungeonGridRules
import geiler.addons.client.dungeon.DungeonMapRoomDetector
import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.ClientChunks
import geiler.addons.client.utility.DurationText
import java.util.ArrayDeque
import java.util.ArrayList
import java.util.Arrays
import java.util.HashMap
import java.util.HashSet
import java.util.LinkedHashMap
import java.util.LinkedHashSet
import java.util.Locale
import java.util.regex.Matcher
import java.util.regex.Pattern
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.decoration.ItemFrame
import net.minecraft.world.item.DyeColor
import net.minecraft.world.item.Items
import net.minecraft.world.item.MapItem
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.entity.EntityTypeTest
import net.minecraft.world.level.saveddata.maps.MapId
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

/** Java-facing value and method boundary for the Kotlin puzzle observer core. */
class DungeonPuzzleObserver {

    internal data class WaterBoardProbe(val patternId: Int, val block: net.minecraft.world.level.block.Block, val relativePosition: BlockPos)
    internal data class WaterBoardLever(val id: String, val label: String, val relativePosition: BlockPos)
    internal data class WaterBoardScan(
        val detection: DungeonWaterBoardRules.Detection?,
        val leverPositions: Map<String, BlockPos>,
        val signatureFallback: Boolean,
        val rejectionReason: String?,
    )
    internal data class CreeperBeamsSnapshot(
        val detection: DungeonCreeperBeamsRules.Detection,
        val trackingDetection: DungeonCreeperBeamsRules.Detection?,
        val catalog: DungeonCreeperBeamsCatalog.CatalogResult?,
        val observations: List<DungeonCreeperBeamsRules.ObservedBlock>,
        val newlyResolvedRotation: Int?,
        /** Every endpoint block of the catalog was loaded when this scan ran. */
        val complete: Boolean = false,
    )
    internal data class WeirdosClaim(val correctChest: Boolean)
    internal data class Room(val floor: String, val signature: String, val cell: DungeonGridRules.Cell, val roomName: String?, val shape: String)
    internal data class AssistModuleObservation(val id: String, val health: Int)

    internal var roomSignature: String? = null
    internal var lastIceScanTick = Long.MIN_VALUE
    internal var lastBlazeScanTick = Long.MIN_VALUE
    internal var lastBoulderScanTick = Long.MIN_VALUE
    internal var lastWaterBoardScanTick = Long.MIN_VALUE
    internal var lastCreeperBeamsScanTick = Long.MIN_VALUE
    internal var ticTacToeRoomIdentity: String? = null
    internal var ticTacToeLevelIdentity: Any? = null
    internal val ticTacToeSuggestion = DungeonTicTacToeSuggestionHold<DungeonPuzzleObserver.WorldBlock>()
    internal var ticTacToeDiagnostic = "board=unknown;reason=not-scanned;pieces=0;X=0;O=0;turn=unknown;suggested=-"
    internal var waterBoardRoomIdentity: String? = null
    internal var waterBoardLevelIdentity: Any? = null
    internal var creeperBeamsRoomIdentity: String? = null
    internal var creeperBeamsLevelIdentity: Any? = null
    internal var creeperBeamsResolvedRotation: Int? = null
    /** First full solution of the room; later scans only mark pairs done so indices and colors never shift. */
    internal var creeperBeamsFrozenPairs: List<DungeonCreeperBeamsRules.Pair>? = null
    internal var boulderRoomIdentity: String? = null
    internal var boulderLevelIdentity: Any? = null
    internal var boulderDetection: DungeonBoulderRules.Detection? = null
    internal var boulderScanDiagnostic = "not-scanned"
    internal val boulderProgress = DungeonBoulderProgressTracker()
    internal var activeIceFillStrategy = DungeonPuzzleObserver.IceFillStrategy.EASY
    internal var iceRouteStrategy: DungeonPuzzleObserver.IceFillStrategy? = null
    internal var iceWorldRoute: List<IceFillRenderGeometry.Point> = emptyList()
    internal var iceScanComplete = false
    internal var iceLevelIdentity: Any? = null
    internal var iceRoomIdentity: String? = null
    internal var icePathBoard: Array<BooleanArray>? = null
    internal var icePathSilverfish: DungeonIcePathSolver.Cell? = null
    internal var icePathRoute: List<DungeonIcePathSolver.Cell> = emptyList()
    internal var icePathWorldRoute: List<DungeonIcePathSolver.Point> = emptyList()
    internal var icePathLevelIdentity: Any? = null
    internal var icePathRoomIdentity: String? = null
    internal var icePathScanDiagnostic = "not-scanned"
    internal var portalScanComplete = false
    internal var portalLevelIdentity: Any? = null
    internal var tpMazeCatalogDetection: DungeonTpMazeRules.Detection? = null
    internal var tpMazeIdentityText = "not-observed"
    internal var tpMazeConfirmedRoom: DungeonRoomIdentity.Snapshot? = null

    /** The identity line is formatted only when a diagnostic reads it; `currentRoom` runs per call, tick and frame (S10-03). */
    internal var tpMazeIdentityDiagnostic: String
        get() = tpMazeConfirmedRoom?.let { confirmedIdentityText(it) } ?: tpMazeIdentityText
        set(value) {
            tpMazeConfirmedRoom = null
            tpMazeIdentityText = value
        }

    internal fun confirmedIdentityText(room: DungeonRoomIdentity.Snapshot): String =
        "confirmed:cell=${room.cell().componentX},${room.cell().componentZ};" +
            "name=${boundedDiagnostic(room.roomName(), 40)};data=${if (room.roomData() == null) "missing" else "ready"};" +
            "shape=${room.geometry()?.shape() ?: "missing"}"
    internal var tpMazeTransformDiagnostic = "not-attempted"
    internal var tpMazeCatalogDiagnostic = "not-attempted"
    internal var tpMazeCorrectionDiagnostic = "none"
    internal val tpMazeVisitedPadIds = HashSet<Int>()
    internal val tpMazeViewCandidateIds = LinkedHashSet<Int>()
    internal var tpMazeCurrentPadId: Int? = null
    internal var tpMazeSuggestedPadId: Int? = null
    internal val quizTracker = DungeonQuizTracker()
    internal var quizVisualDiagnostic = "not-rendered"
    internal var quizChatStyleDiagnostic = "idle"
    internal val visualRoomCoreScanner = DungeonMapCoreScanner.SHARED
    internal var cachedBlazes: List<AssistModuleObservation> = emptyList()
    internal var cachedWaterBoardScan: WaterBoardScan? = null
    internal var waterBoardFallbackDiagnostic = "not-active"
    internal var waterBoardProgress: WaterBoardProgress? = null
    internal var cachedCreeperBeams: CreeperBeamsSnapshot? = null
    internal val weirdosStatements: MutableMap<String, String> = LinkedHashMap()
    internal val weirdosMarkers = DungeonWeirdosMarkerCache()
    internal var weirdosLevelIdentity: Any? = null

    /** Reads only the already-confirmed current puzzle room. */
    fun observe(client: Minecraft?, clientTick: Long, selection: String?, blazeRoomPosition: String?, waterBoardStrategy: String?, iceFillStrategy: DungeonPuzzleObserver.IceFillStrategy?, creeperBeamGuidanceEnabled: Boolean, enabledSolvers: Set<String>?): DungeonPuzzleObserver.Guidance? {
        activeIceFillStrategy = iceFillStrategy ?: DungeonPuzzleObserver.IceFillStrategy.EASY
        val allowed = enabledSolvers ?: emptySet()
        val automaticWaterBoard = selection == "AUTO" && allowed.contains("WATER_BOARD")
        waterBoardFallbackDiagnostic = if (automaticWaterBoard) "source=signature-fallback;state=not-attempted" else "not-active"
        if (!allowed.contains("QUIZ")) {
            quizTracker.reset()
            quizVisualDiagnostic = "solver=disabled"
        }
        val room = currentRoom(client)
        if (room == null) {
            if (automaticWaterBoard) rejectWaterBoardFallback(boundedDiagnostic(tpMazeIdentityDiagnostic, 64))
            clearIcePathRoute("room-unconfirmed")
            clearTicTacToe("room-unconfirmed")
            return null
        }
        ensureRoom(room)
        ensurePortalLevel(client?.level)
        if (!allowed.contains("TIC_TAC_TOE") || room.roomName != "Tic Tac Toe" ||
            (selection != "AUTO" && selection != "TIC_TAC_TOE")) {
            clearTicTacToe(if (!allowed.contains("TIC_TAC_TOE")) "solver-disabled" else "inactive")
        }
        if (!allowed.contains("ICE_PATH") || room.roomName != "Ice Path")
            clearIcePathRoute(if (!allowed.contains("ICE_PATH")) "solver-disabled" else "different-room")
        val observeCreeperBeams = selection == "CREEPER_BEAMS" && allowed.contains("CREEPER_BEAMS") && creeperBeamGuidanceEnabled ||
            (selection == "AUTO" && allowed.contains("CREEPER_BEAMS") && creeperBeamGuidanceEnabled &&
                DungeonCreeperBeamsRules.isCreeperBeamsRoom(room.roomName))
        if (!observeCreeperBeams) clearCreeperBeamsObservation()

        if (selection == "ICE_FILL" && allowed.contains("ICE_FILL"))
            return orFallback(observeIceFill(client, clientTick, room, true, activeIceFillStrategy), "Ice Fill",
                "The exact Ice Fill room and one loaded catalog pattern are required.")
        if (selection == "ICE_PATH" && allowed.contains("ICE_PATH")) return observeIcePath(client, clientTick, room)
        if (selection == "TP_MAZE" && allowed.contains("TP_MAZE"))
            return orFallback(observeTpMaze(client, clientTick, room, false), "TP Maze",
                "The exact Teleport Maze room and a unique loaded catalog orientation are required.")
        if (selection == "BLAZE" && allowed.contains("BLAZE"))
            return orFallback(observeBlazes(client, clientTick, room, blazeRoomPosition), "Blaze",
                "No confirmed Blaze target is available; wait for a complete room scan and a resolved health label.")
        if (selection == "THREE_WEIRDOS" && allowed.contains("THREE_WEIRDOS"))
            return orFallback(observeWeirdos(), "Three Weirdos", "Waiting for explicit clue chat from three confirmed room NPCs.")
        if (selection == "QUIZ" && allowed.contains("QUIZ"))
            return orFallback(observeQuiz(client), "Quiz", "Waiting for an Oruo question in the detected Puzzle room.")
        if (selection == "WATER_BOARD" && allowed.contains("WATER_BOARD"))
            return observeWaterBoard(client, clientTick, room, waterBoardStrategy)
        if (selection == "CREEPER_BEAMS" && allowed.contains("CREEPER_BEAMS"))
            return observeCreeperBeams(client, clientTick, room)
        if (selection == "BOULDER" && allowed.contains("BOULDER"))
            return orFallback(observeBoulder(client, clientTick, room), "Boulder", "The exact Boulder room and a unique loaded signature are required.")
        if (selection == "TIC_TAC_TOE" && allowed.contains("TIC_TAC_TOE") && room.roomName == "Tic Tac Toe")
            return observeTicTacToe(client, room)
        if (selection != "AUTO") return null

        val autoMode = DungeonPuzzleAutoSelectionRules.selectedMode(room.roomName, creeperBeamGuidanceEnabled)
        if (autoMode == null) {
            if (allowed.contains("TP_MAZE")) {
                val maze = observeTpMaze(client, clientTick, room, false)
                if (tpMazeCatalogDetection?.known() == true) return maze
            }
            if (allowed.contains("THREE_WEIRDOS") && weirdosStatements.isNotEmpty()) return observeWeirdos()
            if (allowed.contains("WATER_BOARD")) {
                if (!room.roomName.isNullOrBlank()) {
                    rejectWaterBoardFallback("room-name-present")
                } else if (room.shape != "1x1") {
                    rejectWaterBoardFallback("footprint-not-1x1")
                } else {
                    waterBoardFallbackDiagnostic = "source=signature-fallback;state=checking;reason=awaiting-signature"
                    val waterBoard = observeWaterBoard(client, clientTick, room, waterBoardStrategy, true)
                    if (waterBoard != null) return waterBoard
                }
            }
            return null
        }
        if (!allowed.contains(autoMode)) return null
        return when (autoMode) {
            "WATER_BOARD" -> observeWaterBoard(client, clientTick, room, waterBoardStrategy)
            "TP_MAZE" -> orFallback(observeTpMaze(client, clientTick, room, false), "TP Maze",
                "The exact Teleport Maze room and a unique loaded catalog orientation are required.")
            "ICE_FILL" -> orFallback(observeIceFill(client, clientTick, room, true, activeIceFillStrategy), "Ice Fill",
                "The exact Ice Fill room and one loaded catalog pattern are required.")
            "ICE_PATH" -> observeIcePath(client, clientTick, room)
            "BLAZE" -> orFallback(observeBlazes(client, clientTick, room, blazeRoomPosition), "Blaze",
                "No confirmed Blaze target is available; wait for a complete room scan and a resolved health label.")
            "CREEPER_BEAMS" -> observeCreeperBeams(client, clientTick, room)
            "THREE_WEIRDOS" -> orFallback(observeWeirdos(), "Three Weirdos", "Waiting for explicit clue chat from three confirmed room NPCs.")
            "QUIZ" -> orFallback(observeQuiz(client), "Quiz", "Waiting for an Oruo question in the detected Puzzle room.")
            "BOULDER" -> orFallback(observeBoulder(client, clientTick, room), "Boulder",
                "The exact Boulder room and a unique loaded signature are required.")
            "TIC_TAC_TOE" -> observeTicTacToe(client, room)
            else -> null
        }
    }

    /** Captures a clue only when its explicit speaker is a loaded, non-player entity in this room; applies only the enabled solvers. */
    fun onChat(client: Minecraft?, rawMessage: String?, weirdosEnabled: Boolean, quizEnabled: Boolean): Boolean {
        if (client == null || !client.isSameThread || client.player == null || client.level == null || rawMessage == null) return false
        val level = client.level ?: return false
        if (!DungeonContextTracker.inDungeon()) {
            quizTracker.reset()
            quizVisualDiagnostic = "dungeon=inactive"
            return false
        }
        val room = currentRoom(client)
        if (!quizEnabled) {
            quizTracker.reset()
            quizVisualDiagnostic = "solver=disabled"
            quizChatStyleDiagnostic = "disabled"
        } else if (DungeonQuizRules.isOruoFinalAnswer(rawMessage)) {
            quizTracker.reset()
            quizVisualDiagnostic = "final-answer"
            quizChatStyleDiagnostic = "cleared"
        } else {
            val inQuizRoom = room?.roomName == "Quiz"
            quizTracker.onChat(rawMessage, true, inQuizRoom)
            val option = quizTracker.confirmedOption()
            if (option != null) quizChatStyleDiagnostic = "pending-${quizOptionLabel(option.marker())}"
            quizVisualDiagnostic = when {
                room == null -> "room=unknown;observing-explicit"
                inQuizRoom -> "room=quiz;observing"
                else -> "room=not-quiz;retained"
            }
        }
        if (!weirdosEnabled || room == null || room.roomName != "Three Weirdos") return false
        ensureRoom(room)
        ensureWeirdosLevel(level)
        weirdosMarkers.beginRoom(roomIdentity(room), level)
        val explicitSpeaker = explicitNpcSpeaker(rawMessage) ?: return false
        val npc = confirmedNpc(client, explicitSpeaker) ?: return false
        val canonicalSpeaker = entityName(npc)
        val clue = parseExplicitNpcClue(rawMessage, setOf(canonicalSpeaker)) ?: return false
        val statement = clue.statement() ?: return false
        weirdosStatements[canonicalSpeaker] = statement
        val claim = weirdosClaim(statement) ?: return false
        if (!ClientChunks.isLoaded(level, npc.blockPosition())) return false
        val identity = DungeonRoomIdentity.currentPuzzleRoom(client)
        val transform = sourceRoomTransform(client, identity)
        if (transform == null || !transform.resolved()) return false
        val clay = clayBlock(transform)
        val chest = sourceWeirdosChestPosition(npc, clay, transform.rotation())
        weirdosMarkers.put(roomIdentity(room), level, entityName(npc), chest.x, chest.y, chest.z, claim.correctChest)
        return claim.correctChest
    }

    fun visualSnapshot(client: Minecraft?): DungeonPuzzleObserver.PuzzleVisualSnapshot {
        if (client == null || !client.isSameThread) return DungeonPuzzleObserver.PuzzleVisualSnapshot.empty()
        if (client.player == null || client.level == null) {
            quizVisualDiagnostic = "world=unavailable"
            return DungeonPuzzleObserver.PuzzleVisualSnapshot.empty()
        }
        if (!DungeonContextTracker.inDungeon()) {
            quizVisualDiagnostic = "dungeon=inactive"
            return DungeonPuzzleObserver.PuzzleVisualSnapshot.empty()
        }
        val room = currentRoom(client)
        if (room == null) {
            quizVisualDiagnostic = "identity=" + boundedDiagnostic(tpMazeIdentityDiagnostic, 72)
            return DungeonPuzzleObserver.PuzzleVisualSnapshot.empty()
        }
        ensureRoom(room)
        ensureWeirdosLevel(client.level)
        weirdosMarkers.beginRoom(roomIdentity(room), client.level)
        val roomIdentity = DungeonRoomIdentity.currentPuzzleRoom(client) ?: return DungeonPuzzleObserver.PuzzleVisualSnapshot.empty()
        return DungeonPuzzleObserver.PuzzleVisualSnapshot.of(
            waterBoardVisual(client, room), creeperPairVisuals(client, room), weirdosVisuals(client, room, roomIdentity), quizVisuals(client, room),
        )
    }

    fun currentPuzzleRoomDisplayName(client: Minecraft?): String? {
        if (client == null || !client.isSameThread || client.player == null || client.level == null || !DungeonContextTracker.inDungeon()) return null
        val room = currentRoom(client) ?: return null
        if (DungeonPuzzleAutoSelectionRules.selectedMode(room.roomName, true) != null) return room.roomName
        return if (tpMazeCatalogDetection?.known() == true && roomIdentity(room) == roomSignature) "Teleport Maze" else null
    }

    fun currentPuzzleRoomIdentity(client: Minecraft?): String? {
        if (client == null || !client.isSameThread || client.player == null || client.level == null || !DungeonContextTracker.inDungeon()) return null
        val room = currentRoom(client) ?: return null
        if (DungeonPuzzleAutoSelectionRules.selectedMode(room.roomName, true) == null) return null
        return "${room.floor}|${room.signature}|${room.cell.componentX},${room.cell.componentZ}|${room.roomName}"
    }

    fun currentPuzzleRoomMapIdentity(client: Minecraft?): String? {
        if (client == null || !client.isSameThread || client.player == null || client.level == null || !DungeonContextTracker.inDungeon()) return null
        val room = DungeonRoomIdentity.currentPuzzleRoom(client)
        return if (room == null) null else DungeonRoomIdentity.mapIdentity(room.floor(), room.mapSignature(), room.cell())
    }

    fun tpMazeDiagnosticSummary(client: Minecraft?): String {
        if (client == null || !client.isSameThread) return "thread=unavailable"
        if (client.player == null || client.level == null) return "world=unavailable"
        if (!DungeonContextTracker.inDungeon()) return "dungeon=inactive"
        val room = currentRoom(client)
        if (room == null) return boundedDiagnostic("identity=$tpMazeIdentityDiagnostic; maze-state=not-current; correction=$tpMazeCorrectionDiagnostic", 220)
        if (roomIdentity(room) != roomSignature) return boundedDiagnostic("identity=$tpMazeIdentityDiagnostic; maze-state=not-scanned", 220)
        val detection = when {
            tpMazeCatalogDetection == null -> "unscanned"
            tpMazeCatalogDetection!!.known() -> "ready:r${tpMazeCatalogDetection!!.rotation()}:pads${tpMazeCatalogDetection!!.pads().size}"
            else -> "unknown:${tpMazeCatalogDetection!!.unknownReason()}"
        }
        val padCount = tpMazeCatalogDetection?.pads()?.size ?: 0
        val summary = "identity=$tpMazeIdentityDiagnostic transform=$tpMazeTransformDiagnostic catalog=$tpMazeCatalogDiagnostic " +
            "detection=$detection pads=$padCount current=${valueOrDash(tpMazeCurrentPadId)} visited=${tpMazeVisitedPadIds.size} " +
            "candidates=${tpMazeViewCandidateIds.size} next=${valueOrDash(tpMazeSuggestedPadId)} correction=$tpMazeCorrectionDiagnostic"
        return boundedDiagnostic(summary, 320)
    }

    fun ticTacToeVisualTargets(client: Minecraft?): DungeonPuzzleObserver.TicTacToeVisualTargets {
        if (client == null || !client.isSameThread || client.player == null || client.level == null || !DungeonContextTracker.inDungeon() ||
            !DungeonContextTracker.isMobEspPhase()) return DungeonPuzzleObserver.TicTacToeVisualTargets.empty()
        val room = currentRoom(client)
        if (room == null || room.roomName != "Tic Tac Toe" || client.level !== ticTacToeLevelIdentity || roomIdentity(room) != ticTacToeRoomIdentity)
            return DungeonPuzzleObserver.TicTacToeVisualTargets.empty()
        return DungeonPuzzleObserver.TicTacToeVisualTargets(ticTacToeSuggestion.current())
    }

    fun ticTacToeDiagnosticSummary(): String = boundedDiagnostic(ticTacToeDiagnostic, 240)

    fun tickQuizTimer(observedServerGameTime: Long) { quizTracker.onServerGameTime(observedServerGameTime) }

    fun quizTimerSnapshot(): DungeonPuzzleObserver.QuizTimerSnapshot =
        DungeonPuzzleObserver.QuizTimerSnapshot.of(quizTracker.timerTicks(), quizTracker.timerMaximumTicks(), quizTracker.timerStage())

    fun quizDiagnosticSummary(): String {
        val option = quizTracker.confirmedOption()
        val optionLabel = when (option?.marker()) {
            "ⓐ" -> "A"
            "ⓑ" -> "B"
            "ⓒ" -> "C"
            null -> "none"
            else -> "unknown"
        }
        val unmatched = quizTracker.unmatchedQuestion()
        val questionLabel = when {
            quizTracker.question() != null -> "known"
            unmatched != null -> "unmatched[$unmatched]"
            else -> "unknown"
        }
        val summary = "stage=${quizTracker.timerStage()};question=$questionLabel;" +
            "acceptedAnswers=${quizTracker.acceptedAnswers().size};option=$optionLabel;chatStyle=$quizChatStyleDiagnostic;" +
            "visual=$quizVisualDiagnostic"
        return boundedDiagnostic(summary, 220)
    }

    fun styleQuizChatOption(component: Component?): Component? {
        val option = quizTracker.confirmedOption() ?: return component
        val styled = DungeonQuizChatStyler.apply(component, option.marker(), option.answer())
        quizChatStyleDiagnostic = if (styled !== component) "applied-${quizOptionLabel(option.marker())}"
            else "message-mismatch-${quizOptionLabel(option.marker())}"
        return styled
    }

    fun boulderDiagnosticSummary(): String = boundedDiagnostic(boulderScanDiagnostic, 180)

    internal var waterFlowDiagnostic = "segments=0;preview=none"

    fun waterBoardDiagnosticSummary(): String = boundedDiagnostic(waterBoardStateSummary() + ";flow=" + waterFlowDiagnostic, 220)

    fun sourceRoomRelativePosition(client: Minecraft?, worldPosition: BlockPos?): BlockPos? {
        if (client == null || worldPosition == null || !client.isSameThread || client.level == null) return null
        val room = DungeonRoomIdentity.currentPuzzleRoom(client)
        val transform = sourceRoomTransform(client, room)
        if (transform == null || !transform.resolved()) return null
        val clay = clayBlock(transform)
        val relative = DungeonRoomRotationLogic.rotateToNorth(transform.rotation(), worldPosition.x - clay.x, worldPosition.z - clay.z)
        return BlockPos(relative[0], worldPosition.y, relative[1])
    }

    /** Toggle blocks of each lever; [WATER_BOARD_INITIAL] says where each one starts on each board pattern. */
    internal val waterBoardLeverBlocks: Map<String, net.minecraft.world.level.block.Block> = mapOf(
        "coal_block" to Blocks.COAL_BLOCK, "gold_block" to Blocks.GOLD_BLOCK, "quartz_block" to Blocks.QUARTZ_BLOCK,
        "diamond_block" to Blocks.DIAMOND_BLOCK, "emerald_block" to Blocks.EMERALD_BLOCK, "hardened_clay" to Blocks.TERRACOTTA,
    )

    fun reset() { resetRoom(null) }

    /** Clears one solver's local observation without discarding state owned by the other solvers. */
    fun resetSolver(solverId: String?) {
        when (solverId ?: "") {
            "WATER_BOARD" -> {
                lastWaterBoardScanTick = Long.MIN_VALUE
                waterBoardRoomIdentity = null
                waterBoardLevelIdentity = null
                cachedWaterBoardScan = null
                waterBoardProgress = null
                waterBoardFallbackDiagnostic = "not-active"
            }
            "TP_MAZE" -> {
                portalLevelIdentity = null
                portalScanComplete = false
                tpMazeCatalogDetection = null
                tpMazeVisitedPadIds.clear()
                tpMazeViewCandidateIds.clear()
                tpMazeCurrentPadId = null
                tpMazeSuggestedPadId = null
            }
            "ICE_FILL" -> {
                lastIceScanTick = Long.MIN_VALUE
                clearIceRoute()
            }
            "ICE_PATH" -> clearIcePathRoute("reset")
            "BLAZE" -> {
                lastBlazeScanTick = Long.MIN_VALUE
                cachedBlazes = emptyList()
            }
            "CREEPER_BEAMS" -> clearCreeperBeamsObservation()
            "THREE_WEIRDOS" -> {
                weirdosStatements.clear()
                weirdosMarkers.clear()
            }
            "QUIZ" -> quizTracker.reset()
            "BOULDER" -> {
                lastBoulderScanTick = Long.MIN_VALUE
                boulderRoomIdentity = null
                boulderLevelIdentity = null
                boulderDetection = null
                boulderScanDiagnostic = "not-scanned"
                boulderProgress.clear()
            }
            "TIC_TAC_TOE" -> clearTicTacToe("reset")
        }
    }

    fun clearCreeperBeamEndpointConfirmation() { clearCreeperBeamsObservation() }

    fun isConfirmedCreeperBeamsEndpoint(client: Minecraft?, position: BlockPos?): Boolean {
        if (client == null || position == null || !client.isSameThread) return false
        if (client.player == null || client.level == null || !DungeonContextTracker.inDungeon()) {
            clearCreeperBeamsObservation()
            return false
        }
        val room = currentRoom(client)
        if (room == null || !DungeonCreeperBeamsRules.isCreeperBeamsRoom(room.roomName)) {
            clearCreeperBeamsObservation()
            return false
        }
        val currentIdentity = creeperBeamsRoomIdentity(room)
        val snapshot = cachedCreeperBeams
        if (currentIdentity != creeperBeamsRoomIdentity || creeperBeamsLevelIdentity !== client.level ||
            snapshot == null || !snapshot.detection.known()) return false
        val state = loadedState(client, position)
        if (state == null || (!state.`is`(Blocks.SEA_LANTERN) && !state.`is`(Blocks.PRISMARINE))) return false
        return DungeonCreeperBeamsRules.containsEndpoint(
            snapshot.detection, DungeonCreeperBeamsRules.WorldPosition(position.x, position.y, position.z),
        )
    }

    fun onCreeperBeamBlockUpdate(
        client: Minecraft?,
        position: BlockPos?,
        oldState: net.minecraft.world.level.block.state.BlockState?,
        newState: net.minecraft.world.level.block.state.BlockState?,
    ): Boolean {
        if (client == null || position == null || oldState == null || newState == null || !client.isSameThread ||
            client.player == null || client.level == null || !DungeonContextTracker.inDungeon()) return false
        val level = client.level ?: return false
        if (!knownBeamEndpoint(blockKind(oldState)) || !knownBeamEndpoint(blockKind(newState))) return false
        val room = currentRoom(client)
        if (room == null || !DungeonCreeperBeamsRules.isCreeperBeamsRoom(room.roomName)) return false
        ensureRoom(room)
        ensurePortalLevel(level)
        val cached = cachedCreeperBeams ?: return false
        val rotation = creeperBeamsResolvedRotation ?: return false
        lastCreeperBeamsScanTick = Long.MIN_VALUE
        cachedCreeperBeams = scanCreeperBeamsAtRotation(client, room, cached.catalog, rotation)
        lastCreeperBeamsScanTick = level.gameTime
        return true
    }

    fun observeTpMazeCorrection(
        client: Minecraft?,
        after: Vec3?,
        yaw: Float,
        pitch: Float,
        playerBoundsBefore: AABB?,
    ): Boolean {
        if (client == null || !client.isSameThread) return false
        if (client.player == null || client.level == null) {
            tpMazeCorrectionDiagnostic = "ignored:world-unavailable"
            return false
        }
        if (!DungeonContextTracker.inDungeon()) {
            tpMazeCorrectionDiagnostic = "ignored:dungeon-inactive"
            return false
        }
        if (after == null || !DungeonTpMazeRules.isTeleportLanding(DungeonTpMazeRules.Position(after.x, after.y, after.z))) {
            tpMazeCorrectionDiagnostic = "ignored:not-maze-landing"
            return false
        }
        val room = currentRoom(client)
        if (room == null) {
            tpMazeCorrectionDiagnostic = "ignored:room-unconfirmed"
            return false
        }
        ensureRoom(room)
        ensurePortalLevel(client.level)
        if (tpMazeCatalogDetection == null || !tpMazeCatalogDetection!!.known())
            observeTpMaze(client, client.level!!.gameTime, room, true)
        val detection = tpMazeCatalogDetection
        if (detection == null || !detection.known()) {
            tpMazeCorrectionDiagnostic = "ignored:maze-transform-unavailable"
            return false
        }
        if (!yaw.isFinite() || !pitch.isFinite()) {
            tpMazeCorrectionDiagnostic = "ignored:invalid-view-angle"
            return false
        }
        val correctionBounds = AABB.unitCubeFromLowerCorner(after).inflate(1.0, 0.0, 1.0)
        val occupiedBounds = playerBoundsBefore?.inflate(1.0, 0.0, 1.0)
        for (pad in detection.pads()) {
            val position = pad?.position ?: continue
            val padBounds = AABB(
                position.x.toDouble(), position.y.toDouble(), position.z.toDouble(),
                position.x + 1.0, position.y + 1.0, position.z + 1.0,
            )
            if (correctionBounds.intersects(padBounds) || (occupiedBounds != null && occupiedBounds.intersects(padBounds)))
                tpMazeVisitedPadIds.add(pad.id)
        }
        if (tpMazeViewCandidateIds.isEmpty())
            tpMazeViewCandidateIds.addAll(DungeonTpMazeRules.seedViewCandidates(detection.pads(), tpMazeViewCandidateIds))
        val occupiedPadIds = HashSet<Int>()
        val playerCandidateBounds = playerBoundsBefore?.inflate(0.5, 0.0, 0.5)
        if (playerCandidateBounds != null) for (pad in detection.pads()) {
            val position = pad?.position ?: continue
            if (playerCandidateBounds.intersects(
                    AABB(position.x - 0.5, position.y.toDouble(), position.z - 0.5,
                        position.x + 1.5, position.y + 1.0, position.z + 1.5),
                )) occupiedPadIds.add(pad.id)
        }
        tpMazeViewCandidateIds.retainAll(
            DungeonTpMazeRules.retainViewCandidates(
                detection.pads(), tpMazeViewCandidateIds, tpMazeVisitedPadIds, occupiedPadIds,
                DungeonTpMazeRules.Position(after.x, after.y, after.z), yaw, pitch, 32.0,
            ),
        )
        val currentId = tpMazePadAt(correctionBounds, detection.pads())
        if (currentId == null) {
            tpMazeCorrectionDiagnostic = "ignored:no-pad-at-landing"
            return false
        }
        tpMazeVisitedPadIds.add(currentId)
        tpMazeCurrentPadId = currentId
        val suggested = DungeonTpMazeRules.chooseNextPad(
            detection.pads(), currentId, tpMazeVisitedPadIds, tpMazeViewCandidateIds, yaw,
            DungeonTpMazeRules.Position(after.x, after.y, after.z),
        )
        tpMazeSuggestedPadId = suggested?.id()
        tpMazeCorrectionDiagnostic = "accepted:current=$currentId;visited=${tpMazeVisitedPadIds.size};" +
            "candidates=${tpMazeViewCandidateIds.size};next=${valueOrDash(tpMazeSuggestedPadId)}"
        return true
    }

    fun observeBoulderClick(client: Minecraft?, position: BlockPos?): Boolean {
        if (client == null || !client.isSameThread || client.player == null || client.level == null ||
            position == null || !DungeonContextTracker.isMobEspPhase()) return false
        val room = currentRoom(client)
        if (room == null || room.roomName != "Boulder" || roomIdentity(room) != boulderRoomIdentity ||
            boulderLevelIdentity !== client.level || boulderDetection?.known() != true) return false
        return boulderProgress.observeClick(DungeonBoulderRules.WorldPosition(position.x, position.y, position.z))
    }

    fun observeWaterBoardClick(client: Minecraft?, position: BlockPos?): Boolean {
        if (client == null || !client.isSameThread || client.player == null || client.level == null || position == null ||
            !DungeonContextTracker.inDungeon() || waterBoardProgress == null || waterBoardLevelIdentity !== client.level) return false
        val room = currentRoom(client)
        if (room == null || roomIdentity(room) != roomSignature) return false
        return waterBoardProgress!!.observeClick(position, client.level!!.gameTime)
    }

    fun boulderCurrentTarget(client: Minecraft?): DungeonBoulderRules.Target? {
        val targets = boulderTargets(client, false)
        return targets.firstOrNull()
    }

    fun boulderTargets(client: Minecraft?, showAll: Boolean): List<DungeonBoulderRules.Target> {
        if (client == null || !client.isSameThread || client.player == null || client.level == null || !DungeonContextTracker.inDungeon())
            return emptyList()
        val level = client.level ?: return emptyList()
        val room = currentRoom(client)
        if (room == null || room.roomName != "Boulder" || roomIdentity(room) != roomSignature ||
            roomIdentity(room) != boulderRoomIdentity || boulderLevelIdentity !== level || boulderDetection?.known() != true)
            return emptyList()
        // One target in an unloaded chunk must not hide the others (all solutions vanished after a click).
        val targets = boulderProgress.remainingTargets(showAll).filter { target ->
            val render = target.renderPosition()
            val click = target.clickPosition()
            render != null && click != null &&
                ClientChunks.isLoaded(level, BlockPos(render.x(), render.y(), render.z())) &&
                ClientChunks.isLoaded(level, BlockPos(click.x(), click.y(), click.z()))
        }
        return java.util.List.copyOf(targets)
    }

    fun tpMazeRenderSegments(
        client: Minecraft?,
        showObservedLinks: Boolean,
        showSuggestedTracer: Boolean,
        tracerStart: Vec3?,
    ): List<DungeonTpMazeRenderGeometry.Segment> {
        if (client == null || !client.isSameThread || client.player == null || client.level == null || client.gameRenderer == null ||
            !DungeonContextTracker.inDungeon()) return emptyList()
        val room = currentRoom(client)
        if (room == null || roomIdentity(room) != roomSignature || portalLevelIdentity !== client.level) return emptyList()
        val segments = ArrayList<DungeonTpMazeRenderGeometry.Segment>(1)
        val suggestedPadId = tpMazeSuggestedPadId
        val detection = tpMazeCatalogDetection
        if (showSuggestedTracer && suggestedPadId != null && detection != null) {
            val target = detection.pads().firstOrNull { it.id == suggestedPadId }
            if (target != null && tracerStart != null) {
                val position = target.position
                if (position == null) return emptyList()
                val hint = DungeonTpMazeRenderGeometry.cameraToPadTracer(
                    DungeonTpMazeRules.Position(tracerStart.x, tracerStart.y, tracerStart.z),
                    DungeonTpMazeRules.Position(position.x + 0.5, position.y + 0.8, position.z + 0.5),
                )
                if (hint != null) segments.add(hint)
            }
        }
        return java.util.List.copyOf(segments)
    }

    fun icePathDiagnosticSummary(): String = boundedDiagnostic(icePathScanDiagnostic, 220)

    fun icePathRenderPath(client: Minecraft?): DungeonPuzzleObserver.IcePathRenderPath {
        if (client == null || !client.isSameThread || client.player == null || client.level == null || !DungeonContextTracker.inDungeon() ||
            client.level !== icePathLevelIdentity || roomSignature == null || roomSignature != icePathRoomIdentity || icePathRoute.isEmpty())
            return DungeonPuzzleObserver.IcePathRenderPath.of(emptyList())
        return DungeonPuzzleObserver.IcePathRenderPath.of(icePathWorldRoute)
    }

    fun iceRenderPath(client: Minecraft?): DungeonPuzzleObserver.IceRenderPath {
        if (client == null || !client.isSameThread || client.player == null || client.level == null || !iceScanComplete ||
            client.level !== iceLevelIdentity || iceWorldRoute.isEmpty())
            return DungeonPuzzleObserver.IceRenderPath.of(emptyList(), 0)
        return DungeonPuzzleObserver.IceRenderPath.of(iceWorldRoute, 0)
    }

    fun tpMazePadVisuals(client: Minecraft?): List<DungeonPuzzleObserver.TpMazePadVisual> {
        if (client == null || !client.isSameThread || client.player == null || client.level == null || !DungeonContextTracker.inDungeon() ||
            !portalScanComplete || portalLevelIdentity !== client.level || tpMazeCatalogDetection?.known() != true) return emptyList()
        val room = currentRoom(client)
        val detection = tpMazeCatalogDetection
        if (room == null || roomIdentity(room) != roomSignature || detection == null || !detection.known()) return emptyList()
        val candidates = HashSet(tpMazeViewCandidateIds)
        candidates.removeAll(tpMazeVisitedPadIds)
        val remainingCandidates = candidates.size
        val visuals = ArrayList<DungeonPuzzleObserver.TpMazePadVisual>(detection.pads().size)
        for (pad in detection.pads()) {
            visuals.add(
                DungeonPuzzleObserver.TpMazePadVisual(
                    pad.id(), pad.position(), tpMazeVisitedPadIds.contains(pad.id()), candidates.contains(pad.id()), remainingCandidates,
                ),
            )
        }
        return if (visuals.size == DungeonTpMazeRules.PAD_COUNT) java.util.List.copyOf(visuals) else emptyList()
    }

    internal inner class WaterBoardProgress(
        private val identity: String,
        private val optimized: Boolean,
        private val detection: DungeonWaterBoardRules.Detection,
        route: List<DungeonWaterBoardCatalog.Click>,
        leverPositions: Map<String, BlockPos>,
        private val signatureFallback: Boolean,
        private val activeAtLock: Set<String>,
    ) {
        private val route = route.toList()
        private val leverPositions = leverPositions.toMap()
        private val recovery = DungeonWaterBoardRecovery(this.route, activeAtLock)
        private var waterStartedTick = Long.MIN_VALUE
        private var lastOutcome = "none"
        private var wrongClicks = 0

        fun identity(): String = identity
        fun optimized(): Boolean = optimized
        fun signatureFallback(): Boolean = signatureFallback
        fun leverPositions(): Map<String, BlockPos> = leverPositions
        fun rotation(): Int = detection.rotation()

        fun diagnosticSummary(): String = boundedDiagnostic(
            "source=${if (signatureFallback) "signature-fallback" else "room-catalog"}" +
                ";locked=true;strategy=${if (optimized) "optimized" else "standard"}" +
                ";rotation=${detection.rotation()};pattern=${detection.patternId()}" +
                ";slots=${detection.extendedSlots()};remaining=${pending().size}/${route.size}" +
                ";activeAtLock=${activeAtLock.size};undo=${recovery.undoLevers().joinToString("/")}" +
                ";wrong=$wrongClicks;last=$lastOutcome", 180,
        )

        fun observeClick(position: BlockPos?, tick: Long): Boolean {
            if (position == null) return false
            val leverId = leverPositions.entries.firstOrNull { it.value == position }?.key ?: return false
            val outcome = recovery.clicked(leverId)
            if (outcome == DungeonWaterBoardRecovery.Outcome.WRONG_NEEDS_UNDO) wrongClicks++
            lastOutcome = "${outcome.name.lowercase(Locale.ROOT)}:$leverId"
            if (leverId == "water" && waterStartedTick == Long.MIN_VALUE) waterStartedTick = tick
            return true
        }

        fun pending(): List<DungeonWaterBoardCatalog.Click> = recovery.pending()

        fun scheduleLabels(tick: Long): List<DungeonPuzzleObserver.WaterBoardLabel> {
            val labels = ArrayList<DungeonPuzzleObserver.WaterBoardLabel>()
            val stackOffsets = HashMap<String, Int>()
            val seen = HashMap<String, Int>()
            // A wrong lever is flipped back before anything else, so its label sits lowest.
            for (lever in recovery.undoLevers()) {
                val position = leverPositions[lever] ?: continue
                stackOffsets[lever] = 1
                labels.add(
                    DungeonPuzzleObserver.WaterBoardLabel(
                        DungeonPuzzleObserver.WorldBlock(position.x, position.y, position.z), "UNDO", 0xFFFF5555.toInt(),
                    ),
                )
            }
            for (click in route) {
                val lever = click.leverId ?: continue
                val stack = stackOffsets.getOrDefault(lever, 0)
                stackOffsets[lever] = stack + 1
                val occurrence = seen.getOrDefault(lever, 0)
                seen[lever] = occurrence + 1
                if (occurrence < recovery.clickCount(lever)) continue
                val position = leverPositions[lever] ?: continue
                val text: String
                val color: Int
                if (waterStartedTick == Long.MIN_VALUE) {
                    val clickNow = click.seconds == 0.0
                    text = formattedSeconds(click.seconds)
                    color = if (clickNow) 0xFF55FF55.toInt() else 0xFFFFAA00.toInt()
                } else {
                    val ticksRemaining = waterStartedTick + Math.round(click.seconds * 20.0) - tick
                    val clickNow = ticksRemaining <= 0
                    text = formattedSeconds(maxOf(0L, ticksRemaining) / 20.0)
                    color = if (clickNow) 0xFF55FF55.toInt() else 0xFFFFAA00.toInt()
                }
                labels.add(
                    DungeonPuzzleObserver.WaterBoardLabel(
                        DungeonPuzzleObserver.WorldBlock(position.x, position.y + stack, position.z), text, color,
                    ),
                )
            }
            return labels.toList()
        }

        fun guidance(tick: Long): DungeonPuzzleObserver.Guidance {
            val strategyName = if (optimized) "Optimized" else "Standard"
            val lines = ArrayList<String>()
            lines.add("$strategyName route · pattern ${detection.patternId() + 1} · slots ${detection.extendedSlots()}")
            val pending = pending()
            if (pending.isEmpty()) {
                lines.add("Route complete.")
                return DungeonPuzzleObserver.Guidance.of("Water Board", lines)
            }
            if (waterStartedTick == Long.MIN_VALUE) {
                val beforeFlow = pending.filter { it.seconds == 0.0 }
                val undo = recovery.undoLevers()
                if (beforeFlow.isEmpty()) lines.add("CLICK ME: Water lever")
                else beforeFlow.take(3).forEach {
                    val lever = it.leverId ?: "unknown"
                    lines.add("CLICK ME: ${leverLabel(lever)} lever" + if (lever in undo) " (undo the wrong click)" else "")
                }
                return DungeonPuzzleObserver.Guidance.of("Water Board", lines)
            }
            val next = pending.first()
            val elapsed = maxOf(0L, tick - waterStartedTick)
            val ticksRemaining = Math.round(next.seconds * 20.0) - elapsed
            if (ticksRemaining <= 0) lines.add("CLICK ME: ${leverLabel(next.leverId ?: "unknown")} lever")
            else lines.add(
                "Next: ${leverLabel(next.leverId ?: "unknown")} lever in ${String.format(Locale.ROOT, "%.1f", ticksRemaining / 20.0)}s.",
            )
            pending.drop(1).take(1).forEach { click ->
                val nextTicks = Math.round(click.seconds * 20.0) - elapsed
                lines.add(
                    "Next after: ${leverLabel(click.leverId ?: "unknown")} in " +
                        "${String.format(Locale.ROOT, "%.1f", maxOf(0L, nextTicks) / 20.0)}s.",
                )
            }
            return DungeonPuzzleObserver.Guidance.of("Water Board", lines)
        }

        private fun leverLabel(id: String): String = WATER_BOARD_LEVERS.firstOrNull { it.id == id }?.label ?: "unknown"

        private fun formattedSeconds(seconds: Double): String = DurationText.seconds(seconds)
    }

    enum class IceFillStrategy {
        EASY,
        HARD,
        ;

        companion object {
            @JvmStatic
            fun fromSetting(value: String?): IceFillStrategy =
                if (value?.equals("HARD", ignoreCase = true) == true) HARD else EASY
        }
    }

    enum class ScanStatus(private val idValue: String) {
        COMPLETE("complete"),
        INCOMPLETE("incomplete"),
        PARTIAL("partial"),
        ;

        fun id(): String = idValue
    }

    /** Normalizes the former record's compact constructor and retains its public accessor surface. */
    @ConsistentCopyVisibility
    data class Guidance private constructor(
        private val nameValue: String,
        private val linesValue: List<String>,
        private val scanStatusValue: ScanStatus,
        private val scanReasonValue: String,
    ) {
        fun name(): String = nameValue
        fun lines(): List<String> = linesValue
        fun scanStatus(): ScanStatus = scanStatusValue
        fun scanReason(): String = scanReasonValue

        companion object {
            @JvmStatic
            fun of(
                name: String?,
                lines: List<String>?,
                scanStatus: ScanStatus?,
                scanReason: String?,
            ): Guidance = Guidance(
                name ?: "Puzzle",
                immutableList(lines),
                scanStatus ?: ScanStatus.INCOMPLETE,
                scanReason ?: "No scan reason was provided.",
            )

            @JvmStatic
            fun of(name: String?, lines: List<String>?): Guidance =
                of(name, lines, ScanStatus.COMPLETE, "Confirmed observations produced puzzle guidance.")
        }
    }

    data class WorldBlock(private val xValue: Int, private val yValue: Int, private val zValue: Int) {
        fun x(): Int = xValue
        fun y(): Int = yValue
        fun z(): Int = zValue

        override fun toString(): String = recordText("WorldBlock", "x" to xValue, "y" to yValue, "z" to zValue)
    }

    data class TicTacToeVisualTargets(private val currentOValue: WorldBlock?) {
        fun currentO(): WorldBlock? = currentOValue

        override fun toString(): String = recordText("TicTacToeVisualTargets", "currentO" to currentOValue)

        companion object {
            @JvmStatic
            fun empty(): TicTacToeVisualTargets = TicTacToeVisualTargets(null)
        }
    }

    data class WaterBoardLabel(
        private val positionValue: WorldBlock?,
        private val textValue: String?,
        private val colorValue: Int,
    ) {
        fun position(): WorldBlock? = positionValue
        fun text(): String? = textValue
        fun color(): Int = colorValue

        override fun toString(): String = recordText(
            "WaterBoardLabel",
            "position" to positionValue,
            "text" to textValue,
            "color" to colorValue,
        )
    }

    /** One straight run of water between two board cells; [preview] lines assume the looked-at lever is flipped. */
    data class WaterFlowLine(
        private val fromValue: WorldBlock,
        private val toValue: WorldBlock,
        private val previewValue: Boolean,
    ) {
        fun from(): WorldBlock = fromValue
        fun to(): WorldBlock = toValue
        fun preview(): Boolean = previewValue

        override fun toString(): String =
            recordText("WaterFlowLine", "from" to fromValue, "to" to toValue, "preview" to previewValue)
    }

    @ConsistentCopyVisibility
    data class WaterBoardVisual private constructor(
        private val orderedUpcomingLeversValue: List<WorldBlock>,
        private val scheduleLabelsValue: List<WaterBoardLabel>,
        private val routeConfirmedValue: Boolean,
        private val flowLinesValue: List<WaterFlowLine>,
    ) {
        fun orderedUpcomingLevers(): List<WorldBlock> = orderedUpcomingLeversValue
        fun scheduleLabels(): List<WaterBoardLabel> = scheduleLabelsValue
        fun routeConfirmed(): Boolean = routeConfirmedValue
        fun flowLines(): List<WaterFlowLine> = flowLinesValue

        companion object {
            @JvmStatic
            fun of(
                orderedUpcomingLevers: List<WorldBlock>?,
                scheduleLabels: List<WaterBoardLabel>?,
                routeConfirmed: Boolean,
                flowLines: List<WaterFlowLine>?,
            ): WaterBoardVisual = WaterBoardVisual(
                immutableList(orderedUpcomingLevers),
                immutableList(scheduleLabels),
                routeConfirmed,
                immutableList(flowLines),
            )

            @JvmStatic
            fun of(
                orderedUpcomingLevers: List<WorldBlock>?,
                scheduleLabels: List<WaterBoardLabel>?,
                routeConfirmed: Boolean,
            ): WaterBoardVisual =
                of(orderedUpcomingLevers, scheduleLabels, routeConfirmed, null)

            @JvmStatic
            fun of(orderedUpcomingLevers: List<WorldBlock>?, routeConfirmed: Boolean): WaterBoardVisual =
                of(orderedUpcomingLevers, null, routeConfirmed, null)

            @JvmStatic
            fun empty(): WaterBoardVisual = of(emptyList(), emptyList(), false)
        }
    }

    data class CreeperPairVisual(
        private val firstValue: WorldBlock?,
        private val secondValue: WorldBlock?,
        private val progressedValue: Boolean,
        private val catalogIndexValue: Int,
    ) {
        fun first(): WorldBlock? = firstValue
        fun second(): WorldBlock? = secondValue
        fun progressed(): Boolean = progressedValue
        fun catalogIndex(): Int = catalogIndexValue

        override fun toString(): String = recordText(
            "CreeperPairVisual",
            "first" to firstValue,
            "second" to secondValue,
            "progressed" to progressedValue,
            "catalogIndex" to catalogIndexValue,
        )
    }

    @ConsistentCopyVisibility
    data class WeirdoNpcVisual private constructor(
        private val positionValue: WorldBlock?,
        private val nameValue: String,
        private val correctChestValue: Boolean,
    ) {
        fun position(): WorldBlock? = positionValue
        fun name(): String = nameValue
        fun correctChest(): Boolean = correctChestValue

        companion object {
            @JvmStatic
            fun of(
                position: WorldBlock?,
                name: String?,
                correctChest: Boolean,
            ): WeirdoNpcVisual = WeirdoNpcVisual(
                position,
                name ?: "",
                correctChest,
            )
        }
    }

    @ConsistentCopyVisibility
    data class QuizOptionVisual private constructor(
        private val markerValue: String,
        private val answerValue: String,
        private val positionValue: WorldBlock?,
        private val correctValue: Boolean,
    ) {
        fun marker(): String = markerValue
        fun answer(): String = answerValue
        fun position(): WorldBlock? = positionValue
        fun correct(): Boolean = correctValue

        companion object {
            @JvmStatic
            fun of(
                marker: String?,
                answer: String?,
                position: WorldBlock?,
                correct: Boolean,
            ): QuizOptionVisual = QuizOptionVisual(
                marker ?: "",
                answer ?: "",
                position,
                correct,
            )
        }
    }

    @ConsistentCopyVisibility
    data class QuizTimerSnapshot private constructor(
        private val remainingTicksValue: Int,
        private val maximumTicksValue: Int,
        private val stageValue: Int,
    ) {
        fun remainingTicks(): Int = remainingTicksValue
        fun maximumTicks(): Int = maximumTicksValue
        fun stage(): Int = stageValue

        companion object {
            @JvmStatic
            fun of(
                remainingTicks: Int,
                maximumTicks: Int,
                stage: Int,
            ): QuizTimerSnapshot = QuizTimerSnapshot(
                maxOf(0, remainingTicks),
                maxOf(0, maximumTicks),
                stage.coerceIn(0, 3),
            )
        }
    }

    @ConsistentCopyVisibility
    data class PuzzleVisualSnapshot private constructor(
        private val waterBoardValue: WaterBoardVisual,
        private val creeperPairsValue: List<CreeperPairVisual>,
        private val weirdosValue: List<WeirdoNpcVisual>,
        private val quizOptionsValue: List<QuizOptionVisual>,
    ) {
        fun waterBoard(): WaterBoardVisual = waterBoardValue
        fun creeperPairs(): List<CreeperPairVisual> = creeperPairsValue
        fun weirdos(): List<WeirdoNpcVisual> = weirdosValue
        fun quizOptions(): List<QuizOptionVisual> = quizOptionsValue

        companion object {
            @JvmStatic
            fun of(
                waterBoard: WaterBoardVisual?,
                creeperPairs: List<CreeperPairVisual>?,
                weirdos: List<WeirdoNpcVisual>?,
                quizOptions: List<QuizOptionVisual>?,
            ): PuzzleVisualSnapshot = PuzzleVisualSnapshot(
                waterBoard ?: WaterBoardVisual.empty(),
                immutableList(creeperPairs),
                immutableList(weirdos),
                immutableList(quizOptions),
            )

            @JvmStatic
            fun empty(): PuzzleVisualSnapshot = PuzzleVisualSnapshot(WaterBoardVisual.empty(), emptyList(), emptyList(), emptyList())
        }
    }

    @ConsistentCopyVisibility
    data class IceRenderPath private constructor(
        private val pointsValue: List<IceFillRenderGeometry.Point>,
        private val progressValue: Int,
    ) {
        fun points(): List<IceFillRenderGeometry.Point> = pointsValue
        fun progress(): Int = progressValue

        companion object {
            @JvmStatic
            fun of(
                points: List<IceFillRenderGeometry.Point>?,
                progress: Int,
            ): IceRenderPath = IceRenderPath(
                immutableList(points),
                maxOf(0, progress),
            )
        }
    }

    @ConsistentCopyVisibility
    data class IcePathRenderPath private constructor(
        private val pointsValue: List<DungeonIcePathSolver.Point>,
    ) {
        fun points(): List<DungeonIcePathSolver.Point> = pointsValue

        companion object {
            @JvmStatic
            fun of(
                points: List<DungeonIcePathSolver.Point>?,
            ): IcePathRenderPath = IcePathRenderPath(
                immutableList(points),
            )
        }
    }

    @ConsistentCopyVisibility
    data class IcePlan private constructor(
        private val routeValue: List<DungeonPuzzleLogic.Cell>,
        private val reasonValue: String,
    ) {
        fun route(): List<DungeonPuzzleLogic.Cell> = routeValue
        fun reason(): String = reasonValue

        companion object {
            @JvmStatic
            fun of(
                route: List<DungeonPuzzleLogic.Cell>?,
                reason: String?,
            ): IcePlan = IcePlan(
                immutableList(route),
                reason ?: "",
            )
        }
    }

    data class ClueLine(private val speakerValue: String?, private val statementValue: String?) {
        fun speaker(): String? = speakerValue
        fun statement(): String? = statementValue

        override fun toString(): String = recordText("ClueLine", "speaker" to speakerValue, "statement" to statementValue)
    }

    data class TpMazePadVisual(
        private val idValue: Int,
        private val positionValue: DungeonTpMazeRules.WorldPosition?,
        private val visitedValue: Boolean,
        private val candidateValue: Boolean,
        private val remainingCandidatesValue: Int,
    ) {
        fun id(): Int = idValue
        fun position(): DungeonTpMazeRules.WorldPosition? = positionValue
        fun visited(): Boolean = visitedValue
        fun candidate(): Boolean = candidateValue
        fun remainingCandidates(): Int = remainingCandidatesValue

        override fun toString(): String = recordText(
            "TpMazePadVisual",
            "id" to idValue,
            "position" to positionValue,
            "visited" to visitedValue,
            "candidate" to candidateValue,
            "remainingCandidates" to remainingCandidatesValue,
        )
    }

    companion object {
        @JvmStatic
        fun parseExplicitNpcClue(rawMessage: String?, confirmedNpcNames: Set<String?>?): ClueLine? {
            val clue = parseNpcClue(rawMessage, confirmedNpcNames)
                ?: return null
            return ClueLine(clue.speaker, clue.statement)
        }

        @JvmStatic
        fun planIceFill(
            observedCells: Set<DungeonPuzzleLogic.Cell?>?,
            playerCell: DungeonPuzzleLogic.Cell?,
            nodeBudget: Int,
        ): IcePlan {
            val plan = planIceFillRoute(observedCells, playerCell, nodeBudget)
            return IcePlan.of(plan.route, plan.reason)
        }
    
        internal const val ROOM_SCAN_PERIOD_TICKS = 10
        internal const val BLAZE_SCAN_PERIOD_TICKS = 5
        internal const val WATER_BOARD_SCAN_PERIOD_TICKS = 5
        internal val WATER_BOARD_MARKERS = listOf(
            WaterBoardProbe(0, Blocks.TERRACOTTA, BlockPos(14, 77, 27)),
            WaterBoardProbe(1, Blocks.EMERALD_BLOCK, BlockPos(16, 78, 27)),
            WaterBoardProbe(2, Blocks.DIAMOND_BLOCK, BlockPos(14, 78, 27)),
            WaterBoardProbe(3, Blocks.QUARTZ_BLOCK, BlockPos(14, 78, 27)),
        )
        internal val WATER_BOARD_LEVERS = listOf(
            WaterBoardLever("coal_block", "Coal", BlockPos(20, 61, 10)),
            WaterBoardLever("gold_block", "Gold", BlockPos(20, 61, 15)),
            WaterBoardLever("quartz_block", "Quartz", BlockPos(20, 61, 20)),
            WaterBoardLever("diamond_block", "Diamond", BlockPos(10, 61, 20)),
            WaterBoardLever("emerald_block", "Emerald", BlockPos(10, 61, 15)),
            WaterBoardLever("hardened_clay", "Clay", BlockPos(10, 61, 10)),
            WaterBoardLever("water", "Water", BlockPos(15, 60, 5)),
        )

        /**
         * Where each lever's toggle block starts on board patterns 0 to 3, offset from the water entrance (15, 78, 26);
         * null when that pattern has none. From Skyblocker's `Waterboard.LeverType` (LGPL-3.0), whose variants 1 to 4
         * are this mod's patterns 0 to 3 (the entrance probes match).
         */
        internal val WATER_BOARD_INITIAL: Map<String, List<BlockPos?>> = mapOf(
            "coal_block" to listOf(BlockPos(0, -2, 0), BlockPos(2, -1, 1), null, BlockPos(5, -1, 0)),
            "gold_block" to listOf(BlockPos(1, -1, 0), BlockPos(3, -2, 0), BlockPos(-4, -1, 1), BlockPos(1, 0, 0)),
            "quartz_block" to listOf(BlockPos(1, -4, 1), BlockPos(-1, 0, 0), BlockPos(1, 0, 0), BlockPos(-1, 0, 1)),
            "diamond_block" to listOf(BlockPos(0, -5, 1), BlockPos(-2, -1, 0), BlockPos(-1, 0, 1), BlockPos(-3, -4, 1)),
            "emerald_block" to listOf(BlockPos(-1, -10, 1), BlockPos(1, 0, 1), BlockPos(-6, 0, 0), BlockPos(1, -4, 0)),
            "hardened_clay" to listOf(BlockPos(-1, -1, 1), BlockPos(0, -3, 1), null, BlockPos(-4, -5, 1)),
        )
    
        internal val EXPLICIT_NPC_LINE = Pattern.compile("(?i)^(?:\\[npc\\]\\s*)?(.{1,64}?)\\s*:\\s*(.+)$")
        internal val WEIRDOS_CORRECT_CLUES = listOf(
            Pattern.compile("The reward is not in my chest!"),
            Pattern.compile("At least one of them is lying, and the reward is not in .+'s chest.?"),
            Pattern.compile("My chest doesn't have the reward. We are all telling the truth.?"),
            Pattern.compile("My chest has the reward and I'm telling the truth!"),
            Pattern.compile("The reward isn't in any of our chests.?"),
            Pattern.compile("Both of them are telling the truth. Also, .+ has the reward in their chest.?"),
        )
        internal val WEIRDOS_WRONG_CLUES = listOf(
            Pattern.compile("One of us is telling the truth!"),
            Pattern.compile("They are both telling the truth. The reward isn't in .+'s chest."),
            Pattern.compile("We are all telling the truth!"),
            Pattern.compile(".+ is telling the truth and the reward is in his chest."),
            Pattern.compile("My chest doesn't have the reward. At least one of the others is telling the truth!"),
            Pattern.compile("One of the others is lying."),
            Pattern.compile("They are both telling the truth, the reward is in .+'s chest."),
            Pattern.compile("They are both lying, the reward is in my chest!"),
            Pattern.compile("The reward is in my chest."),
            Pattern.compile("The reward is not in my chest. They are both lying."),
            Pattern.compile(".+ is telling the truth."),
            Pattern.compile("My chest has the reward."),
        )
        internal val ICE_CELL_ORDER = compareBy<DungeonPuzzleLogic.Cell> { it.x }.thenBy { it.y }

        /** Validates and plans only a small, caller-observed Ice Fill footprint. */
        @JvmStatic
        fun planIceFillRoute(
            observedCells: Set<DungeonPuzzleLogic.Cell?>?,
            playerCell: DungeonPuzzleLogic.Cell?,
            nodeBudget: Int,
        ): IceFillPlanResult {
            if (observedCells == null || observedCells.size < 2 || observedCells.size > 22 || playerCell == null ||
                !observedCells.contains(playerCell)
            ) {
                return IceFillPlanResult(
                    emptyList(),
                    "Observed ice footprint is missing, too large, or does not contain the player.",
                )
            }

            val connected = connectedIce(observedCells, playerCell)
            if (connected.size != observedCells.size) {
                return IceFillPlanResult(
                    emptyList(),
                    "Observed ice tiles form multiple components; start and goal are ambiguous.",
                )
            }

            val ends = observedCells.filterNotNull()
                .filter { iceDegree(it, observedCells) == 1 }
                .sortedWith(ICE_CELL_ORDER)
            if (ends.size != 2 || iceDegree(playerCell, observedCells) != 1) {
                return IceFillPlanResult(
                    emptyList(),
                    "Observed ice layout is not a single unambiguous endpoint-to-endpoint path.",
                )
            }

            val goal = if (ends[0] == playerCell) ends[1] else ends[0]
            val orderedCells = observedCells.filterNotNull().sortedWith(ICE_CELL_ORDER)
            val route = DungeonPuzzleLogic.solveIceFill(orderedCells, playerCell, goal, nodeBudget)
            return if (route.isEmpty()) {
                IceFillPlanResult(
                    emptyList(),
                    "The observed tiles have no complete path within the planner's search budget.",
                )
            } else {
                IceFillPlanResult(route, "")
            }
        }

        /** Extracts the explicit speaker used to resolve an observed NPC entity before clue parsing. */
        @JvmStatic
        fun explicitNpcSpeaker(rawMessage: String?): String? {
            val matcher = explicitNpcMatcher(rawMessage) ?: return null
            return matcher.group(1).trim()
        }

        /** Accepts only a complete supported clue line attributed to a caller-confirmed NPC name. */
        @JvmStatic
        fun parseNpcClue(
            rawMessage: String?,
            confirmedNpcNames: Set<String?>?,
        ): ParsedNpcClue? {
            if (rawMessage == null || confirmedNpcNames == null || confirmedNpcNames.isEmpty()) return null
            val matcher = explicitNpcMatcher(rawMessage) ?: return null
            val speaker = matcher.group(1).trim()
            val statement = matcher.group(2).trim()
            if (speaker.isBlank() || statement.isBlank() || parseWeirdosClaim(statement) == null) return null
            val canonical = confirmedNpcNames.firstOrNull { name -> normalizeNpcName(name) == normalizeNpcName(speaker) }
                ?: return null
            return ParsedNpcClue(canonical, statement)
        }

        /** Returns true/false for a recognized clue and null when its whole statement is unsupported. */
        @JvmStatic
        fun parseWeirdosClaim(statement: String?): Boolean? {
            if (statement == null) return null
            val text = ChatText.plain(statement).trim()
            if (WEIRDOS_CORRECT_CLUES.any { pattern -> pattern.matcher(text).matches() }) return true
            if (WEIRDOS_WRONG_CLUES.any { pattern -> pattern.matcher(text).matches() }) return false
            return null
        }

        internal fun explicitNpcMatcher(rawMessage: String?): Matcher? {
            if (rawMessage == null) return null
            val matcher = EXPLICIT_NPC_LINE.matcher(ChatText.plain(rawMessage).trim())
            return if (matcher.matches()) matcher else null
        }

        internal fun normalizeNpcName(value: String?): String =
            ChatText.plain(value ?: "").trim().lowercase(Locale.ROOT)

        internal fun connectedIce(
            cells: Set<DungeonPuzzleLogic.Cell?>,
            start: DungeonPuzzleLogic.Cell,
        ): Set<DungeonPuzzleLogic.Cell> {
            val visited = HashSet<DungeonPuzzleLogic.Cell>()
            val queue = ArrayDeque<DungeonPuzzleLogic.Cell>()
            queue.add(start)
            visited.add(start)
            while (!queue.isEmpty()) {
                val at = queue.removeFirst()
                for (next in neighbors(at)) {
                    if (cells.contains(next) && visited.add(next)) queue.addLast(next)
                }
            }
            return visited
        }

        internal fun iceDegree(
            cell: DungeonPuzzleLogic.Cell,
            cells: Set<DungeonPuzzleLogic.Cell?>,
        ): Int = neighbors(cell).count { neighbor -> cells.contains(neighbor) }

        internal fun neighbors(cell: DungeonPuzzleLogic.Cell): List<DungeonPuzzleLogic.Cell> = listOf(
            DungeonPuzzleLogic.Cell(cell.x, cell.y - 1),
            DungeonPuzzleLogic.Cell(cell.x + 1, cell.y),
            DungeonPuzzleLogic.Cell(cell.x, cell.y + 1),
            DungeonPuzzleLogic.Cell(cell.x - 1, cell.y),
        )

        @JvmRecord
        data class IceFillPlanResult(val route: List<DungeonPuzzleLogic.Cell>, val reason: String)

        @JvmRecord
        data class ParsedNpcClue(val speaker: String, val statement: String)
    }
}

private fun <T> immutableList(values: List<T>?): List<T> =
    if (values == null) emptyList() else java.util.List.copyOf(values)

private fun recordText(type: String, vararg fields: Pair<String, Any?>): String =
    fields.joinToString(prefix = "$type[", postfix = "]") { (name, value) -> "$name=$value" }
