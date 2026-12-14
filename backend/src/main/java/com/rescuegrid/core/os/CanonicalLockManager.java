package com.rescuegrid.core.os;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Deadlock-free resource lock manager enforcing canonical ordering across
 * resource types (Ambulance < HospitalBed < SignalCorridor) and numeric/lexicographical IDs.
 */
public class CanonicalLockManager {

    public enum ResourceType implements Comparable<ResourceType> {
        AMBULANCE,
        HOSPITAL_BED,
        SIGNAL_CORRIDOR
    }

    public record ResourceKey(ResourceType type, long id) implements Comparable<ResourceKey> {
        @Override
        public int compareTo(ResourceKey other) {
            int typeCmp = Integer.compare(this.type.ordinal(), other.type.ordinal());
            if (typeCmp != 0) {
                return typeCmp;
            }
            return Long.compare(this.id, other.id);
        }

        public String canonicalName() {
            return type.name() + ":" + id;
        }
    }

    private final ConcurrentHashMap<ResourceKey, ReentrantLock> locks = new ConcurrentHashMap<>();
    private final LongAdder multiLockAcquisitions = new LongAdder();
    private volatile List<String> lastCanonicalOrder = List.of();

    public <T> T withOrderedLocks(Collection<ResourceKey> keys, Supplier<T> action) {
        List<ResourceKey> sorted = keys.stream()
                .distinct()
                .sorted(Comparator.naturalOrder())
                .toList();

        List<ReentrantLock> acquired = new ArrayList<>(sorted.size());
        List<String> orderNames = new ArrayList<>(sorted.size());
        try {
            for (ResourceKey key : sorted) {
                ReentrantLock lock = locks.computeIfAbsent(key, k -> new ReentrantLock());
                lock.lock();
                acquired.add(lock);
                orderNames.add(key.canonicalName());
            }
            multiLockAcquisitions.increment();
            lastCanonicalOrder = List.copyOf(orderNames);
            return action.get();
        } finally {
            for (int i = acquired.size() - 1; i >= 0; i--) {
                acquired.get(i).unlock();
            }
        }
    }

    public long getMultiLockAcquisitions() {
        return multiLockAcquisitions.sum();
    }

    public List<String> getLastCanonicalOrder() {
        return lastCanonicalOrder;
    }
}
