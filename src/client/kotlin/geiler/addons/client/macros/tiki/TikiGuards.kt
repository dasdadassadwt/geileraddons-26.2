package geiler.addons.client.macros.tiki

import java.util.Locale
import kotlin.math.ceil

/** Pure rules that keep an unattended run from getting stuck or stopping for nothing. */
object TikiGuardRules {
    enum class NoCatchAction { NONE, HOP, STOP }

    const val NO_CATCH_MS = 180_000L
    const val MANA_WAIT_MAX_MS = 8_000L

    /** Three minutes without a catch: another lobby once, and if that does not help (or hopping is off) stop. */
    @JvmStatic
    fun noCatchAction(sinceCatchMs: Long, alreadyHopped: Boolean, hopEnabled: Boolean): NoCatchAction = when {
        sinceCatchMs < NO_CATCH_MS -> NoCatchAction.NONE
        hopEnabled && !alreadyHopped -> NoCatchAction.HOP
        else -> NoCatchAction.STOP
    }

    /** What the macro cannot work without, or null when everything is on the hotbar. */
    @JvmStatic
    fun missingItem(huntaxe: Boolean, blackHole: Boolean, teleport: Boolean): String? = when {
        !huntaxe -> "Huntaxe"
        !blackHole -> "Pocket Black Hole"
        !teleport -> "Aspect of the Void/End"
        else -> null
    }

    /** Whether to stay on the ground for mana before a flight of [need]; a pool too small for it is never waited for. */
    @JvmStatic
    fun waitForMana(mana: Int, maxMana: Int, need: Int, waitedMs: Long): Boolean =
        waitedMs < MANA_WAIT_MAX_MS && mana < minOf(need, (maxMana * 0.9).toInt())

    /** Time the server really had to answer: a lagging server sends no ticks, so its pause does not count. */
    @JvmStatic
    fun serverElapsedMs(realMs: Long, serverTicks: Long): Long = minOf(realMs, serverTicks.coerceAtLeast(0L) * 50L)

    private val WARP_REFUSALS = listOf(
        "couldn't warp you", "can't fast travel", "can't warp", "cannot warp", "sending commands too fast",
        "please wait a few seconds", "you are already being sent", "failed to warp", "unknown destination",
    )

    /** The server refused a /warp, so waiting for the island to change is pointless. */
    @JvmStatic
    fun isWarpRefusal(plainLine: String?): Boolean {
        val lower = plainLine?.lowercase(Locale.ROOT) ?: return false
        return WARP_REFUSALS.any { it in lower }
    }

    /** Ticks an Etherwarp may take to aim: a turn all the way round needs more than the 0.7 s of a small one. */
    @JvmStatic
    fun etherAimTicks(airborne: Boolean, turnDegrees: Double): Int =
        if (airborne) 18 else 14 + (turnDegrees.coerceIn(0.0, 180.0) / 15.0).toInt()
}

/** Learns what one teleport costs from the action bar, so a flight can be paid for before the takeoff. */
class TikiManaGauge {
    private var lastMana = -1
    private var lastUnits = 0
    private var unitCost = START_COST

    /** [units] is the running total of teleport clicks, an Etherwarp counted as [ETHER_UNITS]. */
    fun observe(mana: Int, units: Int) {
        if (mana == lastMana) return
        val sent = units - lastUnits
        if (lastMana > mana && sent > 0) {
            val sample = ((lastMana - mana).toDouble() / sent).coerceIn(5.0, 60.0)
            unitCost += (sample - unitCost) * 0.3
        }
        lastMana = mana
        lastUnits = units
    }

    fun need(units: Int): Int = ceil(units * unitCost).toInt()

    companion object {
        const val ETHER_UNITS = 4

        /** On the low side: too low only means the old behaviour, too high would hold a full player on the ground. */
        private const val START_COST = 25.0
    }
}
