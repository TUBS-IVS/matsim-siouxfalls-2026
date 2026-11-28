package org.matsim.prepare.osm;

import org.junit.jupiter.api.Test;
import org.matsim.api.core.v01.network.Network;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Guards the generator code itself: the committed network is only checked by
 * {@link SiouxFallsOsmNetworkTest}, which would stay green if a later change broke the builder.
 * Runs only where the pinned extract exists (about a minute); elsewhere it is reported as skipped.
 */
class SiouxFallsOsmNetworkRebuildTest {

    static final Path DIR = Path.of("scenarios", "siouxfalls-2026");
    static final Path PINNED_EXTRACT = DIR.resolve("osm/south-dakota-260924.osm.pbf");

    @Test
    void generatorReproducesTheCommittedNetwork() throws Exception {
        assumeTrue(Files.isRegularFile(PINNED_EXTRACT), "pinned OSM extract not present (" + PINNED_EXTRACT
                + ") - run scripts/fetch-osm.ps1 to enable this rebuild check");
        Map<String, String> provenance = Provenance.parse(Files.readString(
                DIR.resolve(BuildSiouxFallsOsmNetwork.PROVENANCE_FILE)));
        String pinnedHash = Files.readString(DIR.resolve("osm-extract.sha256")).split("\\s+")[0];
        assertEquals(PINNED_EXTRACT.getFileName().toString(), provenance.get("osm_extract"));
        assertEquals(provenance.get("osm_extract_sha256"), pinnedHash);
        assertEquals(pinnedHash, Sha256.ofFile(PINNED_EXTRACT));

        List<double[]> facilities = BuildSiouxFallsOsmNetwork.facilityCoordinates(BuildSiouxFallsOsmNetwork.FACILITIES_FILE);
        BoundingBox extent = BuildSiouxFallsOsmNetwork.extentFor(facilities, OsmBuildOptions.DEFAULT_BUFFER_METERS);
        Network rebuilt = OsmNetworkBuilder.build(PINNED_EXTRACT, extent, facilities).network();

        assertEquals(provenance.get("network_fingerprint_sha256"), NetworkFingerprint.of(rebuilt),
                "the generator no longer reproduces the committed network: regenerate it (S1 plan, Task 7) "
                        + "if the change is intended, otherwise fix the regression");
    }
}
