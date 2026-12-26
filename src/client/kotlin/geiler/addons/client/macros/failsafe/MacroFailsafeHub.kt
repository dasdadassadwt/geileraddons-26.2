package geiler.addons.client.macros.failsafe

import geiler.addons.client.hud.TitleAlertStack
import geiler.addons.client.macros.killer.MobNames
import geiler.addons.client.module.impl.ModuleSounds
import geiler.addons.client.utility.PlayerAlerts
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.util.Util
import net.minecraft.world.phys.Vec3
import kotlin.math.acos
import kotlin.math.max

/**
 * Client-thread runtime hub that connects [ClientPacketListenerMixin] packets, chat/actionbar feeds, and live
 * player watcher/stalker scans to whichever macro is currently subscribed (such as Tiki Macro), using [FailsafeConfig].
 */
object MacroFailsafeHub {
    interface Listener {
        /** True while the macro expects a server teleport/rotation (recent AOTV/Etherwarp or intentional lobby hop). */
        fun isExpectingServerMove(nowMs: Long): Boolean

        /** True while the macro itself is changing hotbar slots or intentionally warping. */
        fun isExpectingServerSlotSwap(nowMs: Long): Boolean

        fun onFailsafeEvent(event: FailsafeEvent)

        /** Invoked synchronously on packet arrival BEFORE the next render frame so LookControl never autocorrects. */
        fun onFailsafeFreeze(reason: String) {}

        /**
         * Optional destination/ray anchor for the expected AOTV/Etherwarp teleport that landed at [after]
         * (null = unconditional warp/hop).
         */
        fun expectedMoveAnchor(nowMs: Long, before: Vec3, after: Vec3): ExpectedMove? = null

        /** True while incoming server velocity is expected (active combat, recent combat exit, or warp). */
        fun isExpectingVelocity(nowMs: Long): Boolean = isExpectingServerMove(nowMs)

        /** True while a `"Sending to server "` transfer chat message is expected (lobby hop / recovery warp). */
        fun isExpectingServerTransfer(nowMs: Long): Boolean = false

        /** True while the macro is actively requesting mana-consuming abilities (AOTV / Etherwarp). */
        fun isUsingManaAbility(nowMs: Long): Boolean = false

        /** Optional current macro target spot key for multi-spot stalker detection. */
        fun activeSpotKey(): Long = 0L

        /** True when the player is inside the island spawn box (suppresses pop-in alerts at spawn). */
        fun isInSafeSpawnBox(x: Double, y: Double, z: Double): Boolean = false
    }

    private val tracker = FailsafeTracker()
    private val watcher = WatcherTracker()
    private val mana = ManaDryFireTracker()
    private var activeListener: Listener? = null
    private var activeName: String = ""

    private var moveBeforePos: Vec3? = null
    private var moveBeforeYaw = 0f
    private var moveBeforePitch = 0f
    private var lookBeforeArmed = false
    private var lookBeforeYaw = 0f
    private var lookBeforePitch = 0f
    private var lastHurtMs = 0L
    private var watcherTick = 0

    @JvmStatic
    var diagnostics: (String) -> Unit = {}

    fun attach(macroName: String, listener: Listener) {
        val now = Util.getMillis()
        activeName = macroName
        activeListener = listener
        tracker.reset()
        watcher.reset(now)
        mana.reset()
        moveBeforePos = null
        lookBeforeArmed = false
        lastHurtMs = 0L
        watcherTick = 0
        diagnostics("attached macro='$macroName'")
    }

    fun detach(listener: Listener) {
        if (activeListener !== listener) return
        activeListener = null
        activeName = ""
        tracker.reset()
        watcher.reset(0L)
        mana.reset()
        moveBeforePos = null
        lookBeforeArmed = false
        lastHurtMs = 0L
        diagnostics("detached")
    }

    /** Notifies the hub of an intentional or detected world change so pop-in world-load grace resets cleanly. */
    fun onWorldChanged() {
        watcher.reset(Util.getMillis())
        mana.reset()
        moveBeforePos = null
        lookBeforeArmed = false
    }

    /** Out of mana holds the macro on the ground only: letting go of everything in mid-air is a fall. */
    fun isPendingHold(): Boolean = tracker.isPendingHold(Util.getMillis()) ||
        (mana.isPaused() && Minecraft.getInstance().player?.onGround() != false)

    /** The mana last shown on the action bar, or null when that is too old. */
    fun freshMana(): ManaDryFireTracker.ManaReading? = mana.fresh(Util.getMillis())

    /** Called from ClientPacketListenerMixin.handleMovePlayer BEFORE vanilla mutates player position/rotation. */
    @JvmStatic
    fun beforeServerMove() {
        if (activeListener == null) return
        val player = Minecraft.getInstance().player ?: return
        moveBeforePos = player.position()
        moveBeforeYaw = player.yRot
        moveBeforePitch = player.xRot
    }

    /** Called from ClientPacketListenerMixin.handleMovePlayer AFTER vanilla mutates player position/rotation. */
    @JvmStatic
    fun afterServerMove() {
        val listener = activeListener ?: return
        val before = moveBeforePos ?: return
        moveBeforePos = null
        val player = Minecraft.getInstance().player ?: return
        val now = Util.getMillis()
        val cfg = FailsafeConfig.current()
        val expected = listener.isExpectingServerMove(now)
        val after = player.position()
        val anchor = if (expected) listener.expectedMoveAnchor(now, before, after) else null

        val tpEvent = tracker.onServerTeleport(
            now,
            before.x, before.y, before.z,
            after.x, after.y, after.z,
            expected,
            anchor,
            cfg,
        )
        if (tpEvent != null) {
            if (tpEvent.verdict == FailsafeVerdict.STOP) {
                listener.onFailsafeFreeze(tpEvent.kind)
                dispatch(listener, tpEvent)
                return
            }
            dispatch(listener, tpEvent)
        }

        val rotEvent = tracker.onServerRotation(now, moveBeforeYaw, moveBeforePitch, player.yRot, player.xRot, expected, cfg)
        if (tracker.isPendingHold(now)) {
            listener.onFailsafeFreeze("server_rotation_pending")
        }
        if (rotEvent != null) {
            if (rotEvent.verdict == FailsafeVerdict.STOP) listener.onFailsafeFreeze(rotEvent.kind)
            dispatch(listener, rotEvent)
        }
    }

    /** Called from ClientPacketListenerMixin.handleLookAt BEFORE vanilla mutates player rotation. */
    @JvmStatic
    fun beforeServerLookAt() {
        if (activeListener == null) return
        val player = Minecraft.getInstance().player ?: return
        lookBeforeYaw = player.yRot
        lookBeforePitch = player.xRot
        lookBeforeArmed = true
    }

    /** Called from ClientPacketListenerMixin.handleLookAt AFTER vanilla mutates player rotation. */
    @JvmStatic
    fun afterServerLookAt() {
        val listener = activeListener ?: return
        if (!lookBeforeArmed) return
        lookBeforeArmed = false
        val player = Minecraft.getInstance().player ?: return
        val now = Util.getMillis()
        val cfg = FailsafeConfig.current()
        val expected = listener.isExpectingServerMove(now)
        val rotEvent = tracker.onServerRotation(now, lookBeforeYaw, lookBeforePitch, player.yRot, player.xRot, expected, cfg)
        if (tracker.isPendingHold(now)) {
            listener.onFailsafeFreeze("server_look_at_pending")
        }
        if (rotEvent != null) {
            if (rotEvent.verdict == FailsafeVerdict.STOP) listener.onFailsafeFreeze(rotEvent.kind)
            dispatch(listener, rotEvent)
        }
    }

    /** Called from ClientPacketListenerMixin.handleSetHeldSlot BEFORE vanilla applies the server slot. */
    @JvmStatic
    fun onServerHeldSlot(newSlot: Int) {
        val listener = activeListener ?: return
        val player = Minecraft.getInstance().player ?: return
        val now = Util.getMillis()
        val cfg = FailsafeConfig.current()
        val before = player.inventory.selectedSlot
        val expected = listener.isExpectingServerSlotSwap(now)
        val event = tracker.onServerSlotSwap(now, before, newSlot, expected, cfg)
        if (tracker.isPendingHold(now)) {
            listener.onFailsafeFreeze("server_slot_pending")
        }
        if (event != null) {
            if (event.verdict == FailsafeVerdict.STOP) listener.onFailsafeFreeze(event.kind)
            dispatch(listener, event)
        }
    }

    /** Called from ClientPacketListenerMixin.handleSetEntityMotion on the client thread. */
    @JvmStatic
    fun onServerVelocity(entityId: Int, movement: Vec3?) {
        val listener = activeListener ?: return
        if (movement == null) return
        val player = Minecraft.getInstance().player ?: return
        if (entityId != player.id) return
        val now = Util.getMillis()
        val cfg = FailsafeConfig.current()
        val recentHurt = player.hurtTime > 0 || (lastHurtMs > 0L && now - lastHurtMs <= HURT_VELOCITY_GRACE_MS)
        val expected = recentHurt || listener.isExpectingVelocity(now)
        val event = tracker.onServerVelocity(now, movement.x, movement.y, movement.z, expected, cfg) ?: return
        listener.onFailsafeFreeze(event.kind)
        dispatch(listener, event)
    }

    /**
     * Called from ClientPacketListenerMixin.handleOpenScreen / handleOpenBook / handleOpenSignEditor.
     * Server-sent menu/book/sign packets are NEVER suppressed by macro `ignoreScreenOpen` grace flags.
     */
    @JvmStatic
    fun onPacketScreenOpen(kind: String, title: String?) {
        val listener = activeListener ?: return
        val cfg = FailsafeConfig.current()
        val event = tracker.onPacketScreenOpen(kind, title, cfg) ?: return
        listener.onFailsafeFreeze(event.kind)
        dispatch(listener, event)
    }

    /** Called from GeilerAddonsClient ALLOW_GAME when `overlay == true` (actionbar). */
    @JvmStatic
    fun onActionBar(content: String?) {
        if (activeListener == null || content.isNullOrBlank()) return
        mana.onActionBar(Util.getMillis(), content, FailsafeConfig.current())
    }

    /** Called from GeilerAddonsClient ALLOW_GAME when `overlay == false` (chat). */
    @JvmStatic
    fun onChatMessage(content: String?) {
        val listener = activeListener ?: return
        if (content.isNullOrBlank()) return
        val now = Util.getMillis()
        val cfg = FailsafeConfig.current()

        mana.onChat(now, content, cfg)?.let { ev ->
            listener.onFailsafeFreeze(ev.kind)
            dispatch(listener, ev)
            return
        }

        val localName = Minecraft.getInstance().player?.name?.string
        val expectingTransfer = listener.isExpectingServerTransfer(now)
        FailsafeChatRules.evaluate(content, localName, expectingTransfer, cfg)?.let { ev ->
            if (ev.verdict == FailsafeVerdict.STOP || ev.verdict == FailsafeVerdict.LOBBY_HOP) {
                listener.onFailsafeFreeze(ev.kind)
            }
            dispatch(listener, ev)
        }
    }

    /** Called once per client tick by the active macro to advance grace windows, mana guard, screen fallback, and watchers. */
    @JvmOverloads
    fun tick(client: Minecraft, player: LocalPlayer, level: ClientLevel, ignoreScreenOpen: Boolean = false) {
        val listener = activeListener ?: return
        val cfg = FailsafeConfig.current()
        val now = Util.getMillis()

        if (player.hurtTime > 0) lastHurtMs = now

        val screen = client.gui.screen()
        if (screen != null && !ignoreScreenOpen) {
            tracker.onScreenOpen(screen.javaClass.simpleName, cfg)?.let {
                listener.onFailsafeFreeze(it.kind)
                dispatch(listener, it)
                return
            }
        }

        tracker.tickPending(now, player.yRot, player.xRot, player.inventory.selectedSlot, cfg)?.let {
            if (it.verdict == FailsafeVerdict.STOP) listener.onFailsafeFreeze(it.kind)
            dispatch(listener, it)
            if (it.verdict == FailsafeVerdict.STOP) return
        }

        mana.tick(now, listener.isUsingManaAbility(now), cfg)?.let {
            if (it.verdict == FailsafeVerdict.PAUSE || it.verdict == FailsafeVerdict.STOP) {
                listener.onFailsafeFreeze(it.kind)
            }
            dispatch(listener, it)
            if (it.verdict == FailsafeVerdict.STOP) return
        }

        val anyWatcherEnabled = cfg.watcherAlert || cfg.stalkerAlert || cfg.shadowingAlert ||
            cfg.popInAlert || cfg.hoverWatcherAlert
        if (++watcherTick % 5 == 0 && cfg.enabled && anyWatcherEnabled) {
            val scanRadius = max(max(cfg.watcherRadius, cfg.stalkerRadius), 28.0)
            val samples = scanWatchers(player, level, scanRadius, listener)
            watcher.sample(now, samples, cfg)?.let { ev ->
                if (ev.verdict == FailsafeVerdict.STOP || ev.verdict == FailsafeVerdict.LOBBY_HOP) {
                    listener.onFailsafeFreeze(ev.kind)
                }
                dispatch(listener, ev)
            }
        }
    }

    private fun scanWatchers(
        player: LocalPlayer,
        level: ClientLevel,
        radius: Double,
        listener: Listener,
    ): List<WatcherSample> {
        val radiusSq = radius * radius
        val ourTarget = player.eyePosition.add(0.0, -0.35, 0.0)
        val spotKey = listener.activeSpotKey()
        val inSpawn = listener.isInSafeSpawnBox(player.x, player.y, player.z)
        val out = ArrayList<WatcherSample>()
        for (other in level.players()) {
            if (other === player || !other.isAlive || other.isRemoved) continue
            if (!MobNames.isRealPlayer(other)) continue
            val distSq = other.distanceToSqr(player)
            if (distSq > radiusSq) continue
            val fromEye = other.eyePosition
            val toUs = ourTarget.subtract(fromEye)
            val len = toUs.length()
            if (len < 0.1) continue
            val dot = other.lookAngle.normalize().dot(toUs.scale(1.0 / len)).coerceIn(-1.0, 1.0)
            val angleDeg = Math.toDegrees(acos(dot))
            val los = other.hasLineOfSight(player)
            val groundHeight = if (other.onGround()) 0.0 else heightAboveSolidGround(level, other.x, other.y, other.z)
            out.add(
                WatcherSample(
                    id = other.uuid.toString(),
                    name = other.name.string,
                    distance = len,
                    lookAngleDeg = angleDeg,
                    hasLineOfSight = los,
                    playerX = player.x,
                    playerY = player.y,
                    playerZ = player.z,
                    observerX = other.x,
                    observerY = other.y,
                    observerZ = other.z,
                    observerOnGround = other.onGround(),
                    observerVy = other.deltaMovement.y,
                    heightAboveGround = groundHeight,
                    activeSpotKey = spotKey,
                    inSpawnBox = inSpawn,
                ),
            )
        }
        return out
    }

    private fun heightAboveSolidGround(level: ClientLevel, x: Double, y: Double, z: Double): Double {
        val bx = kotlin.math.floor(x).toInt()
        val startY = kotlin.math.floor(y - 0.1).toInt()
        val bz = kotlin.math.floor(z).toInt()
        val pos = BlockPos.MutableBlockPos(bx, startY, bz)
        for (dy in 0..12) {
            pos.set(bx, startY - dy, bz)
            if (!level.isLoaded(pos)) return 0.0
            if (!level.getBlockState(pos).getCollisionShape(level, pos).isEmpty) {
                return (y - (pos.y + 1.0)).coerceAtLeast(0.0)
            }
        }
        return 12.0
    }

    private fun dispatch(listener: Listener, event: FailsafeEvent) {
        diagnostics("macro='$activeName' verdict=${event.verdict.name} kind=${event.kind} detail='${event.detail}'")
        deliverAlert(event)
        listener.onFailsafeEvent(event)
    }

    /** Delivers chat + optional sound (with [FailsafeEvent.soundOverride]) + optional title alert according to [FailsafeConfig]. */
    fun deliverAlert(event: FailsafeEvent, prefix: String = activeName.ifEmpty { "Failsafe" }) {
        val cfg = FailsafeConfig.current()
        val isStop = event.verdict == FailsafeVerdict.STOP
        val isHop = event.verdict == FailsafeVerdict.LOBBY_HOP
        val isPause = event.verdict == FailsafeVerdict.PAUSE
        val colorCode = when {
            isStop -> "§c"
            isHop -> "§6"
            else -> "§e"
        }
        val label = when {
            isStop -> "FAILSAFE STOP"
            isHop -> "LOBBY HOP"
            isPause -> "PAUSED"
            else -> "WARNING"
        }
        PlayerAlerts.chat("§6[$prefix] $colorCode$label: §f${event.detail}")
        if (cfg.playAlertSound && !isPause) {
            val soundId = event.soundOverride?.takeIf { it.isNotBlank() } ?: cfg.alertSoundId
            val pitch = when {
                soundId == FailsafeConfig.WATCHER_ANVIL_SOUND -> 1.0f
                isStop -> (cfg.alertPitch * 0.85f).coerceIn(0.5f, 2.0f)
                else -> cfg.alertPitch
            }
            ModuleSounds.play(soundId, cfg.alertVolume, pitch)
        }
        if (cfg.showTitleAlert) {
            val argb = when {
                isStop -> 0xFFFF4444.toInt()
                isHop -> 0xFFFF9922.toInt()
                event.soundOverride == FailsafeConfig.WATCHER_ANVIL_SOUND -> 0xFFFFAA00.toInt()
                else -> 0xFFFFCC44.toInt()
            }
            val ticks = when {
                isStop -> 60
                event.soundOverride == FailsafeConfig.WATCHER_ANVIL_SOUND -> 50
                isPause -> 30
                else -> 40
            }
            TitleAlertStack.submit("macro_failsafe", "$label: ${event.kind.replace('_', ' ')}", ticks, argb)
        }
    }

    private const val HURT_VELOCITY_GRACE_MS = 1_200L
}
