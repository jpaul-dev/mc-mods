package io.github.pirut.seaworthy.sable;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelObserver;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import io.github.pirut.seaworthy.net.FloodSyncPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/** Keeps a {@link ShipHull} for every ship in a level, on the server and on each player's game. */
public final class ShipTracker implements SubLevelObserver {
    // Sable's observer list owns the tracker. A strong value here would retain the weak level key.
    private static final Map<Level, WeakReference<ShipTracker>> TRACKERS = Collections.synchronizedMap(new WeakHashMap<>());

    private final Level level;
    private final Map<UUID, ShipHull> hulls = new ConcurrentHashMap<>();
    /** Flood levels that arrived before we had looked at the ship ourselves. */
    private record Pending(long expires, Map<Long, FloodSyncPayload.Reading> readings) {}
    private final Map<UUID, Pending> early = new ConcurrentHashMap<>();
    private long ticks;

    private ShipTracker(Level level) {
        this.level = level;
    }

    public static ShipTracker create(Level level) {
        ShipTracker tracker = new ShipTracker(level);
        TRACKERS.put(level, new WeakReference<>(tracker));
        return tracker;
    }

    public static @Nullable ShipTracker of(Level level) {
        var ref = TRACKERS.get(level);
        return ref == null ? null : ref.get();
    }

    /** Whether an open pipe intake sits in a compartment instead of the surrounding ocean. */
    public static boolean insideHold(Level level, BlockPos pos) {
        ShipHull hull = hullAt(level, pos);
        return hull != null && hull.inside(pos);
    }

    static @Nullable ShipHull hullAt(Level level, BlockPos pos) {
        SubLevelContainer container = SubLevelContainer.getContainer(level);
        if (container == null || !container.inBounds(pos)) return null;
        var plot = container.getPlot(new ChunkPos(pos));
        ShipTracker tracker = of(level);
        if (plot == null || tracker == null) return null;
        return tracker.hull(plot.getSubLevel().getUniqueId());
    }

    /** Called when a block in a ship changes. */
    public static void blockChanged(SubLevel subLevel) {
        ShipTracker tracker = of(subLevel.getLevel());
        if (tracker == null) return;
        ShipHull hull = tracker.hulls.get(subLevel.getUniqueId());
        if (hull != null) hull.markDirty();
    }

    @Nullable ShipHull hull(UUID id) {
        return hulls.get(id);
    }

    public void receive(FloodSyncPayload payload) {
        ShipHull hull = hulls.get(payload.ship());
        if (hull != null && !early.containsKey(payload.ship()) && hull.receive(payload)) return;
        // A snapshot can span several packets. Keep the latest reading for each anchor until
        // the matching plot arrives, including when a rescan is still in progress.
        Pending queued = early.computeIfAbsent(payload.ship(), id -> new Pending(ticks + 200, new java.util.HashMap<>()));
        for (var reading : payload.readings()) queued.readings().put(reading.anchor(), reading);
    }

    @Override
    public void tick(SubLevelContainer container) {
        ticks++;
        Set<UUID> seen = new HashSet<>();
        for (SubLevel subLevel : container.getAllSubLevels()) {
            if (subLevel.isRemoved()) continue;
            UUID id = subLevel.getUniqueId();
            seen.add(id);
            ShipHull hull = hulls.get(id);
            if (hull == null || hull.subLevel() != subLevel) {
                if (hull != null) hull.dispose();
                hull = new ShipHull(subLevel);
                hulls.put(id, hull);
            }
            try {
                hull.tick(ticks);
            } catch (RuntimeException e) {
                hull.fail(e);
            }
            Pending waiting = early.get(id);
            if (waiting != null && hull.readyForReadings()) {
                hull.receive(new FloodSyncPayload(id, java.util.List.copyOf(waiting.readings().values())));
                early.remove(id);
            }
        }
        hulls.entrySet().removeIf(e -> {
            if (seen.contains(e.getKey())) return false;
            e.getValue().dispose();
            return true;
        });
        early.values().removeIf(pending -> pending.expires() <= ticks);
    }

    @Override
    public void onSubLevelRemoved(SubLevel subLevel, SubLevelRemovalReason reason) {
        early.remove(subLevel.getUniqueId());
        ShipHull hull = hulls.remove(subLevel.getUniqueId());
        if (hull != null) hull.dispose();
        if (reason == SubLevelRemovalReason.REMOVED && level instanceof ServerLevel server) {
            FloodStore.of(server).forget(subLevel.getUniqueId());
        }
    }

    boolean hasVisibleWater() {
        for (ShipHull hull : hulls.values()) if (hull.hasSurface()) return true;
        return false;
    }

    /** Every ship's hull, for drawing their water. */
    void forEachHull(java.util.function.Consumer<ShipHull> action) {
        hulls.values().forEach(action);
    }

    Level level() {
        return level;
    }
}
