package org.matsim.prepare.osm;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.core.network.NetworkUtils;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Selection of the service roads a poorly connected facility needs (Sioux Falls 2026 spec SF26-D13).
 *
 * <p>Residential road R1 (0, 0) - R2 (300, 0) - R3 (600, 0) - R4 (900, 0). Service roads: the access
 * road R2 - A (300, 100) - B (300, 200); a longer way out B - C (600, 200) - R3; a parking aisle
 * B - P (300, 300); a service road R4 - F (900, -100) far away. A facility attached to A-B.
 */
class ServiceAccessPathsTest {

    private Network network;
    private long lastWayId;

    @BeforeEach
    void setUp() {
        network = NetworkUtils.createNetwork();
        node("R1", 0, 0);
        node("R2", 300, 0);
        node("R3", 600, 0);
        node("R4", 900, 0);
        node("A", 300, 100);
        node("B", 300, 200);
        node("C", 600, 200);
        node("P", 300, 300);
        node("F", 900, -100);
        twoWay("R1", "R2", "residential");
        twoWay("R2", "R3", "residential");
        twoWay("R3", "R4", "residential");
        twoWay("R2", "A", "service");
        twoWay("A", "B", "service");
        twoWay("B", "C", "service");
        twoWay("C", "R3", "service");
        twoWay("B", "P", "service");
        twoWay("R4", "F", "service");
    }

    @Test
    void theAttachmentLinkAndTheShortestWayInAndOutAreKeptInBothDirections() {
        Set<Link> kept = ServiceAccessPaths.select(network, List.of(link("A-B"))).kept();
        assertEquals(Set.of("A-B", "B-A", "A-R2", "R2-A"), ids(kept));
    }

    @Test
    void aOneWayAccessLoopKeepsItsWayInAndItsWayOut() {
        // one-way loop R2 -> S1 -> S2 -> R3 next to the residential road, plus a longer one-way exit S2 -> S3 -> R4
        node("S1", 300, -100);
        node("S2", 600, -100);
        node("S3", 900, -200);
        oneWay("R2", "S1", "service");
        oneWay("S1", "S2", "service");
        oneWay("S2", "R3", "service");
        oneWay("S2", "S3", "service");
        oneWay("S3", "R4", "service");

        Set<Link> kept = ServiceAccessPaths.select(network, List.of(link("S1-S2"))).kept();

        assertEquals(Set.of("R2-S1", "S1-S2", "S2-R3"), ids(kept));
    }

    @Test
    void anAttachmentLinkThatIsNoServiceRoadKeepsNothing() {
        assertTrue(ServiceAccessPaths.select(network, List.of(link("R1-R2"))).kept().isEmpty());
    }

    @Test
    void theAccessPathsOfSeveralFacilitiesAreJoined() {
        Set<Link> kept = ServiceAccessPaths.select(network, List.of(link("A-B"), link("F-R4"))).kept();
        assertEquals(Set.of("A-B", "B-A", "A-R2", "R2-A", "F-R4", "R4-F"), ids(kept));
    }

    @Test
    void equallyShortWaysGoToTheSmallerNodeId() {
        // from D (450, 100) two service roads of equal length lead to R2 and to R3
        node("D", 450, 100);
        twoWay("D", "R2", "service");
        twoWay("D", "R3", "service");
        node("E", 450, 200);
        twoWay("D", "E", "service");

        Set<Link> kept = ServiceAccessPaths.select(network, List.of(link("D-E"))).kept();

        assertEquals(Set.of("D-E", "E-D", "D-R2", "R2-D"), ids(kept));
    }

    @Test
    void theAttachmentLinksOwnOppositeIsKeptEvenWhereAParallelWayRunsAndNoPathUsesIt() {
        // X (450, 200) - Y (750, 200) twice: OSM way 901 and a parallel way 902, both two-way. The ways out
        // and in run Y - R3 and R2 - X directly, so only the opposite-direction rule can keep Y-X. Way 902's
        // link Y-X is added first, so a rule that takes any link back would take it.
        node("X", 450, 200);
        node("Y", 750, 200);
        oneWay("Y", "X", "Y-X-902", "service", 902L);
        oneWay("X", "Y", "X-Y-902", "service", 902L);
        oneWay("Y", "X", "Y-X", "service", 901L);
        oneWay("X", "Y", "X-Y", "service", 901L);
        twoWay("Y", "R3", "service");
        twoWay("R2", "X", "service");

        Set<Link> kept = ServiceAccessPaths.select(network, List.of(link("X-Y"))).kept();

        assertEquals(Set.of("X-Y", "Y-X", "Y-R3", "R3-Y", "R2-X", "X-R2"), ids(kept));
    }

    @Test
    void aWayOutEndsOnlyAtAnOutgoingDefaultLinkAndAWayInOnlyAtAnIncomingOne() {
        // one-way service roads M -> S1 -> S2 -> N -> S3 -> R3 and R2 -> M. A one-way residential road ends at N
        // (incoming only) and one starts at M (outgoing only): the way out must pass N, the way in must pass M.
        node("S1", 300, -300);
        node("S2", 450, -300);
        node("N", 500, -300);
        node("S3", 600, -200);
        node("M", 250, -300);
        node("R6", 500, -500);
        node("R7", 250, -500);
        oneWay("S1", "S2", "service");
        oneWay("S2", "N", "service");
        oneWay("N", "S3", "service");
        oneWay("S3", "R3", "service");
        oneWay("R2", "M", "service");
        oneWay("M", "S1", "service");
        oneWay("R6", "N", "residential");
        oneWay("M", "R7", "residential");

        Set<Link> kept = ServiceAccessPaths.select(network, List.of(link("S1-S2"))).kept();

        assertEquals(Set.of("S1-S2", "S2-N", "N-S3", "S3-R3", "R2-M", "M-S1"), ids(kept));
    }

    @Test
    void aWayOutDoesNotEndAtAMotorway() {
        // a service road from B reaches the motorway node Q after 20 m, the residential road at R2 only after
        // 200 m; no facility is attached to a motorway (SF26-D9), so the way out must lead to R2
        node("Q", 320, 200);
        node("Q2", 320, 1000);
        twoWay("B", "Q", "service");
        twoWay("Q", "Q2", "motorway");

        Set<Link> kept = ServiceAccessPaths.select(network, List.of(link("A-B"))).kept();

        assertEquals(Set.of("A-B", "B-A", "A-R2", "R2-A"), ids(kept));
    }

    @Test
    void aServiceRoadThatReachesOnlyAMotorwayIsNotKeptButReported() {
        // an emergency crossover between the two carriageways of a motorway (OSM way 1188166226 on I-29)
        node("M1", 2000, 2000);
        node("M2", 2000, 2030);
        node("M3", 3000, 2000);
        node("M4", 3000, 2030);
        oneWay("M1", "M3", "motorway");
        oneWay("M4", "M2", "motorway");
        twoWay("M1", "M2", "service");

        ServiceAccessPaths.Selection selection = ServiceAccessPaths.select(network, List.of(link("M1-M2"), link("A-B")));

        assertEquals(Set.of("A-B", "B-A", "A-R2", "R2-A"), ids(selection.kept()));
        assertEquals(Set.of("M1-M2"), ids(Set.copyOf(selection.unreachable())));
    }

    @Test
    void anIsolatedServiceRoadIsReportedToo() {
        node("X", 2000, 2000);
        node("Y", 2100, 2000);
        twoWay("X", "Y", "service");

        ServiceAccessPaths.Selection selection = ServiceAccessPaths.select(network, List.of(link("X-Y")));

        assertTrue(selection.kept().isEmpty());
        assertEquals(Set.of("X-Y"), ids(Set.copyOf(selection.unreachable())));
    }

    private Link link(String id) {
        Link l = network.getLinks().get(Id.createLinkId(id));
        assertNotNull(l, "no link " + id);
        return l;
    }

    private static Set<String> ids(Set<Link> links) {
        return links.stream().map(l -> l.getId().toString()).collect(Collectors.toCollection(TreeSet::new));
    }

    private void node(String id, double x, double y) {
        network.addNode(network.getFactory().createNode(Id.createNodeId(id), new Coord(x, y)));
    }

    /** Both directions of a new OSM way, like the reader makes them. */
    private void twoWay(String a, String b, String highwayType) {
        long wayId = ++lastWayId;
        oneWay(a, b, a + "-" + b, highwayType, wayId);
        oneWay(b, a, b + "-" + a, highwayType, wayId);
    }

    /** A one-way road: one direction of a new OSM way. */
    private void oneWay(String from, String to, String highwayType) {
        oneWay(from, to, from + "-" + to, highwayType, ++lastWayId);
    }

    private void oneWay(String from, String to, String linkId, String highwayType, long wayId) {
        Node f = network.getNodes().get(Id.createNodeId(from));
        Node t = network.getNodes().get(Id.createNodeId(to));
        Link l = network.getFactory().createLink(Id.createLinkId(linkId), f, t);
        l.setLength(NetworkUtils.getEuclideanDistance(f.getCoord(), t.getCoord()));
        l.setFreespeed(10);
        l.setCapacity(600);
        l.setNumberOfLanes(1);
        l.setAllowedModes(Set.of("car"));
        l.getAttributes().putAttribute(NetworkUtils.TYPE, highwayType);
        l.getAttributes().putAttribute(NetworkUtils.ORIGID, wayId);
        network.addLink(l);
    }
}
