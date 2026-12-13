package io.github.pirut.seaworthy.hull;

import org.junit.jupiter.api.Test;

import java.util.BitSet;
import java.util.Random;

import static io.github.pirut.seaworthy.hull.HullAnalysisTest.*;
import static org.junit.jupiter.api.Assertions.*;

class ProjectionTest {
    @Test
    void compressedRowsPreserveVolumeAndVisibleCellsThroughCapsize() {
        HullGrid g = new HullGrid(104, 12, 24);
        box(g, 1, 1, 1, 102, 10, 22, true);
        g.set(10, 2, 3, 0, .375f);
        g.set(14, 4, 3, HullGrid.FLUID);
        g.set(15, 4, 3, S);
        var hull = HullAnalysis.analyze(g, 2);
        var c = hull.compartments().getFirst();
        var cache = new WaterPlane.Cache(hull);
        Random random = new Random(748);
        for (int t = 0; t < 80; t++) {
            double angle = t * Math.PI / 20;
            double z = t < 40 ? 0 : t < 50 ? .0001 : .6;
            double r = Math.sqrt(1 - z * z);
            var up = new WaterPlane.Up(r * Math.sin(angle), r * Math.cos(angle), z);
            var plane = cache.get(0, up);
            double amount = c.capacity() * (t % 7 == 0 ? 1 : random.nextDouble());
            double h = plane.height(amount);
            BitSet actual = new BitSet(), expected = new BitSet(), visible = new BitSet(), surface = new BitSet();
            for (int i : plane.surfaceCells(h, amount == c.capacity(), actual)) visible.set(i);
            double total = 0;
            double radius = (Math.abs(up.x()) + Math.abs(up.y()) + Math.abs(up.z())) * .5;
            for (int i : c.cells()) {
                if (g.air(i) <= 0) continue;
                double centre = up.centre(g, i);
                double f = plane.fraction(h, centre);
                total += f * g.air(i);
                if (f >= 1) expected.set(i);
                if (h - centre > -radius && h - centre <= radius) surface.set(i);
            }
            assertEquals(amount, total, 1e-6);
            assertEquals(expected, actual);
            assertEquals(surface, visible);
        }
    }
}
