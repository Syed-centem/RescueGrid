package com.rescuegrid.service;

import com.rescuegrid.core.dsa.CityGraphRouter;
import com.rescuegrid.core.dsa.GeoUtils;
import com.rescuegrid.core.dsa.LocationSearchTrie;
import com.rescuegrid.core.network.WebSocketDeltaBroadcaster;
import com.rescuegrid.domain.Hospital;
import com.rescuegrid.domain.RoadEdge;
import com.rescuegrid.domain.RoadNode;
import com.rescuegrid.domain.TrafficSignal;
import com.rescuegrid.repository.HospitalRepository;
import com.rescuegrid.repository.RoadEdgeRepository;
import com.rescuegrid.repository.RoadNodeRepository;
import com.rescuegrid.repository.TrafficSignalRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class OsmRoadGraphLoader {

    public record LoadRegionResult(
            String source,
            int nodesLoaded,
            int edgesLoaded,
            boolean circuitBreakerFallback,
            double minLat,
            double minLng,
            double maxLat,
            double maxLng
    ) {
    }

    private final RoadNodeRepository nodeRepo;
    private final RoadEdgeRepository edgeRepo;
    private final HospitalRepository hospitalRepo;
    private final TrafficSignalRepository signalRepo;
    private final CityGraphRouter router;
    private final LocationSearchTrie trie;
    private final CircuitBreaker circuitBreaker;
    private final WebSocketDeltaBroadcaster broadcaster;
    private final JsonMapper jsonMapper;
    private final String overpassUrl;
    private final int timeoutMs;
    private final HttpClient httpClient;

    private volatile String currentSource = "SEEDED_REAL_OSM";

    public OsmRoadGraphLoader(
            RoadNodeRepository nodeRepo,
            RoadEdgeRepository edgeRepo,
            HospitalRepository hospitalRepo,
            TrafficSignalRepository signalRepo,
            CityGraphRouter router,
            LocationSearchTrie trie,
            CircuitBreaker overpassCircuitBreaker,
            WebSocketDeltaBroadcaster broadcaster,
            JsonMapper jsonMapper,
            @Value("${rescuegrid.overpass.url:https://overpass-api.de/api/interpreter}") String overpassUrl,
            @Value("${rescuegrid.overpass.timeout-ms:12000}") int timeoutMs
    ) {
        this.nodeRepo = nodeRepo;
        this.edgeRepo = edgeRepo;
        this.hospitalRepo = hospitalRepo;
        this.signalRepo = signalRepo;
        this.router = router;
        this.trie = trie;
        this.circuitBreaker = overpassCircuitBreaker;
        this.broadcaster = broadcaster;
        this.jsonMapper = jsonMapper;
        this.overpassUrl = overpassUrl;
        this.timeoutMs = timeoutMs;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.min(6000, timeoutMs)))
                .build();
    }

    @Transactional(readOnly = true)
    public void loadFromDatabaseIntoMemory() {
        List<RoadNode> dbNodes = nodeRepo.findAll();
        List<RoadEdge> dbEdges = edgeRepo.findAll();
        List<Hospital> hospitals = hospitalRepo.findAll();

        List<CityGraphRouter.GraphNode> graphNodes = dbNodes.stream()
                .map(n -> new CityGraphRouter.GraphNode(n.getId(), n.getName(), n.getLat(), n.getLng()))
                .toList();
        List<CityGraphRouter.GraphEdge> graphEdges = dbEdges.stream()
                .map(e -> new CityGraphRouter.GraphEdge(
                        e.getId(),
                        e.getFromNodeId(),
                        e.getToNodeId(),
                        e.getStreetName(),
                        e.getDistanceMeters(),
                        e.getTravelTimeSec(),
                        e.isBlocked()
                ))
                .toList();

        router.rebuild(graphNodes, graphEdges);

        List<LocationSearchTrie.LocationEntry> trieEntries = new ArrayList<>();
        for (Hospital h : hospitals) {
            trieEntries.add(new LocationSearchTrie.LocationEntry(h.getName(), "HOSPITAL", h.getLat(), h.getLng()));
        }
        for (RoadNode n : dbNodes) {
            if (n.getName() != null && !n.getName().isBlank()) {
                trieEntries.add(new LocationSearchTrie.LocationEntry(n.getName(), n.getNodeType(), n.getLat(), n.getLng()));
            }
        }
        Map<Long, RoadNode> nodeMap = new HashMap<>();
        for (RoadNode n : dbNodes) {
            nodeMap.put(n.getId(), n);
        }
        Set<String> seenStreets = new HashSet<>();
        for (RoadEdge e : dbEdges) {
            if (e.getStreetName() != null && !e.getStreetName().isBlank() && seenStreets.add(e.getStreetName())) {
                RoadNode from = nodeMap.get(e.getFromNodeId());
                if (from != null) {
                    trieEntries.add(new LocationSearchTrie.LocationEntry(e.getStreetName(), "STREET", from.getLat(), from.getLng()));
                }
            }
        }
        trie.rebuild(trieEntries);
        if (!dbNodes.isEmpty()) {
            boolean anyLive = dbNodes.stream().anyMatch(n -> "LIVE_OVERPASS".equals(n.getSource()));
            currentSource = anyLive ? "LIVE_OVERPASS" : "SEEDED_REAL_OSM";
        }
    }

    @Transactional
    public LoadRegionResult loadRegionFromOverpass(double minLat, double minLng, double maxLat, double maxLng) {
        // Clamp bounding box to ~0.05 deg span to avoid Overpass overload
        double cMinLat = Math.min(minLat, maxLat);
        double cMaxLat = Math.min(cMinLat + 0.06, Math.max(minLat, maxLat));
        double cMinLng = Math.min(minLng, maxLng);
        double cMaxLng = Math.min(cMinLng + 0.06, Math.max(minLng, maxLng));

        return circuitBreaker.execute(
                () -> fetchAndPersistOverpass(cMinLat, cMinLng, cMaxLat, cMaxLng),
                () -> {
                    loadFromDatabaseIntoMemory();
                    return new LoadRegionResult(
                            currentSource,
                            router.getNodeCount(),
                            router.getEdgeCount(),
                            true,
                            cMinLat, cMinLng, cMaxLat, cMaxLng
                    );
                }
        );
    }

    private LoadRegionResult fetchAndPersistOverpass(double minLat, double minLng, double maxLat, double maxLng) {
        try {
            String ql = String.format(
                    "[out:json][timeout:10];way[\"highway\"~\"^(motorway|trunk|primary|secondary|tertiary|residential)$\"](%f,%f,%f,%f);(._;>;);out body;",
                    minLat, minLng, maxLat, maxLng
            );
            String body = "data=" + URLEncoder.encode(ql, StandardCharsets.UTF_8);
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(overpassUrl))
                    .timeout(Duration.ofMillis(timeoutMs))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .header("User-Agent", "RescueGrid-Emergency-Dispatch/1.0")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IllegalStateException("Overpass HTTP " + response.statusCode());
            }

            JsonNode root = jsonMapper.readTree(response.body());
            JsonNode elements = root.get("elements");
            if (elements == null || !elements.isArray() || elements.isEmpty()) {
                throw new IllegalStateException("Empty Overpass response");
            }

            Map<Long, double[]> rawNodes = new HashMap<>();
            Map<Long, String> rawNodeNames = new HashMap<>();
            List<JsonNode> ways = new ArrayList<>();

            for (JsonNode el : elements) {
                String type = el.path("type").asString("");
                if ("node".equals(type)) {
                    long osmId = el.path("id").asLong();
                    double lat = el.path("lat").asDouble();
                    double lng = el.path("lon").asDouble();
                    rawNodes.put(osmId, new double[]{lat, lng});
                    String name = el.path("tags").path("name").asString("");
                    if (!name.isBlank()) {
                        rawNodeNames.put(osmId, name);
                    }
                } else if ("way".equals(type)) {
                    ways.add(el);
                }
            }

            if (ways.isEmpty() || rawNodes.isEmpty()) {
                throw new IllegalStateException("No drivable OSM ways found in bounding box");
            }

            // Persist new LIVE_OVERPASS graph cleanly
            signalRepo.deleteAllInBatch();
            edgeRepo.deleteAllInBatch();
            nodeRepo.deleteAllInBatch();

            Map<Long, RoadNode> savedNodesByOsm = new HashMap<>();
            List<RoadNode> toSaveNodes = new ArrayList<>();
            Set<Long> usedOsmNodeIds = new HashSet<>();

            for (JsonNode w : ways) {
                JsonNode nds = w.path("nodes");
                for (JsonNode nd : nds) {
                    long osmId = nd.asLong();
                    if (rawNodes.containsKey(osmId) && usedOsmNodeIds.add(osmId)) {
                        double[] ll = rawNodes.get(osmId);
                        RoadNode rn = new RoadNode();
                        rn.setOsmNodeId(osmId);
                        rn.setName(rawNodeNames.getOrDefault(osmId, null));
                        rn.setLat(ll[0]);
                        rn.setLng(ll[1]);
                        rn.setNodeType("INTERSECTION");
                        rn.setSource("LIVE_OVERPASS");
                        toSaveNodes.add(rn);
                    }
                }
                if (toSaveNodes.size() >= 1500) {
                    break;
                }
            }

            List<RoadNode> persistedNodes = nodeRepo.saveAll(toSaveNodes);
            for (RoadNode rn : persistedNodes) {
                savedNodesByOsm.put(rn.getOsmNodeId(), rn);
            }

            List<RoadEdge> edgesToSave = new ArrayList<>();
            for (JsonNode w : ways) {
                JsonNode tags = w.path("tags");
                String streetName = tags.path("name").asString("Unnamed Road");
                String highway = tags.path("highway").asString("residential");
                boolean oneWay = "yes".equalsIgnoreCase(tags.path("oneway").asString("no"));
                double speedKmh = switch (highway) {
                    case "motorway", "trunk" -> 70.0;
                    case "primary" -> 50.0;
                    case "secondary" -> 45.0;
                    case "tertiary" -> 40.0;
                    default -> 32.0;
                };

                JsonNode nds = w.path("nodes");
                for (int i = 0; i + 1 < nds.size(); i++) {
                    RoadNode from = savedNodesByOsm.get(nds.get(i).asLong());
                    RoadNode to = savedNodesByOsm.get(nds.get(i + 1).asLong());
                    if (from == null || to == null || from.getId().equals(to.getId())) {
                        continue;
                    }
                    if (from.getName() == null && !"Unnamed Road".equals(streetName)) {
                        from.setName(streetName + " @ " + from.getOsmNodeId());
                    }
                    double dist = Math.max(5.0, GeoUtils.haversineMeters(from.getLat(), from.getLng(), to.getLat(), to.getLng()));
                    double travelSec = dist / (speedKmh / 3.6);
                    edgesToSave.add(makeEdge(from.getId(), to.getId(), streetName, highway, dist, speedKmh, travelSec, oneWay));
                    if (!oneWay) {
                        edgesToSave.add(makeEdge(to.getId(), from.getId(), streetName, highway, dist, speedKmh, travelSec, false));
                    }
                }
                if (edgesToSave.size() >= 3500) {
                    break;
                }
            }

            nodeRepo.saveAll(persistedNodes);
            List<RoadEdge> persistedEdges = edgeRepo.saveAll(edgesToSave);

            // Seed traffic signals at key intersections of the newly loaded region
            List<TrafficSignal> signals = new ArrayList<>();
            int step = Math.max(1, persistedNodes.size() / 10);
            for (int i = 0; i < persistedNodes.size() && signals.size() < 10; i += step) {
                RoadNode rn = persistedNodes.get(i);
                TrafficSignal sig = new TrafficSignal();
                sig.setNodeId(rn.getId());
                sig.setIntersectionName(rn.getName() != null ? rn.getName() : "Signal #" + rn.getOsmNodeId());
                sig.setLat(rn.getLat());
                sig.setLng(rn.getLng());
                sig.setState("NORMAL");
                signals.add(sig);
            }
            signalRepo.saveAll(signals);

            currentSource = "LIVE_OVERPASS";
            loadFromDatabaseIntoMemory();

            LoadRegionResult result = new LoadRegionResult(
                    "LIVE_OVERPASS",
                    persistedNodes.size(),
                    persistedEdges.size(),
                    false,
                    minLat, minLng, maxLat, maxLng
            );
            broadcaster.publish("/topic/map", "GRAPH_UPDATED", result);
            return result;
        } catch (Exception ex) {
            throw new RuntimeException("Overpass load failed: " + ex.getMessage(), ex);
        }
    }

    private static RoadEdge makeEdge(long fromId, long toId, String street, String highway,
                                     double dist, double speedKmh, double travelSec, boolean oneWay) {
        RoadEdge e = new RoadEdge();
        e.setFromNodeId(fromId);
        e.setToNodeId(toId);
        e.setStreetName(street);
        e.setHighwayType(highway);
        e.setDistanceMeters(dist);
        e.setSpeedLimitKmh(speedKmh);
        e.setTravelTimeSec(travelSec);
        e.setBlocked(false);
        e.setOneWay(oneWay);
        e.setSource("LIVE_OVERPASS");
        return e;
    }

    public String getCurrentSource() {
        return currentSource;
    }
}
