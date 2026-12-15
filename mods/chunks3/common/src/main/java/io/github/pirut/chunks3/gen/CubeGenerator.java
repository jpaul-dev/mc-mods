package io.github.pirut.chunks3.gen;

import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * Deterministic cube source. Implementations are called from several worker threads at once and
 * must return identical cubes for the same seed, so unedited cubes never need saving.
 *
 * <p>Threads: {@code generate} never runs on the server thread. It may wait on work that needs the server thread (a
 * vanilla level's chunk loading, say) provided that work is posted to the server ({@code MinecraftServer.execute}), to
 * a level's chunk source ({@code ServerChunkCache}'s main thread executor, as vanilla's own off-thread chunk requests
 * are) or to {@link io.github.pirut.chunks3.ServerCubeWorld#serverExecutor()}: when the server thread needs a cube at
 * once ({@link io.github.pirut.chunks3.ServerCubeWorld#loadNow}) it runs those queues while it waits. Such waits must
 * end when {@link #serverStopping} is called; after that, {@code serverExecutor} rejects new tasks.
 *
 * <p>Slow data: rather than block a worker on data that is on its way, {@code generate} may throw {@link CubePending}
 * with a future for it; the engine parks the cube and asks again once the future completes. {@link #prepareAround}
 * lets the generator fetch ahead of moving players.
 */
public interface CubeGenerator {
    /** Adapt a saved block palette before registry decoding. The input belongs to the store and must stay immutable. */
    default CompoundTag savedBlockStates(CompoundTag blocks) { return blocks; }

    String id();
    LevelChunkSection generate(int cubeX, int cubeY, int cubeZ);
    /**
     * The same cube, adding what it starts with beyond blocks: block entity tags (spawners, loot
     * chests) to {@code blockEntities} and entity tags (chest minecarts) to {@code entities}, both
     * at absolute positions inside the cube.
     */
    default LevelChunkSection generate(int cubeX, int cubeY, int cubeZ, List<CompoundTag> blockEntities, List<CompoundTag> entities) {
        return generate(cubeX, cubeY, cubeZ);
    }
    /**
     * The same cube, adding what it owes the live world beyond blocks and entities to {@code extras}: scheduled ticks,
     * post-processing marks (see {@link CubeExtras}). Block entity tags may use the id {@link CubeExtras#DUMMY} for a
     * block entity made through the block's own factory. The engine applies the extras once, on the server thread; they
     * survive {@code pregenerate} and reloads until then. The default adds none.
     */
    default LevelChunkSection generate(int cubeX, int cubeY, int cubeZ, List<CompoundTag> blockEntities, List<CompoundTag> entities, CubeExtras extras) {
        return generate(cubeX, cubeY, cubeZ, blockEntities, entities);
    }
    /**
     * Whether the generator makes its cubes' first animals itself (as entities from {@code generate}): the engine then
     * never gives fresh surface cubes the extra animal pass it otherwise runs, and still places the generated entities.
     * False by default.
     */
    default boolean handlesInitialPopulation() { return false; }
    /**
     * Called on the server thread when the server starts to stop, before any level saves: release everything that waits
     * on the server thread (see {@link io.github.pirut.chunks3.ServerCubeWorld#loadNow}), so no worker stays blocked
     * while the levels save. The engine has already failed its own leases and stopped taking requests.
     */
    default void serverStopping() {}
    /** The nearest generated structure of a kind (a structure id) within {@code radius} chunks, or null. Slow; call off-thread. */
    default @javax.annotation.Nullable net.minecraft.core.BlockPos locate(java.util.function.Predicate<net.minecraft.world.level.levelgen.structure.Structure> structure, int x, int z, int radius) { return null; }
    /** Starts of this world's structures reaching a chunk column, at real heights. */
    default List<net.minecraft.world.level.levelgen.structure.StructureStart> structureStarts(int chunkX, int chunkZ) { return List.of(); }
    /** The same, only of wanted structures; laying out only the structures that could be wanted where it can. */
    default List<net.minecraft.world.level.levelgen.structure.StructureStart> structureStarts(int chunkX, int chunkZ,
            java.util.function.Predicate<net.minecraft.world.level.levelgen.structure.Structure> wanted) {
        return structureStarts(chunkX, chunkZ).stream().filter(start -> wanted.test(start.getStructure())).toList();
    }
    /** The same, as a mob spawn's probe (true) or a lookup for a structure (false), which share the work queued aside differently. */
    default List<net.minecraft.world.level.levelgen.structure.StructureStart> structureStarts(int chunkX, int chunkZ,
            java.util.function.Predicate<net.minecraft.world.level.levelgen.structure.Structure> wanted, boolean probe) {
        return structureStarts(chunkX, chunkZ, wanted);
    }
    /** One structure's start in a chunk at real heights, or null. */
    default @javax.annotation.Nullable net.minecraft.world.level.levelgen.structure.StructureStart structureStart(net.minecraft.world.level.levelgen.structure.Structure structure, int chunkX, int chunkZ) { return null; }
    /** The same, as a mob spawn's probe (true) or a lookup for a structure (false), which share the work queued aside differently. */
    default @javax.annotation.Nullable net.minecraft.world.level.levelgen.structure.StructureStart structureStart(net.minecraft.world.level.levelgen.structure.Structure structure, int chunkX, int chunkZ, boolean probe) {
        return structureStart(structure, chunkX, chunkZ);
    }
    /** Server thread: whether a chunk column's structures are known, so lookups there answer right; asks for them aside until they are. */
    default boolean structuresReady(int chunkX, int chunkZ) { return true; }
    /** A start of a structure in a chunk as /place structure makes one, in any biome, at real heights; null where it cannot start. */
    default @javax.annotation.Nullable net.minecraft.world.level.levelgen.structure.StructureStart placedStructure(net.minecraft.world.level.levelgen.structure.Structure structure, int chunkX, int chunkZ) { return null; }
    /** The chunk generator vanilla structure code sees this world through, at real heights, or null where it has none. */
    default @javax.annotation.Nullable net.minecraft.world.level.chunk.ChunkGenerator structureView() { return null; }
    /**
     * The nearest biome passing a test, searched as vanilla's /locate biome does: columns every {@code step} blocks
     * spiralling out to {@code radius}, the ground's biome first, then the caves under it. Null where there is none.
     */
    default @javax.annotation.Nullable com.mojang.datafixers.util.Pair<net.minecraft.core.BlockPos, net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>> findBiome(
            java.util.function.Predicate<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>> biomes, net.minecraft.core.BlockPos from, int radius, int step) { return null; }
    /** What structures reach a block, for checking. */
    default String structuresAt(int x, int y, int z) { return ""; }
    /** The biome generated at a block, worked out without generating its cube, or null if unknown. */
    default @javax.annotation.Nullable net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> biome(int x, int y, int z) { return null; }
    /** Called once the server level the cubes are for exists, before any cube generates there. */
    default void attach(ServerLevel level) {}
    /** The world closes: drop work queued for it. */
    default void detach() {}
    /** A cube was read from the save rather than generated. */
    default void loaded(int cubeX, int cubeY, int cubeZ) {}
    /** Generated ground height (top solid block) for a column. */
    int surfaceY(int x, int z);

    /** What {@link #surfaceYIfKnown} answers for a column whose ground is not worked out yet. */
    int UNKNOWN_Y = Integer.MIN_VALUE;

    /**
     * {@link #surfaceY} where it can be answered without waiting, else {@link #UNKNOWN_Y}. For the
     * server thread: a generator that reads map data for {@link #surfaceY} may wait on a download
     * there, and must override this to answer only from what it already holds.
     */
    default int surfaceYIfKnown(int x, int z) { return surfaceY(x, z); }
    /**
     * Lowest generated ground of a 16 by 16 cube column, for telling which cubes lie buried under it. Slow the first
     * time for a column; call off-thread.
     */
    default int lowestGround(int cubeX, int cubeZ) {
        int low = Integer.MAX_VALUE;
        for (int i = 0; i < 256; i++) low = Math.min(low, surfaceY((cubeX << 4) + (i & 15), (cubeZ << 4) + (i >> 4)));
        return low;
    }
    /** Lowest ground or water top of a cube column: the sea, not its bed. Slow on first use; call off-thread. */
    default int lowestSurface(int cubeX, int cubeZ) {
        int low = Integer.MAX_VALUE;
        for (int i = 0; i < 256; i++) {
            int x = (cubeX << 4) + (i & 15), z = (cubeZ << 4) + (i >> 4);
            low = Math.min(low, Math.max(surfaceY(x, z), waterY(x, z)));
        }
        return low;
    }
    /** Highest ground or water top of a cube column. Slow on first use; call off-thread. */
    default int highestSurface(int cubeX, int cubeZ) {
        int high = Integer.MIN_VALUE;
        for (int i = 0; i < 256; i++) {
            int x = (cubeX << 4) + (i & 15), z = (cubeZ << 4) + (i >> 4);
            high = Math.max(high, Math.max(surfaceY(x, z), waterY(x, z)));
        }
        return high;
    }
    /** Top generated water block of a column, or {@link Integer#MIN_VALUE} where it is dry. */
    default int waterY(int x, int z) { return Integer.MIN_VALUE; }
    /**
     * Highest generated block that blocks skylight in a column, used as the initial sky top. Under a
     * {@link io.github.pirut.chunks3.SkylightPolicy} ceiling it must be the highest at or below the ceiling.
     */
    default int skyTopY(int x, int z) { return surfaceY(x, z); }
    /**
     * Optional height above terrain and water along a zoom sightline. A distant probe can
     * return {@link #UNKNOWN_Y} to avoid loading extra data. The target and lighting still
     * use the exact {@link #skyTopY}.
     */
    default int zoomRayTopY(int x, int z) { return skyTopY(x, z); }
    /**
     * Fills a far-terrain column at a level: 16^3-voxel sections whose voxels are 2^level blocks,
     * covering every height the column's surface (and anything on it) can reach. Called from
     * worker threads.
     */
    void farColumn(int level, int columnX, int columnZ, FarColumn out);

    /**
     * Whether {@link #farColumn} also makes level {@link io.github.pirut.chunks3.far.Far#FINEST_LEVEL}, columns of
     * one-block voxels, which zoomed views ask for: a column of the very blocks the generator makes there, without
     * what only the cubes carve (caves) or place (structures). Off unless a generator says so, since a generator
     * written for levels from 1 up may divide by half a voxel; the far server ignores level 0 requests then.
     */
    default boolean farBlocks() { return false; }

    /**
     * Whether {@link #generate} runs safely on a background worker thread without scheduling
     * server-thread tasks via {@link io.github.pirut.chunks3.ServerCubeWorld#serverExecutor}.
     * Only generators returning {@code true} serve real-cube zoom patches in v1; others stay LOD cleanly.
     */
    default boolean zoomSnapshotsOffThread() { return false; }

    /**
     * The same column, which a generator that can may leave as runs alone: {@link FarColumn#packet} set and
     * no sections. The runs then hold exactly what {@link #farColumn} would have filled.
     */
    default void farColumnCompact(int level, int columnX, int columnZ, FarColumn out) { farColumn(level, columnX, columnZ, out); }

    /**
     * What sets this generator's far columns apart beyond its {@link #id}, such as whether they carry trees
     * guessed from the seed: far columns kept on disk are used again only while it is the same. Empty by default.
     */
    default String farFingerprint() { return ""; }

    /** Top block of the sea: players arrive on ground above it. */
    int seaLevel();
    /** Ground too cold or high for a new arrival to start on. */
    default boolean barren(int x, int z, int y) { return false; }
    /**
     * Whether a ground-level arrival is allowed here, for instance outside a generated enclosure.
     * Search runs on workers. Final placement can run on the server thread and must never block.
     */
    default boolean allowsLanding(int x, int z) { return true; }
    /** Height to keep loaded for an arrival. If the entire search is enclosed, try the roof. */
    default int landingY(int x, int z) {
        int ground = Math.max(surfaceY(x, z), waterY(x, z));
        return allowsLanding(x, z) ? ground : Math.max(ground, skyTopY(x, z));
    }
    /** Block X and Z around which new players arrive. */
    default int[] arrival() { return new int[]{0, 0}; }
    /** Where a block column is in the generator's own terms (such as latitude and longitude), or empty. */
    default String place(int x, int z) { return ""; }
    /**
     * Where a player standing at {@code feet} is, in the generator's own words (such as latitude,
     * longitude and height above the sea), for the /cubes where reply; empty for the engine's plain answer.
     */
    default String describe(net.minecraft.core.BlockPos feet) { return ""; }
    /**
     * Whether a failure while generating was the generator's data not being at hand yet, such as a
     * download server not answering: the engine then asks again a little later rather than giving up, sooner than
     * after other failures (5 s, doubling to 60 s, rather than 30 s to 5 min). Asked of each failure in the cause chain.
     * Data that is merely on its way is better thrown as {@link CubePending}.
     */
    default boolean missingData(Throwable failure) { return false; }

    // Climate, for weather and temperature mods (ProtoManly's Weather, Cold Sweat, Homeostatic, Tough as Nails). None by
    // default: those mods then keep their own weather and temperatures, with the cubes' heights. Never block or fetch.

    /**
     * Latitude in degrees of a block column, for seasons and climate: a Web Mercator world's by default (see
     * {@link #mercatorMetresPerBlock}), NaN where the world has none.
     */
    default double latitude(double x, double z) { return mercatorLatitude(mercatorMetresPerBlock(), z); }

    /** Latitude in degrees at block Z of a Web Mercator world of this scale (metres per block at the equator); NaN for 0. */
    static double mercatorLatitude(double metresPerBlock, double z) {
        if (!(metresPerBlock > 0) || !Double.isFinite(metresPerBlock) || !Double.isFinite(z)) return Double.NaN;
        double radius = 6_378_137.0, half = Math.PI * radius / metresPerBlock;
        double clamped = Math.max(-half, Math.min(half, z));
        return Math.toDegrees(2.0 * Math.atan(Math.exp(-clamped * metresPerBlock / radius)) - Math.PI / 2.0);
    }
    /** Longitude in degrees of a block column; NaN (the default) where the world has none. */
    default double longitude(double x, double z) { return Double.NaN; }
    /** The climatology at a position if it is in memory already, else null (the default). Any thread; never blocks. */
    @javax.annotation.Nullable default io.github.pirut.chunks3.compat.WeatherProfile.Climate climate(double x, double y, double z) { return null; }
    /** Air temperature at a block in °C, or NaN (the default) where the generator has none. Any thread; never blocks. */
    default double airTemperature(int x, int y, int z) { return Double.NaN; }
    /** Highest Y anything is generated at: above it every unedited cube is air and is never made. */
    default int highestGenerated() { return io.github.pirut.chunks3.CubeWorld.MAX_Y; }
    /**
     * For a world projected onto a sphere with Web Mercator (as the Earth is), its metres per block at
     * its home latitude; the far terrain then scales its haze to ground distance. 0 for a flat world.
     */
    default double mercatorMetresPerBlock() { return 0; }
    /** Credits for the data the world is made from, shown to players entering it, or empty. */
    default String credits() { return ""; }
    /**
     * Whether {@link #farPreview} makes quick stand-ins for a far level's columns: columns of the
     * same form made in a fraction of the time from a little coarse data, to show at once and be
     * replaced by the ones {@link #farColumn} makes.
     */
    default boolean farPreviews(int level) { return false; }
    /** Fills a quick stand-in for a far column; only for levels {@link #farPreviews} answers for. */
    default void farPreview(int level, int columnX, int columnZ, FarColumn out) { farColumn(level, columnX, columnZ, out); }
    /** Loads the little that {@link #farPreview} reads as far as the far levels reach round a point. Blocks; call off-thread. */
    default void preparePreview(int x, int z) { preparePreview(x, z, io.github.pirut.chunks3.far.Far.PREVIEW_LEVEL); }

    /** The same for the levels from {@code finest} up only: the coarsest levels' few pieces come ahead of a player's arrival, the rest once the ground round the player is in. */
    default void preparePreview(int x, int z, int finest) {}
    /** Loads whatever generating near a point will need, so the server thread never waits on it. Blocks; call off-thread. */
    default void prepare(int x, int z) {}
    /** Loads only what the cubes about a point need, before {@link #prepare} loads the rest. Blocks; call off-thread. */
    default void prepareNear(int x, int z) { prepare(x, z); }
    /** Loads what {@link #prepare} does and what the far levels read as far as they reach, for a player arriving. Blocks; call off-thread. */
    default void prepareFar(int x, int z) { prepare(x, z); }
    /**
     * Called on the server thread every {@link #prepareAroundTicks} ticks for each player near the cubes (not for
     * players in transit, see {@link io.github.pirut.chunks3.Cubic#addTransit}), with where they are, how fast and which
     * way they move, where they look and how far round them cubes are made: for fetching the data of the cubes they
     * will want next (ahead of them, toward the next band up or down) before a worker asks for it. It must not block:
     * queue the fetch and return. Never called when a generator leaves it out; a failure here is logged and skipped.
     *
     * <p>Unlike {@link #prepare}, which runs once at load and on arrivals in 2D, this follows play in 3D. A cube whose
     * data still isn't there when it is asked for can throw {@link CubePending}.
     */
    default void prepareAround(PlayerMotion motion) {}
    /** Ticks between {@link #prepareAround} calls for each player; at least 1. Read once, when the world opens. */
    default int prepareAroundTicks() { return 5; }
}
