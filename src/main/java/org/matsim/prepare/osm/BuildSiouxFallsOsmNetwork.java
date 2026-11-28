package org.matsim.prepare.osm;

import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.facilities.MatsimFacilitiesReader;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * Generates the S1 car network: extent from the 2014 facilities plus a buffer, OSM → MATSim with the
 * access paths of poorly connected facilities as the only service roads (design spec D10, Sioux Falls 2026
 * spec SF26-D13), cleaning, coverage measurement, network + provenance file.
 *
 * <p>Run: {@code java -cp target/matsim-siouxfalls-2026-VERSION-runner.jar org.matsim.prepare.osm.BuildSiouxFallsOsmNetwork
 * --osm scenarios/siouxfalls-2026/osm/south-dakota-260924.osm.pbf} (S1 plan, Task 7).
 */
public final class BuildSiouxFallsOsmNetwork {

    static final Path FACILITIES_FILE = Path.of("scenarios", "siouxfalls-2014", "Siouxfalls_facilities.xml.gz");
    static final String NETWORK_FILE = "network-car.xml.gz";
    static final String PROVENANCE_FILE = "network-car.provenance.txt";

    private BuildSiouxFallsOsmNetwork() {
    }

    public static void main(String[] args) {
        OsmBuildOptions options = OsmBuildOptions.parse(args);

        List<double[]> facilities = facilityCoordinates(FACILITIES_FILE);
        BoundingBox extent = extentFor(facilities, options.bufferMeters());

        OsmNetworkBuilder.BuildResult result = OsmNetworkBuilder.build(options.osmPbf(), extent, facilities);
        Network network = result.network();
        ProximitySummary coverage = new LinkProximity(OsmNetworkBuilder.linkSegments(network)).summarize(facilities);
        String fingerprint = NetworkFingerprint.of(network);

        Provenance provenance = new Provenance()
                .put("generator", BuildSiouxFallsOsmNetwork.class.getName())
                .put("osm_extract", options.osmPbf().getFileName())
                .put("osm_extract_sha256", Sha256.ofFile(options.osmPbf()))
                .put("target_crs", OsmNetworkBuilder.TARGET_CRS)
                .put("facilities_file", FACILITIES_FILE.toString().replace('\\', '/'))
                .put("facility_count", facilities.size())
                .put("extent_buffer_meters", num(options.bufferMeters()))
                .put("extent_min_x", num(extent.minX())).put("extent_min_y", num(extent.minY()))
                .put("extent_max_x", num(extent.maxX())).put("extent_max_y", num(extent.maxY()))
                .put("untagged_speed_conversion", "posted limit as LinkProperties.calculateSpeedIfSpeedTag (x 0.9 below 51 km/h)")
                .put("service_lane_capacity_veh_per_h", num(OsmNetworkBuilder.SERVICE_LINK_PROPERTIES.getLaneCapacity()))
                .put("poor_connection_threshold_m", num(PoorConnection.THRESHOLD_METERS))
                .put("poorly_connected_facilities", result.poorlyConnectedFacilities())
                .put("poorly_connected_facilities_on_service_link", result.facilitiesOnServiceLinks())
                .put("poorly_connected_facilities_without_access_path", result.facilitiesWithoutAccessPath())
                .put("service_access_links_kept", result.serviceAccessLinks())
                .put("links_removed_by_cleaner", result.linksRemovedByCleaner())
                .put("service_access_links_after_cleaner", result.serviceAccessLinksAfterCleaner())
                .put("poorly_connected_facilities_keeping_their_link", result.facilitiesKeepingTheirLink())
                .put("nodes", network.getNodes().size())
                .put("links", network.getLinks().size())
                .put("service_links", network.getLinks().values().stream()
                        .filter(OsmNetworkBuilder::isService)
                        .count())
                .put("facility_link_distance_median_m", num(coverage.medianMeters()))
                .put("facility_link_distance_p99_m", num(coverage.p99Meters()))
                .put("facility_link_distance_max_m", num(coverage.maxMeters()))
                .put("facility_share_within_100m", num(coverage.shareWithin100Meters()));
        for (String type : new TreeSet<>(OsmNetworkBuilder.UNTAGGED_SPEED_LIMITS_MPH.keySet())) {
            provenance.put("untagged_speed_limit_mph_" + type, OsmNetworkBuilder.UNTAGGED_SPEED_LIMITS_MPH.get(type))
                    .put("links_at_default_or_ramp_speed_" + type, network.getLinks().values().stream()
                            .filter(l -> type.equals(l.getAttributes().getAttribute(NetworkUtils.TYPE)))
                            .filter(OsmNetworkBuilder::hasDefaultOrRampSpeed)
                            .count());
        }
        provenance.put("network_fingerprint_sha256", fingerprint);

        try {
            Files.createDirectories(options.outputDirectory());
            NetworkUtils.writeNetwork(network, options.outputDirectory().resolve(NETWORK_FILE).toString());
            Files.writeString(options.outputDirectory().resolve(PROVENANCE_FILE), provenance.toText());
        } catch (IOException e) {
            throw new UncheckedIOException("Could not write to " + options.outputDirectory().toAbsolutePath(), e);
        }
        System.out.print(provenance.toText());
    }

    /** The facilities' bounding box plus a buffer: the part of the OSM extract that is converted. */
    static BoundingBox extentFor(List<double[]> facilities, double bufferMeters) {
        return BoundingBox.enclosing(facilities).bufferedBy(bufferMeters);
    }

    static List<double[]> facilityCoordinates(Path facilitiesFile) {
        if (!Files.isRegularFile(facilitiesFile)) {
            throw new IllegalStateException("Facilities file not found: " + facilitiesFile.toAbsolutePath()
                    + " — run scripts/fetch-scenario.ps1");
        }
        Scenario scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
        new MatsimFacilitiesReader(scenario).readFile(facilitiesFile.toString());
        return scenario.getActivityFacilities().getFacilities().values().stream()
                .map(f -> new double[]{f.getCoord().getX(), f.getCoord().getY()})
                .toList();
    }

    private static String num(double v) {
        return String.format(Locale.ROOT, "%.3f", v);
    }
}
