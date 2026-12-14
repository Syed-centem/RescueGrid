package com.rescuegrid.service;

import com.rescuegrid.core.dsa.AmbulanceQuadTree;
import com.rescuegrid.core.dsa.EmergencyDispatchHeap;
import com.rescuegrid.core.dsa.GeoUtils;
import com.rescuegrid.core.network.AmbulanceHeartbeatMonitor;
import com.rescuegrid.core.network.NioGpsTelemetryServer;
import com.rescuegrid.core.network.TelemetryFrameCodec;
import com.rescuegrid.core.network.WebSocketDeltaBroadcaster;
import com.rescuegrid.core.os.TelemetryRingBuffer;
import com.rescuegrid.domain.Ambulance;
import com.rescuegrid.domain.OfflineSyncMutation;
import com.rescuegrid.domain.PatientHandoffPacket;
import com.rescuegrid.domain.SosIncident;
import com.rescuegrid.repository.AmbulanceRepository;
import com.rescuegrid.repository.OfflineSyncMutationRepository;
import com.rescuegrid.repository.PatientHandoffPacketRepository;
import com.rescuegrid.repository.SosIncidentRepository;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

@Service
public class TelemetryService {

    public record BridgeFrameRequest(long ambulanceId, double lat, double lng, float speedKmh, byte flags) {
    }

    public record ResponderStatusRequest(
            long ambulanceId,
            long incidentId,
            String status,
            String idempotencyKey,
            long clientSeq
    ) {
    }

    public record HandoffRequest(
            long incidentId,
            long ambulanceId,
            long hospitalId,
            int spo2,
            String bloodPressure,
            int heartRate,
            int gcsScore,
            String allergies,
            String interventions,
            String notes
    ) {
    }

    public record OfflineMutationDto(
            String idempotencyKey,
            long ambulanceId,
            long clientSeq,
            String mutationType,
            Map<String, Object> payload
    ) {
    }

    private final TelemetryRingBuffer ringBuffer;
    private final TelemetryFrameCodec codec;
    private final NioGpsTelemetryServer tcpServer;
    private final AmbulanceHeartbeatMonitor heartbeatMonitor;
    private final AmbulanceRepository ambulanceRepo;
    private final SosIncidentRepository incidentRepo;
    private final PatientHandoffPacketRepository handoffRepo;
    private final OfflineSyncMutationRepository offlineRepo;
    private final AmbulanceQuadTree quadTree;
    private final EmergencyDispatchHeap dispatchHeap;
    private final DispatchService dispatchService;
    private final AuditWalService auditWalService;
    private final WebSocketDeltaBroadcaster broadcaster;
    private final JsonMapper jsonMapper;

    public TelemetryService(
            TelemetryRingBuffer ringBuffer,
            TelemetryFrameCodec codec,
            NioGpsTelemetryServer tcpServer,
            AmbulanceHeartbeatMonitor heartbeatMonitor,
            AmbulanceRepository ambulanceRepo,
            SosIncidentRepository incidentRepo,
            PatientHandoffPacketRepository handoffRepo,
            OfflineSyncMutationRepository offlineRepo,
            AmbulanceQuadTree quadTree,
            EmergencyDispatchHeap dispatchHeap,
            DispatchService dispatchService,
            AuditWalService auditWalService,
            WebSocketDeltaBroadcaster broadcaster,
            JsonMapper jsonMapper
    ) {
        this.ringBuffer = ringBuffer;
        this.codec = codec;
        this.tcpServer = tcpServer;
        this.heartbeatMonitor = heartbeatMonitor;
        this.ambulanceRepo = ambulanceRepo;
        this.incidentRepo = incidentRepo;
        this.handoffRepo = handoffRepo;
        this.offlineRepo = offlineRepo;
        this.quadTree = quadTree;
        this.dispatchHeap = dispatchHeap;
        this.dispatchService = dispatchService;
        this.auditWalService = auditWalService;
        this.broadcaster = broadcaster;
        this.jsonMapper = jsonMapper;
    }

    /**
     * Relays a browser/mobile GPS update as a genuine HMAC-SHA256-authenticated binary frame
     * over a real loopback TCP socket into NioGpsTelemetryServer on port 9090.
     */
    public Map<String, Object> bridgeFrameViaTcp(BridgeFrameRequest req) throws IOException {
        if (!tcpServer.isRunning()) {
            throw new IllegalStateException("NIO TCP Server is not running");
        }
        long seqNo = Math.max(System.nanoTime() & 0x000FFFFFFFFFFFFFL, codec.nextSeqFor(req.ambulanceId()));
        int epoch = heartbeatMonitor.currentEpoch(req.ambulanceId());
        byte[] wire = codec.encode(new TelemetryFrameCodec.TelemetryFrame(
                seqNo,
                epoch,
                req.ambulanceId(),
                req.lat(),
                req.lng(),
                req.speedKmh(),
                req.flags() == 0 ? TelemetryFrameCodec.FLAG_HEARTBEAT : req.flags()
        ));

        int port = tcpServer.getBoundPort();
        int ack;
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", port), 3000);
            socket.setSoTimeout(3000);
            socket.setTcpNoDelay(true);
            OutputStream out = socket.getOutputStream();
            out.write(wire);
            out.flush();
            InputStream in = socket.getInputStream();
            ack = in.read();
        }

        boolean accepted = (ack == NioGpsTelemetryServer.ACK_BYTE);
        return Map.of(
                "accepted", accepted,
                "tcpPort", port,
                "bytesSent", wire.length,
                "seqNo", seqNo,
                "epoch", epoch,
                "ambulanceId", req.ambulanceId()
        );
    }

    /**
     * Drains TelemetryRingBuffer frames produced by NioGpsTelemetryServer, updates MySQL + QuadTree,
     * recalculates live ETA, and broadcasts GPS deltas over STOMP/WebSocket.
     */
    @Scheduled(fixedDelay = 150)
    @Transactional
    public void drainTelemetryRingBuffer() {
        List<TelemetryRingBuffer.TelemetryItem> batch = ringBuffer.drainBatch(128);
        if (batch.isEmpty()) {
            return;
        }
        for (TelemetryRingBuffer.TelemetryItem item : batch) {
            if (item.kind() != TelemetryRingBuffer.EventKind.GPS_FRAME) {
                continue;
            }
            Ambulance amb = ambulanceRepo.findById(item.ambulanceId()).orElse(null);
            if (amb == null) {
                continue;
            }
            amb.setLat(item.lat());
            amb.setLng(item.lng());
            amb.setSpeedKmh(item.speedKmh());
            amb.setLastSeqNo(item.seqNo());
            amb.setFencingEpoch(Math.max(amb.getFencingEpoch(), item.epoch()));
            amb.setLastHeartbeatAt(Instant.now());
            amb.setUpdatedAt(Instant.now());
            ambulanceRepo.save(amb);
            quadTree.upsert(dispatchService.toQuadPoint(amb));

            Integer updatedEta = null;
            if (amb.getAssignedIncidentId() != null) {
                SosIncident inc = incidentRepo.findById(amb.getAssignedIncidentId()).orElse(null);
                if (inc != null) {
                    double dist = GeoUtils.haversineMeters(amb.getLat(), amb.getLng(), inc.getLat(), inc.getLng());
                    double mps = Math.max(8.0, item.speedKmh() / 3.6);
                    updatedEta = Math.max(10, (int) Math.round(dist / mps));
                    inc.setEtaSeconds(updatedEta);
                    inc.setUpdatedAt(Instant.now());
                    incidentRepo.save(inc);
                }
            }

            broadcaster.publish("/topic/telemetry", "GPS_DELTA", Map.of(
                    "ambulanceId", amb.getId(),
                    "callSign", amb.getCallSign(),
                    "lat", amb.getLat(),
                    "lng", amb.getLng(),
                    "speedKmh", amb.getSpeedKmh(),
                    "seqNo", item.seqNo(),
                    "epoch", amb.getFencingEpoch(),
                    "etaSeconds", updatedEta == null ? 0 : updatedEta
            ));
        }
    }

    @Scheduled(fixedDelay = 2000)
    public void checkMissedHeartbeats() {
        List<AmbulanceHeartbeatMonitor.FencedUnitEvent> fenced = heartbeatMonitor.scanForMissedHeartbeats();
        for (AmbulanceHeartbeatMonitor.FencedUnitEvent ev : fenced) {
            broadcaster.publish("/topic/telemetry", "HEARTBEAT_FENCE", ev);
            dispatchService.reDispatchFencedUnit(ev.ambulanceId(), ev.newEpoch());
        }
    }

    @Transactional
    public Map<String, Object> updateResponderStatus(ResponderStatusRequest req, String actor) {
        if (req.idempotencyKey() != null && !req.idempotencyKey().isBlank()) {
            var existing = offlineRepo.findByIdempotencyKey(req.idempotencyKey());
            if (existing.isPresent()) {
                return Map.of("replayed", true, "idempotencyKey", req.idempotencyKey());
            }
        }

        Ambulance amb = ambulanceRepo.findById(req.ambulanceId())
                .orElseThrow(() -> new IllegalArgumentException("Ambulance not found: " + req.ambulanceId()));
        SosIncident inc = incidentRepo.findById(req.incidentId())
                .orElseThrow(() -> new IllegalArgumentException("Incident not found: " + req.incidentId()));

        String stage = req.status().toUpperCase();
        inc.setStatus(stage);
        inc.setUpdatedAt(Instant.now());
        incidentRepo.save(inc);

        if ("ARRIVED".equals(stage) || "COMPLETED".equals(stage)) {
            amb.setStatus("AVAILABLE");
            amb.setAssignedIncidentId(null);
            heartbeatMonitor.setAssigned(amb.getId(), false);
            dispatchHeap.remove(inc.getId());
        } else {
            amb.setStatus(stage);
        }
        amb.setUpdatedAt(Instant.now());
        ambulanceRepo.save(amb);
        quadTree.upsert(dispatchService.toQuadPoint(amb));

        if (req.idempotencyKey() != null && !req.idempotencyKey().isBlank()) {
            OfflineSyncMutation mut = new OfflineSyncMutation();
            mut.setIdempotencyKey(req.idempotencyKey());
            mut.setAmbulanceId(req.ambulanceId());
            mut.setClientSeq(req.clientSeq());
            mut.setMutationType("STATUS_UPDATE");
            mut.setPayloadJson(jsonMapper.writeValueAsString(req));
            offlineRepo.save(mut);
        }

        auditWalService.recordAuditAndOutbox(
                "STAGE_UPDATED",
                actor,
                "SosIncident:" + inc.getId(),
                "/topic/dispatch",
                Map.of("incidentId", inc.getId(), "ambulanceId", amb.getId(), "status", stage)
        );
        return Map.of("replayed", false, "incidentId", inc.getId(), "status", stage);
    }

    @Transactional
    public PatientHandoffPacket submitHandoffPacket(HandoffRequest req, String actor) {
        PatientHandoffPacket packet = handoffRepo.findByIncidentId(req.incidentId())
                .orElseGet(PatientHandoffPacket::new);
        packet.setIncidentId(req.incidentId());
        packet.setAmbulanceId(req.ambulanceId());
        packet.setHospitalId(req.hospitalId());
        packet.setSpo2(req.spo2());
        packet.setBloodPressure(req.bloodPressure());
        packet.setHeartRate(req.heartRate());
        packet.setGcsScore(req.gcsScore());
        packet.setAllergies(req.allergies());
        packet.setInterventions(req.interventions());
        packet.setNotes(req.notes());
        packet.setUpdatedAt(Instant.now());
        PatientHandoffPacket saved = handoffRepo.save(packet);

        auditWalService.recordAuditAndOutbox(
                "HANDOFF_RECEIVED",
                actor,
                "PatientHandoffPacket:" + saved.getId(),
                "/topic/hospital",
                saved
        );
        return saved;
    }

    @Transactional
    public Map<String, Object> reconcileOfflineMutations(List<OfflineMutationDto> mutations, String actor) {
        List<OfflineMutationDto> ordered = mutations.stream()
                .sorted(Comparator.comparingLong(OfflineMutationDto::clientSeq))
                .toList();
        int applied = 0;
        int deduplicated = 0;
        List<Long> reconciledSeqs = new ArrayList<>();

        for (OfflineMutationDto m : ordered) {
            if (offlineRepo.findByIdempotencyKey(m.idempotencyKey()).isPresent()) {
                deduplicated++;
                reconciledSeqs.add(m.clientSeq());
                continue;
            }
            if ("STATUS_UPDATE".equalsIgnoreCase(m.mutationType())) {
                long incId = ((Number) m.payload().get("incidentId")).longValue();
                String status = String.valueOf(m.payload().get("status"));
                updateResponderStatus(
                        new ResponderStatusRequest(m.ambulanceId(), incId, status, m.idempotencyKey(), m.clientSeq()),
                        actor
                );
            } else if ("HANDOFF_PACKET".equalsIgnoreCase(m.mutationType())) {
                HandoffRequest h = new HandoffRequest(
                        ((Number) m.payload().get("incidentId")).longValue(),
                        m.ambulanceId(),
                        ((Number) m.payload().get("hospitalId")).longValue(),
                        ((Number) m.payload().get("spo2")).intValue(),
                        String.valueOf(m.payload().get("bloodPressure")),
                        ((Number) m.payload().get("heartRate")).intValue(),
                        ((Number) m.payload().get("gcsScore")).intValue(),
                        String.valueOf(m.payload().getOrDefault("allergies", "None")),
                        String.valueOf(m.payload().getOrDefault("interventions", "")),
                        String.valueOf(m.payload().getOrDefault("notes", ""))
                );
                submitHandoffPacket(h, actor);
                OfflineSyncMutation mut = new OfflineSyncMutation();
                mut.setIdempotencyKey(m.idempotencyKey());
                mut.setAmbulanceId(m.ambulanceId());
                mut.setClientSeq(m.clientSeq());
                mut.setMutationType(m.mutationType());
                mut.setPayloadJson(jsonMapper.writeValueAsString(m.payload()));
                offlineRepo.save(mut);
            }
            applied++;
            reconciledSeqs.add(m.clientSeq());
        }
        return Map.of("applied", applied, "deduplicated", deduplicated, "reconciledSeqs", reconciledSeqs);
    }
}
