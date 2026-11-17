package org.matsim.prepare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.NetworkFactory;
import org.matsim.api.core.v01.network.Node;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;
import org.matsim.pt.utils.TransitScheduleValidator;
import org.matsim.vehicles.Vehicle;

/**
 * A two-way street n0 - n1 - n2 - n3 (south to north, 100 m links). Line {@code L} starts on f01 at stop P; its reverse {@code L_r}
 * runs south over r32 and r21 with stops A (end of r32) and B (end of r21) and so stops one link short of P. The extension r10 is
 * the reverse of P's link.
 */
class ExtendRouteToTerminalTest {

	private static final double FIRST_STOP_OFFSET_SECONDS = 60;

	private Network network;
	private TransitSchedule schedule;
	private ExtendRouteToTerminal.Extension extension;

	@BeforeEach
	void setUp() {
		Scenario scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
		network = scenario.getNetwork();
		NetworkFactory nf = network.getFactory();
		Node[] n = new Node[4];
		for (int i = 0; i < n.length; i++) {
			n[i] = nf.createNode(Id.createNodeId("n" + i), new Coord(0, 100 * i));
			network.addNode(n[i]);
		}
		for (int i = 0; i < 3; i++) {
			addLink(nf, "f" + i + (i + 1), n[i], n[i + 1], Set.of("car", "bus", "pt"));
			addLink(nf, "r" + (i + 1) + i, n[i + 1], n[i], Set.of("car"));
		}
		network.getLinks().get(Id.createLinkId("r32")).setAllowedModes(Set.of("car", "bus", "pt"));
		network.getLinks().get(Id.createLinkId("r21")).setAllowedModes(Set.of("car", "bus", "pt"));

		schedule = scenario.getTransitSchedule();
		TransitScheduleFactory sf = schedule.getFactory();
		TransitStopFacility p = facility(sf, "P", new Coord(0, 50), "f01");
		facility(sf, "A", new Coord(0, 250), "r32");
		TransitStopFacility b = facility(sf, "B", new Coord(0, 150), "r21");

		TransitRoute forward = sf.createTransitRoute(Id.create("Pto", TransitRoute.class),
			RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId("f01"), List.of(Id.createLinkId("f12")), Id.createLinkId("f23")),
			List.of(sf.createTransitRouteStopBuilder(p).arrivalOffset(60).departureOffset(60).build()), "bus");
		Departure forwardDeparture = sf.createDeparture(Id.create(1, Departure.class), 6 * 3600);
		forwardDeparture.setVehicleId(Id.create("bus_L_1", Vehicle.class));
		forward.addDeparture(forwardDeparture);
		TransitLine lineForward = sf.createTransitLine(Id.create("L", TransitLine.class));
		lineForward.addRoute(forward);
		schedule.addTransitLine(lineForward);

		TransitLine lineBackward = sf.createTransitLine(Id.create("L_r", TransitLine.class));
		lineBackward.addRoute(backwardRoute(70));
		schedule.addTransitLine(lineBackward);

		extension = new ExtendRouteToTerminal.Extension(lineBackward.getId(), Id.create("AtoB", TransitRoute.class), b.getId(), p.getId(),
			Id.create("P_r", TransitStopFacility.class), List.of(Id.createLinkId("r10")));
	}

	/** Route A to B; B is 100 m after A, so the schedule speed gives it the offset 70 s. */
	private TransitRoute backwardRoute(double offsetOfBSeconds) {
		TransitScheduleFactory sf = schedule.getFactory();
		TransitStopFacility a = schedule.getFacilities().get(Id.create("A", TransitStopFacility.class));
		TransitStopFacility b = schedule.getFacilities().get(Id.create("B", TransitStopFacility.class));
		TransitRoute backward = sf.createTransitRoute(Id.create("AtoB", TransitRoute.class),
			RouteUtils.createLinkNetworkRouteImpl(Id.createLinkId("r32"), List.of(), Id.createLinkId("r21")),
			List.of(sf.createTransitRouteStopBuilder(a).arrivalOffset(FIRST_STOP_OFFSET_SECONDS).departureOffset(FIRST_STOP_OFFSET_SECONDS)
					.build(),
				sf.createTransitRouteStopBuilder(b).arrivalOffset(offsetOfBSeconds).departureOffset(offsetOfBSeconds)
					.awaitDepartureTime(true).build()), "bus");
		backward.setDescription("south");
		for (int i = 1; i <= 2; i++) {
			Departure d = sf.createDeparture(Id.create(i, Departure.class), 6 * 3600 + i * 600);
			d.setVehicleId(Id.create("bus_L_r_" + i, Vehicle.class));
			backward.addDeparture(d);
		}
		return backward;
	}

	@Test
	void extendsTheRouteToANewStopOppositeThePartnerAndKeepsTheTimetable() {
		ExtendRouteToTerminal.Result result = ExtendRouteToTerminal.apply(network, schedule, extension);

		TransitRoute route = route();
		assertThat(route.getStops()).extracting(s -> s.getStopFacility().getId().toString()).containsExactly("A", "B", "P_r");
		TransitRouteStop added = route.getStops().getLast();
		TransitStopFacility partner = schedule.getFacilities().get(Id.create("P", TransitStopFacility.class));
		assertThat(added.getStopFacility().getCoord()).isEqualTo(partner.getCoord());
		assertThat(added.getStopFacility().getLinkId()).isEqualTo(Id.createLinkId("r10"));
		assertThat(added.getStopFacility().getName()).isEqualTo("stopOnP_r");
		// 200 m from A at 10 m/s after A's 60 s
		assertThat(added.getArrivalOffset().seconds()).isEqualTo(80);
		assertThat(added.getDepartureOffset().seconds()).isEqualTo(80);
		assertThat(added.isAwaitDepartureTime()).isTrue();
		assertThat(route.getStops().get(0).getDepartureOffset().seconds()).isEqualTo(60);
		assertThat(route.getStops().get(1).getDepartureOffset().seconds()).isEqualTo(70);

		assertThat(route.getRoute().getStartLinkId()).isEqualTo(Id.createLinkId("r32"));
		assertThat(route.getRoute().getLinkIds()).containsExactly(Id.createLinkId("r21"));
		assertThat(route.getRoute().getEndLinkId()).isEqualTo(Id.createLinkId("r10"));
		assertThat(route.getDescription()).isEqualTo("south");
		assertThat(route.getTransportMode()).isEqualTo("bus");
		assertThat(route.getDepartures().values()).extracting(Departure::getDepartureTime, d -> d.getVehicleId().toString())
			.containsExactly(org.assertj.core.groups.Tuple.tuple(6 * 3600 + 600.0, "bus_L_r_1"),
				org.assertj.core.groups.Tuple.tuple(6 * 3600 + 1200.0, "bus_L_r_2"));

		assertThat(network.getLinks().get(Id.createLinkId("r10")).getAllowedModes()).containsExactlyInAnyOrder("car", "bus", "pt");
		assertThat(result.newStopOffsetSeconds()).isEqualTo(80);
		assertThat(result.extensionLengthMeters()).isEqualTo(100);
		assertThat(result.linksOpenedToBus()).isEqualTo(1);
		assertThat(TransitScheduleValidator.validateAll(schedule, network).getErrors()).isEmpty();
	}

	@Test
	void failsWhenAppliedTwice() {
		ExtendRouteToTerminal.apply(network, schedule, extension);

		assertThatThrownBy(() -> ExtendRouteToTerminal.apply(network, schedule, extension))
			.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("ends at stop P_r");
	}

	@Test
	void failsWhenTheExtensionDoesNotEndOnTheReverseOfThePartnersLink() {
		Node n1 = network.getNodes().get(Id.createNodeId("n1"));
		Node elsewhere = network.getFactory().createNode(Id.createNodeId("x"), new Coord(100, 100));
		network.addNode(elsewhere);
		addLink(network.getFactory(), "r1x", n1, elsewhere, Set.of("car"));
		ExtendRouteToTerminal.Extension wrong = new ExtendRouteToTerminal.Extension(extension.lineId(), extension.routeId(),
			extension.lastStopId(), extension.partnerStopId(), extension.newStopId(), List.of(Id.createLinkId("r1x")));

		assertThatThrownBy(() -> ExtendRouteToTerminal.apply(network, schedule, wrong))
			.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("reverse of f01");
		assertThat(route().getStops()).hasSize(2);
	}

	@Test
	void failsWhenTheExtensionIsNotContiguous() {
		ExtendRouteToTerminal.Extension gap = new ExtendRouteToTerminal.Extension(extension.lineId(), extension.routeId(),
			extension.lastStopId(), extension.partnerStopId(), extension.newStopId(), List.of(Id.createLinkId("r32")));

		assertThatThrownBy(() -> ExtendRouteToTerminal.apply(network, schedule, gap))
			.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("does not start where");
	}

	@Test
	void failsWhenTheOffsetsDoNotFollowTheScheduleSpeed() {
		TransitLine line = schedule.getTransitLines().get(extension.lineId());
		line.removeRoute(route());
		line.addRoute(backwardRoute(75));

		assertThatThrownBy(() -> ExtendRouteToTerminal.apply(network, schedule, extension))
			.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("schedule speed");
		assertThat(network.getLinks().get(Id.createLinkId("r10")).getAllowedModes()).containsExactly("car");
	}

	private TransitRoute route() {
		return schedule.getTransitLines().get(extension.lineId()).getRoutes().get(extension.routeId());
	}

	private void addLink(NetworkFactory nf, String id, Node from, Node to, Set<String> modes) {
		Link link = nf.createLink(Id.createLinkId(id), from, to);
		link.setLength(100);
		link.setFreespeed(12);
		link.setCapacity(1000);
		link.setNumberOfLanes(1);
		link.setAllowedModes(modes);
		network.addLink(link);
	}

	private TransitStopFacility facility(TransitScheduleFactory sf, String id, Coord coord, String linkId) {
		TransitStopFacility f = sf.createTransitStopFacility(Id.create(id, TransitStopFacility.class), coord, false);
		f.setLinkId(Id.createLinkId(linkId));
		f.setName("stopOn" + id);
		schedule.addStopFacility(f);
		return f;
	}
}
