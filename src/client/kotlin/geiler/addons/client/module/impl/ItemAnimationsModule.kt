package geiler.addons.client.module.impl

import org.joml.Matrix4f
import org.joml.Vector3f
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleAction
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.tree.ChatText
import net.minecraft.client.Minecraft
import net.minecraft.core.component.DataComponents
import net.minecraft.world.effect.MobEffectInstance
import net.minecraft.world.effect.MobEffectUtil
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.item.ItemDisplayContext
import net.minecraft.world.item.ItemStack
import java.util.ArrayDeque

/** Adjustable first-person item transforms and swing behavior, ported as local settings and hooks. */
class ItemAnimationsModule private constructor(settings: Settings) : Module(
    "Animations",
    "Adjusts first-person item position, rotation, size, and swing behavior.",
    Category.VISUAL,
    false,
    settings.xOffset,
    settings.yOffset,
    settings.zOffset,
    settings.yawOffset,
    settings.pitchOffset,
    settings.rollOffset,
    settings.scale,
    settings.swingSpeed,
    settings.changeHand,
    settings.changeMap,
    settings.showArm,
    settings.ignoreEffects,
    settings.noReequipReset,
    settings.inPlaceSwing,
    settings.noSwing,
    settings.noSwingTerm,
    settings.noHandSway,
    settings.pullOutStyle,
    settings.pullOutSpeed,
    settings.reset,
) {
    private val xOffset = settings.xOffset
    private val yOffset = settings.yOffset
    private val zOffset = settings.zOffset
    private val yawOffset = settings.yawOffset
    private val pitchOffset = settings.pitchOffset
    private val rollOffset = settings.rollOffset
    private val scale = settings.scale
    private val swingSpeed = settings.swingSpeed
    private val changeHand = settings.changeHand
    private val changeMap = settings.changeMap
    private val showArm = settings.showArm
    private val ignoreEffects = settings.ignoreEffects
    private val noReequipReset = settings.noReequipReset
    private val inPlaceSwing = settings.inPlaceSwing
    private val noSwing = settings.noSwing
    private val noSwingTerm = settings.noSwingTerm
    private val noHandSway = settings.noHandSway
    private val pullOutStyle = settings.pullOutStyle
    private val pullOutSpeed = settings.pullOutSpeed

    private var lastHeldSlot = -1
    private var lastHeldItem: net.minecraft.world.item.Item? = null
    private var pullOutStartNanos = Long.MIN_VALUE
    private var pullOutsSinceStatus = 0

    private var lastLevel: Any? = null
    private val itemScaleScopes = ThreadLocal.withInitial { ArrayDeque<Boolean>() }
    private var swinging = false
    private var swingTimeTick = 0
    private var attackAnimation = 0.0f
    private var previousAttackAnimation = 0.0f

    private val diagnostics = moduleDiagnostics(Category.VISUAL, MAX_DIAGNOSTIC_EVENTS_PER_TICK, STATUS_HEARTBEAT_TICKS, MAX_DIAGNOSTIC_LINE_LENGTH,
    )
    private var transformCallsSinceStatus = 0
    private var armsDrawnSinceStatus = 0
    private var armsSkippedSinceStatus = 0
    private var armCapture = false
    private var lastArmState = ""
    private var lastArmGrip = "none"
    private var armItemPose: Matrix4f? = null
    private var transformsAppliedSinceStatus = 0
    private var scaleScopesSinceStatus = 0
    private var eligibleScaleScopesSinceStatus = 0
    private var deferredScalesAppliedSinceStatus = 0
    private var mapScaleCallsSinceStatus = 0
    private var mapScalesAppliedSinceStatus = 0
    private var swingProgressCallsSinceStatus = 0
    private var swingProgressSuppressedSinceStatus = 0

    init {
        group(
            SettingGroup(
                "Transform",
                settings.xOffset,
                settings.yOffset,
                settings.zOffset,
                settings.yawOffset,
                settings.pitchOffset,
                settings.rollOffset,
                settings.scale,
                settings.reset,
            ),
            SettingGroup(
                "Swing",
                settings.swingSpeed,
                settings.ignoreEffects,
                settings.noReequipReset,
                settings.inPlaceSwing,
                settings.noSwing,
                settings.noSwingTerm,
                settings.noHandSway,
            ),
            SettingGroup("Pull-Out", settings.pullOutStyle, settings.pullOutSpeed),
            SettingGroup("Apply To", settings.changeHand, settings.changeMap, settings.showArm),
        )
    }

    override fun configName(): String = "Item Animations"

    override fun onEnable() {
        lastHeldSlot = -1
        lastHeldItem = null
        pullOutStartNanos = Long.MIN_VALUE
        resetDiagnosticCounters()
        diagnostics.enable(diagnosticSettings())
    }

    override fun onDisable() {
        lastHeldSlot = -1
        lastHeldItem = null
        pullOutStartNanos = Long.MIN_VALUE
        diagnostics.disable()
    }

    private class Settings {
        val xOffset = NumberSetting("xOffset", "X Offset", -1.0f, 1.0f, 0.0f)
        val yOffset = NumberSetting("yOffset", "Y Offset", -1.0f, 1.0f, 0.14f)
        val zOffset = NumberSetting("zOffset", "Z Offset", -1.0f, 1.0f, 0.0f)
        val yawOffset = angle("yawOffset", "Yaw Rotation", -2.068693338301614f)
        val pitchOffset = angle("pitchOffset", "Pitch Rotation", 0.0f)
        val rollOffset = angle("rollOffset", "Roll Rotation", -2.068693338301614f)
        val scale = NumberSetting("scale", "Scale", -4.0f, 4.0f, -1.53f)
        val swingSpeed = NumberSetting("swingSpeed", "Swing Speed", -4.0f, 4.0f, 0.08f)
        val changeHand = BooleanSetting("changeHand", "Change Empty Hand", true)
        val changeMap = BooleanSetting("changeMap", "Change Holding Map", true)
        val showArm = BooleanSetting("showArm", "Show Arm With Item", false)
        val ignoreEffects = BooleanSetting("ignoreEffects", "Ignore Haste and Fatigue", true)
        val noReequipReset = BooleanSetting("noReequipReset", "No Reequip Reset", true)
        val inPlaceSwing = BooleanSetting("inplaceSwing", "In Place Swing", true)
        val noSwing = BooleanSetting("noSwing", "Disable Swing", false)
        val noSwingTerm = BooleanSetting("noSwingTerm", "Disable Terminator Swing", false)
        val noHandSway = BooleanSetting("noHandSway", "No Hand Sway", true)
        val pullOutStyle = ChoiceSetting("Pull-Out Style", "Vanilla", *PULL_OUT_STYLES)
        val pullOutSpeed = NumberSetting("Pull-Out Speed", 0.25f, 3.0f, 1.0f)
        val reset = ModuleAction("Reset Values", Runnable { ItemAnimationsModule.INSTANCE.resetValues() })

        private fun angle(name: String, label: String, value: Float) =
            NumberSetting(name, label, -180.0f, 180.0f, value, false, false)
    }

    private fun resetValues() {
        xOffset.reset()
        yOffset.reset()
        zOffset.reset()
        yawOffset.reset()
        pitchOffset.reset()
        rollOffset.reset()
        scale.reset()
        swingSpeed.reset()
    }

    fun affects(stack: ItemStack?): Boolean {
        if (!isEnabled()) return false
        if (stack == null || stack.isEmpty) return changeHand.value()
        return !stack.has(DataComponents.MAP_ID) || changeMap.value()
    }

    /**
     * Whether the player's arm is drawn under a held main-hand item. Maps draw their own hands, and an empty hand
     * already is the arm, so [heldItem] must be a real, non-map item.
     */
    fun showsArm(mainHand: Boolean, heldItem: Boolean): Boolean {
        return isEnabled() && showArm.value() && mainHand && heldItem
    }

    /** Opens the window in which the next held-item layer reports the pose its model is drawn with. */
    fun beginArmCapture() {
        armCapture = true
        armItemPose = null
    }

    /** Called for every item layer after its display transform and size, before any special-model local transform. */
    fun captureArmItemPose(pose: PoseStack.Pose) {
        if (armCapture && armItemPose == null) armItemPose = Matrix4f(pose.pose())
    }

    fun endArmCapture(): Matrix4f? {
        armCapture = false
        return armItemPose.also { armItemPose = null }
    }

    /** [drawn] is false when the item gave no usable pose; [grip] is its grip point in camera space, if it had one. */
    fun countArm(drawn: Boolean, stack: ItemStack, grip: Vector3f?) {
        if (drawn) armsDrawnSinceStatus = incrementCount(armsDrawnSinceStatus)
        else armsSkippedSinceStatus = incrementCount(armsSkippedSinceStatus)
        // The event below is taken while the item is still being pulled out; the status line carries the settled grip.
        lastArmGrip = grip?.let { "%.2f,%.2f,%.2f".format(java.util.Locale.ROOT, it.x, it.y, it.z) } ?: "no-layer"
        val state = "${stack.item}:$drawn"
        if (state == lastArmState) return
        lastArmState = state
        diagnostics.event("ARM item=${stack.item} drawn=$drawn grip=$lastArmGrip")
    }

    fun applyTransform(pose: PoseStack?, stack: ItemStack?) {
        if (isEnabled()) transformCallsSinceStatus = incrementCount(transformCallsSinceStatus)
        if (pose == null || !affects(stack)) return
        if (isEnabled()) transformsAppliedSinceStatus = incrementCount(transformsAppliedSinceStatus)
        pose.mulPose(Axis.XP.rotationDegrees(pitchOffset.value()))
        pose.mulPose(Axis.YP.rotationDegrees(yawOffset.value()))
        pose.mulPose(Axis.ZP.rotationDegrees(rollOffset.value()))
        pose.translate(xOffset.value(), yOffset.value(), zOffset.value())
    }

    /** Main hand only: offsets the item along the chosen pull-out curve right after a hotbar switch. */
    fun applyPullOut(pose: PoseStack?, mainHand: Boolean) {
        if (pose == null || !mainHand || !isEnabled() || pullOutStyle.value() == "Vanilla" || pullOutStartNanos == Long.MIN_VALUE) return
        val t = pullOutProgress(pullOutStartNanos, System.nanoTime(), pullOutSpeed.value())
        if (t >= 1f) return
        val p = pullOutPose(pullOutStyle.value(), t)
        pose.translate(p[0], p[1], p[2])
        pose.mulPose(Axis.YP.rotationDegrees(p[3]))
        pose.mulPose(Axis.ZP.rotationDegrees(p[4]))
        pose.scale(p[5], p[5], p[5])
    }

    /** A custom style draws its own motion, so vanilla's lower-and-raise is skipped while one is chosen. */
    fun customPullOut(): Boolean = isEnabled() && pullOutStyle.value() != "Vanilla"

    private fun trackHeldItem(client: Minecraft) {
        val player = client.player ?: return
        val stack = player.mainHandItem
        val slot = player.inventory.selectedSlot
        val item = if (stack.isEmpty) null else stack.item
        if (lastHeldSlot >= 0 && (slot != lastHeldSlot || item !== lastHeldItem) && customPullOut()) {
            pullOutStartNanos = System.nanoTime()
            pullOutsSinceStatus = incrementCount(pullOutsSinceStatus)
            diagnostics.event("PULL_OUT style=${pullOutStyle.value()} speed=${pullOutSpeed.value()} slot=${player.inventory.selectedSlot}")
        }
        lastHeldSlot = slot
        lastHeldItem = item
    }

    /** Marks the synchronous vanilla held-item submission so scaling can follow its model transform. */
    fun beginItemScale(stack: ItemStack?, displayContext: ItemDisplayContext?) {
        if (isEnabled()) scaleScopesSinceStatus = incrementCount(scaleScopesSinceStatus)
        val firstPerson = displayContext == ItemDisplayContext.FIRST_PERSON_LEFT_HAND ||
            displayContext == ItemDisplayContext.FIRST_PERSON_RIGHT_HAND
        val eligible = firstPerson && affects(stack)
        if (isEnabled() && eligible) {
            eligibleScaleScopesSinceStatus = incrementCount(eligibleScaleScopesSinceStatus)
        }
        itemScaleScopes.get().push(eligible)
    }

    fun endItemScale() {
        val scopes = itemScaleScopes.get()
        if (scopes.isNotEmpty()) scopes.pop()
    }

    /** Called after vanilla's display transform and before any special-model local transform, keeping size centered on the item model. */
    fun applyDeferredItemScale(pose: PoseStack.Pose?) {
        val scopes = itemScaleScopes.get()
        if (scopes.isEmpty()) return
        if (isEnabled()) {
            if (pose != null && scopes.peek() == true) {
                deferredScalesAppliedSinceStatus = incrementCount(deferredScalesAppliedSinceStatus)
            }
        }
        if (pose == null || scopes.peek() != true || !isEnabled()) return
        val multiplier = scaleMultiplier()
        pose.translate(ITEM_MODEL_CENTER, ITEM_MODEL_CENTER, ITEM_MODEL_CENTER)
        pose.scale(multiplier, multiplier, multiplier)
        pose.translate(-ITEM_MODEL_CENTER, -ITEM_MODEL_CENTER, -ITEM_MODEL_CENTER)
    }

    /** Maps use a dedicated renderer; scale around their center after its 128-pixel transform is established. */
    fun applyMapScaleAtCenter(pose: PoseStack?, stack: ItemStack?) {
        if (isEnabled()) mapScaleCallsSinceStatus = incrementCount(mapScaleCallsSinceStatus)
        if (pose == null || !affects(stack)) return
        if (isEnabled()) mapScalesAppliedSinceStatus = incrementCount(mapScalesAppliedSinceStatus)
        val multiplier = scaleMultiplier()
        pose.translate(64.0f, 64.0f, 0.0f)
        pose.scale(multiplier, multiplier, multiplier)
        pose.translate(-64.0f, -64.0f, 0.0f)
    }

    /** The arm drawn with [stack] is sized like the item, so the Scale slider keeps their proportion. */
    fun armScale(stack: ItemStack?): Float = if (affects(stack)) scaleMultiplier() else 1f

    private fun scaleMultiplier(): Float = Math.pow(2.0, scale.value().toDouble()).toFloat()

    /** Local-player hook: maintains a small independent swing clock so speed/effect controls are local. */
    fun onLocalSwing() {
        if (!isEnabled()) return
        val ignored = swinging && swingTimeTick >= 0 &&
            swingTimeTick * swingMultiplier() < currentSwingDuration() / 2.0f
        if (ignored) {
            diagnostics.event("SWING outcome=ignored reason=early-retrigger swingTimeTick=$swingTimeTick")
            return
        }
        swingTimeTick = -1
        swinging = true
        diagnostics.event("SWING outcome=started")
    }

    /** Local-player tick hook; called on the client thread. */
    fun tickSwing() {
        val client = Minecraft.getInstance()
        val diagnosticsEnabled = isEnabled()
        if (diagnosticsEnabled) diagnostics.advance()
        if (client.level !== lastLevel) {
            lastLevel = client.level
            swinging = false
            swingTimeTick = 0
            attackAnimation = 0.0f
            previousAttackAnimation = 0.0f
            if (diagnosticsEnabled) {
                diagnostics.event("WORLD_CHANGED levelPresent=${client.level != null} swingClockReset=true")
            }
        }
        if (!isEnabled() || client.player == null) {
            swinging = false
            swingTimeTick = 0
            attackAnimation = 0.0f
            previousAttackAnimation = 0.0f
            if (diagnosticsEnabled) reportDiagnostics(client)
            return
        }
        trackHeldItem(client)
        previousAttackAnimation = attackAnimation
        val duration = currentSwingDuration()
        if (swinging) {
            swingTimeTick++
            if (swingTimeTick * swingMultiplier() >= duration) {
                swingTimeTick = 0
                swinging = false
            }
        } else {
            swingTimeTick = 0
        }
        attackAnimation = swingTimeTick * swingMultiplier() / duration
        if (diagnosticsEnabled) reportDiagnostics(client)
    }

    fun swingProgress(partialTick: Float, vanillaProgress: Float): Float {
        if (!isEnabled()) return vanillaProgress
        swingProgressCallsSinceStatus = incrementCount(swingProgressCallsSinceStatus)
        val player = Minecraft.getInstance().player
        val held = if (player == null) ItemStack.EMPTY else player.mainHandItem
        if (noSwing.value() || (noSwingTerm.value() && isTerminator(held))) {
            swingProgressSuppressedSinceStatus = incrementCount(swingProgressSuppressedSinceStatus)
            return 0.0f
        }
        var delta = attackAnimation - previousAttackAnimation
        if (delta < 0.0f) delta++
        return previousAttackAnimation + delta * Math.max(0.0f, Math.min(1.0f, partialTick))
    }

    private fun currentSwingDuration(): Float {
        if (ignoreEffects.value()) return 6.0f
        val player = Minecraft.getInstance().player ?: return 6.0f
        if (MobEffectUtil.hasDigSpeed(player)) {
            return Math.max(1.0f, 6.0f - (1 + MobEffectUtil.getDigSpeedAmplification(player)))
        }
        val fatigue: MobEffectInstance? = player.getEffect(MobEffects.MINING_FATIGUE)
        return if (fatigue == null) 6.0f else 6.0f + (1 + fatigue.amplifier) * 2.0f
    }

    private fun swingMultiplier(): Float = Math.pow(2.0, swingSpeed.value().toDouble()).toFloat()

    private fun isTerminator(stack: ItemStack?): Boolean = stack != null && !stack.isEmpty &&
        ChatText.plain(geiler.addons.client.utility.SkyblockItems.realName(stack)).trim().equals("Terminator", ignoreCase = true)

    fun noReequipReset(): Boolean = isEnabled() && noReequipReset.value()

    fun inPlaceSwing(): Boolean = isEnabled() && inPlaceSwing.value()

    fun noHandSway(): Boolean = isEnabled() && noHandSway.value()

    fun xOffset(): NumberSetting = xOffset

    fun yOffset(): NumberSetting = yOffset

    fun zOffset(): NumberSetting = zOffset

    fun yawOffset(): NumberSetting = yawOffset

    fun pitchOffset(): NumberSetting = pitchOffset

    fun rollOffset(): NumberSetting = rollOffset

    fun scale(): NumberSetting = scale

    fun swingSpeed(): NumberSetting = swingSpeed

    private fun reportDiagnostics(client: Minecraft) {
        val levelPresent = client.level != null
        val playerPresent = client.player != null
        diagnostics.statusOnChangeBy(
            STATUS_MIN_INTERVAL_TICKS,
            { statusSignature(levelPresent, playerPresent) },
            {
                val signature = statusSignature(levelPresent, playerPresent)
                val scopeStack = itemScaleScopes.get()
                val scopeDepth = scopeStack.size
                val line = "$signature;scopeDepth=$scopeDepth;" +
                    "calls{transform=$transformCallsSinceStatus/$transformsAppliedSinceStatus;" +
                    "scaleScope=$scaleScopesSinceStatus/$eligibleScaleScopesSinceStatus;" +
                    "deferredScale=$deferredScalesAppliedSinceStatus;" +
                    "mapScale=$mapScaleCallsSinceStatus/$mapScalesAppliedSinceStatus;" +
                    "swingProgress=$swingProgressCallsSinceStatus/$swingProgressSuppressedSinceStatus;pullOuts=$pullOutsSinceStatus;armsDrawn=$armsDrawnSinceStatus/$armsSkippedSinceStatus;armGrip=$lastArmGrip}"
                resetDiagnosticCounters()
                line
            },
        )
    }

    private fun statusSignature(levelPresent: Boolean, playerPresent: Boolean): String =
        "enabled=${isEnabled()};levelPresent=$levelPresent;playerPresent=$playerPresent;" +
            "swinging=$swinging;swingTimeTick=$swingTimeTick;attack=${attackAnimation};" +
            "previousAttack=${previousAttackAnimation};duration=${currentSwingDuration()};" +
            "scaleMultiplier=${scaleMultiplier()};swingMultiplier=${swingMultiplier()};${diagnosticSettings()}"

    private fun diagnosticSettings(): String =
        "settings{xOffset=${xOffset.value()};yOffset=${yOffset.value()};zOffset=${zOffset.value()};" +
            "yaw=${yawOffset.value()};pitch=${pitchOffset.value()};roll=${rollOffset.value()};" +
            "scaleExponent=${scale.value()};swingSpeedExponent=${swingSpeed.value()};" +
            "changeHand=${changeHand.value()};changeMap=${changeMap.value()};ignoreEffects=${ignoreEffects.value()};" +
            "showArm=${showArm.value()};" +
            "noReequipReset=${noReequipReset.value()};inPlaceSwing=${inPlaceSwing.value()};" +
            "noSwing=${noSwing.value()};noSwingTerm=${noSwingTerm.value()};noHandSway=${noHandSway.value()};" +
            "pullOutStyle=${pullOutStyle.value()};pullOutSpeed=${pullOutSpeed.value()}}"

    private fun resetDiagnosticCounters() {
        transformCallsSinceStatus = 0
        transformsAppliedSinceStatus = 0
        scaleScopesSinceStatus = 0
        eligibleScaleScopesSinceStatus = 0
        deferredScalesAppliedSinceStatus = 0
        mapScaleCallsSinceStatus = 0
        mapScalesAppliedSinceStatus = 0
        swingProgressCallsSinceStatus = 0
        swingProgressSuppressedSinceStatus = 0
        pullOutsSinceStatus = 0
        armsDrawnSinceStatus = 0
        armsSkippedSinceStatus = 0
    }

    private fun incrementCount(value: Int): Int = (value + 1).coerceAtMost(MAX_DIAGNOSTIC_COUNT)

    companion object {
        private const val ITEM_MODEL_CENTER = 0.5f
        private const val STATUS_MIN_INTERVAL_TICKS = 20L
        private const val STATUS_HEARTBEAT_TICKS = 100L
        private const val MAX_DIAGNOSTIC_EVENTS_PER_TICK = 16
        private const val MAX_DIAGNOSTIC_COUNT = 1_000_000
        private const val MAX_DIAGNOSTIC_LINE_LENGTH = 1024
        private const val PULL_OUT_NANOS = 300_000_000L
        private val PULL_OUT_STYLES = arrayOf("Vanilla", "Rise", "Spin", "Pop", "Swing In")

        /** 0..1 through a pull-out of 300 ms at speed 1. */
        @JvmStatic
        fun pullOutProgress(startNanos: Long, nowNanos: Long, speed: Float): Float =
            ((nowNanos - startNanos).toDouble() * speed / PULL_OUT_NANOS).coerceIn(0.0, 1.0).toFloat()

        /** The pose offset at progress [t]: dx, dy, dz, yaw degrees, roll degrees, scale. Identity at t >= 1. */
        @JvmStatic
        fun pullOutPose(style: String, t: Float): FloatArray {
            val c = t.coerceIn(0f, 1f)
            val left = (1f - c) * (1f - c) * (1f - c) // 1 - ease-out cubic
            return when (style) {
                "Rise" -> floatArrayOf(0f, -0.6f * left, 0f, 0f, 0f, 1f)
                "Spin" -> floatArrayOf(0f, -0.2f * left, 0f, 360f * left, 0f, 1f)
                "Pop" -> {
                    val back = 1.70158f
                    val u = c - 1f
                    floatArrayOf(0f, 0f, 0f, 0f, 0f, 0.2f + 0.8f * (1f + (back + 1f) * u * u * u + back * u * u))
                }
                "Swing In" -> floatArrayOf(0.5f * left, 0f, 0f, 0f, -60f * left, 1f)
                else -> floatArrayOf(0f, 0f, 0f, 0f, 0f, 1f)
            }
        }

        @JvmField
        val INSTANCE = ItemAnimationsModule(Settings())
    }
}
