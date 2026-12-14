package com.rescuegrid.config;

import com.rescuegrid.core.dsa.AmbulanceQuadTree;
import com.rescuegrid.core.dsa.EmergencyDispatchHeap;
import com.rescuegrid.core.network.AmbulanceHeartbeatMonitor;
import com.rescuegrid.core.network.TelemetryFrameCodec;
import com.rescuegrid.core.os.MappedWalLogger;
import com.rescuegrid.domain.Ambulance;
import com.rescuegrid.domain.SosIncident;
import com.rescuegrid.domain.User;
import com.rescuegrid.repository.AmbulanceRepository;
import com.rescuegrid.repository.SosIncidentRepository;
import com.rescuegrid.repository.UserRepository;
import com.rescuegrid.service.AuditWalService;
import com.rescuegrid.service.OsmRoadGraphLoader;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class DataInitializer implements ApplicationRunner {

    private final UserRepository userRepo;
    private final PasswordEncoder passwordEncoder;
    private final OsmRoadGraphLoader roadGraphLoader;
    private final AmbulanceRepository ambulanceRepo;
    private final SosIncidentRepository incidentRepo;
    private final AmbulanceQuadTree quadTree;
    private final EmergencyDispatchHeap dispatchHeap;
    private final AmbulanceHeartbeatMonitor heartbeatMonitor;
    private final TelemetryFrameCodec frameCodec;
    private final MappedWalLogger walLogger;
    private final AuditWalService auditWalService;

    public DataInitializer(
            UserRepository userRepo,
            PasswordEncoder passwordEncoder,
            OsmRoadGraphLoader roadGraphLoader,
            AmbulanceRepository ambulanceRepo,
            SosIncidentRepository incidentRepo,
            AmbulanceQuadTree quadTree,
            EmergencyDispatchHeap dispatchHeap,
            AmbulanceHeartbeatMonitor heartbeatMonitor,
            TelemetryFrameCodec frameCodec,
            MappedWalLogger walLogger,
            AuditWalService auditWalService
    ) {
        this.userRepo = userRepo;
        this.passwordEncoder = passwordEncoder;
        this.roadGraphLoader = roadGraphLoader;
        this.ambulanceRepo = ambulanceRepo;
        this.incidentRepo = incidentRepo;
        this.quadTree = quadTree;
        this.dispatchHeap = dispatchHeap;
        this.heartbeatMonitor = heartbeatMonitor;
        this.frameCodec = frameCodec;
        this.walLogger = walLogger;
        this.auditWalService = auditWalService;
    }

    @Override
    public void run(ApplicationArguments args) {
        seedUser("dispatcher", "RescueDispatch2026!", "DISPATCHER", "Alex Morgan (Lead Dispatcher)", null, null);
        seedUser("paramedic1", "RescueMedic2026!", "PARAMEDIC", "Dr. Elena Vance (RG-ALS-01)", null, 1L);
        seedUser("paramedic2", "RescueMedic2026!", "PARAMEDIC", "Marcus Chen (RG-ALS-02)", null, 2L);
        seedUser("hospital1", "RescueHosp2026!", "HOSPITAL_ADMIN", "ZSFG ER Charge Nurse", 1L, null);
        seedUser("admin", "RescueAdmin2026!", "SYSTEM_ADMIN", "RescueGrid SRE Admin", null, null);

        auditWalService.initChainHead();
        walLogger.replayUncommitted();
        roadGraphLoader.loadFromDatabaseIntoMemory();

        List<Ambulance> ambulances = ambulanceRepo.findAll();
        quadTree.rebuild(ambulances.stream()
                .map(a -> new AmbulanceQuadTree.AmbulancePoint(
                        a.getId(), a.getCallSign(), a.getCapability(), a.getStatus(),
                        a.getLat(), a.getLng(), a.getSpeedKmh(), a.getFencingEpoch()
                ))
                .toList());

        for (Ambulance a : ambulances) {
            boolean active = !"AVAILABLE".equals(a.getStatus()) && !"OFFLINE".equals(a.getStatus());
            heartbeatMonitor.registerUnit(a.getId(), a.getFencingEpoch(), active);
            frameCodec.seedLastSeq(a.getId(), a.getLastSeqNo());
        }

        List<SosIncident> activeIncidents = incidentRepo.findByStatusInOrderByCreatedAtDesc(
                List.of("PENDING", "DISPATCHED", "ON_SCENE", "TRANSPORTING")
        );
        for (SosIncident inc : activeIncidents) {
            dispatchHeap.pushOrUpdate(new EmergencyDispatchHeap.IncidentPriorityItem(
                    inc.getId(),
                    inc.getTrackingCode(),
                    inc.getSeverity(),
                    inc.getEtaSeconds() == null ? 300 : inc.getEtaSeconds(),
                    inc.getCreatedAt()
            ));
        }
    }

    private void seedUser(String username, String rawPass, String role, String fullName, Long hospitalId, Long ambulanceId) {
        if (userRepo.findByUsername(username).isPresent()) {
            return;
        }
        User u = new User();
        u.setUsername(username);
        u.setPasswordHash(passwordEncoder.encode(rawPass));
        u.setRole(role);
        u.setFullName(fullName);
        u.setHospitalId(hospitalId);
        u.setAmbulanceId(ambulanceId);
        userRepo.save(u);
    }
}
