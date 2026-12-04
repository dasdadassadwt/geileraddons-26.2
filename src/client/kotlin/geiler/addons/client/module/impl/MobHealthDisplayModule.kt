package geiler.addons.client.module.impl

import geiler.addons.client.entity.RareMob
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.Setting
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.slayer.MobHealthText
import geiler.addons.client.slayer.SlayerBossPhases
import geiler.addons.client.slayer.SlayerBossTracker
import geiler.addons.client.slayer.SlayerPhaseProgress
import geiler.addons.client.slayer.SlayerRules
import geiler.addons.client.tree.ChatText
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.Vec3
import java.util.EnumMap

/** Floating name and health text over the selected mobs: Slayer bosses and minibosses and the rare mobs. */
class MobHealthDisplayModule private constructor(private val s: Settings) : Module(
    "Mob Health Display",
    "Shows name and health above selected mobs.",
    Category.COMBAT,
    false,
    *s.all().toTypedArray<Setting>(),
) {
    private class Line(val text: String, val color: Int)

    private class Tag(val body: Entity, val lines: List<Line>)

    private val diagnostics = moduleDiagnostics(Category.COMBAT, 8, 100L, 300)
    private val tracker = LabeledMobTracker(npcBodies = true) { name ->
        RareMob.fromNameTag(ChatText.plain(name.string), HypixelModApi.currentIsland())
    }
    private var rare: List<LabeledMobTracker.Sighting<RareMob>> = emptyList()
    /** Phases of each boss body in sight, resolved from the first health read of it. */
    private val phases = HashMap<Int, Pair<SlayerBossPhases.Tier, SlayerPhaseProgress>>()
    private var tags: List<Tag> = emptyList()
    private var lastLevel: ClientLevel? = null
    private var ticks = 0
    private var drawn = 0

    init {
        group(
            SettingGroup("Text", s.name, s.health, s.percent, s.hitShield, s.nextPhase),
            SettingGroup("Slayer").containing(
                SettingGroup.switchedFolded("Bosses", s.bosses, *s.bossFamilies.values.toTypedArray<Setting>()),
                SettingGroup.switchedFolded("Minibosses", s.minibosses, *s.miniFamilies.values.toTypedArray<Setting>()),
            ),
            SettingGroup.folded("Rare Mobs").containing(
                *RareMob.entries.map { it.island }.distinct().map { island ->
                    SettingGroup.folded(
                        island.label(),
                        *RareMob.entries.filter { it.island == island }.map { mobToggle(it) }.toTypedArray<Setting>(),
                    )
                }.toTypedArray(),
            ),
        )
    }

    override fun settingTooltip(setting: Setting): String? = when (setting) {
        s.name -> "Short writes Slayer bosses as Eman T4; other mobs always show their full name."
        s.health -> "Left In Phase counts down to the end of the current Voidgloom or Demonlord phase; mobs without phases show their total."
        s.percent -> "Share of the phase with Left In Phase, otherwise of the maximum."
        s.hitShield -> "While a Voidgloom hit shield is up, the hits left instead of health."
        s.nextPhase -> "A third line with the next boss ability, the health it starts at and the damage until then."
        else -> null
    }

    fun mobToggle(mob: RareMob): BooleanSetting = s.mobs.getValue(mob)

    /** Whether the shared Slayer scan has to run for this module. */
    fun wantsSlayerScan(): Boolean = isEnabled() && (s.bosses.value() || s.minibosses.value())

    override fun onEnable() {
        reset()
        diagnostics.enable(
            "name=${s.name.value()} health=${s.health.value()} percent=${s.percent.value()} hitShield=${s.hitShield.value()} " +
                "nextPhase=${s.nextPhase.value()} bosses=${s.bosses.value()} minis=${s.minibosses.value()} rare=${RareMob.entries.filter { mobToggle(it).value() }}",
        )
    }

    override fun onDisable() {
        reset()
        diagnostics.disable()
    }

    private fun reset() {
        tracker.clear()
        rare = emptyList()
        phases.clear()
        tags = emptyList()
        ticks = 0
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val client = Minecraft.getInstance()
        val level = client.level
        val player = client.player
        if (level == null || player == null) {
            reset()
            return
        }
        if (level !== lastLevel) {
            lastLevel = level
            reset()
        }
        val island = HypixelModApi.currentIsland()
        if (++ticks >= SCAN_TICKS) {
            ticks = 0
            rare = if (RareMob.entries.none { it.island == island && mobToggle(it).value() }) emptyList()
            else RareMobHighlighterModule.INSTANCE.find(tracker, level, player, island) { mobToggle(it).value() }
        }
        val next = ArrayList<Tag>()
        val slayer = wantsSlayerScan() && SlayerBossTracker.eligible()
        val snapshot = SlayerBossTracker.snapshot
        if (slayer && s.bosses.value()) for (boss in snapshot.bosses) {
            if (s.bossFamilies.getValue(boss.family).value()) next.add(bossTag(boss, snapshot))
        }
        if (slayer && s.minibosses.value()) for (mini in snapshot.minibosses) {
            if (s.miniFamilies.none { (family, on) -> on.value() && SlayerRules.isMinibossName(mini.name, family) }) continue
            next.add(tag(mini.body, SlayerRules.minibossName(mini.name) ?: mini.name, MINI_COLOR, mini.name))
        }
        for (sighting in rare) {
            if (next.any { it.body === sighting.body }) continue
            val label = sighting.label.customName?.let { ChatText.plain(it.string) }
            next.add(tag(sighting.body, sighting.tag.title, 0xFF000000.toInt() or sighting.tag.color, label))
        }
        tags = next
        diagnostics.status {
            "island=$island tags=${tags.size} bosses=${snapshot.bosses.size} minis=${snapshot.minibosses.size} " +
                "rare=${rare.size} phased=${phases.size} drawn=$drawn suppressedEvents=$it"
        }
    }

    private fun tag(body: Entity, name: String, color: Int, label: String?): Tag {
        val lines = ArrayList<Line>(2)
        if (s.name.value() != MobHealthText.OFF) lines.add(Line(name, color))
        MobHealthText.read(label)?.let { healthLine(it, null, 1) }?.let(lines::add)
        return Tag(body, lines)
    }

    private fun healthLine(reading: MobHealthText.Reading, tableMax: Long?, phases: Int): Line? =
        MobHealthText.healthLine(s.health.value(), reading, tableMax, phases, s.percent.value())?.let { Line(it, HEALTH_COLOR) }

    private fun bossTag(boss: SlayerBossTracker.Boss, snapshot: SlayerBossTracker.Snapshot): Tag {
        val label = boss.label.customName?.let { ChatText.plain(it.string) } ?: ""
        val hits = MobHealthText.hits(label)
        val reading = if (hits == null) MobHealthText.read(label) else null
        // shortcut: a tag without a maximum gives the tier from the first health seen, so a boss first seen mid-fight can
        // get a lower tier; read the tier from the owner's quest if that shows up live.
        if (reading != null && boss.body.id !in phases) {
            if (phases.size >= MAX_PHASED) phases.keys.retainAll(snapshot.bosses.map { it.body.id }.toSet())
            SlayerBossPhases.resolveTier(boss.family, reading.max ?: reading.current)?.let {
                phases[boss.body.id] = it to SlayerPhaseProgress(it)
                diagnostics.event("TIER family=${boss.family} firstRead=${reading.current} max=${reading.max} tier=${it.number} own=${boss.own}")
            }
        }
        val phase = phases[boss.body.id]
        val lines = ArrayList<Line>(3)
        val tier = phase?.first?.number
        val name = when (s.name.value()) {
            MobHealthText.OFF -> null
            FULL -> MobHealthText.withTier(SlayerRules.bossName(label) ?: SlayerRules.bossTitle(boss.family), tier)
            else -> MobHealthText.shortName(boss.family, tier)
        }
        if (name != null) lines.add(Line(name, if (boss.own) OWN_COLOR else BOSS_COLOR))
        if (hits != null && s.hitShield.value()) lines.add(Line("$hits hits", PHASE_COLOR))
        if (reading != null) {
            healthLine(reading, phase?.first?.maxHealth, MobHealthText.phases(boss.family, tier))?.let(lines::add)
            if (phase != null && s.nextPhase.value()) {
                phase.second.update(reading.current)
                phase.second.rows(reading.current).firstOrNull { it.status == SlayerPhaseProgress.Status.NEXT }
                    ?.let { lines.add(Line(SlayerBossPhases.rowText(it), PHASE_COLOR)) }
            }
        }
        return Tag(boss.body, lines)
    }

    /** World text through the shared projector, stacked upwards from just above the mob. */
    fun renderHud(graphics: GuiGraphicsExtractor) {
        if (!isEnabled() || tags.isEmpty()) return
        val client = Minecraft.getInstance()
        if (client.level == null || client.player == null || client.gui.hud.isHidden()) return
        val camera = client.gameRenderer.mainCamera()
        drawn = 0
        for (tag in tags) {
            if (tag.body.isRemoved || !tag.body.isAlive) continue
            val box = ProjectedLabelRenderer.entityBox(tag.body)
            val at = Vec3(box.center.x, box.maxY + LIFT, box.center.z)
            tag.lines.forEachIndexed { index, line ->
                val up = (index - tag.lines.size) * LINE_PIXELS
                if (ProjectedLabelRenderer.drawFloatingText(graphics, camera, client.font, at, line.text, line.color, 1.0f, up)) drawn++
            }
        }
    }

    private class Settings {
        val name = ChoiceSetting("Name", SHORT, SHORT, FULL, MobHealthText.OFF)
        val health = ChoiceSetting(
            "Health", MobHealthText.PHASE, MobHealthText.PHASE, MobHealthText.TOTAL, MobHealthText.TOTAL_MAX, MobHealthText.OFF,
        )
        val percent = BooleanSetting("Percent", false)
        val hitShield = BooleanSetting("Hit Shield", true)
        val nextPhase = BooleanSetting("Next Ability", false)
        val bosses = BooleanSetting("Slayer Bosses", true)
        val minibosses = BooleanSetting("Slayer Minibosses", true)
        val bossFamilies: Map<SlayerRules.Family, BooleanSetting> =
            SlayerRules.Family.entries.associateWith { BooleanSetting(SlayerRules.bossTitle(it), true) }

        /** Vampire Slayer has no minibosses. */
        val miniFamilies: Map<SlayerRules.Family, BooleanSetting> = (SlayerRules.Family.entries - SlayerRules.Family.VAMPIRE)
            .associateWith { BooleanSetting("${SlayerRules.bossTitle(it).substringBefore(' ')} Minibosses", true) }
        val mobs: Map<RareMob, BooleanSetting> = EnumMap<RareMob, BooleanSetting>(RareMob::class.java).apply {
            for (mob in RareMob.entries) put(mob, BooleanSetting(mob.title, !mob.common()))
        }

        fun all(): List<Setting> = listOf<Setting>(name, health, percent, hitShield, nextPhase, bosses, minibosses) +
            bossFamilies.values + miniFamilies.values + mobs.values
    }

    companion object {
        private const val SHORT = "Short"
        private const val FULL = "Full"
        private const val SCAN_TICKS = 10
        private const val MAX_PHASED = 32
        private const val LIFT = 0.9
        private const val LINE_PIXELS = 10f
        private const val OWN_COLOR = 0xFFFF5555.toInt()
        private const val BOSS_COLOR = 0xFFFFAA00.toInt()
        private const val MINI_COLOR = 0xFFFF55FF.toInt()
        private const val HEALTH_COLOR = 0xFF55FF55.toInt()
        private const val PHASE_COLOR = 0xFFFFFF55.toInt()

        @JvmField
        val INSTANCE = MobHealthDisplayModule(Settings())
    }
}
