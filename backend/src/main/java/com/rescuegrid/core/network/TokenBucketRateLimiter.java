package com.rescuegrid.core.network;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Per-IP and per-caller Token Bucket rate limiter protecting public SOS submission endpoints.
 */
public class TokenBucketRateLimiter {

    private static final class Bucket {
        double tokens;
        long lastRefillNanos;

        Bucket(double capacity) {
            this.tokens = capacity;
            this.lastRefillNanos = System.nanoTime();
        }
    }

    private final double capacity;
    private final double refillTokensPerSecond;
    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final LongAdder allowedRequests = new LongAdder();
    private final LongAdder throttledRequests = new LongAdder();

    public TokenBucketRateLimiter(double capacity, double refillTokensPerSecond) {
        this.capacity = capacity;
        this.refillTokensPerSecond = refillTokensPerSecond;
    }

    public boolean tryConsume(String key) {
        Bucket bucket = buckets.computeIfAbsent(key, k -> new Bucket(capacity));
        synchronized (bucket) {
            long now = System.nanoTime();
            double elapsedSec = (now - bucket.lastRefillNanos) / 1_000_000_000.0;
            if (elapsedSec > 0) {
                bucket.tokens = Math.min(capacity, bucket.tokens + elapsedSec * refillTokensPerSecond);
                bucket.lastRefillNanos = now;
            }
            if (bucket.tokens >= 1.0) {
                bucket.tokens -= 1.0;
                allowedRequests.increment();
                return true;
            }
            throttledRequests.increment();
            return false;
        }
    }

    public long getAllowedRequests() {
        return allowedRequests.sum();
    }

    public long getThrottledRequests() {
        return throttledRequests.sum();
    }
}
