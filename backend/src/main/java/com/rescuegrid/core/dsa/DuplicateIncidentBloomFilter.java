package com.rescuegrid.core.dsa;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.BitSet;
import java.util.Deque;
import java.util.concurrent.atomic.LongAdder;

/**
 * Rotating dual-generation BitSet Bloom filter (60-second window) flagging probable duplicate
 * SOS reports in O(k) time, verified by exact Haversine distance.
 */
public class DuplicateIncidentBloomFilter {

    private static final int BITSET_SIZE = 4096;
    private static final int HASH_COUNT = 4;
    private static final long WINDOW_MS = 60_000L;
    private static final double DUPLICATE_RADIUS_METERS = 150.0;

    private record RecentReport(double lat, double lng, String severity, long timestampMs) {
    }

    private BitSet currentGen = new BitSet(BITSET_SIZE);
    private BitSet previousGen = new BitSet(BITSET_SIZE);
    private long lastRotationMs = System.currentTimeMillis();
    private final Deque<RecentReport> recentCoords = new ArrayDeque<>();

    private final LongAdder totalChecks = new LongAdder();
    private final LongAdder bloomHits = new LongAdder();
    private final LongAdder confirmedDuplicates = new LongAdder();

    public synchronized boolean checkAndRecord(double lat, double lng, String severity) {
        totalChecks.increment();
        long now = System.currentTimeMillis();
        rotateIfNeeded(now);

        String bucketKey = toSpatialBucket(lat, lng, severity);
        int[] hashes = computeHashes(bucketKey);

        boolean maybePresent = matches(currentGen, hashes) || matches(previousGen, hashes);
        boolean confirmed = false;
        if (maybePresent) {
            bloomHits.increment();
            for (RecentReport r : recentCoords) {
                if (now - r.timestampMs <= WINDOW_MS
                        && r.severity.equalsIgnoreCase(severity)
                        && GeoUtils.haversineMeters(lat, lng, r.lat, r.lng) <= DUPLICATE_RADIUS_METERS) {
                    confirmed = true;
                    break;
                }
            }
            if (confirmed) {
                confirmedDuplicates.increment();
            }
        }

        for (int h : hashes) {
            currentGen.set(h);
        }
        recentCoords.addLast(new RecentReport(lat, lng, severity, now));
        while (!recentCoords.isEmpty() && now - recentCoords.peekFirst().timestampMs > WINDOW_MS * 2) {
            recentCoords.pollFirst();
        }
        return confirmed;
    }

    private void rotateIfNeeded(long now) {
        if (now - lastRotationMs >= WINDOW_MS) {
            previousGen = currentGen;
            currentGen = new BitSet(BITSET_SIZE);
            lastRotationMs = now;
        }
    }

    private static boolean matches(BitSet bits, int[] hashes) {
        for (int h : hashes) {
            if (!bits.get(h)) {
                return false;
            }
        }
        return true;
    }

    private static String toSpatialBucket(double lat, double lng, String severity) {
        // ~111m latitude grid bucket
        long latCell = Math.round(lat * 1000.0);
        long lngCell = Math.round(lng * 1000.0);
        return latCell + ":" + lngCell + ":" + severity.toUpperCase();
    }

    private static int[] computeHashes(String key) {
        byte[] bytes = key.getBytes(StandardCharsets.UTF_8);
        int h1 = fnv1a32(bytes, 0x811c9dc5);
        int h2 = fnv1a32(bytes, 0x9e3779b9);
        int[] out = new int[HASH_COUNT];
        for (int i = 0; i < HASH_COUNT; i++) {
            int combined = h1 + i * h2;
            out[i] = Math.floorMod(combined, BITSET_SIZE);
        }
        return out;
    }

    private static int fnv1a32(byte[] data, int seed) {
        int hash = seed;
        for (byte b : data) {
            hash ^= (b & 0xff);
            hash *= 0x01000193;
        }
        return hash;
    }

    public long getTotalChecks() {
        return totalChecks.sum();
    }

    public long getBloomHits() {
        return bloomHits.sum();
    }

    public long getConfirmedDuplicates() {
        return confirmedDuplicates.sum();
    }
}
