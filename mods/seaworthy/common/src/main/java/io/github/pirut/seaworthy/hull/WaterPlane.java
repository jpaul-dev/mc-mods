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
        for (int i : c.cells()) {
            int h = base(i);
            min = Math.min(min, h);
            max = Math.max(max, h);
        }
        offset = min;
        curve = new double[max - min + RESOLUTION + 1];
        for (int i : c.cells()) {
            int k = base(i) - offset;
            curve[k] += grid.air(i);
            curve[k + RESOLUTION] -= grid.air(i);
        }
        double area = 0, v = 0;
        for (int k = 0; k < curve.length; k++) {
            area += curve[k];
            curve[k] = v;
            v += area / RESOLUTION;
        }
    }

    private int base(int i) {
        return (int) Math.round((up.centre(grid, i) - .5) * RESOLUTION);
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
