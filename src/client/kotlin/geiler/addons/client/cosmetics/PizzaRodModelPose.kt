package geiler.addons.client.cosmetics

import geiler.addons.client.module.impl.CosmeticsModule
import net.minecraft.client.Minecraft
import net.minecraft.client.model.HumanoidModel
import net.minecraft.client.model.player.PlayerModel
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.world.entity.HumanoidArm
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.player.Player
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import java.util.Locale

/**
 * Poses a player wearing Pizza on a Stick: arms flail forward at the slice, the torso leans toward it while walking,
 * the head follows it while standing. Runs at the end of [PlayerModel.setupAnim] for the skin model and the armor
 * models alike, so armor follows the same pose. Also steps [PizzaRodMotion] for that player. Vanilla arm poses that
 * matter (bow, shield, crossbow, spyglass, horn, brush, spear, the attack swing) keep their arm. First-person hands
 * reset their pose, so the view model is never touched. Render thread only.
 */
object PizzaRodModelPose {
    private var posedFrames = 0
    private var busyArms = 0
    private var maxSwing = 0f
    private val seenIds = LinkedHashSet<Int>()
    private val newIds = ArrayList<Int>()

    @JvmStatic
    fun apply(model: PlayerModel, state: AvatarRenderState) {
        try {
            pose(model, state)
        } catch (error: RuntimeException) {
            CosmeticsModule.INSTANCE.noteRenderFailure(error)
        }
    }

    private fun pose(model: PlayerModel, state: AvatarRenderState) {
        if (state.isSpectator || state.isInvisible || !state.headEquipment.isEmpty) return
        if (state.isVisuallySwimming || state.isFallFlying || state.isAutoSpinAttack || state.hasPose(Pose.SLEEPING)) return
        val player = Minecraft.getInstance().level?.getEntity(state.id) as? Player ?: return
        val piece = CosmeticsModule.INSTANCE.loadoutFor(player.gameProfile.name).piece(CosmeticSlot.HAT) ?: return
        if (piece.style != CosmeticStyle.PIZZA_ROD) return
        PizzaRodMotion.update(
            state.id, state.ageInTicks / 20f, state.x, state.y, state.z, state.bodyRot + state.yRot,
            state.walkAnimationSpeed, !player.onGround(),
        )
        val pose = PizzaRodMotion.pose(state.id) ?: return
        note(state.id, pose)
        val k = piece.speed.coerceIn(0f, 1f)
        val flail = if (piece.speed > 0f) pose.flail else 0f
        val arms = PizzaRodBody.arms(flail, pose.moving, pose.air)

        // Lean the torso about the hips: rotate it, then slide its top forward so the hips stay on the legs.
        val lean = if (state.isCrouching) 0f else PizzaRodBody.lean(pose.moving, pose.air)
        val forward = 12f * sin(lean)
        val drop = 12f * (1f - cos(lean))
        model.body.xRot += lean
        model.body.z -= forward
        model.body.y += drop
        for (part in arrayOf(model.head, model.rightArm, model.leftArm)) {
            part.z -= forward
            part.y += drop
        }

        if (armFree(state, HumanoidArm.RIGHT)) {
            model.rightArm.setRotation(arms.rightX, arms.rightY, arms.rightZ)
            model.rightArm.z -= arms.rightLunge
        } else {
            busyArms++
        }
        if (armFree(state, HumanoidArm.LEFT)) {
            model.leftArm.setRotation(arms.leftX, arms.leftY, arms.leftZ)
            model.leftArm.z -= arms.leftLunge
        } else {
            busyArms++
        }

        val w = PizzaRodBody.headWeight(pose.moving, pose.air) * k
        model.head.xRot += (PizzaRodBody.headPitch(pose) - model.head.xRot) * w
        model.head.yRot += PizzaRodBody.headYaw(pose) * w
        model.head.zRot += 0.06f * PizzaRodBody.burst(flail) * sin(flail * 3f) * k
        PizzaRodMotion.setHeadPitch(state.id, model.head.xRot)
    }

    /** An arm stays the player's own while it aims, blocks or swings; holding an item still reaches for the pizza. */
    private fun armFree(state: AvatarRenderState, arm: HumanoidArm): Boolean {
        if (state.attackTime > 0f && state.attackArm == arm) return false
        val armPose = if (arm == HumanoidArm.RIGHT) state.rightArmPose else state.leftArmPose
        return armPose == HumanoidModel.ArmPose.EMPTY || armPose == HumanoidModel.ArmPose.ITEM
    }

    private fun note(id: Int, pose: PizzaRodMotion.Pose) {
        posedFrames++
        maxSwing = max(maxSwing, abs(pose.swingFore) + abs(pose.swingSide))
        if (seenIds.size < 64 && seenIds.add(id) && newIds.size < 8) newIds.add(id)
    }

    /** Heartbeat suffix for the Cosmetics log while anyone wears the pizza; empty otherwise. Resets the counters. */
    @JvmStatic
    fun drainSummary(): String {
        if (posedFrames == 0) return ""
        val text = " pizza[frames=$posedFrames busyArms=$busyArms maxSwing=${"%.2f".format(Locale.ROOT, maxSwing)}" +
            " states=${PizzaRodMotion.size()} new=$newIds]"
        posedFrames = 0
        busyArms = 0
        maxSwing = 0f
        newIds.clear()
        return text
    }
}
