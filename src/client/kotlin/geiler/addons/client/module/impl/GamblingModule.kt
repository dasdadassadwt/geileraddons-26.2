package geiler.addons.client.module.impl

import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec

/**
 * Settings for the games (`/ga spin`, `/ga roulette`, `/ga plinko`, `/ga coinflip`): on, they get the effects toggled
 * here; off, they stay plain. The game screens open either way and log their own diagnostics, so this module holds no
 * state of its own.
 */
class GamblingModule private constructor(private val s: Settings) : Module(
    "Gambling",
    "Effects for /ga spin, /ga roulette, /ga plinko and /ga coinflip: rim lights, ticks, confetti and a winner card.",
    Category.MISCELLANEOUS,
    false,
    s.rimBulbs,
    s.windup,
    s.flapperTicks,
    s.speedBlur,
    s.winnerHighlight,
    s.confetti,
    s.winChime,
    s.winnerCard,
) {
    private fun on(toggle: geiler.addons.client.module.BooleanSetting): Boolean = isEnabled() && toggle.value()

    fun rimBulbs(): Boolean = on(s.rimBulbs)
    fun windup(): Boolean = on(s.windup)
    fun flapperTicks(): Boolean = on(s.flapperTicks)
    fun speedBlur(): Boolean = on(s.speedBlur)
    fun winnerHighlight(): Boolean = on(s.winnerHighlight)
    fun confetti(): Boolean = on(s.confetti)
    fun winChime(): Boolean = on(s.winChime)
    fun winnerCard(): Boolean = on(s.winnerCard)

    /** One-line summary for the wheel screen's diagnostics. */
    fun flags(): String = if (!isEnabled()) "fancy=false" else "fancy=true rim=${s.rimBulbs.value()} windup=${s.windup.value()} " +
        "ticks=${s.flapperTicks.value()} blur=${s.speedBlur.value()} highlight=${s.winnerHighlight.value()} " +
        "confetti=${s.confetti.value()} chime=${s.winChime.value()} card=${s.winnerCard.value()}"

    /** Declared in `module-settings.json`; this module only binds behaviour to the setting ids. */
    private class Settings {
        val spec = ModuleSettingsSpec.of("Gambling")
        val rimBulbs = spec.toggle("rimBulbs")
        val windup = spec.toggle("windup")
        val flapperTicks = spec.toggle("flapperTicks")
        val speedBlur = spec.toggle("speedBlur")
        val winnerHighlight = spec.toggle("winnerHighlight")
        val confetti = spec.toggle("confetti")
        val winChime = spec.toggle("winChime")
        val winnerCard = spec.toggle("winnerCard")
    }

    companion object {
        @JvmField
        val INSTANCE = GamblingModule(Settings())
    }
}
