package geiler.addons.client.hunting

import java.util.Locale

/**
 * Best Hunting Method: ranks huntable shards by coins per hour from the player's own kill rates and Hunting Fortune.
 * The rates come from the user-filled `hunting-methods.json`; a shard without a rate or a price is listed as missing,
 * never guessed. Pure so the ranking can be checked offline.
 */
object HuntingMethods {
    data class Method @JvmOverloads constructor(
        val shardId: String,
        val name: String,
        val mob: String,
        val location: String,
        /** Kills (or catches) per hour; null until the user fills it in. */
        val killsPerHour: Double?,
        /** Shards per kill before Hunting Fortune. */
        val shardsPerKill: Double,
        /** Id of the [Group] this shard is hunted with, or null. */
        val group: String? = null,
        /** Per-shard Hunter Fortune override; null falls back to the group's fortune, then the global value. */
        val fortune: Double? = null,
    )

    /**
     * Shards obtained together (one place, one method). [killsPerHour] is the group's total: members without their own
     * rate share what the members with a rate leave of it, evenly.
     */
    data class Group @JvmOverloads constructor(
        val id: String,
        val name: String,
        val killsPerHour: Double?,
        /** Per-group Hunter Fortune default for members without their own; null falls back to the global value. */
        val fortune: Double? = null,
        /** When true, only the group header row is shown in the table view. */
        val collapsed: Boolean = false,
    )

    class Ranked(val method: Method, val price: Double, val perHour: Double, val lostPerHour: Double)

    /** Effective Hunter Fortune for a row: its own value, else its group's value, else the global value. */
    @JvmStatic
    fun effectiveFortune(own: Double?, groupFortune: Double?, globalFortune: Double): Double =
        (own ?: groupFortune ?: globalFortune).coerceAtLeast(0.0)

    /** Expected shards per kill after applying Hunter Fortune (100 fortune doubles the drop). */
    @JvmStatic
    fun effectiveShardsPerKill(base: Double, fortune: Double): Double =
        base * (1.0 + fortune.coerceAtLeast(0.0) / 100.0)

    /** Hunting Fortune adds shards like other fortunes: 100 fortune doubles the drop. */
    @JvmStatic
    fun shardsPerHour(method: Method, fortune: Double): Double =
        (method.killsPerHour ?: 0.0) * effectiveShardsPerKill(method.shardsPerKill, fortune)

    @JvmStatic
    fun rank(methods: List<Method>, prices: Map<String, ShardPrice>, fortune: Double, offers: Boolean): List<Ranked> {
        val scored = methods.mapNotNull { m ->
            val rate = m.killsPerHour ?: return@mapNotNull null
            if (rate <= 0.0) return@mapNotNull null
            val each = prices[m.shardId]?.each(offers) ?: return@mapNotNull null
            if (each <= 0.0) return@mapNotNull null
            m to shardsPerHour(m, fortune) * each * (1.0 - ShardValue.TAX)
        }.sortedWith(compareByDescending<Pair<Method, Double>> { it.second }.thenBy { it.first.shardId })
        val best = scored.firstOrNull()?.second ?: 0.0
        return scored.map { (m, perHour) ->
            val p = prices.getValue(m.shardId)
            Ranked(m, p.each(offers), perHour, best - perHour)
        }
    }

    /** `id: reason` for every shard that could not be ranked. */
    @JvmStatic
    fun unranked(methods: List<Method>, prices: Map<String, ShardPrice>): List<String> = methods.mapNotNull { m ->
        when {
            m.killsPerHour == null || m.killsPerHour <= 0.0 -> "${m.shardId}: no kills/hour yet"
            (prices[m.shardId]?.let { maxOf(it.instantSell, it.sellOffer) } ?: 0.0) <= 0.0 -> "${m.shardId}: no price"
            else -> null
        }
    }

    /**
     * [methods] with each grouped shard's effective kill rate: its own rate, else an even share of the group total
     * left after the members that have a rate (never below 0); null when neither is known.
     */
    @JvmStatic
    fun resolve(methods: List<Method>, groups: List<Group>): List<Method> {
        val byId = groups.associateBy { it.id }
        return methods.map { m ->
            val group = m.group?.let(byId::get) ?: return@map m
            if (m.killsPerHour != null && m.killsPerHour > 0.0) return@map m
            val total = group.killsPerHour?.takeIf { it > 0.0 } ?: return@map m
            val members = methods.filter { it.group == group.id }
            val set = members.mapNotNull { it.killsPerHour?.takeIf { k -> k > 0.0 } }
            val unset = members.size - set.size
            m.copy(killsPerHour = ((total - set.sum()) / unset).coerceAtLeast(0.0))
        }
    }

    /**
     * One screen row: a shard, or a group header ([group] set, its [method] stands for the group). [inGroup] names the
     * group of a member row; [split] marks a member whose rate is its share of the group total. NaN is not known.
     */
    class Row @JvmOverloads constructor(
        val method: Method,
        val perHour: Double,
        val fortune: Double,
        val sellOffer: Double,
        val instantSell: Double,
        val avg3: Double,
        val avg7: Double,
        val group: Group? = null,
        val inGroup: String? = null,
        val split: Boolean = false,
        val fortuneOwn: Boolean = false,
        val fortuneMin: Double = fortune,
        val fortuneMax: Double = fortune,
        val effectiveShardsPerKill: Double = Double.NaN,
        val isBest: Boolean = false,
        /** Coins per hour at the instant-sell price; [perHour] is at the sell-offer price. */
        val perHourInsta: Double = Double.NaN,
    ) {
        val ranked: Boolean get() = !perHour.isNaN()
    }

    enum class Column(val label: String) {
        SHARD("Shard"), PER_HOUR("Offer/h"), INSTA_PER_HOUR("Insta/h"), FORTUNE("Fortune"), OFFER("Offer"), INSTA("Insta"),
        AVG3("3d avg"), AVG7("7d avg"), KILLS("Kills/h"), SHARDS_PER_KILL("Shards/kill"),
    }

    const val GROUP_PREFIX = "group:"

    /**
     * Every shard as a row, and a header row per group with at least one member. Coins per hour of a group is the sum
     * of its ranked members, once at sell-offer prices ([Row.perHour], which also ranks) and once at instant-sell prices
     * ([Row.perHourInsta]). Group Offer/Insta are left empty (`NaN`, shard-specific); group 3d/7d avg are the total
     * Coins/h computed from each member's 3d/7d average price (`sum(shardsPerHour * avgPrice * (1 - TAX))`).
     */
    @JvmStatic
    @JvmOverloads
    fun table(
        methods: List<Method>, prices: Map<String, ShardPrice>, globalFortune: Double,
        average: (String, Int) -> Double, groups: List<Group> = emptyList(),
    ): List<Row> {
        val live = groups.filter { g -> methods.any { it.group == g.id } }
        val liveById = live.associateBy { it.id }
        val plain = methods.map { if (it.group != null && it.group !in liveById) it.copy(group = null) else it }
        val resolved = resolve(plain, live)

        val memberFortune = HashMap<String, Double>(resolved.size)
        val memberEffSpk = HashMap<String, Double>(resolved.size)
        val memberSph = HashMap<String, Double>(resolved.size)
        val memberAvg3 = HashMap<String, Double>(resolved.size)
        val memberAvg7 = HashMap<String, Double>(resolved.size)
        val perHour = HashMap<String, Double>(resolved.size)
        val perHourInsta = HashMap<String, Double>(resolved.size)

        for (r in resolved) {
            val g = r.group?.let(liveById::get)
            val f = effectiveFortune(r.fortune, g?.fortune, globalFortune)
            val spk = effectiveShardsPerKill(r.shardsPerKill, f)
            val rate = r.killsPerHour?.takeIf { it > 0.0 }
            val sph = if (rate != null) rate * spk else 0.0
            val each = prices[r.shardId]?.each(true)?.takeIf { it > 0.0 }
            val eachInsta = prices[r.shardId]?.each(false)?.takeIf { it > 0.0 }
            memberFortune[r.shardId] = f
            memberEffSpk[r.shardId] = spk
            memberSph[r.shardId] = sph
            memberAvg3[r.shardId] = average(r.shardId, 3)
            memberAvg7[r.shardId] = average(r.shardId, 7)
            perHour[r.shardId] = if (rate == null || each == null) Double.NaN else sph * each * (1.0 - ShardValue.TAX)
            perHourInsta[r.shardId] = if (rate == null || eachInsta == null) Double.NaN else sph * eachInsta * (1.0 - ShardValue.TAX)
        }

        fun groupSum(id: String, byShard: Map<String, Double>): Double {
            val known = resolved.filter { it.group == id }.map { byShard.getValue(it.shardId) }.filter { !it.isNaN() }
            return if (known.isEmpty()) Double.NaN else known.sum()
        }
        val groupPerHour = live.associate { g -> g.id to groupSum(g.id, perHour) }
        val groupPerHourInsta = live.associate { g -> g.id to groupSum(g.id, perHourInsta) }
        val units = resolved.filter { it.group == null }.map { perHour.getValue(it.shardId) } + groupPerHour.values
        val best = units.filter { !it.isNaN() }.maxOrNull() ?: Double.NaN
        fun isBestUnit(value: Double) = !value.isNaN() && !best.isNaN() && value >= best

        fun groupAvgPerHour(members: List<Method>, avgOf: (Method) -> Double): Double {
            var sum = 0.0
            var any = false
            for (m in members) {
                val sph = memberSph[m.shardId] ?: 0.0
                val avg = avgOf(m)
                if (sph > 0.0 && !avg.isNaN() && avg > 0.0) {
                    sum += sph * avg * (1.0 - ShardValue.TAX)
                    any = true
                }
            }
            return if (any) sum else Double.NaN
        }

        val rows = ArrayList<Row>()
        for (g in live) {
            val membersPlain = plain.filter { it.group == g.id }
            val membersResolved = resolved.filter { it.group == g.id }
            val memberFortunes = membersResolved.map { memberFortune.getValue(it.shardId) }
            val fMin = memberFortunes.minOrNull() ?: (g.fortune ?: globalFortune).coerceAtLeast(0.0)
            val fMax = memberFortunes.maxOrNull() ?: fMin
            val headerFortune = g.fortune?.coerceAtLeast(0.0)
                ?: if (memberFortunes.isNotEmpty()) memberFortunes.average() else globalFortune.coerceAtLeast(0.0)
            val rateSum = membersResolved.sumOf { it.killsPerHour?.takeIf { k -> k > 0.0 } ?: 0.0 }
            val headerSpk = if (membersResolved.isEmpty()) Double.NaN else if (rateSum > 0.0) {
                membersResolved.sumOf { m ->
                    val k = m.killsPerHour?.takeIf { it > 0.0 } ?: 0.0
                    memberEffSpk.getValue(m.shardId) * k
                } / rateSum
            } else {
                membersResolved.map { memberEffSpk.getValue(it.shardId) }.average()
            }
            val headerAvg3 = groupAvgPerHour(membersResolved) { m -> memberAvg3.getValue(m.shardId) }
            val headerAvg7 = groupAvgPerHour(membersResolved) { m -> memberAvg7.getValue(m.shardId) }
            val header = Method(
                GROUP_PREFIX + g.id, g.name,
                membersPlain.joinToString(", ") { it.mob.ifBlank { it.name } },
                membersPlain.map { it.location }.filter { it.isNotBlank() }.distinct().joinToString(", "),
                g.killsPerHour, 1.0, fortune = g.fortune,
            )
            val value = groupPerHour.getValue(g.id)
            rows.add(
                Row(
                    header, value, headerFortune, Double.NaN, Double.NaN, headerAvg3, headerAvg7,
                    group = g, fortuneOwn = g.fortune != null, fortuneMin = fMin, fortuneMax = fMax,
                    effectiveShardsPerKill = headerSpk, isBest = isBestUnit(value), perHourInsta = groupPerHourInsta.getValue(g.id),
                ),
            )
        }
        for ((m, r) in plain.zip(resolved)) {
            val p = prices[m.shardId]
            val value = perHour.getValue(m.shardId)
            val f = memberFortune.getValue(m.shardId)
            rows.add(
                Row(
                    r, value, f,
                    p?.sellOffer?.takeIf { it > 0.0 } ?: Double.NaN,
                    p?.instantSell?.takeIf { it > 0.0 } ?: Double.NaN,
                    memberAvg3.getValue(m.shardId),
                    memberAvg7.getValue(m.shardId),
                    inGroup = m.group,
                    split = m.group != null && (m.killsPerHour ?: 0.0) <= 0.0 && r.killsPerHour != null,
                    fortuneOwn = m.fortune != null,
                    effectiveShardsPerKill = memberEffSpk.getValue(m.shardId),
                    isBest = m.group == null && isBestUnit(value),
                    perHourInsta = perHourInsta.getValue(m.shardId),
                ),
            )
        }
        return rows
    }

    /**
     * Rows whose shard, mob or place contains [query] (any case), sorted by [column]; unknown values go last. A group
     * and its members move as one unit (header first, members by name); a hit in any of them keeps the unit.
     * Collapsed groups emit only their header row.
     */
    @JvmStatic
    fun view(rows: List<Row>, query: String, column: Column, descending: Boolean): List<Row> {
        val q = query.trim().lowercase(Locale.ROOT)
        fun hit(r: Row) = listOf(r.method.name, r.method.mob, r.method.location, r.method.shardId).any { it.lowercase(Locale.ROOT).contains(q) }
        val members = rows.filter { it.inGroup != null }.groupBy { it.inGroup }
        val units = rows.filter { it.inGroup == null }.map { lead ->
            listOf(lead) + (lead.group?.let { g -> members[g.id].orEmpty().sortedBy { it.method.name.lowercase(Locale.ROOT) } } ?: emptyList())
        }.filter { unit -> q.isEmpty() || unit.any(::hit) }
        val sorted = if (column == Column.SHARD) {
            val byName = units.sortedBy { it[0].method.name.lowercase(Locale.ROOT) }
            if (descending) byName.reversed() else byName
        } else {
            val value: (Row) -> Double = when (column) {
                Column.PER_HOUR -> { r -> r.perHour }
                Column.INSTA_PER_HOUR -> { r -> r.perHourInsta }
                Column.FORTUNE -> { r -> r.fortune }
                Column.OFFER -> { r -> r.sellOffer }
                Column.INSTA -> { r -> r.instantSell }
                Column.AVG3 -> { r -> r.avg3 }
                Column.AVG7 -> { r -> r.avg7 }
                Column.KILLS -> { r -> r.method.killsPerHour ?: Double.NaN }
                Column.SHARDS_PER_KILL -> { r -> r.effectiveShardsPerKill }
                Column.SHARD -> { _ -> 0.0 }
            }
            val known = units.filter { !value(it[0]).isNaN() }
                .sortedWith(compareBy<List<Row>> { value(it[0]) }.thenBy { it[0].method.shardId })
            (if (descending) known.reversed() else known) + units.filter { value(it[0]).isNaN() }
        }
        return sorted.flatMap { unit ->
            if (unit[0].group?.collapsed == true) listOf(unit[0]) else unit
        }
    }

    /** The starting table is empty: the player adds the shards they hunt from the picker. */
    @JvmStatic
    fun defaults(): List<Method> = emptyList()

    /** [methods] with shard [id] added (no rate yet), unless it is listed already. */
    @JvmStatic
    fun add(methods: List<Method>, id: String, name: String): List<Method> =
        if (methods.any { it.shardId == id }) methods else methods + Method(id, name, "", "", null, 1.0)

    /** [methods] without shard [id]. */
    @JvmStatic
    fun remove(methods: List<Method>, id: String): List<Method> = methods.filter { it.shardId != id }
}
