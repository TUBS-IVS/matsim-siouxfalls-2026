package org.matsim.prepare.osm;

import com.slimjars.dist.gnu.trove.list.array.TLongArrayList;
import de.topobyte.osm4j.core.model.impl.Node;
import de.topobyte.osm4j.core.model.impl.Tag;
import de.topobyte.osm4j.core.model.impl.Way;
import de.topobyte.osm4j.pbf.seq.PbfWriter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.matsim.api.core.v01.Coord;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.network.NetworkUtils;
import org.matsim.core.utils.geometry.CoordinateTransformation;
import org.matsim.core.utils.geometry.transformations.TransformationFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Runs the real OSM reader, all three passes and the access-path selection on a small synthetic extract, so
 * the generator is covered in every checkout, not only where the pinned extract exists.
 *
 * <p>Layout (latitude/longitude offsets from 43.55 N, 96.73 W; 0.001 deg is about 111 m north or
 * 81 m east): a residential road through nodes 1-2-3-4-5 along the base latitude; a facility F about
 * 333 m north of the road, i.e. poorly connected, and about 40 m east of the access road's link 10-11.
 * <ul>
 *   <li>way 200 service 2-9-10-11: F's access road, F attached to 10-11 - kept as read, still split at 9,
 *       where the dropped way 250 joined it (links are not merged, SF26-D13)</li>
 *   <li>way 210 service 11-12: parking aisle beyond F - dropped</li>
 *   <li>way 220 service 10-3: a longer way to the residential road - dropped</li>
 *   <li>way 230 service 5-13-14: far from F - dropped</li>
 *   <li>way 240 service 15-4: joins the residential road at 4 - dropped</li>
 *   <li>way 250 service 9-16: parking stub off the access road - dropped</li>
 *   <li>way 300 residential 5-50-51, no maxspeed tag, about 970 m: gets the US default (SF26-D6)</li>
 *   <li>way 310 tertiary 51-52, no maxspeed tag, about 150 m: gets the ramp towards the US default</li>
 *   <li>way 320 residential 51-53, tagged maxspeed=35 mph: keeps its tag</li>
 *   <li>way 400 motorway 63-64 (two-way) about 500 m north of way 300, joined to 52 by the ramp way 405</li>
 *   <li>way 410 service 50-65: access road of facility F3, which lies about 55 m from the motorway but about
 *       444 m from way 300; poorly connected, since no facility is attached to a motorway (SF26-D9) - kept</li>
 * </ul>
 */
class OsmNetworkBuilderPbfTest {

    private static final double LAT0 = 43.55;
    private static final double LON0 = -96.73;

    private static final Map<Long, double[]> NODES = new LinkedHashMap<>(); // id -> {lat, lon}
    private static final CoordinateTransformation TO_UTM =
            TransformationFactory.getCoordinateTransformation(TransformationFactory.WGS84, OsmNetworkBuilder.TARGET_CRS);

    @TempDir
    static Path dir;

    static Path pbf;
    static BoundingBox extent;
    static List<double[]> facilities;

    @BeforeAll
    static void writeExtract() throws IOException {
        node(1, 0, 0);
        node(2, 0, 0.005);
        node(3, 0, 0.012);
        node(4, 0, 0.015);
        node(5, 0, 0.020);
        node(9, 0.001, 0.005);
        node(10, 0.002, 0.005);
        node(11, 0.0042, 0.005);
        node(12, 0.006, 0.005);
        node(13, -0.003, 0.020);
        node(14, -0.005, 0.020);
        node(15, -0.002, 0.015);
        node(16, 0.001, 0.008);
        node(50, 0, 0.026);
        node(51, 0, 0.032);
        node(52, 0.00135, 0.032);
        node(53, 0, 0.038);
        node(63, 0.0045, 0.022);
        node(64, 0.0045, 0.030);
        node(65, 0.0035, 0.026);

        pbf = dir.resolve("synthetic.osm.pbf");
        try (OutputStream out = Files.newOutputStream(pbf)) {
            PbfWriter writer = new PbfWriter(out, false);
            for (Map.Entry<Long, double[]> n : NODES.entrySet()) {
                writer.write(new Node(n.getKey(), n.getValue()[1], n.getValue()[0]));
            }
            writer.write(way(100, "residential", 1, 2, 3, 4, 5));
            writer.write(way(200, "service", 2, 9, 10, 11));
            writer.write(way(210, "service", 11, 12));
            writer.write(way(220, "service", 10, 3));
            writer.write(way(230, "service", 5, 13, 14));
            writer.write(way(240, "service", 15, 4));
            writer.write(way(250, "service", 9, 16));
            writer.write(way(300, "residential", 5, 50, 51));
            writer.write(way(310, "tertiary", 51, 52));
            writer.write(way(320, List.of(new Tag("highway", "residential"), new Tag("maxspeed", "35 mph")), 51, 53));
            writer.write(way(400, List.of(new Tag("highway", "motorway"), new Tag("oneway", "no")), 63, 64));
            writer.write(way(405, List.of(new Tag("highway", "motorway_link"), new Tag("oneway", "no")), 64, 52));
            writer.write(way(410, "service", 50, 65));
            writer.complete();
        }

        List<double[]> nodeCoords = new ArrayList<>();
        NODES.values().forEach(n -> nodeCoords.add(utm(n[0], n[1])));
        extent = BoundingBox.enclosing(nodeCoords).bufferedBy(500);
        facilities = List.of(
                utm(LAT0 + 0.003, LON0 + 0.0055),     // F: about 333 m from the residential road
                utm(LAT0 + 0.0003, LON0 + 0.001),     // about 33 m from the road: well connected
                utm(LAT0 + 0.004, LON0 + 0.026));     // F3: about 55 m from the motorway, 444 m from way 300
    }

    @Test
    void eachPoorlyConnectedFacilityKeepsItsServiceRoadAndItsWayToTheOtherRoads() {
        OsmNetworkBuilder.BuildResult result = OsmNetworkBuilder.build(pbf, extent, facilities);

        assertEquals(2, result.poorlyConnectedFacilities(), "F, and F3 next to the motorway");
        assertEquals(2, result.facilitiesOnServiceLinks());
        assertEquals(0, result.facilitiesWithoutAccessPath());
        assertEquals(8, result.serviceAccessLinks(), "F: 2-9, 9-10, 10-11; F3: 50-65; both directions");
        assertEquals(8, result.serviceAccessLinksAfterCleaner());
        assertEquals(2, result.facilitiesKeepingTheirLink());
        assertEquals(0, result.linksRemovedByCleaner(), "the network must stay strongly connected");
        assertEquals(2, linksOfWay(result.network(), 410).size(), "F3's access road, both directions");
    }

    @Test
    void theAccessRoadIsKeptAsReadAndTheFacilityStaysOnItsLink() {
        Network network = OsmNetworkBuilder.build(pbf, extent, facilities).network();

        assertEquals(Set.of("2000000f", "2000000r", "2000001f", "2000001r", "2000002f", "2000002r"),
                linksOfWay(network, 200).stream().map(l -> l.getId().toString()).collect(Collectors.toSet()),
                "2-9, 9-10 and 10-11 in both directions, as the read with service roads split them");
        assertEquals("2000002f", FacilityLinks.nearestEligibleLinks(network, List.of(facilities.get(0)))
                .get(0).getId().toString(), "F stays on 10-11, the link it was attached to");
    }

    @Test
    void theRestOfTheServiceMeshIsDropped() {
        Network network = OsmNetworkBuilder.build(pbf, extent, facilities).network();
        for (long way : new long[]{210, 220, 230, 240, 250}) {
            assertTrue(linksOfWay(network, way).isEmpty(), "service way " + way + " must be dropped");
        }
    }

    @Test
    void theResidentialRoadIsSplitOnlyWhereARoadThatStaysJoinsIt() {
        Network network = OsmNetworkBuilder.build(pbf, extent, facilities).network();
        var junction = network.getNodes().get(Id.createNodeId(2));
        assertNotNull(junction, "the access road's junction must be a node");
        assertTrue(junction.getOutLinks().values().stream().anyMatch(l -> isType(l, "service"))
                && junction.getOutLinks().values().stream().anyMatch(l -> isType(l, "residential")),
                "node 2 must join the access road and the residential road");
        for (long dropped : new long[]{3, 4}) {
            assertNull(network.getNodes().get(Id.createNodeId(dropped)),
                    "node " + dropped + " joined only a dropped service road and must not split the residential road");
        }
        assertEquals(4, linksOfWay(network, 100).size(), "1-2 and 2-5, both directions");
    }

    @Test
    void thePoorlyConnectedFacilityIsReachedThroughItsAccessRoad() {
        Network network = OsmNetworkBuilder.build(pbf, extent, facilities).network();
        double distance = new LinkProximity(OsmNetworkBuilder.linkSegments(network))
                .distanceToNearestMeters(facilities.get(0)[0], facilities.get(0)[1]);
        assertTrue(distance < 50, "facility F lies " + distance + " m from the nearest link");
    }

    @Test
    void untaggedWaysGetTheUsDefaultsAndTaggedWaysKeepTheirTag() {
        Network network = OsmNetworkBuilder.build(pbf, extent).network();

        List<Link> residential = linksOfWay(network, 300);
        List<Link> tertiary = linksOfWay(network, 310);
        List<Link> tagged = linksOfWay(network, 320);
        assertFalse(residential.isEmpty() || tertiary.isEmpty() || tagged.isEmpty(), "the three ways must be read");
        for (Link l : residential) {
            assertEquals(10.0584, l.getFreespeed(), 1e-6, "25 mph x 0.9 (SDCL 32-25-12)");
        }
        for (Link l : tertiary) {
            assertTrue(l.getLength() < 300, "the tertiary way must be short enough for the ramp");
            assertEquals(2.7778 + (12.07008 - 2.7778) / 300 * l.getLength(), l.getFreespeed(), 1e-6,
                    "ramp towards 30 mph x 0.9");
        }
        for (Link l : tagged) {
            assertEquals(15.6464, l.getFreespeed(), 1e-6, "35 mph tag, no urban factor from 51 km/h on");
        }
    }

    @Test
    void theDefaultPassContainsNoServiceRoads() {
        Network network = OsmNetworkBuilder.build(pbf, extent).network();
        assertFalse(linksOfWay(network, 100).isEmpty(), "the residential road must be read");
        assertTrue(network.getLinks().values().stream().noneMatch(l -> isType(l, "service")));
    }

    private static List<Link> linksOfWay(Network network, long wayId) {
        return network.getLinks().values().stream()
                .filter(l -> Long.valueOf(wayId).equals(l.getAttributes().getAttribute(NetworkUtils.ORIGID)))
                .map(l -> (Link) l)
                .toList();
    }

    private static boolean isType(Link l, String type) {
        return type.equals(l.getAttributes().getAttribute(NetworkUtils.TYPE));
    }

    private static void node(long id, double latOffset, double lonOffset) {
        NODES.put(id, new double[]{LAT0 + latOffset, LON0 + lonOffset});
    }

    private static Way way(long id, String highway, long... nodeIds) {
        return way(id, List.of(new Tag("highway", highway)), nodeIds);
    }

    private static Way way(long id, List<Tag> tags, long... nodeIds) {
        return new Way(id, new TLongArrayList(nodeIds), tags);
    }

    private static double[] utm(double lat, double lon) {
        Coord c = TO_UTM.transform(new Coord(lon, lat));
        return new double[]{c.getX(), c.getY()};
    }
}
