package com.rescuegrid.repository;

import com.rescuegrid.domain.RoadEdge;
import com.rescuegrid.domain.RoadNode;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface RoadNodeRepository extends JpaRepository<RoadNode, Long> {
    Optional<RoadNode> findByOsmNodeId(Long osmNodeId);
}
