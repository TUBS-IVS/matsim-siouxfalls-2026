package org.matsim.prepare.transit;

import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.core.network.NetworkUtils;

import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * The main roads of the car network, for routing the bus lines (design spec §6 S2, item 1): the lines
 * never run through residential, unclassified or service roads.
 */
final class BusRoutingNetwork {

    /** OSM highway types of the main roads, with their link roads (user decision 2026-09-25). */
    static final Set<String> MAIN_ROAD_TYPES = Set.of("motorway", "motorway_link", "trunk", "trunk_link",
            "primary", "primary_link", "secondary", "secondary_link", "tertiary", "tertiary_link");

    /** Main roads a bus may stop on: not motorways or their ramps (a bus cannot stop on a US interstate; user decision 2026-09-25). */
    static final Set<String> STOP_ROAD_TYPES = Set.of("trunk", "trunk_link", "primary", "primary_link",
            "secondary", "secondary_link", "tertiary", "tertiary_link");

    private BusRoutingNetwork() {
    }

    /**
     * Copy of the main roads with the same link and node ids and the highway type. The links are added in
     * id order, so every node's out-links, and with them Dijkstra's choice between paths of equal cost, do
     * not depend on the order in which the JVM created the ids.
     */
    static Network mainRoadsOnly(Network network) {
        Network result = NetworkUtils.createNetwork();
        List<? extends Link> sorted = network.getLinks().values().stream()
                .sorted(Comparator.comparing(l -> l.getId().toString())).toList();
        for (Link l : sorted) {
            if (!isMainRoad(l)) {
                continue;
            }
            Link copy = result.getFactory().createLink(l.getId(), copyOf(result, l.getFromNode()), copyOf(result, l.getToNode()));
            copy.setLength(l.getLength());
            copy.setFreespeed(l.getFreespeed());
            copy.setCapacity(l.getCapacity());
            copy.setNumberOfLanes(l.getNumberOfLanes());
            copy.setAllowedModes(l.getAllowedModes());
            copy.getAttributes().putAttribute(NetworkUtils.TYPE, l.getAttributes().getAttribute(NetworkUtils.TYPE));
            result.addLink(copy);
        }
        return result;
    }

    static boolean isMainRoad(Link link) {
        return hasType(link, MAIN_ROAD_TYPES);
    }

    static boolean isStopRoad(Link link) {
        return hasType(link, STOP_ROAD_TYPES);
    }

    private static boolean hasType(Link link, Set<String> types) {
        Object type = link.getAttributes().getAttribute(NetworkUtils.TYPE);
        return type != null && types.contains(type);
    }

    private static Node copyOf(Network target, Node node) {
        Node existing = target.getNodes().get(node.getId());
        if (existing != null) {
            return existing;
        }
        Node copy = target.getFactory().createNode(node.getId(), node.getCoord());
        target.addNode(copy);
        return copy;
    }
}
