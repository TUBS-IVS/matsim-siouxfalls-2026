package org.matsim.prepare.osm;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LinkProximityTest {

    private static final double EPS = 1e-9;

    private final LinkProximity oneSegment = new LinkProximity(List.<double[]>of(new double[]{0, 0, 100, 0}));

    @Test
    void perpendicularDistanceInsideTheSegment() {
        assertEquals(30.0, oneSegment.distanceToNearestMeters(50, 30), EPS);
    }

    @Test
    void distanceBeyondTheEndIsToTheEndpoint() {
        assertEquals(40.0, oneSegment.distanceToNearestMeters(-40, 0), EPS);
        assertEquals(50.0, oneSegment.distanceToNearestMeters(130, 40), EPS); // 30-40-50 triangle
    }

    @Test
    void nearestOfSeveralSegmentsWins() {
        LinkProximity two = new LinkProximity(List.of(new double[]{0, 0, 100, 0}, new double[]{0, 50, 100, 50}));
        assertEquals(10.0, two.distanceToNearestMeters(20, 40), EPS);
    }

    @Test
    void degenerateSegmentIsAPoint() {
        LinkProximity point = new LinkProximity(List.<double[]>of(new double[]{5, 5, 5, 5}));
        assertEquals(5.0, point.distanceToNearestMeters(8, 9), EPS);
    }

    @Test
    void summaryUsesNearestRankQuantiles() {
        double[] distances = new double[100];
        for (int i = 0; i < 100; i++) {
            distances[i] = i + 1; // 1 .. 100 m
        }
        ProximitySummary s = ProximitySummary.of(distances);
        assertEquals(100, s.count());
        assertEquals(50.0, s.medianMeters(), EPS);  // index ceil(0.5*100)-1 = 49
        assertEquals(99.0, s.p99Meters(), EPS);     // index ceil(0.99*100)-1 = 98
        assertEquals(100.0, s.maxMeters(), EPS);
        assertEquals(1.0, s.shareWithin100Meters(), EPS);
    }

    @Test
    void summarizeMeasuresEveryPoint() {
        ProximitySummary s = oneSegment.summarize(List.of(new double[]{50, 10}, new double[]{50, 200}));
        assertEquals(2, s.count());
        assertEquals(200.0, s.maxMeters(), EPS);
        assertEquals(0.5, s.shareWithin100Meters(), EPS);
    }

    @Test
    void emptyInputsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new LinkProximity(List.of()));
        assertThrows(IllegalArgumentException.class, () -> ProximitySummary.of(new double[0]));
        assertThrows(IllegalArgumentException.class, () -> new LinkProximity(List.<double[]>of(new double[]{1, 2, 3})));
    }
}
