package com.rescuegrid.web;

import com.rescuegrid.core.network.TokenBucketRateLimiter;
import com.rescuegrid.domain.Ambulance;
import com.rescuegrid.domain.SosIncident;
import com.rescuegrid.repository.AmbulanceRepository;
import com.rescuegrid.repository.SosIncidentRepository;
import com.rescuegrid.service.DispatchService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/sos")
public class SosController {

    private final DispatchService dispatchService;
    private final SosIncidentRepository incidentRepo;
    private final AmbulanceRepository ambulanceRepo;
    private final TokenBucketRateLimiter rateLimiter;

    public SosController(
            DispatchService dispatchService,
            SosIncidentRepository incidentRepo,
            AmbulanceRepository ambulanceRepo,
            TokenBucketRateLimiter rateLimiter
    ) {
        this.dispatchService = dispatchService;
        this.incidentRepo = incidentRepo;
        this.ambulanceRepo = ambulanceRepo;
        this.rateLimiter = rateLimiter;
    }

    @PostMapping
    public ResponseEntity<?> submitSos(
            @RequestBody DispatchService.SosSubmissionRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "X-Stress-Bypass", required = false) String stressBypass,
            HttpServletRequest httpReq
    ) {
        String clientIp = httpReq.getRemoteAddr() == null ? "unknown" : httpReq.getRemoteAddr();
        String callerKey = request.callerPhone() == null ? "anon" : request.callerPhone();
        boolean ipOk = rateLimiter.tryConsume("ip:" + clientIp);
        boolean callerOk = rateLimiter.tryConsume("caller:" + callerKey);
        if (!ipOk || !callerOk) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(Map.of("error", "Rate limit exceeded by TokenBucketRateLimiter", "clientIp", clientIp));
        }

        var response = dispatchService.submitSos(request, idempotencyKey, "PUBLIC_SOS:" + clientIp);
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "incident", dispatchService.sanitizedIncidentPayload(response.incident()),
                "assignment", response.assignment() == null ? Map.of() : response.assignment(),
                "routePath", response.routePath(),
                "preemptedSignalIds", response.preemptedSignalIds(),
                "idempotentReplay", response.idempotentReplay()
        ));
    }

    @PostMapping("/mass-casualty")
    public ResponseEntity<?> submitMassCasualty(@RequestBody List<DispatchService.SosSubmissionRequest> requests) {
        return ResponseEntity.ok(Map.of(
                "allocations", dispatchService.allocateMassCasualty(requests, "MCI_DISPATCH")
        ));
    }

    @GetMapping("/{trackingCode}")
    public ResponseEntity<?> trackIncident(@PathVariable String trackingCode) {
        SosIncident inc = incidentRepo.findByTrackingCode(trackingCode)
                .orElseThrow(() -> new IllegalArgumentException("Tracking code not found: " + trackingCode));
        Ambulance amb = inc.getAssignedAmbulanceId() == null
                ? null
                : ambulanceRepo.findById(inc.getAssignedAmbulanceId()).orElse(null);
        return ResponseEntity.ok(Map.of(
                "incident", dispatchService.sanitizedIncidentPayload(inc),
                "ambulance", amb == null ? Map.of() : amb
        ));
    }
}
