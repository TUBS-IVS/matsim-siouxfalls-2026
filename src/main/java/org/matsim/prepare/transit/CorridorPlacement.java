package org.matsim.prepare.transit;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Stops of a route section placed along a replacement corridor at their 2014 relative positions
 * (design spec §6 S2, item 1). Pure geometry in projected metres.
 */
final class CorridorPlacement {

    /** Consecutive corridor segments must meet within this distance. */
    private static final double MAX_GAP_METERS = 1e-6;

    /**
     * ASSUMPTION: the street section between the projections of the chain's end stops must be at least half
     * as long as the 2014 stop chain; a shorter section would squeeze the stops to less than half their 2014
     * spacing, and a chain across the street would collapse them onto one point.
     */
    static final double MIN_SECTION_TO_CHAIN_RATIO = 0.5;

    private CorridorPlacement() {
    }

    /**
     * The corridor as a polyline: the segments {x1, y1, x2, y2} pointing along {@code axis}, chained in
     * axis order.
     *
     * @throws IllegalArgumentException if no segment points along the axis or the chain has a gap
     */
    static List<double[]> polyline(List<double[]> segments, double[] axis) {
        List<double[]> along = new ArrayList<>(segments.stream()
                .filter(s -> (s[2] - s[0]) * axis[0] + (s[3] - s[1]) * axis[1] > 0).toList());
        if (along.isEmpty()) {
            throw new IllegalArgumentException("No corridor segment points along the axis");
        }
        along.sort(Comparator.comparingDouble(s -> s[0] * axis[0] + s[1] * axis[1]));
        List<double[]> points = new ArrayList<>();
        points.add(new double[]{along.get(0)[0], along.get(0)[1]});
        for (int i = 0; i < along.size(); i++) {
            double[] s = along.get(i);
            double[] last = points.get(points.size() - 1);
            if (Math.hypot(s[0] - last[0], s[1] - last[1]) > MAX_GAP_METERS) {
                throw new IllegalArgumentException("The corridor has a gap between (" + last[0] + ", " + last[1]
                        + ") and (" + s[0] + ", " + s[1] + ")");
            }
            points.add(new double[]{s[2], s[3]});
        }
        return points;
    }

    /**
     * Targets for the {@code chain} of 2014 stop coordinates: the first and last stop are projected onto
     * the polyline, every stop lies between them at its relative position along the chain.
     */
    static List<double[]> targets(List<double[]> chain, List<double[]> polyline) {
        double[] cumulative = new double[chain.size()];
        for (int i = 1; i < chain.size(); i++) {
            cumulative[i] = cumulative[i - 1] + Math.hypot(chain.get(i)[0] - chain.get(i - 1)[0],
                    chain.get(i)[1] - chain.get(i - 1)[1]);
        }
        double total = cumulative[chain.size() - 1];
        if (!(total > 0)) {
            throw new IllegalArgumentException("The stop chain has no length");
        }
        double from = arcPosition(polyline, chain.get(0));
        double to = arcPosition(polyline, chain.get(chain.size() - 1));
        if (Math.abs(to - from) < MIN_SECTION_TO_CHAIN_RATIO * total) {
            throw new IllegalArgumentException("The street section between the projections of the section's end stops is "
                    + Math.abs(to - from) + " m long, less than " + MIN_SECTION_TO_CHAIN_RATIO + " of the 2014 stop chain ("
                    + total + " m); the stops would be squeezed together or collapse");
        }
        List<double[]> targets = new ArrayList<>();
        for (double c : cumulative) {
            targets.add(pointAt(polyline, from + c / total * (to - from)));
        }
        return targets;
    }

    /** Arc length along the polyline to the point nearest to {@code p}. */
    private static double arcPosition(List<double[]> polyline, double[] p) {
        double best = Double.POSITIVE_INFINITY;
        double position = 0;
        double start = 0;
        for (int i = 1; i < polyline.size(); i++) {
            double[] s = {polyline.get(i - 1)[0], polyline.get(i - 1)[1], polyline.get(i)[0], polyline.get(i)[1]};
            double length = Math.hypot(s[2] - s[0], s[3] - s[1]);
            double d = SegmentGeometry.distance(p[0], p[1], s);
            if (d < best) {
                best = d;
                position = start + SegmentGeometry.parameter(p[0], p[1], s) * length;
            }
            start += length;
        }
        return position;
    }

    private static double[] pointAt(List<double[]> polyline, double arc) {
        double start = 0;
        for (int i = 1; i < polyline.size(); i++) {
            double[] a = polyline.get(i - 1);
            double[] b = polyline.get(i);
            double length = Math.hypot(b[0] - a[0], b[1] - a[1]);
            if (arc <= start + length || i == polyline.size() - 1) {
                double t = length == 0 ? 0 : Math.max(0, Math.min(1, (arc - start) / length));
                return new double[]{a[0] + t * (b[0] - a[0]), a[1] + t * (b[1] - a[1])};
            }
            start += length;
        }
        return polyline.get(0).clone();
    }
}
