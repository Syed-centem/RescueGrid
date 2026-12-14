package com.rescuegrid.repository;

import com.rescuegrid.domain.PatientHandoffPacket;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface PatientHandoffPacketRepository extends JpaRepository<PatientHandoffPacket, Long> {
    Optional<PatientHandoffPacket> findByIncidentId(Long incidentId);
    List<PatientHandoffPacket> findByHospitalIdOrderByUpdatedAtDesc(Long hospitalId);
    List<PatientHandoffPacket> findAllByOrderByUpdatedAtDesc();
}
