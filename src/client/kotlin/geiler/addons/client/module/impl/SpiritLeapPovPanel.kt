package geiler.addons.client.module.impl

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.textures.FilterMode
import geiler.addons.client.dungeon.helpers.SpiritLeapRoster
import geiler.addons.client.gui.access.GuiGraphicsExtractorScissorAccess
import java.util.UUID
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.render.TextureSetup
import net.minecraft.client.renderer.state.gui.BlitRenderState
import org.joml.Matrix3x2f

internal fun SpiritLeapPovRenderer.drawPanel(
    graphics: GuiGraphicsExtractor, screenWidth: Int, screenHeight: Int,
    cards: List<SpiritLeapRoster.Card>, quadrant: Int, boundPlayerId: UUID?,
) {
    if (quadrant < 0 || quadrant >= FEED_COUNT) return
    val now = System.nanoTime()
    if (pendingRenderStateRestore.pending() || renderStateRecoveryState.awaitingCompletedFrameBaseline()) return
    val feed = feeds[quadrant]
    val probeEnabled = fixedCameraProbeEnabled()
    val povsEnabled = SpiritLeapMenuModule.povsEnabled()
    if (!probeEnabled) feed.observeCardMapping(cards)
    val bounds = panelDrawBounds(quadrant, screenWidth, screenHeight)
    val identityAllows = !probeEnabled && boundPlayerId != null && boundPlayerId == feed.cachedFrameTargetId &&
        shouldDisplayCachedFrameIdentity(feed.cachedFrameTargetName, quadrant, cards,
            feed.cachedFrameIdentityInvalidated, feed.hasObservedCardMapping, feed.lastObservedCardTargetName)
    val ageAndTargetAllow = shouldDisplayQuadrant(
        povsEnabled, feed.frameAvailable, feed.lastSuccessfulFrameNanos, now,
        feed.frameTarget != null, feed.quadrant, quadrant,
    )
    feed.lastGuiDrawState = if (!povsEnabled) "disabled"
    else if (!feed.frameAvailable || feed.frameTarget == null) "no-frame"
    else if (!isCachedFrameFresh(feed.frameAvailable, feed.lastSuccessfulFrameNanos, now)) "expired"
    else if (boundPlayerId == null) "identity-unbound"
    else if (!identityAllows) if (feed.cachedFrameIdentityInvalidated) "identity-invalidated" else "identity-mismatch"
    else if (ageAndTargetAllow && bounds != null) "queued" else "hidden"
    if (!ageAndTargetAllow || !identityAllows || bounds == null) return
    val blit = panelBlit(quadrant, screenWidth, screenHeight) ?: return
    val sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
    // Framebuffer alpha is not coverage: sky may carry zero alpha. Apply only the user opacity.
    val color = (panelOpacityAlpha(SpiritLeapMenuModule.povTransparencyPercent()) shl 24) or 0x00FFFFFF
    graphics.guiRenderState.addGuiElement(
        BlitRenderState(
            CAMERA_PANEL_PIPELINE,
            TextureSetup.singleTexture(feed.frameTarget!!.getColorTextureView()!!, sampler),
            Matrix3x2f(graphics.pose()), blit.x0, blit.y0, blit.x1, blit.y1,
            blit.u0, blit.u1, blit.v0, blit.v1, color,
            (graphics as GuiGraphicsExtractorScissorAccess).`geileraddons$getScissorArea`(),
        ),
    )
    feed.recordGuiBlit()
}
