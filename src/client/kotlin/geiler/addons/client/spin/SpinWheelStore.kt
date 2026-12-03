package geiler.addons.client.spin

import geiler.addons.client.utility.ClientJsonFile
import geiler.addons.client.utility.ModPaths
import java.nio.file.Path

/** The saved wheel in `config/geileraddons/spin-wheel.json`. */
object SpinWheelStore {
    class Data {
        @JvmField var style: String = "Pastel"
        @JvmField var entries: MutableList<SpinEntry> = ArrayList()
    }

    private var cached: Data? = null
    private var loadFailed = false

    private fun path(): Path = ModPaths.dir().resolve("spin-wheel.json")

    /** Client thread. Saved values are repaired: Gson can leave fields null or out of range. */
    fun load(): Data = cached ?: run {
        val result = ClientJsonFile.readResult(path(), Data::class.java)
        loadFailed = result.exists && !result.valid()
        (result.value ?: Data()).also { data ->
            @Suppress("SENSELESS_COMPARISON", "UNNECESSARY_SAFE_CALL", "USELESS_ELVIS")
            data.entries = (data.entries ?: ArrayList()).asSequence()
                .filter { it != null && it.name != null }
                .take(SpinWheelRules.MAX_ENTRIES)
                .onEach { it.name = it.name.take(SpinWheelRules.MAX_NAME) }
                .toMutableList()
            if (data.style != "Click GUI") data.style = "Pastel"
            SpinWheelRules.normalize(data.entries)
            cached = data
        }
    }

    fun save(data: Data) {
        if (loadFailed) return
        ClientJsonFile.writeAsync(path(), ClientJsonFile.GSON.toJson(data))
    }
}
