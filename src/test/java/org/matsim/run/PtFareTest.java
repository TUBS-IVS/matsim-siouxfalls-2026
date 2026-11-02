package org.matsim.run;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.google.inject.multibindings.Multibinder;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.events.ActivityStartEvent;
import org.matsim.api.core.v01.events.PersonMoneyEvent;
import org.matsim.api.core.v01.events.handler.PersonMoneyEventHandler;
import org.matsim.api.core.v01.population.Person;
import org.matsim.contrib.vsp.pt.fare.ChainedPtFareCalculator;
import org.matsim.contrib.vsp.pt.fare.ChainedPtFareHandler;
import org.matsim.contrib.vsp.pt.fare.DistanceBasedPtFareCalculator;
import org.matsim.contrib.vsp.pt.fare.DistanceBasedPtFareParams;
import org.matsim.contrib.vsp.pt.fare.PtFareCalculator;
import org.matsim.contrib.vsp.pt.fare.PtFareConfigGroup;
import org.matsim.core.api.experimental.events.EventsManager;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.events.EventsUtils;
import org.matsim.pt.PtConstants;

/** The pt fare of the config: 1.50 USD per pt trip, whatever its length and number of transfers, no daily cap. */
class PtFareTest {

	private static Config config() {
		return ConfigUtils.loadConfig(RunSiouxFalls2026.CONFIG, new PtFareConfigGroup());
	}

	@Test
	void theConfigHasOneFlatDistanceClassAndNoDailyCap() {
		PtFareConfigGroup fare = ConfigUtils.addOrGetModule(config(), PtFareConfigGroup.class);

		assertThat(fare.getApplyUpperBound()).isFalse();
		assertThat(fare.getFareZoneBasedPtFareParams()).isEmpty();
		assertThat(fare.getDistanceBasedPtFareParams()).hasSize(1);
		DistanceBasedPtFareParams params = fare.getDistanceBasedPtFareParams().iterator().next();
		assertThat(params.getMinFare()).isEqualTo(1.5);
		assertThat(params.getFareZoneShp()).isNull();
		assertThat(params.getDistanceClassFareParams()).hasSize(1);
		DistanceBasedPtFareParams.DistanceClassLinearFareFunctionParams distanceClass = params.getDistanceClassFareParams().values().iterator().next();
		assertThat(distanceClass.getFareSlope()).isEqualTo(0.0);
		assertThat(distanceClass.getFareIntercept()).isEqualTo(1.5);
		assertThat(distanceClass.getMaxDistance()).isEqualTo(Double.POSITIVE_INFINITY);

		for (double distance : new double[] {0, 300, 5_000, 50_000, 1e7}) {
			assertThat(DistanceBasedPtFareCalculator.computeFare(distance, params.getMinFare(), params.getDistanceClassFareParams()))
				.as("fare at %s m", distance).isEqualTo(1.5);
		}
	}

	/** The handler of the vsp contrib, fed with the activities of two pt trips, the first with two transfers. */
	@Test
	void aPtTripPaysOnceWhateverTheNumberOfTransfers() {
		Config config = config();
		DistanceBasedPtFareParams params = ConfigUtils.addOrGetModule(config, PtFareConfigGroup.class).getDistanceBasedPtFareParams()
			.iterator().next();
		EventsManager events = EventsUtils.createEventsManager();
		List<PersonMoneyEvent> charged = new ArrayList<>();
		events.addHandler((PersonMoneyEventHandler) charged::add);
		events.initProcessing();

		ChainedPtFareHandler handler = Guice.createInjector(new AbstractModule() {
			@Override
			protected void configure() {
				bind(EventsManager.class).toInstance(events);
				Multibinder.newSetBinder(binder(), PtFareCalculator.class).addBinding()
					.toInstance(new DistanceBasedPtFareCalculator(params, config.getContext()));
				bind(ChainedPtFareCalculator.class);
			}
		}).getInstance(ChainedPtFareHandler.class);

		Id<Person> person = Id.createPersonId("p");
		double t = 0;
		handler.handleEvent(activity(t++, person, "home", new Coord(0, 0)));
		// trip 1: board, transfer twice, alight 12 km away
		handler.handleEvent(activity(t++, person, PtConstants.TRANSIT_ACTIVITY_TYPE, new Coord(100, 0)));
		handler.handleEvent(activity(t++, person, PtConstants.TRANSIT_ACTIVITY_TYPE, new Coord(4_000, 0)));
		handler.handleEvent(activity(t++, person, PtConstants.TRANSIT_ACTIVITY_TYPE, new Coord(8_000, 0)));
		handler.handleEvent(activity(t++, person, PtConstants.TRANSIT_ACTIVITY_TYPE, new Coord(12_000, 0)));
		handler.handleEvent(activity(t++, person, "work", new Coord(12_050, 0)));
		// a walk trip: no pt interaction, no fare
		handler.handleEvent(activity(t++, person, "secondary", new Coord(12_300, 0)));
		// trip 2: one pt leg
		handler.handleEvent(activity(t++, person, PtConstants.TRANSIT_ACTIVITY_TYPE, new Coord(12_300, 0)));
		handler.handleEvent(activity(t++, person, PtConstants.TRANSIT_ACTIVITY_TYPE, new Coord(100, 0)));
		handler.handleEvent(activity(t, person, "home", new Coord(0, 0)));
		events.finishProcessing();

		assertThat(charged).hasSize(2);
		assertThat(charged).allSatisfy(e -> {
			assertThat(e.getAmount()).isEqualTo(-1.5);
			assertThat(e.getPurpose()).isEqualTo(PtFareConfigGroup.PT_FARE).isEqualTo("pt fare");
			assertThat(e.getTransactionPartner()).isEqualTo("pt operator");
		});
	}

	private static ActivityStartEvent activity(double time, Id<Person> person, String type, Coord coord) {
		return new ActivityStartEvent(time, person, null, null, type, coord);
	}
}
