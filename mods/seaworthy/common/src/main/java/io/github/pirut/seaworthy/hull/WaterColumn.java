package io.github.pirut.seaworthy.hull;

/** Probe a connected column from below. Only its last wet block needs a surface height query. */
public abstract class WaterColumn {
    /** Remember the last wet cell even when the next test is dry. */
    protected abstract boolean wet(int x, int y, int z);

    protected abstract double height(int x, int y, int z);

    private double surface(int x, int y, int z, int limit) {
        if (!wet(x, y, z)) return Double.NaN;
        while (y < limit && wet(x, y + 1, z)) y++;
        return y + height(x, y, z);
    }

    public final double surfaceAbove(double x, double y, double z) {
        int base = (int) Math.floor(y);
        return surface((int) Math.floor(x), base, (int) Math.floor(z), base + 48);
    }

    public final double submerged(double x, double bottom, double top, double z) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z), y = (int) Math.floor(bottom);
        if (top <= bottom) return wet(bx, y, bz) ? 1 : 0;
        // A block starting exactly at the top contributes no volume.
        double sea = surface(bx, y, bz, (int) Math.ceil(top) - 1);
        return Double.isNaN(sea) ? 0 : Math.clamp((sea - bottom) / (top - bottom), 0, 1);
    }
}
