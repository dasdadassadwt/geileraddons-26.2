package geiler.addons.client.module.impl

import com.mojang.blaze3d.platform.InputConstants
import geiler.addons.client.fishing.FishingAutoHookState
import geiler.addons.client.fishing.FishingHookRules
import geiler.addons.client.hud.HudElement
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.module.Setting
import geiler.addons.client.performance.PingTracker
import geiler.addons.client.utility.SkyblockItems
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.projectile.FishingHook
import net.minecraft.world.item.Items
import net.minecraft.world.level.entity.EntityTypeTest
import org.lwjgl.glfw.GLFW
import java.util.Locale
import java.util.Random

/**
 * Shows the game's own hook timer big: once a fish is on its way Hypixel puts an armor stand near the hook that counts
 * down and then reads `!!!`; this mirrors its name at the movable HUD position, optionally adjusts it for ping, and
 * can auto-reel, trigger Hyperion or Flaming Flay, and recast.
 */
class FishingHookDisplayModule private constructor(settings: Settings) : Module(
    "Fishing Hook Display",
    "Shows the fish countdown and the !!! bite marker big as a movable HUD element, with ping compensation and Auto Hook.",
    Category.FISHING,
    false,
    *settings.spec.settings.toTypedArray(),
), HudElement {
    private val scale = settings.scale
    private val sound = settings.sound
    private val pingAdjuster = settings.pingAdjuster
    private val pingDelayMs = settings.pingDelayMs
    private val autoHook = settings.autoHook
    private val autoHookMode = settings.autoHookMode
    private val autoHookKey = settings.autoHookKey
    private val autoHookTiming = settings.autoHookTiming
    private val reactionMinMs = settings.reactionMinMs
    private val reactionMaxMs = settings.reactionMaxMs
    private val afterReelAction = settings.afterReelAction
    private val hypeClicks = settings.hypeClicks
    private val hypeDelay1Ms = settings.hypeDelay1Ms
    private val hypeDelay2Ms = settings.hypeDelay2Ms
    private val hypeDelay3Ms = settings.hypeDelay3Ms
    private val hypeDelay4Ms = settings.hypeDelay4Ms
    private val hypeDelay5Ms = settings.hypeDelay5Ms
    private val flayHits = settings.flayHits
    private val flayDelay1Ms = settings.flayDelay1Ms
    private val flayDelay2Ms = settings.flayDelay2Ms
    private val autoRecast = settings.autoRecast
    private val recastDelayMs = settings.recastDelayMs

    private val diagnostics = moduleDiagnostics(Category.FISHING, 12, 100L, 300)
    private val autoHookState = FishingAutoHookState()
    private val random = Random()

    private var text: String? = null
    private var hookActive = false
    private var hookTicks = 0
    private var foundThisCast = false
    private var dumped = false
    private var bites = 0
    private var seenTexts = 0
    private var autoReels = 0
    private var castPendingUntilMs = 0L

    init {
        group(*settings.spec.groups.toTypedArray())
    }

    override fun isSettingVisible(setting: Setting): Boolean = when (setting) {
        pingDelayMs -> pingAdjuster.value()
        autoHookKey -> autoHookMode.value() == MODE_HOLD_KEY
        reactionMinMs, reactionMaxMs -> autoHookTiming.value() == TIMING_REACTION
        hypeClicks -> afterReelAction.value() == ACTION_HYPERION
        hypeDelay1Ms -> afterReelAction.value() == ACTION_HYPERION && hypeClicks.intValue() >= 1
        hypeDelay2Ms -> afterReelAction.value() == ACTION_HYPERION && hypeClicks.intValue() >= 2
        hypeDelay3Ms -> afterReelAction.value() == ACTION_HYPERION && hypeClicks.intValue() >= 3
        hypeDelay4Ms -> afterReelAction.value() == ACTION_HYPERION && hypeClicks.intValue() >= 4
        hypeDelay5Ms -> afterReelAction.value() == ACTION_HYPERION && hypeClicks.intValue() >= 5
        flayHits -> afterReelAction.value() == ACTION_FLAMING_FLAY
        flayDelay1Ms -> afterReelAction.value() == ACTION_FLAMING_FLAY && flayHits.value() != FLAY_NONE
        flayDelay2Ms -> afterReelAction.value() == ACTION_FLAMING_FLAY && flayHits.value() == FLAY_TWICE
        recastDelayMs -> autoRecast.value()
        else -> true
    }

    override fun onEnable() {
        reset()
        diagnostics.enable(
            "scale=${scale.intValue()} sound=${sound.value()} pingAdjuster=${pingAdjuster.value()} " +
                "pingDelayMs=${pingDelayMs.intValue()} autoHook=${autoHook.value()} mode=${autoHookMode.value()} afterReel=${afterReelAction.value()}",
        )
    }

    override fun onDisable() {
        reset()
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        reset()
    }

    /**
     * `Minecraft.startUseItem` HEAD: when Auto Hook is set to hold Right Click (either via mode or keybind),
     * cancels physical right-clicks to Hypixel while the bobber is out, a cast is pending, or a combo is running.
     */
    fun blocksUse(): Boolean {
        if (!isEnabled() || !autoHook.value() || !usesRightClickHold()) return false
        val client = Minecraft.getInstance()
        val player = client.player ?: return false
        if (client.gui.screen() != null || !SkyblockItems.inSkyblock()) return false
        val nowMs = System.currentTimeMillis()
        if (autoHookState.isBusy()) return true
        if (!player.mainHandItem.`is`(Items.FISHING_ROD)) return false
        val hook = findOwnHook(client.level, player)
        if (hook != null || nowMs < castPendingUntilMs) return true
        // First right-click with no bobber out casts the rod; guard repeat ticks while the button stays held.
        castPendingUntilMs = nowMs + CAST_PENDING_MS
        return false
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val client = Minecraft.getInstance()
        val level = client.level
        val player = client.player
        val inSkyblock = SkyblockItems.inSkyblock()
        val nowMs = System.currentTimeMillis()
        val nowNanos = System.nanoTime()

        if (level == null || player == null || !inSkyblock) {
            if (hookActive) diagnostics.event("HOOK_GONE found=$foundThisCast ticks=$hookTicks bites=$bites")
            reset()
            return
        }

        if (pingAdjuster.value() && pingDelayMs.intValue() == 0) {
            PingTracker.request(client.connection, nowNanos)
        }

        val hook = findOwnHook(level, player)
        val armed = isAutoHookArmed(client, player)

        if (hook != null) {
            castPendingUntilMs = 0L
            hookTicks++
            hookActive = true
            val found = findHookStandText(level, hook)
            val pingMs = if (pingAdjuster.value()) {
                FishingHookRules.effectivePingMs(pingDelayMs.intValue(), currentPingMs(nowNanos))
            } else {
                0.0
            }
            val adjusted = found?.let { FishingHookRules.adjustForPing(it.first, pingMs, pingAdjuster.value()) }
            val before = text
            text = adjusted
            if (adjusted != null && adjusted != before) {
                seenTexts++
                foundThisCast = true
                diagnostics.event(
                    "HOOK_TEXT raw=${found.first} shown=$adjusted ping=${"%.0f".format(Locale.ROOT, pingMs)} " +
                        "score=${"%.2f".format(Locale.ROOT, found.second)} ticks=$hookTicks",
                )
                if (FishingHookRules.isBite(adjusted) && !FishingHookRules.isBite(before)) {
                    bites++
                    diagnostics.event("BITE ticks=$hookTicks ping=${"%.0f".format(Locale.ROOT, pingMs)}")
                    if (sound.value()) ModuleSounds.play("minecraft:block.note_block.pling")
                    if (armed && player.mainHandItem.`is`(Items.FISHING_ROD)) {
                        val config = currentAutoHookConfig()
                        if (autoHookState.onBite(nowMs, config, player.inventory.selectedSlot, random.nextDouble())) {
                            diagnostics.event("AUTO_HOOK_ARMED timing=${autoHookTiming.value()} afterReel=${afterReelAction.value()}")
                        }
                    }
                }
            }
            if (!foundThisCast && !dumped && hookTicks >= DUMP_AFTER_TICKS) {
                dumped = true
                dumpNearby(level, hook)
            }
        } else {
            if (hookActive) diagnostics.event("HOOK_GONE found=$foundThisCast ticks=$hookTicks bites=$bites")
            hookActive = false
            text = null
            hookTicks = 0
            foundThisCast = false
            dumped = false
        }

        tickAutoHook(client, player, nowMs, armed)

        diagnostics.status {
            "enabled=true hook=$hookActive text=${text ?: "none"} hookTicks=$hookTicks found=$foundThisCast " +
                "texts=$seenTexts bites=$bites autoPhase=${autoHookState.phase} autoReels=$autoReels suppressedEvents=$it"
        }
    }

    private fun tickAutoHook(client: Minecraft, player: LocalPlayer, nowMs: Long, armed: Boolean) {
        if (!autoHook.value() || client.gui.screen() != null) {
            if (autoHookState.isBusy()) autoHookState.reset()
            return
        }
        if (!armed && autoHookState.phase == FishingAutoHookState.Phase.WAITING_REEL) {
            autoHookState.reset()
            return
        }
        if (!autoHookState.isBusy()) return
        val config = currentAutoHookConfig()
        val weaponSlot = findWeaponSlot(player, config.afterReel)
        when (autoHookState.tick(nowMs, config, weaponSlot >= 0)) {
            FishingAutoHookState.StepAction.NONE -> Unit
            FishingAutoHookState.StepAction.REEL_IN -> {
                if (autoHookState.savedRodSlot in 0..8) {
                    player.inventory.setSelectedSlot(autoHookState.savedRodSlot)
                }
                if (player.mainHandItem.`is`(Items.FISHING_ROD)) {
                    useMainHand(client, player)
                    autoReels++
                    diagnostics.event("AUTO_REEL count=$autoReels")
                } else {
                    autoHookState.reset()
                }
            }
            FishingAutoHookState.StepAction.USE_WEAPON -> {
                if (weaponSlot in 0..8) {
                    player.inventory.setSelectedSlot(weaponSlot)
                    useMainHand(client, player)
                    diagnostics.event("AUTO_WEAPON action=${config.afterReel} step=${autoHookState.weaponStep}")
                }
            }
            FishingAutoHookState.StepAction.RECAST_ROD -> {
                if (autoHookState.savedRodSlot in 0..8) {
                    player.inventory.setSelectedSlot(autoHookState.savedRodSlot)
                }
                if (armed && player.mainHandItem.`is`(Items.FISHING_ROD)) {
                    useMainHand(client, player)
                    castPendingUntilMs = nowMs + CAST_PENDING_MS
                    diagnostics.event("AUTO_RECAST")
                }
            }
            FishingAutoHookState.StepAction.RESTORE_ROD -> {
                if (autoHookState.savedRodSlot in 0..8) {
                    player.inventory.setSelectedSlot(autoHookState.savedRodSlot)
                }
            }
        }
    }

    private fun useMainHand(client: Minecraft, player: LocalPlayer) {
        val gameMode = client.gameMode ?: return
        gameMode.useItem(player, InteractionHand.MAIN_HAND)
        player.swing(InteractionHand.MAIN_HAND)
    }

    private fun isAutoHookArmed(client: Minecraft, player: LocalPlayer): Boolean {
        if (!autoHook.value() || client.gui.screen() != null) return false
        return when (autoHookMode.value()) {
            MODE_ALWAYS -> true
            MODE_HOLD_RIGHT -> GLFW.glfwGetMouseButton(client.window.handle(), GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS
            MODE_HOLD_KEY -> {
                val key = AutoClickerModule.ClickKeys.key(autoHookKey.value()) ?: return false
                AutoClickerModule.ClickKeys.held(key)
            }
            else -> false
        }
    }

    private fun usesRightClickHold(): Boolean {
        if (autoHookMode.value() == MODE_HOLD_RIGHT) return true
        if (autoHookMode.value() != MODE_HOLD_KEY) return false
        val key = AutoClickerModule.ClickKeys.key(autoHookKey.value()) ?: return false
        return key.type == InputConstants.Type.MOUSE && key.value == GLFW.GLFW_MOUSE_BUTTON_RIGHT
    }

    private fun currentAutoHookConfig(): FishingAutoHookState.Config {
        val action = when (afterReelAction.value()) {
            ACTION_HYPERION -> FishingAutoHookState.AfterReelAction.HYPERION
            ACTION_FLAMING_FLAY -> FishingAutoHookState.AfterReelAction.FLAMING_FLAY
            else -> FishingAutoHookState.AfterReelAction.NOTHING
        }
        val delays = when (action) {
            FishingAutoHookState.AfterReelAction.NOTHING -> emptyList()
            FishingAutoHookState.AfterReelAction.HYPERION -> {
                val all = listOf(
                    hypeDelay1Ms.intValue().toLong(),
                    hypeDelay2Ms.intValue().toLong(),
                    hypeDelay3Ms.intValue().toLong(),
                    hypeDelay4Ms.intValue().toLong(),
                    hypeDelay5Ms.intValue().toLong(),
                )
                all.take(hypeClicks.intValue().coerceIn(1, 5))
            }
            FishingAutoHookState.AfterReelAction.FLAMING_FLAY -> when (flayHits.value()) {
                FLAY_ONCE -> listOf(flayDelay1Ms.intValue().toLong())
                FLAY_TWICE -> listOf(flayDelay1Ms.intValue().toLong(), flayDelay2Ms.intValue().toLong())
                else -> emptyList()
            }
        }
        return FishingAutoHookState.Config(
            preFire = autoHookTiming.value() != TIMING_REACTION,
            reactionMinMs = reactionMinMs.intValue().toLong(),
            reactionMaxMs = reactionMaxMs.intValue().toLong(),
            afterReel = action,
            weaponDelaysMs = delays,
            autoRecast = autoRecast.value(),
            recastDelayMs = recastDelayMs.intValue().toLong(),
        )
    }

    private fun findWeaponSlot(player: LocalPlayer, action: FishingAutoHookState.AfterReelAction): Int {
        if (action == FishingAutoHookState.AfterReelAction.NOTHING) return -1
        for (slot in 0..8) {
            val stack = player.inventory.getItem(slot)
            if (stack.isEmpty) continue
            val sbId = SkyblockItems.skyBlockId(stack)
            val hover = stack.hoverName.string
            val match = when (action) {
                FishingAutoHookState.AfterReelAction.HYPERION -> FishingHookRules.isHyperionItem(sbId, hover)
                FishingAutoHookState.AfterReelAction.FLAMING_FLAY -> FishingHookRules.isFlamingFlayItem(sbId, hover)
                FishingAutoHookState.AfterReelAction.NOTHING -> false
            }
            if (match) return slot
        }
        return -1
    }

    private fun findOwnHook(level: ClientLevel?, player: LocalPlayer): FishingHook? {
        val direct = player.fishing
        if (direct != null && !direct.isRemoved) return direct
        if (level == null) return null
        val area = player.boundingBox.inflate(HOOK_FALLBACK_RANGE)
        var closest: FishingHook? = null
        var closestDistSq = Double.MAX_VALUE
        for (hook in level.getEntities(EntityTypeTest.forClass(FishingHook::class.java), area) { !it.isRemoved }) {
            if (hook.playerOwner !== player) continue
            val distSq = hook.distanceToSqr(player)
            if (distSq < closestDistSq) {
                closestDistSq = distSq
                closest = hook
            }
        }
        return closest
    }

    private fun findHookStandText(level: ClientLevel, hook: FishingHook): Pair<String, Double>? {
        val area = hook.boundingBox.inflate(FishingHookRules.MAX_XZ_DISTANCE, FishingHookRules.MAX_Y_DISTANCE, FishingHookRules.MAX_XZ_DISTANCE)
        val hx = hook.x
        val hy = hook.y
        val hz = hook.z
        var bestText: String? = null
        var bestScore = Double.MAX_VALUE
        for (stand in level.getEntities(EntityTypeTest.forClass(ArmorStand::class.java), area) { !it.isRemoved }) {
            val rawName = stand.customName?.string ?: continue
            if (!FishingHookRules.isHookText(rawName)) continue
            val dx = stand.x - hx
            val dy = stand.y - hy
            val dz = stand.z - hz
            if (!FishingHookRules.withinHook(dx, dy, dz)) continue
            val score = FishingHookRules.candidateScore(dx, dy, dz)
            if (score < bestScore) {
                bestScore = score
                bestText = FishingHookRules.cleanText(rawName)
            }
        }
        return bestText?.let { it to bestScore }
    }

    private fun currentPingMs(nowNanos: Long): Double {
        val median = PingTracker.medianMs(nowNanos)
        if (median > 0.0) return median
        return PingTracker.latestMs(nowNanos)?.toDouble() ?: 0.0
    }

    private fun dumpNearby(level: ClientLevel, hook: Entity) {
        val area = hook.boundingBox.inflate(DUMP_RADIUS)
        val near = level.getEntities(EntityTypeTest.forClass(Entity::class.java), area) { it !== hook && it !== Minecraft.getInstance().player }
        diagnostics.event("NO_TEXT_AFTER_TICKS ticks=$hookTicks nearby=${near.size}")
        for (entity in near.take(DUMP_MAX)) {
            diagnostics.event(
                "NEARBY type=${entity.type} distance=${"%.2f".format(Locale.ROOT, entity.position().distanceTo(hook.position()))} " +
                    "name=${entity.customName?.string?.take(40) ?: "none"}",
            )
        }
    }

    override fun id(): String = "fishing_hook_display"

    override fun displayName(): String = "Fishing Hook Display"

    override fun visible(): Boolean = isEnabled() && text != null

    override fun previewMode(): String = if (text != null) "live" else "sample"

    override fun width(font: Font?): Int = Math.round(font!!.width(label(text ?: SAMPLE)) * size())

    override fun height(font: Font?): Int = Math.round(font!!.lineHeight * size())

    override fun previewWidth(font: Font?): Int = Math.round(font!!.width(label(SAMPLE)) * size())

    override fun render(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) {
        draw(graphics, font, x, y, text ?: return)
    }

    override fun renderPreview(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int) =
        draw(graphics, font, x, y, text ?: SAMPLE)

    private fun size(): Float = scale.intValue().coerceIn(1, 4).toFloat()

    private fun label(shown: String): String = "§l$shown"

    /** The countdown or `!!!`, large, at the element's Move Elements position. */
    private fun draw(graphics: GuiGraphicsExtractor, font: Font, x: Int, y: Int, shown: String) {
        val size = size()
        graphics.pose().pushMatrix()
        graphics.pose().translate(x.toFloat(), y.toFloat())
        graphics.pose().scale(size, size)
        graphics.text(font, label(shown), 0, 0, if (FishingHookRules.isBite(shown)) RED else YELLOW)
        graphics.pose().popMatrix()
    }

    private fun reset() {
        text = null
        hookActive = false
        hookTicks = 0
        foundThisCast = false
        dumped = false
        bites = 0
        seenTexts = 0
        castPendingUntilMs = 0L
        autoHookState.reset()
    }

    /** Declared in `module-settings.json`; this module only binds behaviour to the setting ids. */
    private class Settings {
        val spec = ModuleSettingsSpec.of("Fishing Hook Display")
        val scale = spec.slider("scale")
        val sound = spec.toggle("sound")
        val pingAdjuster = spec.toggle("pingAdjuster")
        val pingDelayMs = spec.slider("pingDelayMs")
        val autoHook = spec.toggle("autoHook")
        val autoHookMode = spec.choice("autoHookMode")
        val autoHookKey = spec.text("autoHookKey")
        val autoHookTiming = spec.choice("autoHookTiming")
        val reactionMinMs = spec.slider("reactionMinMs")
        val reactionMaxMs = spec.slider("reactionMaxMs")
        val afterReelAction = spec.choice("afterReelAction")
        val hypeClicks = spec.slider("hypeClicks")
        val hypeDelay1Ms = spec.slider("hypeDelay1Ms")
        val hypeDelay2Ms = spec.slider("hypeDelay2Ms")
        val hypeDelay3Ms = spec.slider("hypeDelay3Ms")
        val hypeDelay4Ms = spec.slider("hypeDelay4Ms")
        val hypeDelay5Ms = spec.slider("hypeDelay5Ms")
        val flayHits = spec.choice("flayHits")
        val flayDelay1Ms = spec.slider("flayDelay1Ms")
        val flayDelay2Ms = spec.slider("flayDelay2Ms")
        val autoRecast = spec.toggle("autoRecast")
        val recastDelayMs = spec.slider("recastDelayMs")
    }

    companion object {
        private const val RED = 0xFFFF5555.toInt()
        private const val YELLOW = 0xFFFFFF55.toInt()
        private const val SAMPLE = "3.4"
        private const val DUMP_AFTER_TICKS = 160
        private const val DUMP_RADIUS = 4.0
        private const val DUMP_MAX = 8
        private const val HOOK_FALLBACK_RANGE = 48.0
        private const val CAST_PENDING_MS = 600L

        private const val MODE_ALWAYS = "Always"
        private const val MODE_HOLD_RIGHT = "Hold Right Click"
        private const val MODE_HOLD_KEY = "Hold Keybind"
        private const val TIMING_REACTION = "Reaction Delay"
        private const val ACTION_HYPERION = "Hyperion"
        private const val ACTION_FLAMING_FLAY = "Flaming Flay"
        private const val FLAY_NONE = "None"
        private const val FLAY_ONCE = "Once"
        private const val FLAY_TWICE = "Twice"

        @JvmField
        val INSTANCE = FishingHookDisplayModule(Settings())
    }
}
