package org.matsim.prepare.osm;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ProvenanceTest {

    @Test
    void keepsInsertionOrderAndRoundTrips() {
        String text = new Provenance().put("b", 2).put("a", "x y").put("c", 1.5).toText();
        assertEquals("b=2\na=x y\nc=1.5\n", text);
        assertEquals(Map.of("b", "2", "a", "x y", "c", "1.5"), Provenance.parse(text));
    }

    @Test
    void parseAcceptsWindowsLineEndings() {
        // git with core.autocrlf=true checks the committed provenance file out with CRLF
        assertEquals(Map.of("a", "1", "b", "x y"), Provenance.parse("a=1\r\nb=x y\r\n"));
    }

    @Test
    void parseRejectsDuplicateKeys() {
        // a second value must not silently win when the file validates fingerprints and hashes
        assertThrows(IllegalArgumentException.class, () -> Provenance.parse("a=1\na=2\n"));
    }

    @Test
    void duplicateKeysAndLineBreaksAreRejected() {
        Provenance p = new Provenance().put("k", 1);
        assertThrows(IllegalArgumentException.class, () -> p.put("k", 2));
        assertThrows(IllegalArgumentException.class, () -> p.put("bad=key", 1));
        assertThrows(IllegalArgumentException.class, () -> p.put("v", "line\nbreak"));
    }
}
