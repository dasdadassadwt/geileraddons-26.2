package geiler.addons.client.sim

import geiler.addons.client.dungeon.helpers.DungeonMaskProcTimers

/** Pure timing of the simulator's start countdown, Goldor death ticks and simulated mask procs. */
object DeviceSimSchedule {
    const val COUNTDOWN_TICKS = 60
    const val GOLDOR_PERIOD = 60
    const val MAX_PING = 1000L

    private val PROCS = listOf(
        DungeonMaskProcTimers.Proc.BONZO, DungeonMaskProcTimers.Proc.SPIRIT, DungeonMaskProcTimers.Proc.PHOENIX,
    )

    /** The second shown with [ticksLeft] countdown ticks to go: 3, 2, 1, then 0 (start). */
    @JvmStatic
    fun countdownSecond(ticksLeft: Int): Int = if (ticksLeft <= 0) 0 else (ticksLeft + 19) / 20

    /** Ticks to the next Goldor death tick after [ticks] sim ticks, from 60 down to 1. */
    @JvmStatic
    fun goldorTicksLeft(ticks: Long): Int = (GOLDOR_PERIOD - ticks % GOLDOR_PERIOD).toInt()

    @JvmStatic
    fun deathTick(ticks: Long): Boolean = ticks > 0 && ticks % GOLDOR_PERIOD == 0L

    /** The mask that procs on death tick number [index] (from 0); later death ticks proc nothing. */
    @JvmStatic
    fun procOn(index: Int): DungeonMaskProcTimers.Proc? = PROCS.getOrNull(index)

    /** A ping typed after the command wins over the module's Artificial Ping setting. */
    @JvmStatic
    fun effectivePing(commandPing: Long?, settingPing: Int): Long =
        (commandPing ?: settingPing.toLong()).coerceIn(0L, MAX_PING)
}
