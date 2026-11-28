package org.matsim.prepare.transit;

import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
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
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Maps every 2014 bus route onto the main roads of the OSM network and assembles the new schedule: ids,
 * stop order, departures, vehicles and {@code awaitDeparture} unchanged; stops projected onto their via
 * link; offsets at the 2014 schedule speed; {@code bus}/{@code pt} added to the used links (spec §6 S2).
 */
public final class BusNetworkBuilder {

    public static final Set<String> BUS_MODES = Set.of("bus", "pt");

    /**
     * @param maxStopDisplacementMeters     largest distance of a stop from its target: its 2014 coordinate, or
     *                                      its position on a corridor override
     * @param maxDisplacementFrom2014Meters largest distance of a stop from its 2014 coordinate
     * @param meanCorridorDistanceMeters    length-weighted mean distance of the OSM route's link midpoints from
     *                                      the route's corridor, the 2014 route plus any override street
     *                                      ({@link CorridorDistance})
     * @param maxCorridorDistanceMeters     largest such distance
     */
    public record RouteReport(String lineId, double length2014Meters, double lengthOsmMeters,
                              double maxStopDisplacementMeters, double maxDisplacementFrom2014Meters,
                              double meanCorridorDistanceMeters, double maxCorridorDistanceMeters) {
        public double lengthRatio() {
            return lengthOsmMeters / length2014Meters;
        }
    }

    /**
     * Where a stop facility went, from the route that placed it first.
     *
     * @param linkId                       its via link
     * @param roadType                     the via link's OSM highway type
     * @param displacementFromTargetMeters distance from its target (2014 coordinate or corridor-override position)
     * @param displacementFrom2014Meters   distance from its 2014 coordinate
     * @param servedOffsetMeters           distance from its coordinate to the end of its via link, where MATSim
     *                                     serves it (design spec §6 S2, item 3)
     */
    public record StopReport(String linkId, String roadType, double displacementFromTargetMeters,
                             double displacementFrom2014Meters, double servedOffsetMeters) {
    }

    /**
     * @param reports     keyed by route id
     * @param stopReports keyed by stop facility id, sorted
     * @param overrides   the corridor overrides the build applied
     */
    public record Result(Network network, TransitSchedule schedule, Map<String, RouteReport> reports,
                         Map<String, StopReport> stopReports, List<CorridorOverride> overrides) {
    }

    /**
     * Where the stops of a corridor override go.
     *
     * @param targets  target coordinate per stop index of the route (the override's stops only)
     * @param polyline the override street
     */
    record OverridePlacement(Map<Integer, double[]> targets, List<double[]> polyline) {
    }

    private BusNetworkBuilder() {
    }

    /** {@link #build(Network, Network, TransitSchedule, List)} without corridor overrides. */
    public static Result build(Network osmNetwork, Network network2014, TransitSchedule schedule2014) {
        return build(osmNetwork, network2014, schedule2014, List.of());
    }

    /**
     * Maps all routes of {@code schedule2014}; adds {@link #BUS_MODES} to the used links of {@code osmNetwork} in place.
     *
     * @throws IllegalArgumentException if an override names a route that is not in the schedule, or two overrides
     *                                  name the same route
     */
    public static Result build(Network osmNetwork, Network network2014, TransitSchedule schedule2014,
                               List<CorridorOverride> overrides) {
        Map<String, CorridorOverride> overrideByRoute = new TreeMap<>();
        for (CorridorOverride o : overrides) {
            if (overrideByRoute.put(o.routeId(), o) != null) {
                throw new IllegalArgumentException("Two corridor overrides for route " + o.routeId());
            }
        }
        Set<String> overridden = new TreeSet<>();
        BusRouteMapper mapper = new BusRouteMapper(osmNetwork);
        TransitSchedule schedule = ScenarioUtils.createScenario(ConfigUtils.createConfig()).getTransitSchedule();
        TransitScheduleFactory factory = schedule.getFactory();
        Map<Id<TransitStopFacility>, TransitStopFacility> facilities = new LinkedHashMap<>();
        Map<String, RouteReport> reports = new LinkedHashMap<>();
        Map<String, StopReport> stopReports = new TreeMap<>();
        Set<Id<Link>> busLinks = new LinkedHashSet<>();

        for (TransitLine line2014 : schedule2014.getTransitLines().values()) {
            TransitLine line = factory.createTransitLine(line2014.getId());
            for (TransitRoute route2014 : line2014.getRoutes().values()) {
                String routeId = route2014.getId().toString();
                List<TransitRouteStop> stops2014 = route2014.getStops();
                requireMappable(route2014, network2014);
                List<String> stopIds = stops2014.stream().map(s -> s.getStopFacility().getId().toString()).toList();
                List<double[]> coordinates2014 = stops2014.stream().map(s -> xy(s.getStopFacility().getCoord())).toList();
                List<double[]> targets = new ArrayList<>(coordinates2014);
                List<double[]> corridor = new ArrayList<>(routeSegments(route2014.getRoute(), network2014));
                CorridorOverride override = overrideByRoute.get(routeId);
                if (override != null) {
                    overridden.add(routeId);
                    for (String id : override.stopIds()) {
                        if (facilities.containsKey(Id.create(id, TransitStopFacility.class))) {
                            throw new IllegalArgumentException("Corridor override for route " + routeId + ": stop " + id
                                    + " was already placed by a route mapped earlier, which would keep its link");
                        }
                    }
                    OverridePlacement placement = overridePlacement(osmNetwork, route2014, override);
                    placement.targets().forEach(targets::set);
                    corridor.addAll(segments(placement.polyline()));
                }
                // a stop shared with a route mapped earlier keeps its link: a facility has exactly one
                List<Id<Link>> fixedViaLinks = stops2014.stream().map(s -> facilities.containsKey(s.getStopFacility().getId())
                        ? facilities.get(s.getStopFacility().getId()).getLinkId() : null).toList();
                BusRouteMapper.MappedRoute mapped = mapper.map(routeId, stopIds, corridor, targets,
                        stops2014.stream().map(s -> heading(network2014.getLinks().get(s.getStopFacility().getLinkId()))).toList(),
                        fixedViaLinks);
                double[] offsets = TimetableOffsets.offsetsSeconds(stops2014.get(0).getDepartureOffset().seconds(),
                        mapped.distancesFromFirstStopMeters(), TimetableOffsets.SCHEDULE_SPEED_METERS_PER_SECOND);

                List<TransitRouteStop> stops = new ArrayList<>();
                double maxDisplacement = 0;
                double maxDisplacementFrom2014 = 0;
                for (int k = 0; k < stops2014.size(); k++) {
                    TransitStopFacility stop2014 = stops2014.get(k).getStopFacility();
                    BusRouteMapper.PlacedStop placed = mapped.stops().get(k);
                    Id<Link> linkId = mapped.links().get(placed.pathIndex()).getId();
                    TransitStopFacility facility = facilities.computeIfAbsent(stop2014.getId(),
                            id -> newFacility(factory, stop2014, placed, linkId));
                    double from2014 = Math.hypot(placed.x() - coordinates2014.get(k)[0], placed.y() - coordinates2014.get(k)[1]);
                    maxDisplacement = Math.max(maxDisplacement, placed.displacementMeters());
                    maxDisplacementFrom2014 = Math.max(maxDisplacementFrom2014, from2014);
                    Link via = osmNetwork.getLinks().get(linkId);
                    stopReports.putIfAbsent(stop2014.getId().toString(), new StopReport(linkId.toString(),
                            String.valueOf(via.getAttributes().getAttribute(NetworkUtils.TYPE)),
                            placed.displacementMeters(), from2014, Math.hypot(via.getToNode().getCoord().getX() - placed.x(),
                            via.getToNode().getCoord().getY() - placed.y())));
                    stops.add(factory.createTransitRouteStopBuilder(facility).arrivalOffset(offsets[k])
                            .departureOffset(offsets[k]).awaitDepartureTime(stops2014.get(k).isAwaitDepartureTime()).build());
                }

                List<Id<Link>> linkIds = mapped.links().stream().map(Link::getId).toList();
                busLinks.addAll(linkIds);
                NetworkRoute networkRoute = RouteUtils.createLinkNetworkRouteImpl(linkIds.get(0),
                        linkIds.subList(1, Math.max(1, linkIds.size() - 1)), linkIds.get(linkIds.size() - 1));
                TransitRoute route = factory.createTransitRoute(route2014.getId(), networkRoute, stops,
                        route2014.getTransportMode());
                for (Departure d2014 : route2014.getDepartures().values()) {
                    Departure d = factory.createDeparture(d2014.getId(), d2014.getDepartureTime());
                    d.setVehicleId(d2014.getVehicleId());
                    route.addDeparture(d);
                }
                line.addRoute(route);
                CorridorDistance.Summary corridorDistance = CorridorDistance.of(mapped.links(), corridor);
                reports.put(routeId, new RouteReport(line2014.getId().toString(),
                        length(route2014.getRoute(), network2014), mapped.lengthMeters(), maxDisplacement,
                        maxDisplacementFrom2014, corridorDistance.meanMeters(), corridorDistance.maxMeters()));
            }
            schedule.addTransitLine(line);
        }
        Set<String> unknown = new TreeSet<>(overrideByRoute.keySet());
        unknown.removeAll(overridden);
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("Corridor overrides name routes that are not in the 2014 schedule: " + unknown);
        }
        facilities.values().forEach(schedule::addStopFacility);
        for (Id<Link> id : busLinks) {
            Link link = osmNetwork.getLinks().get(id);
            Set<String> modes = new HashSet<>(link.getAllowedModes());
            modes.addAll(BUS_MODES);
            link.setAllowedModes(modes);
        }
        return new Result(osmNetwork, schedule, reports, Collections.unmodifiableMap(stopReports), List.copyOf(overrides));
    }

    /**
     * Targets of the override's stops: the section plus its anchor, placed along the override street at
     * their 2014 relative positions ({@link CorridorPlacement}); the anchor keeps its own placement.
     *
     * @throws IllegalArgumentException if the stops are not consecutive in the route, the anchor is not
     *                                  directly before or after them, or the street has no link or a gap
     */
    static OverridePlacement overridePlacement(Network osmNetwork, TransitRoute route2014, CorridorOverride override) {
        List<String> ids = route2014.getStops().stream().map(s -> s.getStopFacility().getId().toString()).toList();
        String where = "Corridor override for route " + override.routeId() + ": ";
        int first = ids.indexOf(override.stopIds().get(0));
        int last = first + override.stopIds().size() - 1;
        if (first < 0 || last >= ids.size() || !ids.subList(first, last + 1).equals(override.stopIds())) {
            throw new IllegalArgumentException(where + "stops " + override.stopIds() + " are not consecutive in " + ids);
        }
        boolean anchorBefore = first > 0 && ids.get(first - 1).equals(override.anchorStopId());
        boolean anchorAfter = last + 1 < ids.size() && ids.get(last + 1).equals(override.anchorStopId());
        if (!anchorBefore && !anchorAfter) {
            throw new IllegalArgumentException(where + "anchor stop " + override.anchorStopId()
                    + " is not directly before or after " + override.stopIds());
        }
        int from = anchorBefore ? first - 1 : first;
        int to = anchorBefore ? last : last + 1;
        List<double[]> chain = new ArrayList<>();
        for (int k = from; k <= to; k++) {
            chain.add(xy(route2014.getStops().get(k).getStopFacility().getCoord()));
        }
        List<double[]> streetSegments = osmNetwork.getLinks().values().stream()
                .filter(l -> NetworkUtils.getOrigId(l) != null && override.corridorWayIds().contains(NetworkUtils.getOrigId(l)))
                .map(BusRouteMapper::segment).toList();
        if (streetSegments.isEmpty()) {
            throw new IllegalArgumentException(where + "no link belongs to the ways " + override.corridorWayIds());
        }
        List<double[]> polyline = CorridorPlacement.polyline(streetSegments, override.axis());
        List<double[]> placed = CorridorPlacement.targets(chain, polyline);
        Map<Integer, double[]> targets = new TreeMap<>();
        for (int k = first; k <= last; k++) {
            targets.put(k, placed.get(k - from));
        }
        return new OverridePlacement(targets, polyline);
    }

    /**
     * Fails early with a message naming the route and stop: every stop's 2014 link must exist (its heading
     * orients the candidates), the first stop needs a departure offset (the timetable starts there), and no
     * stop may be served twice (one facility cannot lie on two links of one route's chain).
     */
    private static void requireMappable(TransitRoute route2014, Network network2014) {
        String routeId = route2014.getId().toString();
        Set<Id<TransitStopFacility>> seen = new HashSet<>();
        for (TransitRouteStop s : route2014.getStops()) {
            TransitStopFacility f = s.getStopFacility();
            if (f.getLinkId() == null || !network2014.getLinks().containsKey(f.getLinkId())) {
                throw new IllegalArgumentException("Route " + routeId + ": stop " + f.getId() + " refers to link "
                        + f.getLinkId() + ", which is not in the 2014 network");
            }
            if (!seen.add(f.getId())) {
                throw new IllegalArgumentException("Route " + routeId + " serves stop " + f.getId()
                        + " twice; the mapper cannot give one stop facility two positions in a route");
            }
        }
        if (route2014.getStops().isEmpty() || !route2014.getStops().get(0).getDepartureOffset().isDefined()) {
            throw new IllegalArgumentException("Route " + routeId + ": the first stop has no departure offset");
        }
    }

    /** Later routes serving the stop keep this link (see the fixed via links in {@link #build}). */
    private static TransitStopFacility newFacility(TransitScheduleFactory factory, TransitStopFacility stop2014,
                                                   BusRouteMapper.PlacedStop placed, Id<Link> linkId) {
        TransitStopFacility facility = factory.createTransitStopFacility(stop2014.getId(),
                new Coord(placed.x(), placed.y()), stop2014.getIsBlockingLane());
        facility.setLinkId(linkId);
        facility.setName(stop2014.getName());
        return facility;
    }

    static List<double[]> segments(List<double[]> polyline) {
        List<double[]> segments = new ArrayList<>();
        for (int i = 1; i < polyline.size(); i++) {
            segments.add(new double[]{polyline.get(i - 1)[0], polyline.get(i - 1)[1], polyline.get(i)[0], polyline.get(i)[1]});
        }
        return segments;
    }

    private static List<double[]> routeSegments(NetworkRoute route, Network network) {
        return linkSequence(route).stream().map(id -> BusRouteMapper.segment(network.getLinks().get(id))).toList();
    }

    private static double length(NetworkRoute route, Network network) {
        return linkSequence(route).stream().mapToDouble(id -> network.getLinks().get(id).getLength()).sum();
    }

    private static List<Id<Link>> linkSequence(NetworkRoute route) {
        List<Id<Link>> ids = new ArrayList<>();
        ids.add(route.getStartLinkId());
        ids.addAll(route.getLinkIds());
        ids.add(route.getEndLinkId());
        return ids;
    }

    private static double[] xy(Coord c) {
        return new double[]{c.getX(), c.getY()};
    }

    private static double[] heading(Link link) {
        return new double[]{link.getToNode().getCoord().getX() - link.getFromNode().getCoord().getX(),
                link.getToNode().getCoord().getY() - link.getFromNode().getCoord().getY()};
    }
}
