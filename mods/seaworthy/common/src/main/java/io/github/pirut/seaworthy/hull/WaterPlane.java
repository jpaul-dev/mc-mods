package io.github.pirut.seaworthy.hull;

/**
 * Heights along world up, relative to the grid origin. A tipped tank fills low cells first. The
 * cumulative volume curve lets all the holes and spillways use the same head as the displaced air.
 */
public final class WaterPlane {
    public record Up(double x, double y, double z) {
        public static final Up LEVEL = new Up(0, 1, 0);

        public double centre(HullGrid g, int i) {
            return x * (g.x(i) + .5) + y * (g.y(i) + .5) + z * (g.z(i) + .5);
        }

        public double face(HullGrid g, Breach b) {
            return (centre(g, b.inside()) + centre(g, b.outside())) * .5;
        }

        /** Project the taller edge of this opening onto world up. Horizontal faces have zero span. */
        public double span(Breach b) {
            return switch (HullAnalysis.axis(b.direction())) {
                case 0 -> Math.max(Math.abs(y), Math.abs(z));
                case 1 -> Math.max(Math.abs(x), Math.abs(z));
                default -> Math.max(Math.abs(x), Math.abs(y));
            };
        }
    }

    /** One cache per immutable scan. A rolling ship invalidates the curves, a rising waterline does not. */
    public static final class Cache {
        private final HullAnalysis.Result hull;
        private final WaterPlane[] planes;
        private Up current;
        private final Apertures[] apertures;

        public Cache(HullAnalysis.Result hull) {
            this.hull = hull;
            planes = new WaterPlane[hull.compartments().size()];
            apertures = new Apertures[planes.length];
        }

        Apertures openings(int k) {
            if (apertures[k] == null) apertures[k] = new Apertures(hull.compartments().get(k));
            return apertures[k];
        }

        public WaterPlane get(int k, Up up) {
            if (!up.equals(current)) {
                java.util.Arrays.fill(planes, null);
                current = up;
            }
            if (planes[k] == null) planes[k] = new WaterPlane(hull.grid(), hull.compartments().get(k), up);
            return planes[k];
        }
    }

    /** Most openings on an open boat are dry deck cells. Only visit them in the solver when
     * the internal water reaches the lowest dry sill. Always retain the full list for outflow. */
    static final class Apertures {
        final int[] wet;
        int count;
        double lowestDry;

        Apertures(Compartment c) {
            wet = new int[c.breaches().size()];
        }

        void sample(HullGrid g, Compartment c, Up up, double[] outside) {
            count = 0;
            lowestDry = Double.POSITIVE_INFINITY;
            for (int i = 0; i < outside.length; i++) {
                if (!Double.isNaN(outside[i])) wet[count++] = i;
                else {
                    Breach b = c.breaches().get(i);
                    lowestDry = Math.min(lowestDry, up.face(g, b) - .5 * up.span(b));
                }
            }
        }
    }

    private static final int RESOLUTION = 128;
    private final Compartment c;
    private final HullGrid grid;
    private final Up up;
    private final int offset;
    private final double[] curve;

    public WaterPlane(HullGrid grid, Compartment c, Up up) {
        this.grid = grid;
        this.c = c;
        this.up = up;
        if (up.equals(Up.LEVEL) || c.capacity() == 0) {
            offset = 0;
            curve = null;
            return;
        }
        // Each cell contributes a ramp one metre high. Bucket the ramp endpoints, then integrate the
        // total cross section once. This is linear in hull size even when a ship turns on its side.
        int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
        int[] cells = c.cells();
        // Cells are in grid order. Within a continuous row the projected extremes are its two ends.
        for (int k = 0; k < cells.length;) {
            int i = cells[k++];
            while (k < cells.length && cells[k] == cells[k - 1] + 1) k++;
            int a = base(i), b = base(cells[k - 1]);
            min = Math.min(min, Math.min(a, b));
            max = Math.max(max, Math.max(a, b));
        }
        offset = min;
        curve = new double[max - min + RESOLUTION + 1];
        for (int k = 0; k < cells.length;) {
            int i = cells[k], x = grid.x(i);
            double y = up.y() * (grid.y(i) + .5), z = up.z() * (grid.z(i) + .5);
            do {
                int h = bucket(up.x() * (x++ + .5) + y + z) - offset;
                double air = grid.air(cells[k++]);
                curve[h] += air;
                curve[h + RESOLUTION] -= air;
            } while (k < cells.length && cells[k] == cells[k - 1] + 1);
        }
        double area = 0, v = 0;
        for (int k = 0; k < curve.length; k++) {
            area += curve[k];
            curve[k] = v;
            v += area / RESOLUTION;
        }
    }

    private int base(int i) {
        return bucket(up.centre(grid, i));
    }

    private static int bucket(double centre) {
        return (int) Math.round((centre - .5) * RESOLUTION);
    }

    public double fraction(double height, double centre) {
        double bottom = curve == null ? centre - .5 : (double) bucket(centre) / RESOLUTION;
        return Math.clamp(height - bottom, 0, 1);
    }

    public double height(double volume) {
        if (curve == null) return c.surface(volume);
        if (volume <= 0) return (double) offset / RESOLUTION;
        if (volume >= c.capacity()) return (double) (offset + curve.length - 1) / RESOLUTION;
        int lo = 0, hi = curve.length - 1;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (curve[mid] <= volume) lo = mid;
            else hi = mid;
        }
        return (offset + lo + (volume - curve[lo]) / (curve[hi] - curve[lo])) / RESOLUTION;
    }

    public void wetness(double volume, float[] out) {
        if (curve == null || volume <= 0 || volume >= c.capacity()) {
            Flooding.wetness(c, volume, out);
            return;
        }
        double h = height(volume);
        for (int i : c.cells()) out[i] = (float) Math.clamp(h - (double) base(i) / RESOLUTION, 0, 1);
    }
}
