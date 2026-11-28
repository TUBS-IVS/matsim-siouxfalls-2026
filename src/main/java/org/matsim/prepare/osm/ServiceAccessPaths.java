package org.matsim.prepare.osm;

import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.core.network.NetworkUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * The service roads that poorly connected facilities need (Sioux Falls 2026 spec SF26-D13): for each
 * facility attached to a service link, that link and the shortest service-road path from it to the other
 * roads and from the other roads to it, with the opposite direction of every kept link where the road has
 * one ({@link #twins}). The rest of the service roads (parking aisles, drive-throughs, longer ways out) is
 * not selected.
 *
 * <p>The other roads are the non-service links a facility may be attached to ({@link FacilityLinks#isEligible}):
 * a motorway or ramp ends no path, since nobody reaches a building from an Interstate. The way out ends at the
 * first node with such an outgoing link, the way in starts at the first node with such an incoming one. A
 * service road without either way, such as an emergency crossover between two motorway carriageways, is not
 * kept and is reported ({@link Selection#unreachable}). Shortest is by
 * length; equally short ways go to the node with the smaller id (string order), and links are tried in id
 * order, so the selection does not depend on the network's iteration order.
 */
final class ServiceAccessPaths {

    private ServiceAccessPaths() {
    }

    /**
     * @param kept        the service links to keep, in a stable order
     * @param unreachable attachment links that are service roads but have no way over service roads to or
     *                    from a road a facility may be attached to, for example an emergency crossover between
     *                    two motorway carriageways; nothing of them is kept, so their facilities are attached
     *                    to another link
     */
    record Selection(Set<Link> kept, List<Link> unreachable) {
    }

    /**
     * @param network         network with default and service roads (cleaned)
     * @param attachmentLinks links of {@code network} that facilities are attached to
     */
    static Selection select(Network network, Collection<? extends Link> attachmentLinks) {
        Set<Link> kept = new LinkedHashSet<>();
        List<Link> unreachable = new ArrayList<>();
        for (Link attachment : attachmentLinks) {
            if (!OsmNetworkBuilder.isService(attachment)) {
                continue;
            }
            Optional<List<Link>> out = shortestPath(attachment.getToNode(), true);
            Optional<List<Link>> in = shortestPath(attachment.getFromNode(), false);
            if (out.isEmpty() || in.isEmpty()) {
                unreachable.add(attachment);
                continue;
            }
            kept.add(attachment);
            kept.addAll(out.get());
            kept.addAll(in.get());
        }
        for (Link l : List.copyOf(kept)) {
            kept.addAll(twins(l));
        }
        return new Selection(kept, List.copyOf(unreachable));
    }

    /**
     * The opposite direction of a link as the reader made it: the links back between the same two nodes from
     * the same OSM way, in id order. MATSim's {@code NetworkUtils.findLinkInOppositeDirection} would take any
     * link back, which where two ways join the same nodes depends on the order the links were added in.
     */
    static List<Link> twins(Link link) {
        Object way = link.getAttributes().getAttribute(NetworkUtils.ORIGID);
        if (way == null) {
            return List.of();
        }
        return link.getToNode().getOutLinks().values().stream()
                .filter(o -> o.getToNode() == link.getFromNode()
                        && way.equals(o.getAttributes().getAttribute(NetworkUtils.ORIGID)))
                .sorted(Comparator.comparing(o -> o.getId().toString()))
                .map(o -> (Link) o)
                .toList();
    }

    /**
     * Dijkstra over service links from {@code start} until a node joins a road a facility may be attached to
     * ({@link FacilityLinks#isEligible}, so no motorway or ramp): forwards along out-links to a node with such
     * an outgoing link, or backwards along in-links to a node with such an incoming one. Empty if there is
     * none.
     */
    private static Optional<List<Link>> shortestPath(Node start, boolean forward) {
        Map<Node, Double> distanceMeters = new HashMap<>();
        Map<Node, Link> reachedVia = new HashMap<>();
        PriorityQueue<Reached> queue = new PriorityQueue<>(Comparator.comparingDouble(Reached::distanceMeters)
                .thenComparing(r -> r.node().getId().toString()));
        distanceMeters.put(start, 0.0);
        queue.add(new Reached(start, 0.0));
        while (!queue.isEmpty()) {
            Reached r = queue.poll();
            if (r.distanceMeters() > distanceMeters.get(r.node())) {
                continue;
            }
            List<Link> onward = onward(r.node(), forward);
            if (onward.stream().anyMatch(l -> !OsmNetworkBuilder.isService(l) && FacilityLinks.isEligible(l))) {
                return Optional.of(pathTo(r.node(), reachedVia, forward));
            }
            for (Link l : onward) {
                if (!OsmNetworkBuilder.isService(l)) {
                    continue;
                }
                Node next = forward ? l.getToNode() : l.getFromNode();
                double d = r.distanceMeters() + l.getLength();
                if (d < distanceMeters.getOrDefault(next, Double.POSITIVE_INFINITY)) {
                    distanceMeters.put(next, d);
                    reachedVia.put(next, l);
                    queue.add(new Reached(next, d));
                }
            }
        }
        return Optional.empty();
    }

    private static List<Link> onward(Node node, boolean forward) {
        return (forward ? node.getOutLinks() : node.getInLinks()).values().stream()
                .sorted(Comparator.comparing(l -> l.getId().toString()))
                .map(l -> (Link) l)
                .toList();
    }

    private static List<Link> pathTo(Node end, Map<Node, Link> reachedVia, boolean forward) {
        List<Link> path = new ArrayList<>();
        for (Node n = end; reachedVia.containsKey(n); ) {
            Link l = reachedVia.get(n);
            path.add(l);
            n = forward ? l.getFromNode() : l.getToNode();
        }
        return path;
    }

    private record Reached(Node node, double distanceMeters) {
    }
}
