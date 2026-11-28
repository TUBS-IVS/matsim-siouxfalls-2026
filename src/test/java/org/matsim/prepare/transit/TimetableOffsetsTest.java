package org.matsim.prepare.transit;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TimetableOffsetsTest {

    private static final double EPS = 1e-9;

    @Test
    void theScheduleSpeedIsSixHundredMetresPerMinute() {
        assertEquals(10.0, TimetableOffsets.SCHEDULE_SPEED_METERS_PER_SECOND, EPS);
    }

    @Test
    void distancesCountTheLinksAfterTheFirstStopLink() {
        // two stops on link 2 share the same distance
        assertArrayEquals(new double[]{0, 600, 1200, 1200}, TimetableOffsets.distancesFromFirstStopMeters(
                new double[]{100, 600, 600, 50}, new int[]{0, 1, 2, 2}), EPS);
    }

    @Test
    void distancesStartAtTheFirstStopsLink() {
        assertArrayEquals(new double[]{0, 650}, TimetableOffsets.distancesFromFirstStopMeters(
                new double[]{100, 600, 600, 50}, new int[]{1, 3}), EPS);
    }

    @Test
    void offsetsAddDistanceOverSpeedToTheFirstOffset() {
        assertArrayEquals(new double[]{60, 120, 180, 180},
                TimetableOffsets.offsetsSeconds(60, new double[]{0, 600, 1200, 1200}, 10), EPS);
    }

    @Test
    void offsetsAreRoundedToWholeSeconds() {
        assertArrayEquals(new double[]{60, 65}, TimetableOffsets.offsetsSeconds(60, new double[]{0, 46}, 10), EPS);
    }

    @Test
    void decreasingIndicesAndBadSpeedsAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> TimetableOffsets.distancesFromFirstStopMeters(new double[]{100, 100}, new int[]{1, 0}));
        assertThrows(IllegalArgumentException.class,
                () -> TimetableOffsets.distancesFromFirstStopMeters(new double[]{100, 100}, new int[]{0, 2}));
        assertThrows(IllegalArgumentException.class,
                () -> TimetableOffsets.offsetsSeconds(60, new double[]{0}, 0));
        assertThrows(IllegalArgumentException.class,
                () -> TimetableOffsets.offsetsSeconds(60, new double[]{0}, Double.NaN));
    }
}
