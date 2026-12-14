package geiler.addons.client.module.impl

import geiler.addons.client.module.Category
import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.slayer.SlayerBossTracker
import geiler.addons.client.slayer.SlayerPairingRules
import geiler.addons.client.slayer.SlayerRules
import geiler.addons.client.slayer.WolfFightRules
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.Guardian

/**
 * Boxes your Slayer boss and its minibosses, and can hide Sven pup name tags, after Skyblocker's Slayer boss and
 * miniboss highlighting and SkyHanni's mini boss highlight and boss spawn mob name hider. A Demonlord box takes the
 * colour of its Blaze Slayer shield attunement while that module's attunement highlight is on.
 * It can also leave boxed mobs, or every mob outside the fight, undrawn. Only drawing stops; hitboxes stay.
 */
class SlayerBossHighlightModule private constructor(private val s: Settings) : Module(
    "Slayer Boss Highlight",
    "Boxes your Slayer boss and minibosses, and can hide mobs and Sven pup name tags.",
    Category.SLAYER,
    false,
    *s.spec.settings.toTypedArray(),
) {
    private class Target(val entity: Entity, val fill: Int, val outline: Int)

    private val diagnostics = moduleDiagnostics(Category.SLAYER, 8, 100L, 300)

    @Volatile
    private var targets: List<Target> = emptyList()
    private var lastSignature = ""
    private var pupNamesHidden = 0L

    /** Boxed mobs left undrawn by Hide Boxed Mobs. */
    @Volatile
    private var hiddenBoxed: Set<Int> = emptySet()

    /** The mobs still drawn while Hide Other Mobs applies; null while it does not. */
    @Volatile
    private var visibleMobs: Set<Int>? = null
    private var hiddenDraws = 0L

    init {
        group(*s.spec.groups.toTypedArray())
    }

    override fun isActive(): Boolean = isEnabled() && SlayerBossTracker.eligible()

    override fun inactiveReason(): String? =
        if (isEnabled() && !SlayerBossTracker.eligible()) "Off in dungeons, Kuudra and outside SkyBlock" else null

    /** The scan range the shared tracker should use while this module is enabled. */
    fun trackerRange(): Double = s.range.intValue().toDouble()

    override fun onEnable() {
        SlayerBossTracker.onPair = { diagnostics.event(it) }
        lastSignature = ""
        pupNamesHidden = 0L
        hiddenDraws = 0L
        diagnostics.enable(
            "hideBoxed=${s.hideBoxed.value()} hideOthers=${s.hideOthers.value()} own=${s.ownBoss.value()} other=${s.otherBosses.value()} minibosses=${s.minibosses.value()} " +
                "pups=${s.hidePupNames.value()} range=${s.range.intValue()} depth=${s.depthCheck.value()}",
        )
    }

    private val hiddenPupStands = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Entity, Boolean>())

    private fun restorePupNames() {
        for (stand in hiddenPupStands) {
            if (!stand.isRemoved) stand.isCustomNameVisible = true
        }
        hiddenPupStands.clear()
    }

    override fun onDisable() {
        SlayerBossTracker.onPair = null
        targets = emptyList()
        clearHiding()
        restorePupNames()
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        targets = emptyList()
        clearHiding()
        hiddenPupStands.clear()
    }

    private fun clearHiding() {
        hiddenBoxed = emptySet()
        visibleMobs = null
    }

    /** `EntityRenderDispatcher.shouldRender`: true when [entity] is left undrawn. Runs per entity per frame. */
    fun hides(entity: Entity): Boolean {
        if (entity is Mob && SlayerPairingRules.keepsDrawn(entity is Guardian, entity.isInvisible)) return false
        val hide = entity.id in hiddenBoxed || hidesOther(entity)
        if (hide && hiddenDraws < Long.MAX_VALUE) hiddenDraws++
        return hide
    }

    private fun hidesOther(entity: Entity): Boolean {
        val visible = visibleMobs ?: return false
        if (entity is Mob) return entity.id !in visible
        if (entity !is ArmorStand || entity.customName == null) return false
        val level = entity.level()
        return SlayerPairingRules.hidesNameTag(entity.id, { level.getEntity(it) is Mob }, visible)
    }

    private fun updateHiding(snapshot: SlayerBossTracker.Snapshot) {
        hiddenBoxed = if (s.hideBoxed.value()) {
            val ids = HashSet<Int>()
            for (target in targets) ids.add(target.entity.id)
            for (demon in BlazeSlayerModule.INSTANCE.boxedBodies()) ids.add(demon.id)
            ids
        } else {
            emptySet()
        }
        val fighting = s.hideOthers.value() && snapshot.ownBoss != null
        if (fighting != (visibleMobs != null)) diagnostics.event("HIDE_OTHERS on=$fighting hiddenDraws=$hiddenDraws")
        visibleMobs = if (fighting) fightMobs(snapshot) else null
    }

    /** Bosses, minibosses, Blaze demons and Wolf chiefs, with whatever rides them or carries them. */
    private fun fightMobs(snapshot: SlayerBossTracker.Snapshot): Set<Int> {
        val kept = ArrayList<Entity>()
        for (boss in snapshot.bosses) kept.add(boss.body)
        for (mini in snapshot.minibosses) kept.add(mini.body)
        for (demon in snapshot.attunements) kept.add(demon.body)
        for (label in snapshot.labels) {
            if (WolfFightRules.chief(label.text) == null) continue
            val level = label.entity.level()
            for (gap in 1..SlayerPairingRules.MAX_ID_GAP) {
                val body = level.getEntity(label.entity.id - gap) as? Mob ?: continue
                kept.add(body)
                break
            }
        }
        val ids = HashSet<Int>()
        for (entity in kept) for (part in entity.rootVehicle.selfAndPassengers) ids.add(part.id)
        return ids
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val player = Minecraft.getInstance().player
        if (!isActive() || player == null) {
            targets = emptyList()
            clearHiding()
            restorePupNames()
            diagnostics.statusOnChange { "idle active=false eligible=${SlayerBossTracker.eligible()}" }
            return
        }
        val snapshot = SlayerBossTracker.snapshot
        val rangeSquared = s.range.intValue().toDouble() * s.range.intValue()
        val next = ArrayList<Target>()
        var own = 0
        var others = 0
        for (boss in snapshot.bosses) {
            if (boss.body.distanceToSqr(player) > rangeSquared) continue
            if (!(boss.own && s.ownBoss.value()) && !(!boss.own && s.otherBosses.value())) continue
            val attunement = if (boss.family == SlayerRules.Family.DEMONLORD) {
                BlazeSlayerModule.INSTANCE.attunementFor(boss.body)
            } else {
                null
            }
            if (attunement != null) {
                next.add(Target(boss.body, attunement.argb and 0x00FFFFFF or (0x40 shl 24), attunement.argb))
            } else {
                next.add(Target(boss.body, s.bossFill.argb(), s.bossOutline.argb()))
            }
            if (boss.own) own++ else others++
        }
        var minis = 0
        if (s.minibosses.value()) {
            for (mini in snapshot.minibosses) {
                if (mini.body.distanceToSqr(player) > rangeSquared) continue
                next.add(Target(mini.body, s.minibossFill.argb(), s.minibossOutline.argb()))
                minis++
            }
        }
        targets = java.util.List.copyOf(next)
        updateHiding(snapshot)

        var pupsThisTick = 0
        if (s.hidePupNames.value()) {
            hiddenPupStands.removeIf { it.isRemoved }
            for (label in snapshot.labels) {
                if (SlayerRules.isPupLabel(label.text) && label.entity.isCustomNameVisible) {
                    label.entity.isCustomNameVisible = false
                    hiddenPupStands.add(label.entity)
                    pupsThisTick++
                }
            }
            pupNamesHidden += pupsThisTick
        } else if (hiddenPupStands.isNotEmpty()) {
            restorePupNames()
        }

        // Body ids in the signature, so a box moving to another mob shows up in the log as a TARGETS line.
        val signature = "$own/$others/$minis/${snapshot.ownerUnverified}/" + next.joinToString(",") { it.entity.id.toString() }
        if (signature != lastSignature) {
            lastSignature = signature
            diagnostics.event(
                "TARGETS own=$own others=$others minibosses=$minis ownerLabels=${snapshot.ownerLabelsSeen} " +
                    "ownerUnverified=${snapshot.ownerUnverified} bossesSeen=${snapshot.bosses.size} " +
                    "bodies=${snapshot.bosses.joinToString(",") { "${it.label.id}>${it.body.id}" }}",
            )
        }
        if (pupsThisTick > 0) diagnostics.event("PUP_NAMES_HIDDEN count=$pupsThisTick total=$pupNamesHidden")
        diagnostics.statusOnChangeBy(20L, { signature }) {
            "active=true own=$own others=$others minibosses=$minis labels=${snapshot.labels.size} " +
                "bodies=${snapshot.bodies.size} scans=${SlayerBossTracker.scans} pupNamesHidden=$pupNamesHidden " +
                "hiddenBoxed=${hiddenBoxed.size} hidingOthers=${visibleMobs != null} hiddenDraws=$hiddenDraws"
        }
    }

    /** Whether this module currently draws a box on [body], so Blaze Slayer can skip its own box for the boss. */
    fun draws(body: Entity): Boolean = isActive() && targets.any { it.entity === body }

    fun render(context: LevelRenderContext) {
        if (!isActive()) return
        val current = targets
        if (current.isEmpty()) return
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val camera = client.gameRenderer.mainCamera().position()
        val buffers = WorldRenderBuffer.current()
        val rangeSquared = s.range.intValue().toDouble() * s.range.intValue()
        var drew = false
        for (target in current) {
            val entity = target.entity
            if (entity.isRemoved || player.distanceToSqr(entity) > rangeSquared) continue
            val bounds = ProjectedLabelRenderer.entityBox(entity)
            EspRenderer.renderBox(
                context.poseStack(), buffers, bounds.minX - camera.x, bounds.minY - camera.y, bounds.minZ - camera.z,
                bounds.xsize, bounds.ysize, bounds.zsize, target.fill, target.outline, 2.0f, s.depthCheck.value(),
            )
            drew = true
        }
        if (drew) GeilerAddonsRenderTypes.endBatches(buffers)
    }

    /** Declared in `module-settings.json`; this module only binds behaviour to the setting ids. */
    private class Settings {
        val spec = ModuleSettingsSpec.of("Slayer Boss Highlight")
        val ownBoss = spec.toggle("ownBoss")
        val otherBosses = spec.toggle("otherBosses")
        val bossFill = spec.color("bossFill")
        val bossOutline = spec.color("bossOutline")
        val minibosses = spec.toggle("minibosses")
        val minibossFill = spec.color("minibossFill")
        val minibossOutline = spec.color("minibossOutline")
        val hidePupNames = spec.toggle("hidePupNames")
        val hideBoxed = spec.toggle("hideBoxed")
        val hideOthers = spec.toggle("hideOthers")
        val range = spec.slider("range")
        val depthCheck = spec.toggle("depthCheck")
    }

    companion object {
        @JvmField
        val INSTANCE = SlayerBossHighlightModule(Settings())
    }
}
