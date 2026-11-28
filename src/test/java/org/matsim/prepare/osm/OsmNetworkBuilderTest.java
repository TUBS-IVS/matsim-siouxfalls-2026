package org.matsim.prepare.osm;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.contrib.osm.networkReader.LinkProperties;
import org.matsim.core.network.NetworkUtils;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class OsmNetworkBuilderTest {

    @Test
    void missingExtractFailsWithActionableMessage(@TempDir Path dir) {
        Path missing = dir.resolve("nope.osm.pbf");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> OsmNetworkBuilder.build(missing, new BoundingBox(0, 0, 1, 1)));
        assertTrue(e.getMessage().contains(missing.toAbsolutePath().toString()), e.getMessage());
        assertTrue(e.getMessage().contains("scripts/fetch-osm.ps1"), e.getMessage());
    }

    @Test
    void missingExtractFailsEarlyWithFacilitiesToo(@TempDir Path dir) {
        Path missing = dir.resolve("nope.osm.pbf");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> OsmNetworkBuilder.build(missing, new BoundingBox(0, 0, 1, 1), List.<double[]>of(new double[]{1, 1})));
        assertTrue(e.getMessage().contains("scripts/fetch-osm.ps1"), e.getMessage());
    }

    @Test
    void addCopiesJoinsACopiedLinkToTheNodeOfTheSameId() {
        Network source = NetworkUtils.createNetwork();
        Network target = NetworkUtils.createNetwork();
        Link link = link(source, "1", 0, 0, "2", 100, 0, "s");
        node(target, "1", 0, 0);

        OsmNetworkBuilder.addCopies(target, List.of(link));

        Link copy = target.getLinks().get(Id.createLinkId("s"));
        assertSame(target.getNodes().get(Id.createNodeId("1")), copy.getFromNode());
        assertEquals("service", copy.getAttributes().getAttribute(NetworkUtils.TYPE));
        assertEquals(100.0, copy.getLength());
    }

    @Test
    void addCopiesRefusesALinkThatIsAlreadyThere() {
        Network source = NetworkUtils.createNetwork();
        Network target = NetworkUtils.createNetwork();
        Link link = link(source, "1", 0, 0, "2", 100, 0, "s");
        link(target, "1", 0, 0, "2", 100, 0, "s");

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> OsmNetworkBuilder.addCopies(target, List.of(link)));
        assertTrue(e.getMessage().contains("Link s is already"), e.getMessage());
    }

    @Test
    void addCopiesRefusesANodeThatLiesElsewhereInTheTarget() {
        // both reads take node ids and coordinates from the same extract, so a mismatch is a bug
        Network source = NetworkUtils.createNetwork();
        Network target = NetworkUtils.createNetwork();
        Link link = link(source, "1", 0, 0, "2", 100, 0, "s");
        node(target, "1", 0, 5);

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> OsmNetworkBuilder.addCopies(target, List.of(link)));
        assertTrue(e.getMessage().contains("Node 1"), e.getMessage());
    }

    private static void node(Network network, String id, double x, double y) {
        network.addNode(network.getFactory().createNode(Id.createNodeId(id), new Coord(x, y)));
    }

    private static Link link(Network network, String from, double fx, double fy, String to, double tx, double ty,
                             String id) {
        node(network, from, fx, fy);
        node(network, to, tx, ty);
        Link l = network.getFactory().createLink(Id.createLinkId(id),
                network.getNodes().get(Id.createNodeId(from)), network.getNodes().get(Id.createNodeId(to)));
        l.setLength(100);
        l.setFreespeed(10 / 3.6);
        l.setCapacity(600);
        l.setNumberOfLanes(1);
        l.setAllowedModes(Set.of("car"));
        l.getAttributes().putAttribute(NetworkUtils.TYPE, "service");
        network.addLink(l);
        return l;
    }

    @Test
    void targetCrsIsTheScenarioUtmZone() {
        assertEquals("EPSG:26914", OsmNetworkBuilder.TARGET_CRS);
    }

    @Test
    void serviceLinksUseTheLivingStreetSpeedAndTheResidentialCapacity() {
        // Sioux Falls 2026 spec SF26-D7: 600 veh/h per lane instead of the living_street 300
        LinkProperties p = OsmNetworkBuilder.SERVICE_LINK_PROPERTIES;
        assertEquals(LinkProperties.LEVEL_LIVING_STREET, p.getHierarchyLevel());
        assertEquals(10 / 3.6, p.getFreespeed(), 1e-12);
        assertEquals(600.0, p.getLaneCapacity());
        assertEquals(1.0, p.getLanesPerDirection());
        assertFalse(p.isOneway());
    }

    @Test
    void untaggedOverridesKeepTheReaderDefaultsExceptTheFreeSpeed() {
        // Sioux Falls 2026 spec SF26-D6: posted limits converted like a tag (x 0.9 below 51 km/h only)
        Map<String, Double> expectedMetersPerSecond = Map.ofEntries(
                Map.entry("residential", 10.0584), Map.entry("unclassified", 10.0584),
                Map.entry("tertiary", 12.07008), Map.entry("tertiary_link", 12.07008),
                Map.entry("secondary", 15.6464), Map.entry("secondary_link", 15.6464),
                Map.entry("primary", 15.6464), Map.entry("primary_link", 15.6464));
        Map<String, LinkProperties> reader = LinkProperties.createLinkProperties();

        Map<String, LinkProperties> overrides = OsmNetworkBuilder.untaggedSpeedOverrides();

        assertEquals(expectedMetersPerSecond.keySet(), overrides.keySet());
        expectedMetersPerSecond.forEach((type, speed) -> {
            LinkProperties p = overrides.get(type);
            LinkProperties d = reader.get(type);
            assertEquals(speed, p.getFreespeed(), 1e-9, type);
            assertEquals(d.getHierarchyLevel(), p.getHierarchyLevel(), type);
            assertEquals(d.getLanesPerDirection(), p.getLanesPerDirection(), type);
            assertEquals(d.getLaneCapacity(), p.getLaneCapacity(), type);
            assertEquals(d.isOneway(), p.isOneway(), type);
        });
    }
}
