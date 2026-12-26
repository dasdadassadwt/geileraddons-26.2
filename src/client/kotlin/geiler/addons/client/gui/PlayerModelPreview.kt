package geiler.addons.client.gui

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.core.ClientAsset
import net.minecraft.resources.Identifier
import net.minecraft.util.Mth
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.player.PlayerModelType
import net.minecraft.world.entity.player.PlayerSkin
import org.joml.Quaternionf
import org.joml.Vector3f

/**
 * A player drawn in a menu, turned by [yaw]/[pitch] instead of following the mouse (head and body face the same way).
 * With [skin] set, the player wears that texture and arm width instead of their own, for saved-skin previews.
 * [standIn] is the skin of a player who is not in the world: every skin layer shows, fully lit and without a name tag.
 */
object PlayerModelPreview {
    private const val FULL_BRIGHT = 0xF000F0

    fun draw(graphics: GuiGraphicsExtractor, player: LivingEntity, x1: Int, y1: Int, x2: Int, y2: Int, scale: Int,
        yaw: Float, pitch: Float, skin: Identifier? = null, slim: Boolean = false, standIn: PlayerSkin? = null) {
        val mc = Minecraft.getInstance()
        val state = mc.entityRenderDispatcher.getRenderer(player).createRenderState(player, 1f)
        state.shadowPieces.clear()
        state.outlineColor = 0
        if (state is LivingEntityRenderState) {
            state.bodyRot = 180f + yaw
            state.yRot = 0f
            state.xRot = 0f
            state.boundingBoxWidth /= state.scale
            state.boundingBoxHeight /= state.scale
            state.scale = 1f
        }
        if (skin != null && state is AvatarRenderState) {
            val texture = ClientAsset.ResourceTexture(skin, skin)
            // No cape or elytra: the preview is about the skin.
            state.skin = PlayerSkin.insecure(texture, null, null, if (slim) PlayerModelType.SLIM else PlayerModelType.WIDE)
        }
        if (standIn != null && state is AvatarRenderState) {
            state.skin = standIn
            state.showHat = true
            state.showJacket = true
            state.showLeftSleeve = true
            state.showRightSleeve = true
            state.showLeftPants = true
            state.showRightPants = true
            state.showCape = true
            state.nameTag = null
            state.scoreText = null
            state.lightCoords = FULL_BRIGHT
        }
        val camera = Quaternionf().rotateX(pitch * Mth.DEG_TO_RAD)
        val rotation = Quaternionf().rotateZ(Mth.PI).mul(camera)
        val offset = Vector3f(0f, state.boundingBoxHeight / 2f + 0.0625f, 0f)
        graphics.entity(state, scale.toFloat(), offset, rotation, camera, x1, y1, x2, y2)
    }
}
