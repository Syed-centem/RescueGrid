package com.rescuegrid.repository;

import com.rescuegrid.domain.OutboxEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.util.List;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, Long> {
    List<OutboxEvent> findTop100ByPublishedFalseOrderBySeqNoAsc();
    List<OutboxEvent> findBySeqNoGreaterThanOrderBySeqNoAsc(Long seqNo);

    @Query("SELECT COALESCE(MAX(e.seqNo), 0) FROM OutboxEvent e")
    long findMaxSeqNo();
}
