package org.matsim.prepare.transit;

import java.util.List;
import java.util.Set;

/** The corridor overrides of the Sioux Falls OSM scenario (design spec §6 S2, item 1). */
final class CorridorOverrides {

    /**
     * OSM ways of North Career Avenue (all tagged {@code name=North Career Avenue}, {@code highway=tertiary},
     * checked against the OSM API) from y = 4826053 north to its end at West 60th Street North: both
     * carriageways of the one-way pairs, and of the roundabout north of 4829812 the arcs on the northbound
     * through path (894108750, 1189678786) and on the southbound side (894108751, 1189678787, 194836549). The
     * roundabout's arc 894108752 is left out because it points north off the through path and would fork the
     * northbound corridor polyline; the street's southern ways (236812877, 236812888, 236376691) are left out
     * because they lie south of the section.
     */
    static final Set<String> NORTH_CAREER_AVENUE = Set.of("236812876", "236376653", "894108749", "1157944079",
            "1473443733", "236951782", "236951777", "237049293", "237051972", "237049287", "1189678786", "894108750",
            "236376644", "237051979", "894108753", "237051978", "237051980", "1189678787", "194836549", "894108751");

    private static final double[] NORTH = {0, 1};

    private static final String LINE2_NORTH = "in 2014 Line2 north runs on I-29, where a bus cannot stop; North Career "
            + "Avenue, a median 776 m west, runs through the residential area (user decision 2026-09-25; "
            + "docs/research/2026-09-25-av-feeder/scripts/s2_line2_north.py)";

    static final List<CorridorOverride> SIOUX_FALLS = List.of(
            new CorridorOverride("65_1to5_9", List.of("5_2", "5_3", "5_4", "5_5", "5_7", "5_8", "5_9"), "5_1",
                    NORTH_CAREER_AVENUE, NORTH, LINE2_NORTH),
            new CorridorOverride("2_1to69_2", List.of("2_1", "2_2", "2_3", "2_5", "2_6", "2_7", "2_8"), "2_9",
                    NORTH_CAREER_AVENUE, NORTH, LINE2_NORTH));

    private CorridorOverrides() {
    }
}
