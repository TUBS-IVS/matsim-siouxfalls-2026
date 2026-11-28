package org.matsim.prepare.osm;

/**
 * Axis-aligned rectangle in projected metric coordinates (metres).
 * Pure value type without MATSim dependencies.
 */
public record BoundingBox(double minX, double minY, double maxX, double maxY) {

    public BoundingBox {
        if (!(minX <= maxX && minY <= maxY)) {
            throw new IllegalArgumentException("Invalid bounding box: min must not exceed max, got x ["
                    + minX + ", " + maxX + "], y [" + minY + ", " + maxY + "]");
        }
    }

    /** Smallest box that contains all points; each point is {x, y} in metres. */
    public static BoundingBox enclosing(Iterable<double[]> points) {
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        int count = 0;
        for (double[] p : points) {
            minX = Math.min(minX, p[0]);
            minY = Math.min(minY, p[1]);
            maxX = Math.max(maxX, p[0]);
            maxY = Math.max(maxY, p[1]);
            count++;
        }
        if (count == 0) {
            throw new IllegalArgumentException("Cannot enclose an empty point set");
        }
        return new BoundingBox(minX, minY, maxX, maxY);
    }

    public BoundingBox bufferedBy(double bufferMeters) {
        if (!Double.isFinite(bufferMeters) || bufferMeters < 0) {
            throw new IllegalArgumentException("Buffer must be a finite, non-negative number of metres, got " + bufferMeters);
        }
        return new BoundingBox(minX - bufferMeters, minY - bufferMeters, maxX + bufferMeters, maxY + bufferMeters);
    }

    public boolean contains(double x, double y) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY;
    }

    public double widthMeters() {
        return maxX - minX;
    }

    public double heightMeters() {
        return maxY - minY;
    }
}
