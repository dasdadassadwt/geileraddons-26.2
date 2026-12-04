package geiler.addons.client.macros.module

import geiler.addons.client.dojo.DojoRules.Test
import geiler.addons.client.dojo.DojoSession
import geiler.addons.client.macros.dojo.DojoFailsafe
import geiler.addons.client.macros.dojo.DojoMacro
import geiler.addons.client.macros.rotation.RotationConfig
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.RangeSetting
import geiler.addons.client.module.Setting
import geiler.addons.client.module.SettingGroup
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component

/**
 * Dojo Macro (Macros, Crimson Isles): while on, it plays every Dojo test you start whose toggle is on, from the
 * "Test of ... OBJECTIVES" line to CHALLENGE COMPLETED/FAILED. It does not start tests. The player's own input, a server teleport or turn, a world
 * change or leaving the Crimson Isle stops it and switches it off.
 */
class DojoMacroModule private constructor(private val c: Carrier) : Module(
    "Dojo Macro",
    "Plays the Crimson Isle Dojo tests you start: Swiftness parkour, Tenacity, Force, Mastery, Discipline, Control and Stamina. " +
        "Stops and switches off when you press a key, click or open a screen, or on a server teleport or turn.",
    Category.CRIMSON_ISLE,
    false,
    *c.all(),
) {
    private val diagnostics = moduleDiagnostics(Category.CRIMSON_ISLE)

    init {
        group(
            SettingGroup("Tests", c.swiftness, c.tenacity, c.force, c.mastery, c.discipline, c.control, c.stamina),
            SettingGroup("Safety", c.edgeMargin),
            SettingGroup("Attack", c.cps, c.clickRandomness, c.switchDelay),
            SettingGroup("Aim", c.aimSpread, c.controlAuto, c.controlLead),
            SettingGroup("Rotation", c.rotSwiftness, c.rotTenacity, c.rotForce, c.rotMastery, c.rotDiscipline, c.rotControl, c.rotStamina),
        )
        DojoSession.users.add { isEnabled() }
        DojoSession.logs.add { if (isEnabled()) diagnostics.event("session $it") }
        DojoMacro.diagnostics = { diagnostics.event(it) }
        DojoMacro.onStopped = { reason ->
            if (DojoFailsafe.switchesOff(reason)) {
                Minecraft.getInstance().gui.hud.getChat().addClientSystemMessage(Component.literal("§6[Dojo Macro] §cstopped: $reason"))
                setEnabled(false)
            }
        }
        DojoMacro.init(object : DojoMacro.Settings {
            override fun plays(test: Test): Boolean = when (test) {
                Test.SWIFTNESS -> c.swiftness.value()
                Test.TENACITY -> c.tenacity.value()
                Test.FORCE -> c.force.value()
                Test.MASTERY -> c.mastery.value()
                Test.DISCIPLINE -> c.discipline.value()
                Test.CONTROL -> c.control.value()
                Test.STAMINA -> c.stamina.value()
                Test.NONE -> false
            }
            override fun edgeMargin(): Double = c.edgeMargin.value().toDouble()
            override fun cpsLow(): Double = c.cps.low().toDouble()
            override fun cpsHigh(): Double = c.cps.high().toDouble()
            override fun clickRandomness(): Double = c.clickRandomness.low().toDouble() +
                Math.random() * (c.clickRandomness.high() - c.clickRandomness.low())
            override fun switchDelayLow(): Int = c.switchDelay.low().toInt()
            override fun switchDelayHigh(): Int = c.switchDelay.high().toInt()
            override fun aimShrink(): Double = (1.0 - c.aimSpread.value() / 100.0) / 2.0
            override fun controlAuto(): Boolean = c.controlAuto.value()
            override fun controlLeadMs(): Int = c.controlLead.value().toInt()
            override fun rotation(test: Test): RotationConfig.Settings {
                val choice = when (test) {
                    Test.SWIFTNESS -> c.rotSwiftness
                    Test.TENACITY -> c.rotTenacity
                    Test.FORCE -> c.rotForce
                    Test.MASTERY -> c.rotMastery
                    Test.DISCIPLINE -> c.rotDiscipline
                    Test.CONTROL -> c.rotControl
                    Test.STAMINA -> c.rotStamina
                    Test.NONE -> return RotationConfig.current().settings
                }
                return RotationConfig.current().find(choice.value())?.settings ?: RotationConfig.current().settings
            }
        })
    }

    override fun onEnable() {
        diagnostics.enable(
            "tests=${listOf(c.swiftness, c.tenacity, c.force, c.mastery, c.discipline, c.control, c.stamina).joinToString(",") { "${it.name()}=${it.value()}" }} " +
                "margin=${c.edgeMargin.value()} cps=${c.cps.low()}-${c.cps.high()} aimSpread=${c.aimSpread.value()} " +
                "controlAuto=${c.controlAuto.value()} controlLead=${c.controlLead.value()} build=${buildStamp()}",
        )
    }

    /** When the running jar was built (its file time), so a log from an old jar shows at once. */
    private fun buildStamp(): String = try {
        val file = java.io.File(DojoMacroModule::class.java.protectionDomain.codeSource.location.toURI())
        java.text.SimpleDateFormat("yyyy-MM-dd HH:mm").format(java.util.Date(file.lastModified()))
    } catch (_: Exception) {
        "unknown"
    }

    override fun onDisable() {
        DojoMacro.stop("by user")
        diagnostics.disable()
    }

    /** Once per client tick, from [geiler.addons.client.macros.MacroRuntime.tick]. */
    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        DojoMacro.tick()
        diagnostics.statusOnChange { "running=${DojoMacro.isRunning()} ${DojoSession.status()}" }
    }

    private class Carrier {
        val swiftness = BooleanSetting("Play Swiftness", true)
        val tenacity = BooleanSetting("Play Tenacity", true)
        val force = BooleanSetting("Play Force", true)
        val mastery = BooleanSetting("Play Mastery", true)
        val discipline = BooleanSetting("Play Discipline", true)
        val control = BooleanSetting("Play Control", true)
        val stamina = BooleanSetting("Play Stamina", true)

        val edgeMargin = NumberSetting("Edge margin", "Edge margin (blocks)", 0.5f, 3.0f, 1.0f)

        val cps = RangeSetting("Attack CPS", "Attack CPS min", "Attack CPS max", 1.0f, 20.0f, 8.0f, 12.0f)
        val clickRandomness = RangeSetting("Click randomness", "Click randomness min", "Click randomness", 0.0f, 100.0f, 36.0f, 60.0f)
        val switchDelay = RangeSetting("Item switch delay (ms)", "Item switch delay min", "Item switch delay max", 0.0f, 1000.0f, 100.0f, 200.0f, true)

        val aimSpread = NumberSetting("Aim spread", "Aim spread (% of the target)", 0.0f, 80.0f, 60.0f, true)
        val controlAuto = BooleanSetting("Control prediction auto", true)
        val controlLead = NumberSetting("Control prediction", "Control prediction (ms)", 0.0f, 500.0f, 200.0f, true)

        private fun preset(test: String, default: String): ChoiceSetting {
            val names = RotationConfig.BUILT_IN.map { it.name }
            return ChoiceSetting("$test rotation", default, *names.toTypedArray())
        }

        val rotSwiftness = preset("Swiftness", "Human")
        val rotTenacity = preset("Tenacity", "Human")
        val rotForce = preset("Force", "Fast")
        val rotMastery = preset("Mastery", "Human")
        val rotDiscipline = preset("Discipline", "Fast")
        val rotControl = preset("Control", "Human")
        val rotStamina = preset("Stamina", "Human")

        fun all(): Array<Setting> = arrayOf(
            swiftness, tenacity, force, mastery, discipline, control, stamina, edgeMargin, cps, clickRandomness, switchDelay,
            aimSpread, controlAuto, controlLead, rotSwiftness, rotTenacity, rotForce, rotMastery, rotDiscipline, rotControl, rotStamina,
        )
    }

    companion object {
        @JvmField
        val INSTANCE = DojoMacroModule(Carrier())
    }
}
