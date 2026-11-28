package org.matsim.prepare.osm;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PrepareOsmWarmStartTest {

    @Test
    void inputAndOutputAreParsed() {
        PrepareOsmWarmStart.Options o = PrepareOsmWarmStart.Options.parse(
                new String[]{"--in", "runs/011/011.output_plans.xml.gz", "--out", "warm/plans.xml.gz"});
        assertEquals(Path.of("runs/011/011.output_plans.xml.gz"), o.in());
        assertEquals(Path.of("warm/plans.xml.gz"), o.out());
    }

    @Test
    void anAliasOfTheInputIsRejectedBeforeReadingOrWritingPlans(@TempDir Path dir) throws IOException {
        Path input = Files.writeString(dir.resolve("input.xml.gz"), "original plans");
        Path alias = dir.resolve(".").resolve(input.getFileName());
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> PrepareOsmWarmStart.main(new String[]{"--in", input.toString(), "--out", alias.toString()}));
        assertEquals("Warm-start output must differ from the input plans: " + input, error.getMessage());
        assertEquals("original plans", Files.readString(input));
    }

    @Test
    void theProvenanceLiesNextToTheOutput() {
        assertEquals(Path.of("warm", "plans.provenance.txt"),
                PrepareOsmWarmStart.provenanceFile(Path.of("warm", "plans.xml.gz")));
    }

    @Test
    void missingArgumentsAreRejectedWithTheUsage() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> PrepareOsmWarmStart.Options.parse(new String[]{"--in", "a.xml.gz"}));
        assertEquals(PrepareOsmWarmStart.Options.USAGE, e.getMessage());
    }

    @Test
    void anOutputThatIsNoGzippedXmlIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> PrepareOsmWarmStart.Options.parse(new String[]{"--in", "a.xml.gz", "--out", "b.txt"}));
    }
}
