package com.rescuegrid.service;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Supplier;

/**
 * Explicit CLOSED -> OPEN -> HALF_OPEN circuit breaker protecting external Overpass API calls.
 */
public class CircuitBreaker {

    public enum State {
        CLOSED,
        OPEN,
        HALF_OPEN
    }

    private final int failureThreshold;
    private final long openCooldownMs;

    private final AtomicReference<State> state = new AtomicReference<>(State.CLOSED);
    private final AtomicInteger consecutiveFailures = new AtomicInteger(0);
    private final AtomicLong openedAtMs = new AtomicLong(0);
    private final LongAdder totalCalls = new LongAdder();
    private final LongAdder failedCalls = new LongAdder();
    private final LongAdder shortCircuitedCalls = new LongAdder();

    public CircuitBreaker(int failureThreshold, long openCooldownMs) {
        this.failureThreshold = failureThreshold;
        this.openCooldownMs = openCooldownMs;
    }

    public <T> T execute(Supplier<T> primary, Supplier<T> fallback) {
        totalCalls.increment();
        State current = state.get();
        if (current == State.OPEN) {
            long elapsed = System.currentTimeMillis() - openedAtMs.get();
            if (elapsed >= openCooldownMs) {
                state.compareAndSet(State.OPEN, State.HALF_OPEN);
            } else {
                shortCircuitedCalls.increment();
                return fallback.get();
            }
        }

        try {
            T result = primary.get();
            onSuccess();
            return result;
        } catch (RuntimeException ex) {
            onFailure();
            return fallback.get();
        }
    }

    private void onSuccess() {
        consecutiveFailures.set(0);
        state.set(State.CLOSED);
    }

    private void onFailure() {
        failedCalls.increment();
        int fails = consecutiveFailures.incrementAndGet();
        if (fails >= failureThreshold || state.get() == State.HALF_OPEN) {
            openedAtMs.set(System.currentTimeMillis());
            state.set(State.OPEN);
        }
    }

    public State getState() {
        if (state.get() == State.OPEN && System.currentTimeMillis() - openedAtMs.get() >= openCooldownMs) {
            state.compareAndSet(State.OPEN, State.HALF_OPEN);
        }
        return state.get();
    }

    public long getTotalCalls() {
        return totalCalls.sum();
    }

    public long getFailedCalls() {
        return failedCalls.sum();
    }

    public long getShortCircuitedCalls() {
        return shortCircuitedCalls.sum();
    }
}
