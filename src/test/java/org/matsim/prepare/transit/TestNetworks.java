package org.matsim.prepare.transit;

import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.core.network.NetworkUtils;

import java.util.Set;

/** Synthetic networks for the S2 tests. */
final class TestNetworks {

    private TestNetworks() {
    }

    static Node node(Network network, String id, double x, double y) {
        Node n = network.getFactory().createNode(Id.createNodeId(id), new Coord(x, y));
        network.addNode(n);
        return n;
    }

    static Link link(Network network, String id, String from, String to, double freespeedMetersPerSecond,
                     String highwayType) {
        Node f = network.getNodes().get(Id.createNodeId(from));
        Node t = network.getNodes().get(Id.createNodeId(to));
        Link l = network.getFactory().createLink(Id.createLinkId(id), f, t);
        l.setLength(Math.hypot(t.getCoord().getX() - f.getCoord().getX(), t.getCoord().getY() - f.getCoord().getY()));
        l.setFreespeed(freespeedMetersPerSecond);
        l.setCapacity(600);
        l.setNumberOfLanes(1);
        l.setAllowedModes(Set.of("car"));
        l.getAttributes().putAttribute(NetworkUtils.TYPE, highwayType);
        network.addLink(l);
        return l;
    }
}
