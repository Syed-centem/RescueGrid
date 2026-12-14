package com.rescuegrid.repository;

import com.rescuegrid.domain.DispatchAssignment;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface DispatchAssignmentRepository extends JpaRepository<DispatchAssignment, Long> {
    List<DispatchAssignment> findByIncidentIdOrderByCreatedAtDesc(Long incidentId);
}
