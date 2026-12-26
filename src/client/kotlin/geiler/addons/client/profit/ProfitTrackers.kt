package geiler.addons.client.profit

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import geiler.addons.client.module.impl.CollectionTrackerModule
import geiler.addons.client.module.impl.DianaProfitModule
import geiler.addons.client.module.impl.DragonProfitModule
import geiler.addons.client.module.impl.DungeonProfitModule
import geiler.addons.client.module.impl.ExperimentProfitModule
import geiler.addons.client.module.impl.FishingProfitModule
import geiler.addons.client.module.impl.GhostProfitModule
import geiler.addons.client.module.impl.HuntingProfitTrackerModule
import geiler.addons.client.module.impl.MiningProfitModule
import geiler.addons.client.module.impl.PestTrackerModule
import geiler.addons.client.module.impl.PriceDisplayModule
import geiler.addons.client.module.impl.SlayerProfitTrackerModule
import geiler.addons.client.module.impl.TreeTrackerModule
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource

/** Every profit tracker, and what they share per tick. */
object ProfitTrackers {
    val all: List<ProfitTrackerModule> by lazy {
        listOf(
            HuntingProfitTrackerModule.INSTANCE, SlayerProfitTrackerModule.INSTANCE, TreeTrackerModule.INSTANCE,
            PestTrackerModule.INSTANCE, FishingProfitModule, MiningProfitModule, DianaProfitModule, GhostProfitModule,
            DragonProfitModule, ExperimentProfitModule, DungeonProfitModule.INSTANCE,
        )
    }

    fun init() {
        all.forEach(ItemGainFeed::add)
        ItemGainFeed.add(CollectionTrackerModule.INSTANCE)
    }

    /** After the modules' own ticks: asks for prices while any panel shows. */
    fun demandPrices() {
        val now = System.currentTimeMillis()
        PriceDisplayModule.INSTANCE.setDemand(PriceDisplayModule.Demand.PROFIT, all.any { it.shown(now) } || CollectionTrackerModule.INSTANCE.anyShown(now))
    }

    fun persist() = all.forEach { it.persistNow() }

    /**
     * `/ga profit <tracker> reset` starts a new session; `... reset total` clears that tracker's all-time total.
     * `/ga diana events` opens the past Diana events.
     */
    fun appendTo(root: LiteralArgumentBuilder<FabricClientCommandSource>) {
        val profit = ClientCommands.literal("profit")
        for (module in all) profit.then(resetCommand(module.key, module))
        root.then(profit)
        // The two commands the replaced trackers had.
        root.then(resetCommand("huntprofit", HuntingProfitTrackerModule.INSTANCE))
        root.then(resetCommand("slayerprofit", SlayerProfitTrackerModule.INSTANCE))
        // Its own `diana` literal: Brigadier merges it with other `/ga diana ...` subcommands.
        root.then(ClientCommands.literal("diana").then(ClientCommands.literal("events").executes { DianaProfitModule.openEvents() }))
    }

    private fun resetCommand(name: String, module: ProfitTrackerModule) = ClientCommands.literal(name).then(
        ClientCommands.literal("reset").executes { module.reset() }
            .then(ClientCommands.literal("total").executes { module.resetTotal() }),
    )
}
