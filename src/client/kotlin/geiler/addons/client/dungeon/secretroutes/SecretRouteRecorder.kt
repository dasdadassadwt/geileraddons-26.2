package geiler.addons.client.dungeon.secretroutes

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import geiler.addons.client.utility.ClientJsonFile
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import java.nio.file.Path
import kotlin.math.floor
import kotlin.math.sqrt
import java.util.Locale

/**
 * Client-thread, tick-scheduled custom secret route recorder.
 * Captures movement locations, etherwarps, mines, levers, superbooms, ender pearls + angles,
 * and interact/item/bat/exit secrets without background sleeps or blocking IO.
 */
class SecretRouteRecorder(
    private val sendChat: (String) -> Unit,
    private val onEvent: (String) -> Unit,
) {
    var recording: Boolean = false
        private set
    var statusMessage: String = "Idle"
        private set
    var recordedRoomName: String? = null
        private set

    private var allRoutes = JsonObject()
    private var currentRoute = JsonArray()
    private var currentStep = newEmptyStep()
    private var previousLocation: BlockPos? = null
    private var statusRevertTicks = 0
    private var itemSecretCooldownTicks = 0
    private var pendingEtherwarpTicks = 0
    private var previousRightMouse = false

    fun currentStepCount(): Int = currentRoute.size()

    fun start(room: SecretRouteRoomResolver.ResolvedRoom?): Boolean {
        if (room == null) {
            sendChat("§c[Secret Routes] Enter a detected dungeon room before starting recording.")
            return false
        }
        recording = true
        recordedRoomName = room.srmName
        currentRoute = JsonArray()
        currentStep = newEmptyStep()
        previousLocation = null
        pendingEtherwarpTicks = 0
        itemSecretCooldownTicks = 0
        setStatus("Recording ${room.srmName}...")
        sendChat("§a[Secret Routes] Started recording route for §f${room.srmName}§a.")
        onEvent("RECORD_START room=${room.srmName}")
        return true
    }

    fun stop(variantNumber: Int): Boolean {
        if (!recording) return false
        recording = false
        pendingEtherwarpTicks = 0
        itemSecretCooldownTicks = 0
        commitRoute(recordedRoomName, variantNumber)
        setStatus("Stopped (${allRoutes.size()} route(s) buffered)")
        sendChat("§e[Secret Routes] Recording stopped. Use §f/ga routes record export§e to save.")
        onEvent("RECORD_STOP room=${recordedRoomName ?: "unknown"} bufferedRoutes=${allRoutes.size()}")
        return true
    }

    fun cancel(): Boolean {
        if (!recording) return false
        recording = false
        currentRoute = JsonArray()
        currentStep = newEmptyStep()
        previousLocation = null
        pendingEtherwarpTicks = 0
        itemSecretCooldownTicks = 0
        statusMessage = "Cancelled"
        sendChat("§c[Secret Routes] Recording cancelled.")
        onEvent("RECORD_CANCEL")
        return true
    }

    fun importFile(fileName: String, customDir: Path = SecretRouteCatalog.customRoutesDir()): Boolean {
        val loaded = SecretRouteCatalog.loadCustomJson(fileName, customDir) ?: return false
        allRoutes = loaded.deepCopy()
        setStatus("Imported $fileName (${allRoutes.size()} entries)")
        onEvent("RECORD_IMPORT file=$fileName entries=${allRoutes.size()}")
        return true
    }

    fun exportFile(fileName: String, customDir: Path = SecretRouteCatalog.customRoutesDir()): Path? {
        val path = SecretRouteCatalog.safeRouteFile(fileName, customDir) ?: return null
        val json = prettyPrintRoutes(allRoutes)
        ClientJsonFile.writeAsync(path, json)
        SecretRouteCatalog.invalidateCustom(fileName, customDir)
        setStatus("Exported ${path.fileName}")
        onEvent("RECORD_EXPORT file=${path.fileName} entries=${allRoutes.size()}")
        return path
    }

    fun tick(client: Minecraft, room: SecretRouteRoomResolver.ResolvedRoom?) {
        if (statusRevertTicks > 0 && --statusRevertTicks == 0 && recording) {
            statusMessage = "Recording ${recordedRoomName ?: ""}..."
        }
        if (itemSecretCooldownTicks > 0) itemSecretCooldownTicks--

        if (!recording) {
            previousRightMouse = false
            return
        }
        val player = client.player ?: return
        if (room == null) return

        // Delayed etherwarp landing capture (10 client ticks = 0.5s, replacing SRM's Thread.sleep(500))
        if (pendingEtherwarpTicks > 0 && --pendingEtherwarpTicks == 0) {
            val target = player.blockPosition().offset(-1, -1, -1)
            addWaypoint("etherwarps", room.toRelative(target))
            setStatus("Recorded etherwarp")
        }

        // Movement locations every >= 2.4 blocks
        val pos = player.blockPosition()
        val prev = previousLocation
        if (prev == null) {
            val floored = BlockPos(floor(player.x).toInt(), floor(player.y).toInt(), floor(player.z).toInt())
            addWaypoint("locations", room.toRelative(floored))
            previousLocation = pos
        } else {
            val dx = (pos.x - prev.x).toDouble()
            val dy = (pos.y - prev.y).toDouble()
            val dz = (pos.z - prev.z).toDouble()
            if (sqrt(dx * dx + dy * dy + dz * dz) >= 2.4) {
                val floored = BlockPos(floor(player.x).toInt(), floor(player.y).toInt(), floor(player.z).toInt())
                addWaypoint("locations", room.toRelative(floored))
                previousLocation = pos
            }
        }

        // Right-click item recording (Ender Pearl + Superboom TNT)
        val rightDown = client.mouseHandler.isRightPressed
        if (rightDown && !previousRightMouse) {
            onRightClickHeldItem(player, room)
        }
        previousRightMouse = rightDown
    }

    private fun onRightClickHeldItem(player: LocalPlayer, room: SecretRouteRoomResolver.ResolvedRoom) {
        val stack = player.mainHandItem
        if (stack.isEmpty) return
        val name = stack.hoverName.string.lowercase(Locale.ROOT)
        if (name.contains("ender pearl")) {
            val relPos = room.toRelativeDouble(player.x, player.y, player.z)
            val relYaw = room.actualToRelativeYaw(player.yRot)
            addPearlWaypoint(relPos[0], relPos[1], relPos[2], player.xRot.toDouble(), relYaw.toDouble())
            setStatus("Recorded ender pearl")
        } else if (name.contains("boom")) {
            addWaypoint("tnts", room.toRelative(player.blockPosition()))
            setStatus("Recorded superboom")
        }
    }

    fun onBlockInteract(pos: BlockPos, state: BlockState, room: SecretRouteRoomResolver.ResolvedRoom?) {
        if (!recording || room == null) return
        val block = state.block
        if (block == Blocks.LEVER) {
            addWaypoint("interacts", room.toRelative(pos))
            setStatus("Recorded lever")
        } else if (block == Blocks.CHEST || block == Blocks.TRAPPED_CHEST ||
            block == Blocks.PLAYER_HEAD || block == Blocks.SKELETON_SKULL || block == Blocks.PLAYER_WALL_HEAD
        ) {
            if (addSecret(SecretRouteCatalog.SecretType.INTERACT, room.toRelative(pos))) {
                nextStep()
                itemSecretCooldownTicks = 40
                setStatus("Recorded interact secret (#${currentRoute.size()})")
            }
        }
    }

    fun onBlockBreak(pos: BlockPos, player: LocalPlayer, room: SecretRouteRoomResolver.ResolvedRoom?) {
        if (!recording || room == null) return
        val held = player.mainHandItem
        if (held.isEmpty) return
        val itemId = BuiltInRegistries.ITEM.getKey(held.item).toString()
        if (!itemId.contains("pickaxe")) return
        if (addWaypoint("mines", room.toRelative(pos))) {
            setStatus("Recorded mine block")
        }
    }

    fun onTntPlaced(pos: BlockPos, room: SecretRouteRoomResolver.ResolvedRoom?) {
        if (!recording || room == null) return
        if (addWaypoint("tnts", room.toRelative(pos))) {
            setStatus("Recorded TNT placement")
        }
    }

    fun onItemSecretPickup(playerPos: BlockPos, room: SecretRouteRoomResolver.ResolvedRoom?) {
        if (!recording || room == null || itemSecretCooldownTicks > 0) return
        if (addSecret(SecretRouteCatalog.SecretType.ITEM, room.toRelative(playerPos))) {
            nextStep()
            setStatus("Recorded item secret (#${currentRoute.size()})")
        }
    }

    fun onSound(soundId: String, player: LocalPlayer) {
        if (!recording) return
        if ((soundId == "minecraft:entity.ender_dragon.hurt" || soundId == "entity.ender_dragon.hurt") &&
            player.isCrouching && player.mainHandItem.item == Items.DIAMOND_SHOVEL
        ) {
            pendingEtherwarpTicks = 10
            setStatus("Etherwarp detected (capturing in 0.5s)...")
        }
    }

    fun markBat(player: LocalPlayer, room: SecretRouteRoomResolver.ResolvedRoom?): Boolean {
        if (!recording || room == null) return false
        val target = player.blockPosition().offset(-1, 2, -1)
        if (addSecret(SecretRouteCatalog.SecretType.BAT, room.toRelative(target))) {
            nextStep()
            setStatus("Recorded bat secret (#${currentRoute.size()})")
            return true
        }
        return false
    }

    fun markExitAndStop(player: LocalPlayer, room: SecretRouteRoomResolver.ResolvedRoom?, variantNumber: Int): Boolean {
        if (!recording || room == null) return false
        val target = player.blockPosition().offset(-1, 0, -1)
        addSecret(SecretRouteCatalog.SecretType.EXITROUTE, room.toRelative(target))
        nextStep()
        stop(variantNumber)
        setStatus("Recorded exit & stopped")
        return true
    }

    /** Pure helper exposed for offline verification of recorded JSON round-tripping. */
    fun recordStepForTest(
        roomName: String,
        variantNumber: Int,
        locations: List<SecretRouteCatalog.Vec3i>,
        etherwarps: List<SecretRouteCatalog.Vec3i>,
        secretType: SecretRouteCatalog.SecretType,
        secretLocation: SecretRouteCatalog.Vec3i,
    ): JsonObject {
        currentRoute = JsonArray()
        currentStep = newEmptyStep()
        for (loc in locations) addWaypoint("locations", loc)
        for (ew in etherwarps) addWaypoint("etherwarps", ew)
        addSecret(secretType, secretLocation)
        nextStep()
        commitRoute(roomName, variantNumber)
        return allRoutes.deepCopy()
    }

    private fun addWaypoint(categoryKey: String, rel: SecretRouteCatalog.Vec3i): Boolean {
        val arr = currentStep.getAsJsonArray(categoryKey) ?: return false
        val tuple = vecArray(rel)
        for (existing in arr) if (existing == tuple) return false
        arr.add(tuple)
        return true
    }

    private fun addPearlWaypoint(x: Double, y: Double, z: Double, pitch: Double, yaw: Double) {
        val posArr = JsonArray().apply {
            add(JsonPrimitive(x)); add(JsonPrimitive(y)); add(JsonPrimitive(z))
        }
        val angleArr = JsonArray().apply {
            add(JsonPrimitive(pitch)); add(JsonPrimitive(yaw))
        }
        val pearls = currentStep.getAsJsonArray("enderpearls")
        for (existing in pearls) if (existing == posArr) return
        pearls.add(posArr)
        currentStep.getAsJsonArray("enderpearlangles").add(angleArr)
    }

    private fun addSecret(type: SecretRouteCatalog.SecretType, rel: SecretRouteCatalog.Vec3i): Boolean {
        val tuple = vecArray(rel)
        for (elem in currentRoute) {
            val prevLoc = elem.asJsonObject.getAsJsonObject("secret")?.getAsJsonArray("location")
            if (prevLoc == tuple) return false
        }
        val secretObj = JsonObject().apply {
            addProperty("type", type.jsonName)
            add("location", tuple)
        }
        currentStep.add("secret", secretObj)
        return true
    }

    private fun nextStep() {
        currentRoute.add(currentStep)
        currentStep = newEmptyStep()
    }

    private fun commitRoute(roomName: String?, variantNumber: Int) {
        if (roomName.isNullOrBlank()) return
        if (currentRoute.isEmpty && hasAnyWaypoints(currentStep)) {
            currentRoute.add(currentStep)
        }
        if (currentRoute.isEmpty) return
        val key = if (variantNumber > 0) "$roomName:$variantNumber" else roomName
        allRoutes.add(key, currentRoute)
        currentRoute = JsonArray()
        currentStep = newEmptyStep()
        previousLocation = null
    }

    private fun hasAnyWaypoints(step: JsonObject): Boolean =
        step.has("secret") || listOf("locations", "etherwarps", "mines", "interacts", "tnts", "enderpearls")
            .any { step.getAsJsonArray(it)?.isEmpty == false }

    private fun setStatus(msg: String) {
        statusMessage = msg
        statusRevertTicks = 30
    }

    companion object {
        private fun newEmptyStep(): JsonObject = JsonObject().apply {
            add("locations", JsonArray())
            add("etherwarps", JsonArray())
            add("mines", JsonArray())
            add("interacts", JsonArray())
            add("tnts", JsonArray())
            add("bonzo_staffs", JsonArray())
            add("enderpearls", JsonArray())
            add("enderpearlangles", JsonArray())
        }

        private fun vecArray(v: SecretRouteCatalog.Vec3i): JsonArray = JsonArray().apply {
            add(JsonPrimitive(v.x)); add(JsonPrimitive(v.y)); add(JsonPrimitive(v.z))
        }

        @JvmStatic
        fun prettyPrintRoutes(obj: JsonObject): String {
            val sb = StringBuilder("{\n")
            val entries = obj.entrySet().toList()
            entries.forEachIndexed { idx, (key, value) ->
                sb.append("\t\"").append(key).append("\": ").append(value.toString())
                if (idx + 1 < entries.size) sb.append(',')
                sb.append('\n')
            }
            sb.append("}\n")
            return sb.toString()
        }
    }
}
