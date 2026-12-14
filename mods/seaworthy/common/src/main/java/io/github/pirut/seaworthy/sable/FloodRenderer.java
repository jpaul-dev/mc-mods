package io.github.pirut.seaworthy.sable;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import io.github.pirut.seaworthy.hull.WaterSection;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3d;

/**
 * Draws the top of the floodwater inside hulls. The only water really there is the sea, whose surface is at sea
 * level, so water that has come in through a hole and stands lower than that would be invisible.
 *
 * <p>It is drawn with the entity translucent shader rather than the translucent block one, which Sable's water
 * occlusion cuts out inside the hull. Only ever loaded on the client.
 */
public final class FloodRenderer {
    private static final ResourceLocation WATER = ResourceLocation.withDefaultNamespace("block/water_still");
    private static final int ALPHA = 0xC0;
    private FloodRenderer() {
    }

    /**
     * After the translucent blocks.
     *
     * @param view the camera's rotation (the level's model-view matrix), with the camera at the origin
     */
    public static void render(Matrix4f view, Camera camera, float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return;
        ShipTracker tracker = ShipTracker.of(level);
        if (tracker == null || !tracker.hasVisibleWater()) return;

        TextureAtlasSprite sprite = mc.getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(WATER);
        RenderType type = RenderType.entityTranslucent(InventoryMenu.BLOCK_ATLAS);
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        VertexConsumer out = buffers.getBuffer(type);
        Vec3 cam = camera.getPosition();
        // Depending on the loader and version the camera's rotation is already applied (in RenderSystem's model-view
        // matrix) or still to be, so apply it only if it isn't.
        Matrix4f m = RenderSystem.getModelViewMatrix().equals(new Matrix4f(), 1e-5f) ? new Matrix4f(view) : new Matrix4f();
        float u0 = sprite.getU0(), u1 = sprite.getU1(), v0 = sprite.getV0(), v1 = sprite.getV1();
        Vector3d[] corners = new Vector3d[6];
        for (int i = 0; i < corners.length; i++) corners[i] = new Vector3d();
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        tracker.forEachHull(hull -> {
            if (!hull.hasSurface() || !(hull.subLevel() instanceof ClientSubLevel subLevel) || subLevel.isRemoved()) return;
            Pose3dc pose = subLevel.renderPose(partialTick);
            Vector3d centre = pose.transformPosition(new Vector3d(subLevel.getPlot().getBoundingBox().minX(),
                    subLevel.getPlot().getBoundingBox().minY(), subLevel.getPlot().getBoundingBox().minZ()));
            if (centre.distanceSquared(cam.x, cam.y, cam.z) > 512 * 512) return;
            at.set(centre.x, centre.y, centre.z);
            int tint = BiomeColors.getAverageWaterColor(level, at);
            int r = (tint >> 16) & 0xFF, g = (tint >> 8) & 0xFF, b = tint & 0xFF;
            WaterSection section = new WaterSection(hull.surfaceUp());
            hull.surface((x, y, z, height) -> {
                int count = section.cut(height);
                if (count < 3) return;
                for (int i = 0; i < count; i++) {
                    double[] p = section.corner(i);
                    pose.transformPosition(corners[i].set(x + .5 + p[0], y + .5 + p[1], z + .5 + p[2]));
                }
                at.set(corners[0].x, corners[0].y + .1, corners[0].z);
                int light = LevelRenderer.getLightColor(level, at);
                // A plane cuts a cube in three to six vertices. Emit one or two quads, repeating
                // the last vertex for a triangle so no water protrudes through the floor or wall.
                for (int first = 1; first < count - 1; first += 2) {
                    for (int j = 0; j < 4; j++) {
                        int i = j == 0 ? 0 : Math.min(count - 1, first + j - 1);
                        float u = u0 + (u1 - u0) * (float) section.u(i);
                        float v = v0 + (v1 - v0) * (float) section.v(i);
                        vertex(out, m, corners[i], cam, r, g, b, u, v, light, 0, 1, 0);
                    }
                }
            });
        });
        buffers.endBatch(type);
    }

    private static void vertex(VertexConsumer out, Matrix4f m, Vector3d p, Vec3 cam, int r, int g, int b,
                               float u, float v, int light, float nx, float ny, float nz) {
        out.addVertex(m, (float) (p.x - cam.x), (float) (p.y - cam.y), (float) (p.z - cam.z))
                .setColor(r, g, b, ALPHA)
                .setUv(u, v)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(light)
                .setNormal(nx, ny, nz);
    }
}
