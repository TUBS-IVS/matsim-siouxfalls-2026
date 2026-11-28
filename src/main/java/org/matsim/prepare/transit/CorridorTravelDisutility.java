package org.matsim.prepare.transit;

import org.matsim.prepare.osm.LinkProximity;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.router.util.TravelDisutility;
import org.matsim.vehicles.Vehicle;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Free-flow travel time inflated by the distance from the 2014 route: cost = length / freespeed ×
 * (1 + distance of the link midpoint from the route / penalty distance) — design spec §6 S2, item 1.
 * Static, so the minimum disutility equals the disutility. Not thread-safe (one instance per route).
 */
final class CorridorTravelDisutility implements TravelDisutility {

    private final LinkProximity route;
    private final double penaltyDistanceMeters;
    private final Map<Id<Link>, Double> factors = new HashMap<>();

    CorridorTravelDisutility(List<double[]> routeSegments, double penaltyDistanceMeters) {
        if (!(penaltyDistanceMeters > 0)) {
            throw new IllegalArgumentException("Penalty distance must be positive, got " + penaltyDistanceMeters);
        }
        this.route = new LinkProximity(routeSegments);
        this.penaltyDistanceMeters = penaltyDistanceMeters;
    }

    @Override
    public double getLinkTravelDisutility(Link link, double time, Person person, Vehicle vehicle) {
        return getLinkMinimumTravelDisutility(link);
    }

    @Override
    public double getLinkMinimumTravelDisutility(Link link) {
        return link.getLength() / link.getFreespeed() * factors.computeIfAbsent(link.getId(), id -> factor(link));
    }

    private double factor(Link link) {
        return 1 + CorridorDistance.midpointDistanceMeters(route, link) / penaltyDistanceMeters;
    }
}
