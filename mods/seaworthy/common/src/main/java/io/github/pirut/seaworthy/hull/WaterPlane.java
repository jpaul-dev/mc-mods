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
        private final int[][] rows;
        private Up current;
        private final Apertures[] apertures;

        public Cache(HullAnalysis.Result hull) {
            this.hull = hull;
            planes = new WaterPlane[hull.compartments().size()];
            rows = new int[planes.length][];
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
            if (planes[k] == null) {
                Compartment c = hull.compartments().get(k);
                if (rows[k] == null) rows[k] = rows(hull.grid(), c);
                planes[k] = new WaterPlane(hull.grid(), c, up, rows[k]);
            }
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
    private final int[] rows;

    // Offsets into the sorted cell array. All cells of a run have the same free volume.
    private static int[] rows(HullGrid grid, Compartment room) {
        int[] cells = room.cells();
        HullAnalysis.IntList starts = new HullAnalysis.IntList();
        for (int i = 0; i < cells.length;) {
            starts.add(i);
            int first = cells[i++];
            while (i < cells.length && cells[i] == cells[i - 1] + 1 && grid.air(cells[i]) == grid.air(first)) i++;
        }
        starts.add(cells.length);
        return starts.toArray();
    }

    public WaterPlane(HullGrid grid, Compartment c, Up up) {
        this(grid, c, up, rows(grid, c));
    }

    private WaterPlane(HullGrid grid, Compartment c, Up up, int[] rows) {
        this.rows = rows;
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
        for (int r = 1; r < rows.length; r++) {
            int a = base(cells[rows[r - 1]]), b = base(cells[rows[r] - 1]);
            min = Math.min(min, Math.min(a, b));
            max = Math.max(max, Math.max(a, b));
        }
        offset = min;
        curve = new double[max - min + RESOLUTION + 1];
        for (int r = 1; r < rows.length; r++) {
            int first = cells[rows[r - 1]], length = rows[r] - rows[r - 1];
            double air = grid.air(first);
            if (air == 0) continue;
            // Consecutive equal rows project identically during pure roll.
            if (up.z() == 0) {
                int start = r;
                while (r + 1 < rows.length && rows[r + 1] - rows[r] == length
                        && cells[rows[r]] == cells[rows[r - 1]] + grid.sx
                        && grid.y(cells[rows[r]]) == grid.y(first) && grid.air(cells[rows[r]]) == grid.air(first)) r++;
                air *= r - start + 1;
            }
            double x = grid.x(first) + .5;
            double y = up.y() * (grid.y(first) + .5), z = up.z() * (grid.z(first) + .5);
            // Near level, several neighbours can land in one height bucket. Count them together.
            int a = bucket(up.x() * x + y + z);
            if (a == bucket(up.x() * (x + length - 1) + y + z)) {
                curve[a - min] += air * length;
                curve[a - min + RESOLUTION] -= air * length;
            } else {
                for (int j = 0; j < length; j++) {
                    int h = bucket(up.x() * (x + j) + y + z) - min;
                    curve[h] += air;
                    curve[h + RESOLUTION] -= air;
                }
            }
        }
        double area = 0, v = 0;
        for (int k = 0; k < curve.length; k++) {
            area += curve[k];
            curve[k] = v;
            v += area / RESOLUTION;
        }
    }

    /** Mark submerged runs in bulk and return only cells intersecting the visible water surface. */
    public int[] surfaceCells(double h, boolean saturated, java.util.BitSet full) {
        double radius = (Math.abs(up.x()) + Math.abs(up.y()) + Math.abs(up.z())) * .5;
        HullAnalysis.IntList visible = new HullAnalysis.IntList();
        for (int r = 1; r < rows.length; r++) {
            int first = c.cells()[rows[r - 1]], last = c.cells()[rows[r] - 1];
            if (grid.air(first) <= 0) continue;
            double a = up.centre(grid, first), b = up.centre(grid, last);
            if (saturated || h >= Math.max(a, b) + .505) full.set(first, last + 1);
            if (h > Math.max(a, b) + Math.max(radius, .505) || h <= Math.min(a, b) - radius) continue;
            for (int i = first; i <= last; i++) {
                double centre = up.centre(grid, i);
                if (fraction(h, centre) >= 1) full.set(i);
                double d = h - centre;
                if (d > -radius && d <= radius) visible.add(i);
            }
        }
        return visible.toArray();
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
