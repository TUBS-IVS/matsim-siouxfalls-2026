package org.matsim.prepare.transit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 2014: one eastbound abstract road along y = 0 (links L1, L2) and a parallel one along y = 50 (M1, M2).
 * OSM: eastbound tertiary roads along y = 0 (e01..e34) and y = 60 (p01..p34), with westbound twins of
 * the first.
 */
class BusNetworkBuilderTest {

    private Network osm;
    private Network network2014;
    private TransitSchedule schedule2014;

    @BeforeEach
    void setUp() {
        osm = NetworkUtils.createNetwork();
        for (int i = 0; i <= 4; i++) {
            TestNetworks.node(osm, "n" + i, 100 * i, 0);
            TestNetworks.node(osm, "p" + i, 100 * i, 60);
        }
        for (int i = 0; i < 4; i++) {
            TestNetworks.link(osm, "e" + i + (i + 1), "n" + i, "n" + (i + 1), 10, "tertiary");
            TestNetworks.link(osm, "w" + (i + 1) + i, "n" + (i + 1), "n" + i, 10, "tertiary");
            TestNetworks.link(osm, "p" + i + (i + 1), "p" + i, "p" + (i + 1), 10, "tertiary");
        }
        network2014 = NetworkUtils.createNetwork();
        TestNetworks.node(network2014, "o0", 0, 0);
        TestNetworks.node(network2014, "o1", 200, 0);
        TestNetworks.node(network2014, "o2", 400, 0);
        TestNetworks.node(network2014, "m0", 0, 50);
        TestNetworks.node(network2014, "m1", 200, 50);
        TestNetworks.node(network2014, "m2", 400, 50);
        TestNetworks.link(network2014, "L1", "o0", "o1", 13.89, "urban");
        TestNetworks.link(network2014, "L2", "o1", "o2", 13.89, "urban");
        TestNetworks.link(network2014, "M1", "m0", "m1", 13.89, "urban");
        TestNetworks.link(network2014, "M2", "m1", "m2", 13.89, "urban");
        schedule2014 = ScenarioUtils.createScenario(ConfigUtils.createConfig()).getTransitSchedule();
    }

    @Test
    void aRouteKeepsItsTimetableAndGetsDistanceBasedOffsets() {
        TransitStopFacility s1 = stop("s1", 50, 5, "L1");
        TransitStopFacility s2 = stop("s2", 350, 5, "L2");
        route("Line1", "r1", List.of("L1", "L2"), List.of(s1, s2));

        BusNetworkBuilder.Result result = BusNetworkBuilder.build(osm, network2014, schedule2014);

        TransitRoute r = result.schedule().getTransitLines().get(Id.create("Line1", TransitLine.class))
                .getRoutes().get(Id.create("r1", TransitRoute.class));
        assertEquals("e01", r.getRoute().getStartLinkId().toString());
        assertEquals("e34", r.getRoute().getEndLinkId().toString());
        assertEquals(List.of("s1", "s2"), r.getStops().stream().map(s -> s.getStopFacility().getId().toString()).toList());
        // stop 2 lies 300 m further along the path: 60 s + 300 m / 10 m/s = 90 s
        assertEquals(60.0, r.getStops().get(0).getDepartureOffset().seconds(), 1e-9);
        assertEquals(90.0, r.getStops().get(1).getArrivalOffset().seconds(), 1e-9);
        assertEquals(90.0, r.getStops().get(1).getDepartureOffset().seconds(), 1e-9);
        assertFalse(r.getStops().get(1).isAwaitDepartureTime());
        Departure d = r.getDepartures().get(Id.create("d1", Departure.class));
        assertEquals(21600.0, d.getDepartureTime(), 1e-9);
        assertEquals("v1", d.getVehicleId().toString());
        assertEquals("bus", r.getTransportMode());

        TransitStopFacility placed = result.schedule().getFacilities().get(Id.create("s2", TransitStopFacility.class));
        assertEquals("e34", placed.getLinkId().toString());
        assertEquals(350.0, placed.getCoord().getX(), 1e-9);
        assertEquals(0.0, placed.getCoord().getY(), 1e-9);

        assertEquals(Set.of("car", "bus", "pt"), osm.getLinks().get(Id.createLinkId("e12")).getAllowedModes());
        assertEquals(Set.of("car"), osm.getLinks().get(Id.createLinkId("w21")).getAllowedModes());
        BusNetworkBuilder.RouteReport report = result.reports().get("r1");
        assertEquals(400.0, report.length2014Meters(), 1e-9);
        assertEquals(400.0, report.lengthOsmMeters(), 1e-9);
        assertEquals(5.0, report.maxStopDisplacementMeters(), 1e-9);
        assertEquals(0.0, report.meanCorridorDistanceMeters(), 1e-9);
        assertEquals(0.0, report.maxCorridorDistanceMeters(), 1e-9);
        assertEquals(5.0, report.maxDisplacementFrom2014Meters(), 1e-9);
    }

    @Test
    void aCorridorOverridePlacesTheSectionOnTheReplacementStreet() {
        // s2 and s3 move from the southern road (their 2014 alignment) to the northern road p, reached via n1 -> p1
        TestNetworks.link(osm, "n1p1", "n1", "p1", 10, "tertiary");
        for (int i = 0; i < 4; i++) {
            NetworkUtils.setOrigId(osm.getLinks().get(Id.createLinkId("p" + i + (i + 1))), "way-p");
        }
        route("Line1", "r1", List.of("L1", "L2"),
                List.of(stop("s1", 50, 5, "L1"), stop("s2", 250, 5, "L2"), stop("s3", 350, 5, "L2")));
        CorridorOverride override = new CorridorOverride("r1", List.of("s2", "s3"), "s1", Set.of("way-p"),
                new double[]{1, 0}, "test");

        BusNetworkBuilder.Result result = BusNetworkBuilder.build(osm, network2014, schedule2014, List.of(override));

        assertEquals(List.of("e01", "n1p1", "p12", "p23", "p34"), linkIds(result, "Line1", "r1"));
        // chain s1, s2, s3 at 0, 200 and 300 m: s2 lies two thirds of the way from s1's projection (x = 50) to s3's (x = 350)
        TransitStopFacility s2 = result.schedule().getFacilities().get(Id.create("s2", TransitStopFacility.class));
        assertEquals("p23", s2.getLinkId().toString());
        assertEquals(250.0, s2.getCoord().getX(), 1e-9);
        assertEquals(60.0, s2.getCoord().getY(), 1e-9);
        BusNetworkBuilder.RouteReport report = result.reports().get("r1");
        assertEquals(5.0, report.maxStopDisplacementMeters(), 1e-9);
        assertEquals(55.0, report.maxDisplacementFrom2014Meters(), 1e-9);
        BusNetworkBuilder.StopReport stopReport = result.stopReports().get("s2");
        assertEquals("p23", stopReport.linkId());
        assertEquals("tertiary", stopReport.roadType());
        assertEquals(0.0, stopReport.displacementFromTargetMeters(), 1e-9);
        assertEquals(55.0, stopReport.displacementFrom2014Meters(), 1e-9);
        // MATSim serves the stop at the end of p23, (300, 60)
        assertEquals(50.0, stopReport.servedOffsetMeters(), 1e-9);
        assertEquals(List.of("s1", "s2", "s3"), List.copyOf(result.stopReports().keySet()));
        assertEquals(List.of(override), result.overrides());
    }

    @Test
    void aStopOnALinkMissingFromThe2014NetworkFails() {
        route("Line1", "r1", List.of("L1", "L2"), List.of(stop("s1", 50, 5, "L9"), stop("s2", 350, 5, "L2")));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> BusNetworkBuilder.build(osm, network2014, schedule2014));
        assertTrue(e.getMessage().contains("s1") && e.getMessage().contains("L9"), e.getMessage());
    }

    @Test
    void aRouteWithoutADepartureOffsetAtItsFirstStopFails() {
        TransitScheduleFactory f = schedule2014.getFactory();
        List<TransitRouteStop> routeStops = List.of(
                f.createTransitRouteStopBuilder(stop("s1", 50, 5, "L1")).arrivalOffset(60).build(),
                f.createTransitRouteStopBuilder(stop("s2", 350, 5, "L2")).arrivalOffset(120).departureOffset(120).build());
        TransitRoute route = f.createTransitRoute(Id.create("r-nooffset", TransitRoute.class),
                RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId("L1"), List.of(), Id.createLinkId("L2")), routeStops, "bus");
        TransitLine line = f.createTransitLine(Id.create("Line1", TransitLine.class));
        line.addRoute(route);
        schedule2014.addTransitLine(line);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> BusNetworkBuilder.build(osm, network2014, schedule2014));
        assertTrue(e.getMessage().contains("r-nooffset"), e.getMessage());
    }

    @Test
    void aRouteThatServesAStopTwiceFails() {
        TransitStopFacility s1 = stop("s1", 50, 5, "L1");
        route("Line1", "r-loop", List.of("L1", "L2"), List.of(s1, stop("s2", 350, 5, "L2"), s1));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> BusNetworkBuilder.build(osm, network2014, schedule2014));
        assertTrue(e.getMessage().contains("r-loop") && e.getMessage().contains("s1"), e.getMessage());
    }

    @Test
    void aMappingErrorNamesTheStopId() {
        // s2 lies 340 m from the nearest road (p34 along y = 60), beyond the candidate radius
        route("Line1", "r1", List.of("L1", "L2"), List.of(stop("s1", 50, 5, "L1"), stop("s2", 350, 400, "L2")));
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> BusNetworkBuilder.build(osm, network2014, schedule2014));
        assertTrue(e.getMessage().contains("stop s2"), e.getMessage());
    }

    @Test
    void anOverrideWithoutStopsOrAxisIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new CorridorOverride("r1", List.of(), "s1", Set.of("way-p"), new double[]{1, 0}, "test"));
        assertThrows(IllegalArgumentException.class,
                () -> new CorridorOverride("r1", List.of("s2"), "s1", Set.of("way-p"), new double[]{0, 0}, "test"));
    }

    @Test
    void anOverrideWhoseStopsAreNotConsecutiveFails() {
        route("Line1", "r1", List.of("L1", "L2"),
                List.of(stop("s1", 50, 5, "L1"), stop("s2", 250, 5, "L2"), stop("s3", 350, 5, "L2")));
        CorridorOverride gap = new CorridorOverride("r1", List.of("s1", "s3"), "s2", Set.of("way-p"), new double[]{1, 0}, "test");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> BusNetworkBuilder.build(osm, network2014, schedule2014, List.of(gap)));
        assertTrue(e.getMessage().contains("not consecutive"), e.getMessage());
    }

    @Test
    void anOverrideWhoseWaysHaveNoLinkFails() {
        route("Line1", "r1", List.of("L1", "L2"),
                List.of(stop("s1", 50, 5, "L1"), stop("s2", 250, 5, "L2"), stop("s3", 350, 5, "L2")));
        CorridorOverride none = new CorridorOverride("r1", List.of("s2", "s3"), "s1", Set.of("way-missing"),
                new double[]{1, 0}, "test");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> BusNetworkBuilder.build(osm, network2014, schedule2014, List.of(none)));
        assertTrue(e.getMessage().contains("way-missing"), e.getMessage());
    }

    @Test
    void anOverrideStopPlacedByAnEarlierRouteFails() {
        // Line0 is mapped first (lines are sorted by id) and places s2 on the southern road
        TransitStopFacility s2 = stop("s2", 250, 5, "L2");
        route("Line0", "r0", List.of("L1", "L2"), List.of(stop("a0", 50, 5, "L1"), s2));
        route("Line1", "r1", List.of("L1", "L2"), List.of(stop("s1", 50, 5, "L1"), s2, stop("s3", 350, 5, "L2")));
        TestNetworks.link(osm, "n1p1", "n1", "p1", 10, "tertiary");
        for (int i = 0; i < 4; i++) {
            NetworkUtils.setOrigId(osm.getLinks().get(Id.createLinkId("p" + i + (i + 1))), "way-p");
        }
        CorridorOverride override = new CorridorOverride("r1", List.of("s2", "s3"), "s1", Set.of("way-p"),
                new double[]{1, 0}, "test");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> BusNetworkBuilder.build(osm, network2014, schedule2014, List.of(override)));
        assertTrue(e.getMessage().contains("s2"), e.getMessage());
    }

    @Test
    void anOverrideForAnUnknownRouteFails() {
        route("Line1", "r1", List.of("L1", "L2"), List.of(stop("s1", 50, 5, "L1"), stop("s2", 350, 5, "L2")));
        CorridorOverride unknown = new CorridorOverride("r-missing", List.of("s2"), "s1", Set.of("way-p"),
                new double[]{1, 0}, "test");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> BusNetworkBuilder.build(osm, network2014, schedule2014, List.of(unknown)));
        assertTrue(e.getMessage().contains("r-missing"), e.getMessage());
    }

    @Test
    void anOverrideWhoseAnchorIsNotNextToTheSectionFails() {
        route("Line1", "r1", List.of("L1", "L2"),
                List.of(stop("s1", 50, 5, "L1"), stop("s2", 250, 5, "L2"), stop("s3", 350, 5, "L2")));
        CorridorOverride gap = new CorridorOverride("r1", List.of("s3"), "s1", Set.of("way-p"), new double[]{1, 0}, "test");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> BusNetworkBuilder.build(osm, network2014, schedule2014, List.of(gap)));
        assertTrue(e.getMessage().contains("s1"), e.getMessage());
    }

    @Test
    void aSharedStopIsOneFacilityOnALinkOfBothRoutes() {
        // connectors let route r2 on the northern road serve the shared stop on the southern one
        TestNetworks.link(osm, "s11", "p1", "n1", 10, "tertiary");
        TestNetworks.link(osm, "n22", "n2", "p2", 10, "tertiary");
        TransitStopFacility shared = stop("shared", 150, 25, "L1");
        route("Line1", "r1", List.of("L1", "L2"), List.of(stop("a1", 50, 5, "L1"), shared, stop("a2", 350, 5, "L2")));
        route("Line2", "r2", List.of("M1", "M2"), List.of(stop("b1", 50, 55, "M1"), shared, stop("b2", 350, 55, "M2")));

        BusNetworkBuilder.Result result = BusNetworkBuilder.build(osm, network2014, schedule2014);

        assertEquals(5, result.schedule().getFacilities().size());
        TransitStopFacility placed = result.schedule().getFacilities().get(Id.create("shared", TransitStopFacility.class));
        assertEquals("e12", placed.getLinkId().toString());
        assertEquals(List.of("e01", "e12", "e23", "e34"), linkIds(result, "Line1", "r1"));
        assertEquals(List.of("p01", "s11", "e12", "n22", "p23", "p34"), linkIds(result, "Line2", "r2"));
        // r2's 2014 route runs along y = 50: midpoints 10, 20, 50, 20, 10, 10 m off, links 100, 60, 100, 60, 100, 100 m
        BusNetworkBuilder.RouteReport r2 = result.reports().get("r2");
        assertEquals(10400.0 / 520.0, r2.meanCorridorDistanceMeters(), 1e-9);
        assertEquals(50.0, r2.maxCorridorDistanceMeters(), 1e-9);
    }

    private static List<String> linkIds(BusNetworkBuilder.Result result, String lineId, String routeId) {
        NetworkRoute r = result.schedule().getTransitLines().get(Id.create(lineId, TransitLine.class))
                .getRoutes().get(Id.create(routeId, TransitRoute.class)).getRoute();
        List<String> ids = new ArrayList<>();
        ids.add(r.getStartLinkId().toString());
        r.getLinkIds().forEach(id -> ids.add(id.toString()));
        ids.add(r.getEndLinkId().toString());
        return ids;
    }

    private TransitStopFacility stop(String id, double x, double y, String link2014) {
        TransitScheduleFactory f = schedule2014.getFactory();
        TransitStopFacility stop = f.createTransitStopFacility(Id.create(id, TransitStopFacility.class), new Coord(x, y), false);
        stop.setLinkId(Id.createLinkId(link2014));
        if (!schedule2014.getFacilities().containsKey(stop.getId())) {
            schedule2014.addStopFacility(stop);
        }
        return schedule2014.getFacilities().get(stop.getId());
    }

    private void route(String lineId, String routeId, List<String> links2014, List<TransitStopFacility> stops) {
        TransitScheduleFactory f = schedule2014.getFactory();
        List<TransitRouteStop> routeStops = new ArrayList<>();
        for (int k = 0; k < stops.size(); k++) {
            routeStops.add(f.createTransitRouteStopBuilder(stops.get(k)).arrivalOffset(60 * (k + 1))
                    .departureOffset(60 * (k + 1)).awaitDepartureTime(false).build());
        }
        var networkRoute = RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId(links2014.get(0)),
                links2014.subList(1, links2014.size() - 1).stream().map(Id::createLinkId).toList(),
                Id.createLinkId(links2014.get(links2014.size() - 1)));
        TransitRoute route = f.createTransitRoute(Id.create(routeId, TransitRoute.class), networkRoute, routeStops, "bus");
        Departure d = f.createDeparture(Id.create("d1", Departure.class), 21600);
        d.setVehicleId(Id.createVehicleId("v1"));
        route.addDeparture(d);
        TransitLine line = f.createTransitLine(Id.create(lineId, TransitLine.class));
        line.addRoute(route);
        schedule2014.addTransitLine(line);
    }
}
