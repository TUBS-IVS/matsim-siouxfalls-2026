package org.matsim.prepare.transit;

import org.matsim.prepare.osm.LinkProximity;
import org.matsim.api.core.v01.network.Link;

import java.util.List;

/**
 * How far a mapped route runs from its 2014 route: the distance of every link's midpoint from the 2014
 * route polyline, the measure the corridor cost uses (design spec §6 S2, items 1 and 5).
 */
final class CorridorDistance {

    /**
     * @param meanMeters link-length-weighted mean distance of the link midpoints from the 2014 route
     * @param maxMeters  largest distance of a link midpoint from the 2014 route
     */
    record Summary(double meanMeters, double maxMeters) {
    }

    private CorridorDistance() {
    }

    static Summary of(List<Link> links, List<double[]> routeSegments2014) {
        LinkProximity route = new LinkProximity(routeSegments2014);
        double weighted = 0;
        double length = 0;
        double max = 0;
        for (Link link : links) {
            double d = midpointDistanceMeters(route, link);
            weighted += d * link.getLength();
            length += link.getLength();
            max = Math.max(max, d);
        }
        return new Summary(length == 0 ? 0 : weighted / length, max);
    }

    static double midpointDistanceMeters(LinkProximity route, Link link) {
        double x = (link.getFromNode().getCoord().getX() + link.getToNode().getCoord().getX()) / 2;
        double y = (link.getFromNode().getCoord().getY() + link.getToNode().getCoord().getY()) / 2;
        return route.distanceToNearestMeters(x, y);
    }
}
