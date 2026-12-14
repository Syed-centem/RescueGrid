package com.rescuegrid.repository;

import com.rescuegrid.domain.SosIncident;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface SosIncidentRepository extends JpaRepository<SosIncident, Long> {
    Optional<SosIncident> findByTrackingCode(String trackingCode);
    Optional<SosIncident> findByIdempotencyKey(String idempotencyKey);
    List<SosIncident> findByStatusInOrderByCreatedAtDesc(List<String> statuses);
    Optional<SosIncident> findFirstByAssignedAmbulanceIdAndStatusInOrderByCreatedAtDesc(Long ambulanceId, List<String> statuses);
}
