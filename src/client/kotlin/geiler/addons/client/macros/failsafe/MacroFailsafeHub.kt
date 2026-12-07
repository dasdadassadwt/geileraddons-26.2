package geiler.addons.client.macros.failsafe

import geiler.addons.client.hud.TitleAlertStack
import geiler.addons.client.macros.killer.MobNames
import geiler.addons.client.module.impl.ModuleSounds
import geiler.addons.client.utility.PlayerAlerts
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.util.Util
import net.minecraft.world.phys.Vec3
import kotlin.math.acos

/**
 * Client-thread runtime hub that connects [ClientPacketListenerMixin] packets and live player watcher scans
 * to whichever macro is currently subscribed (such as Tiki Macro), using the shared [FailsafeConfig].
 */
object MacroFailsafeHub {
    interface Listener {
        /** True while the macro expects a server teleport/rotation (recent AOTV/Etherwarp or intentional lobby hop). */
        fun isExpectingServerMove(nowMs: Long): Boolean

        /** True while the macro itself is changing hotbar slots or intentionally warping. */
        fun isExpectingServerSlotSwap(nowMs: Long): Boolean

        fun onFailsafeEvent(event: FailsafeEvent)
    }

    private val tracker = FailsafeTracker()
    private val watcher = WatcherTracker()
    private var activeListener: Listener? = null
    private var activeName: String = ""

    private var moveBeforePos: Vec3? = null
    private var moveBeforeYaw = 0f
    private var moveBeforePitch = 0f
    private var watcherTick = 0

    @JvmStatic
    var diagnostics: (String) -> Unit = {}

    fun attach(macroName: String, listener: Listener) {
        activeName = macroName
        activeListener = listener
        tracker.reset()
        watcher.reset()
        moveBeforePos = null
        watcherTick = 0
        diagnostics("attached macro='$macroName'")
    }

    fun detach(listener: Listener) {
        if (activeListener !== listener) return
        activeListener = null
        activeName = ""
        tracker.reset()
        watcher.reset()
        moveBeforePos = null
        diagnostics("detached")
    }

    fun isPendingHold(): Boolean = tracker.isPendingHold()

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

        val tpEvent = tracker.onServerTeleport(now, before.distanceTo(player.position()), expected, cfg)
        if (tpEvent != null) {
            dispatch(listener, tpEvent)
            return
        }
        val rotEvent = tracker.onServerRotation(now, moveBeforeYaw, moveBeforePitch, player.yRot, player.xRot, expected, cfg)
        if (rotEvent != null) dispatch(listener, rotEvent)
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
        if (event != null) dispatch(listener, event)
    }

    /** Called once per client tick by the active macro to advance snap-back grace windows, screen check, and watchers. */
    @JvmOverloads
    fun tick(client: Minecraft, player: LocalPlayer, level: ClientLevel, ignoreScreenOpen: Boolean = false) {
        val listener = activeListener ?: return
        val cfg = FailsafeConfig.current()
        val now = Util.getMillis()

        val screen = client.gui.screen()
        if (screen != null && !ignoreScreenOpen) {
            tracker.onScreenOpen(screen.javaClass.simpleName, cfg)?.let {
                dispatch(listener, it)
                return
            }
        }

        tracker.tickPending(now, player.yRot, player.xRot, player.inventory.selectedSlot, cfg)?.let {
            dispatch(listener, it)
            if (it.verdict == FailsafeVerdict.STOP) return
        }

        // Scan nearby real players every 5 ticks for sustained staring.
        if (++watcherTick % 5 == 0 && cfg.enabled && cfg.watcherAlert) {
            val samples = scanWatchers(player, level, cfg.watcherRadius)
            watcher.sample(now, samples, cfg)?.let { dispatch(listener, it) }
        }
    }

    private fun scanWatchers(player: LocalPlayer, level: ClientLevel, radius: Double): List<WatcherSample> {
        val radiusSq = radius * radius
        val ourTarget = player.eyePosition.add(0.0, -0.35, 0.0)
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
            out.add(WatcherSample(other.uuid.toString(), other.name.string, len, angleDeg, los))
        }
        return out
    }

    private fun dispatch(listener: Listener, event: FailsafeEvent) {
        diagnostics("macro='$activeName' verdict=${event.verdict.name} kind=${event.kind} detail='${event.detail}'")
        deliverAlert(event)
        listener.onFailsafeEvent(event)
    }

    /** Delivers chat + optional sound + optional title alert according to [FailsafeConfig]. */
    fun deliverAlert(event: FailsafeEvent, prefix: String = activeName.ifEmpty { "Failsafe" }) {
        val cfg = FailsafeConfig.current()
        val isStop = event.verdict == FailsafeVerdict.STOP
        val colorCode = if (isStop) "§c" else "§e"
        val label = if (isStop) "FAILSAFE STOP" else "WARNING"
        PlayerAlerts.chat("§6[$prefix] $colorCode$label: §f${event.detail}")
        if (cfg.playAlertSound) {
            val pitch = if (isStop) (cfg.alertPitch * 0.85f).coerceIn(0.5f, 2.0f) else cfg.alertPitch
            ModuleSounds.play(cfg.alertSoundId, cfg.alertVolume, pitch)
        }
        if (cfg.showTitleAlert) {
            val argb = if (isStop) 0xFFFF4444.toInt() else 0xFFFFCC44.toInt()
            TitleAlertStack.submit("macro_failsafe", "$label: ${event.kind.replace('_', ' ')}", if (isStop) 60 else 35, argb)
        }
    }
}
