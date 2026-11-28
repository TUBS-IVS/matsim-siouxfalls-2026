package org.matsim.prepare.osm;

import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.network.NetworkUtils;

import java.util.Collection;
import java.util.Locale;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Order-independent hash of a network's links and their attributes.
 *
 * <p>The OSM reader creates links in parallel streams, so ids and the file's element order may
 * differ between runs although the network is identical. Comparing files byte by byte would
 * therefore flap; this fingerprint sorts the canonical link lines first.
 *
 * <p>A line holds the link's id, nodes and coordinates, length, freespeed, capacity, lanes, modes, highway
 * {@code type} (which decides which links are service roads) and OSM way {@code origid} (by which S2's
 * corridor override finds its street). The posted speed {@code allowed_speed} is left out: it only records
 * the tag the free speed was derived from.
 */
public final class NetworkFingerprint {

    private NetworkFingerprint() {
    }

    public static String of(Network network) {
        return of(network.getLinks().values());
    }

    static String of(Collection<? extends Link> links) {
        String canonical = links.stream()
                .map(NetworkFingerprint::line)
                .sorted()
                .collect(Collectors.joining("\n"));
        return Sha256.ofString(canonical);
    }

    private static String line(Link l) {
        return String.join(";",
                l.getId().toString(),
                l.getFromNode().getId().toString(),
                l.getToNode().getId().toString(),
                num(l.getFromNode().getCoord().getX()), num(l.getFromNode().getCoord().getY()),
                num(l.getToNode().getCoord().getX()), num(l.getToNode().getCoord().getY()),
                num(l.getLength()), num(l.getFreespeed()), num(l.getCapacity()), num(l.getNumberOfLanes()),
                String.join(",", new TreeSet<>(l.getAllowedModes())),
                String.valueOf(l.getAttributes().getAttribute(NetworkUtils.TYPE)),
                String.valueOf(l.getAttributes().getAttribute(NetworkUtils.ORIGID)));
    }

    private static String num(double v) {
        return String.format(Locale.ROOT, "%.3f", v);
    }
}
