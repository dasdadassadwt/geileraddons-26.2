package geiler.addons.client.cosmetics

/**
 * Per-entity state map pruned by monotonic wall time (`System.nanoTime()`) instead of entity age.
 * Two rendered entities can have arbitrarily different entity ages (`tickCount`), so pruning against
 * a single shared entity-age clock would evict live players every frame.
 */
class EntityStateStore<T> @JvmOverloads constructor(
    private val ttlNanos: Long,
    private val maxEntries: Int = Int.MAX_VALUE,
    private val clock: () -> Long = System::nanoTime,
    private val pruneIntervalNanos: Long = ttlNanos,
) {
    private class Slot<T>(val value: T, var lastSeenNanos: Long)

    private val entries = HashMap<Int, Slot<T>>()
    private var lastPruneNanos: Long = clock()

    fun get(id: Int): T? = entries[id]?.value

    fun put(id: Int, value: T) {
        val now = clock()
        entries[id] = Slot(value, now)
        pruneIfDue(now)
    }

    fun getOrPut(id: Int, factory: () -> T): T {
        val now = clock()
        val slot = entries[id]
        val value = if (slot != null) {
            slot.lastSeenNanos = now
            slot.value
        } else {
            val created = factory()
            entries[id] = Slot(created, now)
            created
        }
        pruneIfDue(now)
        return value
    }

    fun touch(id: Int) {
        val slot = entries[id] ?: return
        val now = clock()
        slot.lastSeenNanos = now
        pruneIfDue(now)
    }

    fun remove(id: Int): T? = entries.remove(id)?.value

    fun clear() {
        entries.clear()
        lastPruneNanos = clock()
    }

    fun size(): Int = entries.size

    fun values(): Collection<T> = entries.values.map { it.value }

    @JvmOverloads
    fun pruneIfDue(now: Long = clock()) {
        if (now - lastPruneNanos >= pruneIntervalNanos || entries.size > maxEntries) {
            pruneNow(now)
        }
    }

    @JvmOverloads
    fun pruneNow(now: Long = clock()) {
        lastPruneNanos = now
        entries.values.removeIf { now - it.lastSeenNanos > ttlNanos }
        while (entries.size > maxEntries) {
            val oldest = entries.entries.minByOrNull { it.value.lastSeenNanos } ?: break
            entries.remove(oldest.key)
        }
    }
}
