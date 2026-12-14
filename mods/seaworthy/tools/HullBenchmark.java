import io.github.pirut.seaworthy.hull.*;

import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Locale;

/** Isolated Java 21 CPU and allocation probe. No world queries, graphics or Sable calls. */
public final class HullBenchmark {
    private static volatile Object result;

    public static void main(String[] args) {
        run(15, 9, 11, 3000);
        run(100, 16, 32, 240);
        run(200, 32, 64, 60);
    }

    private static void run(int x, int y, int z, int n) {
        HullGrid g = new HullGrid(x + 2, y + 2, z + 2);
        for (int i = 1; i <= x; i++)
            for (int j = 1; j <= y; j++)
                for (int k = 1; k <= z; k++)
                    if (i == 1 || i == x || j == 1 || k == 1 || k == z)
                        g.set(i, j, k, HullGrid.SOLID | HullGrid.FACE_MASK);
        g.set(x / 2, 1, z / 2, 0);
        HullAnalysis.Result r = HullAnalysis.analyze(g, 2);
        Compartment c = r.compartments().getFirst();
        System.out.printf("%dx%dx%d (%d interior cells)%n", x, y, z, c.size());
        double[][] sea = {new double[c.breaches().size()]};
        Arrays.fill(sea[0], Double.NaN);
        for (int i = 0; i < sea[0].length; i++)
            if (c.breaches().get(i).direction() == 0) sea[0][i] = y * .7;

        measure("scan + plan", n / 2, () -> result = new Lumps.Plan(HullAnalysis.analyze(g, 2), 4096));
        double[] v = {0};
        Lumps.Plan plan = new Lumps.Plan(r, 4096);
        WaterPlane.Cache cache = new WaterPlane.Cache(r);
        BitSet full = new BitSet();
        for (String motion : new String[]{"steady", "rolling", "roll + pitch"}) {
            int[] frame = {0};
            measure(motion, n, () -> {
                double t = ++frame[0] * .05;
                double angle = .08 + (motion.equals("steady") ? 0 : .02 * Math.sin(t));
                double pitch = motion.equals("roll + pitch") ? .05 * Math.cos(.7 * t) : 0;
                var up = new WaterPlane.Up(Math.sin(angle) * Math.cos(pitch), Math.cos(angle) * Math.cos(pitch), Math.sin(pitch));
                v[0] = .2 * c.capacity();
                Flooding.advance(r, v, sea, up, 9.81, .6, .2, cache);
                result = plan.update(v, up, cache, full);
            });
        }
    }

    private static void measure(String stage, int n, Runnable operation) {
        for (int i = 0; i < n; i++) operation.run();
        var mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long[] times = new long[n];
        long id = Thread.currentThread().threadId(), mem = mx.getThreadAllocatedBytes(id);
        for (int i = 0; i < n; i++) {
            long start = System.nanoTime();
            operation.run();
            times[i] = System.nanoTime() - start;
        }
        long bytes = (mx.getThreadAllocatedBytes(id) - mem) / n;
        Arrays.sort(times);
        System.out.printf(Locale.ROOT, "%s median %.3f ms, p95 %.3f ms, %,d bytes/op%n",
                stage, times[n / 2] / 1e6, times[n * 95 / 100] / 1e6, bytes);
    }
}
