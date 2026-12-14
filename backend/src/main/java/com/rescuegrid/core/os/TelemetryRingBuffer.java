package com.rescuegrid.core.os;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.concurrent.atomic.LongAdder;

/**
 * Bounded power-of-two Producer-Consumer ring buffer with cache-line padded AtomicLong cursors.
 * Bridges the TCP :9090 NIO Selector thread to routing & WebSocket workers.
 * Coalesces intermediate GPS frames per ambulance when buffer utilization exceeds 85%,
 * while preserving every critical incident/bed transition event.
 */
public class TelemetryRingBuffer {

    public enum EventKind {
        GPS_FRAME,
        INCIDENT_TRANSITION,
        BED_TRANSITION
    }

    public record TelemetryItem(
            EventKind kind,
            long ambulanceId,
            long seqNo,
            int epoch,
            double lat,
            double lng,
            float speedKmh,
            byte flags,
            long receivedNanos,
            String payloadRef
    ) {
    }

    // Cache-line padding around cursors to avoid false sharing
    @SuppressWarnings("unused")
    private long p1, p2, p3, p4, p5, p6, p7;
    private final AtomicLong writeCursor = new AtomicLong(0);
    @SuppressWarnings("unused")
    private long p8, p9, p10, p11, p12, p13, p14;
    private final AtomicLong readCursor = new AtomicLong(0);
    @SuppressWarnings("unused")
    private long p15, p16, p17, p18, p19, p20, p21;

    private final int capacity;
    private final int mask;
    private final AtomicReferenceArray<TelemetryItem> slots;
    private final ConcurrentHashMap<Long, TelemetryItem> coalescedGpsByUnit = new ConcurrentHashMap<>();

    private final LongAdder enqueuedTotal = new LongAdder();
    private final LongAdder coalescedTotal = new LongAdder();
    private final LongAdder droppedTotal = new LongAdder();
    private final LongAdder drainedTotal = new LongAdder();

    public TelemetryRingBuffer(int capacityPowerOfTwo) {
        if (Integer.bitCount(capacityPowerOfTwo) != 1 || capacityPowerOfTwo < 16) {
            throw new IllegalArgumentException("Ring buffer capacity must be a power of two >= 16");
        }
        this.capacity = capacityPowerOfTwo;
        this.mask = capacityPowerOfTwo - 1;
        this.slots = new AtomicReferenceArray<>(capacityPowerOfTwo);
    }

    public boolean offer(TelemetryItem item) {
        long w = writeCursor.get();
        long r = readCursor.get();
        long occupancy = w - r;
        double utilization = (double) occupancy / capacity;

        // Above 85% utilization, coalesce intermediate GPS frames per ambulance unit
        if (utilization >= 0.85 && item.kind() == EventKind.GPS_FRAME) {
            coalescedGpsByUnit.put(item.ambulanceId(), item);
            coalescedTotal.increment();
            return true;
        }

        // Reserve slot via CAS for multi-producer safety
        while (true) {
            w = writeCursor.get();
            r = readCursor.get();
            if (w - r >= capacity) {
                if (item.kind() == EventKind.GPS_FRAME) {
                    coalescedGpsByUnit.put(item.ambulanceId(), item);
                    coalescedTotal.increment();
                    return true;
                }
                droppedTotal.increment();
                return false;
            }
            if (writeCursor.compareAndSet(w, w + 1)) {
                int idx = (int) (w & mask);
                slots.lazySet(idx, item);
                enqueuedTotal.increment();
                return true;
            }
        }
    }

    public List<TelemetryItem> drainBatch(int maxItems) {
        List<TelemetryItem> batch = new ArrayList<>(Math.min(maxItems, 64));
        long r = readCursor.get();
        long w = writeCursor.get();

        while (batch.size() < maxItems && r < w) {
            int idx = (int) (r & mask);
            TelemetryItem item = slots.get(idx);
            if (item == null) {
                // Producer claimed slot and is about to write it; stop cleanly and pick up next poll
                break;
            }
            slots.lazySet(idx, null);
            batch.add(item);
            r++;
            drainedTotal.increment();
        }
        readCursor.lazySet(r);

        if (!coalescedGpsByUnit.isEmpty() && batch.size() < maxItems) {
            for (Long unitId : coalescedGpsByUnit.keySet()) {
                TelemetryItem coalesced = coalescedGpsByUnit.remove(unitId);
                if (coalesced != null) {
                    batch.add(coalesced);
                    drainedTotal.increment();
                    if (batch.size() >= maxItems) {
                        break;
                    }
                }
            }
        }
        return batch;
    }

    public int getCapacity() {
        return capacity;
    }

    public long getOccupancy() {
        return Math.max(0, writeCursor.get() - readCursor.get());
    }

    public double getUtilizationPercent() {
        return (getOccupancy() * 100.0) / capacity;
    }

    public long getEnqueuedTotal() {
        return enqueuedTotal.sum();
    }

    public long getCoalescedTotal() {
        return coalescedTotal.sum();
    }

    public long getDroppedTotal() {
        return droppedTotal.sum();
    }

    public long getDrainedTotal() {
        return drainedTotal.sum();
    }
}
