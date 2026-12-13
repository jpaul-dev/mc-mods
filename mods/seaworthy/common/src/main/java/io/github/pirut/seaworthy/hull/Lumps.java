package io.github.pirut.seaworthy.hull;

/**
 * The hull's air and floodwater, gathered into cubes of {@code size} blocks so buoyancy costs the same for a
 * dinghy and a battleship. Each lump has the centre and amount of its dry air (which pushes the ship up when it is
 * under water) and of its floodwater (which only weighs the ship down when it is above the water outside).
 *
 * <p>Positions are cell centres in grid coordinates.
 */
public final class Lumps {
    public final int count;
    public final float[] x, y, z;
    public final float[] air;
    public final float[] wx, wy, wz;
    public final float[] water;
    /** Half the height of a lump, in blocks: how far above and below its centre it reaches. */
    public final float[] halfHeight;

    private Lumps(int count) {
        this.count = count;
        halfHeight = new float[count];
        x = new float[count];
        y = new float[count];
        z = new float[count];
        air = new float[count];
        wx = new float[count];
        wy = new float[count];
        wz = new float[count];
        water = new float[count];
    }

    public static final Lumps NONE = new Lumps(0);

    /** Bound the actual number of samples even for long, thin hulls and sparse decks. */
    public static int sizeFor(HullAnalysis.Result result, int maxLumps) {
        if (result.interiorCells() <= maxLumps) return 1;
        HullGrid g = result.grid();
        int size = 2;
        while ((long) Math.ceilDiv(g.sx, size) * Math.ceilDiv(g.sy, size) * Math.ceilDiv(g.sz, size) > maxLumps) {
            size++;
        }
        return size;
    }

    /**
     * @param wet how much of each cell is flooded, 0 to 1 (see {@link Flooding#wetness}); the rest is dry air
     */
    public static Lumps build(HullAnalysis.Result result, float[] wet, int size) {
        HullGrid g = result.grid();
        int lx = (g.sx + size - 1) / size, ly = (g.sy + size - 1) / size, lz = (g.sz + size - 1) / size;
        int cells = size == 1 ? result.interiorCells() : lx * ly * lz;
        int single = 0;
        int[] minY = new int[cells], maxY = new int[cells];
        java.util.Arrays.fill(minY, Integer.MAX_VALUE);
        double[] ax = new double[cells], ay = new double[cells], az = new double[cells], av = new double[cells];
        double[] bx = new double[cells], by = new double[cells], bz = new double[cells], bv = new double[cells];
        for (Compartment c : result.compartments()) {
            for (int i : c.cells()) {
                int x = g.x(i), y = g.y(i), z = g.z(i);
                int l = size == 1 ? single++ : ((y / size) * lz + z / size) * lx + x / size;
                if (g.air(i) <= 0) continue;
                minY[l] = Math.min(minY[l], y);
                maxY[l] = Math.max(maxY[l], y);
                double w = g.air(i) * wet[i];
                if (w > 0) {
                    bx[l] += (x + 0.5) * w;
                    by[l] += (y + 0.5) * w;
                    bz[l] += (z + 0.5) * w;
                    bv[l] += w;
                }
                double a = g.air(i) - w;
                if (a > 0) {
                    ax[l] += (x + 0.5) * a;
                    ay[l] += (y + 0.5) * a;
                    az[l] += (z + 0.5) * a;
                    av[l] += a;
                }
            }
        }
        int used = 0;
        for (int l = 0; l < cells; l++) if (av[l] > 0 || bv[l] > 0) used++;
        Lumps out = new Lumps(used);
        int k = 0;
        for (int l = 0; l < cells; l++) {
            if (av[l] <= 0 && bv[l] <= 0) continue;
            out.halfHeight[k] = (maxY[l] - minY[l] + 1) * .5f;
            if (av[l] > 0) {
                out.x[k] = (float) (ax[l] / av[l]);
                out.y[k] = (float) (ay[l] / av[l]);
                out.z[k] = (float) (az[l] / av[l]);
                out.air[k] = (float) av[l];
            }
            if (bv[l] > 0) {
                out.wx[k] = (float) (bx[l] / bv[l]);
                out.wy[k] = (float) (by[l] / bv[l]);
                out.wz[k] = (float) (bz[l] / bv[l]);
                out.water[k] = (float) bv[l];
            }
            k++;
        }
        return out;
    }

    /**
     * Geometry fixed for a scan. Split x rows at cube and free-volume boundaries. At runtime only
     * rows crossed by the surface need individual cells. Scratch arrays stay on the game thread.
     */
    public static final class Plan {
        private final HullAnalysis.Result hull;
        private final int[] starts, lengths, bins, roomStart;
        private final double[] ax, ay, az, av, bx, by, bz, bv;
        private final Lumps result;

        public Plan(HullAnalysis.Result hull, int limit) {
            this.hull = hull;
            HullGrid g = hull.grid();
            int size = sizeFor(hull, limit);
            int lx = Math.ceilDiv(g.sx, size), lz = Math.ceilDiv(g.sz, size);
            int n = size == 1 ? hull.interiorCells() : lx * Math.ceilDiv(g.sy, size) * lz;
            int[] ids = new int[n];
            java.util.Arrays.fill(ids, -1);
            HullAnalysis.IntList first = new HullAnalysis.IntList(), len = new HullAnalysis.IntList();
            HullAnalysis.IntList bin = new HullAnalysis.IntList();
            roomStart = new int[hull.compartments().size() + 1];
            int count = 0;
            for (int k = 0; k < hull.compartments().size(); k++) {
                int[] cells = hull.compartments().get(k).cells();
                for (int j = 0; j < cells.length;) {
                    int i = cells[j++];
                    if (g.air(i) == 0) continue;
                    int x = g.x(i);
                    int l = size == 1 ? count : (g.y(i) / size * lz + g.z(i) / size) * lx + x / size;
                    if (ids[l] < 0) ids[l] = count++;
                    int end = i + size - x % size;
                    while (j < cells.length && cells[j] < end && cells[j] == cells[j - 1] + 1
                            && g.air(cells[j]) == g.air(i)) j++;
                    first.add(i);
                    len.add(cells[j - 1] - i + 1);
                    bin.add(ids[l]);
                }
                roomStart[k + 1] = first.size;
            }
            starts = first.toArray();
            lengths = len.toArray();
            bins = bin.toArray();
            ax = new double[count]; ay = new double[count]; az = new double[count]; av = new double[count];
            bx = new double[count]; by = new double[count]; bz = new double[count]; bv = new double[count];
            result = new Lumps(count);
            int[] min = new int[count], max = new int[count];
            java.util.Arrays.fill(min, Integer.MAX_VALUE);
            for (int j = 0; j < starts.length; j++) {
                int i = starts[j], l = bins[j];
                double volume = (double) g.air(i) * lengths[j];
                min[l] = Math.min(min[l], g.y(i));
                max[l] = Math.max(max[l], g.y(i));
                av[l] += volume;
                ax[l] += (g.x(i) + lengths[j] * .5) * volume;
                ay[l] += (g.y(i) + .5) * volume;
                az[l] += (g.z(i) + .5) * volume;
            }
            for (int l = 0; l < count; l++) result.halfHeight[l] = (max[l] - min[l] + 1) * .5f;
        }

        /** The returned buffers are reused. Only the resulting force sample crosses into the physics thread. */
        public Lumps update(double[] volumes, WaterPlane.Up up, WaterPlane.Cache cache, java.util.BitSet full) {
            full.clear();
            java.util.Arrays.fill(bx, 0);
            java.util.Arrays.fill(by, 0);
            java.util.Arrays.fill(bz, 0);
            java.util.Arrays.fill(bv, 0);
            HullGrid g = hull.grid();
            for (int k = 0; k < volumes.length; k++) {
                if (volumes[k] <= 0) continue;
                boolean saturated = volumes[k] >= hull.compartments().get(k).capacity();
                WaterPlane plane = saturated ? null : cache.get(k, up);
                double h = saturated ? Double.POSITIVE_INFINITY : plane.height(volumes[k]);
                for (int j = roomStart[k]; j < roomStart[k + 1]; j++) {
                    int i = starts[j], length = lengths[j], l = bins[j];
                    double x = g.x(i) + .5, y = g.y(i) + .5, z = g.z(i) + .5;
                    double yTerm = up.y() * y, zTerm = up.z() * z;
                    double a = up.x() * x + yTerm + zTerm;
                    double b = up.x() * (x + length - 1) + yTerm + zTerm;
                    if (h <= Math.min(a, b) - .505) continue;
                    double w = 0, wx = 0;
                    if (h >= Math.max(a, b) + .505) {
                        full.set(i, i + length);
                        w = (double) length * g.air(i);
                        wx = w * (x + (length - 1) * .5);
                    } else {
                        for (int d = 0; d < length; d++) {
                            double fraction = plane.fraction(h, up.x() * (x + d) + yTerm + zTerm);
                            if (fraction >= 1) full.set(i + d);
                            double water = fraction * g.air(i);
                            w += water;
                            wx += water * (x + d);
                        }
                    }
                    bv[l] += w;
                    bx[l] += wx;
                    by[l] += y * w;
                    bz[l] += z * w;
                }
            }
            for (int l = 0; l < result.count; l++) {
                double water = bv[l], air = av[l] - water;
                result.water[l] = (float) water;
                result.air[l] = (float) Math.max(air, 0);
                if (water > 0) {
                    result.wx[l] = (float) (bx[l] / water);
                    result.wy[l] = (float) (by[l] / water);
                    result.wz[l] = (float) (bz[l] / water);
                }
                if (air > 0) {
                    result.x[l] = (float) ((ax[l] - bx[l]) / air);
                    result.y[l] = (float) ((ay[l] - by[l]) / air);
                    result.z[l] = (float) ((az[l] - bz[l]) / air);
                }
            }
            return result;
        }
    }
}
