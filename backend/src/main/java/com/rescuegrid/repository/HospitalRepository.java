package com.rescuegrid.repository;

import com.rescuegrid.domain.Hospital;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import java.util.List;
import java.util.Optional;

public interface HospitalRepository extends JpaRepository<Hospital, Long> {

    @EntityGraph(attributePaths = {"capabilities", "beds"})
    @Query("SELECT DISTINCT h FROM Hospital h ORDER BY h.id ASC")
    List<Hospital> findAllWithCapabilitiesAndBeds();

    @EntityGraph(attributePaths = {"capabilities", "beds"})
    Optional<Hospital> findWithGraphById(Long id);

    Optional<Hospital> findByCode(String code);
}
