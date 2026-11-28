package geiler.addons.client.module.impl

import com.mojang.blaze3d.platform.InputConstants
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.TextSetting
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft
import org.lwjgl.glfw.GLFW
import java.util.Random

/**
 * Auto Clicker: while the hold key is down, clicks left, right or a chosen key at a random rate inside the CPS range
 * (see [ClickTimingRules]). Only in the world view, never with a screen open. Hypixel may punish automated clicking.
 */
class AutoClickerModule private constructor() : Module(
    "Auto Clicker",
    "While the hold key is down, clicks left, right or a custom key at a human-like rate in your CPS range.",
    Category.MISCELLANEOUS,
    false,
    holdKey, action, customKey, minCps, maxCps,
) {
    private val diagnostics = ModuleDiagnostics(Category.MISCELLANEOUS, { name() }, 4, 200L, 300)
    private val schedule = ClickTimingRules.Schedule()
    private val rnd = Random()
    private var clicks = 0L
    private var holds = 0
    private var holdStartedMs = 0L

    override fun onEnable() {
        schedule.stop()
        diagnostics.enable(settingsText())
    }

    override fun onDisable() {
        schedule.stop()
        diagnostics.event("DISABLE clicks=$clicks holds=$holds")
        diagnostics.disable()
    }

    private fun settingsText() =
        "hold=${ClickKeys.name(holdKey.value())} action=${action.value()} custom=${ClickKeys.name(customKey.value())} cps=${minCps.value()}-${maxCps.value()}"

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val mc = Minecraft.getInstance()
        val hold = ClickKeys.key(holdKey.value())
        val target = when (action.value()) {
            RIGHT -> InputConstants.Type.MOUSE.getOrCreate(GLFW.GLFW_MOUSE_BUTTON_RIGHT)
            CUSTOM -> ClickKeys.key(customKey.value())
            else -> InputConstants.Type.MOUSE.getOrCreate(GLFW.GLFW_MOUSE_BUTTON_LEFT)
        }
        val active = hold != null && target != null && mc.player != null && mc.gui.screen() == null && ClickKeys.held(hold)
        val now = System.currentTimeMillis()
        if (active && !schedule.running) {
            schedule.start(now, 0L)
            holds++
            holdStartedMs = now
        } else if (!active && schedule.running) {
            schedule.stop()
            diagnostics.event("HOLD_END ms=${now - holdStartedMs} clicks=$clicks")
        }
        if (active) {
            val due = schedule.due(now) { ClickTimingRules.gap(minCps.value().toDouble(), maxCps.value().toDouble(), rnd) }
            repeat(due) { KeyMapping.click(target!!) }
            clicks += due
        }
        diagnostics.statusOnChange {
            "active=$active holds=$holds clicks=$clicks holdBound=${hold != null} targetBound=${target != null} settings{${settingsText()}}"
        }
    }

    /** Text keybind settings to keys; an empty or unknown name is unbound. */
    object ClickKeys {
        private val cache = HashMap<String, InputConstants.Key?>()

        @JvmStatic
        fun name(text: String): String = ContainerKeybindRules.normalize(text).ifEmpty { "none" }

        @JvmStatic
        fun key(text: String): InputConstants.Key? {
            val name = ContainerKeybindRules.normalize(text).takeIf { it.isNotEmpty() } ?: return null
            return cache.getOrPut(name) {
                try {
                    InputConstants.getKey(name).takeIf { it != InputConstants.UNKNOWN }
                } catch (_: IllegalArgumentException) {
                    null
                }
            }
        }

        @JvmStatic
        fun held(key: InputConstants.Key): Boolean {
            val handle = Minecraft.getInstance().window.handle()
            return if (key.type == InputConstants.Type.MOUSE) GLFW.glfwGetMouseButton(handle, key.value) == GLFW.GLFW_PRESS
            else GLFW.glfwGetKey(handle, key.value) == GLFW.GLFW_PRESS
        }
    }

    companion object {
        private const val LEFT = "Left Click"
        private const val RIGHT = "Right Click"
        private const val CUSTOM = "Custom Key"
        private val holdKey = TextSetting("Hold Key", "Hold Key", "", 64, true)
        private val action = ChoiceSetting("Click", LEFT, LEFT, RIGHT, CUSTOM)
        private val customKey = TextSetting("Custom Key", "Custom Key (when Click = Custom Key)", "", 64, true)
        private val minCps = NumberSetting("Min CPS", 1f, 20f, 9f, false)
        private val maxCps = NumberSetting("Max CPS", 1f, 20f, 12f, false)

        @JvmField
        val INSTANCE = AutoClickerModule()
    }
}
