package org.matsim.prepare.osm;

import org.matsim.api.core.v01.population.Activity;
import org.matsim.api.core.v01.population.Leg;
import org.matsim.api.core.v01.population.Person;
import org.matsim.api.core.v01.population.Plan;
import org.matsim.api.core.v01.population.PlanElement;
import org.matsim.api.core.v01.population.Population;
import org.matsim.core.population.PopulationUtils;
import org.matsim.core.utils.misc.OptionalTime;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeMap;

/**
 * Generates the Sioux Falls 2026 population: the 2014 initial population with the person attribute
 * {@code subpopulation=person} and nothing else changed (spec SF26-D5), written as
 * {@code population.xml.gz} and a provenance file. The VSP defaults set scoring and replanning for an
 * explicit subpopulation instead of the default one.
 *
 * <p>Run: {@code java -cp target/matsim-siouxfalls-2026-VERSION-runner.jar org.matsim.prepare.osm.BuildSiouxFallsOsmPopulation [--out <dir>]}.
 */
public final class BuildSiouxFallsOsmPopulation {

    public static final String SUBPOPULATION = "person";

    static final Path POPULATION_2014 = Path.of("scenarios", "siouxfalls-2014", "Siouxfalls_population.xml.gz");
    static final String POPULATION_FILE = "population.xml.gz";
    static final String PROVENANCE_FILE = "population.provenance.txt";

    private static final String SUBPOPULATION_ATTRIBUTE = "subpopulation";

    private BuildSiouxFallsOsmPopulation() {
    }

    public static void main(String[] args) {
        Path out = BuildSiouxFallsOsmFacilities.outputDirectory(args);
        if (!Files.isRegularFile(POPULATION_2014)) {
            throw new IllegalStateException("Input not found: " + POPULATION_2014.toAbsolutePath() + " - run scripts/fetch-scenario.ps1");
        }
        Population population = PopulationUtils.readPopulation(POPULATION_2014.toString());
        String before = plansFingerprint(population);
        assignSubpopulation(population);
        String after = plansFingerprint(population);
        if (!before.equals(after)) {
            throw new IllegalStateException("Assigning the subpopulation changed the plans or person attributes");
        }
        try {
            Files.createDirectories(out);
            Path file = out.resolve(POPULATION_FILE);
            PopulationUtils.writePopulation(population, file.toString());
            Provenance provenance = new Provenance()
                    .put("generator", BuildSiouxFallsOsmPopulation.class.getName())
                    .put("input", POPULATION_2014.toString().replace('\\', '/'))
                    .put("input_sha256", Sha256.ofFile(POPULATION_2014))
                    .put("rule", "every person gets subpopulation=" + SUBPOPULATION + "; plans and other attributes unchanged")
                    .put("persons", population.getPersons().size())
                    .put("subpopulation", SUBPOPULATION)
                    .put("plans_fingerprint_sha256", after)
                    .put("output", file.toString().replace('\\', '/'))
                    .put("output_sha256", Sha256.ofFile(file));
            Files.writeString(out.resolve(PROVENANCE_FILE), provenance.toText());
            System.out.print(provenance.toText());
        } catch (IOException e) {
            throw new UncheckedIOException("Could not write to " + out.toAbsolutePath(), e);
        }
    }

    /** Puts every person into {@link #SUBPOPULATION}; a person of another subpopulation is an error. */
    static void assignSubpopulation(Population population) {
        for (Person person : population.getPersons().values()) {
            String existing = PopulationUtils.getSubpopulation(person);
            if (existing != null && !SUBPOPULATION.equals(existing)) {
                throw new IllegalArgumentException("Person " + person.getId() + " already belongs to subpopulation " + existing);
            }
            PopulationUtils.putSubpopulation(person, SUBPOPULATION);
        }
    }

    /**
     * Order-independent hash of every person's attributes (except the subpopulation) and every element of
     * every plan, so the generator and the acceptance test can prove that only the subpopulation changed.
     */
    static String plansFingerprint(Population population) {
        List<String> lines = new ArrayList<>();
        for (Person person : population.getPersons().values()) {
            TreeMap<String, String> attributes = new TreeMap<>();
            person.getAttributes().getAsMap().forEach((k, v) -> {
                if (!SUBPOPULATION_ATTRIBUTE.equals(k)) {
                    attributes.put(k, String.valueOf(v));
                }
            });
            lines.add("P;" + person.getId() + ";" + attributes);
            for (int i = 0; i < person.getPlans().size(); i++) {
                Plan plan = person.getPlans().get(i);
                lines.add("L;" + person.getId() + ";" + i + ";" + (plan == person.getSelectedPlan()) + ";" + plan.getScore() + ";" + plan.getType());
                List<PlanElement> elements = plan.getPlanElements();
                for (int j = 0; j < elements.size(); j++) {
                    lines.add(person.getId() + ";" + i + ";" + j + ";" + element(elements.get(j)));
                }
            }
        }
        Collections.sort(lines);
        return Sha256.ofString(String.join("\n", lines));
    }

    private static String element(PlanElement element) {
        if (element instanceof Activity a) {
            return "A;" + a.getType() + ";" + a.getFacilityId() + ";" + a.getCoord() + ";" + a.getLinkId() + ";"
                    + time(a.getStartTime()) + ";" + time(a.getEndTime()) + ";" + time(a.getMaximumDuration());
        }
        Leg l = (Leg) element;
        return "G;" + l.getMode() + ";" + l.getRoutingMode() + ";" + time(l.getDepartureTime()) + ";"
                + time(l.getTravelTime()) + ";" + (l.getRoute() == null ? "-" : l.getRoute().getRouteDescription());
    }

    private static String time(OptionalTime t) {
        return t.isDefined() ? Double.toString(t.seconds()) : "-";
    }
}
