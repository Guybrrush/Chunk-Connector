package com.chunkconnector.client;

import java.util.HashSet;
import java.util.OptionalDouble;
import java.util.Set;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.FastColor;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import org.joml.Matrix4f;

import com.chunkconnector.ChunkConnector;
import com.chunkconnector.item.ChunkLinkerItem;

// Draws a region outline in the world as a fence around its border.
//
// Only the PERIMETER is drawn - a chunk side is included exactly when the chunk beyond it is not
// in the same region. Interior borders are left out on purpose: the point of a region is that its
// members behave as one body, and drawing the seams inside it would say the opposite. What a
// player needs to see is where the body ends.
//
// Shown only while the Chunk Linker is held. Regions are a build-time concern, and a permanent
// overlay across a base would be unusable.
@EventBusSubscriber(modid = ChunkConnector.MODID, value = Dist.CLIENT)
public final class RegionHighlightRenderer {

    // The fence is a band around the camera rather than full world height. Full height would cost
    // nothing to draw but reads terribly: from the ground you would see a wall vanishing into the
    // sky, with no sense of where you are in it. A band stays centred on the player, so the
    // outline is always at eye level wherever you stand.
    private static final int BAND_ABOVE = 10;
    private static final int BAND_BELOW = 10;

    // Beyond this there is nothing useful to read off the outline, and the chunk is likely not
    // even rendered. Measured to the nearest point of a chunk, not its centre.
    private static final double MAX_DISTANCE = 192.0;
    private static final double MAX_DISTANCE_SQR = MAX_DISTANCE * MAX_DISTANCE;

    private static final int SOLID_ALPHA = 220;
    private static final int THROUGH_ALPHA = 70;

    // Each outline sits this far inside its own border rather than exactly on it.
    //
    // Two adjacent regions share a border, and drawn on the line itself their outlines would land
    // in the same place and blend into one muddy colour - precisely where two colours matter most,
    // since the two halves of a freshly split region are always adjacent. Nudged inward they end
    // up a sixth of a block apart and read as two outlines. The offset is far too small to
    // misreport where the border actually is.
    private static final float INSET = 0.08F;

    // A see-through twin of RenderType.lines(). Depth test off and depth write off, so it draws
    // over terrain instead of being hidden by it.
    //
    // Needed because the one place you most need to see the far side of a region is from inside
    // it, where every bit of it is behind a wall. Drawn faintly underneath the depth-tested pass,
    // which gives the usual x-ray outline: solid where visible, a ghost where occluded, and the
    // difference between the two is what tells you which side of the border you are on.
    private static final RenderType SEE_THROUGH_LINES = RenderType.create(
            ChunkConnector.MODID + "_region_lines_see_through",
            DefaultVertexFormat.POSITION_COLOR_NORMAL,
            VertexFormat.Mode.LINES,
            1536,
            RenderType.CompositeState.builder()
                    .setShaderState(RenderStateShard.RENDERTYPE_LINES_SHADER)
                    .setLineState(new RenderStateShard.LineStateShard(OptionalDouble.empty()))
                    .setLayeringState(RenderStateShard.VIEW_OFFSET_Z_LAYERING)
                    .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                    .setOutputState(RenderStateShard.ITEM_ENTITY_TARGET)
                    .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                    .setCullState(RenderStateShard.NO_CULL)
                    .setDepthTestState(RenderStateShard.NO_DEPTH_TEST)
                    .createCompositeState(false));

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        // AFTER_PARTICLES rather than one of the block stages: it is the stage documented for
        // effects like this, and it runs inside the fabulous-graphics target that the lines render
        // type outputs to.
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            return;
        }
        if (ClientRegionCache.regions().isEmpty()) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        Player player = minecraft.player;
        if (player == null || minecraft.level == null || !holdingLinker(player)) {
            return;
        }

        Vec3 camera = event.getCamera().getPosition();
        int bandBottom = Math.max(minecraft.level.getMinBuildHeight(),
                (int) Math.floor(camera.y) - BAND_BELOW);
        int bandTop = Math.min(minecraft.level.getMaxBuildHeight(),
                (int) Math.floor(camera.y) + BAND_ABOVE);
        if (bandTop <= bandBottom) {
            return;
        }

        PoseStack poseStack = event.getPoseStack();
        poseStack.pushPose();
        // Everything below is in world coordinates; the pose arrives camera-relative.
        poseStack.translate(-camera.x, -camera.y, -camera.z);
        Matrix4f pose = poseStack.last().pose();

        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();

        // The faint pass first, so where both are drawn the solid line is the one on top. Each is
        // flushed on its own: a MultiBufferSource batches per render type and flushes in an order
        // of its own choosing, which for two overlapping passes is not good enough.
        emit(pose, buffers.getBuffer(SEE_THROUGH_LINES), camera, bandBottom, bandTop, THROUGH_ALPHA);
        buffers.endBatch(SEE_THROUGH_LINES);
        emit(pose, buffers.getBuffer(RenderType.lines()), camera, bandBottom, bandTop, SOLID_ALPHA);
        buffers.endBatch(RenderType.lines());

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

    private static void emit(Matrix4f pose, VertexConsumer consumer, Vec3 camera,
                             int bandBottom, int bandTop, int alpha) {
        // Verticals are deduplicated, horizontals are not: a corner is an endpoint of two
        // perimeter sides, and two blended lines in the same place would be visibly brighter than
        // the rest of the outline. No horizontal side is ever emitted twice for one region.
        Set<Long> verticals = new HashSet<>();

        for (ClientRegionCache.Entry region : ClientRegionCache.regions()) {
            int colour = FastColor.ARGB32.color(alpha, region.colour());
            verticals.clear();

            for (ChunkPos chunk : region.chunks()) {
                if (tooFar(chunk, camera)) {
                    continue;
                }
                int west = chunk.getMinBlockX();
                int east = chunk.getMaxBlockX() + 1;
                int north = chunk.getMinBlockZ();
                int south = chunk.getMaxBlockZ() + 1;

                // The inset always points away from the missing neighbour, which is inward.
                if (!region.contains(chunk.x - 1, chunk.z)) {
                    side(pose, consumer, colour, verticals, west, north, west, south, INSET, 0.0F, bandBottom, bandTop);
                }
                if (!region.contains(chunk.x + 1, chunk.z)) {
                    side(pose, consumer, colour, verticals, east, north, east, south, -INSET, 0.0F, bandBottom, bandTop);
                }
                if (!region.contains(chunk.x, chunk.z - 1)) {
                    side(pose, consumer, colour, verticals, west, north, east, north, 0.0F, INSET, bandBottom, bandTop);
                }
                if (!region.contains(chunk.x, chunk.z + 1)) {
                    side(pose, consumer, colour, verticals, west, south, east, south, 0.0F, -INSET, bandBottom, bandTop);
                }
            }
        }
    }

    // One perimeter side: a rail along the top, one along the bottom, and a post at each end.
    //
    // Only the perpendicular axis is inset, so consecutive sides along a straight run still meet
    // exactly and the run reads as one unbroken rail. A convex corner is left with a gap the size
    // of the inset, which at a twelfth of a block is not something you can see.
    private static void side(Matrix4f pose, VertexConsumer consumer, int colour, Set<Long> verticals,
                             int x1, int z1, int x2, int z2, float insetX, float insetZ,
                             int bottom, int top) {
        float ax = x1 + insetX;
        float az = z1 + insetZ;
        float bx = x2 + insetX;
        float bz = z2 + insetZ;

        line(pose, consumer, colour, ax, bottom, az, bx, bottom, bz);
        line(pose, consumer, colour, ax, top, az, bx, top, bz);
        post(pose, consumer, colour, verticals, ax, az, bottom, top);
        post(pose, consumer, colour, verticals, bx, bz, bottom, top);
    }

    private static void post(Matrix4f pose, VertexConsumer consumer, int colour, Set<Long> verticals,
                             float x, float z, int bottom, int top) {
        // Keyed on sixteenths of a block: posts that need deduplicating are the ones two sides
        // computed to the same spot, so their coordinates are bit-identical and any fine enough
        // quantisation separates them from everything else.
        long key = ((long) Math.round(x * 16.0F) << 32) | (Math.round(z * 16.0F) & 0xFFFFFFFFL);
        if (verticals.add(key)) {
            line(pose, consumer, colour, x, bottom, z, x, top, z);
        }
    }

    // The lines shader expands each segment into a screen-space quad using the vertex normal as
    // the direction of the segment, so the normal is the direction of the line rather than a
    // surface normal. Both ends carry the same one.
    private static void line(Matrix4f pose, VertexConsumer consumer, int colour,
                             float x1, float y1, float z1, float x2, float y2, float z2) {
        float dx = x2 - x1;
        float dy = y2 - y1;
        float dz = z2 - z1;
        float length = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        float nx = dx / length;
        float ny = dy / length;
        float nz = dz / length;

        consumer.addVertex(pose, x1, y1, z1).setColor(colour).setNormal(nx, ny, nz);
        consumer.addVertex(pose, x2, y2, z2).setColor(colour).setNormal(nx, ny, nz);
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
