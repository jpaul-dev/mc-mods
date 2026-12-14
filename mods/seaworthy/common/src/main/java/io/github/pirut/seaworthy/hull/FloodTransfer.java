package io.github.pirut.seaworthy.hull;

/** Water follows plot cells across scans, even when a new block shifts the bounding box or divides a room. */
public final class FloodTransfer {
    private FloodTransfer() {}

    public static void remap(HullAnalysis.Result old, double[] volumes, HullAnalysis.Result next, double[] dest,
                             int dx, int dy, int dz, WaterPlane.Up up) {
        HullGrid src = old.grid(), dst = next.grid();
        float[] wet = null;
        for (int k = 0; k < volumes.length; k++) {
            if (volumes[k] <= 0) continue;
            Compartment c = old.compartments().get(k);
            if (wet == null) wet = new float[src.volume()];
            Flooding.wetness(src, c, volumes[k], up.x(), up.y(), up.z(), wet);
            double mapped = 0;
            int largest = -1;
            double largestCapacity = 0;
            for (int i : c.cells()) {
                int x = src.x(i) + dx, y = src.y(i) + dy, z = src.z(i) + dz;
                if (!dst.inBounds(x, y, z)) continue;
                int j = dst.index(x, y, z);
                int target = next.compartmentOf()[j];
                if (target < 0) {
                    // Water that now belongs to open sea is no longer trapped aboard.
                    if (next.outside()[j]) mapped += wet[i] * src.air(i);
                    continue;
                }
                double water = wet[i] * src.air(i);
                dest[target] += water;
                mapped += water;
                double capacity = next.compartments().get(target).capacity();
                if (capacity > largestCapacity) {
                    largest = target;
                    largestCapacity = capacity;
                }
            }
            // A patch or piece of equipment placed in a wet cell displaces the water upwards.
            if (largest >= 0) dest[largest] += volumes[k] - mapped;
        }
        for (int k = 0; k < dest.length; k++) {
            dest[k] = Math.clamp(dest[k], 0, next.compartments().get(k).capacity());
        }
    }
}
