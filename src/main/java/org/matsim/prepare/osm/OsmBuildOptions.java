package org.matsim.prepare.osm;

import java.nio.file.Path;

/**
 * Command-line options of {@link BuildSiouxFallsOsmNetwork}:
 * {@code --osm <extract.osm.pbf> [--out <dir>] [--buffer-meters <m>]}.
 */
public record OsmBuildOptions(Path osmPbf, Path outputDirectory, double bufferMeters) {

    public static final Path DEFAULT_OUTPUT_DIRECTORY = Path.of("target", "siouxfalls-rebuild");

    /**
     * ASSUMPTION: 1000 m around the facility extent, so that activities on the border still get
     * links on all sides and routes that leave and re-enter the extent stay intact.
     */
    public static final double DEFAULT_BUFFER_METERS = 1000.0;

    private static final String USAGE = "Usage: --osm <extract.osm.pbf> [--out <dir>] [--buffer-meters <m>]";

    public static OsmBuildOptions parse(String[] args) {
        Path osm = null;
        Path out = DEFAULT_OUTPUT_DIRECTORY;
        double buffer = DEFAULT_BUFFER_METERS;
        for (int i = 0; i < args.length; i += 2) {
            if (i + 1 >= args.length) {
                throw new IllegalArgumentException("Option " + args[i] + " needs a value. " + USAGE);
            }
            String value = args[i + 1];
            switch (args[i]) {
                case "--osm" -> osm = Path.of(value);
                case "--out" -> out = Path.of(value);
                case "--buffer-meters" -> buffer = parseBuffer(value);
                default -> throw new IllegalArgumentException("Unknown option " + args[i] + ". " + USAGE);
            }
        }
        if (osm == null) {
            throw new IllegalArgumentException("Missing --osm. " + USAGE);
        }
        return new OsmBuildOptions(osm, out, buffer);
    }

    private static double parseBuffer(String value) {
        double v;
        try {
            v = Double.parseDouble(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("--buffer-meters must be a number, got '" + value + "'");
        }
        if (!Double.isFinite(v) || v < 0) {
            throw new IllegalArgumentException("--buffer-meters must be a finite number >= 0, got " + v);
        }
        return v;
    }
}
