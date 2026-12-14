package com.rescuegrid.repository;

import com.rescuegrid.domain.TrafficSignal;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface TrafficSignalRepository extends JpaRepository<TrafficSignal, Long> {
    List<TrafficSignal> findByNodeIdIn(List<Long> nodeIds);
    List<TrafficSignal> findByPreemptedIncidentId(Long incidentId);
}
