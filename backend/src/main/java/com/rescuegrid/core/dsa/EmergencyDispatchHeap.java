package com.rescuegrid.core.dsa;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;

/**
 * Indexed binary Max-Heap prioritizing active SOS incidents by medical severity,
 * wait-time aging, and ETA, supporting O(log N) live severity upgrades.
 */
public class EmergencyDispatchHeap {

    public static final class IncidentPriorityItem {
        private final long incidentId;
        private final String trackingCode;
        private String severity;
        private int etaSeconds;
        private final Instant createdAt;
        private double priorityScore;

        public IncidentPriorityItem(long incidentId, String trackingCode, String severity,
                                    int etaSeconds, Instant createdAt) {
            this.incidentId = incidentId;
            this.trackingCode = trackingCode;
            this.severity = severity;
            this.etaSeconds = etaSeconds;
            this.createdAt = createdAt;
            recomputeScore();
        }

        public void recomputeScore() {
            double base = switch (severity.toUpperCase()) {
                case "CRITICAL_CARDIAC" -> 1000.0;
                case "STROKE" -> 850.0;
                case "TRAUMA" -> 700.0;
                case "OBSTETRIC" -> 600.0;
                default -> 300.0;
            };
            long waitSec = Math.max(0L, Instant.now().getEpochSecond() - createdAt.getEpochSecond());
            double agingBonus = Math.min(200.0, waitSec * 0.5);
            double etaBonus = etaSeconds > 0 ? Math.max(0.0, 60.0 - (etaSeconds / 15.0)) : 20.0;
            this.priorityScore = base + agingBonus + etaBonus;
        }

        public long incidentId() { return incidentId; }
        public String trackingCode() { return trackingCode; }
        public String severity() { return severity; }
        public int etaSeconds() { return etaSeconds; }
        public Instant createdAt() { return createdAt; }
        public double priorityScore() { return priorityScore; }
    }

    private final List<IncidentPriorityItem> heap = new ArrayList<>();
    private final Map<Long, Integer> indexMap = new HashMap<>();
    private final LongAdder heapUpgrades = new LongAdder();
    private final LongAdder heapOperations = new LongAdder();

    public synchronized void pushOrUpdate(IncidentPriorityItem item) {
        heapOperations.increment();
        item.recomputeScore();
        Integer existingIdx = indexMap.get(item.incidentId());
        if (existingIdx != null) {
            heap.set(existingIdx, item);
            siftUp(existingIdx);
            siftDown(indexMap.get(item.incidentId()));
            return;
        }
        int idx = heap.size();
        heap.add(item);
        indexMap.put(item.incidentId(), idx);
        siftUp(idx);
    }

    public synchronized boolean upgradeSeverity(long incidentId, String newSeverity, Integer newEtaSeconds) {
        Integer idx = indexMap.get(incidentId);
        if (idx == null) {
            return false;
        }
        heapUpgrades.increment();
        heapOperations.increment();
        IncidentPriorityItem item = heap.get(idx);
        item.severity = newSeverity;
        if (newEtaSeconds != null) {
            item.etaSeconds = newEtaSeconds;
        }
        item.recomputeScore();
        siftUp(idx);
        siftDown(indexMap.get(incidentId));
        return true;
    }

    public synchronized void remove(long incidentId) {
        Integer idx = indexMap.remove(incidentId);
        if (idx == null) {
            return;
        }
        heapOperations.increment();
        int lastIdx = heap.size() - 1;
        if (idx == lastIdx) {
            heap.remove(lastIdx);
            return;
        }
        IncidentPriorityItem last = heap.remove(lastIdx);
        heap.set(idx, last);
        indexMap.put(last.incidentId(), idx);
        siftUp(idx);
        siftDown(indexMap.get(last.incidentId()));
    }

    public synchronized IncidentPriorityItem peekTop() {
        return heap.isEmpty() ? null : heap.get(0);
    }

    public synchronized List<IncidentPriorityItem> snapshotOrdered() {
        for (IncidentPriorityItem item : heap) {
            item.recomputeScore();
        }
        List<IncidentPriorityItem> copy = new ArrayList<>(heap);
        copy.sort(Comparator.comparingDouble(IncidentPriorityItem::priorityScore).reversed());
        return copy;
    }

    public synchronized int size() {
        return heap.size();
    }

    public long getHeapUpgrades() {
        return heapUpgrades.sum();
    }

    public long getHeapOperations() {
        return heapOperations.sum();
    }

    private void siftUp(int idx) {
        while (idx > 0) {
            int parent = (idx - 1) >>> 1;
            if (heap.get(idx).priorityScore() <= heap.get(parent).priorityScore()) {
                break;
            }
            swap(idx, parent);
            idx = parent;
        }
    }

    private void siftDown(int idx) {
        int size = heap.size();
        while (true) {
            int left = (idx << 1) + 1;
            int right = left + 1;
            int largest = idx;
            if (left < size && heap.get(left).priorityScore() > heap.get(largest).priorityScore()) {
                largest = left;
            }
            if (right < size && heap.get(right).priorityScore() > heap.get(largest).priorityScore()) {
                largest = right;
            }
            if (largest == idx) {
                break;
            }
            swap(idx, largest);
            idx = largest;
        }
    }

    private void swap(int i, int j) {
        IncidentPriorityItem a = heap.get(i);
        IncidentPriorityItem b = heap.get(j);
        heap.set(i, b);
        heap.set(j, a);
        indexMap.put(b.incidentId(), i);
        indexMap.put(a.incidentId(), j);
    }
}
