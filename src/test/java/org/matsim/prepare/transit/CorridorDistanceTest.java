package org.matsim.prepare.transit;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.network.NetworkUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CorridorDistanceTest {

    private static final double EPS = 1e-9;
    private static final List<double[]> ROUTE_2014 = List.<double[]>of(new double[]{0, 0, 400, 0});

    @Test
    void linksOnThe2014RouteHaveNoCorridorDistance() {
        Network n = NetworkUtils.createNetwork();
        TestNetworks.node(n, "a", 0, 0);
        TestNetworks.node(n, "b", 100, 0);
        TestNetworks.node(n, "c", 400, 0);
        List<Link> links = List.of(TestNetworks.link(n, "ab", "a", "b", 10, "primary"),
                TestNetworks.link(n, "bc", "b", "c", 10, "primary"));

        CorridorDistance.Summary s = CorridorDistance.of(links, ROUTE_2014);

        assertEquals(0.0, s.meanMeters(), EPS);
        assertEquals(0.0, s.maxMeters(), EPS);
    }

    @Test
    void theMeanIsWeightedByLinkLength() {
        // a 100 m link 10 m off the route and a 300 m link 50 m off it: (100 * 10 + 300 * 50) / 400 = 40
        Network n = NetworkUtils.createNetwork();
        TestNetworks.node(n, "a", 0, 10);
        TestNetworks.node(n, "b", 100, 10);
        TestNetworks.node(n, "c", 100, 50);
        TestNetworks.node(n, "d", 400, 50);
        List<Link> links = List.of(TestNetworks.link(n, "ab", "a", "b", 10, "primary"),
                TestNetworks.link(n, "cd", "c", "d", 10, "primary"));

        CorridorDistance.Summary s = CorridorDistance.of(links, ROUTE_2014);

        assertEquals(40.0, s.meanMeters(), EPS);
        assertEquals(50.0, s.maxMeters(), EPS);
    }
}
