package geiler.addons.client.module.impl

import geiler.addons.client.entity.ClientEntitySnapshot
import geiler.addons.client.entity.CocoonRules
import geiler.addons.client.fishing.SeaCreatureRules
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.render.ProjectedLabelRenderer
import geiler.addons.client.tree.ChatText
import geiler.addons.client.utility.DurationText
import geiler.addons.client.utility.PlayerAlerts
import geiler.addons.client.utility.SkullTextures
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.Vec3

/**
 * Cocoon Alert: a title and sound when you cocoon your Slayer boss or a rare sea creature (both read from chat), and the mob
 * name with a hatch countdown on every cocoon in sight. The overlay is off in the Rift, where the larva heads are ordinary mobs.
 */
class CocoonAlertModule private constructor(spec: ModuleSettingsSpec.Spec) : Module(
    "Cocoon Alert",
    "Warns when you cocoon a Slayer boss or rare sea creature and shows a hatch timer on cocoons.",
    Category.COMBAT,
    false,
    *spec.settings.toTypedArray(),
) {
    private val slayerWarning = spec.toggle("slayerWarning")
    private val seaCreatureWarning = spec.toggle("seaCreatureWarning")
    private val overlay = spec.toggle("overlay")

    private val diagnostics = moduleDiagnostics(Category.COMBAT, 8, 100L, 300)
    private val tracker = CocoonRules.Tracker()
    private var lastLevel: ClientLevel? = null
    private var ticks = 0
    private var plingsLeft = 0

    override fun onEnable() {
        reset()
        diagnostics.enable("slayer=${slayerWarning.value()} seaCreature=${seaCreatureWarning.value()} overlay=${overlay.value()}")
    }

    override fun onDisable() {
        reset()
        diagnostics.disable()
    }

    private fun reset() {
        tracker.clear()
        plingsLeft = 0
    }

    /** Called for every clean game chat line. */
    fun onChatMessage(content: String) {
        if (!isEnabled() || !SkyblockItems.inSkyblock()) return
        if (CocoonRules.isSlayerBoss(content)) {
            diagnostics.event("CHAT slayerBoss warn=${slayerWarning.value()}")
            if (!slayerWarning.value()) return
            PlayerAlerts.alert("§lSlayer Boss Cocooned!", playSound = false)
            plingsLeft = SLAYER_PLINGS
            return
        }
        val name = CocoonRules.cocoonedMob(content) ?: return
        val rare = SeaCreatureRules.byName(name) != null
        diagnostics.event("CHAT mob=$name rareSeaCreature=$rare warn=${seaCreatureWarning.value()}")
        if (!rare || !seaCreatureWarning.value()) return
        PlayerAlerts.alert("§c$name Has Been Cocooned", playSound = false)
        PlayerAlerts.chat("§c$name Has Been Cocooned")
        plingsLeft = SEA_CREATURE_PLINGS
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
        if (level == null || player == null) return
        ticks++
        if (plingsLeft > 0 && ticks % PLING_TICKS == 0) {
            plingsLeft--
            ModuleSounds.play("minecraft:block.note_block.pling")
        }
        val island = HypixelModApi.currentIsland()
        if (!overlay.value() || !SkyblockItems.inSkyblock() || island == Island.THE_RIFT) {
            tracker.clear()
        } else if (ticks % SCAN_TICKS == 0) {
            scan(level, player)
        }
        diagnostics.status { "island=$island overlay=${overlay.value()} cocoons=${tracker.cocoons.size} suppressedEvents=$it" }
    }

    private fun scan(level: ClientLevel, player: net.minecraft.client.player.LocalPlayer) {
        val now = now()
        val stands = ClientEntitySnapshot.nearby(level, player, SCAN_RANGE).filterIsInstance<ArmorStand>()
        for (stand in stands) stand.customName?.let { tracker.label(stand.id, ChatText.plain(it.string), stand.x, stand.y, stand.z, now) }
        for (stand in stands) {
            if (SkullTextures.textureHash(stand.getItemBySlot(EquipmentSlot.HEAD)) != CocoonRules.SKULL_HASH) continue
            tracker.stand(stand.id, stand.x, stand.y, stand.z, now)?.let { diagnostics.event("COCOON id=${it.id} mob=${it.mob} distance=${player.distanceTo(stand).toInt()}") }
        }
        tracker.prune(now) { id ->
            (level.getEntity(id) != null).also { present -> if (!present) diagnostics.event("GONE id=$id") }
        }
        for (cocoon in tracker.cocoons) {
            val stand = level.getEntity(cocoon.id) ?: continue
            if (!cocoon.seen && player.distanceTo(stand) <= CocoonRules.SIGHT_DISTANCE) cocoon.seen = player.hasLineOfSight(stand)
        }
    }

    /** The mob name and the countdown on each cocoon, as world text through the shared projector. */
    fun renderHud(graphics: GuiGraphicsExtractor) {
        if (!isEnabled() || tracker.cocoons.isEmpty()) return
        val client = Minecraft.getInstance()
        if (client.level == null || client.gui.hud.isHidden()) return
        val camera = client.gameRenderer.mainCamera()
        val now = now()
        for (cocoon in tracker.cocoons) {
            if (!cocoon.seen) continue
            val at = Vec3(cocoon.x, cocoon.y + LIFT, cocoon.z)
            val left = cocoon.leftMs(now)
            ProjectedLabelRenderer.drawFloatingText(graphics, camera, client.font, at, cocoon.mob, WHITE, SCALE, -LINE_PIXELS)
            ProjectedLabelRenderer.drawFloatingText(
                graphics, camera, client.font, at, DurationText.seconds(left / 1000.0), CocoonRules.timerColor(left), SCALE,
            )
        }
    }

    private fun now() = System.nanoTime() / 1_000_000L

    companion object {
        private const val SCAN_TICKS = 2
        private const val SCAN_RANGE = 64.0
        private const val SLAYER_PLINGS = 10
        private const val SEA_CREATURE_PLINGS = 5
        private const val PLING_TICKS = 2
        private const val LIFT = 1.5
        private const val SCALE = 1.3f
        private const val LINE_PIXELS = 13f
        private const val WHITE = 0xFFFFFFFF.toInt()

        @JvmField
        val INSTANCE = CocoonAlertModule(ModuleSettingsSpec.of("Cocoon Alert"))
    }
}
