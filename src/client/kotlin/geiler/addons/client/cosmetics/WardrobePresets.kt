package geiler.addons.client.cosmetics

import geiler.addons.client.module.BooleanSetting
import geiler.addons.client.module.ChoiceSetting
import geiler.addons.client.module.ColorSetting
import geiler.addons.client.module.NumberSetting
import geiler.addons.client.module.Setting
import geiler.addons.client.module.impl.CosmeticsModule
import geiler.addons.client.utility.AtomicFiles
import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.ModPaths
import java.nio.file.Path

/** A Wardrobe preset: a name and the value of every cosmetics setting (worn styles, slot settings, body sliders). */
class WardrobePreset {
    var name = ""
    var values: MutableMap<String, String>? = null
}

/** Capturing and applying presets over plain settings, without files or Minecraft types. */
object WardrobeRules {
    const val MAX_PRESETS = 40
    const val MAX_NAME = 32

    @JvmStatic
    fun cleanName(name: String?): String = name.orEmpty().filter { it >= ' ' }.trim().take(MAX_NAME)

    @JvmStatic
    fun capture(settings: List<Setting>): MutableMap<String, String> {
        val out = LinkedHashMap<String, String>()
        for (s in settings) {
            out[s.name()] = when (s) {
                is ChoiceSetting -> s.value()
                is BooleanSetting -> s.rawValue().toString()
                is NumberSetting -> s.value().toString()
                is ColorSetting -> s.hex()
                else -> continue
            }
        }
        return out
    }

    /** Sets every setting the preset names; a style id that no longer exists or a bad value leaves that setting as is. */
    @JvmStatic
    fun apply(settings: List<Setting>, values: Map<String, String>): Int {
        var applied = 0
        for (s in settings) {
            val v = values[s.name()] ?: continue
            when (s) {
                is ChoiceSetting -> if (v in s.choices()) s.setValue(v) else continue
                is BooleanSetting -> s.setValue(v.toBooleanStrictOrNull() ?: continue)
                is NumberSetting -> s.setValue(v.toFloatOrNull()?.takeIf { it.isFinite() } ?: continue)
                is ColorSetting -> if (!s.setHex(v)) continue
                else -> continue
            }
            applied++
        }
        return applied
    }
}

/** The saved presets in `cosmetics/wardrobe.json`. Client thread only. */
object WardrobePresets {
    private class Library {
        var presets: MutableList<WardrobePreset?>? = null
    }

    private val path: Path by lazy { ModPaths.dir().resolve("cosmetics").resolve("wardrobe.json") }
    private val presets = ArrayList<WardrobePreset>()
    private var loaded = false
    private var blocked = false
    var status = "Save what you wear now as a preset"
        private set

    private fun module() = CosmeticsModule.INSTANCE

    /** Every cosmetics setting except the "show others" switch, which is not part of an outfit. */
    private fun settings(): List<Setting> =
        module().slots().flatMap { it.all() } + module().chestSetting() + module().waistSetting() + module().bellySetting()

    fun all(): List<WardrobePreset> {
        if (!loaded) {
            loaded = true
            val result = ClientJsonFile.readResult(path, Library::class.java)
            if (!result.valid()) {
                blocked = true
                status = "The preset list could not be read; it is left untouched"
                module().note("WARDROBE unreadable")
            }
            for (p in result.value?.presets.orEmpty()) {
                if (p == null || p.values == null || presets.size >= WardrobeRules.MAX_PRESETS) continue
                p.name = WardrobeRules.cleanName(p.name).ifEmpty { "Preset" }
                presets += p
            }
        }
        return presets
    }

    private fun save(): Boolean {
        if (blocked) return false
        return try {
            AtomicFiles.writeString(path, ClientJsonFile.GSON.toJson(Library().also { it.presets = ArrayList(presets) }))
            true
        } catch (e: Exception) {
            status = "Could not save the preset list"
            module().note("WARDROBE save failed=${e.javaClass.simpleName}")
            false
        }
    }

    fun saveCurrent(name: String) {
        all()
        if (blocked) return
        if (presets.size >= WardrobeRules.MAX_PRESETS) {
            status = "The preset list is full; delete one first"
            return
        }
        val clean = WardrobeRules.cleanName(name).ifEmpty { "Preset ${presets.size + 1}" }
        val preset = WardrobePreset().also { it.name = clean; it.values = WardrobeRules.capture(settings()) }
        presets += preset
        if (save()) status = "Saved $clean" else presets.remove(preset)
        module().note("WARDROBE SAVE count=${presets.size} values=${preset.values?.size}")
    }

    /** Wears [preset]; a worn Minecraft cape also changes the account's active cape, like a card click. */
    fun equip(preset: WardrobePreset) {
        val capeBefore = module().worn(CosmeticSlot.CAPE)
        val applied = WardrobeRules.apply(settings(), preset.values.orEmpty())
        MinecraftCapes.onClicked(capeBefore, module().worn(CosmeticSlot.CAPE))
        status = "Wearing ${preset.name}"
        module().note("WARDROBE EQUIP applied=$applied of=${preset.values?.size}")
    }

    fun rename(preset: WardrobePreset, name: String) {
        val clean = WardrobeRules.cleanName(name)
        if (blocked || clean.isEmpty() || clean == preset.name) return
        val before = preset.name
        preset.name = clean
        if (save()) status = "Renamed to $clean" else preset.name = before
        module().note("WARDROBE RENAME")
    }

    fun delete(preset: WardrobePreset) {
        if (blocked || !presets.remove(preset)) return
        if (!save()) presets.add(preset)
        module().note("WARDROBE DELETE count=${presets.size}")
    }
}
