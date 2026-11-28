package org.matsim.prepare.transit;

import org.matsim.prepare.osm.NetworkFingerprint;
import org.matsim.prepare.osm.Provenance;
import org.matsim.prepare.osm.Sha256;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Checks the recorded generator fingerprints from before the Line 2 terminal extension. */
class SiouxFallsBusNetworkRebuildTest {

    @Test
    void generatorReproducesTheOriginalNetworkAndSchedule() throws Exception {
        Map<String, String> p = Provenance.parse(Files.readString(
                BuildSiouxFallsBusNetwork.S1_NETWORK.resolveSibling(BuildSiouxFallsBusNetwork.PROVENANCE_FILE)));
        assertEquals(p.get("s1_network_sha256"), Sha256.ofFile(BuildSiouxFallsBusNetwork.S1_NETWORK));
        BusNetworkBuilder.Result rebuilt = BuildSiouxFallsBusNetwork.build(BuildSiouxFallsBusNetwork.S1_NETWORK);
        assertEquals(p.get("network_fingerprint_sha256"), NetworkFingerprint.of(rebuilt.network()),
                "the generator no longer reproduces network.xml.gz: regenerate (S2 plan, Task 8) or fix the regression");
        assertEquals(p.get("schedule_fingerprint_sha256"), ScheduleFingerprint.of(rebuilt.schedule()),
                "the generator no longer reproduces transitSchedule.xml.gz: regenerate (S2 plan, Task 8) or fix the regression");
    }
}
