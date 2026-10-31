package org.matsim.run;

import org.matsim.api.core.v01.Scenario;
import org.matsim.application.MATSimApplication;
import org.matsim.core.config.Config;

/**
 * {@link RunSiouxFalls2026} without the simulation: it runs a command line through {@link MATSimApplication#execute}, that is the
 * whole setup of {@code MATSimApplication.call()} (config file, {@code prepareConfig}, {@code --yaml}, {@code --config:} overrides,
 * {@code --iterations}, {@code --output}, {@code --runId}, the checks of {@code createScenario}), and stops before the scenario is
 * loaded or, with {@link #scenario}, after {@code prepareScenario}. Public, because MATSimApplication creates it by reflection.
 */
public class RunSiouxFalls2026Probe extends RunSiouxFalls2026 {

	private static Config config;
	private static Scenario scenario;
	private static boolean loadScenario;
	private static String plansFile;

	private static final class Stopped extends RuntimeException {
		Stopped() {
			super("stopped by the probe", null, false, false);
		}
	}

	/** The config the runner would simulate with. */
	static Config config(String... args) {
		run(false, null, args);
		return config;
	}

	/** The scenario after {@code prepareScenario}, with the persons of {@code plans} instead of those of the config. */
	static Scenario scenario(String plans, String... args) {
		run(true, plans, args);
		return scenario;
	}

	private static void run(boolean withScenario, String plans, String... args) {
		config = null;
		scenario = null;
		loadScenario = withScenario;
		plansFile = plans;
		try {
			MATSimApplication.execute(RunSiouxFalls2026Probe.class, args.clone());
			throw new AssertionError("the probe did not stop the run");
		} catch (Stopped expected) {
			// the setup is done
		}
	}

	@Override
	protected Scenario createScenario(Config c) {
		config = c;
		if (!loadScenario) {
			checkConfig(c);
			throw new Stopped();
		}
		if (plansFile != null) {
			c.plans().setInputFile(plansFile);
		}
		return super.createScenario(c);
	}

	@Override
	protected void prepareScenario(Scenario s) {
		super.prepareScenario(s);
		scenario = s;
		throw new Stopped();
	}
}
