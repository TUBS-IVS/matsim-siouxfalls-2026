package org.matsim.prepare.transit;

import java.util.Arrays;

/** Stop offsets at the 2014 schedule speed (design spec §6 S2, item 3). Pure logic. */
final class TimetableOffsets {

    /**
     * 600 m per minute: Chakirov & Fourie (2014, ch. 2) placed the stops 600 m apart, and the 2014
     * timetable allows one minute per stop.
     */
    static final double SCHEDULE_SPEED_METERS_PER_SECOND = 600.0 / 60.0;

    private TimetableOffsets() {
    }

    /**
     * Path distance from the first stop to every stop: the lengths of the path links after the first
     * stop's link up to and including the stop's link (MATSim serves a stop at the end of its link).
     */
    static double[] distancesFromFirstStopMeters(double[] pathLinkLengthsMeters, int[] stopPathIndices) {
        double[] cumulative = new double[pathLinkLengthsMeters.length];
        double sum = 0;
        for (int i = 0; i < pathLinkLengthsMeters.length; i++) {
            sum += pathLinkLengthsMeters[i];
            cumulative[i] = sum;
        }
        double[] distances = new double[stopPathIndices.length];
        for (int k = 0; k < stopPathIndices.length; k++) {
            int index = stopPathIndices[k];
            if (index < 0 || index >= cumulative.length || (k > 0 && index < stopPathIndices[k - 1])) {
                throw new IllegalArgumentException("Stop path indices must be non-decreasing and inside the path, got "
                        + Arrays.toString(stopPathIndices) + " for " + cumulative.length + " links");
            }
            distances[k] = cumulative[index] - cumulative[stopPathIndices[0]];
        }
        return distances;
    }

    /** Offsets in whole seconds: the first stop's offset plus distance / speed. */
    static double[] offsetsSeconds(double firstStopOffsetSeconds, double[] distancesMeters, double speedMetersPerSecond) {
        if (!Double.isFinite(speedMetersPerSecond) || speedMetersPerSecond <= 0) {
            throw new IllegalArgumentException("Speed must be a positive number of m/s, got " + speedMetersPerSecond);
        }
        double[] offsets = new double[distancesMeters.length];
        for (int k = 0; k < distancesMeters.length; k++) {
            offsets[k] = Math.round(firstStopOffsetSeconds + distancesMeters[k] / speedMetersPerSecond);
        }
        return offsets;
    }
}
