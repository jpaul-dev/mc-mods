package io.github.pirut.seaworthy.hull;

import java.util.List;

/**
 * A basin that holds water independently below its lowest spillway. Cells are grouped by rising height.
 * The cumulative capacity excludes solid parts of blocks and liquid already present in the plot.
 */
public record Compartment(int anchor, int[] cells, int[] groupStart, int[] groupY, double[] cumulative,
                          List<Breach> breaches) {
    public boolean sealed() {
        return breaches.isEmpty();
    }

    public int size() {
        return cells.length;
    }

    public double capacity() {
        return cumulative[cumulative.length - 1];
    }

    public double surface(double volume) {
        if (volume <= 0) return groupY[0];
        if (volume >= capacity()) return groupY[groupY.length - 1] + 1.0;
        int g = layer(volume);
        return groupY[g] + fraction(g, volume);
    }

    public double fraction(int g, double volume) {
        double start = cumulative[g], end = cumulative[g + 1];
        return end > start ? Math.clamp((volume - start) / (end - start), 0, 1) : 0;
    }

    /** First layer with room for more water, or the layer count when full. */
    public int layer(double volume) {
        int lo = 0, hi = groupY.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (cumulative[mid + 1] <= volume) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    public int groupEnd(int g) {
        return g + 1 < groupStart.length ? groupStart[g + 1] : cells.length;
    }

    public int groupAt(int index) {
        int lo = 0, hi = groupStart.length - 1;
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (groupStart[mid] <= index) lo = mid;
            else hi = mid - 1;
        }
        return lo;
    }
}
