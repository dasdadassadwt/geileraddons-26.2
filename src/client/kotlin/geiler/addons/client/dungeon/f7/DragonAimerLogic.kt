package geiler.addons.client.dungeon.f7

/** HUD text rules of the dragon stack aimer. */
object DragonAimerLogic {
    const val MAX_REMAINING_TICKS = 120

    /** Green when far from the run window, red when it is close; [max] is the full range. */
    @JvmStatic
    fun colorForNumber(num: Double, max: Double): String = when {
        num >= max * 0.75 -> "§2"
        num >= max * 0.50 -> "§e"
        num >= max * 0.25 -> "§6"
        else -> "§4"
    }

    /**
     * Milliseconds until the run should start, as a colored string, "§bNOW" once it is due, or null while there is
     * nothing to show. [remainingTicks] counts to the dragon's spawn, [flightTicks] is the arrow's flight time.
     */
    @JvmStatic
    fun hudText(remainingTicks: Int, flightTicks: Double, pingMillis: Double, offsetMillis: Int): String? {
        // A dragon spawns 100 ticks after its burst; more means the tick clock restarted under a stored spawn tick.
        if (remainingTicks <= 0 || remainingTicks > MAX_REMAINING_TICKS) return null
        val ttl = ((remainingTicks - flightTicks) * 50 - pingMillis).toInt() + offsetMillis
        if (ttl < -1000) return null
        if (ttl < 0) return "§bNOW"
        return colorForNumber(ttl.toDouble(), 5000.0) + ttl
    }
}
