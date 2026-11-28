package org.matsim.prepare.osm;

import java.util.List;

/**
 * Beeline distance from points to the nearest of a set of straight link segments.
 *
 * <p>Brute force over all segments: for the Sioux Falls extent (tens of thousands of facilities
 * times tens of thousands of links) this runs in seconds, which is acceptable for a one-off
 * generator and its test; no spatial index is needed.
 */
public final class LinkProximity {

    private final double[][] segments;

    /** @param segments each {x1, y1, x2, y2} in metres; must not be empty */
    public LinkProximity(List<double[]> segments) {
        if (segments.isEmpty()) {
            throw new IllegalArgumentException("At least one link segment is required");
        }
        this.segments = new double[segments.size()][];
        for (int i = 0; i < segments.size(); i++) {
            double[] s = segments.get(i);
            if (s.length != 4) {
                throw new IllegalArgumentException("Segment " + i + " must be {x1, y1, x2, y2}, got length " + s.length);
            }
            this.segments[i] = s.clone();
        }
    }

    public double distanceToNearestMeters(double x, double y) {
        double best = Double.POSITIVE_INFINITY;
        for (double[] s : segments) {
            best = Math.min(best, pointSegmentDistance(x, y, s));
        }
        return best;
    }

    public ProximitySummary summarize(List<double[]> points) {
        double[] d = new double[points.size()];
        for (int i = 0; i < d.length; i++) {
            d[i] = distanceToNearestMeters(points.get(i)[0], points.get(i)[1]);
        }
        return ProximitySummary.of(d);
    }

    static double pointSegmentDistance(double px, double py, double[] s) {
        double dx = s[2] - s[0];
        double dy = s[3] - s[1];
        double lengthSquared = dx * dx + dy * dy;
        double t = lengthSquared == 0 ? 0 : ((px - s[0]) * dx + (py - s[1]) * dy) / lengthSquared;
        t = Math.max(0, Math.min(1, t));
        return Math.hypot(px - (s[0] + t * dx), py - (s[1] + t * dy));
    }
}
