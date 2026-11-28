package org.matsim.prepare.osm;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.core.network.NetworkUtils;
import org.matsim.facilities.ActivityFacilities;
import org.matsim.facilities.ActivityFacility;
import org.matsim.facilities.FacilitiesUtils;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FacilityLinksTest {

    @Test
    void aFacilityNextToAMotorwayAttachesToTheNearestOtherRoad() {
        Network network = NetworkUtils.createNetwork();
        node(network, "m1", 0, 0);
        node(network, "m2", 200, 0);
        node(network, "r1", 0, 45);
        node(network, "r2", 200, 45);
        link(network, "motorway", "m1", "m2", "motorway", Set.of("car"));
        link(network, "ramp", "m2", "m1", "motorway_link", Set.of("car"));
        link(network, "residential", "r1", "r2", "residential", Set.of("car"));
        ActivityFacilities facilities = facilities("f", 90, 5);

        FacilityLinks.assign(facilities, network);

        assertEquals("residential", linkOf(facilities, "f"));
    }

    @Test
    void aServiceRoadNextToTheFacilityIsTaken() {
        Network network = NetworkUtils.createNetwork();
        node(network, "s1", 40, 3);
        node(network, "s2", 60, 3);
        node(network, "p1", 0, 30);
        node(network, "p2", 100, 30);
        link(network, "service", "s1", "s2", "service", Set.of("car"));
        link(network, "primary", "p1", "p2", "primary", Set.of("car"));
        ActivityFacilities facilities = facilities("f", 50, 0);

        FacilityLinks.assign(facilities, network);

        assertEquals("service", linkOf(facilities, "f"));
    }

    @Test
    void aLinkWithoutCarIsNotTaken() {
        Network network = NetworkUtils.createNetwork();
        node(network, "b1", 40, 2);
        node(network, "b2", 60, 2);
        node(network, "r1", 0, 20);
        node(network, "r2", 100, 20);
        link(network, "cycleway", "b1", "b2", "residential", Set.of("bike"));
        link(network, "residential", "r1", "r2", "residential", Set.of("car"));
        ActivityFacilities facilities = facilities("f", 50, 0);

        FacilityLinks.assign(facilities, network);

        assertEquals("residential", linkOf(facilities, "f"));
    }

    @Test
    void theExactlyNearestLinkIsTakenNotTheNearestLinkAtTheNearestNode() {
        // the facility lies 20 m beside the middle of a 1 km street; a dead end 28 m away ends
        // at the node nearest to it, so MATSim's getNearestLink would take the dead end
        Network network = NetworkUtils.createNetwork();
        node(network, "w", 0, 0);
        node(network, "e", 1000, 0);
        node(network, "deadEnd", 480, 40);
        node(network, "north", 480, 400);
        link(network, "street", "w", "e", "residential", Set.of("car"));
        link(network, "sideStreet", "north", "deadEnd", "residential", Set.of("car"));
        ActivityFacilities facilities = facilities("f", 500, 20);
        assertEquals("sideStreet", NetworkUtils.getNearestLink(network, new Coord(500, 20)).getId().toString());

        FacilityLinks.assign(facilities, network);

        assertEquals("street", linkOf(facilities, "f"));
    }

    @Test
    void ofTheTwoDirectionsOfAStreetTheOneWithTheFacilityOnItsRightIsTaken() {
        // US traffic drives on the right: a car stops on the side of the street the building is on
        Network network = NetworkUtils.createNetwork();
        node(network, "a", 0, 0);
        node(network, "b", 100, 0);
        link(network, "eastbound", "a", "b", "residential", Set.of("car"));
        link(network, "westbound", "b", "a", "residential", Set.of("car"));
        ActivityFacilities south = facilities("south", 50, -10);
        ActivityFacilities north = facilities("north", 50, 10);

        FacilityLinks.assign(south, network);
        FacilityLinks.assign(north, network);

        assertEquals("eastbound", linkOf(south, "south"));
        assertEquals("westbound", linkOf(north, "north"));
    }

    @Test
    void floatNoiseBetweenTheTwoDirectionsDoesNotDecideTheLink() {
        // at UTM magnitudes a diagonal link and its reverse can get distances that differ in the last bits
        // (here by 8.3e-10 m, in favour of the direction the facility lies to the left of)
        Network network = NetworkUtils.createNetwork();
        node(network, "a", 684829.903, 4822722.209);
        node(network, "b", 684569.05, 4822856.505);
        link(network, "noiseAB", "a", "b", "residential", Set.of("car"));
        link(network, "noiseBA", "b", "a", "residential", Set.of("car"));
        Coord facility = new Coord(684745.432, 4822745.238);
        ActivityFacilities facilities = facilities("f", facility.getX(), facility.getY());
        assertTrue(FacilityLinks.distanceMeters(network.getLinks().get(Id.createLinkId("noiseAB")), facility)
                < FacilityLinks.distanceMeters(network.getLinks().get(Id.createLinkId("noiseBA")), facility),
                "precondition: the noise favours the left-hand direction");

        FacilityLinks.assign(facilities, network);

        assertEquals("noiseBA", linkOf(facilities, "f"));
    }

    @Test
    void equallyNearLinksWithTheFacilityOnTheirRightAreDecidedByTheSmallerId() {
        Network network = NetworkUtils.createNetwork();
        node(network, "sw", 0, -10);
        node(network, "se", 100, -10);
        node(network, "nw", 0, 10);
        node(network, "ne", 100, 10);
        link(network, "tieB", "se", "sw", "residential", Set.of("car"));
        link(network, "tieA", "nw", "ne", "residential", Set.of("car"));
        ActivityFacilities facilities = facilities("f", 50, 0);

        FacilityLinks.assign(facilities, network);

        assertEquals("tieA", linkOf(facilities, "f"));
    }

    @Test
    void theFullCarNetworkWouldAttachTheSameFacilityToTheMotorway() {
        // guards the test above against a network where the motorway was never the nearest link
        Network network = NetworkUtils.createNetwork();
        node(network, "m1", 0, 0);
        node(network, "m2", 200, 0);
        node(network, "r1", 0, 45);
        node(network, "r2", 200, 45);
        link(network, "motorway", "m1", "m2", "motorway", Set.of("car"));
        link(network, "residential", "r1", "r2", "residential", Set.of("car"));

        Link nearest = NetworkUtils.getNearestLink(FacilityLinks.carOnly(network), new Coord(90, 5));

        assertEquals("motorway", nearest.getId().toString());
        assertNotEquals("motorway", NetworkUtils.getNearestLink(FacilityLinks.eligible(network), new Coord(90, 5))
                .getId().toString());
    }

    @Test
    void aNetworkWithoutAnEligibleLinkIsRejected() {
        Network network = NetworkUtils.createNetwork();
        node(network, "m1", 0, 0);
        node(network, "m2", 200, 0);
        link(network, "motorway", "m1", "m2", "motorway", Set.of("car"));
        ActivityFacilities facilities = facilities("f", 90, 5);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> FacilityLinks.assign(facilities, network));
        assertTrue(e.getMessage().contains("motorway"), e.getMessage());
    }

    @Test
    void aFacilityWithoutCoordinateIsRejectedByItsId() {
        Network network = NetworkUtils.createNetwork();
        node(network, "r1", 0, 20);
        node(network, "r2", 100, 20);
        link(network, "residential", "r1", "r2", "residential", Set.of("car"));
        ActivityFacilities facilities = FacilitiesUtils.createActivityFacilities();
        facilities.addActivityFacility(facilities.getFactory().createActivityFacility(
                Id.create("linkOnly", ActivityFacility.class), Id.createLinkId("residential")));

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> FacilityLinks.assign(facilities, network));
        assertTrue(e.getMessage().contains("linkOnly"), e.getMessage());
    }

    @Test
    void nearestEligibleLinksAreTheLinksOfTheNetworkThatAssignTakes() {
        // the S1 builder keeps the service road a poorly connected facility will be attached to (Sioux Falls 2026 spec SF26-D13)
        Network network = NetworkUtils.createNetwork();
        node(network, "m1", 0, 0);
        node(network, "m2", 200, 0);
        node(network, "s1", 40, 60);
        node(network, "s2", 60, 60);
        node(network, "r1", 0, 120);
        node(network, "r2", 200, 120);
        link(network, "motorway", "m1", "m2", "motorway", Set.of("car"));
        link(network, "service", "s1", "s2", "service", Set.of("car"));
        link(network, "residential", "r1", "r2", "residential", Set.of("car"));
        ActivityFacilities facilities = facilities("f", 50, 50);   // 50 m from the motorway, 10 m from the service road
        FacilityLinks.assign(facilities, network);

        List<Link> nearest = FacilityLinks.nearestEligibleLinks(network,
                List.of(new double[]{50, 50}, new double[]{100, 110}));

        assertEquals(List.of(linkOf(facilities, "f"), "residential"),
                nearest.stream().map(l -> l.getId().toString()).toList());
        assertSame(network.getLinks().get(Id.createLinkId("service")), nearest.get(0));
    }

    @Test
    void theFingerprintDependsOnTheAssignmentOnly() {
        ActivityFacilities a = facilities("f", 50, 0);
        ActivityFacilities b = facilities("f", 51, 0);
        setLink(a, "f", "x");
        setLink(b, "f", "x");
        assertEquals(FacilityLinks.fingerprint(a), FacilityLinks.fingerprint(b));

        setLink(b, "f", "y");
        assertNotEquals(FacilityLinks.fingerprint(a), FacilityLinks.fingerprint(b));
    }

    private static ActivityFacilities facilities(String id, double x, double y) {
        ActivityFacilities facilities = FacilitiesUtils.createActivityFacilities();
        facilities.addActivityFacility(facilities.getFactory().createActivityFacility(
                Id.create(id, ActivityFacility.class), new Coord(x, y)));
        return facilities;
    }

    private static String linkOf(ActivityFacilities facilities, String id) {
        return facilities.getFacilities().get(Id.create(id, ActivityFacility.class)).getLinkId().toString();
    }

    private static void setLink(ActivityFacilities facilities, String id, String linkId) {
        ((org.matsim.facilities.ActivityFacilityImpl) facilities.getFacilities().get(Id.create(id, ActivityFacility.class)))
                .setLinkId(Id.createLinkId(linkId));
    }

    private static void node(Network network, String id, double x, double y) {
        network.addNode(network.getFactory().createNode(Id.createNodeId(id), new Coord(x, y)));
    }

    private static void link(Network network, String id, String from, String to, String highwayType, Set<String> modes) {
        Node f = network.getNodes().get(Id.createNodeId(from));
        Node t = network.getNodes().get(Id.createNodeId(to));
        Link l = network.getFactory().createLink(Id.createLinkId(id), f, t);
        l.setLength(NetworkUtils.getEuclideanDistance(f.getCoord(), t.getCoord()));
        l.setFreespeed(10);
        l.setCapacity(600);
        l.setNumberOfLanes(1);
        l.setAllowedModes(modes);
        l.getAttributes().putAttribute(NetworkUtils.TYPE, highwayType);
        network.addLink(l);
    }
}
