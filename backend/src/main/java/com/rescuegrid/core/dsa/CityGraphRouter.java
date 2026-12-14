package com.rescuegrid.core.dsa;

import com.rescuegrid.core.os.StampedLockGuard;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * Weighted directed adjacency-list city road graph running A* (Haversine optimistic time heuristic)
 * and Dijkstra side-by-side with exact explored-node counts and microsecond latency tracking.
 */
public class CityGraphRouter {

    public record GraphNode(long id, String name, double lat, double lng) {
    }

    public static final class GraphEdge {
        private final long id;
        private final long fromNodeId;
        private final long toNodeId;
        private final String streetName;
        private final double distanceMeters;
        private final double travelTimeSec;
        private volatile boolean blocked;

        public GraphEdge(long id, long fromNodeId, long toNodeId, String streetName,
                         double distanceMeters, double travelTimeSec, boolean blocked) {
            this.id = id;
            this.fromNodeId = fromNodeId;
            this.toNodeId = toNodeId;
            this.streetName = streetName;
            this.distanceMeters = distanceMeters;
            this.travelTimeSec = travelTimeSec;
            this.blocked = blocked;
        }

        public long id() { return id; }
        public long fromNodeId() { return fromNodeId; }
        public long toNodeId() { return toNodeId; }
        public String streetName() { return streetName; }
        public double distanceMeters() { return distanceMeters; }
        public double travelTimeSec() { return travelTimeSec; }
        public boolean blocked() { return blocked; }
        public void setBlocked(boolean blocked) { this.blocked = blocked; }
    }

    public record RoutePoint(long nodeId, double lat, double lng, String name) {
    }

    public record RouteResult(
            String algorithm,
            boolean reachable,
            List<RoutePoint> path,
            List<Long> exploredNodeIds,
            int exploredNodesCount,
            double distanceMeters,
            double durationSeconds,
            long runtimeMicros
    ) {
    }

    public record RouteComparison(
            RouteResult astar,
            RouteResult dijkstra
    ) {
    }

    private static final double MAX_EMERGENCY_SPEED_MPS = 28.0; // ~100 km/h admissible lower bound

    private final StampedLockGuard lockGuard = new StampedLockGuard();
    private final Map<Long, GraphNode> nodes = new HashMap<>();
    private final Map<Long, List<GraphEdge>> adjacency = new HashMap<>();
    private final Map<Long, GraphEdge> edgesById = new HashMap<>();

    private final LongAdder routesComputed = new LongAdder();
    private final AtomicLong lastAstarDurationUs = new AtomicLong(0);
    private final AtomicLong lastDijkstraDurationUs = new AtomicLong(0);
    private final AtomicLong lastAstarExplored = new AtomicLong(0);
    private final AtomicLong lastDijkstraExplored = new AtomicLong(0);

    public void rebuild(List<GraphNode> newNodes, List<GraphEdge> newEdges) {
        lockGuard.write(() -> {
            nodes.clear();
            adjacency.clear();
            edgesById.clear();
            for (GraphNode n : newNodes) {
                nodes.put(n.id(), n);
                adjacency.put(n.id(), new ArrayList<>());
            }
            for (GraphEdge e : newEdges) {
                edgesById.put(e.id(), e);
                adjacency.computeIfAbsent(e.fromNodeId(), k -> new ArrayList<>()).add(e);
            }
        });
    }

    public boolean setEdgeBlocked(long edgeId, boolean blocked) {
        return lockGuard.writeGet(() -> {
            GraphEdge edge = edgesById.get(edgeId);
            if (edge == null) {
                return false;
            }
            edge.setBlocked(blocked);
            return true;
        });
    }

    public GraphNode findNearestNode(double lat, double lng) {
        return lockGuard.readOptimistic(() -> {
            GraphNode best = null;
            double bestDist = Double.POSITIVE_INFINITY;
            for (GraphNode n : nodes.values()) {
                List<GraphEdge> out = adjacency.get(n.id());
                if (out == null || out.isEmpty()) {
                    continue;
                }
                double d = GeoUtils.haversineMeters(lat, lng, n.lat(), n.lng());
                if (d < bestDist) {
                    bestDist = d;
                    best = n;
                }
            }
            if (best == null) {
                for (GraphNode n : nodes.values()) {
                    double d = GeoUtils.haversineMeters(lat, lng, n.lat(), n.lng());
                    if (d < bestDist) {
                        bestDist = d;
                        best = n;
                    }
                }
            }
            return best;
        });
    }

    public RouteResult routeAStar(long fromNodeId, long toNodeId) {
        routesComputed.increment();
        RouteResult res = lockGuard.readOptimistic(() -> runShortestPath(fromNodeId, toNodeId, true));
        lastAstarDurationUs.set(res.runtimeMicros());
        lastAstarExplored.set(res.exploredNodesCount());
        return res;
    }

    public RouteResult routeDijkstra(long fromNodeId, long toNodeId) {
        RouteResult res = lockGuard.readOptimistic(() -> runShortestPath(fromNodeId, toNodeId, false));
        lastDijkstraDurationUs.set(res.runtimeMicros());
        lastDijkstraExplored.set(res.exploredNodesCount());
        return res;
    }

    public RouteComparison compareAStarVsDijkstra(long fromNodeId, long toNodeId) {
        routesComputed.increment();
        return lockGuard.readOptimistic(() -> {
            RouteResult astar = runShortestPath(fromNodeId, toNodeId, true);
            RouteResult dijkstra = runShortestPath(fromNodeId, toNodeId, false);
            lastAstarDurationUs.set(astar.runtimeMicros());
            lastAstarExplored.set(astar.exploredNodesCount());
            lastDijkstraDurationUs.set(dijkstra.runtimeMicros());
            lastDijkstraExplored.set(dijkstra.exploredNodesCount());
            return new RouteComparison(astar, dijkstra);
        });
    }

    private RouteResult runShortestPath(long startId, long goalId, boolean useAStar) {
        long t0 = System.nanoTime();
        String alg = useAStar ? "A_STAR" : "DIJKSTRA";
        GraphNode start = nodes.get(startId);
        GraphNode goal = nodes.get(goalId);
        if (start == null || goal == null) {
            return new RouteResult(alg, false, List.of(), List.of(), 0, 0, 0, (System.nanoTime() - t0) / 1000);
        }
        if (startId == goalId) {
            List<RoutePoint> p = List.of(new RoutePoint(start.id(), start.lat(), start.lng(), start.name()));
            return new RouteResult(alg, true, p, List.of(startId), 1, 0, 0, Math.max(1, (System.nanoTime() - t0) / 1000));
        }

        Map<Long, Double> gScore = new HashMap<>();
        Map<Long, Double> distMeters = new HashMap<>();
        Map<Long, Long> cameFrom = new HashMap<>();
        Set<Long> closed = new HashSet<>();
        List<Long> exploredOrder = new ArrayList<>();

        PriorityQueue<SearchState> open = new PriorityQueue<>(Comparator.comparingDouble(s -> s.fScore));
        gScore.put(startId, 0.0);
        distMeters.put(startId, 0.0);
        double h0 = useAStar ? heuristicSec(start, goal) : 0.0;
        open.add(new SearchState(startId, 0.0, h0));

        while (!open.isEmpty()) {
            SearchState curr = open.poll();
            if (!closed.add(curr.nodeId)) {
                continue;
            }
            exploredOrder.add(curr.nodeId);
            if (curr.nodeId == goalId) {
                List<RoutePoint> path = reconstructPath(cameFrom, goalId);
                long micros = Math.max(1L, (System.nanoTime() - t0) / 1000L);
                return new RouteResult(
                        alg,
                        true,
                        path,
                        exploredOrder,
                        exploredOrder.size(),
                        distMeters.getOrDefault(goalId, 0.0),
                        gScore.getOrDefault(goalId, 0.0),
                        micros
                );
            }

            List<GraphEdge> edges = adjacency.getOrDefault(curr.nodeId, List.of());
            for (GraphEdge edge : edges) {
                if (edge.blocked() || closed.contains(edge.toNodeId())) {
                    continue;
                }
                GraphNode nextNode = nodes.get(edge.toNodeId());
                if (nextNode == null) {
                    continue;
                }
                double tentativeG = curr.gScore + edge.travelTimeSec();
                if (tentativeG < gScore.getOrDefault(edge.toNodeId(), Double.POSITIVE_INFINITY)) {
                    cameFrom.put(edge.toNodeId(), curr.nodeId);
                    gScore.put(edge.toNodeId(), tentativeG);
                    distMeters.put(edge.toNodeId(), distMeters.getOrDefault(curr.nodeId, 0.0) + edge.distanceMeters());
                    double h = useAStar ? heuristicSec(nextNode, goal) : 0.0;
                    open.add(new SearchState(edge.toNodeId(), tentativeG, tentativeG + h));
                }
            }
        }

        long micros = Math.max(1L, (System.nanoTime() - t0) / 1000L);
        return new RouteResult(alg, false, List.of(), exploredOrder, exploredOrder.size(), 0, 0, micros);
    }

    private List<RoutePoint> reconstructPath(Map<Long, Long> cameFrom, long goalId) {
        List<RoutePoint> path = new ArrayList<>();
        Long curr = goalId;
        while (curr != null) {
            GraphNode n = nodes.get(curr);
            if (n != null) {
                path.add(new RoutePoint(n.id(), n.lat(), n.lng(), n.name()));
            }
            curr = cameFrom.get(curr);
        }
        Collections.reverse(path);
        return path;
    }

    private static double heuristicSec(GraphNode from, GraphNode to) {
        return GeoUtils.haversineMeters(from.lat(), from.lng(), to.lat(), to.lng()) / MAX_EMERGENCY_SPEED_MPS;
    }

    private record SearchState(long nodeId, double gScore, double fScore) {
    }

    public StampedLockGuard getLockGuard() {
        return lockGuard;
    }

    public int getNodeCount() {
        return lockGuard.readOptimistic(nodes::size);
    }

    public int getEdgeCount() {
        return lockGuard.readOptimistic(edgesById::size);
    }

    public long getRoutesComputed() {
        return routesComputed.sum();
    }

    public long getLastAstarDurationUs() {
        return lastAstarDurationUs.get();
    }

    public long getLastDijkstraDurationUs() {
        return lastDijkstraDurationUs.get();
    }

    public long getLastAstarExplored() {
        return lastAstarExplored.get();
    }

    public long getLastDijkstraExplored() {
        return lastDijkstraExplored.get();
    }
}
