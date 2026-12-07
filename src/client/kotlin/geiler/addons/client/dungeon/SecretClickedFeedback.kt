package geiler.addons.client.dungeon

import geiler.addons.client.gui.GuiTheme
import geiler.addons.client.module.Category
import geiler.addons.client.module.impl.ModuleDiagnostics
import geiler.addons.client.module.impl.ModuleSounds
import geiler.addons.client.module.impl.SecretClickedModule
import geiler.addons.client.render.EspRenderer
import geiler.addons.client.render.GeilerAddonsRenderTypes
import geiler.addons.client.render.WorldRenderBuffer
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.level.block.SkullBlock
import net.minecraft.world.level.block.entity.SkullBlockEntity
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

/**
 * Secret Clicked runtime, ported from Odin's `SecretClicked` (BSD-3-Clause, behavior only): any secret block the
 * player uses, secret item picked up or secret bat killed gets a box on that block and a chime, independent of
 * Secret Waypoints. All entry points run on the client thread.
 */
object SecretClickedFeedback {
    private const val MAX_BOXES = 64
    private const val MAX_RECENT = 64

    private class Box(val bounds: AABB, val pos: BlockPos, val deadlineNanos: Long, var locked: Boolean = false)

    private val boxes = ArrayList<Box>()

    /** When each secret (block position or item entity) last gave feedback, for the Confirmation Window (Q-06). */
    private val recent = LinkedHashMap<String, Long>()
    private var lastChimeMillis = 0L
    private var lastLevel: ClientLevel? = null
    private var interacts = 0
    private var items = 0
    private var bats = 0
    private var chimes = 0

    val diagnostics = ModuleDiagnostics(Category.F7, { SecretClickedModule.INSTANCE.name() }, 8, 200L, 384)

    private fun module() = SecretClickedModule.INSTANCE
    private fun active() = module().isActive()
    private fun inBoss() = DungeonContextTracker.inDungeon() && !DungeonContextTracker.isMobEspPhase()
    private fun inClear() = DungeonContextTracker.inDungeon() && DungeonContextTracker.isMobEspPhase()

    fun onEnable() {
        boxes.clear()
        recent.clear()
        interacts = 0; items = 0; bats = 0; chimes = 0
        diagnostics.enable(
            "source=odin-port boxes=${SecretClickedModule.boxes.value()} chime=${SecretClickedModule.chime.value()} " +
                "windowMs=${SecretClickedModule.feedbackWindowMillis.value()} bossBlocks=${SecretClickedModule.allowSecretBlocksInBoss.value()}",
        )
    }

    fun onDisable() {
        boxes.clear()
        recent.clear()
        diagnostics.disable()
    }

    /** Called from `UseBlockCallback` on the client. */
    fun onBlockInteract(level: ClientLevel, pos: BlockPos) {
        if (!active()) return
        val state = level.getBlockState(pos)
        val secret = if (state.block is SkullBlock) {
            val eye = Minecraft.getInstance().player?.eyePosition ?: return
            val distance = eye.distanceToSqr(Vec3(pos.x.toDouble(), pos.y.toDouble(), pos.z.toDouble()))
            if (!SecretClickedRules.skullInReach(distance)) return
            val id = (level.getBlockEntity(pos) as? SkullBlockEntity)?.ownerProfile?.partialProfile()?.id()?.toString()
            SecretClickedRules.isSecretSkullId(id)
        } else SecretClickedRules.isSecretBlockId(BuiltInRegistries.BLOCK.getKey(state.block).path)
        if (!secret) return
        if (!SecretClickedRules.blockInteractCounts(inBoss(), SecretClickedModule.allowSecretBlocksInBoss.value())) {
            diagnostics.event("INTERACT pos=${pos.toShortString()} outcome=boss_blocks_off")
            return
        }
        if (repeat("block:${pos.asLong()}")) return
        interacts++
        diagnostics.event("INTERACT block=${BuiltInRegistries.BLOCK.getKey(state.block).path} pos=${pos.toShortString()}")
        box(level, pos, "interact")
        chime("interact")
    }

    fun onTakeItem(packet: ClientboundTakeItemEntityPacket) {
        if (!active() || !inClear()) return
        val level = Minecraft.getInstance().level ?: return
        onSecretItem(level.getEntity(packet.itemId) as? ItemEntity ?: return, "pickup")
    }

    fun onEntityUnload(entity: Entity) {
        if (!active() || !inClear()) return
        onSecretItem(entity as? ItemEntity ?: return, "removed")
    }

    private fun onSecretItem(item: ItemEntity, source: String) {
        val player = Minecraft.getInstance().player ?: return
        val name = item.item.hoverName.string
        if (!SecretClickedRules.isDungeonItemDrop(name) || item.distanceTo(player) > SecretClickedRules.ITEM_MAX_DISTANCE) return
        // a pickup is followed by the same entity unloading: one secret, one chime
        if (repeat("item:${item.id}")) return
        items++
        diagnostics.event("ITEM source=$source name=${name.take(40)} pos=${item.blockPosition().toShortString()}")
        if (SecretClickedModule.itemBoxes.value()) box(item.level() as? ClientLevel ?: return, item.blockPosition(), "item")
        chime("item")
    }

    fun onSound(soundId: String?, volume: Float, x: Double, y: Double, z: Double) {
        if (!active() || !inClear() || !SecretClickedRules.isBatSecretSound(soundId, volume)) return
        val level = Minecraft.getInstance().level ?: return
        bats++
        val pos = BlockPos(x.toInt(), y.toInt(), z.toInt())
        if (repeat("bat:${pos.asLong()}")) return
        diagnostics.event("BAT sound=$soundId pos=${pos.toShortString()}")
        box(level, pos, "bat")
        chime("bat")
    }

    fun onChat(message: String?) {
        if (!active() || message?.trim() != SecretClickedRules.LOCKED_CHEST_MESSAGE) return
        boxes.lastOrNull()?.let {
            it.locked = true
            diagnostics.event("LOCKED pos=${it.pos.toShortString()}")
        }
    }

    fun tick(client: Minecraft) {
        if (!module().isEnabled()) return
        diagnostics.advance()
        if (client.level !== lastLevel) {
            lastLevel = client.level
            if (boxes.isNotEmpty()) diagnostics.event("CLEAR reason=world_change boxes=${boxes.size}")
            boxes.clear()
            recent.clear()
        }
        val now = System.nanoTime()
        boxes.removeIf { now >= it.deadlineNanos }
        diagnostics.status { suppressed ->
            "active=${active()} inDungeon=${DungeonContextTracker.inDungeon()} boss=${inBoss()} boxes=${boxes.size} " +
                "interacts=$interacts items=$items bats=$bats chimes=$chimes suppressedEvents=$suppressed"
        }
    }

    /** True (and logged) when [key] already gave feedback inside the Confirmation Window; else remembers it now. */
    private fun repeat(key: String): Boolean {
        val now = System.currentTimeMillis()
        val window = SecretClickedModule.feedbackWindowMillis.value().toLong()
        if (SecretClickedRules.repeatInWindow(now, recent[key] ?: Long.MIN_VALUE, window)) {
            diagnostics.event("REPEAT key=$key windowMs=$window")
            return true
        }
        recent.remove(key)
        recent[key] = now
        if (recent.size > MAX_RECENT) recent.remove(recent.keys.first())
        return false
    }

    private fun box(level: ClientLevel, pos: BlockPos, source: String) {
        val already = boxes.any { it.bounds.intersects(AABB(pos)) }
        if (!SecretClickedRules.boxAllowed(SecretClickedModule.boxes.value(), inBoss(), SecretClickedModule.boxesInBoss.value(), already)) {
            diagnostics.event("BOX source=$source pos=${pos.toShortString()} outcome=${if (already) "already_boxed" else "settings_gated"}")
            return
        }
        val shape = level.getBlockState(pos).getShape(level, pos)
        val bounds = if (shape.isEmpty) AABB(pos) else shape.bounds().move(pos)
        val stayNanos = (SecretClickedModule.timeToStay.value() * 1_000_000_000.0).toLong()
        if (boxes.size >= MAX_BOXES) boxes.removeAt(0)
        boxes += Box(bounds, pos.immutable(), System.nanoTime() + stayNanos)
        diagnostics.event("BOX source=$source pos=${pos.toShortString()} outcome=stored")
    }

    private fun chime(source: String) {
        val now = System.currentTimeMillis()
        if (!SecretClickedRules.chimeAllowed(SecretClickedModule.chime.value(), inBoss(), SecretClickedModule.chimeInBoss.value(), now, lastChimeMillis)) return
        if (!ModuleSounds.play(SecretClickedModule.sound.value(), SecretClickedModule.volume.value(), SecretClickedModule.pitch.value())) {
            diagnostics.event("SOUND source=$source outcome=invalid_sound_id")
            return
        }
        lastChimeMillis = now
        chimes++
    }

    /** Secret Clicked's "Preview Chime" button: plays the configured chime once, anywhere. */
    fun previewChime() {
        val played = ModuleSounds.play(SecretClickedModule.sound.value(), SecretClickedModule.volume.value(), SecretClickedModule.pitch.value())
        diagnostics.event("SOUND source=preview outcome=${if (played) "played" else "invalid_sound_id"}")
    }

    fun render(context: LevelRenderContext) {
        if (!active() || boxes.isEmpty() || !SecretClickedModule.boxes.value()) return
        if (inBoss() && !SecretClickedModule.boxesInBoss.value()) return
        val camera = Minecraft.getInstance().gameRenderer.mainCamera().position()
        val buffers = WorldRenderBuffer.current()
        val style = SecretClickedModule.boxStyle.value()
        val fill = style == "FILLED" || style == "FILLED_OUTLINE"
        val outline = style == "OUTLINE" || style == "FILLED_OUTLINE"
        for (box in boxes) {
            val color = if (box.locked) SecretClickedModule.lockedColor else SecretClickedModule.boxColor
            val argb = color.argb()
            val b = box.bounds
            EspRenderer.renderBox(
                context.poseStack(), buffers, b.minX - camera.x, b.minY - camera.y, b.minZ - camera.z,
                b.xsize, b.ysize, b.zsize,
                if (fill) GuiTheme.withAlpha(argb, minOf(color.alpha(), 36)) else 0,
                if (outline) argb else 0, 2.6f, SecretClickedModule.depthCheck.value(),
            )
        }
        GeilerAddonsRenderTypes.endBatches(buffers)
    }
}
