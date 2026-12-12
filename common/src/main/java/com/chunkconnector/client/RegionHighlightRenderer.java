package com.chunkconnector.client;


import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.feature.CustomFeatureRenderer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.LayeringTransform;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import org.joml.Matrix4f;

import com.chunkconnector.ModInfo;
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

    // Stripe spacing, in radians per block. A band's wavelength is 2*pi over this, so these are
    // stripes about eleven and fifteen blocks apart.
    private static final float BAND_ONE_FREQUENCY = 0.55F;
    private static final float BAND_TWO_FREQUENCY = 0.41F;

    // Speeds, in WHOLE TURNS per loop rather than radians per second.
    //
    // There is no cap on how fast this can go, but there is a condition on it: the clock has to
    // wrap, and unless every band completes a whole number of cycles by the time it does, the
    // pattern jumps at the wrap. Counting in turns per loop makes that condition impossible to
    // break by accident - any integers work, and bigger ones are simply faster.
    //
    // Thirty-nine and twenty-seven over a sixty-three second loop is about seven blocks a second,
    // which is speed divided by frequency.
    //
    // These are the original thirteen and nine tripled, so the two bands keep exactly the
    // relationship they had and only the rate changes. Their common factor of three means the
    // combined pattern now repeats three times per loop instead of once - every twenty-one
    // seconds rather than every sixty-three - which is still far longer than anyone watches one
    // stretch of boundary for.
    private static final int BAND_ONE_SPEED = 39;
    private static final int BAND_TWO_SPEED = 27;
    private static final float SHIMMER_LOOP_SECONDS = 62.831853F;
    private static final long SHIMMER_PERIOD_NANOS = (long) (SHIMMER_LOOP_SECONDS * 1_000_000_000.0);

    // Vertical stations through the lit stretch: one per block, so the diagonal shimmer has
    // vertices to be sampled at.
    private static final int GLOW_STEPS = 7;
    private static final int STATION_COUNT = GLOW_STEPS + 5;

    // The curtain fades out over this distance BELOW the ground it hangs from, rather than
    // stopping dead.
    //
    // Measured from the ground down, not from the world bottom up. In a normal world those are
    // the same thing, since the surface sits far more than 64 blocks above bedrock and the fade
    // has long since saturated by the time it reaches daylight. In a superflat world the surface
    // is five blocks above bedrock, so the ENTIRE curtain sat inside the fade-in band and was
    // drawn at about three percent alpha - emitting 256 quads a frame and showing nothing.
    private static final float VERTICAL_FADE = 64.0F;

    // HOW FAR ABOVE THE GROUND THE CURTAIN REACHES, and how much of that is spent fading out.
    //
    // It used to run the full world column, which meant a 256-block band at full strength: stand
    // anywhere near a boundary and it filled the view from the ground to the top of the sky. That
    // is survivable for one wall and ruinous for several, because translucency compounds - at
    // CURTAIN_ALPHA, four overlapping panes already cover 68% of what is behind them and six
    // cover 82%. Which face is drawn cannot fix that; only how much screen each one takes.
    //
    // Tying the ceiling to the terrain rather than to the world costs nothing worth having. A
    // boundary two hundred blocks up is marking chunks nobody is standing in, and the curtain
    // already follows the ground at its base, so following it at the top as well is the same
    // idea applied twice.
    // The fade is kept at a third of the rise. It cannot simply stay where it was: GLOW_RISE
    // reaches 6 blocks up, so a fade of 8 against a rise of 12 would start fading at 4 and have
    // the curtain going out while the ground light was still coming on. At 4 the fade begins
    // above the glow and the two never argue.
    private static final float CURTAIN_RISE = 12.0F;
    private static final float CURTAIN_TOP_FADE = 4.0F;

    // WHERE TWO REGIONS MEET, each draws only the face on its own side.
    //
    // A boundary is normally two faces straddling the chunk line, which is what gives it
    // thickness. Both regions doing that along a shared edge put four parallel faces within a
    // fifth of a block - two complete walls, layered, each showing its own colour on both of its
    // sides. Nudging them apart (which is what this used to do) made it worse by making the
    // doubling obvious rather than resolving it.
    //
    // Dropping the outward face of each is the whole fix. The two inward faces are already in
    // exactly the right places - half a border either side of the line - so the shared edge
    // becomes ONE wall of the usual thickness, carrying each region's colour on the side that
    // faces into it. Standing in one region you see its colour; step across and the same wall is
    // the neighbour's. No inset is needed, because there is nothing coplanar left to collide
    // with, and the boundary stays exactly on the chunk line where it belongs.
    //
    // One Minecraft pixel thick, half either side of the chunk line. The previous 0.3 was a guess
    // made when the only requirement was "not coplanar with the blocks"; a pixel is the unit the
    // rest of the game is built in, and the corner square it produces is exactly one pixel too,
    // since the overrun is derived from this.
    //
    // A thirty-secondth of a block of separation is thin enough to be worth saying why it holds:
    // depth precision falls off with the square of distance, and at the eighty blocks of a
    // render distance of five it is around a hundredth of a block - a few times finer than this
    // gap. VIEW_OFFSET_Z_LAYERING on the render type covers the rest by biasing the whole surface
    // toward the camera, which is the same thing vanilla does for its own coplanar overlays.
    private static final float BORDER_WIDTH = 1.0F / 16.0F;

    // 1.21.5 REPLACED THE SHADER-STATE SYSTEM WITH RENDER PIPELINES, and this class is where the
    // 1.21.3 jar died on 1.21.5: a NoSuchFieldError for POSITION_COLOR_SHADER raised in the static
    // initialiser below, while FML was still registering the mod's event subscribers. Nothing of
    // the mod's own had run yet.
    //
    // Most of the old CompositeState moved WHOLESALE into the pipeline: the shader pair, the
    // blend function, the depth test, culling and the write masks are all pipeline state now, and
    // the vertex format and draw mode went with them. What is left on CompositeState is the part
    // that is not GPU pipeline state - the layering and the output target below.
    //
    // Depth-tested, so terrain hides it. Depth WRITE is off, which is what lets the far side of a
    // region blend through the near side. No culling, because a boundary is looked at from both
    // sides. Those three sentences are the whole reason this pipeline exists, and they are the
    // same three they were before; only where they are written down has changed.
    //
    // DEBUG_FILLED_SNIPPET supplies exactly what the old shards did - core/position_color for both
    // shaders, BlendFunction.TRANSLUCENT, POSITION_COLOR and QUADS - and the builder's own
    // defaults supply colour writing, so only the deviations are spelled out. It is built here
    // rather than borrowed from a vanilla debug pipeline because those are free to change for
    // vanilla's reasons, and this surface is the mod's only visual output.
    //
    // 26.1 FOLDED THE DEPTH TEST AND THE DEPTH-WRITE FLAG INTO ONE DepthStencilState RECORD, so
    // `withDepthWrite(false)` is gone and the test has to be restated alongside the flag. The pair
    // below is the same state as before: LESS_THAN_OR_EQUAL was the builder default at 1.21.11, and
    // writing depth was off.
    //
    // IT IS STATED RATHER THAN INHERITED, even though DEBUG_FILLED_SNIPPET sets exactly this
    // pair itself at 26.1. The snippet did not always: at 1.21.5, 1.21.8 and 1.21.10 it left depth
    // write alone and the explicit call below was carrying the behaviour. 1.21.11 added
    // `.withDepthWrite(false)` to the snippet, quietly making the call redundant, and 26.1 kept it.
    //
    // Which is the argument for writing it out. A vanilla DEBUG pipeline is free to change for
    // vanilla's reasons - it has already changed here once in four versions - and depth write
    // being off is one of the three sentences this pipeline exists for. Inheriting it would mean
    // the curtain silently stops blending through itself on whichever version takes it back out.
    // Public because registering it is the loader module's job. NeoForge hands it to
    // RegisterRenderPipelinesEvent. Forge and Fabric have no such event and do not need one:
    // GlDevice.getPipeline compiles a pipeline on first draw, and precompiling is only a
    // startup warm-up over the vanilla set.
    public static final RenderPipeline REGION_SURFACE_PIPELINE = RenderPipeline
            .builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
            .withLocation(Identifier.fromNamespaceAndPath(
                    ModInfo.MODID, "pipeline/region_surface"))
            .withCull(false)
    //
    // 26.2 REVERSED THE DEPTH BUFFER AND THE COMPILER CANNOT SEE IT. DepthStencilState.DEFAULT
    // went from (LESS_THAN_OR_EQUAL, true) to (GREATER_THAN_OR_EQUAL, true), and every vanilla
    // pipeline flipped with it - DEBUG_FILLED_SNIPPET now reads (GREATER_THAN_OR_EQUAL, false).
    // Minecraft moved to a reversed-Z buffer: near is 1.0, far is 0.0, so "closer" is the GREATER
    // comparison now. Nothing about the enum's name, type or arity changed.
    //
    // So the old line compiled unchanged here and meant the opposite of what it said: the curtain
    // would be drawn only where terrain is in FRONT of it and hidden everywhere it should show.
    // No error, no warning, no log line - a mod whose only visual output is inside-out. A CONSTANT
    // WHOSE MEANING INVERTED while its spelling stayed put, which is a new shape of break on this
    // climb and the only one so far that the visual pass is the sole thing standing between.
            .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
            .build();

    // 1.21.11 FINISHED WHAT 1.21.5 STARTED. At 1.21.5 the GPU state left `RenderStateShard` for
    // `RenderPipeline` and `CompositeState` kept the rest; at 1.21.11 `RenderStateShard` is gone
    // outright, the leftovers are named types in the new `renderer.rendertype` package -
    // `LayeringTransform` and `OutputTarget` - and `CompositeState` is `RenderSetup`, which also
    // absorbed the loose buffer-size and sort flags that used to be positional arguments to
    // `create`. So `create` now takes a name and a setup, and nothing else.
    //
    // Every value below is the same one as on the branch before this. `affectsCrumbling` was
    // `false` and is now simply not asked for; `sortOnUpload` was `true` and is now a call.
    // PUBLIC FROM 26.2, because the submit node names the RenderType and the node is built here
    // but handed to a collector each loader module reaches differently. See buildSubmit below.
    public static final RenderType REGION_SURFACE = RenderType.create(
            ModInfo.MODID + "_region_surface",
            RenderSetup.builder(REGION_SURFACE_PIPELINE)
                    // 26.2 REMOVED bufferSize OUTRIGHT - from RenderSetup, not just its builder,
                    // so there is nothing to set and no accessor to read it back. It was a hint
                    // for how much room to reserve in the immediate-mode buffer a RenderType drew
                    // into, and with immediate-mode drawing gone there is no such buffer to size.
                    // Deleted rather than replaced; nothing takes its place.
                    .sortOnUpload()
                    // Biased toward the camera, the way vanilla's own coplanar overlays are. The
                    // boundary is a pixel thick and runs alongside block faces, so at distance it
                    // would otherwise be within a depth buffer step of them.
                    .setLayeringTransform(LayeringTransform.VIEW_OFFSET_Z_LAYERING)
                    //
                    // 26.3 DELETED OutputTarget AND setOutputTarget WITH IT, and what replaces
                    // them is not another target but a different way of drawing translucency.
                    //
                    // ITEM_ENTITY_TARGET used to say "draw into the item-entity framebuffer",
                    // which was how a translucent thing got composited after terrain without
                    // fighting it for depth. 26.3 moved translucency to OIT - order-independent
                    // transparency - where a translucent render type is drawn three times, once
                    // per OIT stage (depth bounds, transmittance, accumulate), each with its own
                    // pipeline. So the question changed from "which buffer" to "which three
                    // pipelines", and the answer goes in setOitPipelines.
                    //
                    // VANILLA'S OWN SET, NOT A MOD-BUILT ONE, and that is a departure from the
                    // 26.3-neoforge branch worth stating. That branch builds its own OitPipelineSet
                    // through OitPipelineSet.builder(Identifier, ..), an overload NEOFORGE ADDS -
                    // vanilla has only builder(String, ..), which resolves into the minecraft:
                    // namespace. A multiloader common/ cannot call NeoForge's overload at all, so
                    // that route was closed here.
                    //
                    // It turned out not to be worth reopening. Vanilla builds OIT_DEBUG_FILLED_BOX
                    // as OitPipelineSet.builder("debug_filled_box", RenderPipeline.builder(
                    // OIT_DEBUG_FILLED_SNIPPET)).build() and registers it itself - read out of
                    // RenderPipelines' static initialiser, not assumed - and the neoforge branch's
                    // custom set is that same construction with no modifiers and a different
                    // location string. Identical GPU state, so reusing vanilla's set:
                    //   - needs no OitPipelineSet of our own, hence no NeoForge-only overload and
                    //     no three mod pipelines landing in minecraft: on Fabric,
                    //   - needs no registration on either loader, because vanilla already did it,
                    //   - needs no access widener, because OIT_DEBUG_FILLED_BOX is public where
                    //     OIT_DEBUG_FILLED_SNIPPET is private.
                    // What is given up is having the mod's own name on three debug labels.
                    //
                    // The OIT stages supply their own depth and colour state, which is why the
                    // explicit GREATER_THAN_OR_EQUAL on the pipeline above is right there and is
                    // deliberately not restated here.
                    .setOitPipelines(RenderPipelines.OIT_DEBUG_FILLED_BOX)
                    .createRenderSetup());

    // WHEN IN THE FRAME, which is a decision each loader module makes and this file only
    // constrains. The curtain is translucent and has to be drawn after everything it blends over,
    // so it belongs late: after terrain, entities and particles, and before weather. NeoForge says
    // that with the parameter type of its listener, Forge with where the frame pass is inserted,
    // and Fabric by which WorldRenderEvents event is subscribed - BEFORE_TRANSLUCENT is the closest
    // by position, with BEFORE_DEBUG_RENDER and END_MAIN the alternatives, and the screenshots
    // decide it rather than the class list.

    // The render seam. Every loader reaches level rendering differently - NeoForge through
    // RenderLevelStageEvent, Forge through a frame-graph pass, Fabric through WorldRenderEvents -
    // but MC 1.21.9 made LevelRenderState the thing all three hand over, so the whole body below
    // is loader-neutral and lives here instead of being written out once per loader.
    //
    // The PoseStack is a parameter rather than built here because the body only translates by the
    // camera offset: a fresh identity matrix would be equivalent ONLY if the stack NeoForge passes
    // is at identity, which is an assumption about NeoForge internals. Taking it as given keeps the
    // NeoForge path byte-for-byte what it was when it was verified.
    // 26.2 TOOK AWAY THE WAY MODS DRAW, AND THIS METHOD STOPPED DRAWING BECAUSE OF IT.
    //
    // MultiBufferSource is deleted from the game - not moved, not renamed. RenderBuffers survives
    // as three accessors for terrain sections, and Minecraft.renderBuffers() is gone too.
    // Immediate mode - take a buffer, write quads, endBatch - is not an API any more.
    //
    // What replaced it is deferred SUBMISSION: everything that is not terrain is submitted into a
    // SubmitNodeCollector during a collect phase, bucketed by kind, and the frame is drawn bucket
    // by bucket from the frame graph. So this method no longer draws; it BUILDS A NODE and hands
    // it back, and the geometry below runs later in the same frame from a callback the renderer
    // invokes with a VertexConsumer it owns.
    //
    // WHY THE NODE IS BUILT HERE AND SUBMITTED THERE. CustomFeatureRenderer.Submit is vanilla, and
    // so is every type in it, so the whole node is loader-neutral and belongs in common. What is
    // NOT neutral is the collector and the choice of bucket: NeoForge reaches them through
    // SubmitCustomGeometryEvent and RenderPhaseKeys, Fabric through LevelRenderEvents
    // .COLLECT_SUBMITS and SubmitRenderPhases. Each module does that one call and nothing else,
    // which is a narrower seam than the renderLevel this replaces - that one had to be handed a
    // PoseStack and trusted to find a buffer.
    //
    // Returns null rather than submitting nothing, so a module can skip its collector call
    // entirely instead of posting an empty node.
    public static CustomFeatureRenderer.Submit buildSubmit(LevelRenderState renderState,
                                                           PoseStack poseStack) {
        if (ClientRegionCache.regions().isEmpty()) {
            return null;
        }

        Minecraft minecraft = Minecraft.getInstance();
        Player player = minecraft.player;
        ClientLevel level = minecraft.level;
        if (player == null || level == null || !holdingLinker(player)) {
            return null;
        }

        Vec3 camera = renderState.cameraRenderState.pos;
        // Culled at the player's own render distance, not at a fixed radius. Past it there is no
        // terrain drawn to occlude the curtain, so it used to hang in empty sky beyond the edge of
        // the world the player can actually see.
        double reach = minecraft.options.getEffectiveRenderDistance() * 16.0;
        double reachSqr = reach * reach;

        // THE POSE IS SNAPSHOTTED, NOT SHARED. The node stores poseStack.last().copy(), so the
        // translate has to happen before the node is built and the stack can be popped straight
        // after; the pose handed to the callback is that copy. Submit space is camera-relative
        // exactly as the stage event's was - vanilla submits entities off a fresh identity stack
        // and translates each by its position minus the camera - so translate(-camera) is
        // unchanged from every version before this.
        poseStack.pushPose();
        poseStack.translate(-camera.x, -camera.y, -camera.z);
        CustomFeatureRenderer.Submit node = new CustomFeatureRenderer.Submit(
                poseStack.last().copy(),
                REGION_SURFACE,
                (pose, consumer) -> emit(pose.pose(), consumer, level, camera, reachSqr));
        poseStack.popPose();
        return node;
    }

    // The geometry, run from the collector later in the same frame rather than inline.
    //
    // Every read in here - the region cache, the heightmaps, the clock - used to happen inside the
    // draw call instead. Both are the render thread and both are the same frame, so nothing it
    // reads has changed underneath it; the only difference is that the reads now happen a few
    // phases later than the submit that scheduled them.
    private static void emit(Matrix4f pose, VertexConsumer consumer, ClientLevel level,
                             Vec3 camera, double reachSqr) {

        // Renamed at 1.21.3, and NOT a straight rename: `getMaxBuildHeight()` was exclusive - one
        // past the highest buildable block - while `getMaxY()` is the highest block itself. The
        // curtain is drawn to the top of that block, so the + 1 is the old value, not an off-by-one.
        // Dropping it would leave the curtain a block short of the build limit.
        float bottom = level.getMinY();
        float top = level.getMaxY() + 1;
        float seconds = (System.nanoTime() % SHIMMER_PERIOD_NANOS) / 1_000_000_000.0F;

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
                int cx = chunk.x();
                int cz = chunk.z();

                // A side's end is only a corner when the perimeter actually turns there. Where the
                // neighbour along the side carries the same facing, the two sides are collinear
                // and simply merge - no post, no seam.
                // The inward sign says which of the two faces looks into this region: positive on
                // a chunk's low edges, negative on its high ones, since the perpendicular passed
                // to side() always points along +x or +z.
                if (!region.contains(cx - 1, cz)) {
                    side(pose, consumer, level, rgb, seconds, bottom, top,
                            west, north, west, south, west, north, 0, 1, 1, 0,
                            1, shared(region, cx - 1, cz),
                            !sameSide(region, cx, cz - 1, -1, 0), !sameSide(region, cx, cz + 1, -1, 0));
                }
                if (!region.contains(cx + 1, cz)) {
                    side(pose, consumer, level, rgb, seconds, bottom, top,
                            east, north, east, south, east - 1, north, 0, 1, 1, 0,
                            -1, shared(region, cx + 1, cz),
                            !sameSide(region, cx, cz - 1, 1, 0), !sameSide(region, cx, cz + 1, 1, 0));
                }
                if (!region.contains(cx, cz - 1)) {
                    side(pose, consumer, level, rgb, seconds, bottom, top,
                            west, north, east, north, west, north, 1, 0, 0, 1,
                            1, shared(region, cx, cz - 1),
                            !sameSide(region, cx - 1, cz, 0, -1), !sameSide(region, cx + 1, cz, 0, -1));
                }
                if (!region.contains(cx, cz + 1)) {
                    side(pose, consumer, level, rgb, seconds, bottom, top,
                            west, south, east, south, west, south - 1, 1, 0, 0, 1,
                            -1, shared(region, cx, cz + 1),
                            !sameSide(region, cx - 1, cz, 0, 1), !sameSide(region, cx + 1, cz, 0, 1));
                }
            }
        }

    }

    // Does the chunk across this border belong to a DIFFERENT region? Only then is there another
    // curtain about to be drawn on the same line, and only then does this one drop its outward
    // face. An unlinked neighbour has nothing there, so that side keeps its full thickness.
    //
    // Any other region counts, not just another player's: two of your own can end up adjacent
    // when a merge is refused by the size cap, or when a removal splits one in two, and those
    // produce the same doubled wall.
    private static boolean shared(ClientRegionCache.Entry region, int chunkX, int chunkZ) {
        ClientRegionCache.Entry neighbour = ClientRegionCache.at(chunkX, chunkZ);
        return neighbour != null && !neighbour.id().equals(region.id());
    }

    // Does the neighbouring chunk carry a perimeter side facing the same way? If so the two are
    // collinear and the join between them is not a corner.
    private static boolean sameSide(ClientRegionCache.Entry region, int chunkX, int chunkZ,
                                    int facingX, int facingZ) {
        return region.contains(chunkX, chunkZ)
                && !region.contains(chunkX + facingX, chunkZ + facingZ);
    }

    // Called from each loader's own disconnect hook. The cache is client state about a server that
    // is no longer there; keeping it would draw the previous session's regions over the next one.
    public static void onLoggingOut() {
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
                             int perpX, int perpZ,
                             int inwardSign, boolean sharedWithOtherRegion,
                             boolean startIsCorner, boolean endIsCorner) {
        // Along a border shared with another region, only the face looking into this region is
        // drawn - the neighbour draws the other one. See the comment on BORDER_WIDTH.
        boolean drawNegative = !sharedWithOtherRegion || inwardSign < 0;
        boolean drawPositive = !sharedWithOtherRegion || inwardSign > 0;

        // Exactly one of the two is drawn on a shared border, so the alpha must not be split
        // between a pair that is not there - see perFace.
        boolean singleFace = sharedWithOtherRegion;

        // The boundary has thickness: two faces, half a border either side of the chunk line.
        //
        // Sitting a single face exactly ON the line put it coplanar with the block faces there,
        // and coplanar surfaces z-fight - which is what moving it onto the line bought. Giving it
        // width moves both faces clear of the blocks while leaving the thing they straddle
        // centred on the line, so the alignment that cost is kept.
        float offsetX = perpX * BORDER_WIDTH * 0.5F;
        float offsetZ = perpZ * BORDER_WIDTH * 0.5F;

        // Run past the chunk corner by half a width wherever the perimeter turns.
        //
        // A side stopping dead on the corner leaves the corner square unfilled, because the
        // perpendicular wall occupies a strip half a width either side of its own line and the
        // two therefore stop short of each other - the notch that width reintroduced. Overrunning
        // by exactly half a width makes the two walls overlap in a square the size of the border,
        // which closes the corner and reads as a deliberate post rather than a join.
        //
        // Ends that merge with a collinear side are left alone: those already meet exactly, and
        // overrunning there would double the wall up along the seam.
        float reach = BORDER_WIDTH * 0.5F;
        float startRun = startIsCorner ? reach : 0.0F;
        float endRun = endIsCorner ? reach : 0.0F;
        // The side runs in the same direction its columns are stepped in, so that doubles as the
        // along-axis without working it out again.
        float fromX = ax - stepX * startRun;
        float fromZ = az - stepZ * startRun;
        float toX = bx + stepX * endRun;
        float toZ = bz + stepZ * endRun;
        // Terrain height belongs to a COLUMN, but the curtain's corners sit on the lines between
        // columns. Reading one height per step and using it for both of that step's edges is what
        // left a seam at every change in elevation: two quads meeting at one line, each computing
        // that line from a different ground. A vertex height averaged from the two columns it sits
        // between is shared exactly by the quads either side of it, so there is nothing to
        // disagree about.
        // Ground is read from BOTH block columns the boundary runs between, and averaged.
        //
        // The wall sits on the chunk line, so the terrain under it is the terrain AT the line -
        // which is between two columns, not in either of them. Reading only the column inside
        // this region was fine while a wall belonged to one region, and stopped being fine when
        // two regions began sharing one. Each sampled the column on its own side, so wherever the
        // terrain steps at a chunk boundary the two halves of the same wall followed profiles a
        // block apart, and one region's lit band pushed wedges through the other's.
        //
        // Averaging the pair makes both sides read the same number by construction: the region on
        // the far side samples the same two columns in the other order. It is the same reasoning
        // vertexGround already applies along the side, now applied across it.
        float[] columns = new float[STEPS_PER_SIDE + 2];
        boolean[] known = new boolean[STEPS_PER_SIDE + 2];
        for (int i = -1; i <= STEPS_PER_SIDE; i++) {
            int blockX = sampleX + stepX * i;
            int blockZ = sampleZ + stepZ * i;
            // The column on the other side of the line. inwardSign points into this region, so
            // stepping against it crosses the boundary.
            int acrossX = blockX - inwardSign * perpX;
            int acrossZ = blockZ - inwardSign * perpZ;

            boolean hasNear = hasColumn(level, blockX, blockZ);
            boolean hasAcross = hasColumn(level, acrossX, acrossZ);
            if (hasNear && hasAcross) {
                columns[i + 1] = (groundAt(level, blockX, blockZ)
                        + groundAt(level, acrossX, acrossZ)) * 0.5F;
                known[i + 1] = true;
            } else if (hasNear) {
                // One side unloaded, at the edge of render distance. The two regions disagree
                // again here, but only where half the terrain is missing anyway.
                columns[i + 1] = groundAt(level, blockX, blockZ);
                known[i + 1] = true;
            } else if (hasAcross) {
                columns[i + 1] = groundAt(level, acrossX, acrossZ);
                known[i + 1] = true;
            }
        }

        float[] lower = new float[STATION_COUNT];
        float[] upper = new float[STATION_COUNT];

        for (int step = 0; step < STEPS_PER_SIDE; step++) {
            // Nothing is drawn over a chunk the client has not loaded: its heightmap answers with
            // the world bottom, and there is no terrain drawn there to occlude the curtain anyway.
            if (!known[step + 1]) {
                continue;
            }
            float groundLeft = vertexGround(columns, known, step);
            float groundRight = vertexGround(columns, known, step + 1);

            float from = step / (float) STEPS_PER_SIDE;
            float to = (step + 1) / (float) STEPS_PER_SIDE;
            float x1 = Mth.lerp(from, fromX, toX);
            float z1 = Mth.lerp(from, fromZ, toZ);
            float x2 = Mth.lerp(to, fromX, toX);
            float z2 = Mth.lerp(to, fromZ, toZ);

            float hAlpha1 = horizontalAlpha(from, startIsCorner, endIsCorner);
            float hAlpha2 = horizontalAlpha(to, startIsCorner, endIsCorner);

            // Each edge is cut at its own heights, so a band is a trapezoid that follows the
            // terrain rather than a rectangle that steps over it. Both edges use the same station
            // list, so station k means the same thing on each and the quads interlock exactly.
            columnStations(lower, bottom, top, groundLeft);
            columnStations(upper, bottom, top, groundRight);

            for (int k = 0; k < STATION_COUNT - 1; k++) {
                float leftLow = lower[k];
                float leftHigh = lower[k + 1];
                float rightLow = upper[k];
                float rightHigh = upper[k + 1];
                if (leftHigh - leftLow < 0.01F && rightHigh - rightLow < 0.01F) {
                    continue;
                }
                if (drawNegative) {
                    band(pose, consumer, rgb, seconds,
                            x1 - offsetX, z1 - offsetZ, x2 - offsetX, z2 - offsetZ,
                            leftLow, leftHigh, rightLow, rightHigh,
                            hAlpha1, hAlpha2, groundLeft, groundRight, singleFace);
                }
                if (drawPositive) {
                    band(pose, consumer, rgb, seconds,
                            x1 + offsetX, z1 + offsetZ, x2 + offsetX, z2 + offsetZ,
                            leftLow, leftHigh, rightLow, rightHigh,
                            hAlpha1, hAlpha2, groundLeft, groundRight, singleFace);
                }
            }
        }
    }

    // The heights the curtain is cut at. Dense where something changes - the two fades and the
    // glow - and one long span everywhere else, so a 384-block curtain costs a handful of quads
    // rather than one per block.
    private static boolean hasColumn(ClientLevel level, int blockX, int blockZ) {
        return level.hasChunk(SectionPos.blockToSectionCoord(blockX), SectionPos.blockToSectionCoord(blockZ));
    }

    // MOTION_BLOCKING, not MOTION_BLOCKING_NO_LEAVES: the no-leaves map is LIVE_WORLD and never
    // reaches a client, so asking for it would read an empty heightmap. This one rides the water
    // surface and ignores grass and flowers.
    private static float groundAt(ClientLevel level, int blockX, int blockZ) {
        return level.getHeight(Heightmap.Types.MOTION_BLOCKING, blockX, blockZ);
    }

    // The height a vertex sits at: the mean of the columns either side of it, so the two quads
    // that share the vertex read the same number. Falls back to whichever neighbour is known at
    // the ends of a side, where the other one is in a chunk that may not be loaded.
    private static float vertexGround(float[] columns, boolean[] known, int vertex) {
        boolean leftKnown = known[vertex];
        boolean rightKnown = known[vertex + 1];
        if (leftKnown && rightKnown) {
            return (columns[vertex] + columns[vertex + 1]) * 0.5F;
        }
        return leftKnown ? columns[vertex] : columns[vertex + 1];
    }

    // Where this column is cut: a block apart through the lit stretch, because the shimmer is a
    // diagonal pattern and a pattern sampled at the vertices needs vertices to be sampled at.
    // Coarse everywhere else, where nothing varies with height except the two fades.
    //
    // Written in a FIXED order rather than sorted, because station k has to mean the same thing
    // in every column for the bands to interlock. A running maximum keeps it monotonic when the
    // lit stretch runs past one of the fixed heights - which only happens at the very top or
    // bottom of the world, where it collapses to a zero-height band and is skipped.
    private static void columnStations(float[] out, float bottom, float top, float ground) {
        int n = 0;
        out[n++] = bottom;
        // Where the fade from below completes. It follows the ground for the same reason the fade
        // does; a station left at an absolute height would put the gradient vertices nowhere near
        // where the gradient actually is. The running maximum below reorders it when the ground is
        // low enough that this falls under the world bottom.
        out[n++] = ground - VERTICAL_FADE;
        for (int i = 0; i <= GLOW_STEPS; i++) {
            out[n++] = ground - 1.0F + (GLOW_RISE + 1.0F) * i / GLOW_STEPS;
        }
        // The ceiling belongs to the COLUMN, not the world, so it rises and falls with the ground
        // the same way the glow at the base does. The running maximum below keeps the stations
        // ordered if terrain ever puts one past another.
        out[n++] = ground + CURTAIN_RISE - CURTAIN_TOP_FADE;
        out[n] = ground + CURTAIN_RISE;

        float running = bottom;
        for (int i = 0; i < out.length; i++) {
            running = Math.max(running, Mth.clamp(out[i], bottom, top));
            out[i] = running;
        }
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
                             float x1, float z1, float x2, float z2,
                             float leftLow, float leftHigh, float rightLow, float rightHigh,
                             float hAlpha1, float hAlpha2, float groundLeft, float groundRight,
                             boolean singleFace) {
        float lit11 = lit(seconds, x1, z1, leftLow, groundLeft);
        float lit21 = lit(seconds, x2, z2, rightLow, groundRight);
        float lit22 = lit(seconds, x2, z2, rightHigh, groundRight);
        float lit12 = lit(seconds, x1, z1, leftHigh, groundLeft);

        // Each vertex fades against ITS OWN column's ground, which is what keeps the ceiling
        // following the terrain instead of stepping between quads.
        quad(pose, consumer,
                x1, leftLow, z1, litColour(rgb, lit11),
                alpha(hAlpha1, lit11, leftLow, groundLeft, singleFace),
                x2, rightLow, z2, litColour(rgb, lit21),
                alpha(hAlpha2, lit21, rightLow, groundRight, singleFace),
                x2, rightHigh, z2, litColour(rgb, lit22),
                alpha(hAlpha2, lit22, rightHigh, groundRight, singleFace),
                x1, leftHigh, z1, litColour(rgb, lit12),
                alpha(hAlpha1, lit12, leftHigh, groundLeft, singleFace));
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
    // Turns per loop into radians per second, which is what the sine wants.
    private static float bandSpeed(int turnsPerLoop) {
        return (float) (2.0 * Math.PI * turnsPerLoop / SHIMMER_LOOP_SECONDS);
    }

    private static float shimmer(float seconds, float x, float z, float y) {
        float along = x + z;
        float band1 = Mth.sin((along + y) * BAND_ONE_FREQUENCY + seconds * bandSpeed(BAND_ONE_SPEED))
                * 0.5F + 0.5F;
        float band2 = Mth.sin((along - y) * BAND_TWO_FREQUENCY - seconds * bandSpeed(BAND_TWO_SPEED))
                * 0.5F + 0.5F;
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
    private static int alpha(float horizontal, float lit, float y, float ground,
                             boolean singleFace) {
        float fade = Math.min(
                Mth.clamp((y - (ground - VERTICAL_FADE)) / VERTICAL_FADE, 0.0F, 1.0F),
                Mth.clamp((ground + CURTAIN_RISE - y) / CURTAIN_TOP_FADE, 0.0F, 1.0F));
        int combined = Mth.clamp(Math.round(Mth.lerp(lit, horizontal, GLOW_ALPHA) * fade), 0, 255);
        return singleFace ? combined : perFace(combined);
    }

    // Two faces are drawn, so looking through the boundary means looking through both, and the
    // tuned numbers would come out around twice as dense as they were set to be. Solving
    // 1 - (1 - p)^2 = c for p keeps CURTAIN_ALPHA and CORNER_ALPHA meaning what the wall LOOKS
    // like rather than what one sheet of it contributes.
    //
    // ONLY WHEN THERE ARE ACTUALLY TWO. A border shared with another region draws one face and
    // lets the neighbour draw the other, so splitting the alpha there would leave each side at
    // roughly half the density it was tuned for - and the gap gets filled by whatever is behind
    // it, which on a shared border is the other region's face a sixteenth of a block away. The
    // lit band is where that shows: at the intended 92% the neighbour behind contributes almost
    // nothing, but halved to 72% it contributes a quarter, and two differently coloured glows
    // blending is the noise it reads as.
    private static int perFace(int combined) {
        float target = combined / 255.0F;
        return Math.round(255.0F * (1.0F - (float) Math.sqrt(1.0F - target)));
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
