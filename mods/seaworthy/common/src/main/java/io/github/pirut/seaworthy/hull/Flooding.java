package io.github.pirut.seaworthy.hull;

import java.util.List;

/**
 * Water coming in through breaches, and going back out.
 *
 * <p>Each breach is a one-square-metre hole. Water flows through it at Torricelli's speed, {@code sqrt(2 g h)},
 * times a discharge coefficient, where {@code h} is the difference between the water level outside and inside
 * (measured from the hole when the water on one side is below it). So a hole deep under the waterline floods fast,
 * a hole just under it trickles, and the flow slows down as the compartment fills up to the level outside.
 */
public final class Flooding {
    private static final int SUB_STEPS = 4;

    private Flooding() {
    }

    /** Outside levels and the internal surface use the same world-up coordinates, relative to the grid. */
    public static void advance(HullAnalysis.Result hull, double[] volumes, double[][] outside, WaterPlane.Up up,
                               double gravity, double discharge, double seconds) {
        advance(hull, volumes, outside, up, gravity, discharge, seconds, new WaterPlane.Cache(hull));
    }

    public static void advance(HullAnalysis.Result hull, double[] volumes, double[][] outside, WaterPlane.Up up,
                               double gravity, double discharge, double seconds, WaterPlane.Cache cache) {
        if (discharge <= 0 || seconds <= 0) return;
        HullGrid grid = hull.grid();
        List<Compartment> rooms = hull.compartments();
        for (int i = 0; i < rooms.size(); i++) {
            Compartment c = rooms.get(i);
            if (!c.sealed()) cache.openings(i).sample(grid, c, up, outside[i]);
        }
        double scale = discharge * Math.sqrt(2 * gravity) * seconds / SUB_STEPS;
        for (int s = 0; s < SUB_STEPS; s++) {
            for (int i = 0; i < rooms.size(); i++) {
                Compartment c = rooms.get(i);
                if (c.sealed()) continue;
                volumes[i] = exchange(grid, c, volumes[i], outside[i], cache.get(i, up), up, scale, cache.openings(i));
            }
            for (HullAnalysis.Spill spill : hull.spills()) {
                int a = spill.a(), b = spill.b();
                if (volumes[a] == 0 && volumes[b] == 0) continue;
                double ha = cache.get(a, up).height(volumes[a]), hb = cache.get(b, up).height(volumes[b]);
                if (ha < hb) {
                    int tmp = a; a = b; b = tmp;
                    double h = ha; ha = hb; hb = h;
                }
                double span = up.span(spill.face());
                double sill = up.face(grid, spill.face()) - .5 * span;
                double transfer = scale * flow(sill, span, ha, hb);
                transfer = Math.min(transfer, Math.min(volumes[a], rooms.get(b).capacity() - volumes[b]));
                if (transfer <= 0) continue;
                // Stop at equal pressure or the sill. Never empty the protected part of the source
                // or transfer the same water twice when several faces share a partition.
                double lo = 0, hi = transfer;
                for (int j = 0; j < 32; j++) {
                    if (cache.get(a, up).height(volumes[a] - transfer) >= Math.max(sill, cache.get(b, up).height(volumes[b] + transfer))) {
                        lo = transfer;
                        if (lo == hi) break;
                    } else {
                        hi = transfer;
                    }
                    transfer = (lo + hi) * .5;
                }
                volumes[a] -= lo;
                volumes[b] += lo;
            }
        }
    }

    /** Integrate sqrt(head) over the wet part of a one-square-metre opening, in either direction. */
    static double flow(double sill, double span, double from, double to) {
        if (from <= sill || from <= to) return 0;
        if (span < 1e-8 || to >= sill + span) return Math.sqrt(from - Math.max(to, sill));
        double drowned = Math.max(0, to - sill);
        double head = from - sill - drowned;
        double upper = Math.max(0, from - sill - span);
        return (drowned * Math.sqrt(head) + (2.0 / 3) * (head * Math.sqrt(head) - upper * Math.sqrt(upper))) / span;
    }

    private static double rate(HullGrid grid, Compartment c, double inside, double[] outside, WaterPlane.Up up,
                               WaterPlane.Apertures openings) {
        double sum = 0;
        boolean skipDry = openings != null && inside <= openings.lowestDry;
        int n = skipDry ? openings.count : outside.length;
        for (int j = 0; j < n; j++) {
            int i = skipDry ? openings.wet[j] : j;
            Breach b = c.breaches().get(i);
            double span = up.span(b);
            double sill = up.face(grid, b) - .5 * span;
            double out = Double.isNaN(outside[i]) ? Double.NEGATIVE_INFINITY : outside[i];
            sum += flow(sill, span, out, inside) - flow(sill, span, inside, out);
        }
        return sum;
    }

    private static double exchange(HullGrid grid, Compartment c, double v, double[] outside,
                                   WaterPlane plane, WaterPlane.Up up, double scale, WaterPlane.Apertures openings) {
        double delta = scale * rate(grid, c, plane.height(v), outside, up, openings);
        double next = Math.clamp(v + delta, 0, c.capacity());
        if (next == v) return v;
        // Fast leaks and small rooms can cross equilibrium in one substep. Bracket the first
        // zero of the combined flow, including a dry side opening that stops draining at its sill.
        double end = rate(grid, c, plane.height(next), outside, up, openings);
        if (end * delta > 0) return next;
        for (int i = 0; i < 40; i++) {
            double mid = (v + next) * .5;
            if (rate(grid, c, plane.height(mid), outside, up, openings) * delta > 0) v = mid;
            else next = mid;
        }
        return next;
    }

    /** One isolated level compartment. */
    public static double step(HullGrid grid, Compartment c, double volume, double[] outside, double gravity,
                              double discharge, double seconds) {
        WaterPlane plane = new WaterPlane(grid, c, WaterPlane.Up.LEVEL);
        double scale = Math.max(0, discharge) * Math.sqrt(2 * gravity) * seconds / SUB_STEPS;
        for (int s = 0; s < SUB_STEPS; s++) {
            volume = exchange(grid, c, volume, outside, plane, WaterPlane.Up.LEVEL, scale, null);
        }
        return volume;
    }

    /**
     * How many of the compartment's cells are completely under water at this volume: the layers that are full (cells
     * fill in {@link Compartment#cells} order, a layer at a time). The layer the surface is in is drawn by
     * {@link Surface}, at its real height.
     */
    public static int wetCells(Compartment c, double volume) {
        if (volume <= 0) return 0;
        int layer = c.layer(volume);
        return layer == c.groupStart().length ? c.size() : c.groupStart()[layer];
    }

    /**
     * Where the top of the water in a compartment is, for drawing it. Minecraft can't show the water inside a hull:
     * the only water there is the sea, whose surface is at sea level. So the surface is drawn on its own.
     *
     * @param fixed cells of full layers with nothing wet above them: their top is the surface
     * @param live  cells of the layer the surface is in, whose height follows the volume ({@link #liveHeight})
     * @param group the run of {@link Compartment#cells} that {@code live} is, or -1
     */
    public record Surface(int[] fixed, int[] live, int group) {
        public static final Surface NONE = new Surface(new int[0], new int[0], -1);

        /** How far up its cells the live layer's water is, 0 to 1. */
        public double liveHeight(Compartment c, double volume) {
            if (group < 0) return 0;
            return c.fraction(group, volume);
        }
    }

    /** The surface at this volume. Changes only when a layer fills or empties ({@link #wetCells} changes). */
    public static Surface surface(HullGrid g, Compartment c, double volume) {
        int full = wetCells(c, volume);
        if (volume <= 0 || c.size() == 0) return Surface.NONE;
        int[] cells = c.cells();
        int liveGroup = full < cells.length ? c.groupAt(full) : -1;
        int liveEnd = liveGroup >= 0 ? c.groupEnd(liveGroup) : full;
        java.util.BitSet wet = new java.util.BitSet(g.volume());
        for (int w = 0; w < liveEnd; w++) wet.set(cells[w]);
        int[] fixed = new int[full];
        int n = 0;
        for (int w = 0; w < full; w++) {
            int i = cells[w];
            int y = g.y(i) + 1;
            if (y >= g.sy || !wet.get(g.index(g.x(i), y, g.z(i)))) fixed[n++] = i;
        }
        int[] live = liveGroup >= 0 ? java.util.Arrays.copyOfRange(cells, full, liveEnd) : new int[0];
        return new Surface(java.util.Arrays.copyOf(fixed, n), live, liveGroup);
    }

    /**
     * How much of each cell is under water, from 0 to 1, at this volume: full layers are 1, the layer the surface is
     * in is evenly part full, and the rest are 0. Buoyancy uses this, so a filling layer weighs the same all across.
     *
     * @param out indexed by grid cell; only the compartment's own cells are written
     */
    public static void wetness(Compartment c, double volume, float[] out) {
        int[] cells = c.cells();
        int[] groupStart = c.groupStart();
        for (int g = 0; g < groupStart.length; g++) {
            int start = groupStart[g], end = c.groupEnd(g);
            float f = (float) c.fraction(g, volume);
            for (int w = start; w < end; w++) out[cells[w]] = f;
        }
    }

    /**
     * Like {@link #wetness(Compartment, double, float[])} for a ship that isn't level: the water lies flat in the world
     * rather than in the ship, so more of it is on the low side. The plane is found so the volume stays the same.
     *
     * @param ux world up in grid coordinates, together with uy and uz
     */
    public static void wetness(HullGrid g, Compartment c, double volume, double ux, double uy, double uz, float[] out) {
        if (volume <= 0 || volume >= c.capacity()) wetness(c, volume, out);
        else new WaterPlane(g, c, new WaterPlane.Up(ux, uy, uz)).wetness(volume, out);
    }

    /** The compartment's water volume after a pump has moved {@code rate} blocks a second out of it for {@code seconds}. */
    public static double pump(double volume, double rate, double seconds) {
        return Math.max(0, volume - rate * seconds);
    }
}
