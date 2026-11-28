package org.matsim.prepare.transit;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ScheduleFingerprintTest {

    @Test
    void equalSchedulesHaveEqualFingerprints() {
        assertEquals(ScheduleFingerprint.of(schedule(120, "v1", "l2")), ScheduleFingerprint.of(schedule(120, "v1", "l2")));
    }

    @Test
    void fingerprintChangesWithAnOffset() {
        assertNotEquals(ScheduleFingerprint.of(schedule(120, "v1", "l2")), ScheduleFingerprint.of(schedule(121, "v1", "l2")));
    }

    @Test
    void fingerprintChangesWithADeparturesVehicle() {
        assertNotEquals(ScheduleFingerprint.of(schedule(120, "v1", "l2")), ScheduleFingerprint.of(schedule(120, "v2", "l2")));
    }

    @Test
    void fingerprintChangesWithAStopsLink() {
        assertNotEquals(ScheduleFingerprint.of(schedule(120, "v1", "l2")), ScheduleFingerprint.of(schedule(120, "v1", "l3")));
    }

    private static TransitSchedule schedule(double secondStopOffsetSeconds, String vehicle, String secondStopLink) {
        TransitSchedule s = ScenarioUtils.createScenario(ConfigUtils.createConfig()).getTransitSchedule();
        TransitScheduleFactory f = s.getFactory();
        TransitStopFacility a = f.createTransitStopFacility(Id.create("a", TransitStopFacility.class), new Coord(0, 0), false);
        a.setLinkId(Id.createLinkId("l1"));
        TransitStopFacility b = f.createTransitStopFacility(Id.create("b", TransitStopFacility.class), new Coord(100, 0), false);
        b.setLinkId(Id.createLinkId(secondStopLink));
        s.addStopFacility(a);
        s.addStopFacility(b);
        NetworkRoute route = RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId("l1"), List.of(), Id.createLinkId("l2"));
        List<TransitRouteStop> stops = List.of(
                f.createTransitRouteStopBuilder(a).arrivalOffset(60).departureOffset(60).awaitDepartureTime(false).build(),
                f.createTransitRouteStopBuilder(b).arrivalOffset(secondStopOffsetSeconds)
                        .departureOffset(secondStopOffsetSeconds).awaitDepartureTime(false).build());
        TransitRoute r = f.createTransitRoute(Id.create("r", TransitRoute.class), route, stops, "bus");
        Departure d = f.createDeparture(Id.create("d1", Departure.class), 21600);
        d.setVehicleId(Id.createVehicleId(vehicle));
        r.addDeparture(d);
        TransitLine line = f.createTransitLine(Id.create("L", TransitLine.class));
        line.addRoute(r);
        s.addTransitLine(line);
        return s;
    }
}
