package geiler.addons.client.dungeon.helpers

import geiler.addons.client.utility.ClientThread
import net.minecraft.client.Minecraft

/**
 * The one server tick clock. Packet hooks feed it, the client tick advances it, and every feature that counts server
 * ticks reads [count] (through a [ServerTickPump]) instead of keeping its own counter. Client thread only.
 */
object ServerTickClock {
    private val counter = DungeonServerTickCounter()

    /** Ping packet from the server; negative ids are the server-tick fallback signal. */
    @JvmStatic
    fun onPing(packetId: Long) {
        val client = Minecraft.getInstance()
        if (!ClientThread.here { onPing(packetId) }) return
        counter.observePingId(packetId)
    }

    /** World-time packet (once per second); anchors the clock on the server's own game time. */
    @JvmStatic
    fun onGameTime(gameTime: Long) {
        val client = Minecraft.getInstance()
        if (!ClientThread.here { onGameTime(gameTime) }) return
        counter.observeGameTime(gameTime)
    }

    @JvmStatic
    fun onClientTick() = counter.onClientTick()

    /** Server ticks since the clock last reset; monotonic between resets. */
    @JvmStatic
    fun count(): Long = counter.count()

    /** Raw server tick pings since the last reset (Relic Timer, as Devonian and Odin count). */
    @JvmStatic
    fun pingCount(): Long = counter.pingCount()

    @JvmStatic
    fun reset() = counter.reset()
}
