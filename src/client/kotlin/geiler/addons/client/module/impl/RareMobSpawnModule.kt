package geiler.addons.client.module.impl

import geiler.addons.client.chat.OutgoingChat
import geiler.addons.client.diana.DianaMobs
import geiler.addons.client.diana.KillTimes
import geiler.addons.client.entity.CocoonRules
import geiler.addons.client.entity.RareMob
import geiler.addons.client.hud.HudLine
import geiler.addons.client.hud.TextLinesPanel
import geiler.addons.client.hud.TitleAlertStack
import geiler.addons.client.location.Island
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.module.TextSetting
import geiler.addons.client.party.PartyListBackend
import geiler.addons.client.utility.ChatNotice
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.ModPaths
import net.minecraft.client.Minecraft
import net.minecraft.world.entity.Entity
import java.util.EnumMap
import java.util.Locale

/**
 * Rare Mob Spawn: a title and your own party message when you dig out a rare Diana mob, and a Kill Timer from its
 * spawn to its death with a personal best per mob (`config/geileraddons/diana-kill-times.json`).
 */
class RareMobSpawnModule private constructor(private val spec: ModuleSettingsSpec.Spec) : Module(
    "Rare Mob Spawn",
    "A title and party message when you spawn a rare Diana mob, and how long it took to kill.",
    Category.MISCELLANEOUS,
    false,
    *spec.settings.toTypedArray(),
) {
    private val titles: Map<RareMob, BooleanSetting> = perMob { spec.toggle("title$it") }
    private val messages: Map<RareMob, TextSetting> = perMob { spec.text("message$it") }
    private val killTimer = spec.toggle("killTimer")
    private val killChat = spec.toggle("killChat")
    private val killParty = spec.toggle("killParty")

    class Saved {
        @JvmField var bests: MutableMap<String, Long> = HashMap()
    }

    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 100L, 300)
    private val saved: Saved by lazy { ModPaths.fileOrNull(FILE)?.let { ClientJsonFile.read(it, Saved::class.java) } ?: Saved() }
    private val times: KillTimes by lazy { KillTimes(saved.bests) }
    private var timesUsed = false
    private val bodies = EnumMap<RareMob, Entity>(RareMob::class.java)
    private val lastDistance = EnumMap<RareMob, Float>(RareMob::class.java)

    /** A body gone at this time with this "was nearby"; finished a second later unless a cocoon line cancels it. */
    private val gone = EnumMap<RareMob, Pair<Long, Boolean>>(RareMob::class.java)

    val hud = TextLinesPanel(
        "diana_kill_timer", "Kill Timer", this, { killTimer.value() }, ::panelLines,
        listOf(HudLine("§6Minos Inquisitor §f23.4s", WHITE)),
        setOf(Island.HUB),
    )

    init {
        group(*spec.groups.toTypedArray())
    }

    private fun <T> perMob(make: (String) -> T): Map<RareMob, T> = mapOf(
        RareMob.MINOS_INQUISITOR to make("Inquisitor"),
        RareMob.KING_MINOS to make("King"),
        RareMob.MANTICORE to make("Manticore"),
        RareMob.SPHINX to make("Sphinx"),
    )

    override fun onEnable() = diagnostics.enable("killTimer=${killTimer.value()} killParty=${killParty.value()}")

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
        if (timesUsed) times.clear()
        bodies.clear()
        lastDistance.clear()
        gone.clear()
    }

    /** Game chat, plain text: your rare spawns, and cocoons (a cocooned mob hatches as a new fight). */
    fun onChat(plain: String) {
        if (!isEnabled()) return
        CocoonRules.cocoonedMob(plain)?.let { name ->
            DianaMobs.rareOf(name)?.takeIf { timesUsed }?.let { mob ->
                times.cancel(mob)
                bodies.remove(mob)
                gone.remove(mob)
                diagnostics.event("COCOON mob=$mob")
            }
            return
        }
        val mob = RareMob.ownSpawnFromChat(plain)?.takeIf { DianaMobs.rareOf(it.title) != null } ?: return
        diagnostics.event("SPAWN mob=$mob")
        if (titles.getValue(mob).value()) {
            TitleAlertStack.submit("rare_mob_spawn", "§l${mob.title.uppercase(Locale.ROOT)}!", TITLE_TICKS, OPAQUE or mob.color)
        }
        val message = stripCodes(messages.getValue(mob).value()).trim()
        if (message.isNotEmpty() && PartyListBackend.snapshot().inParty()) OutgoingChat.party(message)
        if (killTimer.value()) {
            timesUsed = true
            times.start(mob, System.currentTimeMillis())
            bodies.remove(mob)
            gone.remove(mob)
        }
    }

    fun tick() {
        if (!isEnabled() || (bodies.isEmpty() && gone.isEmpty() && !anyRunning())) return
        diagnostics.advance()
        val player = Minecraft.getInstance().player ?: return
        val now = System.currentTimeMillis()
        for ((mob, at) in times.running().entries.toList()) {
            if (now - at > GIVE_UP_MS) {
                times.cancel(mob)
                bodies.remove(mob)
                continue
            }
            if (mob in gone) continue
            val body = bodies[mob] ?: DianaMobs.sightings().firstOrNull {
                DianaMobs.rareOf(it.tag) == mob && DianaMobs.isOwn(it.body) && it.body.isAlive
            }?.body?.also { bodies[mob] = it } ?: continue
            if (body.isRemoved || !body.isAlive) {
                gone[mob] = now to ((lastDistance[mob] ?: Float.MAX_VALUE) <= NEAR)
                bodies.remove(mob)
            } else lastDistance[mob] = player.distanceTo(body)
        }
        val done = gone.entries.filter { now - it.value.first >= SETTLE_MS }
        for ((mob, value) in done) {
            gone.remove(mob)
            times.finish(mob, value.first, value.second)?.let(::report) ?: diagnostics.event("NO_TIME mob=$mob nearby=${value.second}")
        }
        diagnostics.status { "running=${times.running().keys} bodies=${bodies.keys} gone=${gone.keys} suppressedEvents=$it" }
    }

    private fun anyRunning(): Boolean = timesUsed && times.running().isNotEmpty()

    private fun report(kill: KillTimes.Kill) {
        val time = KillTimes.format(kill.ms)
        diagnostics.event("KILL mob=${kill.mob} ms=${kill.ms} best=${kill.isBest}")
        val previous = kill.previousBestMs
        if (killChat.value()) {
            val best = when {
                previous == null -> ""
                kill.isBest -> " §a(new personal best!)"
                else -> " §7(best ${KillTimes.format(previous)})"
            }
            ChatNotice.send("§e${kill.mob.title} killed in §6$time$best")
        }
        if (killParty.value() && PartyListBackend.snapshot().inParty()) OutgoingChat.party("${kill.mob.title} dead! Killed in $time")
        if (kill.isBest) ModPaths.fileOrNull(FILE)?.let { ClientJsonFile.writeAsync(it, ClientJsonFile.GSON.toJson(saved)) }
    }

    private fun panelLines(): List<HudLine> {
        if (!isEnabled() || !killTimer.value() || !anyRunning()) return emptyList()
        val now = System.currentTimeMillis()
        return times.running().map { (mob, at) -> HudLine("§6${mob.title} §f${KillTimes.format(now - at)}", WHITE) }
    }

    companion object {
        private const val FILE = "diana-kill-times.json"
        private const val TITLE_TICKS = 60
        private const val NEAR = 32f
        private const val SETTLE_MS = 1_000L
        private const val GIVE_UP_MS = 10 * 60_000L
        private const val OPAQUE = 0xFF shl 24
        private const val WHITE = 0xFFFFFFFF.toInt()
        private val CODES = Regex("(?i)&[0-9a-fk-or]")

        /** Party chat cannot carry colours: `&` codes are dropped. */
        @JvmStatic
        fun stripCodes(text: String): String = text.replace(CODES, "")

        @JvmField
        val INSTANCE = RareMobSpawnModule(ModuleSettingsSpec.of("Rare Mob Spawn"))
    }
}
