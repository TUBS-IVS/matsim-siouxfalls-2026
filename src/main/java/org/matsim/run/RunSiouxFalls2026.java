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

package org.matsim.run;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import ch.sbb.matsim.config.SwissRailRaptorConfigGroup;
import org.apache.commons.rng.simple.RandomSource;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Population;
import org.matsim.application.MATSimApplication;
import org.matsim.contrib.vsp.pt.fare.PtFareConfigGroup;
import org.matsim.contrib.vsp.pt.fare.PtFareModule;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigGroup;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.Controler;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.vehicles.VehicleCapacity;
import org.matsim.vehicles.VehicleType;
import picocli.CommandLine;

/**
 * Runs the Sioux Falls 2026 base scenario of {@code scenarios/siouxfalls-2026}.
 *
 * <pre>
 * java -jar matsim-siouxfalls-2026-*-runner.jar run --config scenarios/siouxfalls-2026/config.xml --output output/run1 --iterations 500
 * </pre>
 *
 * {@link MATSimApplication} provides {@code run}, {@code --config}, {@code --output}, {@code --runId}, {@code --iterations},
 * {@code --yaml} (a config update in yaml, e.g. the mode constants of a calibration run) and {@code --config:<module>.<param>=<value>}.
 * This class adds {@code --sample} and {@code --plans} and installs the pt fare of the config ({@link PtFareModule}).
 *
 * <p>Order: config file, then {@code --plans} and {@code --sample} ({@link #prepareConfig}), then {@code --yaml}, then the
 * {@code --config:} overrides, then {@code --iterations}, {@code --output} and {@code --runId}.
 *
 * <p>Checks, so that nothing is silently ignored or shadowed: an argument that is neither an option nor a {@code --config:} override
 * fails; a {@code --config:} override of {@code controller.lastIteration}, {@code controller.outputDirectory} or
 * {@code controller.runId} fails if {@code --iterations}, {@code --output} or {@code --runId} is given too (they would win over it);
 * a config module that MATSim does not know (from {@code --yaml}, for example a misspelt module name) fails. A failure gives a
 * non-zero exit code.
 */
@CommandLine.Command(name = "RunSiouxFalls2026", header = ":: Sioux Falls 2026 ::", version = "2026.3-SNAPSHOT",
	description = {"", "The Sioux Falls 2026 base scenario. Use \"run\" to run it."})
public class RunSiouxFalls2026 extends MATSimApplication {

	/** The config of the scenario, relative to the repository root. */
	public static final String CONFIG = "scenarios/siouxfalls-2026/config.xml";

	/** The smallest sample size of {@code --sample}. */
	public static final double MIN_SAMPLE = 0.001;

	private static final Logger LOG = LogManager.getLogger(RunSiouxFalls2026.class);

	@CommandLine.Option(names = "--sample", description = "Run a population sample f in [" + MIN_SAMPLE + ", 1]: keeps each person with a"
		+ " keyed draw on global.randomSeed, sets the flow and storage capacity factors to f, scales seats and standing room of the"
		+ " transit vehicle types by f (rounded, at least 1) and, below 1, switches swissRailRaptor.useCapacityConstraints off"
		+ " (a --config: override is applied afterwards). Default: the whole population.")
	private Double sample;

	@CommandLine.Option(names = "--plans", description = "Input plans file, replaces plans.inputPlansFile. Relative to the working"
		+ " directory. A --config:plans.inputPlansFile override wins over it.")
	private Path plans;

	/** The parsed command line, for the arguments MATSimApplication leaves unchecked. */
	@CommandLine.Spec
	private CommandLine.Model.CommandSpec spec;

	/** The {@code --config:} parameters that {@code --iterations}, {@code --output} and {@code --runId} set after the overrides. */
	private static final Map<String, String> SHADOWED = Map.of("controller.lastiteration", "--iterations",
		"controller.outputdirectory", "--output", "controller.runid", "--runId");

	public RunSiouxFalls2026() {
		this(null);
	}

	/** For {@link MATSimApplication#prepare} and {@link MATSimApplication#execute} with a ready config. */
	public RunSiouxFalls2026(Config config) {
		super(config);
		// the default of --config; picocli keeps it unless --config is given
		this.configPath = CONFIG;
	}

	/** Runs the command line; {@code run} is added when it is missing. Exits the JVM with a non-zero code on a failure. */
	public static void main(String[] args) {
		MATSimApplication.runWithDefaults(RunSiouxFalls2026.class, args);
	}

	@Override
	protected Config prepareConfig(Config config) {
		if (spec != null && spec.commandLine().getParseResult() != null) {
			checkOverrides(spec.commandLine().getParseResult().unmatched());
		}
		// typed groups: the ptFare module of the file becomes a PtFareConfigGroup; swissRailRaptor is registered so that a
		// --config:swissRailRaptor.* override finds it although the file does not list it
		ConfigUtils.addOrGetModule(config, PtFareConfigGroup.class);
		SwissRailRaptorConfigGroup raptor = ConfigUtils.addOrGetModule(config, SwissRailRaptorConfigGroup.class);

		if (plans != null) {
			config.plans().setInputFile(plans.toAbsolutePath().toString());
		}
		if (sample != null) {
			if (!isValidSample(sample)) {
				throw new IllegalArgumentException("--sample must lie in [" + MIN_SAMPLE + ", 1], but is " + sample);
			}
			config.qsim().setFlowCapFactor(sample);
			config.qsim().setStorageCapFactor(sample);
			if (sample < 1 && raptor.isUseCapacityConstraints()) {
				raptor.setUseCapacityConstraints(false);
				LOG.info("Sample {}: swissRailRaptor.useCapacityConstraints set to false, capacity learning on scaled vehicles is not"
					+ " supported (a --config: override of it is applied afterwards)", sample);
			}
		}
		return config;
	}

	/**
	 * Fails on an argument that is neither an option nor a {@code --config:} override, and on a {@code --config:} override that
	 * {@code --iterations}, {@code --output} or {@code --runId} would replace.
	 */
	void checkOverrides(List<String> unmatched) {
		for (int i = 0; i < unmatched.size(); i++) {
			String arg = unmatched.get(i);
			String key;
			if (arg.startsWith("--config:")) {
				key = arg.substring("--config:".length());
			} else if (arg.startsWith("-c:")) {
				key = arg.substring("-c:".length());
			} else {
				throw new IllegalArgumentException("Unknown argument " + arg + " (see --help)");
			}
			if (key.contains("=")) {
				key = key.substring(0, key.indexOf('='));
			} else {
				i++; // the separate form --config:<module>.<param> <value>
			}
			String normalized = key.toLowerCase(java.util.Locale.ROOT).replaceFirst("^controler\\.", "controller.");
			String option = SHADOWED.get(normalized);
			boolean given = switch (option == null ? "" : option) {
				case "--iterations" -> iterations > -1;
				case "--output" -> output != null;
				case "--runId" -> runId != null;
				default -> false;
			};
			if (given) {
				throw new IllegalArgumentException(arg + " and " + option + " set the same value; " + option
					+ " would win over the override. Give only one of them.");
			}
		}
	}

	/** Checks the config after {@code --yaml} and the {@code --config:} overrides, then loads the scenario. */
	@Override
	protected Scenario createScenario(Config config) {
		checkConfig(config);
		return ScenarioUtils.loadScenario(config);
	}

	/**
	 * Fails if the config holds a module MATSim does not know (a plain {@link ConfigGroup}, which {@code --yaml} creates for an
	 * unknown module name), and logs the mode constants the run uses.
	 */
	static void checkConfig(Config config) {
		Set<String> unknown = new java.util.TreeSet<>();
		for (ConfigGroup module : config.getModules().values()) {
			if (module.getClass() == ConfigGroup.class) {
				unknown.add(module.getName());
			}
		}
		if (!unknown.isEmpty()) {
			throw new IllegalArgumentException("Unknown config modules " + unknown + " (from the config file, --yaml or --config:)");
		}
		Set<String> unknownSets = new java.util.TreeSet<>();
		for (ConfigGroup module : config.getModules().values()) {
			collectPlainParameterSets(module, module.getName(), unknownSets);
		}
		if (!unknownSets.isEmpty()) {
			throw new IllegalArgumentException("Unknown parameter sets " + unknownSets + " (from the config file, --yaml or --config:)");
		}
		Map<String, Double> constants = new TreeMap<>();
		config.scoring().getModes().forEach((mode, params) -> constants.put(mode, params.getConstant()));
		LOG.info("Mode constants of the run: {}", constants);
	}

	/** Collects the parameter sets below {@code group} that are a plain {@link ConfigGroup}: a misspelt type under a module that falls back to it. */
	private static void collectPlainParameterSets(ConfigGroup group, String path, Set<String> unknown) {
		for (Collection<? extends ConfigGroup> sets : group.getParameterSets().values()) {
			for (ConfigGroup set : sets) {
				String setPath = path + "." + set.getName();
				if (set.getClass() == ConfigGroup.class) {
					unknown.add(setPath);
				}
				collectPlainParameterSets(set, setPath, unknown);
			}
		}
	}

	@Override
	protected void prepareScenario(Scenario scenario) {
		if (sample != null) {
			keepSample(scenario.getPopulation(), sample, scenario.getConfig().global().getRandomSeed());
			scaleVehicleTypes(scenario, sample);
		}
	}

	@Override
	protected void prepareControler(Controler controler) {
		controler.addOverridingModule(new PtFareModule());
	}

	/** Whether f lies in [{@value #MIN_SAMPLE}, 1]; false for NaN. */
	static boolean isValidSample(double f) {
		return f >= MIN_SAMPLE && f <= 1;
	}

	/**
	 * Keeps a person if a keyed uniform draw of the seed and the person id is below f, and removes the others. The draw does not
	 * depend on the order of the population or on the other persons, so a sample keeps the same persons in every run with the same
	 * seed. The kept share is f with the usual binomial spread.
	 *
	 * @return the number of persons kept
	 */
	static int keepSample(Population population, double f, long seed) {
		List<Id<Person>> remove = new ArrayList<>();
		for (Id<Person> id : population.getPersons().keySet()) {
			if (uniform(seed, "sample|" + id) >= f) {
				remove.add(id);
			}
		}
		remove.forEach(population::removePerson);
		LOG.info("Sample {}: kept {} persons, removed {}", f, population.getPersons().size(), remove.size());
		return population.getPersons().size();
	}

	/**
	 * The uniform number in [0, 1) of a key text: the FNV-1a 64-bit hash of its UTF-8 bytes, XOR the seed, seeds SplitMix64.
	 * The same draw as the cable car contrib's keyed draws, so a sample here keeps the same persons as there.
	 */
	static double uniform(long seed, String text) {
		long h = 0xcbf29ce484222325L;
		for (byte b : text.getBytes(StandardCharsets.UTF_8)) {
			h ^= (b & 0xffL);
			h *= 0x100000001b3L;
		}
		return RandomSource.SPLIT_MIX_64.create(h ^ seed).nextDouble();
	}

	/** Multiplies seats and standing room of every transit vehicle type by f, rounded and at least 1 (a room of 0 stays 0). */
	static void scaleVehicleTypes(Scenario scenario, double f) {
		for (VehicleType type : scenario.getTransitVehicles().getVehicleTypes().values()) {
			VehicleCapacity capacity = type.getCapacity();
			int seats = scaled(capacity.getSeats(), f);
			int standing = scaled(capacity.getStandingRoom(), f);
			LOG.info("Sample {}: vehicle type {} seats {} -> {}, standing room {} -> {}", f, type.getId(), capacity.getSeats(), seats,
				capacity.getStandingRoom(), standing);
			capacity.setSeats(seats);
			capacity.setStandingRoom(standing);
		}
	}

	private static int scaled(int value, double f) {
		return value == 0 ? 0 : Math.max(1, (int) Math.round(value * f));
	}
}
