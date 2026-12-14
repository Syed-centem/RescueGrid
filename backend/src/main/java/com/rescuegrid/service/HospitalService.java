package com.rescuegrid.service;

import com.rescuegrid.core.dsa.GeoUtils;
import com.rescuegrid.domain.Hospital;
import com.rescuegrid.domain.HospitalBed;
import com.rescuegrid.domain.HospitalCapability;
import com.rescuegrid.domain.PatientHandoffPacket;
import com.rescuegrid.repository.HospitalBedRepository;
import com.rescuegrid.repository.HospitalRepository;
import com.rescuegrid.repository.PatientHandoffPacketRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class HospitalService {

    public record HospitalView(
            long id,
            String code,
            String name,
            String address,
            double lat,
            double lng,
            String source,
            List<String> capabilities,
            List<BedView> beds,
            long availableBeds
    ) {
    }

    public record BedView(long id, String bedCode, String bedType, String status, Long reservedIncidentId) {
    }

    private final HospitalRepository hospitalRepo;
    private final HospitalBedRepository bedRepo;
    private final PatientHandoffPacketRepository handoffRepo;
    private final AuditWalService auditWalService;

    public HospitalService(
            HospitalRepository hospitalRepo,
            HospitalBedRepository bedRepo,
            PatientHandoffPacketRepository handoffRepo,
            AuditWalService auditWalService
    ) {
        this.hospitalRepo = hospitalRepo;
        this.bedRepo = bedRepo;
        this.handoffRepo = handoffRepo;
        this.auditWalService = auditWalService;
    }

    @Transactional(readOnly = true)
    public List<HospitalView> listAllHospitals() {
        return hospitalRepo.findAllWithCapabilitiesAndBeds().stream()
                .map(this::toView)
                .toList();
    }

    /**
     * Reserves a matching hospital bed using MySQL SELECT ... FOR UPDATE pessimistic row lock
     * so concurrent requests cannot double-book the last ICU/Trauma/Cardiac bed.
     */
    @Transactional
    public Optional<HospitalBed> reserveBedPessimistic(long hospitalId, String preferredBedType, Long incidentId, String actor) {
        List<HospitalBed> candidates = bedRepo.findAvailableForUpdate(hospitalId, preferredBedType);
        if (candidates.isEmpty()) {
            candidates = bedRepo.findAnyAvailableForUpdate(hospitalId);
        }
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        HospitalBed bed = candidates.get(0);
        bed.setStatus("RESERVED");
        bed.setReservedIncidentId(incidentId);
        bed.setUpdatedAt(Instant.now());
        HospitalBed saved = bedRepo.save(bed);

        auditWalService.recordAuditAndOutbox(
                "BED_UPDATED",
                actor,
                "HospitalBed:" + saved.getId(),
                "/topic/hospital",
                Map.of(
                        "hospitalId", hospitalId,
                        "bedId", saved.getId(),
                        "bedCode", saved.getBedCode(),
                        "bedType", saved.getBedType(),
                        "status", saved.getStatus(),
                        "incidentId", incidentId == null ? 0L : incidentId
                )
        );
        return Optional.of(saved);
    }

    @Transactional
    public HospitalBed releaseOrToggleBed(long hospitalId, long bedId, String newStatus, String actor) {
        HospitalBed bed = bedRepo.findByIdForUpdate(bedId)
                .orElseThrow(() -> new IllegalArgumentException("Bed not found: " + bedId));
        if (!bed.getHospital().getId().equals(hospitalId)) {
            throw new SecurityException("Bed does not belong to hospital " + hospitalId);
        }
        String target = (newStatus == null || newStatus.isBlank())
                ? ("AVAILABLE".equals(bed.getStatus()) ? "OCCUPIED" : "AVAILABLE")
                : newStatus.toUpperCase();
        bed.setStatus(target);
        if ("AVAILABLE".equals(target)) {
            bed.setReservedIncidentId(null);
        }
        bed.setUpdatedAt(Instant.now());
        HospitalBed saved = bedRepo.save(bed);

        auditWalService.recordAuditAndOutbox(
                "BED_UPDATED",
                actor,
                "HospitalBed:" + saved.getId(),
                "/topic/hospital",
                Map.of(
                        "hospitalId", hospitalId,
                        "bedId", saved.getId(),
                        "bedCode", saved.getBedCode(),
                        "bedType", saved.getBedType(),
                        "status", saved.getStatus()
                )
        );
        return saved;
    }

    @Transactional(readOnly = true)
    public Hospital selectBestHospital(double lat, double lng, String requiredCapability) {
        List<Hospital> all = hospitalRepo.findAllWithCapabilitiesAndBeds();
        return all.stream()
                .sorted(Comparator.comparingDouble(h -> {
                    boolean hasCap = h.getCapabilities().stream()
                            .anyMatch(c -> GeoUtils.supportsCapability(c.getCapability(), requiredCapability));
                    long avail = h.getBeds().stream().filter(b -> "AVAILABLE".equals(b.getStatus())).count();
                    double dist = GeoUtils.haversineMeters(lat, lng, h.getLat(), h.getLng());
                    return dist + (hasCap ? 0.0 : 25_000.0) + (avail > 0 ? 0.0 : 15_000.0);
                }))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No hospitals available"));
    }

    @Transactional(readOnly = true)
    public List<PatientHandoffPacket> listHandoffs(Long hospitalId) {
        if (hospitalId != null) {
            return handoffRepo.findByHospitalIdOrderByUpdatedAtDesc(hospitalId);
        }
        return handoffRepo.findAllByOrderByUpdatedAtDesc();
    }

    public static String mapCapabilityToBedType(String capability) {
        if (capability == null) return "GENERAL";
        return switch (capability.toUpperCase()) {
            case "CARDIAC" -> "CARDIAC";
            case "TRAUMA" -> "TRAUMA";
            case "NEONATAL" -> "NEONATAL";
            case "ALS" -> "ICU";
            default -> "GENERAL";
        };
    }

    private HospitalView toView(Hospital h) {
        List<String> caps = h.getCapabilities().stream().map(HospitalCapability::getCapability).sorted().toList();
        List<BedView> beds = h.getBeds().stream()
                .sorted(Comparator.comparing(HospitalBed::getId))
                .map(b -> new BedView(b.getId(), b.getBedCode(), b.getBedType(), b.getStatus(), b.getReservedIncidentId()))
                .toList();
        long avail = beds.stream().filter(b -> "AVAILABLE".equals(b.status())).count();
        return new HospitalView(
                h.getId(), h.getCode(), h.getName(), h.getAddress(),
                h.getLat(), h.getLng(), h.getSource(), caps, beds, avail
        );
    }
}
