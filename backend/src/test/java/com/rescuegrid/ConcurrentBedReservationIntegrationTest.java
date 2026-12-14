package com.rescuegrid;

import com.rescuegrid.domain.HospitalBed;
import com.rescuegrid.repository.HospitalBedRepository;
import com.rescuegrid.service.HospitalService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class ConcurrentBedReservationIntegrationTest {

    @Autowired
    private HospitalService hospitalService;

    @Autowired
    private HospitalBedRepository bedRepository;

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void concurrentLastBedReservationAllowsExactlyOneWinner() throws Exception {
        long hospitalId = 4L;
        var generalBed = bedRepository.findByHospitalId(hospitalId).stream()
                .filter(b -> "GENERAL".equals(b.getBedType()))
                .findFirst()
                .orElseThrow();
        generalBed.setStatus("OCCUPIED");
        bedRepository.saveAndFlush(generalBed);

        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);

        List<Future<Optional<HospitalBed>>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            final int idx = i;
            Callable<Optional<HospitalBed>> task = () -> {
                ready.countDown();
                start.await();
                return hospitalService.reserveBedPessimistic(hospitalId, "ICU", 100L + idx, "test-thread-" + idx);
            };
            futures.add(pool.submit(task));
        }

        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();

        int reservedCount = 0;
        long reservedBedId = -1;
        for (Future<Optional<HospitalBed>> f : futures) {
            Optional<HospitalBed> res = f.get(10, TimeUnit.SECONDS);
            if (res.isPresent()) {
                reservedCount++;
                reservedBedId = res.get().getId();
            }
        }
        pool.shutdownNow();

        assertEquals(1, reservedCount, "Exactly one thread must win the single remaining ICU bed");
        assertTrue(reservedBedId > 0);
        long remainingAvailable = bedRepository.findByHospitalId(hospitalId).stream()
                .filter(b -> "AVAILABLE".equals(b.getStatus()))
                .count();
        assertEquals(0L, remainingAvailable);
    }
}
