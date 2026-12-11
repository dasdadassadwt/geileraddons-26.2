package geiler.addons.client.macros.navigation

import geiler.addons.client.macros.input.SimulatedMouse
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.util.Util
import net.minecraft.world.phys.Vec3
import java.util.concurrent.ThreadLocalRandom
import kotlin.math.max
import kotlin.math.min

/**
 * How a macro wants its teleports made. [DEFAULT] is what the Pathfinder, the Area Killer and the Tiki Macro have always used;
 * [CHAIN] is for practised sequences: no random on the gap, a crouch already held counts, and the crouch is
 * kept after the landing so the next warp of the chain needs no new one.
 */
data class TeleportProfile(
    /**
     * Ticks of crouching before a warp may be clicked. The item branches on whether the player is sneaking and the server only
     * learns of it from the input packet of the tick the key went down, so the pose has to be in place on the server before the
     * click, not applied with it.
     */
    val sneakTicks: Int,
    /** Whether a random of up to [TeleportGap.JITTER_TICKS] is drawn on top of the gap after each click. */
    val gapJitter: Boolean,
    /** Whether a crouch that is already held when a warp starts counts as the crouch it needs. */
    val creditHeldCrouch: Boolean,
    /** Whether a direct warp keeps the crouch after it lands. */
    val keepCrouchAfterLanding: Boolean,
) {
    companion object {
        @JvmField
        val DEFAULT = TeleportProfile(sneakTicks = 3, gapJitter = true, creditHeldCrouch = false, keepCrouchAfterLanding = false)

        @JvmField
        val CHAIN = TeleportProfile(sneakTicks = 3, gapJitter = false, creditHeldCrouch = true, keepCrouchAfterLanding = true)
    }
}

/**
 * The one teleport core every macro shares: the gap between clicks, the click itself, and the wait for the landing with the
 * reach trim it teaches. The route logic around it (what to warp to, when a warp pays) stays with the owner ([RouteRunner]).
 */
class TeleportEngine(private val log: (String) -> Unit) {
    enum class Landing { FLYING, LANDED, TIMED_OUT }

    var profile: TeleportProfile = TeleportProfile.DEFAULT

    /** What share of the item's reach is relied on: it shrinks when landings keep falling short of the plan. */
    var reachScale = 1.0
        private set
    private var landingErrors = 0

    /** When the last teleport click went out, the random drawn for the gap after it, and whether it was a warp. */
    private var lastClickMillis = 0L
    private var gapJitter = 0.0
    private var firedWarp = false
    private var clickedFrom: Vec3? = null
    private var expectedMove = 0.0
    private var expectedLanding: Vec3? = null
    private var waitedTicks = 0

    /** A new trip: the reach is trusted fully again. */
    fun resetTrip() {
        reachScale = 1.0
        landingErrors = 0
    }

    /** Whether enough time has passed since the last teleport click for another of this kind (see [TeleportGap]). */
    fun gapPassed(warp: Boolean, hopTicks: Int, warpTicks: Int): Boolean =
        Util.getMillis() - lastClickMillis >= TeleportGap.minMillis(warp, hopTicks, warpTicks, gapJitter)

    /** Whether a warp has crouched long enough: [sneakTicks] counted by the owner, the pose visible on the client. */
    fun crouchReady(sneakTicks: Int, player: LocalPlayer): Boolean = sneakTicks >= profile.sneakTicks && player.isShiftKeyDown

    /** The crouch ticks a warp starts from: the full count when the profile credits a crouch already held. */
    fun startingSneakTicks(player: LocalPlayer): Int =
        if (profile.creditHeldCrouch && player.isShiftKeyDown) profile.sneakTicks - 1 else 0

    /** One right click with the teleport item, logged, and the landing it is expected at. */
    fun fire(client: Minecraft, player: LocalPlayer, distance: Double, landing: Vec3?, warp: Boolean) {
        expectedLanding = landing
        val now = Util.getMillis()
        log("teleport click kind=${if (warp) "warp" else "hop"} sinceLastMs=${if (lastClickMillis == 0L) -1 else now - lastClickMillis} distance=${fmt(distance)}")
        lastClickMillis = now
        gapJitter = if (profile.gapJitter) ThreadLocalRandom.current().nextDouble() else 0.0
        firedWarp = warp
        // A click, not a hold: the button goes down and up in the same tick, so it can never be down across one.
        SimulatedMouse.press(client, SimulatedMouse.Button.RIGHT)
        SimulatedMouse.release(client, SimulatedMouse.Button.RIGHT)
        clickedFrom = player.position()
        expectedMove = distance
        waitedTicks = 0
    }

    /** One tick of waiting for the click to move the player; [baseReach] is the item's reach, for the trim line. */
    fun awaitLanding(client: Minecraft, player: LocalPlayer, baseReach: Double): Landing {
        waitedTicks++
        // Moved a fair way: a landing that fell short of the plan (a block in the way the plan did not see) is a landing all the same,
        // and waiting out the rest of the time for a distance it will never cover is a pause for nothing.
        if (landed(player.position().distanceTo(clickedFrom!!), expectedMove)) {
            val planned = expectedLanding
            if (planned != null) {
                val error = player.position().distanceTo(planned)
                log(
                    "teleport landed kind=${if (firedWarp) "warp" else "hop"} predicted=${fmt(planned.x)},${fmt(planned.y)},${fmt(planned.z)} " +
                        "actual=${fmt(player.x)},${fmt(player.y)},${fmt(player.z)} err=${fmt(error)} ticks=$waitedTicks",
                )
                // Landings that keep falling more than a block off the plan: the item goes less far than it is believed to.
                if (error > LANDING_ERROR && ++landingErrors >= 2 && reachScale > MIN_REACH_SCALE) {
                    reachScale = max(MIN_REACH_SCALE, reachScale * 0.9)
                    landingErrors = 0
                    log("teleport reach trimmed scale=${fmt(reachScale)} reach=${fmt(baseReach * reachScale)}")
                }
            }
            expectedLanding = null
            return Landing.LANDED
        }
        if (timedOut(waitedTicks, pingTicks(client, player))) {
            expectedLanding = null
            return Landing.TIMED_OUT
        }
        return Landing.FLYING
    }

    companion object {
        /** A click has gone off once the player is this far from where it was made, if the plan was for less than twice as much. */
        const val MIN_LANDED_MOVE = 1.5
        const val LANDING_ERROR = 1.5
        const val MIN_REACH_SCALE = 0.6
        const val LANDING_TIMEOUT_TICKS = 30

        @JvmStatic
        fun landed(moved: Double, expectedMove: Double): Boolean = moved >= min(expectedMove * 0.5, MIN_LANDED_MOVE)

        @JvmStatic
        fun timedOut(waitedTicks: Int, pingTicks: Int): Boolean = waitedTicks > LANDING_TIMEOUT_TICKS + 2 * pingTicks

        /** The round trip to the server in ticks, which is how much later than the click it acts on it. */
        @JvmStatic
        fun pingTicks(client: Minecraft, player: LocalPlayer): Int {
            val connection = client.connection ?: return 0
            val info = connection.getPlayerInfo(player.uuid)
            return if (info == null) 0 else Math.round(info.latency / 50.0).toInt()
        }

        private fun fmt(value: Double): String = String.format(java.util.Locale.ROOT, "%.1f", value)
    }
}
