package geiler.addons.client.module.impl

import geiler.addons.client.combat.DamageIndicatorDungeon
import geiler.addons.client.combat.DamageIndicatorRules
import geiler.addons.client.combat.DamageIndicatorRules.Area
import geiler.addons.client.combat.DamageIndicatorRules.BossType
import geiler.addons.client.combat.DamageIndicatorRules.Category as BossCategory
import geiler.addons.client.combat.DamageIndicatorRules.Kind
import geiler.addons.client.combat.DamageSplash
import geiler.addons.client.dungeon.DungeonContextTracker
import geiler.addons.client.entity.ClientEntitySnapshot
import geiler.addons.client.entity.Nameplates
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.Setting
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.render.EntityLabelLines
import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.SkyblockEligibility
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.ambient.Bat
import net.minecraft.world.entity.animal.golem.IronGolem
import net.minecraft.world.entity.animal.wolf.Wolf
import net.minecraft.world.entity.animal.equine.AbstractHorse
import net.minecraft.world.entity.boss.enderdragon.EnderDragon
import net.minecraft.world.entity.boss.wither.WitherBoss
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.Blaze
import net.minecraft.world.entity.monster.EnderMan
import net.minecraft.world.entity.monster.Ghast
import net.minecraft.world.entity.monster.Giant
import net.minecraft.world.entity.monster.Guardian
import net.minecraft.world.entity.monster.cubemob.MagmaCube
import net.minecraft.world.entity.monster.Silverfish
import net.minecraft.world.entity.monster.spider.Spider
import net.minecraft.world.entity.monster.skeleton.AbstractSkeleton
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.entity.monster.zombie.ZombifiedPiglin
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3
import java.util.EnumMap

/**
 * Bounded negative cache for scanned non-boss living entities so `DamageIndicatorModule.scan` skips
 * repeated nameplate pairing and boss-matching work until the recheck tick expires.
 */
class IgnoredBodyCache(
    private val maxEntries: Int = 512,
    private val recheckTicks: Long = 40L,
) {
    private val recheckAt = object : LinkedHashMap<Int, Long>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Long>): Boolean =
            size > maxEntries
    }

    fun isIgnored(entityId: Int, currentTick: Long): Boolean {
        val until = recheckAt[entityId] ?: return false
        if (currentTick < until) return true
        recheckAt.remove(entityId)
        return false
    }

    fun ignore(entityId: Int, currentTick: Long) {
        recheckAt[entityId] = currentTick + recheckTicks
    }

    fun remove(entityId: Int) {
        recheckAt.remove(entityId)
    }

    fun clear() = recheckAt.clear()

    fun size(): Int = recheckAt.size
}

/**
 * SkyHanni's Damage Indicator (LGPL-2.1, behavior and options ported): big name, health, phase, status-effect icons and
 * damage-over-time text on the selected bosses, the time to kill a Slayer boss, and hiding of damage splashes and
 * vanilla name tags near them. Replaces Mob Health Display. Health is the mob's own health (Hypixel sends the real
 * value; 1024 means "use the maximum"). Text is projected world text (house rule) through [ProjectedLabelRenderer].
 */
class DamageIndicatorModule private constructor(private val s: Settings) : Module(
    "Damage Indicator",
    "Shows the name and health of selected mobs big.",
    Category.COMBAT,
    false,
    *s.all().toTypedArray<Setting>(),
) {
    private class Data(val body: LivingEntity, val type: BossType, var ignoreBlocks: Boolean, val delayedStart: Long?, val foundAt: Long) {
        val counter = DamageIndicatorRules.DamageCounter()
        var lastHealth = 0L
        var healthText = ""
        var lastTickAt = foundAt
        var prefix = ""
        var suffix = ""
        var above = ""
        var dead = false
        var deadAt = 0L
        var deathPos: Vec3? = null
        var timeToKill: String? = null
        var icons: List<String> = emptyList()
        var iconsAt = Long.MIN_VALUE
    }

    private class SplashVerdict(val isSplash: Boolean, val isFlux: Boolean)

    private val diagnostics = moduleDiagnostics(Category.COMBAT, 8, 100L, 300)
    private val data = LinkedHashMap<Int, Data>()
    private val maxHealth = HashMap<Int, Long>()
    private val dummySplashes = HashSet<Int>()
    private val seenGuardians = HashSet<Int>()
    private val ignoredBodies = IgnoredBodyCache(MAX_IGNORED_BODIES, IGNORED_RECHECK_TICKS)
    private val splashCache = EntityRefCache<SplashVerdict>(MAX_SPLASH_CACHE)
    private var dungeon = DamageIndicatorDungeon()
    private var lastLevel: ClientLevel? = null
    private var tickCount = 0L
    private var sinceScan = 0
    private var detected = 0
    private var drawn = 0
    private var hiddenSplashes = 0
    private var hiddenTags = 0

    init {
        group(
            SettingGroup("Display", s.bossName, s.damageOverTime, s.timeToKill, s.bactePhase),
            SettingGroup.folded("Select Boss", *s.categories.values.toTypedArray<Setting>()),
            SettingGroup("Hide", s.hideDamageSplash, s.hideNametag),
            SettingGroup("Status Effects", s.shuriken, s.twilight, s.compactStatus),
            SettingGroup.folded("Spider Slayer", s.showInvincible),
            SettingGroup.folded("Ender Slayer", s.laserTimer, s.healthDuringLaser),
            SettingGroup.folded("Vampire Slayer", s.hpTillSteak, s.maniaCircles, s.percentage),
            SettingGroup.folded("Diana", s.dianaShuriken, s.dianaDespawn),
        )
    }

    override fun settingTooltip(setting: Setting): String? = when (setting) {
        s.bossName -> "Change how boss names are displayed."
        s.hideDamageSplash -> "Hide damage splashes near selected mobs."
        s.damageOverTime -> "Show damage and health over time below the damage indicator."
        s.hideNametag -> "Hide the vanilla nametag of bosses with damage indicator enabled."
        s.shuriken -> "Indicate if an Extremely Real Shuriken has been used."
        s.twilight -> "Indicate if Twilight Arrow Poison has been used."
        s.dianaShuriken -> "Show Diana Mob Highlight's missing shuriken warning under the label instead of floating on the mob."
        s.dianaDespawn -> "Show Diana Mob Sharing's despawn timer under the label instead of floating on the mob."
        s.compactStatus -> "Use the icons of Extremely Real Shuriken and Twilight Arrow Poison instead of their names for the indicator."
        s.timeToKill -> "Show the time it takes to kill the slayer boss."
        s.bactePhase -> "Show the current phase of Bacte in the Rift."
        s.showInvincible -> "Show a text next to the Tarantula Slayer tier 5 when the hatchlings are alive."
        s.laserTimer -> "Show a timer for when the laser phase will end."
        s.healthDuringLaser -> "Show the health of Voidgloom Seraph 4 in Damage Indicator during the laser phase."
        s.hpTillSteak -> "Show the amount of HP missing until the Steak can be used on the Vampire Slayer on top of the boss."
        s.maniaCircles -> "Show a timer until the boss leaves the invincible Mania Circles state."
        s.percentage -> "Show a percentage next to the HP."
        else -> null
    }

    override fun isActive(): Boolean = isEnabled() && SkyblockItems.inSkyblock()

    override fun onEnable() {
        reset()
        diagnostics.enable(
            "bossName=${s.bossName.value()} categories=${s.categories.filterValues { it.value() }.keys} " +
                "splash=${s.hideDamageSplash.value()} dot=${s.damageOverTime.value()} nametag=${s.hideNametag.value()}",
        )
    }

    override fun onDisable() {
        reset()
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        lastLevel = null
        reset()
    }

    private fun reset() {
        data.clear()
        maxHealth.clear()
        dummySplashes.clear()
        seenGuardians.clear()
        ignoredBodies.clear()
        splashCache.clear()
        dungeon = DamageIndicatorDungeon()
        tickCount = 0L
        sinceScan = 0
    }

    /** Boss chat lines open the dungeon boss windows. */
    fun onChatMessage(plain: String) {
        if (isActive() && DungeonContextTracker.inDungeon()) {
            dungeon.handleChat(plain, System.currentTimeMillis())
            ignoredBodies.clear()
        }
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val client = Minecraft.getInstance()
        val level = client.level
        val player = client.player
        if (!isActive() || level == null || player == null) {
            if (data.isNotEmpty() || ignoredBodies.size() > 0 || splashCache.size() > 0) reset()
            return
        }
        if (level !== lastLevel) {
            lastLevel = level
            reset()
        }
        tickCount++
        val now = System.currentTimeMillis()
        if (dungeon.removeGuardians) {
            dungeon.removeGuardians = false
            data.values.removeIf { it.type == BossType.DUNGEON_F3_GUARDIAN }
        }
        if (++sinceScan >= SCAN_TICKS) {
            sinceScan = 0
            scan(level, player, now)
        }
        for (d in data.values) update(level, d, now)
        data.values.removeIf { d ->
            val noDeath = DamageIndicatorRules.noDeathDisplay(d.type)
            when {
                d.dead -> noDeath || now - d.deadAt > DEATH_SHOW_MILLIS
                else -> d.body.isRemoved && now - d.lastTickAt > GONE_MILLIS
            }
        }
        diagnostics.status { "tracked=${data.size} detected=$detected drawn=$drawn hiddenSplashes=$hiddenSplashes hiddenTags=$hiddenTags suppressedEvents=$it" }
    }

    private fun scan(level: ClientLevel, player: LocalPlayer, now: Long) {
        val entities = ClientEntitySnapshot.nearby(level, player, SCAN_RANGE)
        val labels = ArrayList<Entity>()
        for (entity in entities) {
            if (entity !== player && entity is ArmorStand && entity.customName != null) labels.add(entity)
        }
        val slayerBosses = geiler.addons.client.slayer.SlayerBossTracker.snapshot.bosses
        val floor = if (DungeonContextTracker.inDungeon()) DungeonContextTracker.currentFloor() else null
        var guardiansAlive = 0
        var guardiansSeen = 0
        for (entity in entities) {
            if (entity === player) continue
            val body = entity as? LivingEntity ?: continue
            if (body is ArmorStand || data.containsKey(body.id)) continue
            if (body is Player && SkyblockEligibility.isRealPlayer(body.uuid)) continue
            val kind = kind(body)
            if (kind == Kind.OTHER) continue
            val isF3GuardianCandidate = floor != null && floor.number() == 3 && kind == Kind.GUARDIAN
            if (!isF3GuardianCandidate && ignoredBodies.isIgnored(body.id, tickCount) && slayerBosses.none { it.body === body }) {
                continue
            }
            // The shared Slayer tracker's pairing wins: its boss keeps its label, and a label it paired with another body is not this mob's.
            val stand = slayerBosses.firstOrNull { it.body === body }?.label
                ?: nearestLabel(labels, body)?.takeIf { near -> slayerBosses.none { it.label === near } }
            val label = stand?.customName?.let { DamageIndicatorRules.parseLabel(ChatText.plain(it.string)) }
            val max = baseMax(body)
            var matched = false
            if (floor != null) {
                if (isF3GuardianCandidate) {
                    if (seenGuardians.add(body.id)) dungeon.onGuardianAdded(body.id)
                    if (DamageIndicatorDungeon.isF3GuardianMax(max)) {
                        guardiansSeen++
                        if (health(body) > 0) guardiansAlive++
                    }
                }
                val mob = DamageIndicatorDungeon.Mob(
                    body.id, kind, label?.name ?: "", body.name.string, body.x, body.y, body.z, health(body), body.isInvisible,
                    body.id == DungeonAssistModule.INSTANCE.lividTracker.matchedEntityId(),
                    DamageIndicatorDungeon.isF3GuardianMax(max),
                )
                dungeon.find(floor.number(), mob, now)?.let {
                    add(body, it.type, it.ignoreBlocks, it.delayedStartMillis, now)
                    matched = true
                }
            } else {
                DamageIndicatorRules.findBoss(kind, label, body.name.string, max, area())?.let {
                    add(body, it, it == BossType.NETHER_MAGMA_BOSS, null, now)
                    matched = true
                }
            }
            if (matched) {
                ignoredBodies.remove(body.id)
            } else if (!isF3GuardianCandidate && (stand != null || body.tickCount >= IGNORED_GRACE_TICKS)) {
                ignoredBodies.ignore(body.id, tickCount)
            }
        }
        if (dungeon.guardianShield && guardiansSeen == 4 && guardiansAlive == 0) dungeon.guardiansDead()
    }

    private fun add(body: LivingEntity, type: BossType, ignoreBlocks: Boolean, delayedStart: Long?, now: Long) {
        if (data.size >= MAX_TRACKED) return
        data[body.id] = Data(body, type, ignoreBlocks, delayedStart, now)
        detected++
        diagnostics.event("DETECT type=$type id=${body.id} max=${baseMax(body)} health=${health(body)}")
    }

    private fun update(level: ClientLevel, d: Data, now: Long) {
        val body = d.body
        if (body.isRemoved && !d.dead) return
        // Packmaster Soul's own health is a placeholder (1024); the real health is only in its name tag.
        val tier5 = if (d.type == BossType.SLAYER_WOLF_5) packmasterHealth(body) else null
        if (d.type == BossType.SLAYER_WOLF_5 && tier5 == null) return
        val health = tier5?.first ?: health(body)
        val max = if (tier5 != null) maxHealth.getOrPut(body.id) { tier5.second } else maxHealth.getOrPut(body.id) { maxOf(baseMax(body), health) }
        d.prefix = ""
        d.suffix = ""
        d.above = ""
        val custom = if (health == 0L) {
            if (!d.dead) {
                d.dead = true
                d.deadAt = now
                d.deathPos = ProjectedLabelRenderer.entityBox(body).center
                d.timeToKill = DamageIndicatorRules.formatSeconds(now - d.foundAt)
                diagnostics.event("DEAD type=${d.type} id=${body.id} timeToKill=${d.timeToKill}")
            }
            if (d.type.isSlayer && s.timeToKill.value()) d.above = "§e${d.timeToKill}"
            "§cDead"
        } else {
            customHealth(level, d, health, max) ?: return
        }
        if (d.lastHealth != 0L || health != 0L) d.counter.record(if (d.lastHealth == 0L) health else d.lastHealth, health, d.type)
        d.counter.tick(now)
        d.lastHealth = health
        d.healthText = custom.ifEmpty { DamageIndicatorRules.healthText(health, max) }
        d.lastTickAt = now
    }

    /** Current and maximum health read from the Tier V boss's name tag (`39.6M/60M`), via the shared Slayer tracker's pairing. */
    private fun packmasterHealth(body: LivingEntity): Pair<Long, Long>? {
        val text = geiler.addons.client.slayer.SlayerBossTracker.snapshot.bosses.firstOrNull { it.body === body }
            ?.label?.customName?.string?.let { ChatText.plain(it) } ?: return null
        val current = geiler.addons.client.slayer.WolfFightRules.bossHealth(text) ?: return null
        val top = geiler.addons.client.slayer.WolfFightRules.bossMaxHealth(text) ?: return null
        return current.toLong() to top.toLong()
    }

    /** SkyHanni's `getCustomHealth`: "" means the plain health, null skips this tick. */
    private fun customHealth(level: ClientLevel, d: Data, health: Long, max: Long): String? {
        val body = d.body
        return when (d.type) {
            BossType.DUNGEON_F4_THORN ->
                DamageIndicatorRules.thorn(DungeonContextTracker.currentFloor()?.master() == true, health, max)
            BossType.SLAYER_SPIDER_3, BossType.SLAYER_SPIDER_4, BossType.SLAYER_SPIDER_5_1 -> {
                // shortcut: the hatchlings check is the boss's own "invincible" tag, not SkyHanni's stuck-mob tracker.
                if (s.showInvincible.value() && tagNear(level, body, 3.0) { it.contains("Hatchling", true) } != null) d.above = "§eKill hatchlings!"
                d.suffix = " §e1/2"
                ""
            }
            BossType.SLAYER_SPIDER_5_2 -> { d.suffix = " §e2/2"; "" }
            BossType.SLAYER_ENDERMAN_1, BossType.SLAYER_ENDERMAN_2, BossType.SLAYER_ENDERMAN_3, BossType.SLAYER_ENDERMAN_4 ->
                ender(level, d, health, max)
            BossType.SLAYER_BLOODFIEND_1, BossType.SLAYER_BLOODFIEND_2, BossType.SLAYER_BLOODFIEND_3, BossType.SLAYER_BLOODFIEND_4 ->
                vampire(d, health, max)
            BossType.SLAYER_BLAZE_1, BossType.SLAYER_BLAZE_2, BossType.SLAYER_BLAZE_3, BossType.SLAYER_BLAZE_4,
            BossType.SLAYER_BLAZE_QUAZII_2, BossType.SLAYER_BLAZE_QUAZII_3, BossType.SLAYER_BLAZE_QUAZII_4,
            BossType.SLAYER_BLAZE_TYPHOEUS_2, BossType.SLAYER_BLAZE_TYPHOEUS_3, BossType.SLAYER_BLAZE_TYPHOEUS_4,
            -> blaze(level, d, health, max)
            BossType.NETHER_MAGMA_BOSS -> {
                val phase = DamageIndicatorRules.magmaPhase((body as? MagmaCube)?.size ?: 0)
                d.prefix = if (phase != null) "$phase §f" else "§a6/6"
                if (phase == null) DamageIndicatorRules.percentColor(health, 10_000_000) + DamageIndicatorRules.shortFormat(health) else ""
            }
            BossType.SLAYER_ZOMBIE_5 -> {
                if (tagNear(level, body, 3.0) { it.contains("Boom!") } != null) d.suffix = " §f§lBOOM!"
                ""
            }
            BossType.SLAYER_WOLF_3, BossType.SLAYER_WOLF_4 ->
                if (tagNear(level, body, 2.0) { it.contains("Calling the pups!") } != null) "Pups!" else ""
            BossType.NETHER_BARBARIAN_DUKE -> {
                d.ignoreBlocks = body.y == 117.0 && Minecraft.getInstance().player?.distanceTo(body)?.let { it < 15 } == true
                ""
            }
            else -> ""
        }
    }

    private fun blaze(level: ClientLevel, d: Data, health: Long, max: Long): String {
        hellionTag(level, d.body)?.let { d.above = it }
        val phases = when (d.type) {
            BossType.SLAYER_BLAZE_1, BossType.SLAYER_BLAZE_2 -> 2
            BossType.SLAYER_BLAZE_3, BossType.SLAYER_BLAZE_4 -> 3
            else -> return ""
        }
        val phase = DamageIndicatorRules.phase(health, max, phases)
        d.prefix = phase.prefix
        return DamageIndicatorRules.healthText(phase.health, phase.max)
    }

    private fun hellionTag(level: ClientLevel, body: LivingEntity): String? {
        val box = body.boundingBox.inflate(1.6, 3.0, 1.6)
        for (stand in level.getEntitiesOfClass(ArmorStand::class.java, box)) {
            val name = stand.customName ?: continue
            val plain = ChatText.plain(name.string)
            for ((shield, formatted) in HELLION) {
                if (!plain.contains(shield)) continue
                val number = plain.substringAfter(" ♨", "").take(1)
                return "$formatted $number"
            }
        }
        return null
    }

    private fun ender(level: ClientLevel, d: Data, health: Long, max: Long): String {
        val phase = DamageIndicatorRules.phase(health, max, if (d.type == BossType.SLAYER_ENDERMAN_4) 6 else 3)
        d.prefix = phase.prefix
        val result = DamageIndicatorRules.healthText(phase.health, phase.max)
        val hitsTag = tagNear(level, d.body, 3.0) { it.contains(" Hit") }
        val hitText = hitsTag?.let { DamageIndicatorRules.hits(ChatText.plain(it.string)) }?.let {
            DamageIndicatorRules.percentColor(it.toLong(), DamageIndicatorRules.maxHits(d.type).toLong()) + "$it Hits"
        }
        val riding = d.body.vehicle
        if (s.laserTimer.value() && riding != null) {
            val delay = DamageIndicatorRules.formatDelay(LASER_MILLIS - riding.tickCount * 50L)
            if (s.healthDuringLaser.value() || hitText != null) d.suffix = " §f$delay" else return delay
        }
        return hitText ?: result
    }

    private fun vampire(d: Data, health: Long, max: Long): String {
        if (s.percentage.value() && max > 0) d.suffix = " §e" + String.format(java.util.Locale.ROOT, "%.1f%%", health * 100.0 / max)
        if (s.maniaCircles.value()) {
            d.body.vehicle?.let {
                if (it.tickCount > 40) {
                    val seconds = (20 * 26 - it.tickCount) / 20.0
                    d.above = "Mania Circles: §b" + String.format(java.util.Locale.ROOT, "%.1f", seconds) + "s"
                    return ""
                }
            }
        }
        if (s.hpTillSteak.value()) {
            val show = health - max * 0.2
            if (show < 300) d.above = if (show > 0) "§cHP till Steak: ${String.format(java.util.Locale.ROOT, "%,d", show.toLong())}" else "§cSteak!"
        }
        return ""
    }

    /** Text of a name tag stand within [dy] blocks above or below [body] whose plain name passes [match]. */
    private fun tagNear(level: ClientLevel, body: LivingEntity, dy: Double, match: (String) -> Boolean): net.minecraft.network.chat.Component? {
        val box = body.boundingBox.inflate(1.6, dy, 1.6)
        for (stand in level.getEntitiesOfClass(ArmorStand::class.java, box)) {
            val name = stand.customName ?: continue
            if (match(ChatText.plain(name.string))) return name
        }
        return null
    }

    private fun refreshIcons(level: ClientLevel, d: Data, now: Long) {
        if (now - d.iconsAt < ICON_CACHE_MILLIS) return
        d.iconsAt = now
        val wantShuriken = s.shuriken.value()
        val wantTwilight = s.twilight.value()
        if (!wantShuriken && !wantTwilight) {
            d.icons = emptyList()
            return
        }
        val compact = s.compactStatus.value()
        val box = d.body.boundingBox.inflate(1.6, 3.0, 1.6)
        var hasShuriken = false
        var hasTwilight = false
        for (stand in level.getEntitiesOfClass(ArmorStand::class.java, box)) {
            val name = stand.customName ?: continue
            val plain = ChatText.plain(name.string)
            if (wantShuriken && !hasShuriken && plain.contains("✯")) hasShuriken = true
            if (wantTwilight && !hasTwilight && plain.contains("ᛤ")) hasTwilight = true
            if ((!wantShuriken || hasShuriken) && (!wantTwilight || hasTwilight)) break
        }
        d.icons = buildList {
            if (hasShuriken) add(if (compact) "§b✯" else "§bShuriken")
            if (hasTwilight) add(if (compact) "§5ᛤ" else "§5Twilight")
        }
    }

    private fun showNameAndHealth(d: Data): Boolean = s.categories.getValue(d.type.category).value()

    /** Lines other modules add under a label ([EntityLabelLines]); reused every frame. */
    private val extraLines = ArrayList<String>()

    /** Whether the [EntityLabelLines] provider [id] shows under this module's labels; switched-off lines float instead. */
    fun showsLine(id: String): Boolean = when (id) {
        DIANA_SHURIKEN -> s.dianaShuriken.value()
        DIANA_DESPAWN -> s.dianaDespawn.value()
        else -> true
    }

    /** True while this module draws [entity]'s label, so its [EntityLabelLines] show here instead of floating. */
    fun showsLabelFor(entity: Entity): Boolean {
        if (!isActive()) return false
        val d = data[entity.id]?.takeIf { it.body === entity } ?: return false
        val player = Minecraft.getInstance().player ?: return false
        return d.ignoreBlocks || (player.distanceTo(d.body) <= SEE_RANGE && player.hasLineOfSight(d.body))
    }

    fun renderHud(graphics: GuiGraphicsExtractor) {
        drawn = 0
        if (!isActive() || data.isEmpty()) return
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val player = client.player ?: return
        if (client.gui.hud.isHidden()) return
        val camera = client.gameRenderer.mainCamera()
        val third = !client.options.cameraType.isFirstPerson
        val sizeHealth = if (third) 2.8f else 1.9f
        val sizeAbove = if (third) 2.2f else 1.8f
        val sizeName = if (third) 2.4f else 2.1f
        val sizeResults = if (third) 1.8f else 1.4f
        val now = System.currentTimeMillis()
        for (d in data.values) {
            if (!d.ignoreBlocks && (player.distanceTo(d.body) > SEE_RANGE || !player.hasLineOfSight(d.body))) continue
            val show = showNameAndHealth(d)
            var health = d.healthText
            d.delayedStart?.let { if (it > now) health = DamageIndicatorRules.formatDelay(it - now) }
            val at = d.deathPos ?: ProjectedLabelRenderer.entityBox(d.body).center
            fun line(text: String, size: Float, offset: Float) {
                if (text.isEmpty()) return
                val scale = size * SCALE
                if (ProjectedLabelRenderer.drawFloatingText(graphics, camera, client.font, at, text, WHITE, scale, offset * scale, MIN_SCALE, MAX_SCALE)) drawn++
            }
            if (show) line(health, sizeHealth, 0f)
            line(d.above, sizeAbove, -18f)
            var name = if (show) when (s.bossName.value()) {
                HIDDEN -> ""
                SHORT -> d.type.shortName
                else -> d.type.fullName
            } else ""
            if (d.prefix.isNotEmpty()) name = d.prefix + name
            if (d.suffix.isNotEmpty()) name += d.suffix
            line(name, sizeName, -9f)
            refreshIcons(level, d, now)
            val icons = d.icons.joinToString(if (s.compactStatus.value()) "" else " ")
            var diff = 9f
            if (icons.isNotEmpty()) {
                line(icons, sizeName, diff)
                diff += 22f
            } else diff += 4f
            extraLines.clear()
            EntityLabelLines.collect(d.body, extraLines, ::showsLine)
            for (extra in extraLines) {
                line(extra, sizeResults, diff)
                diff += 9f
            }
            if (show && s.damageOverTime.value()) {
                val current = DamageIndicatorRules.DamageCounter.line(d.counter.currentDamage, d.counter.currentHealing, false)
                if (current.isNotEmpty()) {
                    line(current, sizeResults, diff)
                    diff += 9f
                }
                for (old in d.counter.oldDamages) {
                    line(DamageIndicatorRules.DamageCounter.line(old.damage, old.healing, true), sizeResults, diff)
                    diff += 9f
                }
            }
        }
    }

    /**
     * Damage splashes and vanilla name tags within 4.5 blocks of a tracked boss, left out of the visible entities
     * (SkyHanni's `onCheckRender`). The Dummy counts each splash once as damage.
     */
    fun shouldHide(entity: Entity): Boolean {
        if (entity !is ArmorStand || data.isEmpty() || !isActive()) return false
        val d = data.values.firstOrNull { it.body.distanceToSqr(entity) < HIDE_RANGE_SQ } ?: return false
        val show = showNameAndHealth(d)
        val name = entity.customName ?: return false
        val verdict = splashCache.getOrCompute(entity.level(), entity.id, name) {
            val plain = ChatText.plain(name.string)
            SplashVerdict(DamageSplash.matches(plain), FLUX.any { plain.contains(it) })
        }
        if (entity.tickCount <= 300 && entity.isAlive && verdict.isSplash) {
            if (d.type == BossType.DUMMY && dummySplashes.add(entity.id) && dummySplashes.size < 4096) {
                d.counter.currentDamage += ChatText.plain(name.string).filter(Char::isDigit).toLongOrNull() ?: 0L
            }
            if (show && s.hideDamageSplash.value()) {
                hiddenSplashes++
                return true
            }
            return false
        }
        if (show && s.hideNametag.value() && !verdict.isFlux) {
            hiddenTags++
            return true
        }
        return false
    }

    private fun area(): Area = when (HypixelModApi.currentIsland()) {
        Island.THE_RIFT -> Area.RIFT
        Island.GARDEN -> Area.GARDEN
        Island.PRIVATE_ISLAND -> Area.PRIVATE_ISLAND
        Island.THE_END -> Area.THE_END
        Island.WINTER -> Area.WINTER
        Island.CRIMSON_ISLE -> Area.CRIMSON_ISLE
        Island.SPIDERS_DEN -> Area.SPIDERS_DEN
        else -> Area.OTHER
    }

    private class Settings {
        val bossName = ChoiceSetting("Boss Name", FULL, HIDDEN, FULL, SHORT)
        val categories: Map<BossCategory, BooleanSetting> = EnumMap<BossCategory, BooleanSetting>(BossCategory::class.java).apply {
            for (c in BossCategory.entries) put(c, BooleanSetting(c.title, c.default))
        }
        val hideDamageSplash = BooleanSetting("Hide Damage Splash", false)
        val damageOverTime = BooleanSetting("Damage Over Time", false)
        val hideNametag = BooleanSetting("Hide Nametag", false)
        val shuriken = BooleanSetting("Shuriken Indicator", true)
        val twilight = BooleanSetting("Twilight Indicator", true)
        val compactStatus = BooleanSetting("Compact Status Effects", false)
        val timeToKill = BooleanSetting("Time to Kill", true)
        val bactePhase = BooleanSetting("Show Bacte Phase", true)
        val showInvincible = BooleanSetting("Text When Invincible", true)
        val laserTimer = BooleanSetting("Laser Phase Timer", false)
        val healthDuringLaser = BooleanSetting("Health During Laser", false)
        val hpTillSteak = BooleanSetting("HP Until Steak", false)
        val maniaCircles = BooleanSetting("Mania Circles", false)
        val percentage = BooleanSetting("Percentage HP", false)
        val dianaShuriken = BooleanSetting("Diana Shuriken Warning", true)
        val dianaDespawn = BooleanSetting("Diana Despawn Timer", true)

        fun all(): List<Setting> = listOf<Setting>(bossName) + categories.values + listOf(
            hideDamageSplash, damageOverTime, hideNametag, shuriken, twilight, compactStatus, timeToKill, bactePhase,
            showInvincible, laserTimer, healthDuringLaser, hpTillSteak, maniaCircles, percentage, dianaShuriken, dianaDespawn,
        )
    }

    companion object {
        const val DIANA_SHURIKEN = "dianaShuriken"
        const val DIANA_DESPAWN = "dianaDespawn"
        private const val HIDDEN = "Hidden"
        private const val FULL = "Full Name"
        private const val SHORT = "Short Name"
        private const val SCAN_TICKS = 2
        private const val SCAN_RANGE = 64.0
        private const val SEE_RANGE = 70f
        private const val MAX_TRACKED = 64
        private const val MAX_IGNORED_BODIES = 512
        private const val MAX_SPLASH_CACHE = 1024
        private const val IGNORED_RECHECK_TICKS = 40L
        private const val IGNORED_GRACE_TICKS = 10
        private const val DEATH_SHOW_MILLIS = 4000L
        private const val GONE_MILLIS = 100L
        private const val LASER_MILLIS = 8200L
        private const val ICON_CACHE_MILLIS = 1000L
        private const val HIDE_RANGE_SQ = 4.5 * 4.5
        private const val SCALE = 0.75f
        private const val MIN_SCALE = 0.8f
        private const val MAX_SCALE = 2.4f
        private const val WHITE = 0xFFFFFFFF.toInt()
        private val FLUX = listOf("Plasmaflux", "Overflux", "Mana Flux", "Radiant")
        private val HELLION = listOf("AURIC" to "§e§lAURIC", "ASHEN" to "§8§lASHEN", "SPIRIT" to "§f§lSPIRIT", "CRYSTAL" to "§b§lCRYSTAL")

        private fun health(body: LivingEntity): Long {
            val h = body.health
            return if (h == 1024f) baseMax(body) else h.toLong()
        }

        private fun baseMax(body: LivingEntity): Long =
            body.getAttribute(Attributes.MAX_HEALTH)?.baseValue?.toLong() ?: body.maxHealth.toLong()

        /** SkyHanni's entity-type branch order: subclasses before their parents. */
        private fun kind(body: LivingEntity): Kind = when (body) {
            is Player -> Kind.PLAYER
            is Ghast -> Kind.GHAST
            is Giant -> Kind.GIANT
            is IronGolem -> Kind.IRON_GOLEM
            is ZombifiedPiglin -> Kind.PIG_ZOMBIE
            is MagmaCube -> Kind.MAGMA_CUBE
            is EnderMan -> Kind.ENDERMAN
            is AbstractSkeleton -> Kind.SKELETON
            is Guardian -> Kind.GUARDIAN
            is Zombie -> Kind.ZOMBIE
            is WitherBoss -> Kind.WITHER
            is EnderDragon -> Kind.DRAGON
            is Spider -> Kind.SPIDER
            is AbstractHorse -> Kind.HORSE
            is Blaze -> Kind.BLAZE
            is Wolf -> Kind.WOLF
            is Silverfish, is Bat -> Kind.PEST_BODY
            else -> Kind.OTHER
        }

        private fun nearestLabel(labels: List<Entity>, body: Entity): Entity? {
            var best: Entity? = null
            var bestD = LABEL_RADIUS_SQ
            for (label in labels) {
                val d = Nameplates.labelDistanceSqr(body.x, body.y, body.z, body.bbHeight.toDouble(), label.x, label.y, label.z)
                if (d < bestD) {
                    bestD = d
                    best = label
                }
            }
            return best
        }

        private const val LABEL_RADIUS_SQ = 3.0 * 3.0

        @JvmField
        val INSTANCE = DamageIndicatorModule(Settings())
    }
}
