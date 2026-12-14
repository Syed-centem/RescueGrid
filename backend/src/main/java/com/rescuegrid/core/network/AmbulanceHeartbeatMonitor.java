package com.rescuegrid.core.network;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

/**
 * Enforces monotonic epoch fencing tokens per ambulance.
 * After 3 missed heartbeats mid-dispatch, increments the epoch fencing token (dropping stale
 * packets from the disconnected unit) and notifies the dispatch engine for automatic re-dispatch.
 */
public class AmbulanceHeartbeatMonitor {

    public static final class UnitState {
        private final long ambulanceId;
        private final AtomicInteger fencingEpoch;
        private volatile long lastHeartbeatMs;
        private volatile boolean assignedActive;
        private volatile int missedBeats;

        public UnitState(long ambulanceId, int initialEpoch) {
            this.ambulanceId = ambulanceId;
            this.fencingEpoch = new AtomicInteger(Math.max(1, initialEpoch));
            this.lastHeartbeatMs = System.currentTimeMillis();
        }

        public long ambulanceId() { return ambulanceId; }
        public int epoch() { return fencingEpoch.get(); }
        public long lastHeartbeatMs() { return lastHeartbeatMs; }
        public boolean isAssignedActive() { return assignedActive; }
        public int missedBeats() { return missedBeats; }
    }

    public record FencedUnitEvent(long ambulanceId, int oldEpoch, int newEpoch, Instant detectedAt) {
    }

    private final ConcurrentHashMap<Long, UnitState> units = new ConcurrentHashMap<>();
    private final long heartbeatTimeoutMs;
    private final int missedThreshold;

    private final LongAdder staleEpochRejections = new LongAdder();
    private final LongAdder fencingTransitions = new LongAdder();

    public AmbulanceHeartbeatMonitor(long heartbeatTimeoutMs, int missedThreshold) {
        this.heartbeatTimeoutMs = Math.max(1000L, heartbeatTimeoutMs);
        this.missedThreshold = Math.max(1, missedThreshold);
    }

    public void registerUnit(long ambulanceId, int epoch, boolean assignedActive) {
        UnitState state = units.computeIfAbsent(ambulanceId, id -> new UnitState(id, epoch));
        state.fencingEpoch.updateAndGet(cur -> Math.max(cur, epoch));
        state.assignedActive = assignedActive;
        state.lastHeartbeatMs = System.currentTimeMillis();
        state.missedBeats = 0;
    }

    public void setAssigned(long ambulanceId, boolean assignedActive) {
        UnitState state = units.computeIfAbsent(ambulanceId, id -> new UnitState(id, 1));
        state.assignedActive = assignedActive;
        state.lastHeartbeatMs = System.currentTimeMillis();
        state.missedBeats = 0;
    }

    public boolean acceptFrameEpoch(long ambulanceId, int frameEpoch) {
        UnitState state = units.computeIfAbsent(ambulanceId, id -> new UnitState(id, frameEpoch));
        int currentEpoch = state.fencingEpoch.get();
        if (frameEpoch < currentEpoch) {
            staleEpochRejections.increment();
            return false;
        }
        if (frameEpoch > currentEpoch) {
            state.fencingEpoch.compareAndSet(currentEpoch, frameEpoch);
        }
        state.lastHeartbeatMs = System.currentTimeMillis();
        state.missedBeats = 0;
        return true;
    }

    public int currentEpoch(long ambulanceId) {
        UnitState state = units.get(ambulanceId);
        return state == null ? 1 : state.fencingEpoch.get();
    }

    public int forceFenceUnit(long ambulanceId) {
        UnitState state = units.computeIfAbsent(ambulanceId, id -> new UnitState(id, 1));
        int next = state.fencingEpoch.incrementAndGet();
        state.assignedActive = false;
        state.missedBeats = 0;
        fencingTransitions.increment();
        return next;
    }

    /**
     * Checks active assigned units for missed heartbeats and fences timed-out units.
     */
    public List<FencedUnitEvent> scanForMissedHeartbeats() {
        long now = System.currentTimeMillis();
        long beatInterval = Math.max(500L, heartbeatTimeoutMs / missedThreshold);
        List<FencedUnitEvent> fenced = new ArrayList<>();

        for (Map.Entry<Long, UnitState> entry : units.entrySet()) {
            UnitState state = entry.getValue();
            if (!state.assignedActive) {
                continue;
            }
            long elapsed = now - state.lastHeartbeatMs;
            int missed = (int) (elapsed / beatInterval);
            state.missedBeats = missed;
            if (missed >= missedThreshold) {
                int oldEpoch = state.fencingEpoch.get();
                int newEpoch = state.fencingEpoch.incrementAndGet();
                state.assignedActive = false;
                state.missedBeats = 0;
                state.lastHeartbeatMs = now;
                fencingTransitions.increment();
                fenced.add(new FencedUnitEvent(state.ambulanceId, oldEpoch, newEpoch, Instant.now()));
            }
        }
        return fenced;
    }

    public long getStaleEpochRejections() {
        return staleEpochRejections.sum();
    }

    public long getFencingTransitions() {
        return fencingTransitions.sum();
    }
}
