package org.matsim.prepare.osm;

import java.util.Arrays;

/** Distribution of beeline distances from points to their nearest link, in metres. */
public record ProximitySummary(int count, double medianMeters, double p99Meters, double maxMeters,
                               double shareWithin100Meters) {

    static final double NEAR_THRESHOLD_METERS = 100.0;

    public static ProximitySummary of(double[] distancesMeters) {
        if (distancesMeters.length == 0) {
            throw new IllegalArgumentException("Cannot summarize an empty distance set");
        }
        double[] sorted = distancesMeters.clone();
        Arrays.sort(sorted);
        long near = Arrays.stream(sorted).filter(d -> d <= NEAR_THRESHOLD_METERS).count();
        return new ProximitySummary(sorted.length, nearestRank(sorted, 0.5), nearestRank(sorted, 0.99),
                sorted[sorted.length - 1], (double) near / sorted.length);
    }

    /**
     * Nearest-rank quantile: element at index ceil(q * n) - 1 of the sorted values. Public for the S4 stop
     * generator ({@code org.matsim.prepare.feeder.stops.VirtualStopBuilder}), which uses the same definition.
     */
    public static double nearestRank(double[] sorted, double q) {
        int index = (int) Math.ceil(q * sorted.length) - 1;
        return sorted[Math.max(0, index)];
    }
}
