package geiler.addons.client.module.impl

import geiler.addons.client.gui.SoundPickerScreen
import geiler.addons.client.location.HypixelModApi
import geiler.addons.client.location.Island
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleAction
import geiler.addons.client.module.ModuleSettingsSpec
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.Setting
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.module.TextSetting
import net.minecraft.client.Minecraft
import java.util.EnumMap

/**
 * Sound Hider: a flat list of sound ids, each with a volume (0–200%) or a full mute. Muted sounds are dropped at
 * `SoundEngine.play`; the rest are scaled in `SoundEngine.calculateVolume`. Recently played ids feed the picker.
 * The list persists in the hidden [entries] text; each row's controls write back to it (like Aliases).
 * Two built-in mutes sit beside the list: the pest vacuum's right-click sound (Garden only) and the enderman sounds you
 * pick on the islands you pick. The enderman mute is dropped at `SoundEngine.play` with the list's mutes; the vacuum sound at `handleSoundEvent`.
 * Mute Bugged Spade drops, in the Hub, the music the spade sometimes starts (SkyHanni's and SBO's rule, behavior only).
 */
class SoundHiderModule private constructor(
    private val spec: ModuleSettingsSpec.Spec,
    private val islands: Map<Island, BooleanSetting>,
) : Module(
    "Sound Hider",
    "Mutes or changes the volume of the sounds you pick, plus built-in mutes for the pest vacuum, enderman sounds and the bugged Diana spade music. Add Sound opens a searchable list with recent sounds on top.",
    Category.MISCELLANEOUS,
    false,
    *(listOf<Setting>(entries, addSound) + spec.settings + islands.values).toTypedArray<Setting>(),
) {
    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 100L, 200)
    val recent = SoundHiderRules.Recent(RECENT_SIZE)
    private var cacheText: String? = null
    private var cache: List<SoundHiderRules.Entry> = emptyList()
    private val rows = LinkedHashMap<String, Row>()
    private var muted = 0L
    private var scaled = 0L
    private var vacuumMuted = 0L

    /** Mute Vacuum: the pest vacuum's right-click sound in the Garden. */
    val vacuum = spec.toggle("vacuum")
    val enderman = spec.toggle("enderman")
    val buggedSpade = spec.toggle("buggedSpade")
    private var spadeMuted = 0L
    private val endermanSounds: Map<String, BooleanSetting> =
        ENDERMAN_KEYS.associate { "minecraft:entity.enderman.$it" to spec.toggle(it) }

    private inner class Row(entry: SoundHiderRules.Entry) {
        val mute = BooleanSetting("Mute", entry.muted)
        val volume = NumberSetting("Volume (%)", 0f, SoundHiderRules.MAX_VOLUME.toFloat(), entry.volume.toFloat(), true)
        val remove = ModuleAction("Remove Sound", "Take this sound off the list.", Runnable { remove(entry.id) })
    }

    fun list(): List<SoundHiderRules.Entry> {
        val text = entries.value()
        if (text != cacheText) {
            cacheText = text
            cache = SoundHiderRules.parse(text)
        }
        return cache
    }

    private fun save(list: List<SoundHiderRules.Entry>, why: String) {
        entries.setValue(SoundHiderRules.encode(list))
        diagnostics.event("$why entries=${list.size}")
    }

    override fun groups(): List<SettingGroup> {
        syncRows()
        val children = list().map { entry ->
            val row = rows.getOrPut(entry.id) { Row(entry) }
            SettingGroup("${entry.id.removePrefix("minecraft:")} • ${if (entry.muted) "muted" else "${entry.volume}%"}",
                null, true, listOf(row.mute, row.volume, row.remove), emptyList(), false, "sound:${entry.id}")
        }
        return listOf(
            spec.groups[0],
            spec.groups[1].containing(SettingGroup.folded("Islands", *islands.values.toTypedArray<Setting>())),
            spec.groups[2],
            SettingGroup("Add", addSound),
            SettingGroup("Sounds • ${children.size}", null, false, emptyList<Setting>(), children, false, "sound-list"),
        )
    }

    /** Writes row edits back to the list so they persist without a Save button. */
    private fun syncRows() {
        val list = list()
        var changed = false
        val next = list.map { entry ->
            val row = rows[entry.id] ?: return@map entry
            val edited = entry.copy(muted = row.mute.value(), volume = row.volume.intValue())
            if (edited != entry) changed = true
            edited
        }
        if (changed) save(next, "EDIT")
        rows.keys.retainAll(next.map { it.id }.toSet())
    }

    private fun add(id: String) {
        syncRows()
        val list = list()
        if (list.none { it.id == id } && list.size < SoundHiderRules.MAX_ENTRIES) save(list + SoundHiderRules.Entry(id, 100, true), "ADD")
    }

    private fun remove(id: String) {
        rows.remove(id)
        save(list().filter { it.id != id }, "REMOVE")
    }

    private fun openPicker() {
        val mc = Minecraft.getInstance()
        mc.gui.setScreen(SoundPickerScreen(mc.gui.screen(), "Add Sound", recent.list(), list().map { it.id }.toSet()) { add(it) })
    }

    override fun onEnable() {
        muted = 0L; scaled = 0L
        diagnostics.enable("entries=${list().size} vacuum=${vacuum.value()} enderman=${enderman.value()}")
    }

    override fun onDisable() {
        diagnostics.event("COUNTS muted=$muted scaled=$scaled")
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        syncRows()
        diagnostics.status {
            "entries=${list().size} vacuum=${vacuum.value()} enderman=${enabledEndermanSounds()} islandsOff=${islandsOff()} " +
                "buggedSpade=${buggedSpade.value()} spadeMuted=$spadeMuted island=${HypixelModApi.currentIsland()} muted=$muted scaled=$scaled recent=${recent.list().size} suppressedEvents=$it"
        }
    }

    fun endermanToggle(soundId: String): BooleanSetting? = endermanSounds[soundId]

    fun islandToggle(island: Island): BooleanSetting? = islands[island]

    /** Islands without a switch (unknown, or not on Hypixel) count as allowed. */
    fun islandAllowed(island: Island): Boolean = islands[island]?.value() ?: true

    fun shouldMuteEnderman(soundId: String, island: Island): Boolean =
        isEnabled() && enderman.value() && endermanSounds[soundId]?.value() == true && islandAllowed(island)

    /** `ClientPacketListener.handleSoundEvent` (client thread): true drops the vacuum's right-click sound in the Garden. */
    fun onPacketSound(soundId: String): Boolean {
        if (!isEnabled() || !vacuum.value() || !HypixelModApi.onGarden() || soundId != VACUUM_SOUND) return false
        if (++vacuumMuted % 50 == 1L) diagnostics.event("MUTE vacuum count=$vacuumMuted")
        return true
    }

    private fun enabledEndermanSounds(): String =
        endermanSounds.filterValues { it.value() }.keys.joinToString(",") { it.substringAfterLast('.') }

    private fun islandsOff(): String = islands.filterValues { !it.value() }.keys.joinToString(",")

    /** `SoundEngine.play` HEAD (client thread): remembers the id for the picker even while off; true = drop it. */
    fun onPlay(soundId: String): Boolean {
        // Custom sounds are the player's own files: never offered for muting.
        if (soundId != geiler.addons.client.utility.CustomSoundPlayback.INSTANCE_ID) recent.add(soundId)
        if (!isEnabled()) return false
        if (soundId in endermanSounds && shouldMuteEnderman(soundId, HypixelModApi.currentIsland())) {
            muted++
            diagnostics.event("MUTE enderman sound=$soundId")
            return true
        }
        if (!SoundHiderRules.isMuted(list(), soundId)) return false
        muted++
        diagnostics.event("MUTE sound=$soundId")
        return true
    }

    /** `SoundEngine.play` after the sound is resolved (client thread): true drops the bugged spade's music in the Hub. */
    fun onResolvedPlay(soundId: String, pitch: Float, relative: Boolean): Boolean {
        if (!isEnabled() || !buggedSpade.value() || !SoundHiderRules.buggedSpadeMusic(soundId, pitch, relative)) return false
        if (HypixelModApi.currentIsland() != Island.HUB) return false
        if (++spadeMuted % 20 == 1L) diagnostics.event("MUTE buggedSpade sound=$soundId pitch=$pitch relative=$relative count=$spadeMuted")
        return true
    }

    /** `SoundEngine.calculateVolume` RETURN. */
    fun scale(soundId: String, volume: Float): Float {
        if (!isEnabled()) return volume
        val factor = SoundHiderRules.factor(list(), soundId)
        if (factor == 1f) return volume
        scaled++
        // shortcut: OpenAL caps per-source gain at 1.0, so "louder" only reaches full volume; upgrade by layering a second instance if asked.
        return (volume * factor).coerceIn(0f, 1f)
    }

    companion object {
        const val RECENT_SIZE = 20
        private const val VACUUM_SOUND = "minecraft:entity.wither.shoot"
        private val ENDERMAN_KEYS = listOf("ambient", "scream", "stare", "teleport", "hurt", "death")
        private val entries = TextSetting("Sounds", "Sounds", "", 8192)
        private val addSound = ModuleAction("Add Sound", "Open the sound list (recent sounds on top) and click one to add it.",
            Runnable { INSTANCE.openPicker() })

        @JvmField
        val INSTANCE = SoundHiderModule(
            ModuleSettingsSpec.of("Sound Hider"),
            EnumMap<Island, BooleanSetting>(Island::class.java).apply {
                for (island in Island.values()) {
                    if (island.selectable()) put(island, BooleanSetting("Enderman Island ${island.label()}", island.label(), true))
                }
            },
        )
    }
}

/** Sound Hider's entry list format and volume rule, without Minecraft types. Text form: `id|volume|muted,...`. */
object SoundHiderRules {
    const val MAX_VOLUME = 200
    const val MAX_ENTRIES = 200

    data class Entry(val id: String, val volume: Int, val muted: Boolean)

    @JvmStatic
    fun parse(text: String?): List<Entry> {
        val out = LinkedHashMap<String, Entry>()
        for (part in text.orEmpty().split(',')) {
            val fields = part.trim().split('|')
            if (fields.size != 3 || fields[0].isBlank()) continue
            val volume = fields[1].toIntOrNull() ?: continue
            if (out.size < MAX_ENTRIES) out.putIfAbsent(fields[0], Entry(fields[0], volume.coerceIn(0, MAX_VOLUME), fields[2] == "1"))
        }
        return out.values.toList()
    }

    @JvmStatic
    fun encode(list: List<Entry>): String = list.joinToString(",") { "${it.id}|${it.volume}|${if (it.muted) 1 else 0}" }

    @JvmStatic
    fun isMuted(list: List<Entry>, id: String): Boolean = list.any { it.id == id && (it.muted || it.volume == 0) }

    /**
     * The spade's bugged music: a `music.` sound that is not the client's own background music, which plays relative to
     * the listener at pitch 1. Music discs (`music_disc.`) are kept.
     */
    @JvmStatic
    fun buggedSpadeMusic(id: String, pitch: Float, relative: Boolean): Boolean =
        id.startsWith("minecraft:music.") && (!relative || pitch != 1f)

    @JvmStatic
    fun factor(list: List<Entry>, id: String): Float {
        val entry = list.firstOrNull { it.id == id } ?: return 1f
        return if (entry.muted) 0f else entry.volume / 100f
    }

    /** Last [size] distinct ids, newest first. */
    class Recent(private val size: Int) {
        private val ids = ArrayDeque<String>()

        fun add(id: String) {
            if (ids.firstOrNull() == id) return
            ids.remove(id)
            ids.addFirst(id)
            while (ids.size > size) ids.removeLast()
        }

        fun list(): List<String> = ids.toList()
    }
}
