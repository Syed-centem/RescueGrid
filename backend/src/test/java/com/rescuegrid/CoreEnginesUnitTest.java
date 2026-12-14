package com.rescuegrid;

import com.rescuegrid.core.dsa.AmbulanceQuadTree;
import com.rescuegrid.core.dsa.AmbulanceQuadTree.AmbulancePoint;
import com.rescuegrid.core.dsa.CityGraphRouter;
import com.rescuegrid.core.dsa.CityGraphRouter.GraphEdge;
import com.rescuegrid.core.dsa.CityGraphRouter.GraphNode;
import com.rescuegrid.core.dsa.DuplicateIncidentBloomFilter;
import com.rescuegrid.core.dsa.EmergencyDispatchHeap;
import com.rescuegrid.core.dsa.LocationSearchTrie;
import com.rescuegrid.core.os.MappedWalLogger;
import com.rescuegrid.core.os.TelemetryRingBuffer;
import com.rescuegrid.core.os.TelemetryRingBuffer.EventKind;
import com.rescuegrid.core.os.TelemetryRingBuffer.TelemetryItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CoreEnginesUnitTest {

    @Test
    void quadTreeFiltersAvailabilityAndCapability() {
        AmbulanceQuadTree qt = new AmbulanceQuadTree();
        qt.rebuild(List.of(
                new AmbulancePoint(1, "BLS-1", "BLS", "AVAILABLE", 37.775, -122.419, 0, 1),
                new AmbulancePoint(2, "CARDIAC-BUSY", "CARDIAC", "DISPATCHED", 37.7751, -122.4191, 40, 1),
                new AmbulancePoint(3, "CARDIAC-FAR", "CARDIAC", "AVAILABLE", 37.760, -122.405, 0, 1),
                new AmbulancePoint(4, "ALS-NEAR", "ALS", "AVAILABLE", 37.774, -122.418, 0, 1)
        ));

        var cardiacHits = qt.findNearestAvailable(37.775, -122.419, "CARDIAC", 2);
        assertEquals(1, cardiacHits.size());
        assertEquals(3L, cardiacHits.get(0).ambulance().ambulanceId());

        var alsHits = qt.findNearestAvailable(37.775, -122.419, "ALS", 2);
        assertEquals(2, alsHits.size());
        assertEquals(4L, alsHits.get(0).ambulance().ambulanceId());
    }

    @Test
    void cityGraphRouterAStarVsDijkstraProducesOptimalPath() {
        CityGraphRouter router = new CityGraphRouter();
        List<GraphNode> nodes = new ArrayList<>();
        List<GraphEdge> edges = new ArrayList<>();
        // 6x6 grid of nodes to test A* pruning vs Dijkstra expansion
        long edgeId = 1;
        for (int r = 0; r < 6; r++) {
            for (int c = 0; c < 6; c++) {
                long id = r * 6L + c + 1;
                nodes.add(new GraphNode(id, "N-" + r + "-" + c, 37.75 + r * 0.005, -122.45 + c * 0.005));
            }
        }
        for (int r = 0; r < 6; r++) {
            for (int c = 0; c < 6; c++) {
                long id = r * 6L + c + 1;
                if (c + 1 < 6) {
                    long right = r * 6L + (c + 1) + 1;
                    edges.add(new GraphEdge(edgeId++, id, right, "St-" + id, 550, 44, false));
                    edges.add(new GraphEdge(edgeId++, right, id, "St-" + id, 550, 44, false));
                }
                if (r + 1 < 6) {
                    long down = (r + 1) * 6L + c + 1;
                    edges.add(new GraphEdge(edgeId++, id, down, "Ave-" + id, 550, 44, false));
                    edges.add(new GraphEdge(edgeId++, down, id, "Ave-" + id, 550, 44, false));
                }
            }
        }
        router.rebuild(nodes, edges);

        var cmp = router.compareAStarVsDijkstra(1L, 36L);
        assertTrue(cmp.astar().reachable());
        assertTrue(cmp.dijkstra().reachable());
        assertEquals(cmp.dijkstra().distanceMeters(), cmp.astar().distanceMeters(), 1.0);
        assertTrue(cmp.astar().exploredNodesCount() <= cmp.dijkstra().exploredNodesCount());
        assertTrue(cmp.astar().runtimeMicros() > 0);
    }

    @Test
    void ringBufferCoalescesGpsAbove85PercentWhileKeepingTransitions() {
        TelemetryRingBuffer ring = new TelemetryRingBuffer(16);
        // Fill 14 of 16 slots (87.5% > 85%)
        for (int i = 0; i < 14; i++) {
            assertTrue(ring.offer(new TelemetryItem(EventKind.GPS_FRAME, 1L, i + 1, 1, 37.77, -122.41, 30f, (byte) 1, 100L, "TCP")));
        }
        // Next GPS frame for ambulance 1 should coalesce
        assertTrue(ring.offer(new TelemetryItem(EventKind.GPS_FRAME, 1L, 99, 1, 37.78, -122.42, 45f, (byte) 1, 200L, "TCP")));
        assertEquals(1L, ring.getCoalescedTotal());

        // Critical transition must still enqueue into remaining slot without coalescing
        assertTrue(ring.offer(new TelemetryItem(EventKind.INCIDENT_TRANSITION, 1L, 100, 1, 37.78, -122.42, 0f, (byte) 2, 300L, "INC:1")));
        var drained = ring.drainBatch(32);
        assertTrue(drained.stream().anyMatch(x -> x.kind() == EventKind.INCIDENT_TRANSITION));
        assertTrue(drained.stream().anyMatch(x -> x.seqNo() == 99L));
    }

    @Test
    void heapBloomTrieAndWalOperateEndToEnd(@TempDir Path tempDir) throws Exception {
        EmergencyDispatchHeap heap = new EmergencyDispatchHeap();
        heap.pushOrUpdate(new EmergencyDispatchHeap.IncidentPriorityItem(1L, "RG-1", "MODERATE", 200, Instant.now()));
        heap.pushOrUpdate(new EmergencyDispatchHeap.IncidentPriorityItem(2L, "RG-2", "TRAUMA", 200, Instant.now()));
        assertEquals(2L, heap.peekTop().incidentId());
        assertTrue(heap.upgradeSeverity(1L, "CRITICAL_CARDIAC", 120));
        assertEquals(1L, heap.peekTop().incidentId());

        DuplicateIncidentBloomFilter bloom = new DuplicateIncidentBloomFilter();
        assertFalse(bloom.checkAndRecord(37.7750, -122.4190, "TRAUMA"));
        assertTrue(bloom.checkAndRecord(37.7751, -122.4191, "TRAUMA"));

        LocationSearchTrie trie = new LocationSearchTrie();
        trie.rebuild(List.of(
                new LocationSearchTrie.LocationEntry("Market St & Van Ness Ave", "INTERSECTION", 37.7751, -122.4193),
                new LocationSearchTrie.LocationEntry("Zuckerberg San Francisco General Hospital", "HOSPITAL", 37.7555, -122.4045)
        ));
        assertFalse(trie.search("Mrket", 5).isEmpty());

        try (MappedWalLogger wal = new MappedWalLogger(tempDir.resolve("test.wal"), 65536)) {
            long lsn1 = wal.appendBegin("DISPATCH_1");
            wal.appendCommit(lsn1, "DISPATCH_1");
            long lsn2 = wal.appendBegin("DISPATCH_UNCOMMITTED");
            var replayed = wal.replayUncommitted();
            assertEquals(1, replayed.size());
            assertEquals(lsn2, replayed.get(0).lsn());
        }
    }
}
