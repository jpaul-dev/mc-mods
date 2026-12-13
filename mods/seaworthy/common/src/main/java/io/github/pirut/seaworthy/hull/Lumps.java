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
}
