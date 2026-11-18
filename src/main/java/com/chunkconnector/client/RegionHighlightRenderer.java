package com.chunkconnector.client;

import java.util.Arrays;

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

    // Horizontal steps per chunk side: one per block, because the ground glow has to follow the
    // terrain and the terrain changes per block.
    private static final int STEPS_PER_SIDE = 16;

    // The curtain is see-through except where the perimeter turns, which is solid.
    private static final int CURTAIN_ALPHA = 64;
    private static final int CORNER_ALPHA = 255;
    private static final float GRADIENT_BLOCKS = 5.0F;

    // The boundary glows where it meets the ground, and the curtain above catches that light
    // rather than the ground getting a band of its own. GLOW_RISE is how far up the light
    // reaches; the curtain is simply brighter and more opaque within it, so there is no seam to
    // see - which the separate band had, by construction.
    private static final float GLOW_RISE = 6.0F;
    private static final int GLOW_ALPHA = 235;
    private static final float GLOW_WHITEN = 0.35F;

    // Slow, and not in step along the boundary, so it reads as a light flickering rather than the
    // whole outline pulsing at once.
    private static final float FLICKER_MIN = 0.62F;

    // Top and bottom fade out over this rather than stopping dead. The curtain still has no real
    // limit - it just stops being visible before it gets there, the way distance does it.
    private static final float VERTICAL_FADE = 64.0F;

    // Each outline sits this far inside its own border rather than exactly on it, so two adjacent
    // regions do not land their curtains in the same plane and z-fight.
    private static final float INSET = 0.08F;

    // Depth-tested, so terrain hides it. Depth WRITE is off, which is what lets the far side of a
    // region blend through the near side. No culling, because a boundary is looked at from both
    // sides.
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
        // Culled at the player's own render distance, not at a fixed radius. Past it there is no
        // terrain drawn to occlude the curtain, so it used to hang in empty sky beyond the edge of
        // the world the player can actually see.
        double reach = minecraft.options.getEffectiveRenderDistance() * 16.0;
        double reachSqr = reach * reach;

        PoseStack poseStack = event.getPoseStack();
        poseStack.pushPose();
        poseStack.translate(-camera.x, -camera.y, -camera.z);
        Matrix4f pose = poseStack.last().pose();

        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        VertexConsumer consumer = buffers.getBuffer(REGION_SURFACE);

        float bottom = level.getMinBuildHeight();
        float top = level.getMaxBuildHeight();
        float seconds = (System.nanoTime() % 1_000_000_000_000L) / 1_000_000_000.0F;

        for (ClientRegionCache.Entry region : ClientRegionCache.regions()) {
            int rgb = region.colour();
            for (ChunkPos chunk : region.chunks()) {
                if (tooFar(chunk, camera, reachSqr)) {
                    continue;
                }
                int west = chunk.getMinBlockX();
                int east = chunk.getMaxBlockX() + 1;
                int north = chunk.getMinBlockZ();
                int south = chunk.getMaxBlockZ() + 1;
                int cx = chunk.x;
                int cz = chunk.z;

                // A side's end is only a corner when the perimeter actually turns there. Where the
                // neighbour along the side carries the same facing, the two sides are collinear
                // and simply merge - no post, no seam.
                if (!region.contains(cx - 1, cz)) {
                    side(pose, consumer, level, rgb, seconds, bottom, top,
                            west + INSET, north, west + INSET, south, west, north, 0, 1,
                            !sameSide(region, cx, cz - 1, -1, 0), !sameSide(region, cx, cz + 1, -1, 0));
                }
                if (!region.contains(cx + 1, cz)) {
                    side(pose, consumer, level, rgb, seconds, bottom, top,
                            east - INSET, north, east - INSET, south, east - 1, north, 0, 1,
                            !sameSide(region, cx, cz - 1, 1, 0), !sameSide(region, cx, cz + 1, 1, 0));
                }
                if (!region.contains(cx, cz - 1)) {
                    side(pose, consumer, level, rgb, seconds, bottom, top,
                            west, north + INSET, east, north + INSET, west, north, 1, 0,
                            !sameSide(region, cx - 1, cz, 0, -1), !sameSide(region, cx + 1, cz, 0, -1));
                }
                if (!region.contains(cx, cz + 1)) {
                    side(pose, consumer, level, rgb, seconds, bottom, top,
                            west, south - INSET, east, south - INSET, west, south - 1, 1, 0,
                            !sameSide(region, cx - 1, cz, 0, 1), !sameSide(region, cx + 1, cz, 0, 1));
                }
            }
        }

        buffers.endBatch(REGION_SURFACE);
        poseStack.popPose();
    }

    // Does the neighbouring chunk carry a perimeter side facing the same way? If so the two are
    // collinear and the join between them is not a corner.
    private static boolean sameSide(ClientRegionCache.Entry region, int chunkX, int chunkZ,
                                    int facingX, int facingZ) {
        return region.contains(chunkX, chunkZ)
                && !region.contains(chunkX + facingX, chunkZ + facingZ);
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        ClientRegionCache.clear();
    }

    private static boolean holdingLinker(Player player) {
        return player.getMainHandItem().getItem() instanceof ChunkLinkerItem
                || player.getOffhandItem().getItem() instanceof ChunkLinkerItem;
    }

    private static void side(Matrix4f pose, VertexConsumer consumer, ClientLevel level,
                             int rgb, float seconds, float bottom, float top,
                             float ax, float az, float bx, float bz,
                             int sampleX, int sampleZ, int stepX, int stepZ,
                             boolean startIsCorner, boolean endIsCorner) {
        for (int step = 0; step < STEPS_PER_SIDE; step++) {
            int blockX = sampleX + stepX * step;
            int blockZ = sampleZ + stepZ * step;
            // Nothing is drawn over a chunk the client has not loaded. Its heightmap answers with
            // the world bottom, which would put the glow on bedrock, and there is no terrain drawn
            // there to occlude the curtain anyway.
            if (!level.hasChunk(SectionPos.blockToSectionCoord(blockX), SectionPos.blockToSectionCoord(blockZ))) {
                continue;
            }
            // MOTION_BLOCKING, not MOTION_BLOCKING_NO_LEAVES: the no-leaves map is LIVE_WORLD and
            // never reaches a client, so asking for it would read an empty heightmap. This one
            // rides the water surface and ignores grass and flowers.
            float ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING, blockX, blockZ);

            float from = step / (float) STEPS_PER_SIDE;
            float to = (step + 1) / (float) STEPS_PER_SIDE;
            float x1 = Mth.lerp(from, ax, bx);
            float z1 = Mth.lerp(from, az, bz);
            float x2 = Mth.lerp(to, ax, bx);
            float z2 = Mth.lerp(to, az, bz);

            float hAlpha1 = horizontalAlpha(from, startIsCorner, endIsCorner);
            float hAlpha2 = horizontalAlpha(to, startIsCorner, endIsCorner);
            float flicker = flicker(seconds, x1, z1);

            float[] stations = stations(bottom, top, ground);
            for (int i = 0; i < stations.length - 1; i++) {
                float yLow = stations[i];
                float yHigh = stations[i + 1];
                if (yHigh - yLow < 0.01F) {
                    continue;
                }
                band(pose, consumer, rgb, x1, z1, x2, z2, yLow, yHigh,
                        hAlpha1, hAlpha2, ground, flicker, bottom, top);
            }
        }
    }

    // The heights the curtain is cut at. Dense where something changes - the two fades and the
    // glow - and one long span everywhere else, so a 384-block curtain costs a handful of quads
    // rather than one per block.
    private static float[] stations(float bottom, float top, float ground) {
        float[] stations = {
                bottom,
                bottom + VERTICAL_FADE,
                ground - 1.0F,
                ground,
                ground + GLOW_RISE * 0.25F,
                ground + GLOW_RISE * 0.6F,
                ground + GLOW_RISE,
                top - VERTICAL_FADE,
                top
        };
        for (int i = 0; i < stations.length; i++) {
            stations[i] = Mth.clamp(stations[i], bottom, top);
        }
        Arrays.sort(stations);
        return stations;
    }

    // Solid only where the perimeter turns. A straight run reads as one unbroken pane.
    private static float horizontalAlpha(float alongSide, boolean startIsCorner, boolean endIsCorner) {
        float best = CURTAIN_ALPHA;
        if (startIsCorner) {
            best = Math.max(best, cornerRamp(alongSide * STEPS_PER_SIDE));
        }
        if (endIsCorner) {
            best = Math.max(best, cornerRamp((1.0F - alongSide) * STEPS_PER_SIDE));
        }
        return best;
    }

    private static float cornerRamp(float blocksFromCorner) {
        float toward = Mth.clamp(blocksFromCorner / GRADIENT_BLOCKS, 0.0F, 1.0F);
        return Mth.lerp(toward, CORNER_ALPHA, CURTAIN_ALPHA);
    }

    private static void band(Matrix4f pose, VertexConsumer consumer, int rgb,
                             float x1, float z1, float x2, float z2, float yLow, float yHigh,
                             float hAlpha1, float hAlpha2, float ground, float flicker,
                             float bottom, float top) {
        int lowRgb = litColour(rgb, yLow, ground, flicker);
        int highRgb = litColour(rgb, yHigh, ground, flicker);

        quad(pose, consumer,
                x1, yLow, z1, lowRgb, alpha(hAlpha1, yLow, ground, flicker, bottom, top),
                x2, yLow, z2, lowRgb, alpha(hAlpha2, yLow, ground, flicker, bottom, top),
                x2, yHigh, z2, highRgb, alpha(hAlpha2, yHigh, ground, flicker, bottom, top),
                x1, yHigh, z1, highRgb, alpha(hAlpha1, yHigh, ground, flicker, bottom, top));
    }

    // How much of the ground light reaches this height: full at the ground and below it, falling
    // off over GLOW_RISE above. Full below rather than zero because the contact would otherwise
    // have a dark line through it; terrain occludes that stretch anyway.
    private static float glow(float y, float ground, float flicker) {
        if (y > ground + GLOW_RISE) {
            return 0.0F;
        }
        if (y <= ground) {
            return flicker;
        }
        float above = (y - ground) / GLOW_RISE;
        float falloff = 1.0F - above;
        return falloff * falloff * flicker;
    }

    // Brightened toward white where the light is strongest, because opacity alone reads as thicker
    // glass rather than as something glowing.
    private static int litColour(int rgb, float y, float ground, float flicker) {
        float lit = glow(y, ground, flicker) * GLOW_WHITEN;
        int red = Math.round(Mth.lerp(lit, (rgb >> 16) & 0xFF, 255));
        int green = Math.round(Mth.lerp(lit, (rgb >> 8) & 0xFF, 255));
        int blue = Math.round(Mth.lerp(lit, rgb & 0xFF, 255));
        return (red << 16) | (green << 8) | blue;
    }

    // The glow raises opacity TOWARDS GLOW_ALPHA rather than scaling what is already there — a
    // pane at a quarter opacity has to end up brighter where the light hits it, not a quarter of
    // brighter. The vertical fade then scales the result, so the top and bottom still go out
    // whatever else is happening at that height.
    private static int alpha(float horizontal, float y, float ground, float flicker,
                             float bottom, float top) {
        float fade = Math.min(
                Mth.clamp((y - bottom) / VERTICAL_FADE, 0.0F, 1.0F),
                Mth.clamp((top - y) / VERTICAL_FADE, 0.0F, 1.0F));
        float lit = Mth.lerp(glow(y, ground, flicker), horizontal, GLOW_ALPHA);
        return Mth.clamp(Math.round(lit * fade), 0, 255);
    }

    // Two slow waves of different periods, phased along the boundary, so neither the timing nor
    // the position repeats in any way the eye can lock onto.
    private static float flicker(float seconds, float x, float z) {
        float a = Mth.sin(seconds * 1.3F + (x + z) * 0.08F);
        float b = Mth.sin(seconds * 0.47F - (x - z) * 0.05F);
        float mixed = 0.5F + 0.25F * (a + b);
        return FLICKER_MIN + (1.0F - FLICKER_MIN) * Mth.clamp(mixed, 0.0F, 1.0F);
    }

    private static void quad(Matrix4f pose, VertexConsumer consumer,
                             float x1, float y1, float z1, int rgb1, int a1,
                             float x2, float y2, float z2, int rgb2, int a2,
                             float x3, float y3, float z3, int rgb3, int a3,
                             float x4, float y4, float z4, int rgb4, int a4) {
        vertex(pose, consumer, x1, y1, z1, rgb1, a1);
        vertex(pose, consumer, x2, y2, z2, rgb2, a2);
        vertex(pose, consumer, x3, y3, z3, rgb3, a3);
        vertex(pose, consumer, x4, y4, z4, rgb4, a4);
    }

    private static void vertex(Matrix4f pose, VertexConsumer consumer,
                               float x, float y, float z, int rgb, int alpha) {
        consumer.addVertex(pose, x, y, z)
                .setColor((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF, alpha);
    }

    private static boolean tooFar(ChunkPos chunk, Vec3 camera, double reachSqr) {
        double dx = Math.max(0.0, Math.max(chunk.getMinBlockX() - camera.x, camera.x - (chunk.getMaxBlockX() + 1)));
        double dz = Math.max(0.0, Math.max(chunk.getMinBlockZ() - camera.z, camera.z - (chunk.getMaxBlockZ() + 1)));
        return dx * dx + dz * dz > reachSqr;
    }

    private RegionHighlightRenderer() {
    }
}
