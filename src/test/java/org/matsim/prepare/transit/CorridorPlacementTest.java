package org.matsim.prepare.transit;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CorridorPlacementTest {

    private static final double EPS = 1e-9;
    private static final double[] NORTH = {0, 1};

    @Test
    void thePolylineChainsTheSegmentsAlongTheAxis() {
        List<double[]> segments = List.of(
                new double[]{0, 100, 0, 300},   // northbound, second
                new double[]{0, 300, 0, 100},   // southbound twin, left out
                new double[]{0, 0, 0, 100});    // northbound, first
        List<double[]> polyline = CorridorPlacement.polyline(segments, NORTH);
        assertEquals(3, polyline.size());
        assertArrayEquals(new double[]{0, 0}, polyline.get(0), EPS);
        assertArrayEquals(new double[]{0, 100}, polyline.get(1), EPS);
        assertArrayEquals(new double[]{0, 300}, polyline.get(2), EPS);
    }

    @Test
    void aGapInTheCorridorFails() {
        List<double[]> segments = List.of(new double[]{0, 0, 0, 100}, new double[]{0, 150, 0, 300});
        assertThrows(IllegalArgumentException.class, () -> CorridorPlacement.polyline(segments, NORTH));
    }

    @Test
    void stopsKeepTheir2014RelativePositions() {
        List<double[]> polyline = List.of(new double[]{0, 0}, new double[]{0, 1000});
        List<double[]> targets = CorridorPlacement.targets(
                List.of(new double[]{100, 0}, new double[]{100, 500}, new double[]{100, 1000}), polyline);
        assertArrayEquals(new double[]{0, 0}, targets.get(0), EPS);
        assertArrayEquals(new double[]{0, 500}, targets.get(1), EPS);
        assertArrayEquals(new double[]{0, 1000}, targets.get(2), EPS);
    }

    @Test
    void aShorterCorridorCompressesTheSpacing() {
        // the corridor ends at y = 600, the 2014 stops reach y = 1000
        List<double[]> polyline = List.of(new double[]{0, 0}, new double[]{0, 600});
        List<double[]> targets = CorridorPlacement.targets(
                List.of(new double[]{100, 0}, new double[]{100, 500}, new double[]{100, 1000}), polyline);
        assertArrayEquals(new double[]{0, 300}, targets.get(1), EPS);
        assertArrayEquals(new double[]{0, 600}, targets.get(2), EPS);
    }

    @Test
    void aChainAcrossTheStreetFailsInsteadOfCollapsing() {
        // all three stops project onto the same point of the street
        List<double[]> polyline = List.of(new double[]{0, 0}, new double[]{0, 1000});
        assertThrows(IllegalArgumentException.class, () -> CorridorPlacement.targets(
                List.of(new double[]{100, 500}, new double[]{200, 500}, new double[]{300, 500}), polyline));
    }

    @Test
    void aStreetSectionShorterThanHalfTheChainFails() {
        List<double[]> polyline = List.of(new double[]{0, 0}, new double[]{0, 300});
        assertThrows(IllegalArgumentException.class, () -> CorridorPlacement.targets(
                List.of(new double[]{100, 0}, new double[]{100, 500}, new double[]{100, 1000}), polyline));
    }

    @Test
    void aChainAgainstThePolylineDirectionIsPlacedInItsOwnOrder() {
        List<double[]> polyline = List.of(new double[]{0, 0}, new double[]{0, 600});
        List<double[]> targets = CorridorPlacement.targets(
                List.of(new double[]{100, 1000}, new double[]{100, 500}, new double[]{100, 0}), polyline);
        assertArrayEquals(new double[]{0, 600}, targets.get(0), EPS);
        assertArrayEquals(new double[]{0, 300}, targets.get(1), EPS);
        assertArrayEquals(new double[]{0, 0}, targets.get(2), EPS);
    }
}
