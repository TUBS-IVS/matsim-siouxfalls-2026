/* *********************************************************************** *
 * project: org.matsim.*
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 * copyright       : (C) 2026 by the members listed in the COPYING,        *
 *                   LICENSE and WARRANTY file.                            *
 * email           : info at matsim dot org                                *
 *                                                                         *
 * *********************************************************************** *
 *                                                                         *
 *   This program is free software; you can redistribute it and/or modify  *
 *   it under the terms of the GNU General Public License as published by  *
 *   the Free Software Foundation; either version 2 of the License, or     *
 *   (at your option) any later version.                                   *
 *   See also COPYING, LICENSE and WARRANTY file                           *
 *                                                                         *
 * *********************************************************************** */

package org.matsim.prepare;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.network.io.MatsimNetworkReader;
import org.matsim.core.network.io.NetworkWriter;
import org.matsim.core.population.routes.NetworkRoute;
import org.matsim.core.population.routes.RouteUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleFactory;
import org.matsim.pt.transitSchedule.api.TransitScheduleReader;
import org.matsim.pt.transitSchedule.api.TransitScheduleWriter;
import org.matsim.pt.transitSchedule.api.TransitStopFacility;
import org.matsim.pt.utils.TransitScheduleValidator;
import org.matsim.utils.objectattributes.attributable.AttributesUtils;

/**
 * Extends a transit route that ends short of the first stop of its reverse route, so that both directions of the line share one
 * terminal: the route drives on over the given links to a new stop at the coordinate of the reverse route's first stop (the partner),
 * on the link opposite the partner's link. The departures and the offsets of the existing stops stay as they are; the new stop gets
 * the offset of the generator's rule (first stop's offset plus path distance at the schedule speed, rounded to whole seconds, a stop
 * being served at the end of its link). The links of the extension get the modes {@code bus} and {@code pt}, as the generator gave them
 * to every link a bus uses.
 *
 * <p>Everything is checked before anything is changed: the route must end at the expected stop (so a second run fails), every existing
 * offset must follow the generator's rule, the links must be contiguous from the end of the route and end on the reverse of the
 * partner's link, and the new stop id must be free.
 *
 * <pre>
 * java -cp target/matsim-siouxfalls-2026-*-runner.jar org.matsim.prepare.ExtendRouteToTerminal \
 *   &lt;network in&gt; &lt;schedule in&gt; &lt;network out&gt; &lt;schedule out&gt;
 * </pre>
 *
 * The command applies {@link #LINE2_SOUTH}. See {@code scenarios/siouxfalls-2026/PROVENANCE.md}.
 */
public final class ExtendRouteToTerminal {

	private static final Logger log = LogManager.getLogger(ExtendRouteToTerminal.class);

	/**
	 * The schedule speed of the generator that built the timetable (matsim-siouxfalls-ptopt, {@code TimetableOffsets
	 * .SCHEDULE_SPEED_METERS_PER_SECOND}): 600 m per minute, after Chakirov &amp; Fourie (2014), who placed the stops 600 m apart and gave
	 * one minute per stop.
	 */
	static final double SCHEDULE_SPEED_METERS_PER_SECOND = 600.0 / 60.0;

	/** The modes the generator added to every link a bus uses (matsim-siouxfalls-ptopt, {@code BusNetworkBuilder.BUS_MODES}). */
	static final Set<String> BUS_MODES = Set.of("bus", "pt");

	/**
	 * One route extension.
	 *
	 * @param lineId           the line of the route
	 * @param routeId          the route to extend; it keeps its id
	 * @param lastStopId       the stop the route ends at before the extension
	 * @param partnerStopId    the first stop of the reverse route, where the new stop is placed
	 * @param newStopId        the id of the new stop facility
	 * @param extensionLinkIds the links driven after the route's last link; the last one is the reverse of the partner's link
	 */
	public record Extension(Id<TransitLine> lineId, Id<TransitRoute> routeId, Id<TransitStopFacility> lastStopId,
							Id<TransitStopFacility> partnerStopId, Id<TransitStopFacility> newStopId, List<Id<Link>> extensionLinkIds) {
		public Extension {
			extensionLinkIds = List.copyOf(extensionLinkIds);
		}
	}

	/**
	 * Line2_r ended at 69_2, 334 m north of 65_1, where Line2 starts. The links are the shortest path from the end of 69_2's link
	 * southwards on the same primary road (the carriageway opposite Line2's first links) to the reverse of 65_1's link, 306.9 m.
	 */
	public static final Extension LINE2_SOUTH = new Extension(Id.create("Line2_r", TransitLine.class),
		Id.create("2_1to69_2", TransitRoute.class), Id.create("69_2", TransitStopFacility.class),
		Id.create("65_1", TransitStopFacility.class), Id.create("65_1_r", TransitStopFacility.class),
		List.of(Id.createLinkId("13895413020000r"), Id.createLinkId("13881984340003r"), Id.createLinkId("13881984340002r"),
			Id.createLinkId("13881984340000r"), Id.createLinkId("13884953820000r"), Id.createLinkId("13884953830000r"),
			Id.createLinkId("13884953810000r"), Id.createLinkId("13885082090002r")));

	/**
	 * What {@link #apply} changed.
	 *
	 * @param newStopOffsetSeconds  arrival and departure offset of the new stop
	 * @param extensionLengthMeters length of the extension links
	 * @param linksOpenedToBus      extension links that did not allow {@code bus} or {@code pt} before
	 */
	public record Result(double newStopOffsetSeconds, double extensionLengthMeters, int linksOpenedToBus) {
	}

	private ExtendRouteToTerminal() {
	}

	public static void main(String[] args) {
		if (args.length != 4) {
			throw new IllegalArgumentException("Usage: ExtendRouteToTerminal <network in> <schedule in> <network out> <schedule out>, got "
				+ args.length + " arguments");
		}
		Scenario scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
		new MatsimNetworkReader(scenario.getNetwork()).readFile(args[0]);
		new TransitScheduleReader(scenario).readFile(args[1]);

		Result result = apply(scenario.getNetwork(), scenario.getTransitSchedule(), LINE2_SOUTH);
		log.info("Extended route {} of line {} by {} m to the new stop {} (offset {} s); links opened to bus and pt: {}",
			LINE2_SOUTH.routeId(), LINE2_SOUTH.lineId(), result.extensionLengthMeters(), LINE2_SOUTH.newStopId(),
			result.newStopOffsetSeconds(), result.linksOpenedToBus());

		TransitScheduleValidator.ValidationResult validation = TransitScheduleValidator.validateAll(scenario.getTransitSchedule(),
			scenario.getNetwork());
		if (!validation.getErrors().isEmpty()) {
			throw new IllegalStateException("The extended schedule does not validate: " + validation.getErrors());
		}
		log.info("TransitScheduleValidator: no errors, {} warnings", validation.getWarnings().size());

		new NetworkWriter(scenario.getNetwork()).write(args[2]);
		new TransitScheduleWriter(scenario.getTransitSchedule()).writeFile(args[3]);
	}

	/**
	 * Applies the extension to the network and the schedule.
	 *
	 * @throws IllegalArgumentException if a check fails; nothing is changed then
	 */
	public static Result apply(Network network, TransitSchedule schedule, Extension extension) {
		TransitLine line = schedule.getTransitLines().get(extension.lineId());
		if (line == null) {
			throw new IllegalArgumentException("The schedule has no line " + extension.lineId());
		}
		TransitRoute route = line.getRoutes().get(extension.routeId());
		if (route == null) {
			throw new IllegalArgumentException("Line " + extension.lineId() + " has no route " + extension.routeId());
		}
		List<TransitRouteStop> stops = route.getStops();
		TransitRouteStop last = stops.getLast();
		if (!last.getStopFacility().getId().equals(extension.lastStopId())) {
			throw new IllegalArgumentException("Route " + route.getId() + " ends at stop " + last.getStopFacility().getId()
				+ ", expected " + extension.lastStopId() + ": the extension was applied already or the input changed");
		}
		if (schedule.getFacilities().containsKey(extension.newStopId())) {
			throw new IllegalArgumentException("The stop id " + extension.newStopId() + " is taken");
		}
		TransitStopFacility partner = schedule.getFacilities().get(extension.partnerStopId());
		if (partner == null) {
			throw new IllegalArgumentException("The schedule has no stop " + extension.partnerStopId());
		}
		Link partnerLink = requireLink(network, partner.getLinkId());

		List<Id<Link>> routeLinkIds = new ArrayList<>();
		routeLinkIds.add(route.getRoute().getStartLinkId());
		routeLinkIds.addAll(route.getRoute().getLinkIds());
		routeLinkIds.add(route.getRoute().getEndLinkId());
		if (!last.getStopFacility().getLinkId().equals(route.getRoute().getEndLinkId())) {
			throw new IllegalArgumentException("The last stop " + last.getStopFacility().getId() + " is on link "
				+ last.getStopFacility().getLinkId() + ", not on the route's last link " + route.getRoute().getEndLinkId());
		}
		double[] distancesMeters = distancesFromFirstStopMeters(network, routeLinkIds, stops);
		double firstOffsetSeconds = stops.getFirst().getDepartureOffset().seconds();
		for (int k = 0; k < stops.size(); k++) {
			double expected = offsetSeconds(firstOffsetSeconds, distancesMeters[k]);
			TransitRouteStop stop = stops.get(k);
			if (stop.getArrivalOffset().seconds() != expected || stop.getDepartureOffset().seconds() != expected) {
				throw new IllegalArgumentException("Stop " + stop.getStopFacility().getId() + " of route " + route.getId() + " has the offsets "
					+ stop.getArrivalOffset().seconds() + " / " + stop.getDepartureOffset().seconds() + " s, the schedule speed of "
					+ SCHEDULE_SPEED_METERS_PER_SECOND + " m/s gives " + expected + " s: the timetable was not built by the rule this tool"
					+ " continues");
			}
		}

		if (extension.extensionLinkIds().isEmpty()) {
			throw new IllegalArgumentException("The extension has no links");
		}
		List<Link> extensionLinks = extension.extensionLinkIds().stream().map(id -> requireLink(network, id)).toList();
		Link previous = requireLink(network, route.getRoute().getEndLinkId());
		for (Link link : extensionLinks) {
			if (!link.getFromNode().equals(previous.getToNode())) {
				throw new IllegalArgumentException("Extension link " + link.getId() + " does not start where " + previous.getId() + " ends");
			}
			previous = link;
		}
		Link terminalLink = extensionLinks.getLast();
		if (!terminalLink.getFromNode().equals(partnerLink.getToNode()) || !terminalLink.getToNode().equals(partnerLink.getFromNode())) {
			throw new IllegalArgumentException("The last extension link " + terminalLink.getId() + " is not the reverse of "
				+ partnerLink.getId() + ", the link of the partner stop " + partner.getId());
		}

		// all checks passed: change the network and the schedule
		double extensionLengthMeters = extensionLinks.stream().mapToDouble(Link::getLength).sum();
		double newOffsetSeconds = offsetSeconds(firstOffsetSeconds, distancesMeters[stops.size() - 1] + extensionLengthMeters);

		TransitScheduleFactory factory = schedule.getFactory();
		TransitStopFacility newStop = factory.createTransitStopFacility(extension.newStopId(), partner.getCoord(), partner.getIsBlockingLane());
		newStop.setLinkId(terminalLink.getId());
		newStop.setName("stopOn" + extension.newStopId());
		schedule.addStopFacility(newStop);

		List<TransitRouteStop> newStops = new ArrayList<>(stops);
		newStops.add(factory.createTransitRouteStopBuilder(newStop).arrivalOffset(newOffsetSeconds).departureOffset(newOffsetSeconds)
			.awaitDepartureTime(last.isAwaitDepartureTime()).build());

		List<Id<Link>> middle = new ArrayList<>(routeLinkIds.subList(1, routeLinkIds.size()));
		middle.addAll(extension.extensionLinkIds().subList(0, extension.extensionLinkIds().size() - 1));
		NetworkRoute newNetworkRoute = RouteUtils.createLinkNetworkRouteImpl(route.getRoute().getStartLinkId(), middle, terminalLink.getId());

		TransitRoute extended = factory.createTransitRoute(route.getId(), newNetworkRoute, newStops, route.getTransportMode());
		extended.setDescription(route.getDescription());
		AttributesUtils.copyAttributesFromTo(route, extended);
		for (Departure departure : route.getDepartures().values()) {
			extended.addDeparture(departure);
		}
		line.removeRoute(route);
		line.addRoute(extended);

		int opened = 0;
		for (Link link : extensionLinks) {
			Set<String> modes = new HashSet<>(link.getAllowedModes());
			if (modes.addAll(BUS_MODES)) {
				link.setAllowedModes(modes);
				opened++;
			}
		}
		return new Result(newOffsetSeconds, extensionLengthMeters, opened);
	}

	/**
	 * The generator's path distance from the first stop to every stop: the lengths of the route links after the first stop's link up to
	 * and including the stop's link (matsim-siouxfalls-ptopt, {@code TimetableOffsets.distancesFromFirstStopMeters}).
	 */
	private static double[] distancesFromFirstStopMeters(Network network, List<Id<Link>> routeLinkIds, List<TransitRouteStop> stops) {
		double[] cumulative = new double[routeLinkIds.size()];
		double sum = 0;
		for (int i = 0; i < routeLinkIds.size(); i++) {
			sum += requireLink(network, routeLinkIds.get(i)).getLength();
			cumulative[i] = sum;
		}
		double[] distances = new double[stops.size()];
		int index = 0;
		int firstIndex = -1;
		for (int k = 0; k < stops.size(); k++) {
			Id<Link> stopLink = stops.get(k).getStopFacility().getLinkId();
			while (index < routeLinkIds.size() && !routeLinkIds.get(index).equals(stopLink)) {
				index++;
			}
			if (index == routeLinkIds.size()) {
				throw new IllegalArgumentException("Stop " + stops.get(k).getStopFacility().getId() + " is on link " + stopLink
					+ ", which the route does not pass after the previous stop");
			}
			if (k == 0) {
				firstIndex = index;
			}
			distances[k] = cumulative[index] - cumulative[firstIndex];
		}
		return distances;
	}

	private static double offsetSeconds(double firstOffsetSeconds, double distanceMeters) {
		return Math.round(firstOffsetSeconds + distanceMeters / SCHEDULE_SPEED_METERS_PER_SECOND);
	}

	private static Link requireLink(Network network, Id<Link> id) {
		Link link = network.getLinks().get(id);
		if (link == null) {
			throw new IllegalArgumentException("The network has no link " + id);
		}
		return link;
	}
}
