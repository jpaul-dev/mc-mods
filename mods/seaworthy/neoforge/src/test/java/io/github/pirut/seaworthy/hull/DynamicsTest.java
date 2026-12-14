package io.github.pirut.seaworthy.hull;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.BitSet;
import java.util.Random;

import static io.github.pirut.seaworthy.hull.HullAnalysisTest.*;
import static org.junit.jupiter.api.Assertions.*;

class DynamicsTest {
    @Test
    void rowPlanMatchesIndividualCellsThroughRollDrainAndRefill() {
        HullGrid g = new HullGrid(42, 14, 17);
        box(g, 1, 1, 1, 40, 12, 15, true);
        for (int z = 2; z < 15; z++) for (int y = 2; y < 8; y++) g.set(21, y, z, S);
        g.set(11, 2, 5, 1, .5f);
        g.set(14, 3, 3, HullGrid.FLUID);
        HullAnalysis.Result hull = HullAnalysis.analyze(g, 2);
        assertEquals(2, hull.compartments().size());
        Random random = new Random(633);
        for (int budget : new int[]{64, 1024, 65536}) {
            Lumps.Plan plan = new Lumps.Plan(hull, budget);
            WaterPlane.Cache cache = new WaterPlane.Cache(hull);
            BitSet full = new BitSet();
            for (int n = 0; n < 36; n++) {
                double angle = n * Math.PI / 18;
                WaterPlane.Up up = n % 5 == 0 ? WaterPlane.Up.LEVEL :
                        new WaterPlane.Up(.8 * Math.sin(angle), Math.cos(angle), .6 * Math.sin(angle));
                double[] v = new double[2];
                float[] wet = new float[g.volume()];
                for (int k = 0; k < v.length; k++) {
                    Compartment c = hull.compartments().get(k);
                    v[k] = c.capacity() * (n % 4 == 0 ? 0 : n % 4 == 1 ? 1 : random.nextDouble());
                    Flooding.wetness(g, c, v[k], up.x(), up.y(), up.z(), wet);
                }
                Lumps fast = plan.update(v, up, cache, full);
                Lumps slow = Lumps.build(hull, wet, Lumps.sizeFor(hull, budget));
                assertTrue(fast.count <= budget);
                assertEquals(slow.count, fast.count);
                for (int i = 0; i < wet.length; i++) {
                    if (g.air(i) > 0 && (wet[i] == 1) != full.get(i)) fail("wrong mask at " + i);
                }
                double[] expected = moments(slow), actual = moments(fast);
                for (int j = 0; j < expected.length; j++)
                    assertEquals(expected[j], actual[j], .0001 + Math.abs(expected[j]) * 1e-6);
            }
        }
    }

    private static double[] moments(Lumps l) {
        double[] out = new double[8];
        for (int i = 0; i < l.count; i++) {
            double a = l.air[i], b = l.water[i];
            out[0] += a;
            out[1] += a * l.x[i];
            out[2] += a * l.y[i];
            out[3] += a * l.z[i];
            out[4] += b;
            out[5] += b * l.wx[i];
            out[6] += b * l.wy[i];
            out[7] += b * l.wz[i];
        }
        return out;
    }

    @Test
    void dryDeckStillDrainsWhenTheShipRollsAndRefillsWhenSubmerged() {
        HullGrid g = new HullGrid(30, 12, 14);
        box(g, 1, 1, 1, 28, 10, 12, false);
        clear(g, 5, 1, 5);
        HullAnalysis.Result hull = HullAnalysis.analyze(g, 2);
        Compartment c = hull.compartments().getFirst();
        WaterPlane.Cache cache = new WaterPlane.Cache(hull);
        double[][] outside = {new double[c.breaches().size()]};
        double[] v = {c.capacity() * .8};
        for (int t = 0; t < 50; t++) {
            Arrays.fill(outside[0], t % 3 == 0 ? 12 : Double.NaN);
            WaterPlane.Up up = t % 2 == 0 ? WaterPlane.Up.LEVEL : new WaterPlane.Up(1, 0, 0);
            if (up == WaterPlane.Up.LEVEL) {
                double expected = Flooding.step(g, c, v[0], outside[0], 9.81, .6, .2);
                Flooding.advance(hull, v, outside, up, 9.81, .6, .2, cache);
                assertEquals(expected, v[0], 1e-8);
            } else {
                double before = v[0];
                Flooding.advance(hull, v, outside, up, 9.81, .6, .2, cache);
                if (t % 3 != 0 && before > 0) assertTrue(v[0] < before);
            }
        }
    }
}
