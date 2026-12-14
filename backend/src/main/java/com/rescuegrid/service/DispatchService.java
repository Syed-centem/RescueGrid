package com.rescuegrid.service;

import com.rescuegrid.core.dsa.*;
import com.rescuegrid.core.network.AmbulanceHeartbeatMonitor;
import com.rescuegrid.core.os.CanonicalLockManager;
import com.rescuegrid.core.os.CanonicalLockManager.ResourceKey;
import com.rescuegrid.core.os.CanonicalLockManager.ResourceType;
import com.rescuegrid.domain.*;
import com.rescuegrid.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
public class DispatchService {

    public record SosSubmissionRequest(
            String callerName,
            String callerPhone,
            double lat,
            double lng,
            String locationLabel,
            String severity,
            String requiredCapability
    ) {
    }

    public record SosSubmissionResponse(
            SosIncident incident,
            DispatchAssignment assignment,
            List<CityGraphRouter.RoutePoint> routePath,
            List<Long> preemptedSignalIds,
            boolean idempotentReplay
    ) {
    }

    private final SosIncidentRepository incidentRepo;
    private final AmbulanceRepository ambulanceRepo;
    private final DispatchAssignmentRepository assignmentRepo;
    private final TrafficSignalRepository signalRepo;
    private final RoadEdgeRepository edgeRepo;
    private final HospitalRepository hospitalRepo;
    private final AmbulanceQuadTree quadTree;
    private final CityGraphRouter router;
    private final EmergencyDispatchHeap dispatchHeap;
    private final DuplicateIncidentBloomFilter bloomFilter;
    private final MassCasualtyAllocator massCasualtyAllocator;
    private final CanonicalLockManager lockManager;
    private final AmbulanceHeartbeatMonitor heartbeatMonitor;
    private final HospitalService hospitalService;
    private final AuditWalService auditWalService;
    private final JsonMapper jsonMapper;

    public DispatchService(
            SosIncidentRepository incidentRepo,
            AmbulanceRepository ambulanceRepo,
            DispatchAssignmentRepository assignmentRepo,
            TrafficSignalRepository signalRepo,
            RoadEdgeRepository edgeRepo,
            HospitalRepository hospitalRepo,
            AmbulanceQuadTree quadTree,
            CityGraphRouter router,
            EmergencyDispatchHeap dispatchHeap,
            DuplicateIncidentBloomFilter bloomFilter,
            MassCasualtyAllocator massCasualtyAllocator,
            CanonicalLockManager lockManager,
            AmbulanceHeartbeatMonitor heartbeatMonitor,
            HospitalService hospitalService,
            AuditWalService auditWalService,
            JsonMapper jsonMapper
    ) {
        this.incidentRepo = incidentRepo;
        this.ambulanceRepo = ambulanceRepo;
        this.assignmentRepo = assignmentRepo;
        this.signalRepo = signalRepo;
        this.edgeRepo = edgeRepo;
        this.hospitalRepo = hospitalRepo;
        this.quadTree = quadTree;
        this.router = router;
        this.dispatchHeap = dispatchHeap;
        this.bloomFilter = bloomFilter;
        this.massCasualtyAllocator = massCasualtyAllocator;
        this.lockManager = lockManager;
        this.heartbeatMonitor = heartbeatMonitor;
        this.hospitalService = hospitalService;
        this.auditWalService = auditWalService;
        this.jsonMapper = jsonMapper;
    }

    @Transactional
    public SosSubmissionResponse submitSos(SosSubmissionRequest req, String idempotencyKey, String actor) {
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            Optional<SosIncident> existing = incidentRepo.findByIdempotencyKey(idempotencyKey);
            if (existing.isPresent()) {
                SosIncident inc = existing.get();
                List<DispatchAssignment> assigns = assignmentRepo.findByIncidentIdOrderByCreatedAtDesc(inc.getId());
                DispatchAssignment latest = assigns.isEmpty() ? null : assigns.get(0);
                return new SosSubmissionResponse(inc, latest, parseRoute(inc.getRouteJson()), List.of(), true);
            }
        }

        String severity = normalizeSeverity(req.severity());
        String reqCap = normalizeCapability(req.requiredCapability(), severity);
        boolean probableDuplicate = bloomFilter.checkAndRecord(req.lat(), req.lng(), severity);

        SosIncident incident = new SosIncident();
        incident.setTrackingCode("RG-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase());
        incident.setIdempotencyKey((idempotencyKey == null || idempotencyKey.isBlank()) ? null : idempotencyKey);
        incident.setCallerName(req.callerName() == null || req.callerName().isBlank() ? "Anonymous Caller" : req.callerName());
        String rawPhone = req.callerPhone() == null || req.callerPhone().isBlank() ? "000-000-0000" : req.callerPhone();
        incident.setCallerPhone(rawPhone);
        incident.setMaskedPhone(GeoUtils.maskPhone(rawPhone));
        incident.setLat(req.lat());
        incident.setLng(req.lng());
        incident.setLocationLabel(req.locationLabel());
        incident.setSeverity(severity);
        incident.setRequiredCapability(reqCap);
        incident.setStatus("PENDING");
        incident.setProbableDuplicate(probableDuplicate);
        incident = incidentRepo.save(incident);

        return assignAndRouteIncident(incident, actor);
    }

    @Transactional
    public SosSubmissionResponse assignAndRouteIncident(SosIncident incident, String actor) {
        List<AmbulanceQuadTree.NearestResult> nearestUnits = quadTree.findNearestAvailable(
                incident.getLat(), incident.getLng(), incident.getRequiredCapability(), 3
        );
        if (nearestUnits.isEmpty()) {
            nearestUnits = quadTree.findNearestAvailable(incident.getLat(), incident.getLng(), "BLS", 3);
        }

        Hospital targetHospital = hospitalService.selectBestHospital(
                incident.getLat(), incident.getLng(), incident.getRequiredCapability()
        );

        if (nearestUnits.isEmpty()) {
            incident.setAssignedHospitalId(targetHospital.getId());
            incident = incidentRepo.save(incident);
            dispatchHeap.pushOrUpdate(new EmergencyDispatchHeap.IncidentPriorityItem(
                    incident.getId(), incident.getTrackingCode(), incident.getSeverity(), 600, incident.getCreatedAt()
            ));
            auditWalService.recordAuditAndOutbox(
                    "INCIDENT_CREATED",
                    actor,
                    "SosIncident:" + incident.getId(),
                    "/topic/dispatch",
                    sanitizedIncidentPayload(incident)
            );
            return new SosSubmissionResponse(incident, null, List.of(), List.of(), false);
        }

        long chosenAmbId = nearestUnits.get(0).ambulance().ambulanceId();
        List<ResourceKey> lockKeys = List.of(
                new ResourceKey(ResourceType.AMBULANCE, chosenAmbId),
                new ResourceKey(ResourceType.HOSPITAL_BED, targetHospital.getId()),
                new ResourceKey(ResourceType.SIGNAL_CORRIDOR, incident.getId())
        );

        final SosIncident incRef = incident;
        return lockManager.withOrderedLocks(lockKeys, () -> {
            Ambulance amb = ambulanceRepo.findById(chosenAmbId)
                    .orElseThrow(() -> new IllegalStateException("Ambulance not found: " + chosenAmbId));
            amb.setStatus("DISPATCHED");
            amb.setAssignedIncidentId(incRef.getId());
            amb.setUpdatedAt(Instant.now());
            ambulanceRepo.save(amb);
            quadTree.upsert(toQuadPoint(amb));
            heartbeatMonitor.setAssigned(amb.getId(), true);

            String bedType = HospitalService.mapCapabilityToBedType(incRef.getRequiredCapability());
            Optional<HospitalBed> reservedBed = hospitalService.reserveBedPessimistic(
                    targetHospital.getId(), bedType, incRef.getId(), actor
            );

            CityGraphRouter.GraphNode ambNode = router.findNearestNode(amb.getLat(), amb.getLng());
            CityGraphRouter.GraphNode incNode = router.findNearestNode(incRef.getLat(), incRef.getLng());
            CityGraphRouter.GraphNode hospNode = router.findNearestNode(targetHospital.getLat(), targetHospital.getLng());

            CityGraphRouter.RouteComparison leg1 = (ambNode != null && incNode != null)
                    ? router.compareAStarVsDijkstra(ambNode.id(), incNode.id())
                    : emptyComparison();
            CityGraphRouter.RouteResult leg2 = (incNode != null && hospNode != null)
                    ? router.routeAStar(incNode.id(), hospNode.id())
                    : new CityGraphRouter.RouteResult("A_STAR", false, List.of(), List.of(), 0, 0, 0, 1);

            List<CityGraphRouter.RoutePoint> fullPath = mergeRoutes(leg1.astar().path(), leg2.path());
            double totalDist = leg1.astar().distanceMeters() + leg2.distanceMeters();
            int etaSec = Math.max(60, (int) Math.round(leg1.astar().durationSeconds()));

            incRef.setStatus("DISPATCHED");
            incRef.setAssignedAmbulanceId(amb.getId());
            incRef.setAssignedHospitalId(targetHospital.getId());
            incRef.setReservedBedId(reservedBed.map(HospitalBed::getId).orElse(null));
            incRef.setEtaSeconds(etaSec);
            incRef.setRouteJson(jsonMapper.writeValueAsString(fullPath));
            incRef.setUpdatedAt(Instant.now());
            SosIncident savedInc = incidentRepo.save(incRef);

            DispatchAssignment assignment = new DispatchAssignment();
            assignment.setIncidentId(savedInc.getId());
            assignment.setAmbulanceId(amb.getId());
            assignment.setHospitalId(targetHospital.getId());
            assignment.setBedId(savedInc.getReservedBedId());
            assignment.setFencingEpoch(amb.getFencingEpoch());
            assignment.setAstarDistanceM(totalDist);
            assignment.setAstarExploredNodes(leg1.astar().exploredNodesCount());
            assignment.setAstarDurationUs(leg1.astar().runtimeMicros());
            assignment.setDijkstraExploredNodes(leg1.dijkstra().exploredNodesCount());
            assignment.setDijkstraDurationUs(leg1.dijkstra().runtimeMicros());
            assignment.setStatus("ACTIVE");
            assignment = assignmentRepo.save(assignment);

            dispatchHeap.pushOrUpdate(new EmergencyDispatchHeap.IncidentPriorityItem(
                    savedInc.getId(), savedInc.getTrackingCode(), savedInc.getSeverity(), etaSec, savedInc.getCreatedAt()
            ));

            List<Long> preemptedSignals = updateGreenCorridorSignals(savedInc, fullPath);

            auditWalService.recordAuditAndOutbox(
                    "UNIT_ASSIGNED",
                    actor,
                    "SosIncident:" + savedInc.getId(),
                    "/topic/dispatch",
                    Map.ofEntries(
                            Map.entry("incident", sanitizedIncidentPayload(savedInc)),
                            Map.entry("ambulanceId", amb.getId()),
                            Map.entry("callSign", amb.getCallSign()),
                            Map.entry("hospitalId", targetHospital.getId()),
                            Map.entry("hospitalName", targetHospital.getName()),
                            Map.entry("bedId", savedInc.getReservedBedId() == null ? 0L : savedInc.getReservedBedId()),
                            Map.entry("astarExplored", assignment.getAstarExploredNodes()),
                            Map.entry("astarUs", assignment.getAstarDurationUs()),
                            Map.entry("dijkstraExplored", assignment.getDijkstraExploredNodes()),
                            Map.entry("dijkstraUs", assignment.getDijkstraDurationUs()),
                            Map.entry("preemptedSignalIds", preemptedSignals)
                    )
            );

            return new SosSubmissionResponse(savedInc, assignment, fullPath, preemptedSignals, false);
        });
    }

    @Transactional
    public SosIncident upgradeSeverity(long incidentId, String newSeverity, String actor) {
        SosIncident inc = incidentRepo.findById(incidentId)
                .orElseThrow(() -> new IllegalArgumentException("Incident not found: " + incidentId));
        String sev = normalizeSeverity(newSeverity);
        inc.setSeverity(sev);
        inc.setUpdatedAt(Instant.now());
        SosIncident saved = incidentRepo.save(inc);

        dispatchHeap.upgradeSeverity(saved.getId(), sev, saved.getEtaSeconds());
        List<CityGraphRouter.RoutePoint> path = parseRoute(saved.getRouteJson());
        List<Long> preempted = updateGreenCorridorSignals(saved, path);

        auditWalService.recordAuditAndOutbox(
                "SEVERITY_UPGRADED",
                actor,
                "SosIncident:" + saved.getId(),
                "/topic/dispatch",
                Map.of("incidentId", saved.getId(), "severity", sev, "preemptedSignalIds", preempted)
        );
        return saved;
    }

    @Transactional
    public Map<String, Object> toggleRoadBlock(long edgeId, boolean blocked, String actor) {
        RoadEdge edge = edgeRepo.findById(edgeId)
                .orElseThrow(() -> new IllegalArgumentException("Road edge not found: " + edgeId));
        edge.setBlocked(blocked);
        edgeRepo.save(edge);
        router.setEdgeBlocked(edgeId, blocked);

        // Also block reverse edge on same two nodes if bidirectional
        List<RoadEdge> allEdges = edgeRepo.findAll();
        for (RoadEdge other : allEdges) {
            if (!other.getId().equals(edgeId)
                    && other.getFromNodeId().equals(edge.getToNodeId())
                    && other.getToNodeId().equals(edge.getFromNodeId())) {
                other.setBlocked(blocked);
                edgeRepo.save(other);
                router.setEdgeBlocked(other.getId(), blocked);
            }
        }

        // Recalculate active dispatched routes immediately
        int reroutedCount = 0;
        List<SosIncident> active = incidentRepo.findByStatusInOrderByCreatedAtDesc(
                List.of("DISPATCHED", "ON_SCENE", "TRANSPORTING")
        );
        for (SosIncident inc : active) {
            if (inc.getAssignedAmbulanceId() == null || inc.getAssignedHospitalId() == null) {
                continue;
            }
            Optional<Ambulance> ambOpt = ambulanceRepo.findById(inc.getAssignedAmbulanceId());
            Optional<Hospital> hospOpt = hospitalRepo.findById(inc.getAssignedHospitalId());
            if (ambOpt.isEmpty() || hospOpt.isEmpty()) {
                continue;
            }
            CityGraphRouter.GraphNode ambN = router.findNearestNode(ambOpt.get().getLat(), ambOpt.get().getLng());
            CityGraphRouter.GraphNode incN = router.findNearestNode(inc.getLat(), inc.getLng());
            CityGraphRouter.GraphNode hospN = router.findNearestNode(hospOpt.get().getLat(), hospOpt.get().getLng());
            if (ambN != null && incN != null && hospN != null) {
                CityGraphRouter.RouteResult r1 = router.routeAStar(ambN.id(), incN.id());
                CityGraphRouter.RouteResult r2 = router.routeAStar(incN.id(), hospN.id());
                List<CityGraphRouter.RoutePoint> merged = mergeRoutes(r1.path(), r2.path());
                inc.setRouteJson(jsonMapper.writeValueAsString(merged));
                inc.setEtaSeconds(Math.max(45, (int) Math.round(r1.durationSeconds())));
                inc.setUpdatedAt(Instant.now());
                incidentRepo.save(inc);
                updateGreenCorridorSignals(inc, merged);
                reroutedCount++;
            }
        }

        auditWalService.recordAuditAndOutbox(
                "ROAD_BLOCKED",
                actor,
                "RoadEdge:" + edgeId,
                "/topic/map",
                Map.of("edgeId", edgeId, "streetName", edge.getStreetName(), "blocked", blocked, "reroutedIncidents", reroutedCount)
        );
        return Map.of("edgeId", edgeId, "blocked", blocked, "reroutedIncidents", reroutedCount);
    }

    @Transactional(readOnly = true)
    public CityGraphRouter.RouteComparison compareRouteForIncident(long incidentId) {
        SosIncident inc = incidentRepo.findById(incidentId)
                .orElseThrow(() -> new IllegalArgumentException("Incident not found: " + incidentId));
        double startLat = inc.getLat() + 0.012;
        double startLng = inc.getLng() - 0.012;
        if (inc.getAssignedAmbulanceId() != null) {
            Ambulance amb = ambulanceRepo.findById(inc.getAssignedAmbulanceId()).orElse(null);
            if (amb != null) {
                startLat = amb.getLat();
                startLng = amb.getLng();
            }
        }
        CityGraphRouter.GraphNode from = router.findNearestNode(startLat, startLng);
        CityGraphRouter.GraphNode to = router.findNearestNode(inc.getLat(), inc.getLng());
        if (from == null || to == null) {
            return emptyComparison();
        }
        return router.compareAStarVsDijkstra(from.id(), to.id());
    }

    @Transactional
    public List<MassCasualtyAllocator.CasualtyAllocation> allocateMassCasualty(
            List<SosSubmissionRequest> requests,
            String actor
    ) {
        List<MassCasualtyAllocator.CasualtyDemand> demands = new ArrayList<>();
        for (int i = 0; i < requests.size(); i++) {
            SosSubmissionRequest r = requests.get(i);
            String sev = normalizeSeverity(r.severity());
            String cap = normalizeCapability(r.requiredCapability(), sev);
            demands.add(new MassCasualtyAllocator.CasualtyDemand(i, r.lat(), r.lng(), cap, sev));
        }

        List<Ambulance> availAmbs = ambulanceRepo.findByStatusOrderByIdAsc("AVAILABLE");
        List<MassCasualtyAllocator.UnitCandidate> unitCandidates = availAmbs.stream()
                .map(a -> new MassCasualtyAllocator.UnitCandidate(a.getId(), a.getCallSign(), a.getCapability(), a.getLat(), a.getLng()))
                .toList();

        List<Hospital> hospitals = hospitalRepo.findAllWithCapabilitiesAndBeds();
        List<MassCasualtyAllocator.HospitalCandidate> hospCandidates = hospitals.stream()
                .map(h -> new MassCasualtyAllocator.HospitalCandidate(
                        h.getId(),
                        h.getName(),
                        h.getCapabilities().stream().map(HospitalCapability::getCapability).toList(),
                        (int) h.getBeds().stream().filter(b -> "AVAILABLE".equals(b.getStatus())).count(),
                        h.getLat(),
                        h.getLng()
                ))
                .toList();

        List<MassCasualtyAllocator.CasualtyAllocation> allocations =
                massCasualtyAllocator.allocate(demands, unitCandidates, hospCandidates);

        for (MassCasualtyAllocator.CasualtyAllocation alloc : allocations) {
            SosSubmissionRequest req = requests.get(alloc.casualtyIndex());
            submitSos(req, null, actor + ":MCI");
        }
        return allocations;
    }

    @Transactional
    public void reDispatchFencedUnit(long fencedAmbulanceId, int newEpoch) {
        Ambulance fenced = ambulanceRepo.findById(fencedAmbulanceId).orElse(null);
        if (fenced == null) {
            return;
        }
        Long incidentId = fenced.getAssignedIncidentId();
        fenced.setStatus("OFFLINE");
        fenced.setFencingEpoch(newEpoch);
        fenced.setAssignedIncidentId(null);
        fenced.setUpdatedAt(Instant.now());
        ambulanceRepo.save(fenced);
        quadTree.upsert(toQuadPoint(fenced));

        if (incidentId == null) {
            return;
        }
        SosIncident inc = incidentRepo.findById(incidentId).orElse(null);
        if (inc == null || "ARRIVED".equals(inc.getStatus()) || "COMPLETED".equals(inc.getStatus())) {
            return;
        }
        inc.setStatus("PENDING");
        inc.setAssignedAmbulanceId(null);
        incidentRepo.save(inc);

        SosSubmissionResponse reassigned = assignAndRouteIncident(inc, "HEARTBEAT_FENCE_MONITOR");
        auditWalService.recordAuditAndOutbox(
                "UNIT_REDISPATCHED",
                "HEARTBEAT_FENCE_MONITOR",
                "SosIncident:" + inc.getId(),
                "/topic/dispatch",
                Map.of(
                        "fencedAmbulanceId", fencedAmbulanceId,
                        "newEpoch", newEpoch,
                        "incidentId", inc.getId(),
                        "newAmbulanceId", reassigned.incident().getAssignedAmbulanceId() == null ? 0L : reassigned.incident().getAssignedAmbulanceId()
                )
        );
    }

    public List<Long> updateGreenCorridorSignals(SosIncident incident, List<CityGraphRouter.RoutePoint> path) {
        if (path == null || path.isEmpty()) {
            return List.of();
        }
        boolean priorityCorridor = "CRITICAL_CARDIAC".equalsIgnoreCase(incident.getSeverity())
                || "STROKE".equalsIgnoreCase(incident.getSeverity());
        if (!priorityCorridor) {
            return List.of();
        }

        List<Long> nodeIds = path.stream().map(CityGraphRouter.RoutePoint::nodeId).distinct().toList();
        List<TrafficSignal> signalsOnRoute = signalRepo.findByNodeIdIn(nodeIds);
        List<Long> preemptedIds = new ArrayList<>();
        Instant until = Instant.now().plus(3, ChronoUnit.MINUTES);

        for (TrafficSignal sig : signalsOnRoute) {
            sig.setState("GREEN_PREEMPTED");
            sig.setPreemptedIncidentId(incident.getId());
            sig.setPreemptedUntil(until);
            preemptedIds.add(sig.getId());
        }
        if (!signalsOnRoute.isEmpty()) {
            signalRepo.saveAll(signalsOnRoute);
            auditWalService.recordAuditAndOutbox(
                    "SIGNAL_PREEMPTED",
                    "GREEN_CORRIDOR_ENGINE",
                    "SosIncident:" + incident.getId(),
                    "/topic/dispatch",
                    Map.of("incidentId", incident.getId(), "signalIds", preemptedIds)
            );
        }
        return preemptedIds;
    }

    public Map<String, Object> getCommandStateSnapshot() {
        List<SosIncident> activeIncidents = incidentRepo.findByStatusInOrderByCreatedAtDesc(
                List.of("PENDING", "DISPATCHED", "ON_SCENE", "TRANSPORTING")
        );
        List<Map<String, Object>> sanitizedIncidents = activeIncidents.stream()
                .map(this::sanitizedIncidentPayload)
                .toList();

        return Map.of(
                "incidents", sanitizedIncidents,
                "heapOrder", dispatchHeap.snapshotOrdered(),
                "ambulances", ambulanceRepo.findAll(),
                "signals", signalRepo.findAll(),
                "hospitals", hospitalService.listAllHospitals()
        );
    }

    public Map<String, Object> sanitizedIncidentPayload(SosIncident inc) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", inc.getId());
        map.put("trackingCode", inc.getTrackingCode());
        map.put("callerName", inc.getCallerName());
        map.put("maskedPhone", inc.getMaskedPhone());
        map.put("lat", inc.getLat());
        map.put("lng", inc.getLng());
        map.put("locationLabel", inc.getLocationLabel());
        map.put("severity", inc.getSeverity());
        map.put("requiredCapability", inc.getRequiredCapability());
        map.put("status", inc.getStatus());
        map.put("probableDuplicate", inc.isProbableDuplicate());
        map.put("assignedAmbulanceId", inc.getAssignedAmbulanceId());
        map.put("assignedHospitalId", inc.getAssignedHospitalId());
        map.put("reservedBedId", inc.getReservedBedId());
        map.put("etaSeconds", inc.getEtaSeconds());
        map.put("route", parseRoute(inc.getRouteJson()));
        map.put("createdAt", inc.getCreatedAt());
        return map;
    }

    public AmbulanceQuadTree.AmbulancePoint toQuadPoint(Ambulance amb) {
        return new AmbulanceQuadTree.AmbulancePoint(
                amb.getId(),
                amb.getCallSign(),
                amb.getCapability(),
                amb.getStatus(),
                amb.getLat(),
                amb.getLng(),
                amb.getSpeedKmh(),
                amb.getFencingEpoch()
        );
    }

    private List<CityGraphRouter.RoutePoint> parseRoute(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return List.of(jsonMapper.readValue(json, CityGraphRouter.RoutePoint[].class));
        } catch (Exception e) {
            return List.of();
        }
    }

    private static List<CityGraphRouter.RoutePoint> mergeRoutes(
            List<CityGraphRouter.RoutePoint> leg1,
            List<CityGraphRouter.RoutePoint> leg2
    ) {
        List<CityGraphRouter.RoutePoint> out = new ArrayList<>(leg1);
        for (int i = 0; i < leg2.size(); i++) {
            if (i == 0 && !out.isEmpty() && out.get(out.size() - 1).nodeId() == leg2.get(0).nodeId()) {
                continue;
            }
            out.add(leg2.get(i));
        }
        return out;
    }

    private static CityGraphRouter.RouteComparison emptyComparison() {
        var empty = new CityGraphRouter.RouteResult("A_STAR", false, List.of(), List.of(), 0, 0, 0, 1);
        return new CityGraphRouter.RouteComparison(empty, empty);
    }

    private static String normalizeSeverity(String sev) {
        if (sev == null || sev.isBlank()) return "TRAUMA";
        return sev.trim().toUpperCase();
    }

    private static String normalizeCapability(String cap, String severity) {
        if (cap != null && !cap.isBlank()) return cap.trim().toUpperCase();
        return switch (severity) {
            case "CRITICAL_CARDIAC" -> "CARDIAC";
            case "STROKE", "TRAUMA" -> "ALS";
            case "OBSTETRIC" -> "NEONATAL";
            default -> "BLS";
        };
    }
}
