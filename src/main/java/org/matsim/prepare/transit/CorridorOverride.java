package org.matsim.prepare.transit;

import java.util.List;
import java.util.Set;

/**
 * A section of a 2014 route that runs on a replacement street instead of its 2014 alignment (design spec
 * §6 S2, item 1): the section's stops are placed along the street at their 2014 relative positions, and
 * the street counts as corridor for the route's corridor cost.
 *
 * @param routeId        the 2014 transit route
 * @param stopIds        consecutive stops of the route that move to the street, in route order
 * @param anchorStopId   the stop directly before or after the section; it keeps its own placement and
 *                       fixes where the section starts on the street
 * @param corridorWayIds OSM way ids (link attribute {@code origid}) of the street
 * @param axis           direction {dx, dy} of the street; its links in this direction form the corridor
 * @param reason         why the section moves, for the provenance
 */
record CorridorOverride(String routeId, List<String> stopIds, String anchorStopId, Set<String> corridorWayIds,
                        double[] axis, String reason) {

    CorridorOverride {
        if (stopIds.isEmpty() || corridorWayIds.isEmpty()) {
            throw new IllegalArgumentException("Corridor override for route " + routeId + " needs stops and ways");
        }
        if (axis.length != 2 || Math.hypot(axis[0], axis[1]) == 0) {
            throw new IllegalArgumentException("Corridor override for route " + routeId + " needs a direction {dx, dy}");
        }
        stopIds = List.copyOf(stopIds);
        corridorWayIds = Set.copyOf(corridorWayIds);
        axis = axis.clone();
    }
}
