package org.matsim.prepare.osm;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BoundingBoxTest {

    @Test
    void enclosingCoversAllPoints() {
        BoundingBox box = BoundingBox.enclosing(List.of(
                new double[]{10, 20}, new double[]{-5, 40}, new double[]{30, -1}));
        assertEquals(new BoundingBox(-5, -1, 30, 40), box);
        assertEquals(35.0, box.widthMeters());
        assertEquals(41.0, box.heightMeters());
    }

    @Test
    void bufferGrowsEverySide() {
        BoundingBox box = new BoundingBox(0, 0, 10, 10).bufferedBy(5);
        assertEquals(new BoundingBox(-5, -5, 15, 15), box);
    }

    @Test
    void containsIsInclusiveOnTheBorder() {
        BoundingBox box = new BoundingBox(0, 0, 10, 10);
        assertTrue(box.contains(0, 10));
        assertTrue(box.contains(5, 5));
        assertFalse(box.contains(10.001, 5));
    }

    @Test
    void emptyPointSetIsRejected() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> BoundingBox.enclosing(List.of()));
        assertTrue(e.getMessage().contains("empty"));
    }

    @Test
    void negativeOrNanBufferIsRejected() {
        BoundingBox box = new BoundingBox(0, 0, 1, 1);
        assertThrows(IllegalArgumentException.class, () -> box.bufferedBy(-1));
        assertThrows(IllegalArgumentException.class, () -> box.bufferedBy(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> box.bufferedBy(Double.POSITIVE_INFINITY));
    }

    @Test
    void invertedBoxIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new BoundingBox(1, 0, 0, 1));
    }
}
