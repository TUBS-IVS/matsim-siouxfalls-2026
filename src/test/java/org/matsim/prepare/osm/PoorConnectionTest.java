package org.matsim.prepare.osm;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PoorConnectionTest {

    /** Default network: one straight link along the x axis from x = 0 to x = 1000 m. */
    private final LinkProximity defaultNetwork = new LinkProximity(List.<double[]>of(new double[]{0, 0, 1000, 0}));

    @Test
    void onlyFacilitiesBeyondTheThresholdArePoorlyConnected() {
        List<double[]> poor = PoorConnection.poorlyConnected(List.of(
                        new double[]{500, 50},    // 50 m: well connected
                        new double[]{200, 100},   // exactly the threshold: well connected
                        new double[]{500, 300}),  // 300 m: poorly connected
                defaultNetwork, 100);
        assertEquals(1, poor.size());
        assertArrayEquals(new double[]{500, 300}, poor.get(0));
    }

    @Test
    void noPoorlyConnectedFacilityMeansAnEmptyList() {
        assertTrue(PoorConnection.poorlyConnected(List.<double[]>of(new double[]{10, 10}), defaultNetwork, 100).isEmpty());
    }

    @Test
    void negativeOrNanThresholdIsRejected() {
        List<double[]> facilities = List.<double[]>of(new double[]{0, 0});
        assertThrows(IllegalArgumentException.class,
                () -> PoorConnection.poorlyConnected(facilities, defaultNetwork, -1));
        assertThrows(IllegalArgumentException.class,
                () -> PoorConnection.poorlyConnected(facilities, defaultNetwork, Double.NaN));
    }

    @Test
    void defaultIsTheSpecAssumption() {
        assertEquals(100.0, PoorConnection.THRESHOLD_METERS);
    }
}
