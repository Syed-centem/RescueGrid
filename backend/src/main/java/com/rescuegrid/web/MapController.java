package com.rescuegrid.web;

import com.rescuegrid.config.JwtAuthenticationFilter.RescuePrincipal;
import com.rescuegrid.core.dsa.LocationSearchTrie;
import com.rescuegrid.domain.RoadEdge;
import com.rescuegrid.domain.RoadNode;
import com.rescuegrid.repository.RoadEdgeRepository;
import com.rescuegrid.repository.RoadNodeRepository;
import com.rescuegrid.repository.TrafficSignalRepository;
import com.rescuegrid.service.DispatchService;
import com.rescuegrid.service.HospitalService;
import com.rescuegrid.service.OsmRoadGraphLoader;
import com.rescuegrid.repository.AmbulanceRepository;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/map")
public class MapController {

    public record BlockEdgeRequest(boolean blocked) {
    }

    private final RoadNodeRepository nodeRepo;
    private final RoadEdgeRepository edgeRepo;
    private final TrafficSignalRepository signalRepo;
    private final AmbulanceRepository ambulanceRepo;
    private final HospitalService hospitalService;
    private final OsmRoadGraphLoader roadGraphLoader;
    private final LocationSearchTrie searchTrie;
    private final DispatchService dispatchService;

    public MapController(
            RoadNodeRepository nodeRepo,
            RoadEdgeRepository edgeRepo,
            TrafficSignalRepository signalRepo,
            AmbulanceRepository ambulanceRepo,
            HospitalService hospitalService,
            OsmRoadGraphLoader roadGraphLoader,
            LocationSearchTrie searchTrie,
            DispatchService dispatchService
    ) {
        this.nodeRepo = nodeRepo;
        this.edgeRepo = edgeRepo;
        this.signalRepo = signalRepo;
        this.ambulanceRepo = ambulanceRepo;
        this.hospitalService = hospitalService;
        this.roadGraphLoader = roadGraphLoader;
        this.searchTrie = searchTrie;
        this.dispatchService = dispatchService;
    }

    @GetMapping("/graph")
    public Map<String, Object> getGraph() {
        List<RoadNode> nodes = nodeRepo.findAll();
        List<RoadEdge> edges = edgeRepo.findAll();
        return Map.of(
                "source", roadGraphLoader.getCurrentSource(),
                "nodes", nodes,
                "edges", edges,
                "signals", signalRepo.findAll(),
                "hospitals", hospitalService.listAllHospitals(),
                "ambulances", ambulanceRepo.findAll()
        );
    }

    @PostMapping("/load-region")
    public OsmRoadGraphLoader.LoadRegionResult loadRegion(
            @RequestParam double minLat,
            @RequestParam double minLng,
            @RequestParam double maxLat,
            @RequestParam double maxLng
    ) {
        return roadGraphLoader.loadRegionFromOverpass(minLat, minLng, maxLat, maxLng);
    }

    @PatchMapping("/edges/{edgeId}/block")
    public Map<String, Object> toggleEdgeBlock(
            @PathVariable long edgeId,
            @RequestBody BlockEdgeRequest req,
            Authentication auth
    ) {
        String actor = (auth != null && auth.getPrincipal() instanceof RescuePrincipal p) ? p.username() : "DISPATCHER";
        return dispatchService.toggleRoadBlock(edgeId, req.blocked(), actor);
    }

    @GetMapping("/search")
    public List<LocationSearchTrie.SearchMatch> searchLocations(
            @RequestParam(name = "q", defaultValue = "") String query,
            @RequestParam(defaultValue = "8") int limit
    ) {
        return searchTrie.search(query, Math.min(20, Math.max(1, limit)));
    }
}
