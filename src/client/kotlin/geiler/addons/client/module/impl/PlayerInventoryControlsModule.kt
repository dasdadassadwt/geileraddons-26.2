package geiler.addons.client.module.impl

import geiler.addons.client.config.GeilerAddonsLog
import geiler.addons.client.inventory.PlayerInventoryControls
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.module.TextSetting
import net.minecraft.client.Minecraft
import net.fabricmc.loader.api.FabricLoader
import org.lwjgl.glfw.GLFW
import java.nio.file.Files

/** Tap-to-lock and hold-to-bind controls for the player's inventory slots. */
class PlayerInventoryControlsModule private constructor(spec: ModuleSettingsSpec.Spec, private val gestureKey: TextSetting) : Module(
    "Slot Locking",
    "Tap the slot key to lock or unlock a slot (tap a bound slot to remove its binding); hold it from an inventory slot to a hotbar slot to bind them.",
    Category.MISCELLANEOUS,
    false,
    // In the flat list so ModConfig saves it.
    *spec.settings.toTypedArray(), gestureKey,
) {
    private val protectBoundSlots = spec.toggle("protectBound")
    private val lockHotbar = spec.toggle("lockHotbar")
    private val drawBoundOutline = spec.toggle("boundOutline")
    private val pointingLineMode = spec.choice("pointingLine")
    private val lineWidth = spec.slider("lineWidth")
    private val lockedSlotStyle = spec.choice("lockedStyle")

    private var diagnosticTick = 0L
    private var lastStatusTick = Long.MIN_VALUE
    private var lastDiagnosticState = ""

    init {
        group(SettingGroup("Keys", gestureKey), *spec.groups.toTypedArray())
    }

    /** Preserve the old config key while changing the user-facing module name. */
    override fun configName(): String = "Player Inventory Controls"

    fun protectBoundSlots(): Boolean = protectBoundSlots.value()

    fun lockHotbar(): Boolean = lockHotbar.value()

    fun drawBoundOutline(): Boolean = drawBoundOutline.value()

    fun drawPointingLines(): Boolean {
        if (pointingLineMode.value() == "Always") return true
        if (pointingLineMode.value() != "Shifting") return false
        val client = Minecraft.getInstance()
        return client != null && client.gui.screen() != null &&
            (GLFW.glfwGetKey(client.window.handle(), GLFW.GLFW_KEY_LEFT_SHIFT) == GLFW.GLFW_PRESS ||
                GLFW.glfwGetKey(client.window.handle(), GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS)
    }

    /** The gesture key's saved name. Kept in the mod config, not Minecraft's Controls, so nothing there resets it. */
    fun gestureKeyName(): String = gestureKey.value()

    fun lineWidth(): Int = lineWidth.intValue()

    fun linkColor(hotbarSlot: Int): Int = if (hotbarSlot in HOTBAR_BINDING_COLORS.indices) {
        HOTBAR_BINDING_COLORS[hotbarSlot]
    } else INVALID_BINDING_COLOR

    fun lockedSlotColor(): Int = LOCKED_SLOT_COLOR

    fun lockedSlotUsesIcon(): Boolean = lockedSlotStyle.value() == "Lock Icon"

    override fun onEnable() {
        diagnosticTick = 0L
        lastStatusTick = diagnosticTick
        lastDiagnosticState = diagnosticState()
        GeilerAddonsLog.setModuleDiagnosticsEnabled(Category.MISCELLANEOUS, name(), true)
        recordDiagnostic("FEATURE ENABLED $lastDiagnosticState")
    }

    override fun onDisable() {
        PlayerInventoryControls.INSTANCE.resetScreenGestures()
        recordDiagnostic("FEATURE DISABLED ${diagnosticState()}")
        GeilerAddonsLog.setModuleDiagnosticsEnabled(Category.MISCELLANEOUS, name(), false)
        lastDiagnosticState = ""
        lastStatusTick = Long.MIN_VALUE
    }

    /** Samples configuration and persisted counts on the client thread; no player or item text is read. */
    fun tickDiagnostics() {
        if (!isEnabled()) return
        if (diagnosticTick < Long.MAX_VALUE) diagnosticTick++
        if (diagnosticTick % DIAGNOSTIC_SAMPLE_INTERVAL_TICKS != 0L) return

        val state = diagnosticState()
        val changed = state != lastDiagnosticState
        val heartbeat = lastStatusTick == Long.MIN_VALUE ||
            diagnosticTick - lastStatusTick >= DIAGNOSTIC_HEARTBEAT_TICKS
        if (!changed && !heartbeat) return

        recordDiagnostic(
            "STATUS $state changed=$changed heartbeat=$heartbeat " +
                "sampleTicks=$DIAGNOSTIC_SAMPLE_INTERVAL_TICKS heartbeatTicks=$DIAGNOSTIC_HEARTBEAT_TICKS",
        )
        lastDiagnosticState = state
        lastStatusTick = diagnosticTick
    }

    /** Contains only settings, fixed enum values, and numeric lock/link counts. */
    private fun diagnosticState(): String {
        val data = PlayerInventoryControls.INSTANCE.settings()!!
        return "enabled=${isEnabled()} protectBoundSlots=${protectBoundSlots.value()} lockHotbar=${lockHotbar.value()} " +
            "drawBoundOutline=${drawBoundOutline.value()} pointingLineMode=${pointingLineMode.value()} " +
            "lineWidth=${lineWidth.intValue()} lockedSlotStyle=${lockedSlotStyle.value()} " +
            "lockedSlots=${data.lockedSlots().size} activeLinks=${data.slotLinks().size} " +
            "runStarted=${geiler.addons.client.dungeon.DungeonContextTracker.isRunStarted()}"
    }

    internal fun recordDiagnostic(line: String) {
        GeilerAddonsLog.write(
            Category.MISCELLANEOUS,
            name(),
            diagnosticTick,
            line.take(MAX_DIAGNOSTIC_LINE_CHARS),
        )
    }

    companion object {
        private const val DIAGNOSTIC_SAMPLE_INTERVAL_TICKS = 20L
        private const val DIAGNOSTIC_HEARTBEAT_TICKS = 100L
        private const val MAX_DIAGNOSTIC_LINE_CHARS = 512
        private const val LOCKED_SLOT_COLOR = 0xFFFF5555.toInt()
        private const val INVALID_BINDING_COLOR = 0xFFFFFFFF.toInt()
        private val HOTBAR_BINDING_COLORS = intArrayOf(
            0xFFFF5555.toInt(),
            0xFFFFAA00.toInt(),
            0xFFFFFF55.toInt(),
            0xFF55FF55.toInt(),
            0xFF55FFFF.toInt(),
            0xFF55AAFF.toInt(),
            0xFF5555FF.toInt(),
            0xFFAA55FF.toInt(),
            0xFFFF55FF.toInt(),
        )

        /** The key players set while it was a Minecraft Controls entry; Minecraft has not rewritten options.txt yet at mod init. */
        @JvmStatic
        fun legacyGestureKey(optionsLines: List<String>): String? {
            val prefix = "key_key.geileraddons.bind_inventory_slots:"
            return optionsLines.firstOrNull { it.startsWith(prefix) }?.removePrefix(prefix)?.ifBlank { null }
        }

        private fun optionsLines(): List<String> =
            runCatching { Files.readAllLines(FabricLoader.getInstance().gameDir.resolve("options.txt")) }
                .getOrDefault(emptyList())

        @JvmField
        val INSTANCE = PlayerInventoryControlsModule(
            ModuleSettingsSpec.of("Slot Locking"),
            TextSetting("Slot Gesture Key", "Slot Gesture Key", "key.keyboard.g", 48, true)
                // A saved config value, applied later by ModConfig, wins over this carried-over one.
                .apply { setValue(legacyGestureKey(optionsLines())) },
        )
    }
}
