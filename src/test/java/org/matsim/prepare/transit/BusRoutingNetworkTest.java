package org.matsim.prepare.transit;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.network.NetworkUtils;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class BusRoutingNetworkTest {

    @Test
    void onlyMainRoadsAreKept() {
        Network network = NetworkUtils.createNetwork();
        TestNetworks.node(network, "a", 0, 0);
        TestNetworks.node(network, "b", 100, 0);
        for (String type : new String[]{"motorway", "motorway_link", "trunk", "primary", "secondary", "tertiary",
                "tertiary_link", "unclassified", "residential", "living_street", "service"}) {
            TestNetworks.link(network, type, "a", "b", 10, type);
        }
        TestNetworks.link(network, "untyped", "b", "a", 10, "residential");
        network.getLinks().get(Id.createLinkId("untyped")).getAttributes().removeAttribute(NetworkUtils.TYPE);

        Network routing = BusRoutingNetwork.mainRoadsOnly(network);

        assertEquals(Set.of("motorway", "motorway_link", "trunk", "primary", "secondary", "tertiary", "tertiary_link"),
                routing.getLinks().keySet().stream().map(Id::toString).collect(Collectors.toSet()));
    }

    @Test
    void keptLinksAreCopiedWithTheirIdsAndValues() {
        Network network = NetworkUtils.createNetwork();
        TestNetworks.node(network, "a", 0, 0);
        TestNetworks.node(network, "b", 100, 0);
        TestNetworks.link(network, "road", "a", "b", 10, "primary");

        Link copy = BusRoutingNetwork.mainRoadsOnly(network).getLinks().get(Id.createLinkId("road"));

        assertEquals(100.0, copy.getLength());
        assertEquals(10.0, copy.getFreespeed());
        assertEquals(Set.of("car"), copy.getAllowedModes());
        assertEquals("a", copy.getFromNode().getId().toString());
        assertEquals("primary", copy.getAttributes().getAttribute(NetworkUtils.TYPE));
    }

    @Test
    void outLinksAreInIdOrderWhateverOrderTheIdsWereCreatedIn() {
        // Dijkstra breaks cost ties by out-link order; ids created "b" first would otherwise come first
        Network network = NetworkUtils.createNetwork();
        TestNetworks.node(network, "tieOrderFrom", 0, 0);
        TestNetworks.node(network, "tieOrderTo", 100, 0);
        TestNetworks.link(network, "tieOrder-b", "tieOrderFrom", "tieOrderTo", 10, "primary");
        TestNetworks.link(network, "tieOrder-a", "tieOrderFrom", "tieOrderTo", 10, "primary");

        Network routing = BusRoutingNetwork.mainRoadsOnly(network);

        assertEquals(List.of("tieOrder-a", "tieOrder-b"), routing.getNodes().get(Id.createNodeId("tieOrderFrom"))
                .getOutLinks().keySet().stream().map(Id::toString).toList());
    }

    @Test
    void stopsMayLieOnMainRoadsExceptMotorways() {
        Network network = NetworkUtils.createNetwork();
        TestNetworks.node(network, "a", 0, 0);
        TestNetworks.node(network, "b", 100, 0);
        assertTrue(BusRoutingNetwork.isStopRoad(TestNetworks.link(network, "p", "a", "b", 10, "primary")));
        assertTrue(BusRoutingNetwork.isStopRoad(TestNetworks.link(network, "tl", "a", "b", 10, "trunk_link")));
        assertFalse(BusRoutingNetwork.isStopRoad(TestNetworks.link(network, "m", "a", "b", 10, "motorway")));
        assertFalse(BusRoutingNetwork.isStopRoad(TestNetworks.link(network, "ml", "a", "b", 10, "motorway_link")));
        assertFalse(BusRoutingNetwork.isStopRoad(TestNetworks.link(network, "r", "a", "b", 10, "residential")));
    }
}
