package org.matsim.prepare.transit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.network.NetworkUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * An eastbound tertiary road n0-n4 (4 links of 100 m) with its westbound twin, a fast primary detour
 * 1 km north and a service shortcut n0-n4. The 2014 route runs along y = 0.
 */
class BusRouteMapperTest {

    private static final List<double[]> ROUTE_2014 = List.<double[]>of(new double[]{0, 0, 400, 0});
    private static final double[] EAST = {1, 0};
    private static final double[] NORTH = {0, 1};
    private static final double[] WEST = {-1, 0};

    private Network network;

    @BeforeEach
    void setUp() {
        network = NetworkUtils.createNetwork();
        for (int i = 0; i <= 4; i++) {
            TestNetworks.node(network, "n" + i, 100 * i, 0);
        }
        TestNetworks.node(network, "d1", 100, 1000);
        TestNetworks.node(network, "d2", 300, 1000);
        for (int i = 0; i < 4; i++) {
            TestNetworks.link(network, "e" + i + (i + 1), "n" + i, "n" + (i + 1), 10, "tertiary");
            TestNetworks.link(network, "w" + (i + 1) + i, "n" + (i + 1), "n" + i, 10, "tertiary");
        }
        TestNetworks.link(network, "up", "n1", "d1", 50, "primary");
        TestNetworks.link(network, "across", "d1", "d2", 50, "primary");
        TestNetworks.link(network, "down", "d2", "n3", 50, "primary");
        TestNetworks.link(network, "shortcut", "n0", "n4", 100, "service");
    }

    @Test
    void theRouteFollowsTheCorridorAndItsStopsLandInOrder() {
        BusRouteMapper.MappedRoute mapped = new BusRouteMapper(network).map("r1", ROUTE_2014,
                List.of(new double[]{50, 5}, new double[]{250, -8}, new double[]{390, -3}),
                List.of(EAST, EAST, EAST));

        assertEquals(List.of("e01", "e12", "e23", "e34"), ids(mapped.links()));
        assertEquals(List.of(0, 2, 3), pathIndices(mapped));
        assertArrayEquals(new double[]{0, 200, 300}, mapped.distancesFromFirstStopMeters(), 1e-9);
        assertEquals(400.0, mapped.lengthMeters(), 1e-9);
    }

    @Test
    void theRouteServesEveryStopOfAUShapedLine() {
        // east along y = 0, north along x = 400, west along y = 400; a fast primary cuts through the middle
        Network u = NetworkUtils.createNetwork();
        TestNetworks.node(u, "a0", 0, 0);
        TestNetworks.node(u, "a1", 200, 0);
        TestNetworks.node(u, "a2", 400, 0);
        TestNetworks.node(u, "b1", 400, 200);
        TestNetworks.node(u, "b2", 400, 400);
        TestNetworks.node(u, "c1", 200, 400);
        TestNetworks.node(u, "c2", 0, 400);
        TestNetworks.link(u, "a01", "a0", "a1", 10, "tertiary");
        TestNetworks.link(u, "a12", "a1", "a2", 10, "tertiary");
        TestNetworks.link(u, "b01", "a2", "b1", 10, "tertiary");
        TestNetworks.link(u, "b12", "b1", "b2", 10, "tertiary");
        TestNetworks.link(u, "c01", "b2", "c1", 10, "tertiary");
        TestNetworks.link(u, "c12", "c1", "c2", 10, "tertiary");
        TestNetworks.link(u, "cut", "a1", "c1", 50, "primary");
        List<double[]> route2014 = List.of(new double[]{0, 0, 400, 0}, new double[]{400, 0, 400, 400},
                new double[]{400, 400, 0, 400});

        BusRouteMapper.MappedRoute mapped = new BusRouteMapper(u).map("r-u", route2014,
                List.of(new double[]{100, 5}, new double[]{395, 100}, new double[]{100, 395}),
                List.of(EAST, NORTH, WEST));

        assertEquals(List.of("a01", "a12", "b01", "b12", "c01", "c12"), ids(mapped.links()));
        assertEquals(List.of(0, 2, 5), pathIndices(mapped));
        assertEquals(5.0, mapped.stops().get(1).displacementMeters(), 1e-9);
    }

    @Test
    void minorRoadsAreNeverUsedEvenWhenCloser() {
        // a residential road 5 m from the stops and a tertiary road 55 m from them
        Network twoRoads = NetworkUtils.createNetwork();
        for (int i = 0; i <= 2; i++) {
            TestNetworks.node(twoRoads, "r" + i, 100 * i, 0);
            TestNetworks.node(twoRoads, "m" + i, 100 * i, 60);
        }
        for (int i = 0; i < 2; i++) {
            TestNetworks.link(twoRoads, "r" + i + (i + 1), "r" + i, "r" + (i + 1), 10, "residential");
            TestNetworks.link(twoRoads, "m" + i + (i + 1), "m" + i, "m" + (i + 1), 10, "tertiary");
        }

        BusRouteMapper.MappedRoute mapped = new BusRouteMapper(twoRoads).map("r-main",
                List.<double[]>of(new double[]{0, 0, 200, 0}),
                List.of(new double[]{50, 5}, new double[]{150, 5}), List.of(EAST, EAST));

        assertEquals(List.of("m01", "m12"), ids(mapped.links()));
        assertEquals(55.0, mapped.stops().get(0).displacementMeters(), 1e-9);
    }

    @Test
    void aStopBesideADeadEndStubIsServedFromTheThroughRoadWithoutAUTurn() {
        // a road north n0-n1-n2 with a dead-end stub n1-s heading east; the middle stop heads east (2014)
        // and lies 10 m from the stub, but serving the stub needs a U-turn at its dead end
        Network stub = NetworkUtils.createNetwork();
        TestNetworks.node(stub, "n0", 0, 0);
        TestNetworks.node(stub, "n1", 0, 100);
        TestNetworks.node(stub, "n2", 0, 300);
        TestNetworks.node(stub, "s", 40, 100);
        TestNetworks.link(stub, "up01", "n0", "n1", 10, "tertiary");
        TestNetworks.link(stub, "up12", "n1", "n2", 10, "tertiary");
        TestNetworks.link(stub, "stubOut", "n1", "s", 10, "tertiary");
        TestNetworks.link(stub, "stubBack", "s", "n1", 10, "tertiary");

        BusRouteMapper.MappedRoute mapped = new BusRouteMapper(stub).map("r-stub",
                List.<double[]>of(new double[]{0, 0, 0, 300}),
                List.of(new double[]{5, 50}, new double[]{30, 110}, new double[]{5, 250}), List.of(NORTH, EAST, NORTH));

        assertEquals(List.of("up01", "up12"), ids(mapped.links()));
    }

    @Test
    void aChainThatNeedsAUTurnFails() {
        // one street with both directions; the second stop heads west, so it can only lie on the westbound
        // link, which the bus reaches from the eastbound link by a U-turn only
        Network street = NetworkUtils.createNetwork();
        TestNetworks.node(street, "a0", 0, 0);
        TestNetworks.node(street, "a1", 100, 0);
        TestNetworks.link(street, "ab", "a0", "a1", 10, "tertiary");
        TestNetworks.link(street, "ba", "a1", "a0", 10, "tertiary");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> new BusRouteMapper(street)
                .map("r-uturn", List.<double[]>of(new double[]{0, 0, 100, 0}),
                        List.of(new double[]{50, 5}, new double[]{50, -5}), List.of(EAST, WEST)));
        assertTrue(e.getMessage().contains("r-uturn"), e.getMessage());
    }

    @Test
    void aFixedViaLinkIsUsedForItsStop() {
        // stop 1 would lie on e23; an earlier route already placed it on e12
        List<Id<Link>> fixed = new ArrayList<>(Arrays.asList(null, Id.createLinkId("e12"), null));
        BusRouteMapper.MappedRoute mapped = new BusRouteMapper(network).map("r-fix", ROUTE_2014,
                List.of(new double[]{50, 5}, new double[]{250, -8}, new double[]{390, -3}),
                List.of(EAST, EAST, EAST), fixed);

        assertEquals(List.of("e01", "e12", "e23", "e34"), ids(mapped.links()));
        assertEquals(List.of(0, 1, 3), pathIndices(mapped));
        assertEquals(200.0, mapped.stops().get(1).x(), 1e-9);
    }

    @Test
    void aFixedViaLinkOffTheMainRoadsFails() {
        List<Id<Link>> fixed = new ArrayList<>(Arrays.asList(Id.createLinkId("shortcut"), null));
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> new BusRouteMapper(network)
                .map("r-svc", ROUTE_2014, List.of(new double[]{50, 5}, new double[]{390, -3}), List.of(EAST, EAST), fixed));
        assertTrue(e.getMessage().contains("r-svc"), e.getMessage());
    }

    @Test
    void consecutiveStopsStayOnOneRoadInsteadOfAlternating() {
        // a fast primary road along y = 0 and a slow tertiary road along y = 120, not connected; the stops
        // lie between them and are alternately closer to one and the other
        Network parallel = NetworkUtils.createNetwork();
        for (int i = 0; i <= 4; i++) {
            TestNetworks.node(parallel, "m" + i, 500 * i, 0);
            TestNetworks.node(parallel, "t" + i, 500 * i, 120);
        }
        for (int i = 0; i < 4; i++) {
            TestNetworks.link(parallel, "pr" + i + (i + 1), "m" + i, "m" + (i + 1), 30, "primary");
            TestNetworks.link(parallel, "te" + i + (i + 1), "t" + i, "t" + (i + 1), 10, "tertiary");
        }

        BusRouteMapper.MappedRoute mapped = new BusRouteMapper(parallel).map("r-par",
                List.<double[]>of(new double[]{0, 60, 2000, 60}),
                List.of(new double[]{250, 50}, new double[]{750, 70}, new double[]{1250, 50}, new double[]{1750, 70}),
                List.of(EAST, EAST, EAST, EAST));

        assertEquals(List.of("pr01", "pr12", "pr23", "pr34"), ids(mapped.links()));
        assertEquals(List.of(50.0, 70.0, 50.0, 70.0), mapped.stops().stream().map(s -> s.displacementMeters()).toList());
    }

    @Test
    void stopsNeverLieOnMotorwaysButPathsMayUseThem() {
        // an eastbound motorway along y = 0 and two pieces of a tertiary road along y = 100, joined only by
        // an on-ramp, the motorway and an off-ramp; both stops lie 30 m from the motorway and 70 m from the tertiary
        Network n = NetworkUtils.createNetwork();
        TestNetworks.node(n, "m0", 0, 0);
        TestNetworks.node(n, "ma", 300, 0);
        TestNetworks.node(n, "mb", 700, 0);
        TestNetworks.node(n, "m2", 1000, 0);
        TestNetworks.node(n, "t0", 0, 100);
        TestNetworks.node(n, "t1", 200, 100);
        TestNetworks.node(n, "t2", 800, 100);
        TestNetworks.node(n, "t3", 1000, 100);
        TestNetworks.link(n, "mw0a", "m0", "ma", 30, "motorway");
        TestNetworks.link(n, "mwab", "ma", "mb", 30, "motorway");
        TestNetworks.link(n, "mwb2", "mb", "m2", 30, "motorway");
        TestNetworks.link(n, "te01", "t0", "t1", 10, "tertiary");
        TestNetworks.link(n, "te23", "t2", "t3", 10, "tertiary");
        TestNetworks.link(n, "onRamp", "t1", "ma", 20, "motorway_link");
        TestNetworks.link(n, "offRamp", "mb", "t2", 20, "motorway_link");

        BusRouteMapper.MappedRoute mapped = new BusRouteMapper(n).map("r-mw",
                List.<double[]>of(new double[]{0, 30, 1000, 30}),
                List.of(new double[]{100, 30}, new double[]{900, 30}), List.of(EAST, EAST));

        assertEquals(List.of("te01", "onRamp", "mwab", "offRamp", "te23"), ids(mapped.links()));
        assertEquals(List.of(70.0, 70.0), mapped.stops().stream().map(s -> s.displacementMeters()).toList());
    }

    @Test
    void aStopWithoutAStopRoadWithin300MetersFails() {
        // a tertiary road along y = 500 and a motorway along y = 0; the second stop lies 10 m from the
        // motorway, which is no stop road, and 490 m from the tertiary
        Network n = NetworkUtils.createNetwork();
        for (int i = 0; i <= 2; i++) {
            TestNetworks.node(n, "t" + i, 500 * i, 500);
            TestNetworks.node(n, "m" + i, 500 * i, 0);
        }
        for (int i = 0; i < 2; i++) {
            TestNetworks.link(n, "te" + i + (i + 1), "t" + i, "t" + (i + 1), 10, "tertiary");
            TestNetworks.link(n, "mw" + i + (i + 1), "m" + i, "m" + (i + 1), 30, "motorway");
        }

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> new BusRouteMapper(n)
                .map("r-far", List.<double[]>of(new double[]{0, 250, 1000, 250}),
                        List.of(new double[]{100, 480}, new double[]{900, 10}), List.of(EAST, EAST)));
        assertTrue(e.getMessage().contains("r-far"), e.getMessage());
        assertTrue(e.getMessage().contains("corridor override"), e.getMessage());
    }

    @Test
    void twoStopsOnTheOnlyLinkAgainstItsDirectionFail() {
        Network oneRoad = NetworkUtils.createNetwork();
        TestNetworks.node(oneRoad, "x0", 0, 0);
        TestNetworks.node(oneRoad, "x1", 100, 0);
        TestNetworks.link(oneRoad, "x01", "x0", "x1", 10, "tertiary");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> new BusRouteMapper(oneRoad)
                .map("r-back", List.<double[]>of(new double[]{0, 0, 100, 0}),
                        List.of(new double[]{80, 5}, new double[]{20, 5}), List.of(EAST, EAST)));
        assertTrue(e.getMessage().contains("r-back"), e.getMessage());
    }

    @Test
    void noAlignedLinkFailsWithTheRouteId() {
        // a separate network with a single eastbound link: no candidate heads west
        Network eastOnly = NetworkUtils.createNetwork();
        TestNetworks.node(eastOnly, "x0", 0, 0);
        TestNetworks.node(eastOnly, "x1", 100, 0);
        TestNetworks.link(eastOnly, "x01", "x0", "x1", 10, "tertiary");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> new BusRouteMapper(eastOnly)
                .map("r-west", List.<double[]>of(new double[]{100, 0, 0, 0}),
                        List.of(new double[]{50, 5}, new double[]{10, 5}), List.of(WEST, WEST)));
        assertTrue(e.getMessage().contains("r-west"), e.getMessage());
    }

    @Test
    void anUnreachableStopFailsWithTheRouteId() {
        // two eastbound roads 1 km apart without a connection
        Network cut = NetworkUtils.createNetwork();
        TestNetworks.node(cut, "a0", 0, 0);
        TestNetworks.node(cut, "a1", 100, 0);
        TestNetworks.node(cut, "b0", 1000, 0);
        TestNetworks.node(cut, "b1", 1100, 0);
        TestNetworks.link(cut, "a01", "a0", "a1", 10, "tertiary");
        TestNetworks.link(cut, "b01", "b0", "b1", 10, "tertiary");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> new BusRouteMapper(cut)
                .map("r-cut", List.<double[]>of(new double[]{0, 0, 1100, 0}),
                        List.of(new double[]{50, 5}, new double[]{1050, 5}), List.of(EAST, EAST)));
        assertTrue(e.getMessage().contains("r-cut"), e.getMessage());
    }

    private static List<String> ids(List<Link> links) {
        return links.stream().map(l -> l.getId().toString()).toList();
    }

    private static List<Integer> pathIndices(BusRouteMapper.MappedRoute mapped) {
        return mapped.stops().stream().map(s -> s.pathIndex()).toList();
    }
}
