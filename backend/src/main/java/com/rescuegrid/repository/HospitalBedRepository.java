package com.rescuegrid.repository;

import com.rescuegrid.domain.HospitalBed;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;
import java.util.Optional;

public interface HospitalBedRepository extends JpaRepository<HospitalBed, Long> {

    /**
     * Pessimistic row-level lock (SELECT ... FOR UPDATE) preventing double-booking
     * of the last ICU/Trauma/Cardiac bed under concurrent requests.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM HospitalBed b WHERE b.hospital.id = :hospitalId AND b.bedType = :bedType AND b.status = 'AVAILABLE' ORDER BY b.id ASC")
    List<HospitalBed> findAvailableForUpdate(@Param("hospitalId") Long hospitalId, @Param("bedType") String bedType);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM HospitalBed b WHERE b.hospital.id = :hospitalId AND b.status = 'AVAILABLE' ORDER BY b.id ASC")
    List<HospitalBed> findAnyAvailableForUpdate(@Param("hospitalId") Long hospitalId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM HospitalBed b WHERE b.id = :bedId")
    Optional<HospitalBed> findByIdForUpdate(@Param("bedId") Long bedId);

    List<HospitalBed> findByHospitalId(Long hospitalId);
}
