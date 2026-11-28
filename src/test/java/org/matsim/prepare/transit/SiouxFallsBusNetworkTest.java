package org.matsim.prepare.transit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;
import org.matsim.pt.utils.TransitScheduleValidator;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Checks the bus mapping before the Line 2 terminal extension. */
class SiouxFallsBusNetworkTest {

    /**
     * ASSUMPTION, spec §6 S2 item 5: the candidate radius, measured from a stop's target (its 2014 coordinate,
     * or its position on a corridor override); outside the override the nearest stop road lies at most 212.2 m away.
     */
    static final double MAX_STOP_DISPLACEMENT_METERS = 300.0;
    /** ASSUMPTION, spec §6 S2 item 5: sanity band for OSM / 2014 route length. */
    static final double MIN_LENGTH_RATIO = 0.8;
    static final double MAX_LENGTH_RATIO = 1.5;
    /**
     * ASSUMPTION, spec §6 S2 item 5: measured maximum 76.1 m (Line1, around the area without main roads);
     * the corridor is the 2014 route plus any override street.
     */
    static final double MAX_MEAN_CORRIDOR_DISTANCE_METERS = 100.0;

    static Network network;
    static TransitSchedule schedule;
    static Network network2014;
    static TransitSchedule schedule2014;

    @BeforeAll
    static void load() {
        BusNetworkBuilder.Result rebuilt = BuildSiouxFallsBusNetwork.build(BuildSiouxFallsBusNetwork.S1_NETWORK);
        network = rebuilt.network();
        schedule = rebuilt.schedule();
        network2014 = NetworkUtils.readNetwork(BuildSiouxFallsBusNetwork.NETWORK_2014.toString());
        schedule2014 = BuildSiouxFallsBusNetwork.readSchedule(BuildSiouxFallsBusNetwork.SCHEDULE_2014);
    }

    @Test
    void validatorReportsNoError() {
        TransitScheduleValidator.ValidationResult result = TransitScheduleValidator.validateAll(schedule, network);
        // warnings do not fail the test (e.g. equal offsets of two stops on one link), but a person regenerating sees them
        System.out.println("TransitScheduleValidator: " + result.getWarnings().size() + " warnings");
        result.getWarnings().forEach(w -> System.out.println("  warning: " + w));
        assertTrue(result.getErrors().isEmpty(), "validator errors: " + result.getErrors());
    }

    @Test
    void everyRouteIsAConnectedLinkSequenceContainingItsStopsInOrder() {
        for (TransitRoute route : routes(schedule)) {
            List<Link> links = links(route.getRoute(), network);
            for (int i = 1; i < links.size(); i++) {
                assertSame(links.get(i - 1).getToNode(), links.get(i).getFromNode(),
                        route.getId() + " breaks between " + links.get(i - 1).getId() + " and " + links.get(i).getId());
            }
            int position = 0;
            for (TransitRouteStop stop : route.getStops()) {
                while (position < links.size() && !links.get(position).getId().equals(stop.getStopFacility().getLinkId())) {
                    position++;
                }
                assertTrue(position < links.size(), route.getId() + ": stop " + stop.getStopFacility().getId() + " not on the route in order");
            }
        }
    }

    @Test
    void everyRouteRunsOnMainRoadsOnly() {
        for (TransitRoute route : routes(schedule)) {
            for (Link link : links(route.getRoute(), network)) {
                assertTrue(BusRoutingNetwork.isMainRoad(link), route.getId() + " uses " + link.getId() + " of type "
                        + link.getAttributes().getAttribute(NetworkUtils.TYPE));
            }
        }
    }

    @Test
    void noRouteUsesALinkTwiceOrMakesAUTurn() {
        for (TransitRoute route : routes(schedule)) {
            List<Link> links = links(route.getRoute(), network);
            Set<Id<Link>> seen = new HashSet<>();
            for (int i = 0; i < links.size(); i++) {
                assertTrue(seen.add(links.get(i).getId()), route.getId() + " uses " + links.get(i).getId() + " twice");
                if (i > 0) {
                    Link a = links.get(i - 1);
                    Link b = links.get(i);
                    assertFalse(a.getFromNode() == b.getToNode() && a.getToNode() == b.getFromNode(),
                            route.getId() + " makes a U-turn from " + a.getId() + " to " + b.getId());
                }
            }
        }
    }

    @Test
    void idsStopOrderAndDeparturesEqual2014() {
        assertEquals(schedule2014.getTransitLines().keySet(), schedule.getTransitLines().keySet());
        assertEquals(schedule2014.getFacilities().keySet(), schedule.getFacilities().keySet());
        for (TransitLine line2014 : schedule2014.getTransitLines().values()) {
            TransitLine line = schedule.getTransitLines().get(line2014.getId());
            assertEquals(line2014.getRoutes().keySet(), line.getRoutes().keySet());
            for (TransitRoute route2014 : line2014.getRoutes().values()) {
                TransitRoute route = line.getRoutes().get(route2014.getId());
                assertEquals(route2014.getTransportMode(), route.getTransportMode());
                assertEquals(stopIds(route2014), stopIds(route));
                for (int k = 0; k < route.getStops().size(); k++) {
                    assertEquals(route2014.getStops().get(k).isAwaitDepartureTime(), route.getStops().get(k).isAwaitDepartureTime());
                }
                assertEquals(route2014.getDepartures().keySet(), route.getDepartures().keySet());
                for (Departure d2014 : route2014.getDepartures().values()) {
                    Departure d = route.getDepartures().get(d2014.getId());
                    assertEquals(d2014.getDepartureTime(), d.getDepartureTime(), 1e-9);
                    assertEquals(d2014.getVehicleId(), d.getVehicleId());
                }
            }
        }
    }

    @Test
    void offsetsFollowTheScheduleSpeed() {
        for (TransitLine line : schedule.getTransitLines().values()) {
            for (TransitRoute route : line.getRoutes().values()) {
                TransitRoute route2014 = schedule2014.getTransitLines().get(line.getId()).getRoutes().get(route.getId());
                List<Link> links = links(route.getRoute(), network);
                int[] indices = new int[route.getStops().size()];
                int position = 0;
                for (int k = 0; k < indices.length; k++) {
                    Id<Link> stopLink = route.getStops().get(k).getStopFacility().getLinkId();
                    while (!links.get(position).getId().equals(stopLink)) {
                        position++;
                    }
                    indices[k] = position;
                }
                double[] expected = TimetableOffsets.offsetsSeconds(route2014.getStops().get(0).getDepartureOffset().seconds(),
                        TimetableOffsets.distancesFromFirstStopMeters(links.stream().mapToDouble(Link::getLength).toArray(), indices),
                        TimetableOffsets.SCHEDULE_SPEED_METERS_PER_SECOND);
                for (int k = 0; k < indices.length; k++) {
                    assertEquals(expected[k], route.getStops().get(k).getArrivalOffset().seconds(), 1e-9, route.getId() + " stop " + k);
                    assertEquals(expected[k], route.getStops().get(k).getDepartureOffset().seconds(), 1e-9, route.getId() + " stop " + k);
                }
            }
        }
    }

    @Test
    void everyStopLiesAtMostThreeHundredMetersFromItsTarget() {
        for (TransitRoute route2014 : routes(schedule2014)) {
            List<double[]> targets = targets(route2014);
            for (int k = 0; k < targets.size(); k++) {
                TransitStopFacility stop = schedule.getFacilities().get(route2014.getStops().get(k).getStopFacility().getId());
                double d = Math.hypot(stop.getCoord().getX() - targets.get(k)[0], stop.getCoord().getY() - targets.get(k)[1]);
                assertTrue(d <= MAX_STOP_DISPLACEMENT_METERS, route2014.getId() + ": stop " + stop.getId() + " lies " + d + " m from its target");
            }
        }
    }

    @Test
    void noStopLiesOnAMotorway() {
        for (TransitStopFacility stop : schedule.getFacilities().values()) {
            Link link = network.getLinks().get(stop.getLinkId());
            assertTrue(BusRoutingNetwork.isStopRoad(link), "stop " + stop.getId() + " lies on " + link.getId() + " of type "
                    + link.getAttributes().getAttribute(NetworkUtils.TYPE));
        }
    }

    /**
     * ASSUMPTION, spec §6 S2 item 1: consecutive stops of the Line2-north override lie 400-500 m apart (the
     * placement gives about 460 m; bunched, mirrored or shifted placements leave the band). Checked on the
     * committed coordinates, independent of {@link CorridorPlacement}.
     */
    static final double MIN_OVERRIDE_SPACING_METERS = 400.0;
    static final double MAX_OVERRIDE_SPACING_METERS = 500.0;
    /** ASSUMPTION: the section's outermost stop lies at the end of the street (its 2014 chain reaches beyond it). */
    static final double MAX_OVERRIDE_END_OFFSET_METERS = 60.0;

    @Test
    void overriddenStopsFollowTheirStreetInOrderAndEvenlySpaced() {
        for (CorridorOverride o : CorridorOverrides.SIOUX_FALLS) {
            List<double[]> xy = o.stopIds().stream().map(id -> schedule.getFacilities().get(Id.create(id, TransitStopFacility.class)))
                    .map(f -> new double[]{f.getCoord().getX(), f.getCoord().getY()}).toList();
            double firstStep = along(o, xy.get(1)) - along(o, xy.get(0));
            for (int i = 1; i < xy.size(); i++) {
                double step = along(o, xy.get(i)) - along(o, xy.get(i - 1));
                assertTrue(Math.signum(step) == Math.signum(firstStep) && step != 0,
                        o.routeId() + ": stop " + o.stopIds().get(i) + " breaks the order along the street");
                double spacing = Math.hypot(xy.get(i)[0] - xy.get(i - 1)[0], xy.get(i)[1] - xy.get(i - 1)[1]);
                assertTrue(spacing >= MIN_OVERRIDE_SPACING_METERS && spacing <= MAX_OVERRIDE_SPACING_METERS,
                        o.routeId() + ": stops " + o.stopIds().get(i - 1) + " and " + o.stopIds().get(i) + " lie " + spacing + " m apart");
            }
        }
    }

    @Test
    void theOutermostOverrideStopLiesAtTheEndOfItsStreet() {
        for (CorridorOverride o : CorridorOverrides.SIOUX_FALLS) {
            double[] end = network.getLinks().values().stream()
                    .filter(l -> o.corridorWayIds().contains(NetworkUtils.getOrigId(l)))
                    .flatMap(l -> java.util.stream.Stream.of(l.getFromNode(), l.getToNode()))
                    .map(n -> new double[]{n.getCoord().getX(), n.getCoord().getY()})
                    .max(java.util.Comparator.comparingDouble(p -> along(o, p))).orElseThrow();
            double[] outermost = o.stopIds().stream().map(id -> schedule.getFacilities().get(Id.create(id, TransitStopFacility.class)))
                    .map(f -> new double[]{f.getCoord().getX(), f.getCoord().getY()})
                    .max(java.util.Comparator.comparingDouble(p -> along(o, p))).orElseThrow();
            double d = Math.hypot(outermost[0] - end[0], outermost[1] - end[1]);
            assertTrue(d <= MAX_OVERRIDE_END_OFFSET_METERS, o.routeId() + ": the outermost override stop lies " + d
                    + " m from the end of the street at (" + end[0] + ", " + end[1] + ")");
        }
    }

    private static double along(CorridorOverride o, double[] p) {
        return p[0] * o.axis()[0] + p[1] * o.axis()[1];
    }

    @Test
    void overriddenStopsLieOnTheirReplacementStreet() {
        for (CorridorOverride o : CorridorOverrides.SIOUX_FALLS) {
            for (String id : o.stopIds()) {
                Link link = network.getLinks().get(schedule.getFacilities().get(Id.create(id, TransitStopFacility.class)).getLinkId());
                assertTrue(o.corridorWayIds().contains(NetworkUtils.getOrigId(link)),
                        o.routeId() + ": stop " + id + " lies on " + link.getId() + " (OSM way " + NetworkUtils.getOrigId(link) + ")");
            }
        }
    }

    @Test
    void routeLengthsStayWithinTheSanityBand() {
        for (TransitLine line : schedule.getTransitLines().values()) {
            for (TransitRoute route : line.getRoutes().values()) {
                TransitRoute route2014 = schedule2014.getTransitLines().get(line.getId()).getRoutes().get(route.getId());
                double ratio = length(route.getRoute(), network) / length(route2014.getRoute(), network2014);
                assertTrue(ratio >= MIN_LENGTH_RATIO && ratio <= MAX_LENGTH_RATIO, route.getId() + " length ratio " + ratio);
            }
        }
    }

    @Test
    void routesStayInTheir2014Corridor() {
        for (TransitLine line : schedule.getTransitLines().values()) {
            for (TransitRoute route : line.getRoutes().values()) {
                TransitRoute route2014 = schedule2014.getTransitLines().get(line.getId()).getRoutes().get(route.getId());
                double mean = CorridorDistance.of(links(route.getRoute(), network), corridor(route2014)).meanMeters();
                assertTrue(mean <= MAX_MEAN_CORRIDOR_DISTANCE_METERS, route.getId() + " runs a mean " + mean + " m off its corridor");
            }
        }
    }

    @Test
    void busLinksCarryBusPtAndCarAndNoOtherLinkDoes() {
        Set<Id<Link>> used = new HashSet<>();
        routes(schedule).forEach(r -> links(r.getRoute(), network).forEach(l -> used.add(l.getId())));
        for (Link link : network.getLinks().values()) {
            if (used.contains(link.getId())) {
                assertTrue(link.getAllowedModes().containsAll(Set.of("car", "bus", "pt")), link.getId() + ": " + link.getAllowedModes());
            } else {
                assertEquals(Set.of("car"), link.getAllowedModes(), link.getId().toString());
            }
        }
    }

    private static CorridorOverride overrideOf(TransitRoute route2014) {
        return CorridorOverrides.SIOUX_FALLS.stream().filter(o -> o.routeId().equals(route2014.getId().toString()))
                .findFirst().orElse(null);
    }

    /** Per stop of the 2014 route: its 2014 coordinate, or its position on the route's corridor override. */
    private static List<double[]> targets(TransitRoute route2014) {
        List<double[]> targets = new ArrayList<>(route2014.getStops().stream()
                .map(s -> new double[]{s.getStopFacility().getCoord().getX(), s.getStopFacility().getCoord().getY()}).toList());
        CorridorOverride o = overrideOf(route2014);
        if (o != null) {
            BusNetworkBuilder.overridePlacement(network, route2014, o).targets().forEach(targets::set);
        }
        return targets;
    }

    /** The 2014 route plus the route's override street. */
    private static List<double[]> corridor(TransitRoute route2014) {
        List<double[]> corridor = new ArrayList<>(links(route2014.getRoute(), network2014).stream().map(BusRouteMapper::segment).toList());
        CorridorOverride o = overrideOf(route2014);
        if (o != null) {
            corridor.addAll(BusNetworkBuilder.segments(BusNetworkBuilder.overridePlacement(network, route2014, o).polyline()));
        }
        return corridor;
    }

    private static List<TransitRoute> routes(TransitSchedule s) {
        List<TransitRoute> routes = new ArrayList<>();
        s.getTransitLines().values().forEach(l -> routes.addAll(l.getRoutes().values()));
        return routes;
    }

    private static List<Link> links(NetworkRoute route, Network n) {
        List<Link> links = new ArrayList<>();
        links.add(n.getLinks().get(route.getStartLinkId()));
        route.getLinkIds().forEach(id -> links.add(n.getLinks().get(id)));
        links.add(n.getLinks().get(route.getEndLinkId()));
        return links;
    }

    private static double length(NetworkRoute route, Network n) {
        return links(route, n).stream().mapToDouble(Link::getLength).sum();
    }

    private static List<String> stopIds(TransitRoute route) {
        return route.getStops().stream().map(s -> s.getStopFacility().getId().toString()).toList();
    }
}
