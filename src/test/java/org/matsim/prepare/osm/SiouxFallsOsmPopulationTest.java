package org.matsim.prepare.osm;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Population;
import org.matsim.core.population.PopulationUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Acceptance checks on the committed Sioux Falls 2026 population ({@code scenarios/siouxfalls-2026/population.xml.gz}). */
class SiouxFallsOsmPopulationTest {

    private static final Path DIR = Path.of("scenarios", "siouxfalls-2026");

    private static Population population;
    private static Map<String, String> provenance;

    @BeforeAll
    static void load() throws Exception {
        Path file = DIR.resolve(BuildSiouxFallsOsmPopulation.POPULATION_FILE);
        assertTrue(Files.isRegularFile(file), "Missing " + file + " - generate it (Sioux Falls 2026 plan, Task 3)");
        population = PopulationUtils.readPopulation(file.toString());
        provenance = Provenance.parse(Files.readString(DIR.resolve(BuildSiouxFallsOsmPopulation.PROVENANCE_FILE)));
    }

    @Test
    void everyPersonBelongsToThePersonSubpopulation() {
        assertEquals(84_110, population.getPersons().size());
        List<String> others = population.getPersons().values().stream()
                .filter(p -> !BuildSiouxFallsOsmPopulation.SUBPOPULATION.equals(PopulationUtils.getSubpopulation(p)))
                .map(Person::getId).map(Object::toString).limit(5).toList();
        assertTrue(others.isEmpty(), "persons outside the subpopulation, e.g. " + others);
    }

    @Test
    void plansAndOtherAttributesEqualThe2014Population() {
        Population original = PopulationUtils.readPopulation(BuildSiouxFallsOsmPopulation.POPULATION_2014.toString());
        assertEquals(BuildSiouxFallsOsmPopulation.plansFingerprint(original),
                BuildSiouxFallsOsmPopulation.plansFingerprint(population));
    }

    @Test
    void provenanceMatchesTheInputAndTheOutput() {
        assertEquals(Sha256.ofFile(BuildSiouxFallsOsmPopulation.POPULATION_2014), provenance.get("input_sha256"));
        assertEquals(Sha256.ofFile(DIR.resolve(BuildSiouxFallsOsmPopulation.POPULATION_FILE)), provenance.get("output_sha256"));
        assertEquals(String.valueOf(population.getPersons().size()), provenance.get("persons"));
        assertEquals(BuildSiouxFallsOsmPopulation.plansFingerprint(population), provenance.get("plans_fingerprint_sha256"));
    }
}
