package geiler.addons.client.dungeon

import geiler.addons.client.utility.DurationText
import java.util.Locale
import java.util.function.BiConsumer
import java.util.function.Consumer
import java.util.function.LongSupplier

/**
 * Member stats for Party Finder Listings and Custom Party Finder. Listed players wait in one bounded queue with the
 * hovered party prioritized in front; [shared] runs up to [SHARED_CONCURRENCY] lookups in parallel and prefetches
 * Mojang UUIDs in bulk so whole Party Finder pages populate quickly. Client thread only.
 */
class PartyMemberStats @JvmOverloads constructor(
    private val fetch: BiConsumer<String, Consumer<DungeonStats?>>,
    private val clock: LongSupplier,
    private val maxInFlight: Int = 1,
    private val prefetch: Consumer<List<String>>? = null,
) {
    /** [stats] is null when the lookup failed. */
    class Entry(val stats: DungeonStats?, val at: Long)

    class Choice(val cata: Boolean, val secrets: Boolean, val average: Boolean, val magicalPower: Boolean, val personalBest: Boolean) {
        fun any() = cata || secrets || average || magicalPower || personalBest
    }

    /** One shown value; [color] is RGB. */
    class Part(val text: String, val color: Int)

    private val queue = ArrayList<String>()
    private val inFlight = LinkedHashSet<String>()
    private val entries = object : LinkedHashMap<String, Entry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>) = size > MAX_ENTRIES
    }

    var done = 0
        private set
    var failed = 0
        private set

    fun queued(): Int = queue.size

    fun get(name: String): Entry? = entries[key(name)]

    /** Queues every name that has no fresh answer. */
    fun want(names: List<String>) {
        val added = ArrayList<String>()
        for (name in names) {
            val key = key(name)
            if (needed(key) && key !in queue && queue.size < MAX_QUEUE) {
                queue.add(key)
                added.add(name)
            }
        }
        if (added.isNotEmpty()) prefetch?.accept(added)
        pump()
    }

    /** Moves [names] to the front, in order. */
    fun prioritize(names: List<String>) {
        var at = 0
        for (name in names) {
            val key = key(name)
            if (!needed(key)) continue
            queue.remove(key)
            queue.add(at++, key)
        }
        pump()
    }

    /** Forgets what is still queued; answers already received stay. */
    fun drop() = queue.clear()

    private fun key(name: String) = name.lowercase(Locale.ROOT)

    private fun needed(key: String): Boolean {
        if (key in inFlight) return false
        val entry = entries[key] ?: return true
        return clock.asLong - entry.at >= if (entry.stats == null) FAILURE_TTL_MS else RESULT_TTL_MS
    }

    private fun pump() {
        val limit = maxInFlight.coerceAtLeast(1)
        while (inFlight.size < limit) {
            val next = queue.removeFirstOrNull() ?: return
            inFlight.add(next)
            fetch.accept(next, Consumer { stats ->
                entries[next] = Entry(stats, clock.asLong)
                if (stats == null) failed++ else done++
                inFlight.remove(next)
                pump()
            })
        }
    }

    companion object {
        private const val RESULT_TTL_MS = 5 * 60_000L
        private const val FAILURE_TTL_MS = 60_000L
        private const val MAX_ENTRIES = 256
        private const val MAX_QUEUE = 128
        private const val SHARED_CONCURRENCY = 6
        private const val WHITE = 0xFFFFFF
        private const val GRAY = 0xAAAAAA

        @JvmStatic
        val shared by lazy {
            PartyMemberStats(
                { name, callback -> DungeonStatsService.fetch(name) { callback.accept(it.stats) } },
                System::currentTimeMillis,
                SHARED_CONCURRENCY,
                { names -> DungeonStatsService.prefetchUuids(names) },
            )
        }

        /** The enabled values for one member, in display order. [entry] null means still loading. */
        @JvmStatic
        fun parts(entry: Entry?, floor: DungeonFloor?, choice: Choice): List<Part> {
            if (!choice.any()) return emptyList()
            if (entry == null) return listOf(Part("…", GRAY))
            val s = entry.stats ?: return listOf(Part("?", GRAY))
            val out = ArrayList<Part>()
            fun add(field: DungeonStats.DataField, color: Int, text: () -> String) {
                out.add(if (s.has(field)) Part(text(), color) else Part("?", GRAY))
            }
            if (choice.cata) {
                add(DungeonStats.DataField.CATACOMBS_LEVEL, PartyFinderListing.levelColor(s.catacombsLevel()) and 0xFFFFFF) { "C${s.catacombsLevel()}" }
            }
            if (choice.secrets) add(DungeonStats.DataField.SECRETS, 0x55FFFF) { short(s.totalSecrets()) }
            if (choice.average) add(DungeonStats.DataField.RUNS, 0xFFFF55) { String.format(Locale.ROOT, "%.1f", s.secretAverage()) }
            if (choice.magicalPower) add(DungeonStats.DataField.MAGICAL_POWER, 0xFF55FF) { "MP ${s.magicalPower()}" }
            if (choice.personalBest && floor != null) {
                out.add(
                    if (s.hasPersonalBest(floor)) Part(DurationText.clock(s.fastestSPlusSeconds(floor)), WHITE)
                    else Part("no PB", GRAY),
                )
            }
            return out
        }

        private fun short(value: Long): String = if (value >= 1000) String.format(Locale.ROOT, "%.1fk", value / 1000.0) else value.toString()
    }
}
