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

	private static Config config(String... args) {
		return RunSiouxFalls2026Probe.config(args);
	}

	@Test
	void theUsageNamesEveryOption() {
		String usage = new CommandLine(new RunSiouxFalls2026()).getUsageMessage();

		assertThat(usage).contains("--config", "--output", "--iterations", "--runId", "--yaml", "--config:", "--sample", "--plans", "run");
	}

	/** The command line of scripts/calibration/calibrate.py (runner_command, calibration_arguments), with both forms of the plans. */
	@Test
	void theCalibrationCommandLineIsAccepted() {
		Path out = tmp.resolve("runs").resolve("007").toAbsolutePath();
		List<String> command = List.of("run", "--config", RunSiouxFalls2026.CONFIG, "--yaml", yaml.toAbsolutePath().toString(),
			"--output", out.toString(), "--runId", "007", "--iterations", "500", "--config:global.numberOfThreads=8",
			"--config:qsim.numberOfThreads=1", "--config:swissRailRaptor.useCapacityConstraints=true");
		List<String> withPlans = new ArrayList<>(command);
		withPlans.addAll(List.of("--plans", noPersons.toString()));
		List<String> withOverride = new ArrayList<>(command);
		withOverride.add("--config:plans.inputPlansFile=" + noPersons.toAbsolutePath());

		for (List<String> line : List.of(withPlans, withOverride)) {
			Config config = config(line.toArray(new String[0]));

			assertThat(config.scoring().getModes().get("car").getConstant()).as(line.toString()).isEqualTo(-0.19211930109292855);
			assertThat(config.scoring().getModes().get("pt").getConstant()).isEqualTo(-0.04074454530231969);
			assertThat(config.scoring().getModes().get("walk").getConstant()).isEqualTo(0.0);
			assertThat(config.controller().getOutputDirectory()).isEqualTo(out.toString());
			assertThat(config.controller().getRunId()).isEqualTo("007");
			assertThat(config.controller().getLastIteration()).isEqualTo(500);
			assertThat(config.global().getNumberOfThreads()).isEqualTo(8);
			assertThat(config.qsim().getNumberOfThreads()).isEqualTo(1);
			assertThat(ConfigUtils.addOrGetModule(config, SwissRailRaptorConfigGroup.class).isUseCapacityConstraints()).isTrue();
			assertThat(config.getModules().get(PtFareConfigGroup.MODULE_NAME)).isInstanceOf(PtFareConfigGroup.class);
			assertThat(Path.of(config.plans().getInputFile())).isAbsolute().isEqualTo(noPersons.toAbsolutePath());
		}
	}

	@Test
	void aPlansOverrideWinsOverThePlansOption() {
		Path other = noPersons.getParent().resolve("other.xml");
		Config config = config("run", "--plans", other.toString(), "--config:plans.inputPlansFile=" + noPersons);

		assertThat(config.plans().getInputFile()).isEqualTo(noPersons.toString());
	}

	@Test
	void anOverrideThatAnOptionWouldShadowIsRejected() {
		assertThatThrownBy(() -> config("run", "--iterations", "5", "--config:controller.lastIteration=7"))
			.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("--iterations");
		assertThatThrownBy(() -> config("run", "--output", "o", "--config:controler.outputDirectory=p"))
			.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("--output");
		assertThatThrownBy(() -> config("run", "--runId", "a", "--config:controller.runId", "b"))
			.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("--runId");
		// without the option, the override is the value
		assertThat(config("run", "--config:controller.lastIteration=7").controller().getLastIteration()).isEqualTo(7);
	}

	@Test
	void anUnknownArgumentIsRejected() {
		assertThatThrownBy(() -> config("run", "--bogus"))
			.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Unknown argument --bogus");
	}

	@Test
	void aYamlWithAnUnknownKeyIsRejected() throws IOException {
		Path module = tmp.resolve("unknown-module.yaml");
		Files.writeString(module, String.join("\n", "scorring:", "  scoringParameters:", "  - modeParams:", "    - mode: car", "      constant: -0.2", ""));
		Path param = tmp.resolve("unknown-param.yaml");
		Files.writeString(param, String.join("\n", "scoring:", "  scoringParameters:", "  - modeParams:", "    - mode: car", "      konstant: -0.2", ""));

		assertThatThrownBy(() -> config("run", "--yaml", module.toString())).hasMessageContaining("scorring");
		assertThatThrownBy(() -> config("run", "--yaml", param.toString())).hasMessageContaining("konstant");
	}

	@Test
	void aYamlWithAMisspeltParameterSetUnderAPlainModuleIsRejected() throws IOException {
		Path set = tmp.resolve("unknown-set.yaml");
		Files.writeString(set, String.join("\n", "global:", "  modeParamz:", "  - mode: car", ""));

		assertThatThrownBy(() -> config("run", "--yaml", set.toString())).hasMessageContaining("modeParamz");
	}

	/**
	 * A failure is a non-zero exit code of the real {@code main}, run in its own JVM. The class path goes through a java argument
	 * file: on Windows it can be longer than a command line may be.
	 */
	@Test
	void aFailureGivesANonZeroExitCode() throws Exception {
		assertThat(exitCodeOfMain("run", "--output", "must-not-exist", "--sample", "5")).isNotZero();
		assertThat(exitCodeOfMain("run", "--output", "must-not-exist", "--sample", "abc")).isNotZero();
		assertThat(exitCodeOfMain("--bogus")).isNotZero();
		assertThat(exitCodeOfMain("run", "--iterations", "5", "--config:controller.lastIteration=7")).isNotZero();
		assertThat(exitCodeOfMain("--help")).isZero();
		assertThat(Files.exists(Path.of("must-not-exist"))).isFalse();
	}

	private static int exitCodeOfMain(String... args) throws Exception {
		Path argFile = Files.createTempFile(tmp, "classpath", ".args");
		String classPath = System.getProperty("java.class.path").replace('\\', '/');
		Files.writeString(argFile, "-cp \"" + classPath + "\"\n");
		List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
			"@" + argFile, RunSiouxFalls2026.class.getName()));
		command.addAll(List.of(args));
		Path log = Files.createTempFile(tmp, "main", ".log");
		Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
		assertThat(process.waitFor(5, java.util.concurrent.TimeUnit.MINUTES)).as("main finished").isTrue();
		return process.exitValue();
	}

	@Test
	void aSampleSetsTheFactorsScalesTheBusesAndSwitchesCapacityLearningOff() {
		Scenario sampled = RunSiouxFalls2026Probe.scenario(noPersons.toString(), "run", "--sample", "0.1");
		Config config = sampled.getConfig();
		Scenario plain = ScenarioUtils.loadScenario(withoutPersons(ConfigUtils.loadConfig(RunSiouxFalls2026.CONFIG)));

		assertThat(config.qsim().getFlowCapFactor()).isEqualTo(0.1);
		assertThat(config.qsim().getStorageCapFactor()).isEqualTo(0.1);
		// the shipped config has capacity learning on (the calibration setting), so this checks that the sample
		// switches it off, not a default that was never on (Claude review finding on PR #1)
		assertThat(ConfigUtils.addOrGetModule(plain.getConfig(), SwissRailRaptorConfigGroup.class).isUseCapacityConstraints())
			.as("capacity learning in the shipped config").isTrue();
		assertThat(ConfigUtils.addOrGetModule(config, SwissRailRaptorConfigGroup.class).isUseCapacityConstraints()).isFalse();
		VehicleType bus = sampled.getTransitVehicles().getVehicleTypes().get(Id.create(BUS, VehicleType.class));
		VehicleType full = plain.getTransitVehicles().getVehicleTypes().get(Id.create(BUS, VehicleType.class));
		assertThat(bus.getCapacity().getSeats()).isEqualTo((int) Math.round(full.getCapacity().getSeats() * 0.1)).isEqualTo(4);
		assertThat(bus.getCapacity().getStandingRoom()).isEqualTo((int) Math.round(full.getCapacity().getStandingRoom() * 0.1)).isEqualTo(5);
	}

	@Test
	void theFullScenarioRunsWithCapacityLearningLikeTheCalibration() {
		Config config = config("run");

		assertThat(ConfigUtils.addOrGetModule(config, SwissRailRaptorConfigGroup.class).isUseCapacityConstraints()).isTrue();
	}

	@Test
	void anExplicitCapacityLearningOverrideStays() {
		Config config = config("run", "--sample", "0.1", "--config:swissRailRaptor.useCapacityConstraints=true");

		assertThat(ConfigUtils.addOrGetModule(config, SwissRailRaptorConfigGroup.class).isUseCapacityConstraints()).isTrue();
	}

	@Test
	void aSampleOutOfRangeIsRejected() {
		for (String bad : List.of("0", "0.0005", "1.5", "-1", "NaN")) {
			assertThatThrownBy(() -> config("run", "--sample", bad))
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
