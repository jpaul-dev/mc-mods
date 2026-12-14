package io.github.pirut.seaworthy.hull;

/**
 * Horizontal cut of a rotated unit cube. Clip the square on the dominant axis to the two remaining
 * cell faces. A section has at most six corners. Buffers are reused across all blocks in a frame.
 */
public final class WaterSection {
    private final double[][] a = new double[8][3], b = new double[8][3];
    private final int x, y, z;
    private final double sx, sz, vertical;
    private int count;
    private double lastHeight = Double.NaN;

    public WaterSection(WaterPlane.Up up) {
        double[] u = {up.x(), up.y(), up.z()};
        int best = 1;
        for (int k = 0; k < 3; k++) if (Math.abs(u[k]) > Math.abs(u[best])) best = k;
        y = best;
        x = (y + 2) % 3;
        z = (y + 1) % 3;
        vertical = u[y];
        sx = -u[x] / vertical;
        sz = -u[z] / vertical;
    }

    /** Height relative to the centre of this cell, in world metres. */
    public int cut(double h) {
        if (lastHeight == h) return count;
        lastHeight = h;
        double base = h / vertical;
        for (int k = 0; k < 4; k++) {
            double[] p = a[k];
            p[x] = k < 2 ? -.5 : .5;
            p[z] = k == 0 || k == 3 ? -.5 : .5;
            p[y] = base + p[x] * sx + p[z] * sz;
        }
        // The entire square fits between the remaining two faces.
        if (Math.abs(base) + .5 * (Math.abs(sx) + Math.abs(sz)) < .5) {
            count = 4;
            return count;
        }
        count = clip(a, b, 4, -1);
        count = clip(b, a, count, 1);
        return count;
    }

    private int clip(double[][] src, double[][] dest, int n, int side) {
        int result = 0;
        for (int i = 0; i < n; i++) {
            double[] p = src[i], q = src[(i + 1) % n];
            double d = p[y] * side - .5, e = q[y] * side - .5;
            if (d <= 0) System.arraycopy(p, 0, dest[result++], 0, 3);
            if (d * e < 0) {
                double t = d / (d - e);
                double[] v = dest[result++];
                for (int k = 0; k < 3; k++) v[k] = p[k] + (q[k] - p[k]) * t;
            }
        }
        return result;
    }

    public double[] corner(int index) {
        return a[vertical > 0 ? index : count - 1 - index];
    }

    public double u(int index) {
        return corner(index)[x] + .5;
    }

    public double v(int index) {
        return corner(index)[z] + .5;
    }
}
