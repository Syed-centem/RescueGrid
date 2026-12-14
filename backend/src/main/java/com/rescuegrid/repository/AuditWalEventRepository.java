package com.rescuegrid.repository;

import com.rescuegrid.domain.AuditWalEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface AuditWalEventRepository extends JpaRepository<AuditWalEvent, Long> {
    Optional<AuditWalEvent> findTopByOrderByIdDesc();
}
