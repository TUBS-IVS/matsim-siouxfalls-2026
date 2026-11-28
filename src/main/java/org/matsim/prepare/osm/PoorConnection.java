package org.matsim.prepare.osm;

import java.util.List;

/**
 * Facilities the default highway types leave poorly connected (design spec D10, §4.5): farther than a
 * threshold from every link the caller passes. The S1 builder passes the default-type links a facility may
 * be attached to, i.e. no motorway or ramp (SF26-D9), and keeps the service roads that connect the poorly
 * connected facilities (Sioux Falls 2026 spec SF26-D13). Pure logic without MATSim dependencies.
 */
public final class PoorConnection {

    /** ASSUMPTION (spec §4.5): a facility farther than this from the default network is poorly connected. */
    public static final double THRESHOLD_METERS = 100.0;

    private PoorConnection() {
    }

    /**
     * @param facilities      facility coordinates {x, y} in metres
     * @param defaultNetwork  distances to the network built from the default highway types
     * @param thresholdMeters facilities strictly farther than this are poorly connected
     * @return the poorly connected facilities, in input order
     */
    public static List<double[]> poorlyConnected(List<double[]> facilities, LinkProximity defaultNetwork,
                                                 double thresholdMeters) {
        if (!(thresholdMeters >= 0)) {
            throw new IllegalArgumentException("Threshold must be non-negative metres, got " + thresholdMeters);
        }
        return facilities.stream()
                .filter(f -> defaultNetwork.distanceToNearestMeters(f[0], f[1]) > thresholdMeters)
                .toList();
    }
}
