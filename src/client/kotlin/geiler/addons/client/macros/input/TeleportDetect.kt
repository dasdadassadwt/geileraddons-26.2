package geiler.addons.client.macros.input

import geiler.addons.client.utility.SkyblockItems
import geiler.addons.client.macros.config.AreaKillerConfig
import geiler.addons.client.macros.module.EtherwarpSimModule
import geiler.addons.client.macros.sim.TeleportItem
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

/**
 * Finds the teleport item on the hotbar and puts its slot and reach into the configuration, so neither has to be typed in and the
 * macro knows how far one click really goes. Reads the item's data once per stack, not every tick.
 */
object TeleportDetect {
    class Found(val slot: Int, val info: TeleportItem.Info)

    private val stacks = arrayOfNulls<ItemStack>(9)
    private val infos = arrayOfNulls<TeleportItem.Info>(9)
    private var simTuners = -1

    fun find(player: LocalPlayer): Found? {
        val sim = EtherwarpSimModule.INSTANCE
        val simulated = sim.isActive()
        if (simTuners != (if (simulated) sim.tuners() else -1)) {
            simTuners = if (simulated) sim.tuners() else -1
            stacks.fill(null)
        }
        val list = ArrayList<TeleportItem.Info?>(infos.size)
        for (slot in infos.indices) {
            val stack = player.inventory.getItem(slot)
            if (stacks[slot] !== stack) {
                stacks[slot] = stack
                infos[slot] = read(stack, simulated, sim)
            }
            list.add(infos[slot])
        }
        val index = TeleportItem.best(list)
        return if (index < 0) null else Found(index, infos[index]!!)
    }

    private fun read(stack: ItemStack, simulated: Boolean, sim: EtherwarpSimModule): TeleportItem.Info? {
        if (stack.isEmpty) return null
        if (simulated && stack.`is`(Items.DIAMOND_SHOVEL)) return TeleportItem.simulated(sim.tuners())
        val tag = SkyblockItems.readTag(stack) ?: return null
        return TeleportItem.classify(SkyblockItems.skyBlockId(tag), tag.getIntOr("ethermerge", 0), tag.getIntOr("tuned_transmission", 0))
    }

    /** What the last [apply] put in the configuration, for the log line that is written when it changes. */
    private var applied: String? = null
    private const val NONE = "none"

    /** Forgets the cached hotbar stacks; a new world brings new stack objects and the same identity must not count. */
    fun clear() {
        stacks.fill(null)
        infos.fill(null)
        applied = null
    }

    /**
     * Sets the slot (1-based) and reaches in [config] from the item found, when there is one. Returns a log line when what was found
     * differs from the last time, else null.
     */
    fun apply(player: LocalPlayer, config: AreaKillerConfig): String? {
        val found = find(player)
        if (found == null) {
            // Nothing to teleport with on the hotbar: neither a hop nor a warp can be made.
            config.canInstantHop = false
            config.useEtherwarp = false
            if (applied == NONE) return null
            applied = NONE
            return "teleport item none auto=true"
        }
        config.teleportSlot = found.slot + 1
        config.canInstantHop = found.info.instant
        if (found.info.instant) config.teleportDistance = found.info.instantReach
        if (found.info.ether) config.etherRange = found.info.etherReach else config.useEtherwarp = false
        val line = "teleport item slot=${found.slot + 1} instant=${found.info.instant}/${found.info.instantReach} " +
            "ether=${found.info.ether}/${found.info.etherReach} auto=true"
        if (line == applied) return null
        applied = line
        return line
    }
}
