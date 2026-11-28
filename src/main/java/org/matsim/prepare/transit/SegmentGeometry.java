package org.matsim.prepare.transit;

/**
 * Planar geometry on straight segments {x1, y1, x2, y2} in projected metres. Pure logic without MATSim
 * dependencies.
 */
final class SegmentGeometry {

    private SegmentGeometry() {
    }

    /** Position of the point closest to (x, y) along the segment: 0 at its start, 1 at its end. */
    static double parameter(double x, double y, double[] s) {
        double dx = s[2] - s[0];
        double dy = s[3] - s[1];
        double lengthSquared = dx * dx + dy * dy;
        double t = lengthSquared == 0 ? 0 : ((x - s[0]) * dx + (y - s[1]) * dy) / lengthSquared;
        return Math.max(0, Math.min(1, t));
    }

    /** Point on the segment closest to (x, y). */
    static double[] project(double x, double y, double[] s) {
        double t = parameter(x, y, s);
        return new double[]{s[0] + t * (s[2] - s[0]), s[1] + t * (s[3] - s[1])};
    }

    static double distance(double x, double y, double[] s) {
        double[] p = project(x, y, s);
        return Math.hypot(x - p[0], y - p[1]);
    }

    /** Whether the segment's direction deviates at most {@code maxDeviationDegrees} from the heading (hx, hy). */
    static boolean isAligned(double[] s, double hx, double hy, double maxDeviationDegrees) {
        double dx = s[2] - s[0];
        double dy = s[3] - s[1];
        double norms = Math.hypot(dx, dy) * Math.hypot(hx, hy);
        if (norms == 0) {
            return false;
        }
        return (dx * hx + dy * hy) / norms >= Math.cos(Math.toRadians(maxDeviationDegrees)) - 1e-12;
    }
}
