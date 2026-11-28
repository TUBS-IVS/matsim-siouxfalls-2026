package org.matsim.prepare.transit;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SegmentGeometryTest {

    private static final double EPS = 1e-9;
    private static final double[] EAST = {0, 0, 100, 0};

    @Test
    void projectsOntoTheSegment() {
        assertArrayEquals(new double[]{30, 0}, SegmentGeometry.project(30, 40, EAST), EPS);
        assertEquals(40.0, SegmentGeometry.distance(30, 40, EAST), EPS);
    }

    @Test
    void projectionIsClampedToTheEnds() {
        assertArrayEquals(new double[]{100, 0}, SegmentGeometry.project(150, 10, EAST), EPS);
        assertEquals(Math.hypot(50, 10), SegmentGeometry.distance(150, 10, EAST), EPS);
    }

    @Test
    void alignmentRespectsTheMaximumDeviation() {
        assertTrue(SegmentGeometry.isAligned(EAST, 1, 0, 45));
        assertTrue(SegmentGeometry.isAligned(direction(44), 1, 0, 45));
        assertFalse(SegmentGeometry.isAligned(direction(46), 1, 0, 45));
        assertFalse(SegmentGeometry.isAligned(new double[]{100, 0, 0, 0}, 1, 0, 45), "opposite direction");
    }

    @Test
    void parameterIsThePositionAlongTheSegment() {
        assertEquals(0.3, SegmentGeometry.parameter(30, 40, EAST), EPS);
        assertEquals(1.0, SegmentGeometry.parameter(150, 0, EAST), EPS);
        assertEquals(0.0, SegmentGeometry.parameter(-5, 0, EAST), EPS);
    }

    private static double[] direction(double degrees) {
        double r = Math.toRadians(degrees);
        return new double[]{0, 0, 100 * Math.cos(r), 100 * Math.sin(r)};
    }
}
