package org.matsim.prepare;

import java.util.HashSet;
import java.util.Set;

import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.network.io.MatsimNetworkReader;
import org.matsim.core.network.io.NetworkWriter;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.pt.transitSchedule.api.TransitScheduleReader;
import org.matsim.pt.utils.TransitScheduleValidator;

/** Grants bus access to the road links used by the calibrated timetable. */
public final class ApplyHubTimetable {

	private ApplyHubTimetable() {
	}

	public static void main(String[] args) {
		if (args.length != 3) {
			throw new IllegalArgumentException("Usage: ApplyHubTimetable <terminal network> <hub timetable> <output network>");
		}
		Scenario scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
		new MatsimNetworkReader(scenario.getNetwork()).readFile(args[0]);
		new TransitScheduleReader(scenario).readFile(args[1]);
		Set<Id<Link>> used = new HashSet<>();
		for (var line : scenario.getTransitSchedule().getTransitLines().values()) {
			for (var route : line.getRoutes().values()) {
				var path = route.getRoute();
				used.add(path.getStartLinkId());
				used.addAll(path.getLinkIds());
				used.add(path.getEndLinkId());
			}
		}
		for (var id : used) {
			Link link = scenario.getNetwork().getLinks().get(id);
			if (link == null) {
				throw new IllegalArgumentException("Scheduled route uses missing road link " + id);
			}
			Set<String> modes = new HashSet<>(link.getAllowedModes());
			if (modes.addAll(ExtendRouteToTerminal.BUS_MODES)) {
				link.setAllowedModes(modes);
			}
		}
		var validation = TransitScheduleValidator.validateAll(scenario.getTransitSchedule(), scenario.getNetwork());
		if (!validation.getErrors().isEmpty()) {
			throw new IllegalStateException("Invalid hub timetable: " + validation.getErrors());
		}
		new NetworkWriter(scenario.getNetwork()).write(args[2]);
	}
}
