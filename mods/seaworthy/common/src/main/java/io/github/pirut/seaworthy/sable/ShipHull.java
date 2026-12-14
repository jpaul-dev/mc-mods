package io.github.pirut.seaworthy.sable;

import dev.ryanhcode.sable.companion.math.BoundingBox3ic;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.water_occlusion.WaterOcclusionContainer;
import dev.ryanhcode.sable.sublevel.water_occlusion.WaterOcclusionRegion;
import dev.ryanhcode.sable.util.BoundedBitVolume3i;
import io.github.pirut.seaworthy.Seaworthy;
import io.github.pirut.seaworthy.SeaworthyConfig;
import io.github.pirut.seaworthy.hull.Breach;
import io.github.pirut.seaworthy.hull.Compartment;
import io.github.pirut.seaworthy.hull.Flooding;
import io.github.pirut.seaworthy.hull.FloodTransfer;
import io.github.pirut.seaworthy.hull.WaterPlane;
import io.github.pirut.seaworthy.net.FloodSyncPayload.Reading;
import io.github.pirut.seaworthy.hull.HullAnalysis;
import io.github.pirut.seaworthy.hull.HullGrid;
import io.github.pirut.seaworthy.hull.Lumps;
import io.github.pirut.seaworthy.net.FloodSyncPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * One ship's hull: its compartments, how much water is in each, the dry spaces registered with Sable's water
 * occlusion, and (on the server) the lift its dry air gives.
 */
final class ShipHull {
    private static final AtomicInteger THREADS = new AtomicInteger();
    private static final ExecutorService ANALYSIS = Executors.newFixedThreadPool(
            Math.max(1, Math.min(2, Runtime.getRuntime().availableProcessors() / 2)), r -> {
                Thread t = new Thread(r, "Seaworthy hull " + THREADS.incrementAndGet());
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            });

    /** Flood levels are worked out this often (ticks); water moves slowly enough. */
    private static final int FLOOD_INTERVAL = 4;
    /** Wait this long after a block changes before looking at the hull again, so building isn't rescanned per block. */
    private static final int SCAN_DEBOUNCE = 10;
    private static final double GRAVITY = 9.81;
    private static final double DISCHARGE = 0.6;
    /** The water is written to the level's saved data this often (ticks), and when the ship unloads. */
    private static final int SAVE_INTERVAL = 100;
    private static final double RELEVEL = .01;
    private static final int LEAK_INTERVAL = 5;
    private static final int LEAK_SOUND_INTERVAL = 40;
    /** Holes looked at, and holes shown, per compartment per interval, so a shattered hull can't flood the screen. */
    private static final int LEAK_CHECKS = 256;
    private static final int LEAK_SHOWN = 3;
    private static final double LEAK_RANGE = 32;
    private static final double LEAK_NEAR_SHIP = 128;
    /** The speed at which a pump moves {@code pumpRate} blocks of water a second. */
    private static final double PUMP_FULL_RPM = 256;

    private final SubLevel subLevel;
    private final Level level;
    private final boolean client;
    private final WaterProbe probe;
    private final int phase;

    private boolean dirty = true;
    private long lastScan = Long.MIN_VALUE / 2;
    private int age;
    private @Nullable CompletableFuture<Scan> pending;
    private @Nullable Scan scan;
    private boolean failed;

    private final List<WaterOcclusionRegion> regions = new ArrayList<>();
    private java.util.BitSet flooded = new java.util.BitSet(), scratch = new java.util.BitSet();
    private double[] lastVolumes = new double[0];
    private WaterPlane.Up lastUp = WaterPlane.Up.LEVEL;
    private long lastBuild;
    private boolean stale;
    private int[] pumpsRunning = new int[0], leaks = new int[0];
    private double[] rates = new double[0];
    private Reading[] sent = new Reading[0];
    private java.util.Set<UUID> recipients = java.util.Set.of();
    private double[] before = new double[0];
    private int[] inlet = new int[0];
    private double[][] outside = new double[0][];
    private final Pose3d sampledPose = new Pose3d();
    private long samples, reused;

    long samples() { return samples; }
    long reused() { return reused; }

    private double sampledBuoyancy = Double.NaN;
    private long lastSync;
    private boolean visibleWater;
    private int[][] surfaces = new int[0][];
    private double[] heights = new double[0];

    /** Read by the physics tick. */
    private volatile Buoyancy.Sample sample = Buoyancy.Sample.NONE;
    private Lumps lumps = Lumps.NONE;
    private @Nullable SeaWake wake;

    private record Scan(HullSnapshot snapshot, HullAnalysis.Result result, double[] volume,
                        WaterPlane.Cache planes, @Nullable Lumps.Plan plan) {
        HullGrid grid() {
            return snapshot.grid();
        }

        BlockPos origin() {
            return snapshot.origin();
        }
    }

    ShipHull(SubLevel subLevel) {
        this.subLevel = subLevel;
        this.level = subLevel.getLevel();
        this.client = level.isClientSide();
        this.probe = new WaterProbe(level);
        this.phase = Math.floorMod(subLevel.getUniqueId().hashCode(), FLOOD_INTERVAL);
    }

    SubLevel subLevel() {
        return subLevel;
    }

    Buoyancy.Sample sample() {
        return sample;
    }

    boolean inside(BlockPos pos) {
        Scan s = scan;
        if (s == null) return false;
        BlockPos local = pos.subtract(s.origin());
        HullGrid g = s.grid();
        return g.inBounds(local.getX(), local.getY(), local.getZ())
                && s.result().inside(g.index(local.getX(), local.getY(), local.getZ()));
    }

    void markDirty() {
        dirty = true;
        failed = false;
    }

    void fail(RuntimeException e) {
        if (!failed) Seaworthy.LOG.error("Seaworthy stopped working on ship {} after an error", subLevel.getUniqueId(), e);
        failed = true;
        dispose();
    }

    void tick(long now) {
        try {
            update(now);
        } finally {
            probe.finishTick();
        }
    }

    private void update(long now) {
        if (failed) return;
        age++;
        SeaworthyConfig config = Seaworthy.config();

        if (pending != null && pending.isDone()) {
            Scan next = null;
            try {
                next = pending.join();
            } catch (RuntimeException e) {
                Seaworthy.LOG.error("Couldn't work out the hull of ship {}", subLevel.getUniqueId(), e);
            }
            pending = null;
            if (next != null) adopt(next);
            else dirty = true;
        }

        // A player's game may get the ship's blocks a little after the ship itself, without a block change.
        if (client && age <= 600 && age % 100 == 0) dirty = true;
        if (scan != null && now % 20 == 0 && boundsChanged(scan.origin(), scan.grid())) dirty = true;

        if (dirty && pending == null && now - lastScan >= SCAN_DEBOUNCE) {
            dirty = false;
            lastScan = now;
            HullSnapshot snapshot = HullSnapshot.take(subLevel, config.maxHullCells());
            if (snapshot == null || snapshot.blocks() == 0) {
                if (scan != null) saveWater(scan);
                clear();
                // A new plot may arrive before its chunks. Retry during assembly on either side.
                dirty = age < 200 && snapshot != null;
            } else {
                int holeWidth = config.maxHoleWidth();
                pending = CompletableFuture.supplyAsync(() -> {
                    HullAnalysis.Result result = HullAnalysis.analyze(snapshot.grid(), holeWidth);
                    return new Scan(snapshot, result, new double[result.compartments().size()],
                            new WaterPlane.Cache(result), client ? null : new Lumps.Plan(result, config.maxLumps()));
                }, ANALYSIS);
            }
        }

        Scan s = scan;
        if (s == null) return;

        if (!client && now % FLOOD_INTERVAL == phase) {
            double seconds = FLOOD_INTERVAL / 20.0;
            System.arraycopy(s.volume(), 0, before, 0, before.length);
            if (config.flooding()) flood(s, config, seconds);
            pumpOut(s, config, seconds);
            for (int k = 0; k < rates.length; k++) rates[k] = (s.volume()[k] - before[k]) / seconds;
        }
        if (client) leakEffects(s, now);
        int cooldown = s.grid().volume() > 2_000_000 ? 20 : s.grid().volume() > 200_000 ? 8 : 2;
        if (stale || (now - lastBuild >= cooldown && changed(s))) {
            rebuild(s);
            lastBuild = now;
            stale = false;
        }

        if (!client) {
            if (wake != null && wake.run((ServerLevel) level)) wake = null;
            // Moving hulls and rebuilt force samples always read the sea immediately.
            // Even at rest, refresh every four ticks to catch changes in the surrounding water.
            Pose3dc pose = subLevel.logicalPose();
            if (now % FLOOD_INTERVAL == phase || lastBuild == now || sampledBuoyancy != config.buoyancy()
                    || !sampledPose.position().equals(pose.position())
                    || !sampledPose.orientation().equals(pose.orientation())
                    || !sampledPose.rotationPoint().equals(pose.rotationPoint())
                    || !sampledPose.scale().equals(pose.scale())) {
                sample = Buoyancy.sample(subLevel, s.origin(), lumps, probe, config);
                sampledPose.set(pose);
                sampledBuoyancy = config.buoyancy();
                samples++;
            } else {
                reused++;
            }
            if (now % FLOOD_INTERVAL == phase) sync(s, now);
            if (now % SAVE_INTERVAL == phase) saveWater(s);
        }
    }

    private boolean boundsChanged(BlockPos origin, HullGrid grid) {
        BoundingBox3ic b = subLevel.getPlot().getBoundingBox();
        return b.minX() - 1 != origin.getX() || b.minY() - 1 != origin.getY() || b.minZ() - 1 != origin.getZ()
                || b.maxX() - b.minX() + 3 != grid.sx || b.maxY() - b.minY() + 3 != grid.sy || b.maxZ() - b.minZ() + 3 != grid.sz;
    }

    /** Takes over a fresh analysis, carrying the water over: each new compartment keeps the flooded cells it got. */
    private void adopt(Scan next) {
        Scan old = scan;
        if (old == null && level instanceof ServerLevel server) {
            if (FloodStore.of(server).firstSight(subLevel.getUniqueId())) wake = SeaWake.under(subLevel);
            restoreWater(server, next);
        }
        if (old != null) {
            BlockPos shift = old.origin().subtract(next.origin());
            FloodTransfer.remap(old.result(), old.volume(), next.result(), next.volume(),
                    shift.getX(), shift.getY(), shift.getZ(), worldUp());
        }
        scan = next;
        int n = next.volume().length;
        rates = new double[n];
        pumpsRunning = new int[n];
        leaks = new int[n];
        sent = new Reading[n];
        before = new double[n];
        inlet = new int[n];
        java.util.Arrays.fill(inlet, -1);
        outside = new double[n][];
        stale = true;
    }

    /** Each compartment's anchor cell, relative to the ship's bounds: what its saved water is filed under. */
    private static long[] saveKeys(Scan s) {
        List<Compartment> compartments = s.result().compartments();
        HullGrid g = s.grid();
        long[] keys = new long[compartments.size()];
        for (int k = 0; k < keys.length; k++) {
            int a = compartments.get(k).anchor();
            keys[k] = BlockPos.asLong(g.x(a), g.y(a), g.z(a));
        }
        return keys;
    }

    /** Puts back the water a ship had when it was last saved. */
    private void restoreWater(ServerLevel server, Scan next) {
        Map<Long, Float> saved = FloodStore.of(server).get(subLevel.getUniqueId());
        if (saved.isEmpty()) return;
        long[] keys = saveKeys(next);
        List<Compartment> compartments = next.result().compartments();
        for (int k = 0; k < keys.length; k++) {
            Float volume = saved.get(keys[k]);
            if (volume != null && Float.isFinite(volume)) {
                next.volume()[k] = Math.clamp((double) volume, 0, compartments.get(k).capacity());
            }
        }
    }

    private void saveWater(Scan s) {
        if (!(level instanceof ServerLevel server)) return;
        float[] volumes = new float[s.volume().length];
        for (int k = 0; k < volumes.length; k++) volumes[k] = (float) s.volume()[k];
        FloodStore.of(server).put(subLevel.getUniqueId(), saveKeys(s), volumes);
    }

    /** Create pumps running on the ship empty the compartment they're in, or the wettest one they touch. */
    private void pumpOut(Scan s, SeaworthyConfig config, double seconds) {
        java.util.Arrays.fill(pumpsRunning, 0);
        if (s.snapshot().pumps().length == 0 || config.pumpRate() <= 0) return;
        HullGrid g = s.grid();
        BlockPos o = s.origin();
        int[] compartmentOf = s.result().compartmentOf();
        for (long packed : s.snapshot().pumps()) {
            BlockPos pos = BlockPos.of(packed);
            float speed = CreateCompat.speed(level.getBlockEntity(pos));
            if (speed == 0 || !Float.isFinite(speed)) continue;
            int x = pos.getX() - o.getX(), y = pos.getY() - o.getY(), z = pos.getZ() - o.getZ();
            int k = compartmentOf[g.index(x, y, z)];
            if (k < 0) {
                double wettest = -1;
                for (Direction side : Direction.values()) {
                    int nx = x + side.getStepX(), ny = y + side.getStepY(), nz = z + side.getStepZ();
                    if (!g.inBounds(nx, ny, nz)) continue;
                    int near = compartmentOf[g.index(nx, ny, nz)];
                    if (near >= 0 && s.volume()[near] > wettest) {
                        wettest = s.volume()[near];
                        k = near;
                    }
                }
            }
            if (k < 0) continue;
            pumpsRunning[k]++;
            s.volume()[k] = Flooding.pump(s.volume()[k], config.pumpRate() * Math.abs(speed) / PUMP_FULL_RPM, seconds);
        }
    }

    private void flood(Scan s, SeaworthyConfig config, double seconds) {
        WaterPlane.Up up = worldUp();
        boolean active = false;
        for (int k = 0; k < outside.length; k++) {
            List<Breach> holes = s.result().compartments().get(k).breaches();
            leaks[k] = 0;
            inlet[k] = -1;
            double head = 0;
            if (outside[k] == null) outside[k] = new double[holes.size()];
            for (int b = 0; b < holes.size(); b++) {
                Breach hole = holes.get(b);
                outside[k][b] = outsideSurface(s, hole, up);
                double depth = outside[k][b] - (up.face(s.grid(), hole) - .5 * up.span(hole));
                if (depth > 0) {
                    leaks[k]++;
                    if (depth > head) {
                        head = depth;
                        inlet[k] = hole.outside();
                    }
                }
            }
            active |= leaks[k] > 0 || s.volume()[k] > 0;
        }
        if (!active) return;
        Flooding.advance(s.result(), s.volume(), outside, up, GRAVITY, DISCHARGE * config.floodSpeed(), seconds, s.planes());
    }

    private boolean changed(Scan s) {
        boolean wet = false;
        for (int k = 0; k < lastVolumes.length; k++) {
            if (lastVolumes[k] != s.volume()[k]) return true;
            wet |= lastVolumes[k] > 0;
        }
        if (!wet) return false;
        WaterPlane.Up up = worldUp();
        return Math.abs(lastUp.x() - up.x()) + Math.abs(lastUp.y() - up.y()) + Math.abs(lastUp.z() - up.z()) > RELEVEL;
    }

    private WaterPlane.Up worldUp() {
        Vector3d up = subLevel.logicalPose().orientation().transformInverse(new Vector3d(0, 1, 0));
        if (up.y > .99999999) return WaterPlane.Up.LEVEL;
        return new WaterPlane.Up(up.x, up.y, up.z);
    }

    /** Lift, swimming and the visible surface all use the same distribution of water. */
    private void rebuild(Scan s) {
        HullGrid g = s.grid();
        BlockPos o = s.origin();
        List<Compartment> compartments = s.result().compartments();
        lastUp = worldUp();
        if (lastVolumes.length != s.volume().length) lastVolumes = new double[s.volume().length];
        System.arraycopy(s.volume(), 0, lastVolumes, 0, lastVolumes.length);
        java.util.BitSet full = scratch;
        if (s.plan() != null) {
            lumps = s.plan().update(lastVolumes, lastUp, s.planes(), full);
        } else {
            full.clear();

            visibleWater = false;
            if (surfaces.length != compartments.size()) {
                surfaces = new int[compartments.size()][];
                heights = new double[compartments.size()];
            }
            for (int k = 0; k < compartments.size(); k++) {
                if (lastVolumes[k] <= 0) {
                    surfaces[k] = null;
                    continue;
                }
                WaterPlane plane = s.planes().get(k, lastUp);
                heights[k] = plane.height(lastVolumes[k]);
                surfaces[k] = plane.surfaceCells(heights[k], lastVolumes[k] >= compartments.get(k).capacity(), full);
                visibleWater |= surfaces[k].length > 0;
            }
        }
        if (!stale && flooded.equals(full)) return;
        scratch = flooded;
        flooded = full;

        WaterOcclusionContainer<?> occlusion = WaterOcclusionContainer.getContainer(level);
        if (occlusion != null) {
            removeRegions(occlusion);
            for (int k = 0; k < compartments.size(); k++) {
                Compartment c = compartments.get(k);
                int[] cells = c.cells();
                int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
                int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
                int dry = 0;
                for (int i : cells) {
                    if (full.get(i) || (g.flags(i) & HullGrid.FLUID) != 0) continue;
                    minX = Math.min(minX, g.x(i));
                    minY = Math.min(minY, g.y(i));
                    minZ = Math.min(minZ, g.z(i));
                    maxX = Math.max(maxX, g.x(i));
                    maxY = Math.max(maxY, g.y(i));
                    maxZ = Math.max(maxZ, g.z(i));
                    dry++;
                }
                if (dry == 0) continue;
                BoundedBitVolume3i volume = new BoundedBitVolume3i(o.getX() + minX, o.getY() + minY, o.getZ() + minZ,
                        o.getX() + maxX, o.getY() + maxY, o.getZ() + maxZ);
                for (int i : cells) {
                    if (full.get(i) || (g.flags(i) & HullGrid.FLUID) != 0) continue;
                    volume.setOccupied(o.getX() + g.x(i), o.getY() + g.y(i), o.getZ() + g.z(i), true);
                }
                regions.add(occlusion.addRegion(volume));
            }
        }
    }

    /** One compartment, for telling a player about it. */
    record CompartmentStatus(double size, double volume, int leaks, int pumps, double rate, @Nullable BlockPos opening) {
        String percent() {
            double value = 100 * volume / size;
            if (value > 0 && value < 1) return "<1%";
            if (value > 99 && volume < size) return ">99%";
            return Math.round(value) + "%";
        }
    }

    /** The ship's compartments, or none if it hasn't been looked at yet. */
    List<CompartmentStatus> status() {
        Scan s = scan;
        if (s == null || failed) return List.of();
        List<Compartment> compartments = s.result().compartments();
        List<CompartmentStatus> status = new ArrayList<>(compartments.size());
        for (int k = 0; k < compartments.size(); k++) {
            Compartment c = compartments.get(k);
            if (c.capacity() <= 0) continue;
            BlockPos opening = null;
            if (inlet[k] >= 0) {
                HullGrid g = s.grid();
                BlockPos pos = s.origin().offset(g.x(inlet[k]), g.y(inlet[k]), g.z(inlet[k]));
                Vector3d world = subLevel.logicalPose().transformPosition(new Vector3d(
                        pos.getX() + .5, pos.getY() + .5, pos.getZ() + .5));
                opening = BlockPos.containing(world.x, world.y, world.z);
            }
            status.add(new CompartmentStatus(c.capacity(), s.volume()[k], leaks[k], pumpsRunning[k], rates[k], opening));
        }
        return status;
    }

    /** Sample at the lower edge so partially submerged openings catch shallow water. */
    private double outsideSurface(Scan s, Breach breach, WaterPlane.Up up) {
        HullGrid g = s.grid();
        BlockPos o = s.origin();
        int in = breach.inside(), out = breach.outside();
        Vector3d p = subLevel.logicalPose().transformPosition(new Vector3d(
                o.getX() + (g.x(in) + g.x(out) + 1) * .5,
                o.getY() + (g.y(in) + g.y(out) + 1) * .5,
                o.getZ() + (g.z(in) + g.z(out) + 1) * .5));
        double sea = probe.surfaceAbove(p.x, p.y - .5 * up.span(breach), p.z);
        return sea - p.y + up.face(g, breach);
    }

    /** Spray or bubbles at the holes where water is coming in, and the sound of it, on the player's game. */
    private void leakEffects(Scan s, long now) {
        if (now % LEAK_INTERVAL != phase % LEAK_INTERVAL) return;
        var position = subLevel.logicalPose().position();
        if (level.getNearestPlayer(position.x(), position.y(), position.z(), LEAK_NEAR_SHIP, entity -> true) == null) return;
        HullGrid g = s.grid();
        BlockPos o = s.origin();
        Pose3dc pose = subLevel.logicalPose();
        List<Compartment> compartments = s.result().compartments();
        for (int k = 0; k < compartments.size(); k++) {
            Compartment c = compartments.get(k);
            List<Breach> breaches = c.breaches();
            if (leaks[k] == 0 || breaches.isEmpty() || s.volume()[k] >= c.capacity()) continue;
            WaterPlane.Up up = worldUp();
            double inside = s.planes().get(k, up).height(s.volume()[k]);
            int start = level.random.nextInt(breaches.size());
            int shown = 0;
            for (int j = 0; j < Math.min(breaches.size(), LEAK_CHECKS) && shown < LEAK_SHOWN; j++) {
                Breach breach = breaches.get((start + j) % breaches.size());
                double outside = outsideSurface(s, breach, up);
                double hole = up.face(g, breach) - .5 * up.span(breach);
                if (Double.isNaN(outside) || outside <= hole || outside <= inside) continue;
                int in = breach.inside(), out = breach.outside();
                Vector3d p = pose.transformPosition(new Vector3d(o.getX() + (g.x(in) + g.x(out)) / 2.0 + 0.5,
                        o.getY() + (g.y(in) + g.y(out)) / 2.0 + 0.5, o.getZ() + (g.z(in) + g.z(out)) / 2.0 + 0.5));
                if (level.getNearestPlayer(p.x, p.y, p.z, LEAK_RANGE, entity -> true) == null) continue;
                boolean underWater = inside > hole + 0.1;
                for (int n = 0; n < 3; n++) {
                    double dx = (level.random.nextDouble() - 0.5) * 0.5, dz = (level.random.nextDouble() - 0.5) * 0.5;
                    level.addParticle(underWater ? ParticleTypes.BUBBLE : ParticleTypes.SPLASH, p.x + dx, p.y, p.z + dz, dx * 0.2, 0.15, dz * 0.2);
                }
                if (shown == 0 && now % LEAK_SOUND_INTERVAL < LEAK_INTERVAL) {
                    level.playLocalSound(p.x, p.y, p.z, SoundEvents.WATER_AMBIENT, SoundSource.BLOCKS, 0.4f, 1.2f, false);
                }
                shown++;
            }
        }
    }

    interface SurfaceSink {
        void cell(int x, int y, int z, double heightFromCentre);
    }

    boolean hasSurface() {
        return visibleWater && scan != null && !failed && !stale;
    }

    WaterPlane.Up surfaceUp() {
        return lastUp;
    }

    void surface(SurfaceSink sink) {
        Scan s = scan;
        if (s == null || failed || stale) return;
        HullGrid g = s.grid();
        BlockPos o = s.origin();
        for (int k = 0; k < surfaces.length; k++) {
            if (surfaces[k] == null) continue;
            for (int i : surfaces[k]) {
                sink.cell(o.getX() + g.x(i), o.getY() + g.y(i), o.getZ() + g.z(i), heights[k] - lastUp.centre(g, i));
            }
        }
    }

    /** Send the last trickle and the final dry state too. Periodic snapshots cover newly tracking players. */
    private void sync(Scan s, long now) {
        if (!(subLevel instanceof ServerSubLevel server) || !(level instanceof ServerLevel serverLevel)) return;
        var players = server.getTrackingPlayers();
        if (players.isEmpty()) {
            recipients = java.util.Set.of();
            return;
        }
        // Periodic full snapshots also repair a missed packet during client plot assembly.
        boolean full = now - lastSync >= 60 || !recipients.containsAll(players);
        if (recipients.size() != players.size() || full) recipients = java.util.Set.copyOf(players);
        if (full) lastSync = now;
        List<Reading> readings = null;
        HullGrid g = s.grid();
        for (int k = 0; k < sent.length; k++) {
            Reading r = sent[k];
            if (r == null || r.volume() != (float) s.volume()[k] || r.leaks() != leaks[k]
                    || r.pumps() != pumpsRunning[k] || r.netRate() != (float) rates[k]) {
                int a = s.result().compartments().get(k).anchor();
                long anchor = s.origin().offset(g.x(a), g.y(a), g.z(a)).asLong();
                r = sent[k] = new Reading(anchor, (float) s.volume()[k], leaks[k], pumpsRunning[k], (float) rates[k]);
            } else if (!full) continue;
            if (readings == null) readings = new ArrayList<>();
            readings.add(r);
        }
        if (readings == null) return;
        for (int i = 0; i < readings.size(); i += FloodSyncPayload.MAX_ENTRIES) {
            FloodSyncPayload payload = new FloodSyncPayload(subLevel.getUniqueId(),
                    readings.subList(i, Math.min(readings.size(), i + FloodSyncPayload.MAX_ENTRIES)));
            for (UUID id : server.getTrackingPlayers()) {
                ServerPlayer player = serverLevel.getServer().getPlayerList().getPlayer(id);
                if (player != null) Seaworthy.platform().sendFlood(player, payload);
            }
        }
    }

    boolean readyForReadings() {
        return scan != null && pending == null && !dirty;
    }

    boolean receive(FloodSyncPayload payload) {
        Scan s = scan;
        if (!readyForReadings()) return false;
        HullGrid g = s.grid();
        BlockPos o = s.origin();
        for (Reading r : payload.readings()) {
            BlockPos a = BlockPos.of(r.anchor());
            int x = a.getX() - o.getX(), y = a.getY() - o.getY(), z = a.getZ() - o.getZ();
            if (!g.inBounds(x, y, z)) continue;
            int cell = g.index(x, y, z);
            int k = s.result().compartmentOf()[cell];
            if (k < 0) continue;
            Compartment c = s.result().compartments().get(k);
            if (c.anchor() != cell) continue;
            s.volume()[k] = Math.min(c.capacity(), r.volume());
            leaks[k] = r.leaks();
            pumpsRunning[k] = r.pumps();
            rates[k] = r.netRate();
        }
        return true;
    }

    private void removeRegions(WaterOcclusionContainer<?> occlusion) {
        for (WaterOcclusionRegion region : regions) occlusion.removeRegion(region);
        regions.clear();
    }

    private void clear() {
        WaterOcclusionContainer<?> occlusion = WaterOcclusionContainer.getContainer(level);
        if (occlusion != null) removeRegions(occlusion);
        scan = null;
        flooded.clear();
        surfaces = new int[0][];
        lastVolumes = new double[0];
        sent = new Reading[0];
        recipients = java.util.Set.of();
        outside = new double[0][];
        before = new double[0];
        lumps = Lumps.NONE;
        sample = Buoyancy.Sample.NONE;
    }

    void dispose() {
        if (pending != null) pending.cancel(false);
        pending = null;
        if (scan != null) saveWater(scan);
        clear();
    }
}
