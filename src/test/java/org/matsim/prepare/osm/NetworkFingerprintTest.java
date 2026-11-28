package org.matsim.prepare.osm;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Node;
import org.matsim.core.network.NetworkUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class NetworkFingerprintTest {

    @Test
    void sha256OfKnownString() {
        // Reference value: SHA-256("abc") from FIPS 180-2, Appendix B.1
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Sha256.ofString("abc"));
    }

    @Test
    void sha256OfFileMatchesStringHash(@TempDir Path dir) throws Exception {
        Path f = dir.resolve("abc.txt");
        Files.writeString(f, "abc");
        assertEquals(Sha256.ofString("abc"), Sha256.ofFile(f));
    }

    @Test
    void fingerprintIgnoresInsertionOrder() {
        assertEquals(NetworkFingerprint.of(twoLinks(false)), NetworkFingerprint.of(twoLinks(true)));
    }

    @Test
    void fingerprintChangesWithTheHighwayType() {
        // the type attribute decides which links are service links, so it is behaviour-relevant
        Network a = twoLinks(false);
        Network b = twoLinks(false);
        a.getLinks().get(Id.createLinkId("ab")).getAttributes().putAttribute(NetworkUtils.TYPE, "residential");
        b.getLinks().get(Id.createLinkId("ab")).getAttributes().putAttribute(NetworkUtils.TYPE, "service");
        assertNotEquals(NetworkFingerprint.of(a), NetworkFingerprint.of(b));
    }

    @Test
    void fingerprintChangesWithTheOsmWay() {
        // S2's corridor override finds its street by the way id
        Network a = twoLinks(false);
        Network b = twoLinks(false);
        a.getLinks().get(Id.createLinkId("ab")).getAttributes().putAttribute(NetworkUtils.ORIGID, 7L);
        b.getLinks().get(Id.createLinkId("ab")).getAttributes().putAttribute(NetworkUtils.ORIGID, 8L);
        assertNotEquals(NetworkFingerprint.of(a), NetworkFingerprint.of(b));
    }

    @Test
    void fingerprintIgnoresLinkIterationOrder() {
        // NetworkImpl iterates links in Id-creation order, whatever the insertion order, so the
        // order independence has to be exercised on explicit link collections.
        Network n = twoLinks(false);
        Link ab = n.getLinks().get(Id.createLinkId("ab"));
        Link ba = n.getLinks().get(Id.createLinkId("ba"));
        assertEquals(NetworkFingerprint.of(List.of(ab, ba)), NetworkFingerprint.of(List.of(ba, ab)));
        assertEquals(NetworkFingerprint.of(n), NetworkFingerprint.of(List.of(ba, ab)));
    }

    @Test
    void fingerprintChangesWithAnyLinkAttribute() {
        Network a = twoLinks(false);
        Network b = twoLinks(false);
        b.getLinks().get(Id.createLinkId("ab")).setCapacity(601);
        assertNotEquals(NetworkFingerprint.of(a), NetworkFingerprint.of(b));
    }

    private static Network twoLinks(boolean reversedInsertion) {
        Network n = NetworkUtils.createNetwork();
        Node a = n.getFactory().createNode(Id.createNodeId("a"), new Coord(0, 0));
        Node b = n.getFactory().createNode(Id.createNodeId("b"), new Coord(100, 0));
        n.addNode(a);
        n.addNode(b);
        Link ab = link(n, "ab", a, b);
        Link ba = link(n, "ba", b, a);
        if (reversedInsertion) {
            n.addLink(ba);
            n.addLink(ab);
        } else {
            n.addLink(ab);
            n.addLink(ba);
        }
        return n;
    }

    private static Link link(Network n, String id, Node from, Node to) {
        Link l = n.getFactory().createLink(Id.createLinkId(id), from, to);
        l.setLength(100);
        l.setFreespeed(13.89);
        l.setCapacity(600);
        l.setNumberOfLanes(1);
        l.setAllowedModes(Set.of("car"));
        return l;
    }
}
