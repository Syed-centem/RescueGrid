package com.rescuegrid.repository;

import com.rescuegrid.domain.Ambulance;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface AmbulanceRepository extends JpaRepository<Ambulance, Long> {
    Optional<Ambulance> findByCallSign(String callSign);
    List<Ambulance> findByStatusOrderByIdAsc(String status);
}
