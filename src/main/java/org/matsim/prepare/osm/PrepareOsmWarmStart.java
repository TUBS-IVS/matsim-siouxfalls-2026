package org.matsim.prepare.osm;

import org.matsim.api.core.v01.population.Population;
import org.matsim.core.population.PopulationUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Writes the S3 warm-start plans ({@link OsmWarmStartPlans}) from the plans of a finished run, with a
 * provenance file next to them.
 *
 * <p>Run: {@code java -Xmx12g -cp target/matsim-siouxfalls-2026-VERSION-runner.jar org.matsim.prepare.osm.PrepareOsmWarmStart
 * --in <output_plans.xml.gz> --out <plans.xml.gz>}.
 */
public final class PrepareOsmWarmStart {

    record Options(Path in, Path out) {

        static final String USAGE = "Usage: --in <plans.xml.gz> --out <plans.xml.gz>";

        static Options parse(String[] args) {
            if (args.length != 4 || !"--in".equals(args[0]) || !"--out".equals(args[2])) {
                throw new IllegalArgumentException(USAGE);
            }
            Path out = Path.of(args[3]);
            if (!out.getFileName().toString().endsWith(".xml.gz")) {
                throw new IllegalArgumentException("The output must be a gzipped plans file (*.xml.gz), was: " + out);
            }
            return new Options(Path.of(args[1]), out);
        }
    }

    private PrepareOsmWarmStart() {
    }

    public static void main(String[] args) {
        Options options = Options.parse(args);
        if (!Files.isRegularFile(options.in())) {
            throw new IllegalStateException("Plans not found: " + options.in().toAbsolutePath());
        }
        try {
            if (Files.exists(options.out()) && Files.isSameFile(options.in(), options.out())) {
                throw new IllegalArgumentException("Warm-start output must differ from the input plans: " + options.in());
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Could not compare input and output paths", e);
        }
        Population population = PopulationUtils.readPopulation(options.in().toString());
        OsmWarmStartPlans.Summary summary = OsmWarmStartPlans.prepare(population);
        OsmWarmStartPlans.Leftovers leftovers = OsmWarmStartPlans.leftovers(population);
        if (!leftovers.isEmpty()) {
            throw new IllegalStateException("The prepared plans still refer to the input network: " + leftovers);
        }

        try {
            Path parent = options.out().toAbsolutePath().getParent();
            Files.createDirectories(parent);
            PopulationUtils.writePopulation(population, options.out().toString());
            long trips = summary.tripsByRoutingMode().values().stream().mapToLong(Long::longValue).sum();
            Provenance provenance = new Provenance()
                    .put("generator", PrepareOsmWarmStart.class.getName())
                    .put("input", slash(options.in())).put("input_sha256", Sha256.ofFile(options.in()))
                    .put("rule", "selected plan only; each trip collapsed to one leg of its routing mode; "
                            + "no routes, no activity links, no score")
                    .put("crs", "EPSG:26914 (coordinates of the input plans, unchanged)")
                    .put("persons", summary.persons())
                    .put("unselected_plans_removed", summary.unselectedPlansRemoved())
                    .put("trips", trips)
                    .put("trips_by_routing_mode", summary.tripsByRoutingMode().entrySet().stream()
                            .map(e -> e.getKey() + ":" + e.getValue()).collect(Collectors.joining(",")))
                    .put("trip_shares_by_routing_mode", summary.tripsByRoutingMode().entrySet().stream()
                            .map(e -> e.getKey() + ":" + String.format(Locale.ROOT, "%.4f", (double) e.getValue() / trips))
                            .collect(Collectors.joining(",")))
                    .put("remaining_routes", leftovers.routes())
                    .put("remaining_activity_links", leftovers.activityLinks())
                    .put("remaining_stage_activities", leftovers.stageActivities())
                    .put("output", slash(options.out())).put("output_sha256", Sha256.ofFile(options.out()));
            Files.writeString(provenanceFile(options.out()), provenance.toText());
            System.out.print(provenance.toText());
        } catch (IOException e) {
            throw new UncheckedIOException("Could not write " + options.out().toAbsolutePath(), e);
        }
    }

    /** {@code <name>.provenance.txt} next to {@code <name>.xml.gz}. */
    static Path provenanceFile(Path plansFile) {
        String name = plansFile.getFileName().toString();
        return plansFile.resolveSibling(name.substring(0, name.length() - ".xml.gz".length()) + ".provenance.txt");
    }

    private static String slash(Path p) {
        return p.toString().replace('\\', '/');
    }
}
