package org.matsim.prepare.osm;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.TransportMode;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.network.NetworkUtils;
import org.matsim.facilities.ActivityFacilities;
import org.matsim.facilities.ActivityFacility;
import org.matsim.facilities.ActivityOption;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Acceptance checks on the committed S3 facilities ({@code scenarios/siouxfalls-2026/facilities.xml.gz}). */
class SiouxFallsOsmFacilitiesTest {

    private static final Path DIR = Path.of("scenarios", "siouxfalls-2026");

    private static ActivityFacilities osm;
    private static ActivityFacilities facilities2014;
    private static Network network;
    private static Map<String, String> provenance;

    @BeforeAll
    static void load() throws Exception {
        osm = BuildSiouxFallsOsmFacilities.readFacilities(
                DIR.resolve(BuildSiouxFallsOsmFacilities.FACILITIES_FILE));
        facilities2014 = BuildSiouxFallsOsmFacilities.readFacilities(BuildSiouxFallsOsmFacilities.FACILITIES_2014);
        network = NetworkUtils.readNetwork(BuildSiouxFallsOsmFacilities.OSM_NETWORK.toString());
        provenance = Provenance.parse(Files.readString(
                DIR.resolve(BuildSiouxFallsOsmFacilities.PROVENANCE_FILE)));
    }

    @Test
    void everyFacilityHasALinkThatExistsAllowsCarAndIsNoMotorway() {
        List<String> violations = new ArrayList<>();
        for (ActivityFacility f : osm.getFacilities().values()) {
            Link link = f.getLinkId() == null ? null : network.getLinks().get(f.getLinkId());
            if (link == null) {
                violations.add(f.getId() + ": link " + f.getLinkId() + " not in the network");
            } else if (!link.getAllowedModes().contains(TransportMode.car)) {
                violations.add(f.getId() + ": link " + link.getId() + " does not allow car");
            } else if (FacilityLinks.EXCLUDED_ROAD_TYPES.contains(FacilityLinks.roadType(link))) {
                violations.add(f.getId() + ": link " + link.getId() + " is a " + FacilityLinks.roadType(link));
            }
        }
        assertTrue(violations.isEmpty(), violations.size() + " facilities violate the rule, e.g. "
                + violations.stream().limit(5).toList());
    }

    @Test
    void facilitiesEqual2014ExceptForTheirLink() {
        assertEquals(24_718, facilities2014.getFacilities().size());
        assertEquals(canonical(facilities2014), canonical(osm));
    }

    @Test
    void provenanceMatchesTheInputsAndTheAssignment() {
        assertEquals(Sha256.ofFile(BuildSiouxFallsOsmFacilities.FACILITIES_2014), provenance.get("facilities_2014_sha256"));
        // The recorded network hash refers to the network before the Line 2 terminal extension.
        assertEquals(String.valueOf(osm.getFacilities().size()), provenance.get("facilities"));
        assertEquals(FacilityLinks.fingerprint(osm), provenance.get("assignment_fingerprint_sha256"));
    }

    @Test
    void generatorReproducesTheCommittedAssignment() {
        assertEquals(provenance.get("assignment_fingerprint_sha256"),
                FacilityLinks.fingerprint(BuildSiouxFallsOsmFacilities.build(network)),
                "the generator no longer reproduces facilities.xml.gz: regenerate (S3 plan, Task 2) or fix the regression");
    }

    /** Id, coordinate and activity options (type, capacity, opening times) of every facility, sorted by id. */
    private static List<String> canonical(ActivityFacilities facilities) {
        return facilities.getFacilities().values().stream()
                .map(f -> f.getId() + ";" + f.getCoord().getX() + ";" + f.getCoord().getY() + ";"
                        + f.getActivityOptions().values().stream().map(SiouxFallsOsmFacilitiesTest::option)
                        .sorted().collect(Collectors.joining("|")))
                .sorted()
                .toList();
    }

    private static String option(ActivityOption o) {
        return o.getType() + ":" + o.getCapacity() + ":" + o.getOpeningTimes().stream()
                .map(t -> t.getStartTime() + "-" + t.getEndTime()).collect(Collectors.joining(","));
    }
}
