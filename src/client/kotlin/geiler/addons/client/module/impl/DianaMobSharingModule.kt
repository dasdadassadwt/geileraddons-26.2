package geiler.addons.client.module.impl

import geiler.addons.client.chat.OutgoingChat
import geiler.addons.client.diana.DianaCore
import geiler.addons.client.diana.DianaMobs
import geiler.addons.client.diana.DianaShare
import geiler.addons.client.entity.RareMob
import geiler.addons.client.hud.TitleAlertStack
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.party.PartyListBackend
import geiler.addons.client.render.EntityLabelLines
import geiler.addons.client.utility.ChatNotice
import geiler.addons.client.waypoint.OrderedWaypointRules
import geiler.addons.client.waypoint.WaypointRenderer
import geiler.addons.client.waypoint.WaypointType
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import java.util.EnumMap
import kotlin.math.floor

/**
 * Diana Mob Sharing: sends your rare Diana mob's coordinates to the chats you pick (on spawn or on a key), turns the
 * ones others share into waypoints with a title and sound for 75 s, can hide burrows while a rare mob is up (Focus),
 * and shows the time left of that window on the mob.
 */
class DianaMobSharingModule private constructor(private val spec: ModuleSettingsSpec.Spec) : Module(
    "Diana Mob Sharing",
    "Shares your rare Diana mobs in chat and shows the ones others share.",
    Category.EVENTS,
    false,
    *spec.settings.toTypedArray(),
) {
    private val share = spec.choice("share")
    private val shareKey = spec.text("shareKey")
    private val shareMobs = mobToggles("share")
    private val toParty = spec.toggle("toParty")
    private val toGuild = spec.toggle("toGuild")
    private val toCoop = spec.toggle("toCoop")
    private val toAll = spec.toggle("toAll")
    private val receive = spec.toggle("receive")
    private val receiveMobs = mobToggles("receive")
    private val readAllChat = spec.toggle("readAllChat")
    private val receiveTitle = spec.toggle("receiveTitle")
    private val receiveSound = spec.toggle("receiveSound")
    private val focus = spec.toggle("focus")
    private val despawnTimer = spec.toggle("despawnTimer")

    private class Shared(val sender: String, val mob: RareMob, val x: Int, val y: Int, val z: Int, val atMs: Long)

    private val diagnostics = moduleDiagnostics(Category.EVENTS, 8, 100L, 300)
    private val received = ArrayList<Shared>()
    private val ownSpawnMs = EnumMap<RareMob, Long>(RareMob::class.java)
    private val despawnMs = Int2LongOpenHashMap()
    private var targets: List<WaypointRenderer.Target> = emptyList()
    private var ownUp = false
    private var lastShareMs = 0L
    private var keyWasDown = false

    init {
        group(*spec.groups.toTypedArray())
        EntityLabelLines.register(DamageIndicatorModule.DIANA_DESPAWN) { entity, out ->
            if (isEnabled() && despawnMs.containsKey(entity.id)) out.add("§eDespawn §f${(despawnMs.get(entity.id) + 999) / 1000}s")
        }
    }

    private fun mobToggles(prefix: String): Map<RareMob, BooleanSetting> = mapOf(
        RareMob.MINOS_INQUISITOR to spec.toggle("${prefix}Inquisitor"),
        RareMob.KING_MINOS to spec.toggle("${prefix}King"),
        RareMob.MANTICORE to spec.toggle("${prefix}Manticore"),
        RareMob.SPHINX to spec.toggle("${prefix}Sphinx"),
    )

    override fun onEnable() = diagnostics.enable("share=${share.value()} receive=${receive.value()} focus=${focus.value()}")

    override fun onDisable() {
        clear()
        diagnostics.disable()
    }

    override fun onWorldChanged() {
        clear()
        DianaMobs.onWorldChanged()
        super.onWorldChanged()
    }

    private fun clear() {
        received.clear()
        ownSpawnMs.clear()
        despawnMs.clear()
        targets = emptyList()
        ownUp = false
    }

    /** Focus: burrow waypoints are hidden while a shared or own rare mob is up. */
    fun focusing(): Boolean = isEnabled() && focus.value() && (received.isNotEmpty() || ownUp)

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        val now = System.currentTimeMillis()
        received.removeIf { now - it.atMs > WINDOW_MS }
        ownSpawnMs.values.removeIf { now - it > WINDOW_MS }
        val key = AutoClickerModule.ClickKeys.key(shareKey.value())
        val down = key != null && Minecraft.getInstance().gui.screen() == null && AutoClickerModule.ClickKeys.held(key)
        if (down && !keyWasDown && share.value() == ON_KEY) shareNearest()
        keyWasDown = down
        updateMobs(now)
        targets = if (!DianaCore.inHub()) emptyList() else received.map {
            val left = (WINDOW_MS - (now - it.atMs) + 999) / 1000
            WaypointRenderer.Target(
                it.x, it.y, it.z, "${it.mob.title} §7${it.sender} §e${left}s", it.mob.color, WAYPOINT_ALPHA,
                WaypointType.OUTLINED_WAYPOINT, true, OrderedWaypointRules.NONE, 0, true,
            )
        }
        diagnostics.status { "received=${received.size} ownSpawns=${ownSpawnMs.keys} ownUp=$ownUp timers=${despawnMs.size} suppressedEvents=$it" }
    }

    /** Which rare mobs are up, and the time left of their 75 s window for the despawn line. */
    private fun updateMobs(now: Long) {
        despawnMs.clear()
        ownUp = false
        for (s in DianaMobs.sightings()) {
            if (s.body.isRemoved || !s.body.isAlive) continue
            val mob = DianaMobs.rareOf(s.tag) ?: continue
            val since = if (DianaMobs.isOwn(s.body)) ownSpawnMs[mob]?.also { ownUp = true }
            else received.firstOrNull { it.mob == mob && s.body.distanceToSqr(it.x + 0.5, it.y.toDouble(), it.z + 0.5) <= MATCH_SQ }?.atMs
            if (since != null && despawnTimer.value()) despawnMs.put(s.body.id, (WINDOW_MS - (now - since)).coerceAtLeast(0L))
        }
    }

    /** Game chat, plain text: your own spawns, shares from others and their dead lines. */
    fun onChat(plain: String) {
        if (!isEnabled()) return
        RareMob.ownSpawnFromChat(plain)?.takeIf { DianaMobs.rareOf(it.title) != null && DianaCore.inHub() }?.let { mob ->
            ownSpawnMs[mob] = System.currentTimeMillis()
            if (share.value() == AUTOMATIC && shareMobs.getValue(mob).value()) {
                val player = Minecraft.getInstance().player ?: return
                send(mob, floor(player.x).toInt(), floor(player.y).toInt(), floor(player.z).toInt())
            }
            return
        }
        DianaShare.deadSender(plain)?.let { sender ->
            if (received.removeIf { it.sender.equals(sender, ignoreCase = true) }) diagnostics.event("DEAD sender=$sender")
            return
        }
        val r = DianaShare.parse(plain) ?: return
        if (!receive.value() || !receiveMobs.getValue(r.mob).value() || (!r.party && !readAllChat.value())) return
        if (r.sender.equals(Minecraft.getInstance().user.name, ignoreCase = true)) return
        received.removeIf { it.sender.equals(r.sender, ignoreCase = true) && it.mob == r.mob }
        received.add(Shared(r.sender, r.mob, r.x, r.y, r.z, System.currentTimeMillis()))
        if (received.size > MAX_RECEIVED) received.removeAt(0)
        diagnostics.event("RECEIVED mob=${r.mob} party=${r.party}")
        if (receiveTitle.value()) TitleAlertStack.submit("diana_mob_sharing", "${r.mob.title} from ${r.sender}", TITLE_TICKS, OPAQUE or r.mob.color)
        if (receiveSound.value()) ModuleSounds.play("minecraft:block.note_block.pling")
    }

    /** Share Key: the nearest rare mob in range that is still alive. */
    private fun shareNearest() {
        val player = Minecraft.getInstance().player ?: return
        val nearest = DianaMobs.sightings()
            .filter { it.body.isAlive && !it.body.isRemoved && DianaMobs.rareOf(it.tag)?.let { m -> shareMobs.getValue(m).value() } == true }
            .minByOrNull { it.body.distanceToSqr(player) }
            ?.takeIf { it.body.distanceToSqr(player) <= KEY_RANGE * KEY_RANGE }
        if (nearest == null) {
            ChatNotice.send("No rare Diana mob in range to share.")
            return
        }
        send(DianaMobs.rareOf(nearest.tag)!!, floor(nearest.body.x).toInt(), floor(nearest.body.y).toInt(), floor(nearest.body.z).toInt())
    }

    private fun send(mob: RareMob, x: Int, y: Int, z: Int) {
        val now = System.currentTimeMillis()
        if (now - lastShareMs < SHARE_GAP_MS) {
            diagnostics.event("SHARE_SKIPPED cooldown")
            return
        }
        lastShareMs = now
        val text = DianaShare.format(x, y, z, mob)
        if (toParty.value() && PartyListBackend.snapshot().inParty()) OutgoingChat.party(text)
        if (toGuild.value()) OutgoingChat.send("/gc $text")
        if (toCoop.value()) OutgoingChat.send("/cc $text")
        if (toAll.value()) OutgoingChat.send("/ac $text")
        diagnostics.event("SHARE mob=$mob")
    }

    fun render(context: LevelRenderContext) {
        if (!isEnabled() || targets.isEmpty()) return
        WaypointRenderer.draw(context, targets, MAX_DISTANCE, 0, 0f, true)
    }

    fun renderHud(graphics: GuiGraphicsExtractor) {
        if (!isEnabled() || targets.isEmpty()) return
        WaypointRenderer.drawLabels(graphics, targets, MAX_DISTANCE, true, LABEL_SCALE)
    }

    companion object {
        private const val AUTOMATIC = "Automatic"
        private const val ON_KEY = "On Key"

        /** SkyHanni's life of a shared waypoint; the despawn line counts it down, it is not a server value. */
        private const val WINDOW_MS = 75_000L
        private const val SHARE_GAP_MS = 5_000L
        private const val KEY_RANGE = 40.0
        private const val MATCH_SQ = 15.0 * 15.0
        private const val MAX_RECEIVED = 16
        private const val TITLE_TICKS = 60
        private const val MAX_DISTANCE = 600.0
        private const val LABEL_SCALE = 1.2f
        private const val WAYPOINT_ALPHA = 0.4f
        private const val OPAQUE = 0xFF shl 24

        @JvmField
        val INSTANCE = DianaMobSharingModule(ModuleSettingsSpec.of("Diana Mob Sharing"))
    }
}
