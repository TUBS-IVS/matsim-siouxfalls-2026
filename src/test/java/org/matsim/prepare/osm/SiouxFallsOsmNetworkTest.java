package org.matsim.prepare.osm;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.contrib.osm.networkReader.LinkProperties;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.network.algorithms.MultimodalNetworkCleaner;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies the committed S1 network against the acceptance criteria of the design spec (§6, S1). */
class SiouxFallsOsmNetworkTest {

    static final Path DIR = Path.of("scenarios", "siouxfalls-2026");

    static Network network;
    static List<double[]> facilities;

    @BeforeAll
    static void load() {
        Path file = DIR.resolve(BuildSiouxFallsOsmNetwork.NETWORK_FILE);
        assertTrue(Files.isRegularFile(file), "Missing " + file + " — generate it (S1 plan, Task 7)");
        network = NetworkUtils.readNetwork(file.toString());
        facilities = BuildSiouxFallsOsmNetwork.facilityCoordinates(BuildSiouxFallsOsmNetwork.FACILITIES_FILE);
    }

    @Test
    void everyLinkIsAValidCarLink() {
        for (Link l : network.getLinks().values()) {
            assertEquals(Set.of(TransportMode.car), l.getAllowedModes(), "modes of " + l.getId());
            assertTrue(l.getLength() > 0 && l.getFreespeed() > 0 && l.getCapacity() > 0
                    && l.getNumberOfLanes() > 0, "non-positive attribute on " + l.getId());
        }
    }

    @Test
    void networkIsStronglyConnectedForCar() {
        Network copy = NetworkUtils.readNetwork(DIR.resolve(BuildSiouxFallsOsmNetwork.NETWORK_FILE).toString());
        MultimodalNetworkCleaner cleaner = new MultimodalNetworkCleaner(copy);
        cleaner.run(Set.of(TransportMode.car));
        assertTrue(cleaner.getRemovedLinkIds().isEmpty(),
                "cleaner removed " + cleaner.getRemovedLinkIds().size() + " links — network not strongly connected");
    }

    @Test
    void networkOverlapsFacilityExtent() {
        BoundingBox facilityBox = BoundingBox.enclosing(facilities);
        BoundingBox networkBox = BoundingBox.enclosing(network.getNodes().values().stream()
                .map(n -> new double[]{n.getCoord().getX(), n.getCoord().getY()}).toList());
        assertTrue(networkBox.contains(facilityBox.minX(), facilityBox.minY())
                        && networkBox.contains(facilityBox.maxX(), facilityBox.maxY()),
                "network extent " + networkBox + " does not cover facility extent " + facilityBox);
    }

    @Test
    void everyFacilityIsNearACarLink() {
        ProximitySummary s = new LinkProximity(OsmNetworkBuilder.linkSegments(network)).summarize(facilities);
        assertTrue(s.shareWithin100Meters() >= 0.99, "only " + s.shareWithin100Meters() + " within 100 m: " + s);
        assertTrue(s.maxMeters() <= 500.0, "farthest facility " + s.maxMeters() + " m from a link: " + s);
    }

    /**
     * Dead ends that lie within 1 m of another link without belonging to that link's OSM way: the reader
     * draws a link as a straight line between its end nodes, so a long curved road can pass over an
     * unrelated dead end. Verified 2026-10-01 in the pinned extract
     * ({@code docs/research/2026-10-01-network-size/scripts/phantom_check.jsh}): node 80704992 ends the
     * private residential street East Beacon Place (way 9904451) and lies on the 1,161 m line of link
     * {@code 2380141920025f} of I-229 (way 238014192), which does not contain the node. Before SF26-D13 a
     * parking aisle left from that node, so it was no dead end. The three OSM data gaps listed here before
     * were single-way service roads, none of which is part of the network since SF26-D13.
     */
    static final Set<String> KNOWN_LINES_OVER_DEAD_ENDS = Set.of("80704992");

    /**
     * A dead end that ends on top of another link without being connected to it is a phantom
     * junction: the ways meet there, but the network lost the connection (final review of S1).
     * Only dead ends within the facility extent count; the 1 km buffer around it exists so that the
     * edge effects of cutting the extract (ways ending just beyond the cut) stay away from the demand.
     */
    @Test
    void noDeadEndEndsOnTopOfAnUnconnectedLink() {
        BoundingBox facilityExtent = BoundingBox.enclosing(facilities);
        List<String> phantoms = new ArrayList<>();
        for (Node node : network.getNodes().values()) {
            if (KNOWN_LINES_OVER_DEAD_ENDS.contains(node.getId().toString())
                    || !facilityExtent.contains(node.getCoord().getX(), node.getCoord().getY())) {
                continue;
            }
            Set<Node> neighbours = new HashSet<>();
            node.getOutLinks().values().forEach(l -> neighbours.add(l.getToNode()));
            node.getInLinks().values().forEach(l -> neighbours.add(l.getFromNode()));
            if (neighbours.size() != 1) {
                continue;
            }
            double x = node.getCoord().getX();
            double y = node.getCoord().getY();
            for (Link l : network.getLinks().values()) {
                if (l.getFromNode() == node || l.getToNode() == node) {
                    continue;
                }
                double[] s = {l.getFromNode().getCoord().getX(), l.getFromNode().getCoord().getY(),
                        l.getToNode().getCoord().getX(), l.getToNode().getCoord().getY()};
                if (LinkProximity.pointSegmentDistance(x, y, s) < 1.0) {
                    phantoms.add(node.getId() + " on " + l.getId());
                    break;
                }
            }
        }
        assertTrue(phantoms.isEmpty(), phantoms.size() + " phantom junctions, e.g. "
                + phantoms.subList(0, Math.min(5, phantoms.size())));
    }

    @Test
    void untaggedLinksCarryTheUsDefaults() throws Exception {
        // Sioux Falls 2026 spec SF26-D6: no link of these classes keeps the reader's old untagged speed,
        // and as many links as the provenance records carry the new default (or its short-link ramp);
        // that count includes tagged links whose limit converts to the same speed (e.g. residential 25 mph)
        Map<String, String> p = Provenance.parse(Files.readString(DIR.resolve(BuildSiouxFallsOsmNetwork.PROVENANCE_FILE)));
        Map<String, LinkProperties> readerDefaults = LinkProperties.createLinkProperties();
        List<String> oldDefault = new ArrayList<>();
        Map<String, Integer> atNewDefault = new TreeMap<>();
        for (Link l : network.getLinks().values()) {
            String type = String.valueOf(l.getAttributes().getAttribute(NetworkUtils.TYPE));
            if (!OsmNetworkBuilder.UNTAGGED_SPEED_LIMITS_MPH.containsKey(type)) {
                continue;
            }
            double oldSpeed = LinkProperties.calculateSpeedIfNoSpeedTag(l.getLength(), readerDefaults.get(type));
            if (Math.abs(l.getFreespeed() - oldSpeed) < 1e-9) {
                oldDefault.add(l.getId() + " (" + type + ")");
            }
            if (OsmNetworkBuilder.hasDefaultOrRampSpeed(l)) {
                atNewDefault.merge(type, 1, Integer::sum);
            }
        }
        assertTrue(oldDefault.isEmpty(), oldDefault.size() + " links keep the reader's old untagged speed, e.g. "
                + oldDefault.stream().limit(5).toList());
        for (String type : OsmNetworkBuilder.UNTAGGED_SPEED_LIMITS_MPH.keySet()) {
            assertEquals(p.get("links_at_default_or_ramp_speed_" + type),
                    String.valueOf(atNewDefault.getOrDefault(type, 0)), type);
        }
    }

    @Test
    void everyAccessLinkSurvivesAndEveryPoorlyConnectedFacilityKeepsItsLink() throws Exception {
        // SF26-D13: the cleaner must not cut a kept access path, and no poorly connected facility with an access
        // path may end up on another link; a service road that reaches no road a facility may use (an emergency
        // crossover between motorway carriageways) is dropped, which must stay rare
        Map<String, String> p = Provenance.parse(Files.readString(DIR.resolve(BuildSiouxFallsOsmNetwork.PROVENANCE_FILE)));
        assertEquals(p.get("service_access_links_kept"), p.get("service_access_links_after_cleaner"));
        int onService = Integer.parseInt(p.get("poorly_connected_facilities_on_service_link"));
        int withoutPath = Integer.parseInt(p.get("poorly_connected_facilities_without_access_path"));
        assertEquals(onService - withoutPath, Integer.parseInt(p.get("poorly_connected_facilities_keeping_their_link")));
        assertTrue(withoutPath * 100 <= onService, withoutPath + " of " + onService
                + " facilities on a service road have no access path: more than 1 %, check the rule");
    }

    @Test
    void committedNetworkMatchesItsProvenance() throws Exception {
        Map<String, String> p = Provenance.parse(Files.readString(DIR.resolve(BuildSiouxFallsOsmNetwork.PROVENANCE_FILE)));
        assertEquals(p.get("network_fingerprint_sha256"), NetworkFingerprint.of(network));
        String pinned = Files.readString(DIR.resolve("osm-extract.sha256")).trim().split("\\s+")[0];
        assertEquals(pinned, p.get("osm_extract_sha256"), "network was generated from a different extract");
    }
}
