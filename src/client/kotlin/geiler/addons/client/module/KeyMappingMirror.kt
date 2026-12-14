package geiler.addons.client.module

import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.KeyMapping
import net.minecraft.client.Minecraft

/**
 * Shows a vanilla [KeyMapping] as an inline key-capture row on the module page and keeps both in sync:
 * capturing a key rebinds the mapping, and a rebind from Controls updates the row. The row is not
 * persisted; the mapping's own options.txt entry stays the source of truth.
 */
class KeyMappingMirror @JvmOverloads constructor(
    private val mapping: KeyMapping,
    label: String,
    private val persist: Runnable = Runnable { saveOptions() },
) {
    val setting = TextSetting(label, label, mapping.saveString(), 48, true)
    private var lastMapping = mapping.saveString()

    /** Call once per client tick or settings layout; a no-op unless one side changed. */
    fun sync() {
        val now = mapping.saveString()
        if (now != lastMapping) {
            lastMapping = now
            setting.setValue(now)
        } else if (setting.value() != now) {
            mapping.setKey(InputConstants.getKey(setting.value()))
            KeyMapping.resetMapping()
            lastMapping = mapping.saveString()
            setting.setValue(lastMapping)
            persist.run()
        }
    }

    private companion object {
        /** Without this the rebind lives only in memory and the key resets on restart. */
        fun saveOptions() {
            val client: Minecraft? = Minecraft.getInstance()
            client?.options?.save()
        }
    }
}
