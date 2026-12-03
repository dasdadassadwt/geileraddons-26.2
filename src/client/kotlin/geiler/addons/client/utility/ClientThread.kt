package geiler.addons.client.utility

import net.minecraft.client.Minecraft

/** The client-thread hand-off every packet, chat and worker entry point needs. */
object ClientThread {
    /**
     * True when the caller already runs on the client thread. Otherwise [again] is queued there and false is
     * returned, so the caller can `return`: `if (!ClientThread.here { onChat(text) }) return`.
     */
    inline fun here(crossinline again: () -> Unit): Boolean {
        val client = Minecraft.getInstance()
        if (client.isSameThread) return true
        client.execute { again() }
        return false
    }

    /** Runs [action] now on the client thread, or queues it there. */
    @JvmStatic
    fun run(action: Runnable) {
        val client = Minecraft.getInstance()
        if (client.isSameThread) action.run() else client.execute(action)
    }
}
