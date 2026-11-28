package org.matsim.prepare.osm;

import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.facilities.ActivityFacilities;
import org.matsim.facilities.ActivityFacility;
import org.matsim.facilities.FacilitiesWriter;
import org.matsim.facilities.MatsimFacilitiesReader;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Generates the S3 facilities: the 2014 activity facilities, each attached to the nearest link of the OSM
 * network that allows car and is no motorway or ramp ({@link FacilityLinks}), written as
 * {@code facilities.xml.gz} and a provenance file. Ids, coordinates (EPSG:26914) and activity options stay
 * those of 2014.
 *
 * <p>Run: {@code java -cp target/matsim-siouxfalls-2026-VERSION-runner.jar org.matsim.prepare.osm.BuildSiouxFallsOsmFacilities [--out <dir>]}.
 */
public final class BuildSiouxFallsOsmFacilities {

    static final Path FACILITIES_2014 = Path.of("scenarios", "siouxfalls-2014", "Siouxfalls_facilities.xml.gz");
    static final Path OSM_NETWORK = Path.of("scenarios", "siouxfalls-2026", "network.xml.gz");
    static final Path DEFAULT_OUTPUT_DIRECTORY = OsmBuildOptions.DEFAULT_OUTPUT_DIRECTORY;
    static final String FACILITIES_FILE = "facilities.xml.gz";
    static final String PROVENANCE_FILE = "facilities.provenance.txt";

    private BuildSiouxFallsOsmFacilities() {
    }

    public static void main(String[] args) {
        write(OSM_NETWORK, outputDirectory(args));
    }

    /** Attaches the 2014 facilities to the supplied OSM network. */
    public static void write(Path networkFile, Path out) {
        requireFile(networkFile, "generate the S2 network (S2 plan)");
        Network network = NetworkUtils.readNetwork(networkFile.toString());
        ActivityFacilities facilities = build(network);

        Map<String, Long> byType = new TreeMap<>();
        double[] distances = new double[facilities.getFacilities().size()];
        int i = 0;
        for (ActivityFacility f : facilities.getFacilities().values()) {
            Link link = network.getLinks().get(f.getLinkId());
            byType.merge(FacilityLinks.roadType(link), 1L, Long::sum);
            distances[i++] = FacilityLinks.distanceMeters(link, f.getCoord());
        }
        ProximitySummary distance = ProximitySummary.of(distances);
        Network carOnly = FacilityLinks.carOnly(network);
        long motorwayNearest = facilities.getFacilities().values().stream()
                .map(f -> NetworkUtils.getNearestLink(carOnly, f.getCoord()))
                .filter(l -> FacilityLinks.EXCLUDED_ROAD_TYPES.contains(FacilityLinks.roadType(l)))
                .count();

        Provenance provenance = new Provenance()
                .put("generator", BuildSiouxFallsOsmFacilities.class.getName())
                .put("crs", "EPSG:26914")
                .put("facilities_2014", slash(FACILITIES_2014)).put("facilities_2014_sha256", Sha256.ofFile(FACILITIES_2014))
                .put("osm_network", slash(networkFile)).put("osm_network_sha256", Sha256.ofFile(networkFile))
                .put("rule", "exactly nearest link among the links that allow car and are not of an excluded road type; "
                        + "ties: facility on the link's right, then smaller id")
                .put("excluded_road_types", String.join(",", FacilityLinks.EXCLUDED_ROAD_TYPES.stream().sorted().toList()))
                .put("facilities", facilities.getFacilities().size())
                .put("facility_links_by_road_type", byType.entrySet().stream()
                        .map(e -> e.getKey() + ":" + e.getValue()).collect(Collectors.joining(",")))
                .put("facility_link_distance_median_m", num(distance.medianMeters()))
                .put("facility_link_distance_p99_m", num(distance.p99Meters()))
                .put("facility_link_distance_max_m", num(distance.maxMeters()))
                .put("facility_share_within_100m_of_link", num(distance.shareWithin100Meters()))
                .put("facilities_matsim_default_would_attach_to_excluded_road_type", motorwayNearest)
                .put("assignment_fingerprint_sha256", FacilityLinks.fingerprint(facilities));

        try {
            Files.createDirectories(out);
            new FacilitiesWriter(facilities).write(out.resolve(FACILITIES_FILE).toString());
            Files.writeString(out.resolve(PROVENANCE_FILE), provenance.toText());
        } catch (IOException e) {
            throw new UncheckedIOException("Could not write to " + out.toAbsolutePath(), e);
        }
        System.out.print(provenance.toText());
    }

    /** The 2014 facilities attached to the OSM network. */
    static ActivityFacilities build(Network network) {
        ActivityFacilities facilities = readFacilities(FACILITIES_2014);
        FacilityLinks.assign(facilities, network);
        return facilities;
    }

    static ActivityFacilities readFacilities(Path file) {
        requireFile(file, "run scripts/fetch-scenario.ps1 for the 2014 facilities, or this generator for the OSM ones");
        Scenario scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
        new MatsimFacilitiesReader(scenario).readFile(file.toString());
        return scenario.getActivityFacilities();
    }

    static Path outputDirectory(String[] args) {
        if (args.length == 0) {
            return DEFAULT_OUTPUT_DIRECTORY;
        }
        if (args.length == 2 && "--out".equals(args[0])) {
            return Path.of(args[1]);
        }
        throw new IllegalArgumentException("Usage: [--out <dir>]");
    }

    private static void requireFile(Path file, String fix) {
        if (!Files.isRegularFile(file)) {
            throw new IllegalStateException("Input not found: " + file.toAbsolutePath() + " - " + fix);
        }
    }

    private static String slash(Path p) {
        return p.toString().replace('\\', '/');
    }

    private static String num(double v) {
        return String.format(Locale.ROOT, "%.3f", v);
    }
}
