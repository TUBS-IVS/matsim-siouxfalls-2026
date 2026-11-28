package org.matsim.prepare.osm;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class OsmBuildOptionsTest {

    @Test
    void defaultsApplyWhenOnlyTheExtractIsGiven() {
        OsmBuildOptions o = OsmBuildOptions.parse(new String[]{"--osm", "x.osm.pbf"});
        assertEquals(Path.of("x.osm.pbf"), o.osmPbf());
        assertEquals(Path.of("target", "siouxfalls-rebuild"), o.outputDirectory());
        assertEquals(1000.0, o.bufferMeters());
    }

    @Test
    void allOptionsAreParsed() {
        OsmBuildOptions o = OsmBuildOptions.parse(
                new String[]{"--osm", "a.pbf", "--out", "tmp/out", "--buffer-meters", "250"});
        assertEquals(Path.of("tmp/out"), o.outputDirectory());
        assertEquals(250.0, o.bufferMeters());
    }

    @Test
    void missingExtractIsRejected() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> OsmBuildOptions.parse(new String[]{}));
        assertTrue(e.getMessage().contains("--osm"));
    }

    @Test
    void unknownOptionAndBadNumbersAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> OsmBuildOptions.parse(new String[]{"--osm", "a", "--foo", "1"}));
        assertThrows(IllegalArgumentException.class,
                () -> OsmBuildOptions.parse(new String[]{"--osm", "a", "--buffer-meters", "-3"}));
        assertThrows(IllegalArgumentException.class,
                () -> OsmBuildOptions.parse(new String[]{"--osm", "a", "--buffer-meters", "abc"}));
        assertThrows(IllegalArgumentException.class,
                () -> OsmBuildOptions.parse(new String[]{"--osm"}));
    }

    @Test
    void nonFiniteBufferIsRejected() {
        // Double.parseDouble accepts "Infinity"; an unbounded extent would convert the whole extract
        assertThrows(IllegalArgumentException.class,
                () -> OsmBuildOptions.parse(new String[]{"--osm", "a", "--buffer-meters", "Infinity"}));
        assertThrows(IllegalArgumentException.class,
                () -> OsmBuildOptions.parse(new String[]{"--osm", "a", "--buffer-meters", "NaN"}));
    }
}
