package org.matsim.prepare.transit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.router.DijkstraFactory;
import org.matsim.core.trafficmonitoring.FreeSpeedTravelTime;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A slow road A-B lies on the 2014 route (y = 0); a fast detour A-C-D-B runs 1 km north of it.
 * Without the corridor the detour wins (60 s against 100 s); with a 100 m penalty distance it costs
 * 460 against 100.
 */
class CorridorTravelDisutilityTest {

    private static final List<double[]> ROUTE = List.<double[]>of(new double[]{0, 0, 1000, 0});

    private Network network;

    @BeforeEach
    void setUp() {
        network = NetworkUtils.createNetwork();
        TestNetworks.node(network, "s", -100, 0);
        TestNetworks.node(network, "a", 0, 0);
        TestNetworks.node(network, "b", 1000, 0);
        TestNetworks.node(network, "c", 0, 1000);
        TestNetworks.node(network, "d", 1000, 1000);
        TestNetworks.node(network, "e", 1100, 0);
        TestNetworks.link(network, "sa", "s", "a", 10, "residential");
        TestNetworks.link(network, "ab", "a", "b", 10, "residential");
        TestNetworks.link(network, "ac", "a", "c", 50, "primary");
        TestNetworks.link(network, "cd", "c", "d", 50, "primary");
        TestNetworks.link(network, "db", "d", "b", 50, "primary");
        TestNetworks.link(network, "be", "b", "e", 10, "residential");
    }

    @Test
    void theCorridorKeepsThePathOnTheRoute() {
        assertEquals(List.of("ab"), route(new CorridorTravelDisutility(ROUTE, 100)));
    }

    @Test
    void withoutAPenaltyTheFastDetourWins() {
        assertEquals(List.of("ac", "cd", "db"), route(new CorridorTravelDisutility(ROUTE, 1e12)));
    }

    @Test
    void costIsTravelTimeTimesDistanceFactor() {
        CorridorTravelDisutility cost = new CorridorTravelDisutility(ROUTE, 100);
        Link ac = network.getLinks().get(Id.createLinkId("ac"));
        // 1000 m at 50 m/s = 20 s; midpoint (0, 500) is 500 m off the route: factor 1 + 500 / 100 = 6
        assertEquals(120.0, cost.getLinkTravelDisutility(ac, 0, null, null), 1e-9);
        assertEquals(120.0, cost.getLinkMinimumTravelDisutility(ac), 1e-9);
    }

    private List<String> route(CorridorTravelDisutility cost) {
        var router = new DijkstraFactory().createPathCalculator(network, cost, new FreeSpeedTravelTime());
        var path = router.calcLeastCostPath(network.getLinks().get(Id.createLinkId("sa")),
                network.getLinks().get(Id.createLinkId("be")), 0, null, null);
        return path.links.stream().map(l -> l.getId().toString()).toList();
    }
}
