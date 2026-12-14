package com.rescuegrid.core.os;

import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.StampedLock;
import java.util.function.Supplier;

/**
 * StampedLock helper providing optimistic reads with automatic fallback to pessimistic read locks,
 * recording real contention and fallback metrics for the CS Internals Inspector.
 */
public class StampedLockGuard {

    private final StampedLock lock = new StampedLock();
    private final LongAdder optimisticReads = new LongAdder();
    private final LongAdder optimisticFallbacks = new LongAdder();
    private final LongAdder writeLocks = new LongAdder();

    public <T> T readOptimistic(Supplier<T> reader) {
        long stamp = lock.tryOptimisticRead();
        optimisticReads.increment();
        if (stamp != 0L) {
            T value = reader.get();
            if (lock.validate(stamp)) {
                return value;
            }
        }
        optimisticFallbacks.increment();
        long readStamp = lock.readLock();
        try {
            return reader.get();
        } finally {
            lock.unlockRead(readStamp);
        }
    }

    public void write(Runnable writer) {
        long stamp = lock.writeLock();
        writeLocks.increment();
        try {
            writer.run();
        } finally {
            lock.unlockWrite(stamp);
        }
    }

    public <T> T writeGet(Supplier<T> writer) {
        long stamp = lock.writeLock();
        writeLocks.increment();
        try {
            return writer.get();
        } finally {
            lock.unlockWrite(stamp);
        }
    }

    public long getOptimisticReads() {
        return optimisticReads.sum();
    }

    public long getOptimisticFallbacks() {
        return optimisticFallbacks.sum();
    }

    public long getWriteLocks() {
        return writeLocks.sum();
    }
}
