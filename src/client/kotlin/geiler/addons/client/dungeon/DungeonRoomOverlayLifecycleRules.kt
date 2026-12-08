package geiler.addons.client.dungeon

/** Client lifecycle disposition for the room-map overlay. */
object DungeonRoomOverlayLifecycleRules {
    enum class TickDisposition { RESET_SESSION, PAUSE_DISABLED, ACTIVE }

    private const val MAP_REFRESH_INTERVAL_TICKS = 5

    @JvmStatic
    fun tickDisposition(
        moduleEnabled: Boolean,
        inDungeon: Boolean,
        clientReady: Boolean,
    ): DungeonRoomOverlayLifecycleRules.TickDisposition {
        if (!inDungeon || !clientReady) return DungeonRoomOverlayLifecycleRules.TickDisposition.RESET_SESSION
        return if (moduleEnabled) DungeonRoomOverlayLifecycleRules.TickDisposition.ACTIVE
        else DungeonRoomOverlayLifecycleRules.TickDisposition.PAUSE_DISABLED
    }

    @JvmStatic
    fun hasRenderableMapLayout(snapshotAvailable: Boolean, authoritativeMap: Boolean, verifiedRoomCoreFallback: Boolean): Boolean =
        snapshotAvailable && (authoritativeMap || verifiedRoomCoreFallback)

    @JvmStatic
    fun mapRefreshDue(activeTick: Int): Boolean = activeTick % MAP_REFRESH_INTERVAL_TICKS == 0

    /** Tick counter value after a reset, so the next active tick projects the map at once. */
    @JvmStatic
    fun firstRefreshTick(): Int = MAP_REFRESH_INTERVAL_TICKS - 1

    /** Mort's map line, sent when the run starts and Hypixel hands out the map item. */
    @JvmStatic
    fun isRunStartCue(message: String?): Boolean = message != null &&
        message.lowercase(java.util.Locale.ROOT).contains("mort: here, i found this map when i first entered the dungeon.")
}
