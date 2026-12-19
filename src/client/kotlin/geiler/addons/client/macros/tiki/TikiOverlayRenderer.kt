package geiler.addons.client.macros.tiki

import geiler.addons.client.tiki.TikiLobbyState
import net.minecraft.gizmos.GizmoStyle
import net.minecraft.gizmos.Gizmos
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

/**
 * 3D Gizmos overlay helpers for [TikiMacro] (recorded route graph rendering, edge polylines, and pre-plan previews).
 */
internal object TikiOverlayRenderer {
    const val COLOR_NODE_SPAWN = 0xFFFFD24A.toInt()
    const val COLOR_NODE_JUNCTION = 0xFF60A5FA.toInt()
    const val COLOR_NODE_LIVE = 0xFF4ADE80.toInt()
    const val COLOR_NODE_EMPTY = 0xFFEF4444.toInt()
    const val COLOR_NODE_UNSEEN = 0xFF94A3B8.toInt()
    const val COLOR_NODE_CONTESTED = 0xFFFACC15.toInt()
    const val COLOR_EDGE_WALK = 0xAA38BDF8.toInt()
    const val COLOR_EDGE_ETHER = 0xCC22D3EE.toInt()
    const val COLOR_EDGE_CURVE = 0xFFE879F9.toInt()
    const val COLOR_EDGE_FALL = 0xCCFACC15.toInt()
    const val COLOR_EDGE_SIMPLE = 0xFF38BDF8.toInt()
    const val COLOR_ACTIVE_ROUTE = 0xFF84CC16.toInt()
    const val COLOR_COMBAT_TARGET = 0xFFFF3B3B.toInt()
    const val COLOR_PREPLAN_PREVIEW = 0x992DD4BF.toInt()
    const val COLOR_VERIFY_OK = 0xFF22C55E.toInt()
    const val COLOR_VERIFY_ERR = 0xFFFF4D4D.toInt()

    fun drawRecordedGraph(
        graph: TikiTransitGraph,
        lobby: TikiLobbyState,
        pPos: Vec3,
        maxRangeSq: Double,
        simpleGraph: Boolean,
    ) {
        if (simpleGraph) {
            for (line in TikiSimpleGraph.lines(graph)) {
                var prev: Vec3? = null
                for (pt in line) {
                    val cur = Vec3(pt[0], pt[1], pt[2])
                    val p0 = prev
                    if (p0 != null && (p0.distanceToSqr(pPos) <= maxRangeSq || cur.distanceToSqr(pPos) <= maxRangeSq)) {
                        Gizmos.line(p0, cur, COLOR_EDGE_SIMPLE, 2.0f).setAlwaysOnTop()
                    }
                    prev = cur
                }
            }
            return
        }

        for (node in graph.nodes()) {
            val pos = Vec3(node.x, node.y, node.z)
            if (pos.distanceToSqr(pPos) > maxRangeSq) continue
            val color = when (node.kind) {
                TikiTransitGraph.NodeKind.SPAWN -> COLOR_NODE_SPAWN
                TikiTransitGraph.NodeKind.JUNCTION -> COLOR_NODE_JUNCTION
                TikiTransitGraph.NodeKind.TIKI_SPOT -> when (lobby.statusOf(node.tikiX, node.tikiY, node.tikiZ)) {
                    TikiLobbyState.SpotStatus.LIVE -> COLOR_NODE_LIVE
                    TikiLobbyState.SpotStatus.CONTESTED -> COLOR_NODE_CONTESTED
                    TikiLobbyState.SpotStatus.UNSEEN -> COLOR_NODE_UNSEEN
                    else -> COLOR_NODE_EMPTY
                }
            }
            val box = AABB(node.x - 0.35, node.y + 0.02, node.z - 0.35, node.x + 0.35, node.y + 0.35, node.z + 0.35)
            Gizmos.cuboid(box, GizmoStyle.stroke(color, 1.75f)).setAlwaysOnTop()
        }

        for (edge in graph.edges()) {
            val from = graph.node(edge.fromId) ?: continue
            val to = graph.node(edge.toId) ?: continue
            if (edge.kind == TikiTransitGraph.EdgeKind.WALK && !TikiTransitGraph.isWalkEdgePlausible(from, to)) continue
            val start = Vec3(from.x, from.y + 0.15, from.z)
            val end = Vec3(to.x, to.y + 0.15, to.z)
            if (start.distanceToSqr(pPos) > maxRangeSq && end.distanceToSqr(pPos) > maxRangeSq) continue
            val color = edgeColor(edge.kind)
            drawEdgePath(start, end, edge.curve, color, 1.5f)
        }
    }

    fun drawPrePlanPreview(playerPos: Vec3, activeGraph: TikiTransitGraph?, prep: TikiPrePlanner.PreparedPlan) {
        val syn = prep.plan.syntheticNodes
        var prev = playerPos.add(0.0, 0.25, 0.0)
        for (edge in prep.plan.option.edges) {
            val to = syn[edge.toId] ?: activeGraph?.node(edge.toId) ?: continue
            val end = Vec3(to.x, to.y + 0.25, to.z)
            drawEdgePath(prev, end, edge.curve, COLOR_PREPLAN_PREVIEW, 2.0f)
            prev = end
        }
        val tc = prep.tikiCoord
        Gizmos.cuboid(
            AABB(tc.x.toDouble(), tc.y.toDouble(), tc.z.toDouble(), tc.x + 1.0, tc.y + 3.2, tc.z + 1.0),
            GizmoStyle.stroke(COLOR_PREPLAN_PREVIEW, 2.0f),
        ).setAlwaysOnTop()
    }

    fun drawEdgePath(start: Vec3, end: Vec3, curve: List<TikiTransitGraph.CurveSample>, color: Int, width: Float) {
        if (curve.isEmpty()) {
            Gizmos.line(start, end, color, width).setAlwaysOnTop()
            return
        }
        var prev = start
        for (sample in curve) {
            val pt = Vec3(sample.x, sample.y + 0.2, sample.z)
            Gizmos.line(prev, pt, color, width).setAlwaysOnTop()
            prev = pt
        }
        Gizmos.line(prev, end, color, width).setAlwaysOnTop()
    }

    fun edgeColor(kind: TikiTransitGraph.EdgeKind): Int = when (kind) {
        TikiTransitGraph.EdgeKind.WALK -> COLOR_EDGE_WALK
        TikiTransitGraph.EdgeKind.ETHERWARP -> COLOR_EDGE_ETHER
        TikiTransitGraph.EdgeKind.AOTV_CHAIN, TikiTransitGraph.EdgeKind.AOTV_HOP -> COLOR_EDGE_CURVE
        TikiTransitGraph.EdgeKind.FALL -> COLOR_EDGE_FALL
    }
}
