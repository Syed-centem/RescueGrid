package com.rescuegrid.repository;

import com.rescuegrid.domain.OfflineSyncMutation;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface OfflineSyncMutationRepository extends JpaRepository<OfflineSyncMutation, Long> {
    Optional<OfflineSyncMutation> findByIdempotencyKey(String idempotencyKey);
}
