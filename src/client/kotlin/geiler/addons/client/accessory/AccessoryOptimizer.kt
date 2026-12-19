package geiler.addons.client.accessory

import com.google.gson.JsonObject
import geiler.addons.client.pricing.NeuRecipes
import geiler.addons.client.pricing.PriceSnapshot
import geiler.addons.client.utility.CoinFormat
import java.util.Locale

/**
 * Pure SkyHelper-style Accessory Bag optimizer:
 * Compacts accessory families to one entry per family (`Max` or `Lowest` tier), suppresses any family
 * superseded by an owned higher tier, and once all bag pages are scanned uses the revamped bag's own
 * `gray_dye` missing slots (enriched with full item-list metadata/prices) so outdated/removed NEU items
 * never appear.
 */
object AccessoryOptimizer {
    const val TYPE_BEST = "Best MP/Coin"
    const val TYPE_MISSING = "Missing"
    const val TYPE_UPGRADES = "Upgrades"
    const val TYPE_ENRICHMENTS = "Enrichments"
    const val TYPE_UNBUYABLE = "Unbuyable"
    val TYPES = listOf(TYPE_BEST, TYPE_MISSING, TYPE_UPGRADES, TYPE_ENRICHMENTS, TYPE_UNBUYABLE)

    const val PRICE_CHEAPEST = "Cheapest"
    const val PRICE_LBIN = "Lowest BIN"
    const val PRICE_CRAFT = "Craft Cost"
    const val PRICE_AVG3 = "3-Day Avg"
    val PRICE_MODES = listOf(PRICE_CHEAPEST, PRICE_LBIN, PRICE_CRAFT, PRICE_AVG3)

    const val SOULBOUND_BOTTOM = "Bottom"
    const val SOULBOUND_TOP = "Top"
    const val SOULBOUND_HIDDEN = "Hidden"
    val SOULBOUND_MODES = listOf(SOULBOUND_BOTTOM, SOULBOUND_TOP, SOULBOUND_HIDDEN)

    const val TIER_MAX = "Max"
    const val TIER_LOWEST = "Lowest"
    val TIER_MODES = listOf(TIER_MAX, TIER_LOWEST)

    private val TIER_SUFFIX = Regex(
        "\\s+(?:TALISMAN|RING|ARTIFACT|RELIC|HEIRLOOM|CHARM|ORB|SIGIL|AMULET|MEDALLION|BADGE|CREST|CROWN|CUBE|CORE|CRYSTAL|TOOTH|PAW)(?:\\s+[IVXLCDM]+|\\s+\\d+)?$",
        RegexOption.IGNORE_CASE,
    )
    private val TRAILING_NUM = Regex("\\s+(?:[IVXLCDM]+|\\d+)$")

    enum class Kind(val badge: String) {
        BUY("BUY"),
        UPGRADE("UPG"),
        RECOMB("RECOMB"),
        ENRICH("ENRICH"),
        RECOMB_ENRICH("REC+ENR"),
    }

    class CatalogItem(
        val id: String,
        val name: String,
        val rarity: AccessoryRules.Rarity,
        val soulbound: Boolean,
        val hint: String = "",
    )

    class Recommendation(
        val rowId: String,
        val kind: Kind,
        val targetId: String,
        val targetName: String,
        val displayLabel: String,
        val rarity: AccessoryRules.Rarity,
        val deltaMp: Int,
        val deltaTuning: Int,
        val cost: Double,
        val coinsPerMp: Double,
        val priceSource: String,
        val unbuyable: Boolean,
        val isBazaar: Boolean,
        val hint: String,
        val lowestBin: Double?,
        val craftCost: Double?,
    ) {
        fun amountLabel(): String = when {
            deltaMp > 0 && deltaTuning > 0 -> "+${deltaMp}MP"
            deltaMp > 0 -> "+${deltaMp}MP"
            deltaTuning > 0 -> "+${deltaTuning}TP"
            else -> kind.badge
        }

        fun valueLabel(): String = when {
            unbuyable -> "§dFree"
            cost <= 0.0 -> "§7?"
            deltaMp > 0 -> "§6${CoinFormat.coins(coinsPerMp)}§7/MP"
            else -> "§6${CoinFormat.coins(cost)}"
        }

        fun tooltip(): String {
            val lines = ArrayList<String>(6)
            lines += "§e${displayLabel} §7[${kind.badge}]"
            val gains = ArrayList<String>(2)
            if (deltaMp > 0) gains += "+$deltaMp AP"
            if (deltaTuning > 0) gains += "+$deltaTuning Tuning"
            if (gains.isNotEmpty()) lines += "§aGain: ${gains.joinToString(", ")}"
            if (unbuyable) {
                lines += "§dUnbuyable / Soulbound"
            } else if (cost > 0.0) {
                val per = if (deltaMp > 0) " §7(${CoinFormat.coins(coinsPerMp)}/MP)" else ""
                lines += "§6Cost: ${CoinFormat.coins(cost)} §7($priceSource)$per"
            }
            if (lowestBin != null && craftCost != null && lowestBin > 0.0 && craftCost > 0.0) {
                lines += "§7BIN: ${CoinFormat.coins(lowestBin)} | Craft: ${CoinFormat.coins(craftCost)}"
            }
            if (hint.isNotEmpty()) lines += "§b$hint"
            val clickLine = if (isBazaar) "§7L-Click: /bz | R-Click: /recipe" else "§7L-Click: /ahs | R-Click: /recipe"
            lines += clickLine
            return lines.joinToString("\n")
        }
    }

    @JvmStatic
    fun next(options: List<String>, current: String): String {
        val idx = options.indexOf(current)
        return if (idx < 0) options.first() else options[(idx + 1) % options.size]
    }

    /** Normalized family base name so e.g. Fish Affinity Talisman/Ring/Artifact/Relic/Heirloom collapse to one family. */
    @JvmStatic
    fun familyKey(name: String): String {
        val clean = AccessoryBagScanner.stripIcons(name).trim()
        val stripped = TIER_SUFFIX.replace(clean, "").let { TRAILING_NUM.replace(it, "") }.trim()
        return (if (stripped.length >= 3) stripped else clean).lowercase(Locale.ROOT)
    }

    /** Relative tier rank within a name-grouped family (higher = stronger tier). */
    @JvmStatic
    fun tierRank(name: String, rarity: AccessoryRules.Rarity): Int {
        val upper = name.uppercase(Locale.ROOT)
        val wordRank = when {
            upper.contains("HEIRLOOM") -> 50
            upper.contains("RELIC") -> 40
            upper.contains("ARTIFACT") -> 30
            upper.contains("RING") -> 20
            upper.contains("TALISMAN") -> 10
            else -> 15
        }
        return rarity.ordinal * 100 + wordRank
    }

    @JvmStatic
    fun compute(
        owned: List<AccessoryBagScanner.OwnedAccessory>,
        bagMissing: List<AccessoryBagScanner.MissingPlaceholder>,
        catalog: Map<String, CatalogItem>,
        misc: JsonObject?,
        prices: PriceSnapshot,
        craftCalculator: NeuRecipes.Calculator?,
        typeMode: String,
        priceMode: String,
        soulboundMode: String,
        tierMode: String = TIER_MAX,
        hasAllPages: Boolean = false,
    ): List<Recommendation> {
        val ownedById = LinkedHashMap<String, AccessoryBagScanner.OwnedAccessory>()
        val ownedByFamily = HashMap<String, AccessoryBagScanner.OwnedAccessory>()
        for (o in owned) {
            ownedById[o.id] = o
            val fk = familyKey(o.name)
            val prev = ownedByFamily[fk]
            if (prev == null || tierRank(o.name, o.rarity) > tierRank(prev.name, prev.rarity)) {
                ownedByFamily[fk] = o
            }
        }

        // Parse NEU talisman_upgrades & ignored_talisman
        val upgradesOf = HashMap<String, List<String>>()
        val ignored = HashSet<String>()
        if (misc != null) {
            misc.getAsJsonObject("talisman_upgrades")?.entrySet()?.forEach { (k, v) ->
                if (v.isJsonArray) {
                    upgradesOf[k] = v.asJsonArray.mapNotNull { if (it.isJsonPrimitive) it.asString else null }
                }
            }
            misc.getAsJsonArray("ignored_talisman")?.forEach { el ->
                if (el.isJsonPrimitive) ignored.add(el.asString)
            }
        }

        // Build transitive higher/lower maps from NEU upgrade graph
        fun higherIds(id: String, seen: MutableSet<String> = HashSet()): Set<String> {
            for (up in upgradesOf[id] ?: emptyList()) if (seen.add(up)) higherIds(up, seen)
            return seen
        }
        val lowerIdsOf = HashMap<String, MutableSet<String>>()
        for (id in upgradesOf.keys) {
            for (up in higherIds(id)) lowerIdsOf.getOrPut(up) { HashSet() }.add(id)
        }
        val coveredByOwned = HashSet<String>()
        for (o in owned) {
            coveredByOwned.add(o.id)
            lowerIdsOf[o.id]?.let(coveredByOwned::addAll)
        }

        val catalogByName = HashMap<String, CatalogItem>()
        val catalogByFamily = HashMap<String, MutableList<CatalogItem>>()
        for (item in catalog.values) {
            if (item.id in ignored) continue
            catalogByName[item.name.lowercase(Locale.ROOT)] = item
            catalogByFamily.getOrPut(familyKey(item.name)) { ArrayList() }.add(item)
        }

        val recombPrice = bazaarOrBin(prices, AccessoryRules.RECOMBOBULATOR_ID)
        val enrichPrice = bazaarOrBin(prices, AccessoryRules.ENRICHMENT_ID)

        val buys = ArrayList<Recommendation>()
        val upgrades = ArrayList<Recommendation>()
        val recombs = ArrayList<Recommendation>()
        val enrichments = ArrayList<Recommendation>()

        // 1. Missing accessories (compacted to ONE row per family, respecting Max / Lowest tier)
        if (hasAllPages) {
            // When all bag pages are scanned, the revamped bag's gray_dye placeholders are the exact current missing list
            // (eliminates removed/outdated NEU items like Personal Compactor 4000 and already-owned families).
            val seenFamilies = HashSet<String>()
            for (ph in bagMissing) {
                val fk = familyKey(ph.name)
                if (fk in ownedByFamily || !seenFamilies.add(fk)) continue
                val matched = catalogByName[ph.name.lowercase(Locale.ROOT)]
                val familyMembers = catalogByFamily[fk]?.filter { it.id !in ignored && it.id !in coveredByOwned } ?: emptyList()
                val chosen = pickFamilyTier(familyMembers, matched, tierMode)
                val id = chosen?.id ?: matched?.id ?: AccessoryBagScanner.normalizeId(ph.name)
                val name = chosen?.name ?: ph.name
                val rarity = chosen?.rarity ?: matched?.rarity ?: AccessoryRules.Rarity.RARE
                val deltaMp = AccessoryRules.mpFor(id, rarity)
                if (deltaMp <= 0) continue
                val priced = resolvePrice(id, prices, craftCalculator, priceMode)
                val unbuyable = (chosen?.soulbound == true || matched?.soulbound == true) || priced.cost <= 0.0
                buys += Recommendation(
                    rowId = "buy:$id",
                    kind = Kind.BUY,
                    targetId = id,
                    targetName = name,
                    displayLabel = name,
                    rarity = rarity,
                    deltaMp = deltaMp,
                    deltaTuning = 0,
                    cost = if (unbuyable) 0.0 else priced.cost,
                    coinsPerMp = if (unbuyable) Double.MAX_VALUE else priced.cost / deltaMp,
                    priceSource = priced.source,
                    unbuyable = unbuyable,
                    isBazaar = prices.bazaar?.containsKey(id) == true,
                    hint = ph.hint.ifEmpty { chosen?.hint ?: matched?.hint ?: "" },
                    lowestBin = priced.lbin,
                    craftCost = priced.craft,
                )
            }
        } else {
            // Partial scan fallback: compact full catalog by family key so no family ever shows multiple rows
            val seenFamilies = HashSet<String>()
            // First include any gray_dye placeholders seen so far
            for (ph in bagMissing) {
                val fk = familyKey(ph.name)
                if (fk in ownedByFamily || !seenFamilies.add(fk)) continue
                val matched = catalogByName[ph.name.lowercase(Locale.ROOT)]
                val familyMembers = catalogByFamily[fk]?.filter { it.id !in ignored && it.id !in coveredByOwned } ?: emptyList()
                val chosen = pickFamilyTier(familyMembers, matched, tierMode)
                val id = chosen?.id ?: matched?.id ?: AccessoryBagScanner.normalizeId(ph.name)
                val name = chosen?.name ?: ph.name
                val rarity = chosen?.rarity ?: matched?.rarity ?: AccessoryRules.Rarity.RARE
                val deltaMp = AccessoryRules.mpFor(id, rarity)
                if (deltaMp <= 0) continue
                val priced = resolvePrice(id, prices, craftCalculator, priceMode)
                val unbuyable = (chosen?.soulbound == true || matched?.soulbound == true) || priced.cost <= 0.0
                buys += Recommendation(
                    rowId = "buy:$id",
                    kind = Kind.BUY,
                    targetId = id,
                    targetName = name,
                    displayLabel = name,
                    rarity = rarity,
                    deltaMp = deltaMp,
                    deltaTuning = 0,
                    cost = if (unbuyable) 0.0 else priced.cost,
                    coinsPerMp = if (unbuyable) Double.MAX_VALUE else priced.cost / deltaMp,
                    priceSource = priced.source,
                    unbuyable = unbuyable,
                    isBazaar = prices.bazaar?.containsKey(id) == true,
                    hint = ph.hint.ifEmpty { chosen?.hint ?: "" },
                    lowestBin = priced.lbin,
                    craftCost = priced.craft,
                )
            }
            for ((fk, members) in catalogByFamily) {
                if (fk in ownedByFamily || !seenFamilies.add(fk)) continue
                val eligible = members.filter { it.id !in ignored && it.id !in coveredByOwned && higherIds(it.id).none { h -> h in ownedById } }
                if (eligible.isEmpty()) continue
                val chosen = pickFamilyTier(eligible, null, tierMode) ?: continue
                val deltaMp = AccessoryRules.mpFor(chosen.id, chosen.rarity)
                if (deltaMp <= 0) continue
                val priced = resolvePrice(chosen.id, prices, craftCalculator, priceMode)
                val unbuyable = chosen.soulbound || priced.cost <= 0.0
                buys += Recommendation(
                    rowId = "buy:${chosen.id}",
                    kind = Kind.BUY,
                    targetId = chosen.id,
                    targetName = chosen.name,
                    displayLabel = chosen.name,
                    rarity = chosen.rarity,
                    deltaMp = deltaMp,
                    deltaTuning = 0,
                    cost = if (unbuyable) 0.0 else priced.cost,
                    coinsPerMp = if (unbuyable) Double.MAX_VALUE else priced.cost / deltaMp,
                    priceSource = priced.source,
                    unbuyable = unbuyable,
                    isBazaar = prices.bazaar?.containsKey(chosen.id) == true,
                    hint = chosen.hint,
                    lowestBin = priced.lbin,
                    craftCost = priced.craft,
                )
            }
        }

        // 2. Next-tier upgrades for owned accessories (compacted to 1 target per owned item: Max or Lowest)
        for (o in owned) {
            val higher = higherIds(o.id).mapNotNull { catalog[it] }.filter { it.id !in ignored && it.id !in coveredByOwned }
            if (higher.isNotEmpty()) {
                val target = if (tierMode == TIER_LOWEST) {
                    higher.minByOrNull { tierRank(it.name, it.rarity) }
                } else {
                    higher.maxByOrNull { tierRank(it.name, it.rarity) }
                }
                if (target != null) {
                    val targetRarity = if (o.recombobulated) target.rarity.nextRecomb() ?: target.rarity else target.rarity
                    val deltaMp = (AccessoryRules.mpFor(target.id, targetRarity) - o.accessoryPower).coerceAtLeast(0)
                    if (deltaMp > 0) {
                        val priced = resolvePrice(target.id, prices, craftCalculator, priceMode)
                        val srcPrice = if (!o.soulbound) resolvePrice(o.id, prices, craftCalculator, priceMode).cost else 0.0
                        val netCost = if (priced.cost > 0.0) (priced.cost - srcPrice).coerceAtLeast(priced.cost * 0.1) else 0.0
                        val unbuyable = target.soulbound || priced.cost <= 0.0
                        upgrades += Recommendation(
                            rowId = "upg:${target.id}",
                            kind = Kind.UPGRADE,
                            targetId = target.id,
                            targetName = target.name,
                            displayLabel = target.name,
                            rarity = targetRarity,
                            deltaMp = deltaMp,
                            deltaTuning = 0,
                            cost = if (unbuyable) 0.0 else netCost,
                            coinsPerMp = if (unbuyable) Double.MAX_VALUE else netCost / deltaMp,
                            priceSource = priced.source,
                            unbuyable = unbuyable,
                            isBazaar = prices.bazaar?.containsKey(target.id) == true,
                            hint = o.upgradeHint.ifEmpty { target.hint },
                            lowestBin = priced.lbin,
                            craftCost = priced.craft,
                        )
                        continue
                    }
                }
            }

            // Bag lore upgrade hint fallback (e.g. Master's Thesis, Organ Donor Ring, Moonlight/Sunshine Crystal)
            if (o.upgradeHint.isNotEmpty()) {
                val nextRarity = o.rarity.nextRecomb() ?: o.rarity
                val estDelta = (AccessoryRules.mpFor(o.id, nextRarity) - o.accessoryPower).coerceAtLeast(1)
                upgrades += Recommendation(
                    rowId = "bagupg:${o.id}",
                    kind = Kind.UPGRADE,
                    targetId = o.id,
                    targetName = o.name,
                    displayLabel = "${o.name} (Upgrade)",
                    rarity = o.rarity,
                    deltaMp = estDelta,
                    deltaTuning = 0,
                    cost = 0.0,
                    coinsPerMp = Double.MAX_VALUE,
                    priceSource = "Milestone",
                    unbuyable = true,
                    isBazaar = false,
                    hint = o.upgradeHint,
                    lowestBin = null,
                    craftCost = null,
                )
            }
        }

        // 3. Recombobulators & Enrichments on owned accessories
        for (o in owned) {
            if (AccessoryRules.canRecomb(o.id, o.rarity, o.recombobulated, o.name)) {
                val gain = AccessoryRules.recombMpGain(o.id, o.rarity)
                val nextRarity = o.rarity.nextRecomb() ?: o.rarity
                val unlocksEnrich = o.rarity == AccessoryRules.Rarity.EPIC && AccessoryRules.canEnrich(o.id, nextRarity, o.enriched)
                recombs += Recommendation(
                    rowId = "recomb:${o.id}",
                    kind = Kind.RECOMB,
                    targetId = AccessoryRules.RECOMBOBULATOR_ID,
                    targetName = "Recombobulator 3000",
                    displayLabel = "Recomb: ${o.name}",
                    rarity = nextRarity,
                    deltaMp = gain,
                    deltaTuning = 0,
                    cost = recombPrice,
                    coinsPerMp = if (recombPrice > 0.0) recombPrice / gain else Double.MAX_VALUE,
                    priceSource = "Bazaar",
                    unbuyable = false,
                    isBazaar = true,
                    hint = if (unlocksEnrich) "${o.rarity.display} -> ${nextRarity.display} (unlocks Enrichment)" else "${o.rarity.display} -> ${nextRarity.display}",
                    lowestBin = prices.lowestBin?.get(AccessoryRules.RECOMBOBULATOR_ID),
                    craftCost = null,
                )
                if (unlocksEnrich) {
                    val total = recombPrice + enrichPrice
                    enrichments += Recommendation(
                        rowId = "recenr:${o.id}",
                        kind = Kind.RECOMB_ENRICH,
                        targetId = AccessoryRules.RECOMBOBULATOR_ID,
                        targetName = "Recombobulator 3000",
                        displayLabel = "Recomb+Enrich: ${o.name}",
                        rarity = nextRarity,
                        deltaMp = gain,
                        deltaTuning = 1,
                        cost = total,
                        coinsPerMp = if (total > 0.0) total / gain else Double.MAX_VALUE,
                        priceSource = "Bazaar",
                        unbuyable = false,
                        isBazaar = true,
                        hint = "Recomb to Legendary (+$gain AP) then Enrich (+1 Tuning Point)",
                        lowestBin = null,
                        craftCost = null,
                    )
                }
            }
            if (AccessoryRules.canEnrich(o.id, o.rarity, o.enriched)) {
                enrichments += Recommendation(
                    rowId = "enrich:${o.id}",
                    kind = Kind.ENRICH,
                    targetId = AccessoryRules.ENRICHMENT_ID,
                    targetName = "Accessory Enrichment",
                    displayLabel = "Enrich: ${o.name}",
                    rarity = o.rarity,
                    deltaMp = 0,
                    deltaTuning = 1,
                    cost = enrichPrice,
                    coinsPerMp = Double.MAX_VALUE,
                    priceSource = "Bazaar/Bits",
                    unbuyable = false,
                    isBazaar = true,
                    hint = "Apply Accessory Enrichment (+1 Tuning Point)",
                    lowestBin = prices.lowestBin?.get(AccessoryRules.ENRICHMENT_ID),
                    craftCost = null,
                )
            }
        }

        val combined = when (typeMode) {
            TYPE_MISSING -> buys
            TYPE_UPGRADES -> upgrades + recombs
            TYPE_ENRICHMENTS -> enrichments.sortedWith(compareBy<Recommendation> { it.kind != Kind.ENRICH }.thenBy { it.cost }.thenBy { it.displayLabel })
            TYPE_UNBUYABLE -> (buys + upgrades).filter { it.unbuyable }.sortedWith(compareByDescending<Recommendation> { it.deltaMp }.thenBy { it.displayLabel })
            else -> buys + upgrades + recombs // TYPE_BEST
        }

        if (typeMode == TYPE_ENRICHMENTS || typeMode == TYPE_UNBUYABLE) return combined

        val paid = combined.filter { !it.unbuyable }.sortedWith(compareBy<Recommendation> { it.coinsPerMp }.thenByDescending { it.deltaMp }.thenBy { it.displayLabel })
        val free = combined.filter { it.unbuyable }.sortedWith(compareByDescending<Recommendation> { it.deltaMp }.thenBy { it.displayLabel })

        return when (soulboundMode) {
            SOULBOUND_TOP -> free + paid
            SOULBOUND_HIDDEN -> paid
            else -> paid + free // SOULBOUND_BOTTOM
        }
    }

    private fun pickFamilyTier(members: List<CatalogItem>, fallback: CatalogItem?, tierMode: String): CatalogItem? {
        if (members.isEmpty()) return fallback
        return if (tierMode == TIER_LOWEST) {
            members.minByOrNull { tierRank(it.name, it.rarity) }
        } else {
            members.maxByOrNull { tierRank(it.name, it.rarity) }
        }
    }

    private class Priced(val cost: Double, val source: String, val lbin: Double?, val craft: Double?)

    private fun resolvePrice(
        id: String,
        prices: PriceSnapshot,
        craftCalculator: NeuRecipes.Calculator?,
        priceMode: String,
    ): Priced {
        val bz = prices.bazaar?.get(id)?.buyPrice?.takeIf { it > 0.0 }
        val lbin = prices.lowestBin?.get(id)?.takeIf { it > 0.0 }
        val avg3 = prices.threeDayAverage?.get(id)?.takeIf { it > 0.0 }
        val craft = craftCalculator?.itemCost(id)?.takeIf { it > 0.0 }

        return when (priceMode) {
            PRICE_LBIN -> {
                val c = bz ?: lbin ?: avg3 ?: 0.0
                val src = when {
                    bz != null -> "Bazaar"
                    lbin != null -> "Lowest BIN"
                    avg3 != null -> "3-Day Avg"
                    else -> "None"
                }
                Priced(c, src, lbin, craft)
            }
            PRICE_CRAFT -> {
                val c = craft ?: bz ?: lbin ?: 0.0
                val src = when {
                    craft != null -> "Craft"
                    bz != null -> "Bazaar"
                    lbin != null -> "Lowest BIN"
                    else -> "None"
                }
                Priced(c, src, lbin, craft)
            }
            PRICE_AVG3 -> {
                val c = bz ?: avg3 ?: lbin ?: 0.0
                val src = when {
                    bz != null -> "Bazaar"
                    avg3 != null -> "3-Day Avg"
                    lbin != null -> "Lowest BIN"
                    else -> "None"
                }
                Priced(c, src, lbin, craft)
            }
            else -> { // PRICE_CHEAPEST
                val candidates = ArrayList<Pair<Double, String>>(3)
                if (bz != null) candidates.add(bz to "Bazaar")
                if (lbin != null) candidates.add(lbin to "Lowest BIN")
                if (craft != null) candidates.add(craft to "Craft")
                if (candidates.isEmpty() && avg3 != null) candidates.add(avg3 to "3-Day Avg")
                val best = candidates.minByOrNull { it.first }
                Priced(best?.first ?: 0.0, best?.second ?: "None", lbin, craft)
            }
        }
    }

    private fun bazaarOrBin(prices: PriceSnapshot, id: String): Double =
        prices.bazaar?.get(id)?.buyPrice?.takeIf { it > 0.0 }
            ?: prices.lowestBin?.get(id)?.takeIf { it > 0.0 }
            ?: prices.threeDayAverage?.get(id)?.takeIf { it > 0.0 }
            ?: 0.0
}
