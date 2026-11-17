package org.matsim.run;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import picocli.CommandLine;

/**
 * The version that {@code RunSiouxFalls2026 --version} prints is typed by hand in the {@code @Command} annotation. It must
 * be the version of the pom, so that a run's output names the release (or snapshot) that made it. Each bump edits both.
 */
class RunnerVersionTest {

	@Test
	void theRunnerPrintsThePomVersion() throws IOException {
		String pom = Files.readString(Path.of("pom.xml"));
		// the project's own version: the first <version> after its <artifactId>
		Matcher matcher = Pattern.compile(
			"<artifactId>matsim-siouxfalls-2026</artifactId>\\s*<version>([^<]+)</version>").matcher(pom);
		assertThat(matcher.find()).as("project version in pom.xml").isTrue();

		CommandLine.Command command = RunSiouxFalls2026.class.getAnnotation(CommandLine.Command.class);
		assertThat(command.version()).containsExactly(matcher.group(1));
	}
}
