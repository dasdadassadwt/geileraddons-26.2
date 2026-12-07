package geiler.addons.client.module.impl

import geiler.addons.client.gui.SoundPickerScreen
import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.Category
import geiler.addons.client.module.Module
import geiler.addons.client.module.ModuleAction
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.Setting
import geiler.addons.client.module.SettingGroup
import geiler.addons.client.module.TextSetting
import net.minecraft.client.Minecraft

/**
 * Sound Hider: a flat list of sound ids, each with a volume (0–200%) or a full mute. Muted sounds are dropped at
 * `SoundEngine.play`; the rest are scaled in `SoundEngine.calculateVolume`. Recently played ids feed the picker.
 * The list persists in the hidden [entries] text; each row's controls write back to it (like Aliases).
 */
class SoundHiderModule private constructor() : Module(
    "Sound Hider",
    "Mutes or changes the volume of the sounds you pick. Add Sound opens a searchable list with recent sounds on top.",
    Category.MISCELLANEOUS,
    false,
    entries,
    addSound,
) {
    private val diagnostics = moduleDiagnostics(Category.MISCELLANEOUS, 8, 100L, 200)
    val recent = SoundHiderRules.Recent(RECENT_SIZE)
    private var cacheText: String? = null
    private var cache: List<SoundHiderRules.Entry> = emptyList()
    private val rows = LinkedHashMap<String, Row>()
    private var muted = 0L
    private var scaled = 0L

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
        mc.gui.setScreen(SoundPickerScreen(mc.gui.screen(), recent.list(), list().map { it.id }.toSet()) { add(it) })
    }

    override fun onEnable() {
        muted = 0L; scaled = 0L
        diagnostics.enable("entries=${list().size}")
    }

    override fun onDisable() {
        diagnostics.event("COUNTS muted=$muted scaled=$scaled")
        diagnostics.disable()
    }

    fun tick() {
        if (!isEnabled()) return
        diagnostics.advance()
        syncRows()
        diagnostics.status { "entries=${list().size} muted=$muted scaled=$scaled recent=${recent.list().size} suppressedEvents=$it" }
    }

    /** `SoundEngine.play` HEAD (client thread): remembers the id for the picker even while off; true = drop it. */
    fun onPlay(soundId: String): Boolean {
        recent.add(soundId)
        if (!isEnabled() || !SoundHiderRules.isMuted(list(), soundId)) return false
        muted++
        diagnostics.event("MUTE sound=$soundId")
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
        private val entries = TextSetting("Sounds", "Sounds", "", 8192)
        private val addSound = ModuleAction("Add Sound", "Open the sound list (recent sounds on top) and click one to add it.",
            Runnable { INSTANCE.openPicker() })

        @JvmField
        val INSTANCE = SoundHiderModule()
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
