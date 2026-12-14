package com.rescuegrid.core.dsa;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.LongAdder;

/**
 * Successive shortest augmenting-path min-cost bipartite matcher distributing simultaneous
 * multi-patient casualties across available ambulances and capability-matched hospitals.
 */
public class MassCasualtyAllocator {

    public record CasualtyDemand(int index, double lat, double lng, String requiredCapability, String severity) {
    }

    public record UnitCandidate(long ambulanceId, String callSign, String capability, double lat, double lng) {
    }

    public record HospitalCandidate(long hospitalId, String name, List<String> capabilities,
                                    int availableMatchingBeds, double lat, double lng) {
    }

    public record CasualtyAllocation(
            int casualtyIndex,
            long ambulanceId,
            String ambulanceCallSign,
            long hospitalId,
            String hospitalName,
            double totalCostMeters
    ) {
    }

    private static final double INF = 1e15;
    private final LongAdder allocationsRun = new LongAdder();

    public List<CasualtyAllocation> allocate(
            List<CasualtyDemand> casualties,
            List<UnitCandidate> units,
            List<HospitalCandidate> hospitals
    ) {
        allocationsRun.increment();
        int n = casualties.size();
        int m = units.size();
        if (n == 0 || m == 0 || hospitals.isEmpty()) {
            return List.of();
        }

        // Precompute best capability-matched hospital for each casualty
        HospitalCandidate[] bestHospitalPerCasualty = new HospitalCandidate[n];
        double[] hospitalDistPerCasualty = new double[n];
        int[] hospitalRemaining = new int[hospitals.size()];
        for (int h = 0; h < hospitals.size(); h++) {
            hospitalRemaining[h] = Math.max(0, hospitals.get(h).availableMatchingBeds());
        }

        // Build cost matrix C[n x m]
        double[][] cost = new double[n][m];
        for (int i = 0; i < n; i++) {
            CasualtyDemand c = casualties.get(i);
            HospitalCandidate chosenHosp = null;
            int chosenIdx = -1;
            double minHospDist = Double.POSITIVE_INFINITY;
            for (int hIdx = 0; hIdx < hospitals.size(); hIdx++) {
                HospitalCandidate h = hospitals.get(hIdx);
                boolean capOk = h.capabilities().stream().anyMatch(cap -> GeoUtils.supportsCapability(cap, c.requiredCapability()));
                if (capOk && hospitalRemaining[hIdx] > 0) {
                    double d = GeoUtils.haversineMeters(c.lat(), c.lng(), h.lat(), h.lng());
                    if (d < minHospDist) {
                        minHospDist = d;
                        chosenHosp = h;
                        chosenIdx = hIdx;
                    }
                }
            }
            if (chosenHosp == null) {
                // Fallback to nearest hospital even if bed pressure exists
                for (HospitalCandidate h : hospitals) {
                    double d = GeoUtils.haversineMeters(c.lat(), c.lng(), h.lat(), h.lng());
                    if (d < minHospDist) {
                        minHospDist = d;
                        chosenHosp = h;
                    }
                }
            } else {
                hospitalRemaining[chosenIdx]--;
            }
            bestHospitalPerCasualty[i] = chosenHosp;
            hospitalDistPerCasualty[i] = minHospDist;

            for (int j = 0; j < m; j++) {
                UnitCandidate u = units.get(j);
                double ambDist = GeoUtils.haversineMeters(u.lat(), u.lng(), c.lat(), c.lng());
                double capPenalty = GeoUtils.supportsCapability(u.capability(), c.requiredCapability()) ? 0.0 : 50_000.0;
                cost[i][j] = ambDist + minHospDist + capPenalty;
            }
        }

        // Hungarian / Jonker-Volgenant successive shortest augmenting path on rectangular matrix (n <= m or general)
        int[] matchUnitToCasualty = solveMinCostAssignment(cost, n, m);
        List<CasualtyAllocation> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int assignedJ = -1;
            for (int j = 0; j < m; j++) {
                if (matchUnitToCasualty[j] == i) {
                    assignedJ = j;
                    break;
                }
            }
            if (assignedJ >= 0 && bestHospitalPerCasualty[i] != null) {
                UnitCandidate u = units.get(assignedJ);
                HospitalCandidate h = bestHospitalPerCasualty[i];
                out.add(new CasualtyAllocation(i, u.ambulanceId(), u.callSign(), h.hospitalId(), h.name(), cost[i][assignedJ]));
            }
        }
        return out;
    }

    private static int[] solveMinCostAssignment(double[][] cost, int n, int m) {
        int dim = Math.max(n, m);
        double[][] a = new double[dim + 1][dim + 1];
        for (int i = 1; i <= dim; i++) {
            for (int j = 1; j <= dim; j++) {
                a[i][j] = (i <= n && j <= m) ? cost[i - 1][j - 1] : 1e9;
            }
        }

        double[] u = new double[dim + 1];
        double[] v = new double[dim + 1];
        int[] p = new int[dim + 1];
        int[] way = new int[dim + 1];

        for (int i = 1; i <= dim; i++) {
            p[0] = i;
            int j0 = 0;
            double[] minv = new double[dim + 1];
            Arrays.fill(minv, INF);
            boolean[] used = new boolean[dim + 1];
            do {
                used[j0] = true;
                int i0 = p[j0];
                double delta = INF;
                int j1 = 0;
                for (int j = 1; j <= dim; j++) {
                    if (!used[j]) {
                        double cur = a[i0][j] - u[i0] - v[j];
                        if (cur < minv[j]) {
                            minv[j] = cur;
                            way[j] = j0;
                        }
                        if (minv[j] < delta) {
                            delta = minv[j];
                            j1 = j;
                        }
                    }
                }
                for (int j = 0; j <= dim; j++) {
                    if (used[j]) {
                        u[p[j]] += delta;
                        v[j] -= delta;
                    } else {
                        minv[j] -= delta;
                    }
                }
                j0 = j1;
            } while (p[j0] != 0);

            do {
                int j1 = way[j0];
                p[j0] = p[j1];
                j0 = j1;
            } while (j0 != 0);
        }

        int[] unitToCasualty = new int[m];
        Arrays.fill(unitToCasualty, -1);
        for (int j = 1; j <= m; j++) {
            if (p[j] >= 1 && p[j] <= n) {
                unitToCasualty[j - 1] = p[j] - 1;
            }
        }
        return unitToCasualty;
    }

    public long getAllocationsRun() {
        return allocationsRun.sum();
    }
}
