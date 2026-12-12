package com.chunkconnector.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.SubmitRenderPhases;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.feature.CustomFeatureRenderer;
import net.minecraft.resources.Identifier;

import com.chunkconnector.ModInfo;
import com.chunkconnector.network.AdminDataPayload;
import com.chunkconnector.network.ChunkDebugPayload;
import com.chunkconnector.network.RegionSyncPayload;
import com.chunkconnector.platform.Net;

/**
 * Every client-side Fabric hook, and nothing else.
 *
 * <p>All three things drawn live in common/, because MC 1.21.9 settled on {@code LevelRenderState}
 * for level rendering and {@code GuiGraphicsExtractor} was always the whole of what a HUD element needs.
 * Fabric hands over exactly those two: {@code LevelRenderContext.levelState()} is the same vanilla
 * {@code LevelRenderState} that NeoForge's RenderLevelStageEvent carries, and
 * {@code HudElement.render} takes the same {@code (GuiGraphicsExtractor, DeltaTracker)} pair that Forge's
 * layer does. So this class is pure wiring, like its two counterparts.
 *
 * <p>NO PIPELINE REGISTRATION. NeoForge has RegisterRenderPipelinesEvent and is alone in that.
 * Nothing is lost: vanilla's {@code GlDevice.getPipeline} is a computeIfAbsent over a cache, so the
 * region pipeline compiles the first time it is drawn with. The NeoForge event is a startup warm-up,
 * not a requirement, which is why common/ exposes the pipeline as a field rather than expecting
 * every loader to have somewhere to hand it in.
 *
 * <p>WHICH RENDER EVENT IS STILL AN OPEN QUESTION. BEFORE_TRANSLUCENT_TERRAIN is used because it is
 * the closest match by position in the frame to the stage the NeoForge module draws in, with
 * BEFORE_GIZMOS and END_MAIN as the alternatives. That is a claim about where in the frame a
 * translucent curtain looks right, so the screenshots decide it, not the class list.
 *
 * <p>26.1 RENAMED MOST OF WHAT THIS FILE TOUCHES, AND THE PATTERN IS ONE WORD. Fabric API followed
 * vanilla's long-running "world" to "level" rename through its own package names:
 *
 * <pre>
 *   rendering.v1.world.WorldRenderEvents   -&gt; rendering.v1.level.LevelRenderEvents
 *   WorldRenderEvents.BEFORE_TRANSLUCENT   -&gt; LevelRenderEvents.BEFORE_TRANSLUCENT_TERRAIN
 *   WorldRenderContext.worldState()        -&gt; LevelRenderContext.levelState()
 *   WorldRenderContext.matrices()          -&gt; LevelRenderContext.poseStack()
 * </pre>
 *
 * <p>Read off the 0.155.4 jar rather than guessed, which mattered for the stage: the new list holds
 * no BEFORE_TRANSLUCENT at all, and BEFORE_TRANSLUCENT_TERRAIN is the name that one became rather
 * than a different position in the frame. Three more renames of the same kind are in FabricEvents,
 * FabricPayloads and FabricRegistration - the whole module's Fabric API surface moved in one
 * release, and nothing in it changed shape.
 */
public final class FabricClientHooks {

    private static final Identifier HUD_LAYER =
            Identifier.fromNamespaceAndPath(ModInfo.MODID, "region_overlay");

    public static void register() {
        // 26.2 MOVED THIS FROM A RENDER EVENT TO A COLLECT EVENT, and BEFORE_TRANSLUCENT_TERRAIN
        // is still there - it just has nothing to draw with now that MultiBufferSource is gone
        // from the game. Geometry is submitted during COLLECT_SUBMITS and drawn later from the
        // frame graph; see RegionHighlightRenderer for the shape of it.
        //
        // AFTER_TERRAIN RATHER THAN TRANSLUCENT_CUSTOM_GEOMETRY, which is the same trap NeoForge's
        // submitCustomGeometry sets: the translucent-custom bucket is drawn before translucent
        // terrain, and terrain writes depth, so the curtain would be painted over by every pane of
        // glass in front of it. Fabric names the phase explicitly and happens to spell it exactly
        // as NeoForge's RenderPhaseKeys does, so both modules ask for the same bucket by the same
        // name through different APIs.
        LevelRenderEvents.COLLECT_SUBMITS.register(context -> {
            CustomFeatureRenderer.Submit node =
                    RegionHighlightRenderer.buildSubmit(context.levelState(), context.poseStack());
            if (node != null) {
                context.submitNodeCollector().submitCustom(SubmitRenderPhases.AFTER_TERRAIN, node);
            }
        });

        // Both HUD elements come off one layer, in the order the other two loaders draw them in:
        // the chunk map sits in a corner and the readout under the crosshair, so they never overlap
        // and the order between them does not matter.
        HudElementRegistry.addLast(HUD_LAYER, FabricClientHooks::renderGui);

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            RegionHighlightRenderer.onLoggingOut();
            ChunkDebugOverlay.onLoggingOut();
        });

        // The clientbound half of the Net seam. ClientPlayNetworking is a client-only class, which
        // is why this is not in FabricPackets with the serverbound half.
        Net.bindToServer(ClientPlayNetworking::send);

        ClientPlayNetworking.registerGlobalReceiver(RegionSyncPayload.TYPE,
                (payload, context) -> ClientRegionCache.accept(payload));
        ClientPlayNetworking.registerGlobalReceiver(ChunkDebugPayload.TYPE,
                (payload, context) -> ClientChunkDebug.accept(payload));
        ClientPlayNetworking.registerGlobalReceiver(AdminDataPayload.TYPE,
                (payload, context) -> ClientAdminData.accept(payload));
    }

    private static void renderGui(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        ChunkDebugOverlay.renderGui(graphics);
        RegionReadout.renderGui(graphics);
    }

    private FabricClientHooks() {
    }
}
