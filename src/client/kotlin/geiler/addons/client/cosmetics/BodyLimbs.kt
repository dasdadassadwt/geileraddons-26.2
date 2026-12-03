package geiler.addons.client.cosmetics

import net.minecraft.client.model.player.PlayerModel

/**
 * Thicker arms and legs for a Cosmetics belly: the arm and leg parts (their sleeves and pants are child parts) are
 * scaled in width and depth and moved out so they clear the wider torso and each other. setupAnim resets every part's
 * pose (scale included) each frame, so a player without a belly on the same shared model draws normally.
 */
object BodyLimbs {
    /** Width and depth scale of arms and legs at belly = 1. */
    private const val MAX_EXTRA = 0.3f

    /** Arm and leg width and depth scale for [belly] (0..1). */
    @JvmStatic
    fun scale(belly: Float): Float = 1f + MAX_EXTRA * belly.coerceIn(0f, 1f)

    /** How far each arm moves out (pixels): the torso side grows by up to 1.2 near the belly. */
    @JvmStatic
    fun armShift(belly: Float): Float = 1.0f * belly.coerceIn(0f, 1f)

    /** How far each leg moves out (pixels): half the extra width of a 4-pixel leg, so the legs do not overlap. */
    @JvmStatic
    fun legShift(belly: Float): Float = 2f * (scale(belly) - 1f)

    @JvmStatic
    fun apply(model: PlayerModel, shape: BodyShape?) {
        val belly = shape?.belly ?: return
        if (belly <= 0.001f) return
        val k = scale(belly)
        val arm = armShift(belly)
        val leg = legShift(belly)
        for (part in listOf(model.rightArm, model.leftArm, model.rightLeg, model.leftLeg)) {
            part.xScale *= k
            part.zScale *= k
        }
        // Right is -x on the player model.
        model.rightArm.x -= arm
        model.leftArm.x += arm
        model.rightLeg.x -= leg
        model.leftLeg.x += leg
    }
}
