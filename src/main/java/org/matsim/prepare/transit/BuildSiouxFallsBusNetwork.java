package org.matsim.prepare.transit;

import org.matsim.prepare.osm.NetworkFingerprint;
import org.matsim.prepare.osm.OsmBuildOptions;
import org.matsim.prepare.osm.Provenance;
import org.matsim.prepare.osm.Sha256;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.scenario.ScenarioUtils;
import org.matsim.pt.transitSchedule.api.TransitSchedule;
import org.matsim.pt.transitSchedule.api.TransitScheduleReader;
import org.matsim.pt.transitSchedule.api.TransitScheduleWriter;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Generates the S2 bus network: the 2014 lines mapped onto the S1 OSM network, written as
 * {@code network.xml.gz}, {@code transitSchedule.xml.gz} and a provenance file.
 *
 * <p>Run: {@code java -cp target/matsim-siouxfalls-2026-VERSION-runner.jar org.matsim.prepare.transit.BuildSiouxFallsBusNetwork [--out <dir>]}.
 */
public final class BuildSiouxFallsBusNetwork {

    static final Path S1_NETWORK = Path.of("scenarios", "siouxfalls-2026", "network-car.xml.gz");
    static final Path NETWORK_2014 = Path.of("scenarios", "siouxfalls-2014", "Siouxfalls_network_PT.xml");
    static final Path SCHEDULE_2014 = Path.of("scenarios", "siouxfalls-2014", "Siouxfalls_transitSchedule.xml");
    static final Path DEFAULT_OUTPUT_DIRECTORY = OsmBuildOptions.DEFAULT_OUTPUT_DIRECTORY;
    static final String NETWORK_FILE = "network.xml.gz";
    static final String SCHEDULE_FILE = "transitSchedule.xml.gz";
    static final String PROVENANCE_FILE = "transit.provenance.txt";
    /** Reporting threshold only (not an acceptance criterion): stops moved farther than this are listed. */
    static final double REPORTED_DISPLACEMENT_METERS = 100.0;

    private BuildSiouxFallsBusNetwork() {
    }

    public static void main(String[] args) {
        write(S1_NETWORK, outputDirectory(args));
    }

    /** Maps the 2014 bus service to the supplied road network. */
    public static void write(Path roadNetwork, Path out) {
        BusNetworkBuilder.Result result = build(roadNetwork);

        Provenance provenance = new Provenance()
                .put("generator", BuildSiouxFallsBusNetwork.class.getName())
                .put("s1_network", slash(roadNetwork)).put("s1_network_sha256", Sha256.ofFile(roadNetwork))
                .put("network_2014", slash(NETWORK_2014)).put("network_2014_sha256", Sha256.ofFile(NETWORK_2014))
                .put("schedule_2014", slash(SCHEDULE_2014)).put("schedule_2014_sha256", Sha256.ofFile(SCHEDULE_2014))
                .put("bus_road_types", String.join(",", new TreeSet<>(BusRoutingNetwork.MAIN_ROAD_TYPES)))
                .put("stop_road_types", String.join(",", new TreeSet<>(BusRoutingNetwork.STOP_ROAD_TYPES)))
                .put("corridor_penalty_distance_m", num(BusRouteMapper.CORRIDOR_PENALTY_DISTANCE_METERS))
                .put("max_heading_deviation_deg", num(BusRouteMapper.MAX_HEADING_DEVIATION_DEGREES))
                .put("candidate_radius_m", num(BusRouteMapper.CANDIDATE_RADIUS_METERS))
                .put("displacement_cost_s_per_m", num(BusRouteMapper.DISPLACEMENT_COST_SECONDS_PER_METER))
                .put("schedule_speed_m_per_s", num(TimetableOffsets.SCHEDULE_SPEED_METERS_PER_SECOND))
                .put("routes", result.reports().size())
                .put("stop_facilities", result.schedule().getFacilities().size())
                .put("bus_links", result.network().getLinks().values().stream()
                        .filter(l -> l.getAllowedModes().contains("bus")).count());
        Map<String, Long> byType = new TreeMap<>();
        result.stopReports().values().forEach(s -> byType.merge(s.roadType(), 1L, Long::sum));
        provenance.put("stops_by_road_type", byType.entrySet().stream()
                .map(e -> e.getKey() + ":" + e.getValue()).collect(Collectors.joining(",")));
        List<String> moved = result.stopReports().entrySet().stream()
                .filter(e -> e.getValue().displacementFrom2014Meters() > REPORTED_DISPLACEMENT_METERS)
                .map(e -> e.getKey() + ":" + num(e.getValue().displacementFrom2014Meters())).toList();
        String movedKey = "stops_moved_more_than_" + Math.round(REPORTED_DISPLACEMENT_METERS) + "m_from_2014";
        provenance.put(movedKey, moved.size()).put(movedKey + "_m", String.join(",", moved));
        double[] served = result.stopReports().values().stream().mapToDouble(BusNetworkBuilder.StopReport::servedOffsetMeters)
                .sorted().toArray();
        provenance.put("stop_served_offset_median_m", num(served[served.length / 2]))
                .put("stop_served_offset_max_m", num(served[served.length - 1]));
        for (CorridorOverride o : result.overrides()) {
            provenance.put("override_" + o.routeId() + "_stops", String.join(",", o.stopIds()))
                    .put("override_" + o.routeId() + "_anchor_stop", o.anchorStopId())
                    .put("override_" + o.routeId() + "_osm_ways", String.join(",", new TreeSet<>(o.corridorWayIds())))
                    .put("override_" + o.routeId() + "_reason", o.reason());
        }
        Map<String, BusNetworkBuilder.RouteReport> sorted = new TreeMap<>(result.reports());
        sorted.forEach((routeId, r) -> provenance
                .put("route_" + routeId + "_length_2014_m", num(r.length2014Meters()))
                .put("route_" + routeId + "_length_osm_m", num(r.lengthOsmMeters()))
                .put("route_" + routeId + "_length_ratio", num(r.lengthRatio()))
                .put("route_" + routeId + "_max_stop_displacement_m", num(r.maxStopDisplacementMeters()))
                .put("route_" + routeId + "_max_displacement_from_2014_m", num(r.maxDisplacementFrom2014Meters()))
                .put("route_" + routeId + "_mean_corridor_distance_m", num(r.meanCorridorDistanceMeters()))
                .put("route_" + routeId + "_max_corridor_distance_m", num(r.maxCorridorDistanceMeters())));
        provenance.put("network_fingerprint_sha256", NetworkFingerprint.of(result.network()))
                .put("schedule_fingerprint_sha256", ScheduleFingerprint.of(result.schedule()));

        try {
            Files.createDirectories(out);
            NetworkUtils.writeNetwork(result.network(), out.resolve(NETWORK_FILE).toString());
            new TransitScheduleWriter(result.schedule()).writeFile(out.resolve(SCHEDULE_FILE).toString());
            Files.writeString(out.resolve(PROVENANCE_FILE), provenance.toText());
        } catch (IOException e) {
            throw new UncheckedIOException("Could not write to " + out.toAbsolutePath(), e);
        }
        System.out.print(provenance.toText());
    }

    /** Maps the committed 2014 service to the road network with the Sioux Falls corridor overrides. */
    static BusNetworkBuilder.Result build(Path roadNetwork) {
        requireFile(roadNetwork, "generate the S1 network (S1 plan, Task 7)");
        requireFile(NETWORK_2014, "run scripts/fetch-scenario.ps1");
        requireFile(SCHEDULE_2014, "run scripts/fetch-scenario.ps1");
        Network osm = NetworkUtils.readNetwork(roadNetwork.toString());
        Network network2014 = NetworkUtils.readNetwork(NETWORK_2014.toString());
        return BusNetworkBuilder.build(osm, network2014, readSchedule(SCHEDULE_2014), CorridorOverrides.SIOUX_FALLS);
    }

    static TransitSchedule readSchedule(Path file) {
        Scenario scenario = ScenarioUtils.createScenario(ConfigUtils.createConfig());
        new TransitScheduleReader(scenario).readFile(file.toString());
        return scenario.getTransitSchedule();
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
