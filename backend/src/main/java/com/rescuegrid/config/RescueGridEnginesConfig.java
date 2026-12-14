package com.rescuegrid.config;

import com.rescuegrid.core.dsa.AmbulanceQuadTree;
import com.rescuegrid.core.dsa.CityGraphRouter;
import com.rescuegrid.core.dsa.DuplicateIncidentBloomFilter;
import com.rescuegrid.core.dsa.EmergencyDispatchHeap;
import com.rescuegrid.core.dsa.LocationSearchTrie;
import com.rescuegrid.core.dsa.MassCasualtyAllocator;
import com.rescuegrid.core.network.AmbulanceHeartbeatMonitor;
import com.rescuegrid.core.network.NioGpsTelemetryServer;
import com.rescuegrid.core.network.TelemetryFrameCodec;
import com.rescuegrid.core.network.TokenBucketRateLimiter;
import com.rescuegrid.core.os.CanonicalLockManager;
import com.rescuegrid.core.os.MappedWalLogger;
import com.rescuegrid.core.os.TelemetryRingBuffer;
import com.rescuegrid.service.CircuitBreaker;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.nio.file.Path;

@Configuration
public class RescueGridEnginesConfig {

    @Bean
    public AmbulanceQuadTree ambulanceQuadTree() {
        return new AmbulanceQuadTree();
    }

    @Bean
    public CityGraphRouter cityGraphRouter() {
        return new CityGraphRouter();
    }

    @Bean
    public EmergencyDispatchHeap emergencyDispatchHeap() {
        return new EmergencyDispatchHeap();
    }

    @Bean
    public LocationSearchTrie locationSearchTrie() {
        return new LocationSearchTrie();
    }

    @Bean
    public DuplicateIncidentBloomFilter duplicateIncidentBloomFilter() {
        return new DuplicateIncidentBloomFilter();
    }

    @Bean
    public MassCasualtyAllocator massCasualtyAllocator() {
        return new MassCasualtyAllocator();
    }

    @Bean
    public TelemetryRingBuffer telemetryRingBuffer() {
        return new TelemetryRingBuffer(4096);
    }

    @Bean
    public CanonicalLockManager canonicalLockManager() {
        return new CanonicalLockManager();
    }

    @Bean(destroyMethod = "close")
    public MappedWalLogger mappedWalLogger(
            @Value("${rescuegrid.wal.path:./data/rescuegrid.wal}") String walPath,
            @Value("${rescuegrid.wal.size-bytes:4194304}") int sizeBytes
    ) throws IOException {
        return new MappedWalLogger(Path.of(walPath), sizeBytes);
    }

    @Bean
    public TelemetryFrameCodec telemetryFrameCodec(
            @Value("${rescuegrid.tcp.hmac-secret:RescueGrid-Telemetry-HMAC-2026-Key-32B!}") String secret
    ) {
        return new TelemetryFrameCodec(secret);
    }

    @Bean
    public AmbulanceHeartbeatMonitor ambulanceHeartbeatMonitor(
            @Value("${rescuegrid.heartbeat.timeout-ms:15000}") long timeoutMs,
            @Value("${rescuegrid.heartbeat.missed-threshold:3}") int missedThreshold
    ) {
        return new AmbulanceHeartbeatMonitor(timeoutMs, missedThreshold);
    }

    @Bean
    public TokenBucketRateLimiter sosRateLimiter() {
        // Generous burst capacity (120) so 200-request stress tests trigger genuine rate-limiting + throughput metrics
        return new TokenBucketRateLimiter(120.0, 40.0);
    }

    @Bean
    public CircuitBreaker overpassCircuitBreaker() {
        return new CircuitBreaker(3, 30_000L);
    }

    @Bean(destroyMethod = "close")
    public NioGpsTelemetryServer nioGpsTelemetryServer(
            @Value("${rescuegrid.tcp.enabled:true}") boolean enabled,
            @Value("${rescuegrid.tcp.port:9090}") int port,
            TelemetryFrameCodec codec,
            AmbulanceHeartbeatMonitor heartbeatMonitor,
            TelemetryRingBuffer ringBuffer
    ) throws IOException {
        NioGpsTelemetryServer server = new NioGpsTelemetryServer(port, codec, heartbeatMonitor, ringBuffer);
        if (enabled) {
            server.start();
        }
        return server;
    }
}
