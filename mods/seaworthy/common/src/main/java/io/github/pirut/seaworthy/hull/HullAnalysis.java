package io.github.pirut.seaworthy.hull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Works out which parts of a ship are inside its hull, how they split into compartments, and where the holes are.
 *
 * <p>The outside is everything water reaches from the edge of the grid moving sideways or up, never down. So the
 * hold of an open-topped boat counts as inside as long as nothing lets water in below its rim: water would have
 * to climb over the gunwale and fall in. The gunwale then shows up as a breach at the rim's height, and the hold
 * only floods if the water outside rises above it.
 *
 * <p>Holes up to {@code maxHoleWidth} blocks across are patched for that test, so a cannonball hole or a broken
 * plank doesn't turn the whole hold into the open sea. Instead the hole becomes a {@link Breach}, and the
 * compartment behind it fills over time. A gap wider than that is open water, as it would be in real life.
 */
public final class HullAnalysis {

    private HullAnalysis() {
    }

    /** Open horizontal face over an internal partition. Each face occurs once, in either direction. */
    public record Spill(int a, int b, Breach face) {}

    public record Result(HullGrid grid, boolean[] outside, int[] compartmentOf, List<Compartment> compartments,
                         List<Spill> spills) {
        public boolean inside(int i) {
            return compartmentOf[i] >= 0;
        }

        public int interiorCells() {
            int n = 0;
            for (Compartment c : compartments) n += c.size();
            return n;
        }
    }

    public static Result analyze(HullGrid grid, int maxHoleWidth) {
        int n = grid.volume();
        byte[] hole = findHoles(grid, maxHoleWidth);

        // 1. The open sea: everything reachable from the border sideways or up, through unpatched open cells.
        boolean[] outside = new boolean[n];
        int[] queue = new int[n];
        int head = 0, tail = 0;
        for (int i = 0; i < n; i++) {
            if (grid.onBorder(i) && !grid.solid(i) && hole[i] < 0) {
                outside[i] = true;
                queue[tail++] = i;
            }
        }
        while (head < tail) {
            int c = queue[head++];
            for (int d = 1; d < 6; d++) { // never down
                int nb = grid.neighbour(c, d);
                if (nb < 0 || outside[nb] || hole[nb] >= 0 || !grid.open(c, nb, d)) continue;
                outside[nb] = true;
                queue[tail++] = nb;
            }
        }

        // Only the mouth of a puncture belongs to the sea. Following the normal indefinitely
        // also eats the entire interior of a one- or two-wide pontoon. A straight tunnel open
        // at both ends, on the other hand, is outside all the way through.
        for (int q = 0; q < tail; q++) {
            int c = queue[q];
            for (int d = 1; d < 6; d++) {
                int mouth = grid.neighbour(c, d);
                if (mouth < 0 || outside[mouth] || hole[mouth] != axis(d) || !grid.open(c, mouth, d)) continue;
                outside[mouth] = true;
                int end = mouth;
                while (true) {
                    int next = grid.neighbour(end, d);
                    if (next < 0 || !grid.open(end, next, d)) break;
                    if (outside[next]) {
                        while (end != mouth) {
                            outside[end] = true;
                            end = grid.neighbour(end, d ^ 1);
                        }
                        break;
                    }
                    if (hole[next] != axis(d)) break;
                    end = next;
                }
            }
        }

        // Grow basins one horizontal slice at a time. A cell directly above an open cell drains into
        // the same basin. Extend those seeds sideways together, then start basins for isolated floors.
        // This keeps both sides of a low partition independent even with an open deck or multiple leaks.
        int[] ids = new int[n];
        Arrays.fill(ids, -1);
        List<IntList> members = new ArrayList<>();
        int stride = grid.sx * grid.sz;
        // All open border cells were seeded as sea. Interior cells therefore have six valid neighbours.
        int[] step = {-stride, stride, -grid.sx, grid.sx, -1, 1};
        for (int start = stride; start < n - stride; start += stride) {
            tail = 0;
            for (int i = start; i < start + stride; i++) {
                if (outside[i] || ids[i - stride] < 0 || !grid.open(i, i - stride, 0)) continue;
                ids[i] = ids[i - stride];
                queue[tail++] = i;
            }
            spread(grid, outside, ids, queue, step, tail);
            for (int i = start; i < start + stride; i++) {
                if (grid.solid(i) || outside[i]) continue;
                if (ids[i] < 0) {
                    ids[i] = members.size();
                    members.add(new IntList());
                    queue[0] = i;
                    spread(grid, outside, ids, queue, step, 1);
                }
                members.get(ids[i]).add(i);
            }
        }

        List<Spill> spills = new ArrayList<>();
        List<Compartment> compartments = new ArrayList<>(members.size());
        for (int id = 0; id < members.size(); id++) {
            int[] cells = members.get(id).toArray();
            List<Breach> breaches = new ArrayList<>();
            for (int c : cells) {
                for (int d = 0; d < 6; d++) {
                    int nb = c + step[d];
                    if (!grid.open(c, nb, d)) continue;
                    if (outside[nb]) breaches.add(new Breach(c, nb, d));
                    else if (ids[nb] > id) spills.add(new Spill(id, ids[nb], new Breach(c, nb, d)));
                }
            }
            compartments.add(group(grid, cells, breaches));
        }
        return new Result(grid, outside, ids, List.copyOf(compartments), List.copyOf(spills));
    }

    private static void spread(HullGrid grid, boolean[] outside, int[] ids, int[] queue, int[] step, int tail) {
        for (int head = 0; head < tail; head++) {
            int c = queue[head];
            for (int d = 2; d < 6; d++) {
                int nb = c + step[d];
                if (ids[nb] >= 0 || outside[nb] || !grid.open(c, nb, d)) continue;
                ids[nb] = ids[c];
                queue[tail++] = nb;
            }
        }
    }

    /**
     * Holes: open cells hemmed in by walls no more than {@code width} cells apart along at least two axes, like a
     * missing block in a wall (walls left and right, above and below). The third axis, the one water would pass
     * along to get through, is the hole's normal: {@code 0} x, {@code 1} y, {@code 2} z, or {@code -1} for cells
     * that aren't holes. A long gap open at both ends (between two hulls, or a corridor seen end on) is only
     * hemmed in along one axis, so it isn't a hole.
     */
    static byte[] findHoles(HullGrid grid, int width) {
        int n = grid.volume();
        byte[] normal = new byte[n];
        java.util.Arrays.fill(normal, (byte) -1);
        if (width <= 0) return normal;
        byte[][] gap = new byte[3][n];
        for (byte[] g : gap) Arrays.fill(g, Byte.MAX_VALUE);
        for (int y = 0; y < grid.sy; y++)
            for (int z = 0; z < grid.sz; z++) gapLine(grid, gap[0], grid.sx, i -> grid.index(i, 0, 0), grid.index(0, y, z));
        for (int x = 0; x < grid.sx; x++)
            for (int z = 0; z < grid.sz; z++) gapLine(grid, gap[1], grid.sy, i -> grid.index(0, i, 0), grid.index(x, 0, z));
        for (int y = 0; y < grid.sy; y++)
            for (int x = 0; x < grid.sx; x++) gapLine(grid, gap[2], grid.sz, i -> grid.index(0, 0, i), grid.index(x, y, 0));
        for (int i = 0; i < n; i++) {
            if (grid.solid(i)) continue;
            int bounded = 0, widest = 0;
            for (int a = 0; a < 3; a++) {
                if (gap[a][i] <= width) bounded++;
                if (gap[a][i] > gap[widest][i]) widest = a;
            }
            if (bounded >= 2) normal[i] = (byte) widest;
        }
        return normal;
    }

    /** Fills {@code gap} along one line with the length of the run of open cells each cell is in, if walled at both ends. */
    private static void gapLine(HullGrid grid, byte[] gap, int length, java.util.function.IntUnaryOperator offset, int base) {
        int last = -1; // position of the last wall on this line
        for (int p = 0; p <= length; p++) {
            boolean wall = p < length && grid.wall(base + offset.applyAsInt(p));
            if (p < length && !wall) continue;
            int run = p - last - 1;
            // Configured widths are 0..4. Longer spans only need to compare wider than the hole.
            if (last >= 0 && p < length && run > 0 && run < Byte.MAX_VALUE) {
                for (int q = last + 1; q < p; q++) gap[base + offset.applyAsInt(q)] = (byte) run;
            }
            last = p;
        }
    }

    static int axis(int direction) {
        return direction < 2 ? 1 : direction < 4 ? 2 : 0;
    }

    private static Compartment group(HullGrid grid, int[] cells, List<Breach> breaches) {
        IntList starts = new IntList();
        IntList ys = new IntList();
        int lastY = -1;
        for (int i = 0; i < cells.length; i++) {
            int y = grid.y(cells[i]);
            if (y != lastY) {
                starts.add(i);
                ys.add(y);
                lastY = y;
            }
        }
        double[] capacity = new double[starts.size + 1];
        for (int layer = 0; layer < starts.size; layer++) {
            double sum = capacity[layer];
            int end = layer + 1 < starts.size ? starts.data[layer + 1] : cells.length;
            for (int i = starts.data[layer]; i < end; i++) sum += grid.air(cells[i]);
            capacity[layer + 1] = sum;
        }
        return new Compartment(cells[0], cells, starts.toArray(), ys.toArray(), capacity, List.copyOf(breaches));
    }

    static final class IntList {
        int[] data = new int[16];
        int size;

        void add(int v) {
            if (size == data.length) data = Arrays.copyOf(data, size * 2);
            data[size++] = v;
        }

        int[] toArray() {
            return Arrays.copyOf(data, size);
        }
    }
}
