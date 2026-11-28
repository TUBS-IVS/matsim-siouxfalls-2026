package org.matsim.prepare.osm;

import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.core.config.groups.NetworkConfigGroup;
import org.matsim.core.network.LinkQuadTree;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.filter.NetworkFilterManager;
import org.matsim.core.network.filter.NetworkLinkFilter;
import org.matsim.core.utils.geometry.CoordUtils;
import org.matsim.facilities.ActivityFacilities;
import org.matsim.facilities.ActivityFacility;
import org.matsim.facilities.ActivityFacilityImpl;

import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Attaches activity facilities to the link their activities start and end on (S3, user decision
 * 2026-09-25): the nearest link that allows car and is no motorway or motorway ramp.
 *
 * <p>MATSim's {@code PrepareForSim} attaches a facility without a link to the nearest car link
 * ({@code XY2LinksForFacilities}); on the OSM network that can be an interstate, where nobody enters or
 * leaves the road at a building. A facility that already carries a link keeps it, and every activity
 * at the facility then uses that link ({@code PopulationUtils.decideOnLinkIdForActivity}).
 *
 * <p>"Nearest" is the exact beeline distance to the link's segment. MATSim's
 * {@link NetworkUtils#getNearestLink} is not used: it takes the nearest link at the nearest node, which
 * beside a long street can be a side street ending closer to the facility. Links equally near (the two
 * directions of a street, or two links meeting at the point nearest to the facility) are decided by the
 * side of the road: US traffic drives on the right, so the link with the facility on its right wins; among
 * those, the smaller id.
 */
public final class FacilityLinks {

    /** OSM highway types no facility is attached to. */
    public static final Set<String> EXCLUDED_ROAD_TYPES = Set.of("motorway", "motorway_link");

    /** Distances closer than this count as equal (floating-point noise, far below any geometric meaning). */
    static final double TIE_TOLERANCE_METERS = 1e-6;

    private FacilityLinks() {
    }

    /** Sets every facility's link to the nearest {@linkplain #eligible eligible} link of the network. */
    public static void assign(ActivityFacilities facilities, Network network) {
        LinkQuadTree index = eligibleIndex(network);
        for (ActivityFacility facility : facilities.getFacilities().values()) {
            if (facility.getCoord() == null) {
                throw new IllegalArgumentException("Facility " + facility.getId() + " has no coordinate");
            }
            if (!(facility instanceof ActivityFacilityImpl settable)) {
                throw new IllegalArgumentException("Facility " + facility.getId() + " is a "
                        + facility.getClass().getName() + ", whose link cannot be set");
            }
            settable.setLinkId(nearest(index, facility.getCoord()).getId());
        }
    }

    /**
     * For each coordinate, the link of {@code network} that {@link #assign} attaches a facility there to.
     *
     * @param coordinates facility coordinates {x, y} in metres
     */
    static List<Link> nearestEligibleLinks(Network network, List<double[]> coordinates) {
        LinkQuadTree index = eligibleIndex(network);
        return coordinates.stream()
                .<Link>map(c -> network.getLinks().get(nearest(index, new Coord(c[0], c[1])).getId()))
                .toList();
    }

    /** The links a facility may be attached to, with their ids: they allow car and are no motorway or ramp. */
    static Network eligible(Network network) {
        return filter(network, FacilityLinks::isEligible);
    }

    /** True if a facility may be attached to the link: it allows car and is no motorway or ramp. */
    static boolean isEligible(Link link) {
        return allowsCar(link) && !EXCLUDED_ROAD_TYPES.contains(roadType(link));
    }

    /** The car links, to which MATSim itself attaches a facility without a link. */
    static Network carOnly(Network network) {
        return filter(network, FacilityLinks::allowsCar);
    }

    /** Order-independent hash of the facility-to-link assignment ({@code facility,link} lines, sorted). */
    public static String fingerprint(ActivityFacilities facilities) {
        return Sha256.ofString(facilities.getFacilities().values().stream()
                .map(f -> f.getId() + "," + f.getLinkId())
                .sorted()
                .collect(Collectors.joining("\n")));
    }

    static String roadType(Link link) {
        return String.valueOf(link.getAttributes().getAttribute(NetworkUtils.TYPE));
    }

    static double distanceMeters(Link link, Coord coord) {
        return CoordUtils.distancePointLinesegment(link.getFromNode().getCoord(), link.getToNode().getCoord(), coord);
    }

    private static Link nearest(LinkQuadTree index, Coord coord) {
        Link any = index.getNearest(coord.getX(), coord.getY());
        double nearestMeters = distanceMeters(any, coord);
        return index.getDisk(coord.getX(), coord.getY(), nearestMeters + TIE_TOLERANCE_METERS).stream()
                .filter(l -> distanceMeters(l, coord) <= nearestMeters + TIE_TOLERANCE_METERS)
                .min(Comparator.comparing((Link l) -> !onTheRight(l, coord))
                        .thenComparing(l -> l.getId().toString()))
                .orElseThrow();
    }

    /** True if the coordinate lies to the right of the link, looking from its from-node to its to-node. */
    private static boolean onTheRight(Link link, Coord coord) {
        Coord from = link.getFromNode().getCoord();
        Coord to = link.getToNode().getCoord();
        double cross = (to.getX() - from.getX()) * (coord.getY() - from.getY())
                - (to.getY() - from.getY()) * (coord.getX() - from.getX());
        return cross < 0;
    }

    private static LinkQuadTree eligibleIndex(Network network) {
        Network eligible = eligible(network);
        if (eligible.getLinks().isEmpty()) {
            throw new IllegalArgumentException("The network has no link that allows " + TransportMode.car
                    + " and is not of type " + String.join("/", EXCLUDED_ROAD_TYPES.stream().sorted().toList())
                    + "; facilities cannot be attached to it");
        }
        return index(eligible);
    }

    private static LinkQuadTree index(Network network) {
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        for (Node n : network.getNodes().values()) {
            minX = Math.min(minX, n.getCoord().getX());
            minY = Math.min(minY, n.getCoord().getY());
            maxX = Math.max(maxX, n.getCoord().getX());
            maxY = Math.max(maxY, n.getCoord().getY());
        }
        LinkQuadTree index = new LinkQuadTree(minX, minY, maxX, maxY);
        network.getLinks().values().forEach(index::put);
        return index;
    }

    private static boolean allowsCar(Link link) {
        return link.getAllowedModes().contains(TransportMode.car);
    }

    private static Network filter(Network network, NetworkLinkFilter keep) {
        NetworkFilterManager manager = new NetworkFilterManager(network, new NetworkConfigGroup());
        manager.addLinkFilter(keep);
        return manager.applyFilters();
    }
}
