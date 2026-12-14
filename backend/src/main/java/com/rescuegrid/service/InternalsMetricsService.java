package com.rescuegrid.service;

import com.rescuegrid.core.dsa.*;
import com.rescuegrid.core.network.*;
import com.rescuegrid.core.os.CanonicalLockManager;
import com.rescuegrid.core.os.MappedWalLogger;
import com.rescuegrid.core.os.TelemetryRingBuffer;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class InternalsMetricsService {

    private final AmbulanceQuadTree quadTree;
    private final CityGraphRouter router;
    private final EmergencyDispatchHeap dispatchHeap;
    private final LocationSearchTrie trie;
    private final DuplicateIncidentBloomFilter bloomFilter;
    private final MassCasualtyAllocator massCasualtyAllocator;
    private final TelemetryRingBuffer ringBuffer;
    private final CanonicalLockManager lockManager;
    private final MappedWalLogger walLogger;
    private final NioGpsTelemetryServer tcpServer;
    private final TelemetryFrameCodec frameCodec;
    private final AmbulanceHeartbeatMonitor heartbeatMonitor;
    private final TokenBucketRateLimiter rateLimiter;
    private final WebSocketDeltaBroadcaster broadcaster;
    private final CircuitBreaker circuitBreaker;
    private final AuditWalService auditWalService;
    private final OsmRoadGraphLoader roadGraphLoader;

    public InternalsMetricsService(
            AmbulanceQuadTree quadTree,
            CityGraphRouter router,
            EmergencyDispatchHeap dispatchHeap,
            LocationSearchTrie trie,
            DuplicateIncidentBloomFilter bloomFilter,
            MassCasualtyAllocator massCasualtyAllocator,
            TelemetryRingBuffer ringBuffer,
            CanonicalLockManager lockManager,
            MappedWalLogger walLogger,
            NioGpsTelemetryServer tcpServer,
            TelemetryFrameCodec frameCodec,
            AmbulanceHeartbeatMonitor heartbeatMonitor,
            TokenBucketRateLimiter rateLimiter,
            WebSocketDeltaBroadcaster broadcaster,
            CircuitBreaker circuitBreaker,
            AuditWalService auditWalService,
            OsmRoadGraphLoader roadGraphLoader
    ) {
        this.quadTree = quadTree;
        this.router = router;
        this.dispatchHeap = dispatchHeap;
        this.trie = trie;
        this.bloomFilter = bloomFilter;
        this.massCasualtyAllocator = massCasualtyAllocator;
        this.ringBuffer = ringBuffer;
        this.lockManager = lockManager;
        this.walLogger = walLogger;
        this.tcpServer = tcpServer;
        this.frameCodec = frameCodec;
        this.heartbeatMonitor = heartbeatMonitor;
        this.rateLimiter = rateLimiter;
        this.broadcaster = broadcaster;
        this.circuitBreaker = circuitBreaker;
        this.auditWalService = auditWalService;
        this.roadGraphLoader = roadGraphLoader;
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> out = new LinkedHashMap<>();

        out.put("dsa", Map.ofEntries(
                Map.entry("quadTreeQueries", quadTree.getKnnQueries()),
                Map.entry("quadTreeNodesVisited", quadTree.getNodesVisited()),
                Map.entry("graphNodes", router.getNodeCount()),
                Map.entry("graphEdges", router.getEdgeCount()),
                Map.entry("graphSource", roadGraphLoader.getCurrentSource()),
                Map.entry("routesComputed", router.getRoutesComputed()),
                Map.entry("lastAstarMicros", router.getLastAstarDurationUs()),
                Map.entry("lastAstarExplored", router.getLastAstarExplored()),
                Map.entry("lastDijkstraMicros", router.getLastDijkstraDurationUs()),
                Map.entry("lastDijkstraExplored", router.getLastDijkstraExplored()),
                Map.entry("heapActiveSize", dispatchHeap.size()),
                Map.entry("heapUpgrades", dispatchHeap.getHeapUpgrades()),
                Map.entry("trieIndexedEntries", trie.getIndexedCount()),
                Map.entry("trieQueries", trie.getSearchQueries()),
                Map.entry("bloomChecks", bloomFilter.getTotalChecks()),
                Map.entry("bloomHits", bloomFilter.getBloomHits()),
                Map.entry("bloomConfirmedDuplicates", bloomFilter.getConfirmedDuplicates()),
                Map.entry("massCasualtyRuns", massCasualtyAllocator.getAllocationsRun())
        ));

        out.put("os", Map.ofEntries(
                Map.entry("ringCapacity", ringBuffer.getCapacity()),
                Map.entry("ringOccupancy", ringBuffer.getOccupancy()),
                Map.entry("ringUtilizationPct", Math.round(ringBuffer.getUtilizationPercent() * 100.0) / 100.0),
                Map.entry("ringEnqueued", ringBuffer.getEnqueuedTotal()),
                Map.entry("ringCoalesced", ringBuffer.getCoalescedTotal()),
                Map.entry("ringDrained", ringBuffer.getDrainedTotal()),
                Map.entry("quadOptimisticReads", quadTree.getLockGuard().getOptimisticReads()),
                Map.entry("quadOptimisticFallbacks", quadTree.getLockGuard().getOptimisticFallbacks()),
                Map.entry("graphOptimisticReads", router.getLockGuard().getOptimisticReads()),
                Map.entry("graphOptimisticFallbacks", router.getLockGuard().getOptimisticFallbacks()),
                Map.entry("canonicalLockAcquisitions", lockManager.getMultiLockAcquisitions()),
                Map.entry("lastCanonicalLockOrder", lockManager.getLastCanonicalOrder()),
                Map.entry("walNextLsn", walLogger.getNextLsn()),
                Map.entry("walRecordsWritten", walLogger.getRecordsWritten()),
                Map.entry("walUncommittedReplayed", walLogger.getUncommittedReplayed())
        ));

        out.put("network", Map.ofEntries(
                Map.entry("tcpRunning", tcpServer.isRunning()),
                Map.entry("tcpPort", tcpServer.getBoundPort()),
                Map.entry("tcpActiveConnections", tcpServer.getActiveConnections()),
                Map.entry("tcpPacketsAccepted", tcpServer.getPacketsAccepted()),
                Map.entry("tcpPacketsRejected", tcpServer.getPacketsRejected()),
                Map.entry("tcpBytesReceived", tcpServer.getBytesReceived()),
                Map.entry("wsCurrentSeqNo", broadcaster.getCurrentSeqNo()),
                Map.entry("fencingTransitions", heartbeatMonitor.getFencingTransitions()),
                Map.entry("staleEpochRejections", heartbeatMonitor.getStaleEpochRejections()),
                Map.entry("rateLimiterAllowed", rateLimiter.getAllowedRequests()),
                Map.entry("rateLimiterThrottled", rateLimiter.getThrottledRequests())
        ));

        out.put("resilienceAndSecurity", Map.ofEntries(
                Map.entry("overpassCircuitState", circuitBreaker.getState().name()),
                Map.entry("overpassTotalCalls", circuitBreaker.getTotalCalls()),
                Map.entry("overpassFailedCalls", circuitBreaker.getFailedCalls()),
                Map.entry("overpassShortCircuited", circuitBreaker.getShortCircuitedCalls()),
                Map.entry("hmacValidFrames", frameCodec.getValidFrames()),
                Map.entry("hmacRejections", frameCodec.getHmacRejections()),
                Map.entry("replaySeqRejections", frameCodec.getReplayRejections()),
                Map.entry("auditEventCount", auditWalService.getAuditCount()),
                Map.entry("auditChainHeadHash", auditWalService.getChainHeadHash())
        ));

        return out;
    }
}
