package io.github.pirut.seaworthy.sable;

import io.github.pirut.seaworthy.hull.WaterColumn;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;

/** A tick-local window onto the water around a hull. Never force-load a chunk at the edge of a ship. */
final class WaterProbe extends WaterColumn {
    private final Level level;
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
    private final LevelChunk[] chunks = new LevelChunk[64];
    private FluidState lastWet;
    private int columnTop;

    WaterProbe(Level level) {
        this.level = level;
    }

    void finishTick() {
        java.util.Arrays.fill(chunks, null);
    }

    @Override
    protected boolean wet(int x, int y, int z) {
        int cx = x >> 4, cz = z >> 4;
        int slot = (cx & 7) | ((cz & 7) << 3);
        LevelChunk chunk = chunks[slot];
        if (chunk == null || chunk.getPos().x != cx || chunk.getPos().z != cz) {
            chunk = level.getChunkSource().getChunkNow(cx, cz);
            if (chunk == null) return false;
            chunks[slot] = chunk;
        }
        // WORLD_SURFACE includes every non-air block, including flowing and waterlogged blocks.
        columnTop = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
        if (y > columnTop) return false;
        FluidState state = chunk.getFluidState(pos.set(x, y, z));
        if (state.isEmpty() || !state.is(FluidTags.WATER)) return false;
        lastWet = state;
        return true;
    }

    @Override
    protected double height(int x, int y, int z) {
        // Vanilla flowing fluids only consult the block above to see whether the column continues.
        if (y == columnTop && (lastWet.getType() == Fluids.WATER || lastWet.getType() == Fluids.FLOWING_WATER))
            return lastWet.getOwnHeight();
        return lastWet.getHeight(level, pos.set(x, y, z));
    }
}
