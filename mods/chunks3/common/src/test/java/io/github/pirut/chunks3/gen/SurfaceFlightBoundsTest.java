package io.github.pirut.chunks3.gen;

import static org.junit.jupiter.api.Assertions.*;

import io.github.pirut.chunks3.SurfaceFlight;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.junit.jupiter.api.Test;

class SurfaceFlightBoundsTest {
    @Test void deepOceanUsesAWaterSkinRatherThanTheSeabedToSeaLevelStack() {
        CubeGenerator ocean = new CubeGenerator() {
            public String id() { return "test-ocean"; }
            public LevelChunkSection generate(int x, int y, int z) { return null; }
            public void farColumn(int level, int x, int z, FarColumn out) {}
            public int surfaceY(int x, int z) { return -10_000; }
            public int waterY(int x, int z) { return 63; }
            public int seaLevel() { return 63; }
        };
        assertEquals(-10_000, ocean.lowestGround(0, 0), "burial still uses the bed");
        assertEquals(63, ocean.lowestSurface(0, 0));
        assertEquals(63, ocean.highestSurface(0, 0));
        LongArrayList cubes = new LongArrayList();
        SurfaceFlight.column(0, 0, ocean.lowestSurface(0, 0), ocean.highestSurface(0, 0), 8, 263, 8, cubes::add);
        assertEquals(8, cubes.size(), "bounded skin even over a ten-kilometre trench");
    }

    @Test void cachedGeneratorBoundsMatchEveryBlockAcrossShoresAndNegativeCoordinates() {
        SurfaceGenerator country = new SurfacePacketFixtures.Country(0);
        for (int cz = -2; cz <= 2; cz++) for (int cx = -2; cx <= 2; cx++) {
            int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE, bed = Integer.MAX_VALUE;
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                int bx = (cx << 4) + x, bz = (cz << 4) + z;
                int ground = country.surfaceY(bx, bz), surface = Math.max(ground, country.waterY(bx, bz));
                bed = Math.min(bed, ground); low = Math.min(low, surface); high = Math.max(high, surface);
            }
            assertEquals(bed, country.lowestGround(cx, cz));
            assertEquals(low, country.lowestSurface(cx, cz));
            assertEquals(high, country.highestSurface(cx, cz));
        }
    }

    @Test void undergroundAndZoomBoundsStayDistinctWhenTheGeneratorAddsATower() {
        var tower = new SurfacePacketFixtures.Country(0) {
            @Override protected int extraColumnTop(int cx, int cz) {
                return cx == -1 && cz == 2 ? 891 : Integer.MIN_VALUE;
            }
        };
        assertEquals(891, tower.highestSurface(-1, 2));
        assertFalse(tower.isPureSky(-1, 891 >> 4, 2));
        assertTrue(tower.isPureSky(-1, (891 >> 4) + 1, 2));
        assertTrue(tower.isPureSky(0, 891 >> 4, 2));
        assertEquals(new SurfacePacketFixtures.Country(0).lowestGround(-1, 2), tower.lowestGround(-1, 2));
        assertTrue(tower.allowsLanding(-1, 32));
    }

    @Test void probesSkipPlacementDataButTreeRootsUseIt() {
        var country = new SurfacePacketFixtures.Country(4) {
            @Override protected Surface placementSurface(int x, int z, int ground, int water, int slope) {
                throw new AssertionError("placement requested");
            }
        };
        assertNotNull(country.biome(0, 200, 0));
        assertNotNull(country.findBiome(b -> true, net.minecraft.core.BlockPos.ZERO, 16, 4));
        assertEquals(country.skyTopY(0, 0), country.zoomRayTopY(0, 0));
        assertThrows(AssertionError.class, () -> country.treeCoverAt(0, 0, 12, 0));
    }

    @Test void enclosedLandingHoldsTheRoofOnlyWhenTheSearchRunsOutOfGround() {
        var enclosed = new SurfacePacketFixtures.Country(0) {
            @Override public boolean allowsLanding(int x, int z) { return x >= 16; }
            @Override protected void ground(int x, int z, int[] out) { out[0] = 90; out[1] = DRY; }
            @Override public int skyTopY(int x, int z) { return 891; }
        };
        for (int reach : new int[]{0, 8, 64}) {
            int[] at = io.github.pirut.chunks3.CubicEvents.landing(enclosed, new int[]{0, 0}, reach, false);
            assertEquals(reach < 16 ? 891 : 90, enclosed.landingY(at[0], at[1]));
        }
    }

    @Test void lowCoastalEnclosureCanExtendPastTheFirst256Blocks() {
        var enclosed = new SurfacePacketFixtures.Country(0) {
            @Override public boolean allowsLanding(int x, int z) { return Math.max(Math.abs(x), Math.abs(z)) > 300; }
            @Override protected void ground(int x, int z, int[] out) { out[0] = seaLevel() + 1; out[1] = DRY; }
        };
        int[] at = io.github.pirut.chunks3.CubicEvents.landing(enclosed, new int[]{0, 0}, 512, true);
        assertTrue(enclosed.allowsLanding(at[0], at[1]));
        assertTrue(Math.max(Math.abs(at[0]), Math.abs(at[1])) <= 512);
    }

    @Test void landingAvoidsEnclosedGroundEvenAtTheCoast() {
        for (int h : new int[]{25, 90}) {
            var enclosed = new SurfacePacketFixtures.Country(0) {
                @Override public boolean allowsLanding(int x, int z) { return x >= 16; }
                @Override protected void ground(int x, int z, int[] out) { out[0] = h; out[1] = DRY; }
            };
            int[] at = io.github.pirut.chunks3.CubicEvents.landing(enclosed, new int[]{0, 0}, 64, false);
            assertTrue(enclosed.allowsLanding(at[0], at[1]));
        }
    }
}
