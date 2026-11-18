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
    private static final int CORNER_ALPHA = 204;
    private static final float GRADIENT_BLOCKS = 5.0F;

    // The boundary glows where it meets the ground, and the curtain above catches that light
    // rather than the ground getting a band of its own. GLOW_RISE is how far up the light
    // reaches; the curtain is simply brighter and more opaque within it, so there is no seam to
    // see - which the separate band had, by construction.
    private static final float GLOW_RISE = 6.0F;
    private static final int GLOW_ALPHA = 235;
    private static final float GLOW_WHITEN = 0.35F;

    // How dark the shimmer is allowed to pull the light down. Not to nothing - the boundary
    // should never go out, only brighten and dim.
    private static final float SHIMMER_FLOOR = 0.55F;

    // Vertical stations through the lit stretch: one per block, so the diagonal shimmer has
    // vertices to be sampled at.
    private static final int GLOW_STEPS = 7;

    // Top and bottom fade out over this rather than stopping dead. The curtain still has no real
    // limit - it just stops being visible before it gets there, the way distance does it.
    private static final float VERTICAL_FADE = 64.0F;

    // Nudged inward ONLY where the chunk across the border belongs to a different region.
    //
    // Two regions sharing a border would otherwise land their curtains in the same plane and
    // z-fight. Applying it everywhere was the easy version and the wrong one: it lifted every
    // pane off the chunk line, so perpendicular panes met a twelfth of a block apart and corners
    // never closed. The border belongs exactly on the chunk boundary, and the nudge belongs only
    // where there is something to collide with - which is rare.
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
                    float in = inset(region, cx - 1, cz);
                    side(pose, consumer, level, rgb, seconds, bottom, top,
                            west + in, north, west + in, south, west, north, 0, 1,
                            !sameSide(region, cx, cz - 1, -1, 0), !sameSide(region, cx, cz + 1, -1, 0));
                }
                if (!region.contains(cx + 1, cz)) {
                    float in = inset(region, cx + 1, cz);
                    side(pose, consumer, level, rgb, seconds, bottom, top,
                            east - in, north, east - in, south, east - 1, north, 0, 1,
                            !sameSide(region, cx, cz - 1, 1, 0), !sameSide(region, cx, cz + 1, 1, 0));
                }
                if (!region.contains(cx, cz - 1)) {
                    float in = inset(region, cx, cz - 1);
                    side(pose, consumer, level, rgb, seconds, bottom, top,
                            west, north + in, east, north + in, west, north, 1, 0,
                            !sameSide(region, cx - 1, cz, 0, -1), !sameSide(region, cx + 1, cz, 0, -1));
                }
                if (!region.contains(cx, cz + 1)) {
                    float in = inset(region, cx, cz + 1);
                    side(pose, consumer, level, rgb, seconds, bottom, top,
                            west, south - in, east, south - in, west, south - 1, 1, 0,
                            !sameSide(region, cx - 1, cz, 0, 1), !sameSide(region, cx + 1, cz, 0, 1));
                }
            }
        }

        buffers.endBatch(REGION_SURFACE);
        poseStack.popPose();
    }

    // Only the chunk across a shared border with ANOTHER region earns the nudge. An unlinked
    // neighbour has no curtain to collide with, so the pane sits exactly on the chunk line.
    private static float inset(ClientRegionCache.Entry region, int chunkX, int chunkZ) {
        ClientRegionCache.Entry neighbour = ClientRegionCache.at(new ChunkPos(chunkX, chunkZ));
        return neighbour != null && !neighbour.id().equals(region.id()) ? INSET : 0.0F;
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

            float[] stations = stations(bottom, top, ground);
            for (int i = 0; i < stations.length - 1; i++) {
                float yLow = stations[i];
                float yHigh = stations[i + 1];
                if (yHigh - yLow < 0.01F) {
                    continue;
                }
                band(pose, consumer, rgb, seconds, x1, z1, x2, z2, yLow, yHigh,
                        hAlpha1, hAlpha2, ground, bottom, top);
            }
        }
    }

    // The heights the curtain is cut at. Dense where something changes - the two fades and the
    // glow - and one long span everywhere else, so a 384-block curtain costs a handful of quads
    // rather than one per block.
    private static float[] stations(float bottom, float top, float ground) {
        // A block apart through the lit stretch, because the shimmer is a diagonal pattern and a
        // pattern sampled at the vertices needs vertices to be sampled at. Coarse everywhere else,
        // where nothing varies with height except the two fades.
        float[] stations = new float[GLOW_STEPS + 5];
        int n = 0;
        stations[n++] = bottom;
        stations[n++] = bottom + VERTICAL_FADE;
        for (int i = 0; i <= GLOW_STEPS; i++) {
            stations[n++] = ground - 1.0F + (GLOW_RISE + 1.0F) * i / GLOW_STEPS;
        }
        stations[n++] = top - VERTICAL_FADE;
        stations[n] = top;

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

    // Every value is computed per VERTEX. Doing it once per horizontal step and applying it flat
    // across that step is what produced the fixed bands of differing opacity: each block got one
    // number and wore it from top to bottom. Evaluated at the vertices, neighbouring quads agree
    // exactly where they meet, and the pattern runs continuously across the whole curtain.
    private static void band(Matrix4f pose, VertexConsumer consumer, int rgb, float seconds,
                             float x1, float z1, float x2, float z2, float yLow, float yHigh,
                             float hAlpha1, float hAlpha2, float ground, float bottom, float top) {
        float lit11 = lit(seconds, x1, z1, yLow, ground);
        float lit21 = lit(seconds, x2, z2, yLow, ground);
        float lit22 = lit(seconds, x2, z2, yHigh, ground);
        float lit12 = lit(seconds, x1, z1, yHigh, ground);

        quad(pose, consumer,
                x1, yLow, z1, litColour(rgb, lit11), alpha(hAlpha1, lit11, yLow, bottom, top),
                x2, yLow, z2, litColour(rgb, lit21), alpha(hAlpha2, lit21, yLow, bottom, top),
                x2, yHigh, z2, litColour(rgb, lit22), alpha(hAlpha2, lit22, yHigh, bottom, top),
                x1, yHigh, z1, litColour(rgb, lit12), alpha(hAlpha1, lit12, yHigh, bottom, top));
    }

    // How strongly the ground light reaches this point: the falloff with height, modulated by the
    // shimmer travelling across the surface.
    private static float lit(float seconds, float x, float z, float y, float ground) {
        float falloff;
        if (y > ground + GLOW_RISE) {
            return 0.0F;
        } else if (y <= ground) {
            // Full at the contact and below it, rather than zero, or the join would have a dark
            // line through it. Terrain occludes that stretch anyway.
            falloff = 1.0F;
        } else {
            float above = (y - ground) / GLOW_RISE;
            falloff = (1.0F - above) * (1.0F - above);
        }
        return falloff * (SHIMMER_FLOOR + (1.0F - SHIMMER_FLOOR) * shimmer(seconds, x, z, y));
    }

    // Two diagonal bands crossing at different angles and speeds, taking the brighter of the
    // two - the same construction as Foghorn's bubble edge, and for the same reason: one moving
    // stripe reads as a scanline, two crossing ones read as a shimmer.
    //
    // The surface coordinate is (x + z) along the boundary and y up it. x + z is continuous
    // everywhere on a chunk-aligned perimeter, including around corners, so the pattern crosses
    // from one side to the next without a seam or a restart.
    private static float shimmer(float seconds, float x, float z, float y) {
        float along = x + z;
        float band1 = Mth.sin((along + y) * 0.55F + seconds * 1.3F) * 0.5F + 0.5F;
        float band2 = Mth.sin((along - y) * 0.41F - seconds * 0.9F) * 0.5F + 0.5F;
        return Math.max(band1, band2);
    }

    // Brightened toward white where the light is strongest, because opacity alone reads as thicker
    // glass rather than as something glowing.
    private static int litColour(int rgb, float lit) {
        float toward = lit * GLOW_WHITEN;
        int red = Math.round(Mth.lerp(toward, (rgb >> 16) & 0xFF, 255));
        int green = Math.round(Mth.lerp(toward, (rgb >> 8) & 0xFF, 255));
        int blue = Math.round(Mth.lerp(toward, rgb & 0xFF, 255));
        return (red << 16) | (green << 8) | blue;
    }

    // The light raises opacity TOWARDS GLOW_ALPHA rather than scaling what is already there — a
    // pane at a quarter opacity has to end up brighter where the light hits it, not a quarter of
    // brighter. The vertical fade then scales the result, so the top and bottom still go out
    // whatever else is happening at that height.
    private static int alpha(float horizontal, float lit, float y, float bottom, float top) {
        float fade = Math.min(
                Mth.clamp((y - bottom) / VERTICAL_FADE, 0.0F, 1.0F),
                Mth.clamp((top - y) / VERTICAL_FADE, 0.0F, 1.0F));
        return Mth.clamp(Math.round(Mth.lerp(lit, horizontal, GLOW_ALPHA) * fade), 0, 255);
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
