package com.rescuegrid.web;

import com.rescuegrid.config.JwtAuthenticationFilter.RescuePrincipal;
import com.rescuegrid.core.network.AmbulanceHeartbeatMonitor;
import com.rescuegrid.service.DispatchService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/dispatch")
public class DispatchController {

    public record UpgradeSeverityRequest(String severity) {
    }

    private final DispatchService dispatchService;
    private final AmbulanceHeartbeatMonitor heartbeatMonitor;

    public DispatchController(DispatchService dispatchService, AmbulanceHeartbeatMonitor heartbeatMonitor) {
        this.dispatchService = dispatchService;
        this.heartbeatMonitor = heartbeatMonitor;
    }

    @GetMapping("/state")
    public Map<String, Object> getCommandState() {
        return dispatchService.getCommandStateSnapshot();
    }

    @PatchMapping("/incidents/{id}/severity")
    public Map<String, Object> upgradeSeverity(
            @PathVariable long id,
            @RequestBody UpgradeSeverityRequest req,
            Authentication auth
    ) {
        String actor = (auth != null && auth.getPrincipal() instanceof RescuePrincipal p) ? p.username() : "DISPATCHER";
        var updated = dispatchService.upgradeSeverity(id, req.severity(), actor);
        return dispatchService.sanitizedIncidentPayload(updated);
    }

    @PostMapping("/incidents/{id}/route-compare")
    public Object compareRoute(@PathVariable long id) {
        return dispatchService.compareRouteForIncident(id);
    }

    @PostMapping("/units/{ambulanceId}/fence-redispatch")
    public Map<String, Object> fenceAndRedispatch(@PathVariable long ambulanceId) {
        int newEpoch = heartbeatMonitor.forceFenceUnit(ambulanceId);
        dispatchService.reDispatchFencedUnit(ambulanceId, newEpoch);
        return Map.of("ambulanceId", ambulanceId, "newEpoch", newEpoch, "redispatched", true);
    }
}
