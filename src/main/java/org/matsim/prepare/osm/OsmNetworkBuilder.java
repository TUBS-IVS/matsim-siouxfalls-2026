package org.matsim.prepare.osm;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.contrib.osm.networkReader.LinkProperties;
import org.matsim.contrib.osm.networkReader.SupersonicOsmNetworkReader;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.algorithms.MultimodalNetworkCleaner;
import org.matsim.core.utils.geometry.CoordinateTransformation;
import org.matsim.core.utils.geometry.transformations.TransformationFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Converts an OSM extract into a strongly connected MATSim car network.
 *
 * <p>Uses the reader's default highway types (motorway ... living_street) and default link
 * properties, with US defaults for untagged ways ({@link #UNTAGGED_SPEED_LIMITS_MPH}, Sioux Falls 2026
 * spec SF26-D6), plus the {@code highway=service} roads that connect poorly connected facilities
 * ({@link PoorConnection}, {@link ServiceAccessPaths}; design spec D10, Sioux Falls 2026 spec SF26-D13). The reader keeps ways whose
 * nodes lie inside {@code extent}; its filter receives coordinates already transformed into
 * {@link #TARGET_CRS} (OsmNetworkParser, tag 2026.0).
 */
public final class OsmNetworkBuilder {

    /** NAD83 / UTM zone 14N — design spec §5 (ASSUMPTION with evidence). */
    public static final String TARGET_CRS = "EPSG:26914";

    public static final Set<String> NETWORK_MODES = Set.of(TransportMode.car);

    static final String SERVICE = "service";

    /**
     * ASSUMPTION (spec §4.5, amended by the Sioux Falls 2026 spec SF26-D7): service roads get the
     * reader's living_street speed and level (10 km/h; {@code LinkProperties.createLivingStreet}, tag
     * 2026.0), but the residential lane capacity of 600 veh/h instead of 300. At 300 veh/h, departures
     * from large facilities queued (19 min mean at the worst link, congestion diagnosis 2026-09-28). As
     * for every type, a {@code maxspeed} tag and the reader's short-link capacity rule still apply.
     */
    public static final LinkProperties SERVICE_LINK_PROPERTIES =
            new LinkProperties(LinkProperties.LEVEL_LIVING_STREET, 1, 10 / 3.6, 600, false);

    /**
     * Posted limit in mph that a way of this highway type gets when it carries no {@code maxspeed} tag
     * (Sioux Falls 2026 spec SF26-D6). Local streets get South Dakota's limit for unposted urban areas,
     * 25 mph (SDCL 32-25-12). Collectors and arterials get the median of the tagged links of their class
     * in the extract (tertiary 30, secondary and primary 35 mph). The reader's own defaults (15 km/h
     * residential, 25 km/h tertiary, 30 km/h secondary) are VSP adjustments for German cities.
     */
    public static final Map<String, Integer> UNTAGGED_SPEED_LIMITS_MPH = Map.ofEntries(
            Map.entry("residential", 25), Map.entry("unclassified", 25),
            Map.entry("tertiary", 30), Map.entry("tertiary_link", 30),
            Map.entry("secondary", 35), Map.entry("secondary_link", 35),
            Map.entry("primary", 35), Map.entry("primary_link", 35));

    private static final double METERS_PER_SECOND_PER_MPH = 0.44704;

    /** {@link #untaggedSpeedOverrides()} once, for the per-link check {@link #hasDefaultOrRampSpeed}. */
    private static final Map<String, LinkProperties> UNTAGGED_SPEED_OVERRIDES = untaggedSpeedOverrides();

    /**
     * True if the link's free speed is exactly what the reader gives an untagged way of its type under
     * {@link #untaggedSpeedOverrides()} (the default, or the short-link ramp towards it); false for other
     * types and for any other speed. The check sees only the speed, so it cannot tell a tagged way from an
     * untagged one: a tagged way whose limit converts to the same speed (for example 25 mph on a residential
     * way) counts as well.
     */
    static boolean hasDefaultOrRampSpeed(Link link) {
        LinkProperties p = UNTAGGED_SPEED_OVERRIDES.get(String.valueOf(link.getAttributes().getAttribute(NetworkUtils.TYPE)));
        return p != null
                && Math.abs(link.getFreespeed() - LinkProperties.calculateSpeedIfNoSpeedTag(link.getLength(), p)) < 1e-9;
    }

    /**
     * The reader's default properties of every type in {@link #UNTAGGED_SPEED_LIMITS_MPH}, with the free
     * speed replaced by the posted limit converted exactly as the reader converts a {@code maxspeed} tag
     * ({@code LinkProperties.calculateSpeedIfSpeedTag}: x 0.9 below 51 km/h), so a tagged and an untagged
     * way of the same limit get the same speed. Level, lanes, lane capacity and oneway stay the reader's.
     * A fresh map per call, so two builds never share the instances they hand to the reader.
     */
    static Map<String, LinkProperties> untaggedSpeedOverrides() {
        Map<String, LinkProperties> reader = LinkProperties.createLinkProperties();
        return UNTAGGED_SPEED_LIMITS_MPH.entrySet().stream().collect(Collectors.toUnmodifiableMap(
                Map.Entry::getKey,
                e -> {
                    LinkProperties d = reader.get(e.getKey());
                    double speed = LinkProperties.calculateSpeedIfSpeedTag(e.getValue() * METERS_PER_SECOND_PER_MPH);
                    return new LinkProperties(d.getHierarchyLevel(), d.getLanesPerDirection(), speed,
                            d.getLaneCapacity(), d.isOneway());
                }));
    }

    /**
     * @param linksRemovedByCleaner          links the cleaner removed from the final network
     * @param poorlyConnectedFacilities      facilities the default types leave poorly connected ({@link PoorConnection})
     * @param facilitiesOnServiceLinks       of those, the ones attached to a service road
     * @param facilitiesWithoutAccessPath    of those, the ones whose service road leads to no road a facility may be
     *                                       attached to ({@link ServiceAccessPaths.Selection#unreachable}); their
     *                                       service road is not kept, so they are attached to another link
     * @param serviceAccessLinks             service links selected as access paths ({@link ServiceAccessPaths})
     * @param serviceAccessLinksAfterCleaner of those, the ones still in the network after the cleaner
     * @param facilitiesKeepingTheirLink     of the facilities on service links with an access path, the ones the
     *                                       facility rule still attaches to their link (or its opposite direction)
     *                                       in the final network
     */
    public record BuildResult(Network network, int linksRemovedByCleaner, int poorlyConnectedFacilities,
                              int facilitiesOnServiceLinks, int facilitiesWithoutAccessPath, int serviceAccessLinks,
                              int serviceAccessLinksAfterCleaner, int facilitiesKeepingTheirLink) {
    }

    private OsmNetworkBuilder() {
    }

    /** Default highway types only, cleaned; no service roads. */
    public static BuildResult build(Path osmPbf, BoundingBox extent) {
        Network network = read(osmPbf, extent, false, nodeId -> false);
        return new BuildResult(network, clean(network), 0, 0, 0, 0, 0, 0);
    }

    /**
     * Three passes (design spec D10, Sioux Falls 2026 spec SF26-D13). The default highway types first,
     * which tell the poorly connected facilities: those farther than {@link PoorConnection#THRESHOLD_METERS}
     * from every default-type link a facility may be attached to ({@link FacilityLinks}, no motorway or
     * ramp). Then all types including {@code service}: there each such facility's link (the one it will be
     * attached to) and, if that is a service road, its shortest service-road paths to and from the roads
     * a facility may be attached to are found ({@link ServiceAccessPaths}); a service road without them,
     * such as an emergency crossover between motorway carriageways, is dropped and counted. Then the default types again, with the nodes of those
     * paths kept as nodes, plus the paths. Default roads are thus split only at their own intersections and
     * where a kept access path joins them, never where a dropped service road did: the reader's
     * length-dependent speed and capacity rules see the segments they would see without service roads.
     * Links are not merged afterwards: merging cut the corners of curved access roads (SF26-D13).
     * {@link BuildResult#facilitiesKeepingTheirLink} counts whether the facility rule still attaches each
     * facility to its service link in the final network.
     *
     * @param facilities facility coordinates {x, y} in metres
     */
    public static BuildResult build(Path osmPbf, BoundingBox extent, List<double[]> facilities) {
        Network defaultTypes = build(osmPbf, extent).network();
        List<double[]> poorlyConnected = PoorConnection.poorlyConnected(facilities,
                new LinkProximity(linkSegments(FacilityLinks.eligible(defaultTypes))), PoorConnection.THRESHOLD_METERS);

        Network allTypes = read(osmPbf, extent, true, nodeId -> false);
        clean(allTypes);
        List<Link> attachments = FacilityLinks.nearestEligibleLinks(allTypes, poorlyConnected);
        ServiceAccessPaths.Selection selection = ServiceAccessPaths.select(allTypes, attachments);
        Set<Link> accessPaths = selection.kept();
        Set<Link> unreachable = Set.copyOf(selection.unreachable());
        Set<Long> accessPathNodes = new HashSet<>();
        for (Link l : accessPaths) {
            accessPathNodes.add(osmNodeId(l.getFromNode()));
            accessPathNodes.add(osmNodeId(l.getToNode()));
        }
        int onService = 0;
        List<double[]> withAccessPath = new ArrayList<>();
        List<Set<Id<Link>>> ownLinks = new ArrayList<>();
        for (int i = 0; i < attachments.size(); i++) {
            Link attachment = attachments.get(i);
            if (isService(attachment)) {
                onService++;
                if (!unreachable.contains(attachment)) {
                    Set<Id<Link>> own = new HashSet<>(Set.of(attachment.getId()));
                    ServiceAccessPaths.twins(attachment).forEach(twin -> own.add(twin.getId()));
                    withAccessPath.add(poorlyConnected.get(i));
                    ownLinks.add(own);
                }
            }
        }

        Network network = read(osmPbf, extent, false, accessPathNodes::contains);
        addCopies(network, accessPaths);
        int removedByCleaner = clean(network);
        int accessAfterCleaner = (int) accessPaths.stream().filter(l -> network.getLinks().containsKey(l.getId())).count();
        List<Link> finalLinks = FacilityLinks.nearestEligibleLinks(network, withAccessPath);
        int keeping = 0;
        for (int i = 0; i < finalLinks.size(); i++) {
            if (ownLinks.get(i).contains(finalLinks.get(i).getId())) {
                keeping++;
            }
        }
        return new BuildResult(network, removedByCleaner, poorlyConnected.size(), onService,
                onService - withAccessPath.size(), accessPaths.size(), accessAfterCleaner, keeping);
    }

    /**
     * Adds copies of links from another read of the same extract, with their nodes where missing. Node ids
     * are OSM node ids in every read, so a copied link meets the target's node of the same id.
     */
    static void addCopies(Network target, Collection<Link> links) {
        for (Link l : links.stream().sorted(Comparator.comparing(l -> l.getId().toString())).toList()) {
            if (target.getLinks().containsKey(l.getId())) {
                throw new IllegalStateException("Link " + l.getId() + " is already in the network");
            }
            Node from = nodeFor(target, l.getFromNode());
            Node to = nodeFor(target, l.getToNode());
            Link copy = target.getFactory().createLink(l.getId(), from, to);
            copy.setLength(l.getLength());
            copy.setFreespeed(l.getFreespeed());
            copy.setCapacity(l.getCapacity());
            copy.setNumberOfLanes(l.getNumberOfLanes());
            copy.setAllowedModes(l.getAllowedModes());
            l.getAttributes().getAsMap().forEach((key, value) -> copy.getAttributes().putAttribute(key, value));
            target.addLink(copy);
        }
    }

    private static Node nodeFor(Network target, Node node) {
        Node existing = target.getNodes().get(node.getId());
        if (existing == null) {
            Node copy = target.getFactory().createNode(node.getId(), node.getCoord());
            target.addNode(copy);
            return copy;
        }
        if (!existing.getCoord().equals(node.getCoord())) {
            throw new IllegalStateException("Node " + node.getId() + " lies at " + existing.getCoord()
                    + " in one read and at " + node.getCoord() + " in the other");
        }
        return existing;
    }

    /** The node's id as a number: the reader uses OSM node ids, and its node predicate takes them as numbers. */
    static long osmNodeId(Node node) {
        try {
            return Long.parseLong(node.getId().toString());
        } catch (NumberFormatException e) {
            throw new IllegalStateException("Node id " + node.getId() + " is no OSM node id", e);
        }
    }

    /** Straight segments {x1, y1, x2, y2} of all links, for {@link LinkProximity}. */
    public static List<double[]> linkSegments(Network network) {
        return network.getLinks().values().stream()
                .map(OsmNetworkBuilder::segment)
                .toList();
    }

    /**
     * @param keepNode OSM node ids at which ways are split although they are no intersection of the read
     *                 ways ({@code setPreserveNodeWithId}, SupersonicOsmNetworkReader, tag 2026.0)
     */
    private static Network read(Path osmPbf, BoundingBox extent, boolean withService, Predicate<Long> keepNode) {
        if (!Files.isRegularFile(osmPbf)) {
            throw new IllegalArgumentException("OSM extract not found: " + osmPbf.toAbsolutePath()
                    + " — run scripts/fetch-osm.ps1");
        }
        CoordinateTransformation toUtm =
                TransformationFactory.getCoordinateTransformation(TransformationFactory.WGS84, TARGET_CRS);

        SupersonicOsmNetworkReader.Builder builder = new SupersonicOsmNetworkReader.Builder();
        builder.setCoordinateTransformation(toUtm);
        builder.setIncludeLinkAtCoordWithHierarchy((coord, level) -> extent.contains(coord.getX(), coord.getY()));
        builder.setAfterLinkCreated((link, tags, direction) -> link.setAllowedModes(NETWORK_MODES));
        builder.setPreserveNodeWithId(keepNode);
        untaggedSpeedOverrides().forEach(builder::addOverridingLinkProperties);
        if (withService) {
            builder.addOverridingLinkProperties(SERVICE, SERVICE_LINK_PROPERTIES);
        }
        return builder.build().read(osmPbf);
    }

    private static int clean(Network network) {
        int before = network.getLinks().size();
        new MultimodalNetworkCleaner(network).run(NETWORK_MODES);
        return before - network.getLinks().size();
    }

    static boolean isService(Link l) {
        return SERVICE.equals(l.getAttributes().getAttribute(NetworkUtils.TYPE));
    }

    private static double[] segment(Link l) {
        return new double[]{l.getFromNode().getCoord().getX(), l.getFromNode().getCoord().getY(),
                l.getToNode().getCoord().getX(), l.getToNode().getCoord().getY()};
    }
}
