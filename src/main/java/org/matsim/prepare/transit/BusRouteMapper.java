package org.matsim.prepare.transit;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.router.DijkstraFactory;
import org.matsim.core.router.util.LeastCostPathCalculator;
import org.matsim.core.router.util.TravelDisutility;
import org.matsim.core.trafficmonitoring.FreeSpeedTravelTime;
import org.matsim.vehicles.Vehicle;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * Maps one 2014 transit route onto the main roads of the OSM network, stop to stop (design spec §6 S2,
 * items 1–2). Every stop has candidate via links; the chain of via links with the least total cost
 * (corridor travel cost of the route plus a cost per metre of stop displacement) is chosen jointly
 * over all stops (Viterbi), so consecutive stops stay on one road instead of alternating between
 * parallel roads.
 */
final class BusRouteMapper {

    /** ASSUMPTION (spec §6 S2, item 1): a link 100 m off the 2014 route costs twice its travel time. */
    static final double CORRIDOR_PENALTY_DISTANCE_METERS = 100.0;

    /**
     * ASSUMPTION (spec §6 S2, item 1): a via link may run across the direction of the stop's 2014 link
     * but never against it; which of the remaining directions the bus drives follows from the chain,
     * because the route never makes a U-turn.
     */
    static final double MAX_HEADING_DEVIATION_DEGREES = 90.0;

    /** Disutility of a link banned for one path search (U-turn); large but finite, so sums stay finite. */
    private static final double BANNED_LINK_COST = 1e15;

    /**
     * ASSUMPTION (spec §6 S2, items 1 and 5): a via link lies within 300 m of the stop's target (its 2014
     * coordinate, or its position on a corridor override).
     */
    static final double CANDIDATE_RADIUS_METERS = 300.0;

    /**
     * ASSUMPTION (spec §6 S2, item 1): a metre of stop displacement costs as much as a second of
     * corridor travel cost, so a stop moves up to 100 m farther from its 2014 position to save the
     * route a detour of 100 s.
     */
    static final double DISPLACEMENT_COST_SECONDS_PER_METER = 1.0;

    /**
     * @param pathIndex          index of the stop's via link in the route
     * @param x                  2014 coordinate projected onto the via link
     * @param y                  2014 coordinate projected onto the via link
     * @param displacementMeters distance between the target and the projected coordinate
     */
    record PlacedStop(int pathIndex, double x, double y, double displacementMeters) {
    }

    record MappedRoute(List<Link> links, List<PlacedStop> stops, double[] distancesFromFirstStopMeters) {
        double lengthMeters() {
            return links.stream().mapToDouble(Link::getLength).sum();
        }
    }

    /** A possible via link of one stop; {@code parameter} is the stop's position along the link (0..1). */
    private record Candidate(Link link, double x, double y, double displacementMeters, double parameter) {
    }

    /** The corridor cost with, per path search, the links banned that would make a U-turn at either end. */
    private static final class UTurnFreeDisutility implements TravelDisutility {

        private final CorridorTravelDisutility corridor;
        private final Set<Id<Link>> banned = new HashSet<>();

        UTurnFreeDisutility(CorridorTravelDisutility corridor) {
            this.corridor = corridor;
        }

        @Override
        public double getLinkTravelDisutility(Link link, double time, Person person, Vehicle vehicle) {
            return banned.contains(link.getId()) ? BANNED_LINK_COST : corridor.getLinkTravelDisutility(link, time, person, vehicle);
        }

        @Override
        public double getLinkMinimumTravelDisutility(Link link) {
            return corridor.getLinkMinimumTravelDisutility(link);
        }
    }

    private final Network routingNetwork;
    /** The stop roads of the routing network: the links a stop may lie on. */
    private final List<Link> candidateLinks;
    private final List<double[]> candidateSegments;

    BusRouteMapper(Network osmNetwork) {
        this.routingNetwork = BusRoutingNetwork.mainRoadsOnly(osmNetwork);
        this.candidateLinks = routingNetwork.getLinks().values().stream().filter(BusRoutingNetwork::isStopRoad)
                .map(Link.class::cast).toList();
        this.candidateSegments = candidateLinks.stream().map(BusRouteMapper::segment).toList();
    }

    /** Links from the to-node back to the from-node of {@code link}: driving one after the other is a U-turn. */
    private static List<Id<Link>> reverseLinks(Link link) {
        return link.getToNode().getOutLinks().values().stream()
                .filter(l -> l.getToNode().getId().equals(link.getFromNode().getId()))
                .map(Link::getId).toList();
    }

    private static boolean isReverse(Link a, Link b) {
        return a.getFromNode().getId().equals(b.getToNode().getId()) && a.getToNode().getId().equals(b.getFromNode().getId());
    }

    /** {@link #map(String, List, List, List, List)} without fixed via links; a convenience for the unit tests. */
    MappedRoute map(String routeId, List<double[]> routeSegments2014, List<double[]> stopCoordinates,
                    List<double[]> stopHeadings) {
        return map(routeId, routeSegments2014, stopCoordinates, stopHeadings,
                Collections.nCopies(stopCoordinates.size(), null));
    }

    /**
     * {@link #map(String, List, List, List, List, List)} with the stop indices as labels; a convenience for the
     * unit tests, {@link BusNetworkBuilder} passes the stop ids.
     */
    MappedRoute map(String routeId, List<double[]> routeSegments2014, List<double[]> stopCoordinates,
                    List<double[]> stopHeadings, List<Id<Link>> fixedViaLinks) {
        return map(routeId, IntStream.range(0, stopCoordinates.size()).mapToObj(String::valueOf).toList(),
                routeSegments2014, stopCoordinates, stopHeadings, fixedViaLinks);
    }

    /**
     * @param routeId           used in error messages
     * @param stopLabels        per stop its name in error messages (the stop id)
     * @param routeSegments2014 segments of the route's corridor, in order
     * @param stopCoordinates   stop targets (2014 coordinates, or positions on a corridor override), in route order
     * @param stopHeadings      direction {dx, dy} of each stop's 2014 link
     * @param fixedViaLinks     per stop the link it must lie on (a stop shared with a route mapped
     *                          earlier), or {@code null} to choose it
     */
    MappedRoute map(String routeId, List<String> stopLabels, List<double[]> routeSegments2014,
                    List<double[]> stopCoordinates, List<double[]> stopHeadings, List<Id<Link>> fixedViaLinks) {
        CorridorTravelDisutility disutility = new CorridorTravelDisutility(routeSegments2014, CORRIDOR_PENALTY_DISTANCE_METERS);
        UTurnFreeDisutility uTurnFree = new UTurnFreeDisutility(disutility);
        LeastCostPathCalculator router = new DijkstraFactory().createPathCalculator(routingNetwork, uTurnFree,
                new FreeSpeedTravelTime());
        int n = stopCoordinates.size();
        List<List<Candidate>> candidates = new ArrayList<>();
        for (int k = 0; k < n; k++) {
            candidates.add(fixedViaLinks.get(k) == null
                    ? candidates(routeId, stopLabels.get(k), stopCoordinates.get(k), stopHeadings.get(k))
                    : List.of(fixedCandidate(routeId, stopLabels.get(k), stopCoordinates.get(k), fixedViaLinks.get(k))));
        }

        // cost[i]: cheapest chain from the first stop to candidate i of the current stop
        double[] cost = candidates.get(0).stream().mapToDouble(c -> linkCost(disutility, c.link())
                + DISPLACEMENT_COST_SECONDS_PER_METER * c.displacementMeters()).toArray();
        int[][] predecessor = new int[n][];
        LeastCostPathCalculator.Path[][] pathFromPredecessor = new LeastCostPathCalculator.Path[n][];
        for (int k = 1; k < n; k++) {
            List<Candidate> previous = candidates.get(k - 1);
            List<Candidate> current = candidates.get(k);
            double[] next = new double[current.size()];
            predecessor[k] = new int[current.size()];
            pathFromPredecessor[k] = new LeastCostPathCalculator.Path[current.size()];
            for (int b = 0; b < current.size(); b++) {
                Candidate to = current.get(b);
                next[b] = Double.POSITIVE_INFINITY;
                predecessor[k][b] = -1;
                for (int a = 0; a < previous.size(); a++) {
                    if (cost[a] == Double.POSITIVE_INFINITY) {
                        continue;
                    }
                    Candidate from = previous.get(a);
                    double transition;
                    LeastCostPathCalculator.Path path = null;
                    if (from.link().getId().equals(to.link().getId())) {
                        if (to.parameter() < from.parameter()) {
                            continue; // two stops on one link against its driving direction
                        }
                        transition = 0;
                    } else {
                        if (isReverse(from.link(), to.link())) {
                            continue; // U-turn at the node between the two via links
                        }
                        uTurnFree.banned.clear();
                        uTurnFree.banned.addAll(reverseLinks(from.link()));
                        uTurnFree.banned.addAll(reverseLinks(to.link()));
                        path = router.calcLeastCostPath(from.link(), to.link(), 0, null, null);
                        if (path == null || path.links.stream().anyMatch(l -> uTurnFree.banned.contains(l.getId()))) {
                            continue;
                        }
                        transition = path.travelCost + linkCost(disutility, to.link());
                    }
                    if (cost[a] + transition < next[b]) {
                        next[b] = cost[a] + transition;
                        predecessor[k][b] = a;
                        pathFromPredecessor[k][b] = path;
                    }
                }
                next[b] += DISPLACEMENT_COST_SECONDS_PER_METER * to.displacementMeters();
            }
            if (Arrays.stream(next).allMatch(c -> c == Double.POSITIVE_INFINITY)) {
                throw new IllegalStateException("Route " + routeId + ": no path over main roads serves stop "
                        + stopLabels.get(k - 1) + " and then stop " + stopLabels.get(k) + " (on any of their candidate links)");
            }
            cost = next;
        }

        int[] chosen = new int[n];
        chosen[n - 1] = argMin(cost);
        for (int k = n - 1; k > 0; k--) {
            chosen[k - 1] = predecessor[k][chosen[k]];
        }
        List<Link> links = new ArrayList<>();
        List<PlacedStop> stops = new ArrayList<>();
        for (int k = 0; k < n; k++) {
            Candidate c = candidates.get(k).get(chosen[k]);
            if (k == 0) {
                links.add(c.link());
            } else if (!c.link().getId().equals(links.get(links.size() - 1).getId())) {
                links.addAll(pathFromPredecessor[k][chosen[k]].links);
                links.add(c.link());
            }
            stops.add(new PlacedStop(links.size() - 1, c.x(), c.y(), c.displacementMeters()));
        }
        double[] lengths = links.stream().mapToDouble(Link::getLength).toArray();
        int[] indices = stops.stream().mapToInt(PlacedStop::pathIndex).toArray();
        return new MappedRoute(List.copyOf(links), List.copyOf(stops),
                TimetableOffsets.distancesFromFirstStopMeters(lengths, indices));
    }

    /** Stop roads heading within the maximum deviation and lying within the candidate radius, nearest first. */
    private List<Candidate> candidates(String routeId, String k, double[] stop, double[] heading) {
        List<Candidate> result = new ArrayList<>();
        for (int i = 0; i < candidateLinks.size(); i++) {
            double[] s = candidateSegments.get(i);
            if (!SegmentGeometry.isAligned(s, heading[0], heading[1], MAX_HEADING_DEVIATION_DEGREES)) {
                continue;
            }
            double[] p = SegmentGeometry.project(stop[0], stop[1], s);
            double d = Math.hypot(stop[0] - p[0], stop[1] - p[1]);
            if (d <= CANDIDATE_RADIUS_METERS) {
                result.add(new Candidate(candidateLinks.get(i), p[0], p[1], d, SegmentGeometry.parameter(stop[0], stop[1], s)));
            }
        }
        if (result.isEmpty()) {
            throw new IllegalStateException("Route " + routeId + ": no stop road (main road other than a motorway) within "
                    + CANDIDATE_RADIUS_METERS + " m heads within " + MAX_HEADING_DEVIATION_DEGREES + " degrees of stop "
                    + k + " at (" + stop[0] + ", " + stop[1] + "); if the 2014 route runs where buses cannot stop, "
                    + "give the section a corridor override (CorridorOverrides)");
        }
        result.sort(Comparator.comparingDouble(Candidate::displacementMeters)
                .thenComparing(c -> c.link().getId().toString()));
        return result;
    }

    private Candidate fixedCandidate(String routeId, String k, double[] stop, Id<Link> linkId) {
        Link link = routingNetwork.getLinks().get(linkId);
        if (link == null || !BusRoutingNetwork.isStopRoad(link)) {
            throw new IllegalStateException("Route " + routeId + ": stop " + k + " must lie on link " + linkId
                    + ", which is not a stop road (main road other than a motorway)");
        }
        double[] s = segment(link);
        double[] p = SegmentGeometry.project(stop[0], stop[1], s);
        return new Candidate(link, p[0], p[1], Math.hypot(stop[0] - p[0], stop[1] - p[1]),
                SegmentGeometry.parameter(stop[0], stop[1], s));
    }

    private static double linkCost(CorridorTravelDisutility disutility, Link link) {
        return disutility.getLinkTravelDisutility(link, 0, null, null);
    }

    private static int argMin(double[] values) {
        int best = 0;
        for (int i = 1; i < values.length; i++) {
            if (values[i] < values[best]) {
                best = i;
            }
        }
        return best;
    }

    static double[] segment(Link l) {
        return new double[]{l.getFromNode().getCoord().getX(), l.getFromNode().getCoord().getY(),
                l.getToNode().getCoord().getX(), l.getToNode().getCoord().getY()};
    }
}
