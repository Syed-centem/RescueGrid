package com.rescuegrid.web;

import com.rescuegrid.config.JwtAuthenticationFilter.RescuePrincipal;
import com.rescuegrid.domain.HospitalBed;
import com.rescuegrid.service.HospitalService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/hospitals")
public class HospitalController {

    public record ReserveBedRequest(String bedType, Long incidentId) {
    }

    public record ReleaseBedRequest(String status) {
    }

    private final HospitalService hospitalService;

    public HospitalController(HospitalService hospitalService) {
        this.hospitalService = hospitalService;
    }

    @GetMapping
    public Object listHospitals() {
        return hospitalService.listAllHospitals();
    }

    @GetMapping("/handoffs")
    public Object listHandoffs(@RequestParam(required = false) Long hospitalId) {
        return hospitalService.listHandoffs(hospitalId);
    }

    @PostMapping("/{hospitalId}/beds/reserve")
    public ResponseEntity<?> reserveBed(
            @PathVariable long hospitalId,
            @RequestBody(required = false) ReserveBedRequest req,
            Authentication auth
    ) {
        assertHospitalOwnership(auth, hospitalId);
        String bedType = (req != null && req.bedType() != null && !req.bedType().isBlank()) ? req.bedType() : "ICU";
        Long incidentId = req == null ? null : req.incidentId();
        Optional<HospitalBed> reserved = hospitalService.reserveBedPessimistic(
                hospitalId, bedType, incidentId, principalName(auth)
        );
        if (reserved.isEmpty()) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("reserved", false, "reason", "No available beds at hospital " + hospitalId));
        }
        HospitalBed bed = reserved.get();
        return ResponseEntity.ok(Map.of(
                "reserved", true,
                "bedId", bed.getId(),
                "bedCode", bed.getBedCode(),
                "bedType", bed.getBedType(),
                "status", bed.getStatus()
        ));
    }

    @PostMapping("/{hospitalId}/beds/{bedId}/release")
    public ResponseEntity<?> releaseOrToggleBed(
            @PathVariable long hospitalId,
            @PathVariable long bedId,
            @RequestBody(required = false) ReleaseBedRequest req,
            Authentication auth
    ) {
        assertHospitalOwnership(auth, hospitalId);
        String target = req == null ? null : req.status();
        HospitalBed bed = hospitalService.releaseOrToggleBed(hospitalId, bedId, target, principalName(auth));
        return ResponseEntity.ok(Map.of(
                "bedId", bed.getId(),
                "bedCode", bed.getBedCode(),
                "bedType", bed.getBedType(),
                "status", bed.getStatus()
        ));
    }

    private static void assertHospitalOwnership(Authentication auth, long hospitalId) {
        if (auth != null && auth.getPrincipal() instanceof RescuePrincipal p) {
            if ("HOSPITAL_ADMIN".equals(p.role()) && p.hospitalId() != null && p.hospitalId() != hospitalId) {
                throw new AccessDeniedException("Hospital admin for hospital " + p.hospitalId() + " cannot mutate hospital " + hospitalId);
            }
        }
    }

    private static String principalName(Authentication auth) {
        return (auth != null && auth.getPrincipal() instanceof RescuePrincipal p) ? p.username() : "HOSPITAL_ADMIN";
    }
}
