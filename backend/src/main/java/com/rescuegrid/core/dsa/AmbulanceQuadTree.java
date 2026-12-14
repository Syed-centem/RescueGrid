package com.rescuegrid.core.dsa;

import com.rescuegrid.core.os.StampedLockGuard;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.concurrent.atomic.LongAdder;

/**
 * Thread-safe spatial QuadTree supporting O(log N) average-case k-NN lookup
 * filtered by live unit availability and medical capability, guarded by StampedLock optimistic reads.
 */
public class AmbulanceQuadTree {

    public record AmbulancePoint(
            long ambulanceId,
            String callSign,
            String capability,
            String status,
            double lat,
            double lng,
            double speedKmh,
            int fencingEpoch
    ) {
        public boolean isAvailable() {
            return "AVAILABLE".equalsIgnoreCase(status);
        }
    }

    public record NearestResult(AmbulancePoint ambulance, double distanceMeters) {
    }

    private static final int BUCKET_CAPACITY = 4;
    private static final int MAX_DEPTH = 12;

    private final StampedLockGuard lockGuard = new StampedLockGuard();
    private final Map<Long, AmbulancePoint> index = new HashMap<>();
    private final LongAdder knnQueries = new LongAdder();
    private final LongAdder nodesVisited = new LongAdder();

    private QuadNode root = new QuadNode(-90.0, -180.0, 90.0, 180.0, 0);

    public void upsert(AmbulancePoint point) {
        lockGuard.write(() -> {
            index.put(point.ambulanceId(), point);
            rebuildTree();
        });
    }

    public void rebuild(List<AmbulancePoint> points) {
        lockGuard.write(() -> {
            index.clear();
            for (AmbulancePoint p : points) {
                index.put(p.ambulanceId(), p);
            }
            rebuildTree();
        });
    }

    private void rebuildTree() {
        root = new QuadNode(-90.0, -180.0, 90.0, 180.0, 0);
        for (AmbulancePoint p : index.values()) {
            root.insert(p);
        }
    }

    public List<NearestResult> findNearestAvailable(double lat, double lng, String requiredCapability, int k) {
        knnQueries.increment();
        return lockGuard.readOptimistic(() -> searchKnn(root, lat, lng, requiredCapability, k));
    }

    public List<AmbulancePoint> snapshotAll() {
        return lockGuard.readOptimistic(() -> new ArrayList<>(index.values()));
    }

    public StampedLockGuard getLockGuard() {
        return lockGuard;
    }

    public long getKnnQueries() {
        return knnQueries.sum();
    }

    public long getNodesVisited() {
        return nodesVisited.sum();
    }

    private List<NearestResult> searchKnn(QuadNode rootNode, double lat, double lng, String requiredCapability, int k) {
        if (k <= 0 || rootNode == null) {
            return List.of();
        }
        PriorityQueue<QueueEntry> pq = new PriorityQueue<>(Comparator.comparingDouble(e -> e.minDistMeters));
        PriorityQueue<NearestResult> best = new PriorityQueue<>(Comparator.comparingDouble(NearestResult::distanceMeters).reversed());
        pq.add(new QueueEntry(rootNode, null, minDistanceToBox(lat, lng, rootNode)));

        while (!pq.isEmpty()) {
            QueueEntry entry = pq.poll();
            double worstBest = best.size() < k ? Double.POSITIVE_INFINITY : best.peek().distanceMeters();
            if (entry.minDistMeters > worstBest) {
                break;
            }
            if (entry.point != null) {
                best.add(new NearestResult(entry.point, entry.minDistMeters));
                if (best.size() > k) {
                    best.poll();
                }
            } else if (entry.node != null) {
                nodesVisited.increment();
                for (AmbulancePoint p : entry.node.points) {
                    if (p.isAvailable() && GeoUtils.supportsCapability(p.capability(), requiredCapability)) {
                        double d = GeoUtils.haversineMeters(lat, lng, p.lat(), p.lng());
                        pq.add(new QueueEntry(null, p, d));
                    }
                }
                if (entry.node.divided) {
                    for (QuadNode child : entry.node.children) {
                        double dBox = minDistanceToBox(lat, lng, child);
                        if (dBox <= worstBest) {
                            pq.add(new QueueEntry(child, null, dBox));
                        }
                    }
                }
            }
        }

        List<NearestResult> result = new ArrayList<>(best);
        result.sort(Comparator.comparingDouble(NearestResult::distanceMeters));
        return result;
    }

    private static double minDistanceToBox(double lat, double lng, QuadNode node) {
        double clampedLat = Math.max(node.minLat, Math.min(lat, node.maxLat));
        double clampedLng = Math.max(node.minLng, Math.min(lng, node.maxLng));
        return GeoUtils.haversineMeters(lat, lng, clampedLat, clampedLng);
    }

    private record QueueEntry(QuadNode node, AmbulancePoint point, double minDistMeters) {
    }

    private static final class QuadNode {
        final double minLat;
        final double minLng;
        final double maxLat;
        final double maxLng;
        final int depth;
        final List<AmbulancePoint> points = new ArrayList<>(BUCKET_CAPACITY);
        boolean divided = false;
        QuadNode[] children;

        QuadNode(double minLat, double minLng, double maxLat, double maxLng, int depth) {
            this.minLat = minLat;
            this.minLng = minLng;
            this.maxLat = maxLat;
            this.maxLng = maxLng;
            this.depth = depth;
        }

        boolean contains(double lat, double lng) {
            return lat >= minLat && lat <= maxLat && lng >= minLng && lng <= maxLng;
        }

        void insert(AmbulancePoint point) {
            if (!contains(point.lat(), point.lng())) {
                return;
            }
            if (!divided && (points.size() < BUCKET_CAPACITY || depth >= MAX_DEPTH)) {
                points.add(point);
                return;
            }
            if (!divided) {
                subdivide();
            }
            for (QuadNode child : children) {
                if (child.contains(point.lat(), point.lng())) {
                    child.insert(point);
                    return;
                }
            }
            points.add(point);
        }

        private void subdivide() {
            double midLat = (minLat + maxLat) / 2.0;
            double midLng = (minLng + maxLng) / 2.0;
            children = new QuadNode[]{
                    new QuadNode(minLat, minLng, midLat, midLng, depth + 1),
                    new QuadNode(minLat, midLng, midLat, maxLng, depth + 1),
                    new QuadNode(midLat, minLng, maxLat, midLng, depth + 1),
                    new QuadNode(midLat, midLng, maxLat, maxLng, depth + 1)
            };
            divided = true;
            List<AmbulancePoint> existing = new ArrayList<>(points);
            points.clear();
            for (AmbulancePoint p : existing) {
                boolean moved = false;
                for (QuadNode child : children) {
                    if (child.contains(p.lat(), p.lng())) {
                        child.insert(p);
                        moved = true;
                        break;
                    }
                }
                if (!moved) {
                    points.add(p);
                }
            }
        }
    }
}
