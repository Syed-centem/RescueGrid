package com.rescuegrid.web;

import com.rescuegrid.config.JwtAuthenticationFilter.RescuePrincipal;
import com.rescuegrid.service.TelemetryService;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
public class TelemetryController {

    private final TelemetryService telemetryService;

    public TelemetryController(TelemetryService telemetryService) {
        this.telemetryService = telemetryService;
    }

    @PostMapping("/api/telemetry/bridge-frame")
    public Map<String, Object> bridgeFrame(
            @RequestBody TelemetryService.BridgeFrameRequest req,
            Authentication auth
    ) throws IOException {
        assertUnitOwnership(auth, req.ambulanceId());
        return telemetryService.bridgeFrameViaTcp(req);
    }

    @PostMapping("/api/responder/status")
    public Map<String, Object> updateStatus(
            @RequestBody TelemetryService.ResponderStatusRequest req,
            Authentication auth
    ) {
        assertUnitOwnership(auth, req.ambulanceId());
        String actor = principalName(auth);
        return telemetryService.updateResponderStatus(req, actor);
    }

    @PostMapping("/api/responder/handoff")
    public Object submitHandoff(
            @RequestBody TelemetryService.HandoffRequest req,
            Authentication auth
    ) {
        assertUnitOwnership(auth, req.ambulanceId());
        return telemetryService.submitHandoffPacket(req, principalName(auth));
    }

    @PostMapping("/api/responder/offline-sync")
    public Map<String, Object> offlineSync(
            @RequestBody List<TelemetryService.OfflineMutationDto> mutations,
            Authentication auth
    ) {
        for (TelemetryService.OfflineMutationDto m : mutations) {
            assertUnitOwnership(auth, m.ambulanceId());
        }
        return telemetryService.reconcileOfflineMutations(mutations, principalName(auth));
    }

    private static void assertUnitOwnership(Authentication auth, long ambulanceId) {
        if (auth != null && auth.getPrincipal() instanceof RescuePrincipal p) {
            if ("PARAMEDIC".equals(p.role()) && p.ambulanceId() != null && p.ambulanceId() != ambulanceId) {
                throw new AccessDeniedException("Paramedic assigned to unit " + p.ambulanceId() + " cannot control unit " + ambulanceId);
            }
        }
    }

    private static String principalName(Authentication auth) {
        return (auth != null && auth.getPrincipal() instanceof RescuePrincipal p) ? p.username() : "PARAMEDIC";
    }
}
