package org.matsim.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import ch.sbb.matsim.config.SwissRailRaptorConfigGroup;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.events.PersonMoneyEvent;
import org.matsim.api.core.v01.events.handler.PersonMoneyEventHandler;
import org.matsim.api.core.v01.population.Population;
import org.matsim.application.MATSimApplication;
import org.matsim.contrib.vsp.pt.fare.PtFareConfigGroup;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.controler.Controler;
import org.matsim.core.events.EventsUtils;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.vehicles.VehicleType;
import picocli.CommandLine;

class RunSiouxFalls2026Test {

	private static final String BUS = "Bus MAN NL323F";

	@TempDir
	static Path tmp;

	/** A plans file without persons, so that a test loads the network and the schedule only. */
	private static Path noPersons;

	/** The mode constants of a calibration run, in the yaml format of the calibration tool. */
	private static Path yaml;

	@BeforeAll
	static void files() throws IOException {
		noPersons = tmp.resolve("no-persons.xml");
		Files.writeString(noPersons, String.join("\n", "<?xml version=\"1.0\" encoding=\"utf-8\"?>",
			"<!DOCTYPE population SYSTEM \"http://www.matsim.org/files/dtd/population_v6.dtd\">", "<population>", "</population>", ""));
		yaml = tmp.resolve("run7.yaml");
		Files.writeString(yaml, String.join("\n",
			"scoring:",
			"  scoringParameters:",
			"  - modeParams:",
			"    - mode: car",
			"      constant: -0.19211930109292855",
			"    - mode: pt",
			"      constant: -0.04074454530231969",
			"    - mode: walk",
			"      constant: 0.0", ""));
	}

	/** The controler the runner would run, built from the config file and the arguments, without running it. */
	private static Controler prepare(String... args) {
		List<String> all = new ArrayList<>(List.of(args));
		all.add("run");
		return MATSimApplication.prepare(RunSiouxFalls2026.class, ConfigUtils.loadConfig(RunSiouxFalls2026.CONFIG), all.toArray(new String[0]));
	}

	@Test
	void theUsageNamesEveryOption() {
		String usage = new CommandLine(new RunSiouxFalls2026()).getUsageMessage();

		assertThat(usage).contains("--config", "--output", "--iterations", "--runId", "--yaml", "--config:", "--sample", "--plans", "run");
	}

	/** The command line of scripts/calibration/calibrate.py. */
	@Test
	void theCalibrationCommandLineIsAccepted() {
		Config config = prepare("--config", RunSiouxFalls2026.CONFIG, "--yaml", yaml.toString(), "--output", tmp.resolve("o").toString(),
			"--runId", "007", "--iterations", "500", "--plans", noPersons.toString(), "--config:global.numberOfThreads=8",
			"--config:qsim.numberOfThreads=1", "--config:swissRailRaptor.useCapacityConstraints=true").getConfig();

		assertThat(config.scoring().getModes().get("car").getConstant()).isEqualTo(-0.19211930109292855);
		assertThat(config.scoring().getModes().get("pt").getConstant()).isEqualTo(-0.04074454530231969);
		assertThat(config.scoring().getModes().get("walk").getConstant()).isEqualTo(0.0);
		assertThat(config.global().getNumberOfThreads()).isEqualTo(8);
		assertThat(config.qsim().getNumberOfThreads()).isEqualTo(1);
		assertThat(ConfigUtils.addOrGetModule(config, SwissRailRaptorConfigGroup.class).isUseCapacityConstraints()).isTrue();
		assertThat(config.getModules().get(PtFareConfigGroup.MODULE_NAME)).isInstanceOf(PtFareConfigGroup.class);
		assertThat(Path.of(config.plans().getInputFile())).isAbsolute().isEqualTo(noPersons.toAbsolutePath());
	}

	@Test
	void aPlansOverrideWinsOverThePlansOption() {
		Path other = noPersons.getParent().resolve("other.xml");
		Config config = prepare("--plans", other.toString(), "--config:plans.inputPlansFile=" + noPersons).getConfig();

		assertThat(config.plans().getInputFile()).isEqualTo(noPersons.toString());
	}

	@Test
	void aSampleSetsTheFactorsScalesTheBusesAndSwitchesCapacityLearningOff() {
		Controler controler = prepare("--plans", noPersons.toString(), "--sample", "0.1");
		Config config = controler.getConfig();
		Scenario plain = ScenarioUtils.loadScenario(withoutPersons(ConfigUtils.loadConfig(RunSiouxFalls2026.CONFIG)));

		assertThat(config.qsim().getFlowCapFactor()).isEqualTo(0.1);
		assertThat(config.qsim().getStorageCapFactor()).isEqualTo(0.1);
		assertThat(ConfigUtils.addOrGetModule(config, SwissRailRaptorConfigGroup.class).isUseCapacityConstraints()).isFalse();
		VehicleType bus = controler.getScenario().getTransitVehicles().getVehicleTypes().get(Id.create(BUS, VehicleType.class));
		VehicleType full = plain.getTransitVehicles().getVehicleTypes().get(Id.create(BUS, VehicleType.class));
		assertThat(bus.getCapacity().getSeats()).isEqualTo((int) Math.round(full.getCapacity().getSeats() * 0.1)).isEqualTo(4);
		assertThat(bus.getCapacity().getStandingRoom()).isEqualTo((int) Math.round(full.getCapacity().getStandingRoom() * 0.1)).isEqualTo(5);
	}

	@Test
	void anExplicitCapacityLearningOverrideStays() {
		Config config = prepare("--plans", noPersons.toString(), "--sample", "0.1", "--config:swissRailRaptor.useCapacityConstraints=true")
			.getConfig();

		assertThat(ConfigUtils.addOrGetModule(config, SwissRailRaptorConfigGroup.class).isUseCapacityConstraints()).isTrue();
	}

	@Test
	void aSampleOutOfRangeIsRejected() {
		for (String bad : List.of("0", "0.0005", "1.5", "-1", "NaN")) {
			assertThatThrownBy(() -> prepare("--plans", noPersons.toString(), "--sample", bad))
				.as("--sample %s", bad).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("--sample");
		}
	}

	@Test
	void theSampleKeepsAboutTheShareOfPersonsAndIsDeterministic() {
		Population first = population();
		Population second = population();
		Set<String> all = ids(first);
		long seed = ConfigUtils.loadConfig(RunSiouxFalls2026.CONFIG).global().getRandomSeed();

		RunSiouxFalls2026.keepSample(first, 0.1, seed);
		RunSiouxFalls2026.keepSample(second, 0.1, seed);

		assertThat(all).hasSize(84_110);
		assertThat(first.getPersons().size()).isBetween(8_411 - 100, 8_411 + 100);
		assertThat(ids(first)).isEqualTo(ids(second)).isSubsetOf(all);
	}

	@Test
	void theDrawIsIndependentOfThePopulationOrder() {
		Population forward = PopulationUtils.createPopulation(ConfigUtils.createConfig());
		Population backward = PopulationUtils.createPopulation(ConfigUtils.createConfig());
		for (int i = 0; i < 2_000; i++) {
			forward.addPerson(forward.getFactory().createPerson(Id.createPersonId("p" + i)));
			backward.addPerson(backward.getFactory().createPerson(Id.createPersonId("p" + (1_999 - i))));
		}
		RunSiouxFalls2026.keepSample(forward, 0.25, 4711L);
		RunSiouxFalls2026.keepSample(backward, 0.25, 4711L);

		assertThat(forward.getPersons().keySet()).isEqualTo(backward.getPersons().keySet());
		assertThat(forward.getPersons().size()).isBetween(400, 600);
	}

	/** The whole command line of a calibration run, at a 1 % sample for one iteration: the pt fare is charged. */
	@Test
	void aShortRunChargesThePtFare() throws IOException {
		Path output = tmp.resolve("run");
		MATSimApplication.execute(RunSiouxFalls2026.class, "run", "--config", RunSiouxFalls2026.CONFIG, "--yaml", yaml.toString(),
			"--output", output.toString(), "--runId", "t1", "--iterations", "0", "--sample", "0.01",
			"--config:global.numberOfThreads=2", "--config:qsim.numberOfThreads=1");

		Config written = ConfigUtils.loadConfig(output.resolve("t1.output_config.xml").toString());
		assertThat(written.scoring().getModes().get("car").getConstant()).isEqualTo(-0.19211930109292855);
		assertThat(written.qsim().getFlowCapFactor()).isEqualTo(0.01);
		assertThat(written.controller().getLastIteration()).isZero();

		List<PersonMoneyEvent> fares = new ArrayList<>();
		var events = EventsUtils.createEventsManager();
		events.addHandler((PersonMoneyEventHandler) e -> {
			if (e.getPurpose().equals(PtFareConfigGroup.PT_FARE)) {
				fares.add(e);
			}
		});
		EventsUtils.readEvents(events, output.resolve("t1.output_events.xml.gz").toString());
		assertThat(fares).isNotEmpty().allSatisfy(e -> assertThat(e.getAmount()).isEqualTo(-1.5));
	}

	private static Config withoutPersons(Config config) {
		config.plans().setInputFile(noPersons.toString());
		return config;
	}

	private static Population population() {
		Config config = ConfigUtils.loadConfig(RunSiouxFalls2026.CONFIG);
		Scenario scenario = ScenarioUtils.createScenario(config);
		PopulationUtils.readPopulation(scenario.getPopulation(),
			config.plans().getInputFileURL(config.getContext()).toString());
		return scenario.getPopulation();
	}

	private static Set<String> ids(Population population) {
		return population.getPersons().keySet().stream().map(Object::toString).collect(Collectors.toSet());
	}
}
