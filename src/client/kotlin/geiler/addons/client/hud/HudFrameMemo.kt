package geiler.addons.client.hud

/**
 * Builds a HUD value once per draw pass. `HudManager` asks an element for `visible()`, `width()`, `height()` and
 * `render()` back to back, so a naive element rebuilds, sorts and formats its rows 3 to 5 times per frame. The
 * built value is reused while the next [get] comes within [ttlNanos] (a draw pass is well under a millisecond),
 * so a value is at most [ttlNanos] stale and is rebuilt on the next frame. Client-thread only.
 */
class HudFrameMemo<T>(
    private val ttlNanos: Long = DRAW_PASS_NANOS,
    private val nanos: () -> Long = System::nanoTime,
    private val build: () -> T,
) {
    private var value: T? = null
    private var builtAt = 0L
    private var has = false

    fun get(): T {
        val now = nanos()
        if (has && now - builtAt in 0..ttlNanos) {
            @Suppress("UNCHECKED_CAST")
            return value as T
        }
        val built = build()
        value = built
        builtAt = now
        has = true
        return built
    }

    fun invalidate() {
        has = false
        value = null
    }

    companion object {
        const val DRAW_PASS_NANOS = 3_000_000L
    }
}
