package org.matsim.run;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.config.groups.ScoringConfigGroup;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.pt.config.TransitConfigGroup.TransitRoutingAlgorithmType;
import org.matsim.pt.transitSchedule.api.Departure;
import org.matsim.pt.transitSchedule.api.TransitLine;
import org.matsim.pt.transitSchedule.api.TransitRoute;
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
