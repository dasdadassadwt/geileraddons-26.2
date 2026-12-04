package geiler.addons.client.module.impl

import geiler.addons.client.crimson.AshfangRules
import geiler.addons.client.hud.HudElement
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.render.WorldRenderBuffer
import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.SkullTextures
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.level.entity.EntityTypeTest
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.Locale

/** Ashfang fight helpers: blaze boxes, gravity orbs, blazing souls, hiding clutter and two timers. */
class AshfangHelperModule private constructor(private val spec: ModuleSettingsSpec.Spec) : Module(
    "Ashfang Helper",
    "Helps with the Ashfang fight on the Crimson Isle.",
    Category.COMBAT,
    false,
    *spec.settings.toTypedArray(),
) {
    private val highlightBlazes = spec.toggle("highlightBlazes")
    private val freezeCooldown = spec.toggle("freezeCooldown")
    private val resetTime = spec.toggle("resetTime")
    private val gravityOrbs = spec.toggle("gravityOrbs")
    private val gravityColor = spec.color("gravityColor")
    private val blazingSouls = spec.toggle("blazingSouls")
    private val soulColor = spec.color("soulColor")
    private val hideParticles = spec.toggle("hideParticles")
    private val hideFullNames = spec.toggle("hideFullNames")
    private val hideDamageSplash = spec.toggle("hideDamageSplash")

    private val diagnostics = moduleDiagnostics(Category.COMBAT, 8, 100L, 300)
    private val tracker = LabeledMobTracker { name -> AshfangRules.tag(ChatText.plain(name.string)) }
    private val orbs = ArrayList<ArmorStand>()
    private val souls = ArrayList<ArmorStand>()
    private val hiddenLabels = HashSet<Int>()
    private val seenBlazes = HashSet<Int>()
    private val clock = AshfangRules.ResetClock()
    private var boss: Entity? = null
    private var lastLevel: ClientLevel? = null
    private var frozenUntilMs = 0L
    private var ticks = 0
    private var freezes = 0
    private var hidden = 0L

    val freezeHud: HudElement = Timer("ashfang_freeze", "Ashfang Freeze Cooldown", freezeCooldown, "§cAshfang Freeze: §a3.0s") {
        val left = frozenUntilMs - System.currentTimeMillis()
        if (left > 0) "§cAshfang Freeze: §a${seconds(left)}" else null
    }

    val resetHud: HudElement = Timer("ashfang_reset", "Ashfang Reset Time", resetTime, "§cAshfang next reset in: §b46.1s") {
        clock.remainingMs(System.currentTimeMillis())?.let {
            "§cAshfang next reset in: " + if (it == 0L) "§aNow!" else "§b${seconds(it)}"
        }
    }

    init {
        group(*spec.groups.toTypedArray())
    }

    /** The fight helpers only act while Ashfang's own name tag is loaded. */
    private val fighting: Boolean get() = isActive() && boss != null

    override fun isActive(): Boolean = isEnabled() && HypixelModApi.currentIsland() == Island.CRIMSON_ISLE

    override fun inactiveReason(): String? {
        if (!isEnabled() || isActive()) return null
        return HypixelModApi.reasonNotOn(Island.CRIMSON_ISLE)
    }

    override fun onEnable() {
        reset()
        diagnostics.enable(
            "blazes=${highlightBlazes.value()} freeze=${freezeCooldown.value()} reset=${resetTime.value()} " +
                "orbs=${gravityOrbs.value()} souls=${blazingSouls.value()} hideParticles=${hideParticles.value()} " +
                "hideNames=${hideFullNames.value()} hideDamage=${hideDamageSplash.value()}",
        )
    }

    override fun onDisable() {
        reset()
        diagnostics.disable()
    }

    override fun onWorldChanged() = reset()

    private fun reset() {
        tracker.clear()
        orbs.clear()
        souls.clear()
        hiddenLabels.clear()
        seenBlazes.clear()
        clock.clear()
        boss = null
        frozenUntilMs = 0L
        ticks = 0
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val client = Minecraft.getInstance()
        val level = client.level
        val player = client.player
        if (level !== lastLevel) {
            lastLevel = level
            reset()
        }
        if (level == null || player == null || !isActive()) {
            if (boss != null) reset()
            return
        }
        if (++ticks >= SCAN_TICKS) {
            ticks = 0
            scan(level, player.position())
        }
        diagnostics.status {
            "active=true boss=${boss != null} blazes=${tracker.sightings.size} orbs=${orbs.size} souls=${souls.size} " +
                "freezes=$freezes hiddenFrames=$hidden scan=${tracker.lastScan} suppressedEvents=$it"
        }
    }

    private fun scan(level: ClientLevel, at: Vec3) {
        val player = Minecraft.getInstance().player ?: return
        tracker.scan(level, player, SCAN_RANGE)
        val found = tracker.sightings.firstOrNull { it.tag.blaze == null }?.body
        val previous = boss
        if (found == null && previous != null) {
            // A boss that vanished next to the player died; one that left the loaded area keeps the clock.
            if (previous.position().distanceTo(at) < SCAN_RANGE / 2) clock.clear()
            diagnostics.event("BOSS_LOST")
        } else if (found != null && previous == null) {
            diagnostics.event("BOSS_FOUND distance=${found.position().distanceTo(at).toInt()}")
        }
        boss = found
        hiddenLabels.clear()
        orbs.clear()
        souls.clear()
        if (found == null) return
        for (sighting in tracker.sightings) {
            if (sighting.tag.blaze == null) continue
            if (sighting.tag.fullHealth) hiddenLabels.add(sighting.label.id)
            if (seenBlazes.size < MAX_SEEN && seenBlazes.add(sighting.body.id)) {
                clock.blazeSeen(System.currentTimeMillis())
                diagnostics.event("BLAZE ${sighting.tag.blaze} resetMs=${clock.remainingMs(System.currentTimeMillis())}")
            }
        }
        val area = AABB.ofSize(at, SCAN_RANGE, SCAN_RANGE, SCAN_RANGE)
        for (stand in level.getEntities(EntityTypeTest.forClass(ArmorStand::class.java), area) { true }) {
            when (SkullTextures.textureHash(stand.getItemBySlot(EquipmentSlot.HEAD))) {
                ORB_TEXTURE -> orbs.add(stand)
                SOUL_TEXTURE -> souls.add(stand)
            }
        }
    }

    fun onChatMessage(plain: String) {
        if (!fighting || !AshfangRules.isFreeze(plain)) return
        frozenUntilMs = System.currentTimeMillis() + AshfangRules.FREEZE_MS
        freezes++
        diagnostics.event("FREEZE count=$freezes")
    }

    /** Server particles, dropped for the whole fight. */
    fun hidesParticles(): Boolean = fighting && hideParticles.value()

    /** Entities left out of the visible set: damage numbers, glowstone effect stands and full-health blaze names. */
    fun shouldHide(entity: Entity): Boolean {
        if (entity !is ArmorStand || !fighting) return false
        val hide = (hideFullNames.value() && entity.id in hiddenLabels) ||
            (hideDamageSplash.value() && entity.customName?.let { AshfangRules.isDamageSplash(ChatText.plain(it.string)) } == true) ||
            (hideParticles.value() && EquipmentSlot.entries.any { entity.getItemBySlot(it).hoverName.string == "Glowstone" })
        if (hide) hidden++
        return hide
    }

    fun render(context: LevelRenderContext) {
        if (!fighting) return
        val cam = Minecraft.getInstance().gameRenderer.mainCamera().position()
        val pose = context.poseStack()
        val buffer = WorldRenderBuffer.current()
        if (highlightBlazes.value()) {
            for (sighting in tracker.sightings) {
                val blaze = sighting.tag.blaze ?: continue
                if (sighting.body.isRemoved) continue
                val box = ProjectedLabelRenderer.entityBox(sighting.body)
                EspRenderer.renderBox(
                    pose, buffer, box.minX - cam.x, box.minY - cam.y, box.minZ - cam.z, box.xsize, box.ysize, box.zsize,
                    (BLAZE_ALPHA shl 24) or blaze.color, (0xFF shl 24) or blaze.color, LINE_WIDTH, true,
                )
            }
        }
        if (blazingSouls.value()) {
            for (soul in souls) {
                if (soul.isRemoved) continue
                val at = ProjectedLabelRenderer.entityBox(soul)
                EspRenderer.renderBox(
                    pose, buffer, at.center.x - SOUL_SIZE / 2 - cam.x, at.minY + SOUL_LIFT - cam.y,
                    at.center.z - SOUL_SIZE / 2 - cam.z, SOUL_SIZE, SOUL_SIZE, SOUL_SIZE,
                    soulColor.argb(), soulColor.opaqueArgb(), LINE_WIDTH,
                )
            }
        }
        if (gravityOrbs.value()) {
            for (orb in orbs) {
                if (orb.isRemoved) continue
                val at = ProjectedLabelRenderer.entityBox(orb)
                val x = at.center.x - cam.x
                val z = at.center.z - cam.z
                val bottom = at.minY - ORB_DEPTH - cam.y
                EspRenderer.renderFlatArea(pose, buffer, x, bottom, z, ORB_RADIUS, 0.0, false, gravityColor.argb(), false)
                for (ring in 0..ORB_RINGS) {
                    EspRenderer.renderRing(
                        pose, buffer, x, bottom + ORB_HEIGHT * ring / ORB_RINGS, z, ORB_RADIUS.toFloat(),
                        gravityColor.opaqueArgb(), LINE_WIDTH, false,
                    )
                }
            }
        }
        GeilerAddonsRenderTypes.endBatches(buffer)
    }

    fun renderHud(graphics: GuiGraphicsExtractor) {
        if (!fighting) return
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        if (client.gui.hud.isHidden()) return
        val camera = client.gameRenderer.mainCamera()
        fun label(entity: ArmorStand, text: String) {
            if (entity.isRemoved) return
            val distance = player.distanceTo(entity).toDouble()
            if (distance >= AshfangRules.LABEL_RANGE) return
            val at = ProjectedLabelRenderer.entityBox(entity)
            ProjectedLabelRenderer.drawFloatingText(
                graphics, camera, client.font, Vec3(at.center.x, at.minY + LABEL_LIFT, at.center.z), text,
                AshfangRules.distanceColor(distance), 1.0f,
            )
        }
        if (blazingSouls.value()) souls.forEach { label(it, "Blazing Soul") }
        if (gravityOrbs.value()) orbs.forEach { label(it, "Gravity Orb") }
    }

    private fun seconds(ms: Long): String = String.format(Locale.ROOT, "%.1fs", ms / 1000.0)

    private inner class Timer(
        private val key: String,
        private val title: String,
        private val toggle: BooleanSetting,
        private val sample: String,
        private val line: () -> String?,
    ) : HudElement {
        override fun id(): String = key

        override fun displayName(): String = title

        override fun module(): Module = this@AshfangHelperModule

        override fun hudIslands(): Set<Island> = setOf(Island.CRIMSON_ISLE)

        override fun editorListed(): Boolean = toggle.value()

        override fun visible(): Boolean = toggle.value() && fighting && line() != null

        override fun width(font: Font?): Int = font!!.width(line() ?: sample)

        override fun height(font: Font?): Int = font!!.lineHeight

        override fun render(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) =
            graphics.text(font, line() ?: sample, x, y, -1)

        override fun renderPreview(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) =
            graphics.text(font, line() ?: sample, x, y, -1)
    }

    companion object {
        private const val SCAN_TICKS = 4
        private const val SCAN_RANGE = 64.0
        private const val MAX_SEEN = 512
        private const val LINE_WIDTH = 2.0f
        private const val BLAZE_ALPHA = 40
        private const val SOUL_SIZE = 0.7
        private const val SOUL_LIFT = 1.4
        private const val ORB_RADIUS = 3.5
        private const val ORB_HEIGHT = 4.5
        private const val ORB_DEPTH = 2.0
        private const val ORB_RINGS = 3
        private const val LABEL_LIFT = 2.5

        /** SkyHanni-REPO `constants/Skulls.json` (MIT) `ASHFANG_*` heads, as skin hashes. */
        private const val SOUL_TEXTURE = "8287b397daf9516a0bd76f5f1b7bf979515df3d5d833e0635fa68b37ee082212"
        private const val ORB_TEXTURE = "6de3564d5f2056a7e17e96419218b4213848a2f4d2b5fe035b7460c986e6f48c"

        @JvmField
        val INSTANCE = AshfangHelperModule(ModuleSettingsSpec.of("Ashfang Helper"))
    }
}
