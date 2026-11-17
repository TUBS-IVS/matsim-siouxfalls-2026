package org.matsim.run;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.ScoringConfigGroup;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.core.utils.geometry.CoordUtils;
import org.matsim.pt.config.TransitConfigGroup.TransitRoutingAlgorithmType;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
import org.matsim.pt.transitSchedule.api.TransitRouteStop;
import org.matsim.vehicles.Vehicle;

/** The inputs of {@code scenarios/siouxfalls-2026} and the settings PROVENANCE.md names. */
class SiouxFallsInputsTest {

	@Test
	void theScheduleHasOneVehiclePerDeparture() {
		Config config = ConfigUtils.loadConfig(RunSiouxFalls2026.CONFIG);
		config.plans().setInputFile(null);
		Scenario scenario = ScenarioUtils.loadScenario(config);

		int routes = 0;
		int departures = 0;
		Set<Id<Vehicle>> vehicleIds = new HashSet<>();
		for (TransitLine line : scenario.getTransitSchedule().getTransitLines().values()) {
			for (TransitRoute route : line.getRoutes().values()) {
				routes++;
				for (Departure departure : route.getDepartures().values()) {
					departures++;
					vehicleIds.add(departure.getVehicleId());
				}
			}
		}

		assertThat(routes).isEqualTo(10);
		assertThat(departures).isEqualTo(2040);
		assertThat(vehicleIds).hasSize(departures);
		assertThat(vehicleIds).allSatisfy(id -> assertThat(scenario.getTransitVehicles().getVehicles()).containsKey(id));
		// 133 of the generator plus 65_1_r of the Line 2 south terminal edit (PROVENANCE.md)
		assertThat(scenario.getTransitSchedule().getFacilities()).hasSize(134);
	}

	/**
	 * Largest distance between the last stop of one direction of a line and the first stop of the other direction. ASSUMPTION: 25 m,
	 * just above the largest such distance of the terminals that were never edited (20 m, Line3 33_4 / 36_1): the two stops of a
	 * terminal are one place on the two sides of the road.
	 */
	private static final double TERMINAL_PAIR_MAX_DISTANCE_METERS = 25.0;

	@Test
	void everyLineEndsWhereItsReverseLineStarts() {
		Config config = ConfigUtils.loadConfig(RunSiouxFalls2026.CONFIG);
		config.plans().setInputFile(null);
		Scenario scenario = ScenarioUtils.loadScenario(config);
		Map<Id<TransitLine>, TransitLine> lines = scenario.getTransitSchedule().getTransitLines();

		int pairs = 0;
		for (TransitLine line : lines.values()) {
			TransitLine reverse = lines.get(Id.create(line.getId() + "_r", TransitLine.class));
			if (reverse == null) {
				continue;
			}
			pairs++;
			List<TransitRouteStop> forward = onlyRoute(line).getStops();
			List<TransitRouteStop> backward = onlyRoute(reverse).getStops();
			assertThat(distanceMeters(forward.getLast(), backward.getFirst()))
				.as("%s ends at %s, %s starts at %s", line.getId(), forward.getLast().getStopFacility().getId(), reverse.getId(),
					backward.getFirst().getStopFacility().getId())
				.isLessThanOrEqualTo(TERMINAL_PAIR_MAX_DISTANCE_METERS);
			assertThat(distanceMeters(backward.getLast(), forward.getFirst()))
				.as("%s ends at %s, %s starts at %s", reverse.getId(), backward.getLast().getStopFacility().getId(), line.getId(),
					forward.getFirst().getStopFacility().getId())
				.isLessThanOrEqualTo(TERMINAL_PAIR_MAX_DISTANCE_METERS);
		}
		assertThat(pairs).isEqualTo(5);
	}

	private static TransitRoute onlyRoute(TransitLine line) {
		assertThat(line.getRoutes()).as("routes of %s", line.getId()).hasSize(1);
		return line.getRoutes().values().iterator().next();
	}

	private static double distanceMeters(TransitRouteStop a, TransitRouteStop b) {
		return CoordUtils.calcEuclideanDistance(a.getStopFacility().getCoord(), b.getStopFacility().getCoord());
	}

	@Test
	void thePricesConstantsAndCapacitiesAreThoseOfProvenance() {
		Config config = ConfigUtils.loadConfig(RunSiouxFalls2026.CONFIG);
		ScoringConfigGroup scoring = config.scoring();

		assertThat(scoring.getModes().get("car").getMonetaryDistanceRate()).isEqualTo(-0.00015);
		assertThat(scoring.getModes().get("pt").getMonetaryDistanceRate()).isEqualTo(0.0);
		assertThat(scoring.getModes().get("car").getConstant()).isEqualTo(-0.22240436289719825);
		assertThat(scoring.getModes().get("pt").getConstant()).isEqualTo(0.05097606377624597);
		assertThat(scoring.getModes().get("walk").getConstant()).isEqualTo(0.0);
		assertThat(scoring.getMarginalUtilityOfMoney()).isEqualTo(0.062);

		assertThat(config.qsim().getFlowCapFactor()).isEqualTo(1.0);
		assertThat(config.qsim().getStorageCapFactor()).isEqualTo(1.0);
		assertThat(config.qsim().getNumberOfThreads()).isEqualTo(1);
		assertThat(config.transit().getRoutingAlgorithmType()).isEqualTo(TransitRoutingAlgorithmType.SwissRailRaptor);
	}

	@Test
	void theBaseHasNoCableCar() {
		Config config = ConfigUtils.loadConfig(RunSiouxFalls2026.CONFIG);

		assertThat(config.getModules()).doesNotContainKey("cablecar").containsKey("ptFare");
	}
}
