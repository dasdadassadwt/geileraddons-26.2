package geiler.addons.client.profit

import geiler.addons.client.hunting.HuntingProfitRules
import geiler.addons.client.slayer.SlayerProfitRules

/** Takes the totals of the trackers this one replaced into the new format. The old files are left untouched. */
object ProfitImports {
    class Target(val key: String, val name: String)

    /**
     * The old hunting total had shards by name plus one mob count and one hunting time. Shards go to their own
     * sub-activity; mobs and time are split by each sub-activity's share of the shards.
     */
    @JvmStatic
    fun hunting(data: ProfitRules.Data, old: HuntingProfitRules.TotalTime, targetOf: (String) -> Target, idOf: (String) -> String) {
        val total = old.total()
        if (total <= 0) return
        val shards = LinkedHashMap<String, Long>()
        for ((name, amount) in old.counts) {
            val target = targetOf(name)
            data.bucket(target.key, target.name).items.merge(idOf(name), amount.toLong(), Long::plus)
            shards.merge(target.key, amount.toLong(), Long::plus)
        }
        for ((key, amount) in shards) {
            val bucket = data.buckets.getValue(key)
            val share = amount.toDouble() / total
            bucket.activeMs += (old.activeMs * share).toLong()
            bucket.counters.merge("mobs", Math.round(old.mobs * share).toDouble(), Double::plus)
            bucket.counters.merge("shards", amount.toDouble(), Double::plus)
        }
    }

    @JvmStatic
    fun slayer(data: ProfitRules.Data, old: SlayerProfitRules.Data) {
        for ((key, stats) in old.types) {
            val type = SlayerProfitRules.Type.entries.firstOrNull { it.name == key } ?: continue
            val bucket = data.bucket(key, "${type.display} Slayer")
            for ((id, amount) in stats.items) bucket.items.merge(id, amount, Long::plus)
            bucket.counters.merge("bosses", stats.bosses.toDouble(), Double::plus)
            bucket.spent += stats.questCost
            bucket.activeMs += stats.activeMs
        }
    }
}
