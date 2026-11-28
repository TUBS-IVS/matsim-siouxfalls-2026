package org.matsim.prepare.transit;

import org.matsim.prepare.osm.Sha256;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.utils.misc.OptionalTime;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Order-independent hash of a transit schedule: stop facilities, routes with their link sequences and
 * stop offsets, and departures. The canonical lines are sorted before hashing, so map iteration order
 * (which follows the JVM-wide id creation order) cannot change the result.
 */
public final class ScheduleFingerprint {

    private ScheduleFingerprint() {
    }

    public static String of(TransitSchedule schedule) {
        List<String> lines = new ArrayList<>();
        for (TransitStopFacility f : schedule.getFacilities().values()) {
            lines.add(String.join(";", "stop", f.getId().toString(), num(f.getCoord().getX()), num(f.getCoord().getY()),
                    String.valueOf(f.getLinkId()), String.valueOf(f.getIsBlockingLane()), String.valueOf(f.getName())));
        }
        for (TransitLine line : schedule.getTransitLines().values()) {
            for (TransitRoute route : line.getRoutes().values()) {
                lines.add(String.join(";", "route", line.getId().toString(), route.getId().toString(),
                        route.getTransportMode(), linkSequence(route.getRoute()), stops(route)));
                for (Departure d : route.getDepartures().values()) {
                    lines.add(String.join(";", "departure", line.getId().toString(), route.getId().toString(),
                            d.getId().toString(), num(d.getDepartureTime()), String.valueOf(d.getVehicleId())));
                }
            }
        }
        return Sha256.ofString(lines.stream().sorted().collect(Collectors.joining("\n")));
    }

    private static String linkSequence(NetworkRoute route) {
        List<String> ids = new ArrayList<>();
        ids.add(route.getStartLinkId().toString());
        for (Id<Link> id : route.getLinkIds()) {
            ids.add(id.toString());
        }
        ids.add(route.getEndLinkId().toString());
        return String.join(",", ids);
    }

    private static String stops(TransitRoute route) {
        return route.getStops().stream()
                .map(s -> s.getStopFacility().getId() + "@" + time(s.getArrivalOffset()) + "@"
                        + time(s.getDepartureOffset()) + "@" + s.isAwaitDepartureTime())
                .collect(Collectors.joining(","));
    }

    private static String time(OptionalTime t) {
        return t.isDefined() ? num(t.seconds()) : "undefined";
    }

    private static String num(double v) {
        return String.format(Locale.ROOT, "%.3f", v);
    }
}
