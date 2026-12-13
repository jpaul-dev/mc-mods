package io.github.pirut.seaworthy.hull;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WaterColumnTest {
    private static final class Column extends WaterColumn {
        int reads, heights, last;

        @Override
        protected boolean wet(int x, int y, int z) {
            assertEquals(-3, x);
            assertEquals(-1, z);
            reads++;
            if (y < -2 || y == 1) return false;
            last = y;
            return true;
        }

        @Override
        protected double height(int x, int y, int z) {
            heights++;
            assertEquals(last, y);
            return y == 0 ? .625 : 1;
        }
    }

    @Test
    void airGapSeparatesUpperWaterFromLowerFlow() {
        Column c = new Column();
        assertEquals(2.625 / 5, c.submerged(-2.1, -2, 3, -.1), 1e-12);
        assertEquals(4, c.reads);
        assertEquals(1, c.heights);
        assertEquals(.625, c.surfaceAbove(-2.1, -1.5, -.1));
        assertTrue(Double.isNaN(c.surfaceAbove(-2.1, 1.2, -.1)));
    }

    @Test
    void fractionalImmersionAndExactBlockEdges() {
        Column c = new Column();
        assertEquals(.5, c.submerged(-2.1, .5, .75, -.1));
        assertEquals(1, c.reads);
        assertEquals(1, c.submerged(-2.1, -1, 0, -.1));
        assertEquals(2, c.reads);
        assertEquals(0, c.submerged(-2.1, .75, 1, -.1));
        assertEquals(0, c.submerged(-2.1, 1, 2, -.1));
        assertEquals(3, c.heights);
    }
}
