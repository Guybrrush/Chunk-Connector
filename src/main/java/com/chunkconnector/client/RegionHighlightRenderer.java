package com.chunkconnector.client;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import org.joml.Matrix4f;

import com.chunkconnector.ChunkConnector;
import com.chunkconnector.item.ChunkLinkerItem;

// Draws a region's boundary as a translucent curtain in the region's own colour.
//
// Only the PERIMETER is drawn - a chunk side is included exactly when the chunk beyond it is not
// in the same region. Interior borders are left out on purpose: the point of a region is that its
// members behave as one body, and drawing the seams inside it would say the opposite. What a
// player needs to see is where the body ends, as one outline rather than a grid of boxes.
//
// Shown only while the Chunk Linker is held. Regions are a build-time concern, and a permanent
// overlay across a base would be unusable.
@EventBusSubscriber(modid = ChunkConnector.MODID, value = Dist.CLIENT)
public final class RegionHighlightRenderer {

    // Each perimeter side is a vertical strip split along its length so vertex colours can carry a
    // gradient. One quad per block is more than the gradient needs, but it is also exactly what the
    // ground band needs, so both walk the side the same way.
    private static final int STEPS_PER_SIDE = 16;

    // The curtain is see-through except at the chunk corners, which are solid. Everything between
    // fades to this over GRADIENT_BLOCKS, so a corner reads as a post without one being drawn.
    private static final int CURTAIN_ALPHA = 64;
    private static final int CORNER_ALPHA = 255;
    private static final float GRADIENT_BLOCKS = 5.0F;

    // The band where the boundary meets the ground, which is the part a player actually navigates
    // by. One block tall, never more, so it reads as a line on the terrain rather than a second
    // wall standing on it.
    private static final float GROUND_BAND_HEIGHT = 1.0F;
    private static final int GROUND_ALPHA_MIN = 90;
    private static final int GROUND_ALPHA_MAX = 255;
    // A travelling wave rather than a uniform pulse: phase comes from world position along the
    // boundary, so the shimmer runs along it continuously and does not restart at chunk borders.
    private static final float SHIMMER_WAVELENGTH = 9.0F;
    private static final float SHIMMER_SPEED = 3.0F;

    // Beyond this there is nothing useful to read off the outline, and the chunk is likely not
    // even rendered. Measured to the nearest point of a chunk, not its centre.
    private static final double MAX_DISTANCE = 192.0;
    private static final double MAX_DISTANCE_SQR = MAX_DISTANCE * MAX_DISTANCE;

    // Each outline sits this far inside its own border rather than exactly on it.
    //
    // Two adjacent regions share a border, and drawn on the line itself their curtains would land
    // in the same plane and z-fight - precisely where two colours matter most, since the two
    // halves of a freshly split region are always adjacent.
    private static final float INSET = 0.08F;

    // Depth-tested, so terrain hides it: the stretch of boundary that runs underground stays
    // underground, and an obstacle in front of it occludes it like anything else.
    //
    // Depth WRITE is off, which is what lets the far side of a region blend through the near side
    // instead of the first curtain drawn hiding every one behind it. No culling, because a
    // boundary is looked at from both sides.
    private static final RenderType REGION_SURFACE = RenderType.create(
            ChunkConnector.MODID + "_region_surface",
            DefaultVertexFormat.POSITION_COLOR,
            VertexFormat.Mode.QUADS,
            1536,
            false,
            true,
            RenderType.CompositeState.builder()
                    .setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
                    .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                    .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                    .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                    .setCullState(RenderStateShard.NO_CULL)
                    .setOutputState(RenderStateShard.ITEM_ENTITY_TARGET)
                    .createCompositeState(false));

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        // AFTER_PARTICLES rather than one of the block stages: it is the stage documented for
        // effects like this, and it runs inside the fabulous-graphics target that this render type
        // outputs to.
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            return;
        }
        if (ClientRegionCache.regions().isEmpty()) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        Player player = minecraft.player;
        ClientLevel level = minecraft.level;
        if (player == null || level == null || !holdingLinker(player)) {
            return;
        }

        Vec3 camera = event.getCamera().getPosition();
        PoseStack poseStack = event.getPoseStack();
        poseStack.pushPose();
        // Everything below is in world coordinates; the pose arrives camera-relative.
        poseStack.translate(-camera.x, -camera.y, -camera.z);
        Matrix4f pose = poseStack.last().pose();

        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        VertexConsumer consumer = buffers.getBuffer(REGION_SURFACE);

        float bottom = level.getMinBuildHeight();
        float top = level.getMaxBuildHeight();
        float seconds = System.nanoTime() / 1_000_000_000.0F;

        for (ClientRegionCache.Entry region : ClientRegionCache.regions()) {
            int rgb = region.colour();
            for (ChunkPos chunk : region.chunks()) {
                if (tooFar(chunk, camera)) {
                    continue;
                }
                int west = chunk.getMinBlockX();
                int east = chunk.getMaxBlockX() + 1;
                int north = chunk.getMinBlockZ();
                int south = chunk.getMaxBlockZ() + 1;

                // The inset always points away from the missing neighbour, which is inward. The
                // sampled column is the one inside the region, so the ground band follows the
                // terrain the region actually covers.
                if (!region.contains(chunk.x - 1, chunk.z)) {
                    side(pose, consumer, level, rgb, seconds, bottom, top,
                            west + INSET, north, west + INSET, south, west, north, 0, 1);
                }
                if (!region.contains(chunk.x + 1, chunk.z)) {
                    side(pose, consumer, level, rgb, seconds, bottom, top,
                            east - INSET, north, east - INSET, south, east - 1, north, 0, 1);
                }
                if (!region.contains(chunk.x, chunk.z - 1)) {
                    side(pose, consumer, level, rgb, seconds, bottom, top,
                            west, north + INSET, east, north + INSET, west, north, 1, 0);
                }
                if (!region.contains(chunk.x, chunk.z + 1)) {
                    side(pose, consumer, level, rgb, seconds, bottom, top,
                            west, south - INSET, east, south - INSET, west, south - 1, 1, 0);
                }
            }
        }

        buffers.endBatch(REGION_SURFACE);
        poseStack.popPose();
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        ClientRegionCache.clear();
    }

    private static boolean holdingLinker(Player player) {
        return player.getMainHandItem().getItem() instanceof ChunkLinkerItem
                || player.getOffhandItem().getItem() instanceof ChunkLinkerItem;
    }

    // One side of the perimeter: the full-height curtain, and the band where it meets the ground.
    private static void side(Matrix4f pose, VertexConsumer consumer, ClientLevel level,
                             int rgb, float seconds, float bottom, float top,
                             float ax, float az, float bx, float bz,
                             int sampleX, int sampleZ, int stepX, int stepZ) {
        for (int step = 0; step < STEPS_PER_SIDE; step++) {
            float from = step / (float) STEPS_PER_SIDE;
            float to = (step + 1) / (float) STEPS_PER_SIDE;

            float x1 = Mth.lerp(from, ax, bx);
            float z1 = Mth.lerp(from, az, bz);
            float x2 = Mth.lerp(to, ax, bx);
            float z2 = Mth.lerp(to, az, bz);

            int alpha1 = curtainAlpha(from);
            int alpha2 = curtainAlpha(to);
            quad(pose, consumer, x1, z1, x2, z2, bottom, top, rgb, alpha1, alpha2);

            groundBand(pose, consumer, level, rgb, seconds, x1, z1, x2, z2,
                    sampleX + stepX * step, sampleZ + stepZ * step);
        }
    }

    // Solid at the ends, fading inward. The ends of a side are the chunk corners, and consecutive
    // sides along a straight run share them, so a run of chunks reads as posts every sixteen
    // blocks with glass between - without a single post being drawn as its own geometry.
    private static int curtainAlpha(float alongSide) {
        float blocksFromEnd = Math.min(alongSide, 1.0F - alongSide) * STEPS_PER_SIDE;
        float toward = Mth.clamp(blocksFromEnd / GRADIENT_BLOCKS, 0.0F, 1.0F);
        return Math.round(Mth.lerp(toward, CORNER_ALPHA, CURTAIN_ALPHA));
    }

    private static void groundBand(Matrix4f pose, VertexConsumer consumer, ClientLevel level,
                                   int rgb, float seconds,
                                   float x1, float z1, float x2, float z2, int sampleX, int sampleZ) {
        // An unloaded chunk answers the heightmap query with the world bottom, which would lay the
        // band along bedrock. Better to draw nothing there than something wrong.
        if (!level.hasChunk(SectionPos.blockToSectionCoord(sampleX), SectionPos.blockToSectionCoord(sampleZ))) {
            return;
        }
        // MOTION_BLOCKING, not MOTION_BLOCKING_NO_LEAVES: the no-leaves map is LIVE_WORLD and is
        // never sent to clients, so asking for it here would read an empty heightmap. This one
        // rides the water surface and ignores grass and flowers, which is what a boundary wants.
        float ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING, sampleX, sampleZ);

        int alpha = shimmerAlpha(seconds, x1, z1);
        quad(pose, consumer, x1, z1, x2, z2, ground, ground + GROUND_BAND_HEIGHT, rgb, alpha, alpha);
    }

    // Phase from world position rather than from the step index, so the wave runs along the whole
    // boundary as one and does not reset at every chunk.
    private static int shimmerAlpha(float seconds, float x, float z) {
        float along = (x + z) / SHIMMER_WAVELENGTH;
        float wave = 0.5F + 0.5F * Mth.sin(along - seconds * SHIMMER_SPEED);
        return Math.round(Mth.lerp(wave, GROUND_ALPHA_MIN, GROUND_ALPHA_MAX));
    }

    private static void quad(Matrix4f pose, VertexConsumer consumer,
                             float x1, float z1, float x2, float z2,
                             float bottom, float top, int rgb, int alphaStart, int alphaEnd) {
        int red = (rgb >> 16) & 0xFF;
        int green = (rgb >> 8) & 0xFF;
        int blue = rgb & 0xFF;

        consumer.addVertex(pose, x1, bottom, z1).setColor(red, green, blue, alphaStart);
        consumer.addVertex(pose, x2, bottom, z2).setColor(red, green, blue, alphaEnd);
        consumer.addVertex(pose, x2, top, z2).setColor(red, green, blue, alphaEnd);
        consumer.addVertex(pose, x1, top, z1).setColor(red, green, blue, alphaStart);
    }

    private static boolean tooFar(ChunkPos chunk, Vec3 camera) {
        // Distance to the nearest point of the chunk rather than its centre, so a chunk you are
        // standing at the edge of is never culled.
        double dx = Math.max(0.0, Math.max(chunk.getMinBlockX() - camera.x, camera.x - (chunk.getMaxBlockX() + 1)));
        double dz = Math.max(0.0, Math.max(chunk.getMinBlockZ() - camera.z, camera.z - (chunk.getMaxBlockZ() + 1)));
        return dx * dx + dz * dz > MAX_DISTANCE_SQR;
    }

    private RegionHighlightRenderer() {
    }
}
