package io.github.pirut.seaworthy.hull;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Random;

import static io.github.pirut.seaworthy.hull.FloodingTest.outside;
import static io.github.pirut.seaworthy.hull.HullAnalysisTest.*;
import static org.junit.jupiter.api.Assertions.*;

class ShipSystemsTest {
    private static HullGrid ship() {
        HullGrid g = new HullGrid(11, 8, 7);
        box(g, 1, 1, 1, 9, 6, 5, true);
        return g;
    }

    @Test
    void shallowSideLeakDrainsBackToSill() {
        HullGrid g = ship();
        clear(g, 1, 3, 3);
        Compartment c = HullAnalysis.analyze(g, 2).compartments().getFirst();
        double v = Flooding.step(g, c, 0, outside(c, 3), 9.81, .6, .2);
        assertEquals(0, v);
        v = Flooding.step(g, c, v, outside(c, 3.1), 9.81, .6, .2);
        assertTrue(v > 0 && v < .05);
        v = Flooding.step(g, c, 60, outside(c, Double.NaN), 9.81, 60, 10);
        assertEquals(21, v, 1e-7);
    }

    @Test
    void twiceTheAreaAdmitsTwiceTheFlowAndDepthAddsPressure() {
        HullGrid g = ship();
        clear(g, 1, 3, 3);
        Compartment one = HullAnalysis.analyze(g, 2).compartments().getFirst();
        double v = Flooding.step(g, one, 0, outside(one, 4), 9.81, .6, .2);
        assertTrue(Flooding.step(g, one, 0, outside(one, 6), 9.81, .6, .2) > v);
        clear(g, 1, 3, 2);
        Compartment two = HullAnalysis.analyze(g, 2).compartments().getFirst();
        assertEquals(2 * v, Flooding.step(g, two, 0, outside(two, 4), 9.81, .6, .2), 1e-9);
    }

    @Test
    void fastLeaksCannotOvershootOrOscillateAroundTheWaterline() {
        HullGrid g = ship();
        clear(g, 3, 1, 3);
        Compartment c = HullAnalysis.analyze(g, 2).compartments().getFirst();
        for (double start : new double[]{0, c.capacity()}) {
            double v = start;
            for (int t = 0; t < 20; t++) {
                double before = c.surface(v) - 2.013;
                v = Flooding.step(g, c, v, outside(c, 2.013), 9.81, 60, .2);
                double after = c.surface(v) - 2.013;
                assertTrue(Math.abs(after) <= Math.abs(before) + 1e-9);
                assertTrue(before * after >= -1e-9);
            }
            assertEquals(2.013, c.surface(v), 1e-8);
        }
    }

    @Test
    void sealingStopsTheLeakAndPumpingRestoresLift() {
        HullGrid g = ship();
        clear(g, 1, 2, 3);
        HullAnalysis.Result leaking = HullAnalysis.analyze(g, 2);
        double[] v = {0};
        for (int t = 0; t < 10; t++) Flooding.advance(leaking, v, new double[][]{{5}}, WaterPlane.Up.LEVEL, 9.81, .6, .2);
        assertTrue(v[0] > 0);
        HullAnalysis.Result patched = HullAnalysis.analyze(ship(), 2);
        double[] saved = {0};
        FloodTransfer.remap(leaking, v, patched, saved, 0, 0, 0, WaterPlane.Up.LEVEL);
        Flooding.advance(patched, saved, new double[][]{{}}, WaterPlane.Up.LEVEL, 9.81, .6, 60);
        assertEquals(v[0], saved[0], 1e-6);
        checkDisplacement(patched, saved[0]);
        saved[0] = Flooding.pump(saved[0], 16, 1);
        assertEquals(0, saved[0]);
        checkDisplacement(patched, saved[0]);
    }

    private static void checkDisplacement(HullAnalysis.Result r, double volume) {
        Compartment c = r.compartments().getFirst();
        float[] wet = new float[r.grid().volume()];
        Flooding.wetness(c, volume, wet);
        Lumps l = Lumps.build(r, wet, Lumps.sizeFor(r, 64));
        double air = 0, water = 0;
        for (int i = 0; i < l.count; i++) {
            air += l.air[i];
            water += l.water[i];
        }
        assertEquals(c.capacity() - volume, air, 1e-4);
        assertEquals(volume, water, 1e-4);
    }

    @Test
    void partialBlocksAndWaterloggedCellsCannotProvideFreeLiftOrExtraBallast() {
        HullGrid g = ship();
        g.set(3, 2, 3, 1, .5f);
        g.set(4, 2, 3, HullGrid.FLUID);
        HullAnalysis.Result r = HullAnalysis.analyze(g, 2);
        Compartment c = r.compartments().getFirst();
        assertEquals(82.5, c.capacity());
        assertEquals(2.5, c.surface(9.75));
        for (double v : new double[]{0, .01, 9.75, 19.5, 82.5}) checkDisplacement(r, v);
    }

    @Test
    void openDeckDoesNotBypassAnInternalWall() {
        HullGrid g = new HullGrid(11, 8, 7);
        box(g, 1, 1, 1, 9, 6, 5, false);
        for (int z = 2; z <= 4; z++) for (int y = 2; y <= 4; y++) g.set(5, y, z, S);
        clear(g, 3, 1, 3);
        HullAnalysis.Result r = HullAnalysis.analyze(g, 2);
        assertEquals(2, r.compartments().size());
        double[] v = {0, 0};
        double[][] out = r.compartments().stream().map(c -> outside(c, 4.5)).toArray(double[][]::new);
        for (int t = 0; t < 500; t++) Flooding.advance(r, v, out, WaterPlane.Up.LEVEL, 9.81, .6, .2);
        assertEquals(22.5, v[0], 1e-5);
        assertEquals(0, v[1]);
    }

    @Test
    void spillwaysConserveWaterEvenAtHighSpeed() {
        HullGrid g = ship();
        for (int z = 2; z <= 4; z++) g.set(5, 2, z, S);
        HullAnalysis.Result r = HullAnalysis.analyze(g, 2);
        double[] v = {0, 20};
        for (int i = 0; i < 100; i++) {
            Flooding.advance(r, v, new double[][]{{}, {}}, WaterPlane.Up.LEVEL, 9.81, 60, .2);
            assertEquals(20, v[0] + v[1], 1e-8);
        }
        assertEquals(r.compartments().get(0).surface(v[0]), r.compartments().get(1).surface(v[1]), 1e-7);
    }

    @Test
    void rescanSplitsWaterByActualLowSideAndPreservesDisplacedWater() {
        HullAnalysis.Result old = HullAnalysis.analyze(ship(), 2);
        HullGrid g = new HullGrid(12, 8, 7);
        box(g, 2, 1, 1, 10, 6, 5, true);
        for (int y = 2; y < 6; y++) for (int z = 2; z <= 4; z++) g.set(6, y, z, S);
        HullAnalysis.Result split = HullAnalysis.analyze(g, 2);
        double[] v = {0, 0};
        FloodTransfer.remap(old, new double[]{20}, split, v, 1, 0, 0, new WaterPlane.Up(.6, .8, 0));
        assertEquals(20, v[0] + v[1], 1e-5);
        assertTrue(v[0] > v[1] * 2);
        double[] merged = {0};
        FloodTransfer.remap(split, v, old, merged, -1, 0, 0, WaterPlane.Up.LEVEL);
        assertEquals(20, merged[0], 1e-5);
    }

    @Test
    void longShallowDeckRespectsForceBudget() {
        HullGrid g = new HullGrid(405, 5, 19);
        box(g, 1, 1, 1, 403, 3, 17, true);
        HullAnalysis.Result r = HullAnalysis.analyze(g, 2);
        Lumps l = Lumps.build(r, new float[g.volume()], Lumps.sizeFor(r, 64));
        assertTrue(l.count <= 64);
        for (float h : l.halfHeight) assertEquals(.5f, h);
        checkDisplacement(r, 0);
    }

    @Test
    void rotatedWaterConservesVolumeAndSurfaceStaysInsideCells() {
        HullGrid g = ship();
        Compartment c = HullAnalysis.analyze(g, 2).compartments().getFirst();
        Random random = new Random(1731);
        float[] wet = new float[g.volume()];
        for (int t = 0; t < 200; t++) {
            double angle = t * Math.PI / 100;
            WaterPlane.Up up = new WaterPlane.Up(Math.sin(angle) * .6, Math.cos(angle), Math.sin(angle) * .8);
            WaterPlane plane = new WaterPlane(g, c, up);
            double v = random.nextDouble() * c.capacity();
            Arrays.fill(wet, 0);
            plane.wetness(v, wet);
            double sum = 0;
            WaterSection section = new WaterSection(up);
            for (int i : c.cells()) {
                sum += wet[i];
                double h = plane.height(v) - up.centre(g, i);
                int n = section.cut(h);
                assertTrue(n <= 6);
                for (int j = 0; j < n; j++) {
                    double[] p = section.corner(j);
                    for (double axis : p) assertTrue(Math.abs(axis) <= .50000001);
                    assertEquals(h, p[0] * up.x() + p[1] * up.y() + p[2] * up.z(), 1e-8);
                }
            }
            assertEquals(v, sum, 1e-4);
        }
    }

    @Test
    void aPunctureDoesNotEraseTheAirInANarrowPontoon() {
        HullGrid g = new HullGrid(10, 5, 5);
        box(g, 1, 1, 1, 8, 3, 3, true);
        clear(g, 1, 2, 2);
        HullAnalysis.Result r = HullAnalysis.analyze(g, 2);
        assertEquals(6, r.interiorCells());
        assertEquals(1, r.compartments().getFirst().breaches().size());
        clear(g, 8, 2, 2);
        assertEquals(0, HullAnalysis.analyze(g, 2).interiorCells(), "an open-ended tunnel is sea");
    }

    @Test
    void aSingleCellKeelHoleDoesNotEraseANarrowVerticalTank() {
        HullGrid g = new HullGrid(5, 10, 5);
        box(g, 1, 1, 1, 3, 8, 3, true);
        clear(g, 2, 1, 2);
        HullAnalysis.Result r = HullAnalysis.analyze(g, 2);
        assertEquals(6, r.interiorCells());
        assertEquals(1, r.compartments().getFirst().breaches().size());
    }
}
