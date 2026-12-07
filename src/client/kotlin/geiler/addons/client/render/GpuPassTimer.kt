package geiler.addons.client.render

import com.mojang.blaze3d.systems.GpuQueryPool
import com.mojang.blaze3d.systems.RenderSystem

/**
 * Once-per-second GPU time of a group of render passes, from a two-entry timestamp query pool: call [start] before the
 * first pass, write timestamp 0 at its start and 1 at the end of the last pass, and read [gpuMillis]. Devices without
 * timestamp queries leave it at -1. Render thread only.
 */
class GpuPassTimer {
    var gpuMillis = -1.0
        private set
    private var pool: GpuQueryPool? = null
    private var pending = false
    private var unsupported = false
    private var lastNanos = 0L

    /** The pool to write timestamps into this frame, or null when this frame is not timed. */
    fun start(): GpuQueryPool? {
        if (unsupported) return null
        return try {
            val p = pool ?: RenderSystem.getDevice().createTimestampQueryPool(2).also { pool = it }
            if (pending) {
                val values = p.getValues(0, 2)
                if (values[0].isPresent && values[1].isPresent) {
                    gpuMillis = (values[1].asLong - values[0].asLong) / 1e6
                    pending = false
                }
                return null
            }
            val now = System.nanoTime()
            if (now - lastNanos < 1_000_000_000L) return null
            lastNanos = now
            pending = true
            p
        } catch (_: RuntimeException) {
            unsupported = true
            null
        }
    }

    fun close() {
        pool?.close()
        pool = null
        pending = false
    }
}
