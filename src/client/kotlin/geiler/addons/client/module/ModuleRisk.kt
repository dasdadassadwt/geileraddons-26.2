package geiler.addons.client.module

import geiler.addons.client.macro.MacroRisk
import geiler.addons.client.module.impl.MacrosModule

/** How risky a module is on a server that bans automation: a yellow or red triangle on its Click GUI card and page. */
enum class Risk(val label: String, val argb: Int) {
    NONE("", 0),
    YELLOW("Risky", 0xFFFFC55C.toInt()),
    RED("High risk", 0xFFFF5555.toInt()),
}

/** The fixed risk of each module by its display name; the Macros module is graded from the user's macros instead. */
object ModuleRisk {
    private val YELLOW = setOf(
        "Auto Experiments", "Auto Terms", "Bigger Secret Hitboxes", "Instance Requeue", "Auto Croesus", "Auto Clicker",
    )
    private val RED = setOf(
        "Tiki Macro", "Auto i4", "Auto Simon Says", "Trigger Bot", "Lever Aim Assist", "Dojo Macro", "Area Killer",
        "Pathfinder", "Rotation Engine",
    )

    private const val MACROS_TTL_MS = 1_000L
    private var macrosRisk = Risk.NONE
    private var macrosRiskAt = 0L

    /** The Macros module is as risky as the riskiest macro that is on; cached for a second because cards ask every frame. */
    private fun macros(): Risk {
        val now = System.currentTimeMillis()
        if (now - macrosRiskAt > MACROS_TTL_MS) {
            macrosRisk = MacroRisk.highest(MacrosModule.INSTANCE.macros())
            macrosRiskAt = now
        }
        return macrosRisk
    }

    @JvmStatic
    fun of(module: Module): Risk = when (module.name()) {
        in RED -> Risk.RED
        in YELLOW -> Risk.YELLOW
        "Macros" -> macros()
        else -> Risk.NONE
    }

    @JvmStatic
    fun note(risk: Risk): String = when (risk) {
        Risk.RED -> "High risk: automates movement, aim or clicks in ways Hypixel can detect and ban."
        Risk.YELLOW -> "Risky: acts for you or widens what the game allows; use with care."
        Risk.NONE -> ""
    }
}
