package geiler.addons.client.macros.command

import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import geiler.addons.client.config.ClickGuiState
import geiler.addons.client.gui.ClickGuiStyle
import geiler.addons.client.macros.module.TikiMacroModule
import geiler.addons.client.macros.tiki.TikiMacro
import geiler.addons.client.macros.tiki.TikiPairRoutes
import geiler.addons.client.macros.tiki.TikiRouteRecorder
import geiler.addons.client.macros.tiki.TikiRouteStore
import geiler.addons.client.macros.tiki.TikiRouteTrainer
import geiler.addons.client.macros.tiki.TikiTransitGraph
import geiler.addons.client.module.Category
import geiler.addons.client.module.Workspace
import geiler.addons.client.module.impl.VisualModule
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component

/**
 * `/ga tiki` client command tree: macro control (`start`, `stop`, `status`, `gui`), passive auto-recording
 * (`record start|stop|status|undo|clear`), and route inspection/cleanup (`route show|hide|info|list|use|delete-node|delete-edge|clear`).
 */
object TikiCommands {
    @JvmStatic
    fun build(): LiteralArgumentBuilder<FabricClientCommandSource> {
        val root = ClientCommands.literal("tiki")

        root.then(
            ClientCommands.literal("start").executes {
                TikiMacroModule.INSTANCE.start()
                1
            },
        )
        root.then(
            ClientCommands.literal("stop").executes {
                TikiMacro.stop("by user")
                1
            },
        )
        root.then(ClientCommands.literal("status").executes { ctx -> status(ctx) })
        root.then(
            ClientCommands.literal("gui").executes {
                val client = Minecraft.getInstance()
                client.execute {
                    ClickGuiState.setWorkspace(Workspace.MACROS)
                    ClickGuiState.setCategory(Category.HUNTING_MACRO)
                    client.gui.setScreen(ClickGuiStyle.screen(VisualModule.INSTANCE.clickGuiStyle()))
                }
                1
            },
        )

        val record = ClientCommands.literal("record")
        record.then(
            ClientCommands.literal("start")
                .executes { ctx -> startRecording(ctx, TikiMacroModule.INSTANCE.routeName()) }
                .then(
                    ClientCommands.argument("name", StringArgumentType.word())
                        .executes { ctx -> startRecording(ctx, StringArgumentType.getString(ctx, "name")) },
                ),
        )
        record.then(
            ClientCommands.literal("stop").executes { ctx ->
                ctx.source.sendFeedback(Component.literal("§6[Tiki] §f" + TikiRouteRecorder.stop()))
                1
            },
        )
        record.then(
            ClientCommands.literal("status").executes { ctx ->
                ctx.source.sendFeedback(Component.literal("§6[Tiki] §f" + TikiRouteRecorder.status()))
                1
            },
        )
        record.then(
            ClientCommands.literal("undo").executes { ctx ->
                val restored = TikiRouteStore.undo()
                if (restored == null) {
                    ctx.source.sendError(Component.literal("No recording backup available to undo."))
                    0
                } else {
                    ctx.source.sendFeedback(
                        Component.literal("§6[Tiki] §aRestored route '${restored.name}' (${restored.nodes().size} nodes, ${restored.edges().size} edges)."),
                    )
                    1
                }
            },
        )
        record.then(
            ClientCommands.literal("clear")
                .executes { ctx -> clearRoute(ctx, TikiMacroModule.INSTANCE.routeName()) }
                .then(
                    ClientCommands.argument("name", StringArgumentType.word())
                        .executes { ctx -> clearRoute(ctx, StringArgumentType.getString(ctx, "name")) },
                ),
        )
        root.then(record)

        val route = ClientCommands.literal("route")
        route.then(
            ClientCommands.literal("show")
                .executes { ctx -> showRoute(ctx, TikiMacroModule.INSTANCE.routeName()) }
                .then(
                    ClientCommands.argument("name", StringArgumentType.word())
                        .executes { ctx -> showRoute(ctx, StringArgumentType.getString(ctx, "name")) },
                ),
        )
        route.then(
            ClientCommands.literal("hide").executes { ctx ->
                TikiMacro.showRouteOverlay(null)
                ctx.source.sendFeedback(Component.literal("§6[Tiki] §fRoute overlay hidden."))
                1
            },
        )
        route.then(
            ClientCommands.literal("info")
                .executes { ctx -> routeInfo(ctx, TikiMacroModule.INSTANCE.routeName()) }
                .then(
                    ClientCommands.argument("name", StringArgumentType.word())
                        .executes { ctx -> routeInfo(ctx, StringArgumentType.getString(ctx, "name")) },
                ),
        )
        route.then(
            ClientCommands.literal("list").executes { ctx ->
                val names = TikiRouteStore.names()
                val text = if (names.isEmpty()) "No Tiki routes saved yet." else "Tiki routes: " + names.joinToString(", ")
                ctx.source.sendFeedback(Component.literal("§6[Tiki] §f$text"))
                1
            },
        )
        route.then(
            ClientCommands.literal("use").then(
                ClientCommands.argument("name", StringArgumentType.word()).executes { ctx ->
                    val raw = StringArgumentType.getString(ctx, "name")
                    val clean = TikiRouteStore.clean(raw)
                    if (clean == null) {
                        ctx.source.sendError(Component.literal("Invalid route name '$raw' (use 1-32 lowercase letters, digits, - or _)."))
                        0
                    } else {
                        TikiMacroModule.INSTANCE.setRouteName(clean)
                        ctx.source.sendFeedback(Component.literal("§6[Tiki] §aActive route set to '$clean'."))
                        1
                    }
                },
            ),
        )
        route.then(
            ClientCommands.literal("delete-node").then(
                ClientCommands.argument("id", IntegerArgumentType.integer(1)).executes { ctx ->
                    val id = IntegerArgumentType.getInteger(ctx, "id")
                    val name = TikiMacroModule.INSTANCE.routeName()
                    val graph = TikiRouteStore.get(name)
                    if (graph == null) {
                        ctx.source.sendError(Component.literal("Route '$name' not found."))
                        return@executes 0
                    }
                    TikiRouteStore.snapshotForUndo(graph)
                    if (!graph.removeNode(id)) {
                        ctx.source.sendError(Component.literal("Node #$id not found in route '$name'."))
                        0
                    } else {
                        TikiRouteStore.save(graph)
                        ctx.source.sendFeedback(Component.literal("§6[Tiki] §aDeleted node #$id from '$name'."))
                        1
                    }
                },
            ),
        )
        route.then(
            ClientCommands.literal("delete-edge").then(
                ClientCommands.argument("id", IntegerArgumentType.integer(1)).executes { ctx ->
                    val id = IntegerArgumentType.getInteger(ctx, "id")
                    val name = TikiMacroModule.INSTANCE.routeName()
                    val graph = TikiRouteStore.get(name)
                    if (graph == null) {
                        ctx.source.sendError(Component.literal("Route '$name' not found."))
                        return@executes 0
                    }
                    TikiRouteStore.snapshotForUndo(graph)
                    if (!graph.removeEdge(id)) {
                        ctx.source.sendError(Component.literal("Edge #$id not found in route '$name'."))
                        0
                    } else {
                        TikiRouteStore.save(graph)
                        ctx.source.sendFeedback(Component.literal("§6[Tiki] §aDeleted edge #$id from '$name'."))
                        1
                    }
                },
            ),
        )
        route.then(
            ClientCommands.literal("pairs")
                .executes { ctx -> routePairs(ctx, false) }
                .then(ClientCommands.literal("rebuild").executes { ctx -> routePairs(ctx, true) }),
        )
        route.then(
            ClientCommands.literal("clear")
                .executes { ctx -> clearRoute(ctx, TikiMacroModule.INSTANCE.routeName()) }
                .then(
                    ClientCommands.argument("name", StringArgumentType.word())
                        .executes { ctx -> clearRoute(ctx, StringArgumentType.getString(ctx, "name")) },
                ),
        )
        root.then(route)

        val train = ClientCommands.literal("train")
        train.then(
            ClientCommands.literal("start")
                .executes { ctx ->
                    val msg = TikiRouteTrainer.start(TikiMacroModule.INSTANCE.routeName())
                    ctx.source.sendFeedback(Component.literal("§6[Tiki] §a$msg"))
                    1
                }
                .then(
                    ClientCommands.argument("name", StringArgumentType.word()).executes { ctx ->
                        val name = StringArgumentType.getString(ctx, "name")
                        TikiRouteStore.clean(name)?.let { TikiMacroModule.INSTANCE.setRouteName(it) }
                        val msg = TikiRouteTrainer.start(name)
                        ctx.source.sendFeedback(Component.literal("§6[Tiki] §a$msg"))
                        1
                    },
                ),
        )
        train.then(
            ClientCommands.literal("skip").executes { ctx ->
                ctx.source.sendFeedback(Component.literal("§6[Tiki] §e" + TikiRouteTrainer.skip()))
                1
            },
        )
        train.then(
            ClientCommands.literal("stop").executes { ctx ->
                ctx.source.sendFeedback(Component.literal("§6[Tiki] §f" + TikiRouteTrainer.stop()))
                1
            },
        )
        train.then(
            ClientCommands.literal("restart").executes { ctx ->
                ctx.source.sendFeedback(Component.literal("§6[Tiki] §e" + TikiRouteTrainer.restartCurrentPair()))
                1
            },
        )
        val all = ClientCommands.literal("all")
            .executes { ctx -> trainAll(ctx, TikiMacroModule.INSTANCE.routeName()) }
        all.then(
            ClientCommands.literal("start")
                .executes { ctx -> trainAll(ctx, TikiMacroModule.INSTANCE.routeName()) }
                .then(
                    ClientCommands.argument("name", StringArgumentType.word())
                        .executes { ctx -> trainAll(ctx, StringArgumentType.getString(ctx, "name")) },
                ),
        )
        all.then(
            ClientCommands.literal("status").executes { ctx ->
                ctx.source.sendFeedback(Component.literal("§6[Tiki] §f" + TikiRouteTrainer.statusAll()))
                1
            },
        )
        all.then(
            ClientCommands.literal("reset").executes { ctx ->
                ctx.source.sendFeedback(Component.literal("§6[Tiki] §e" + TikiRouteTrainer.resetAll(TikiMacroModule.INSTANCE.routeName())))
                1
            },
        )
        train.then(all)
        val spawn = ClientCommands.literal("spawn")
            .executes { ctx -> trainSpawn(ctx, TikiMacroModule.INSTANCE.routeName()) }
        spawn.then(
            ClientCommands.literal("status").executes { ctx ->
                ctx.source.sendFeedback(Component.literal("§6[Tiki] §f" + TikiRouteTrainer.statusSpawn()))
                1
            },
        )
        spawn.then(
            ClientCommands.argument("name", StringArgumentType.word())
                .executes { ctx -> trainSpawn(ctx, StringArgumentType.getString(ctx, "name")) },
        )
        train.then(spawn)
        val fix = ClientCommands.literal("fix")
            .executes { ctx -> trainFix(ctx, TikiMacroModule.INSTANCE.routeName()) }
        fix.then(
            ClientCommands.literal("list").executes { ctx ->
                for (line in TikiRouteTrainer.listFix(TikiMacroModule.INSTANCE.routeName())) {
                    ctx.source.sendFeedback(Component.literal("§6[Tiki] §f$line"))
                }
                1
            },
        )
        fix.then(
            ClientCommands.literal("status").executes { ctx ->
                ctx.source.sendFeedback(Component.literal("§6[Tiki] §f" + TikiRouteTrainer.statusFix(TikiMacroModule.INSTANCE.routeName())))
                1
            },
        )
        fix.then(
            ClientCommands.argument("name", StringArgumentType.word())
                .executes { ctx -> trainFix(ctx, StringArgumentType.getString(ctx, "name")) },
        )
        train.then(fix)
        root.then(train)
        return root
    }

    private fun trainSpawn(ctx: CommandContext<FabricClientCommandSource>, name: String): Int {
        TikiRouteStore.clean(name)?.let { TikiMacroModule.INSTANCE.setRouteName(it) }
        ctx.source.sendFeedback(Component.literal("§6[Tiki] §a" + TikiRouteTrainer.startSpawn(name)))
        return 1
    }

    private fun routePairs(ctx: CommandContext<FabricClientCommandSource>, rebuild: Boolean): Int {
        val name = TikiMacroModule.INSTANCE.routeName()
        val graph = TikiRouteStore.get(name)
        if (graph == null) {
            ctx.source.sendError(Component.literal("Route '$name' not found."))
            return 0
        }
        val r = TikiPairRoutes.backfill(name, graph, rebuild)
        ctx.source.sendFeedback(
            Component.literal(
                "§6[Tiki] §fPair routes for '$name': ${r.kept} kept, ${r.derived} derived, ${r.unreachable} unreachable " +
                    "(${TikiPairRoutes.count(name)} saved)." + if (rebuild) " Rebuilt from the graph." else "",
            ),
        )
        return 1
    }

    private fun trainFix(ctx: CommandContext<FabricClientCommandSource>, name: String): Int {
        TikiRouteStore.clean(name)?.let { TikiMacroModule.INSTANCE.setRouteName(it) }
        for (line in TikiRouteTrainer.listFix(name).take(12)) ctx.source.sendFeedback(Component.literal("§6[Tiki] §f$line"))
        ctx.source.sendFeedback(Component.literal("§6[Tiki] §a" + TikiRouteTrainer.startFix(name)))
        return 1
    }

    private fun trainAll(ctx: CommandContext<FabricClientCommandSource>, name: String): Int {
        TikiRouteStore.clean(name)?.let { TikiMacroModule.INSTANCE.setRouteName(it) }
        ctx.source.sendFeedback(Component.literal("§6[Tiki] §a" + TikiRouteTrainer.startAll(name)))
        return 1
    }

    private fun startRecording(ctx: CommandContext<FabricClientCommandSource>, routeName: String): Int {
        val clean = TikiRouteStore.clean(routeName)
        if (clean == null) {
            ctx.source.sendError(Component.literal("Invalid route name '$routeName'."))
            return 0
        }
        TikiMacroModule.INSTANCE.setRouteName(clean)
        val msg = TikiRouteRecorder.start(clean)
        TikiRouteRecorder.warnIfOutsideTorrhus()
        ctx.source.sendFeedback(Component.literal("§6[Tiki] §a$msg"))
        return 1
    }

    private fun clearRoute(ctx: CommandContext<FabricClientCommandSource>, routeName: String): Int {
        val clean = TikiRouteStore.clean(routeName)
        if (clean == null || !TikiRouteStore.clear(clean)) {
            ctx.source.sendError(Component.literal("Could not clear route '$routeName'."))
            return 0
        }
        ctx.source.sendFeedback(Component.literal("§6[Tiki] §eCleared route '$clean' (use /ga tiki record undo to revert)."))
        return 1
    }

    private fun showRoute(ctx: CommandContext<FabricClientCommandSource>, routeName: String): Int {
        val clean = TikiRouteStore.clean(routeName)
        if (clean == null || TikiRouteStore.get(clean) == null) {
            ctx.source.sendError(Component.literal("Route '$routeName' does not exist yet."))
            return 0
        }
        TikiMacro.showRouteOverlay(clean)
        ctx.source.sendFeedback(Component.literal("§6[Tiki] §aShowing overlay for route '$clean'."))
        return 1
    }

    private fun routeInfo(ctx: CommandContext<FabricClientCommandSource>, routeName: String): Int {
        val clean = TikiRouteStore.clean(routeName)
        val graph = clean?.let { TikiRouteStore.get(it) }
        if (graph == null) {
            ctx.source.sendError(Component.literal("Route '$routeName' not found."))
            return 0
        }
        val nodes = graph.nodes()
        val edges = graph.edges()
        val tikiSpots = nodes.count { it.kind == TikiTransitGraph.NodeKind.TIKI_SPOT }
        val curves = edges.count { it.kind == TikiTransitGraph.EdgeKind.AOTV_CHAIN }
        val ethers = edges.count { it.kind == TikiTransitGraph.EdgeKind.ETHERWARP }
        val walks = edges.count { it.kind == TikiTransitGraph.EdgeKind.WALK }
        ctx.source.sendFeedback(
            Component.literal(
                "§6[Tiki] §fRoute '${graph.name}': ${nodes.size} nodes ($tikiSpots Tiki spots), " +
                    "${edges.size} edges ($curves AOTV curves, $ethers Etherwarps, $walks walks).",
            ),
        )
        return 1
    }

    private fun status(ctx: CommandContext<FabricClientCommandSource>): Int {
        val state = TikiMacro.hudLine() ?: "Idle"
        ctx.source.sendFeedback(
            Component.literal(
                "§6[Tiki] §fState: $state | Route: ${TikiMacroModule.INSTANCE.routeName()} | Lobby: ${TikiMacro.lobbySummary()}",
            ),
        )
        ctx.source.sendFeedback(Component.literal("§6[Tiki] §7" + TikiRouteRecorder.status()))
        return 1
    }
}
