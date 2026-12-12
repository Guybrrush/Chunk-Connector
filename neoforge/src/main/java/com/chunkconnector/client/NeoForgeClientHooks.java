package com.chunkconnector.client;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent;
import net.neoforged.neoforge.client.submit.RenderPhaseKeys;

import net.minecraft.client.renderer.feature.CustomFeatureRenderer;

import com.chunkconnector.ModInfo;

/**
 * Every client-side NeoForge event this mod listens to, and nothing else.
 *
 * <p>All three things drawn - the region curtain, the chunk map and the crosshair readout - live in
 * common/ now, because MC 1.21.9 settled on {@code LevelRenderState} for level rendering and
 * {@code GuiGraphicsExtractor} was always the whole of what a HUD element needs. Both are vanilla, so the
 * bodies have nothing loader-specific left in them and this class is pure wiring.
 */
@EventBusSubscriber(modid = ModInfo.MODID, value = Dist.CLIENT)
public final class NeoForgeClientHooks {

    private NeoForgeClientHooks() {
    }

    // Pipelines are handed to the client's pipeline compiler before anything draws with them.
    // NeoForge is the only one of the three loaders with an event for it; on Forge and Fabric the
    // pipeline compiles on first draw instead, which is why common/ exposes the pipeline as a field
    // rather than expecting every module to have somewhere to register it.
    @SubscribeEvent
    public static void onRegisterPipelines(RegisterRenderPipelinesEvent event) {
        event.registerPipeline(RegionHighlightRenderer.REGION_SURFACE_PIPELINE);
    }

    // AFTER PARTICLES, and since 1.21.8 that is said by the PARAMETER TYPE rather than by a check.
    //
    // RenderLevelStageEvent used to be a concrete class carrying a Stage field, so every listener
    // was called for every stage and opened with `if (getStage() != ...) return;`. From 1.21.8 the
    // class is abstract with one subclass per stage, and the bus refuses a listener registered
    // against the abstract parent - "Register a listener to one of its subclasses instead!" - which
    // is how the 1.21.5 jar came to be rejected on 1.21.8 despite every symbol in it resolving.
    // Kept here rather than in common/ because it is a fact about NeoForge's bus, not about drawing.    //
    // 26.1 RESHUFFLED THE STAGES AND AfterParticles IS NOT AMONG THEM. The list went from eight
    // named after what had just been drawn (sky, opaque blocks, entities, translucent blocks,
    // tripwire, particles, weather, level) to eight named after vanilla's opaque/translucent
    // "features" split: AfterSky, AfterOpaqueBlocks, AfterOpaqueFeatures, AfterTranslucentFeatures,
    // AfterTranslucentBlocks, AfterTranslucentParticles, AfterWeather, AfterLevel.
    //
    // RegionHighlightRenderer's own comment states the requirement, and it picks the replacement
    // without a judgement call: the last stage before weather. At 1.21.11 that was AfterParticles;
    // here it is AfterTranslucentParticles, whose own javadoc says it fires after translucent
    // particle features. Same position in the pipeline, same guarantee, different name.

    //
    // ------------------------------------------------------------------------------------------
    //
    // 26.2 IS NOT A STAGE AT ALL ANY MORE, AND THE STAGE EVENT IS STILL THERE. That is the
    // confusing part: RenderLevelStageEvent.AfterTranslucentParticles exists at 26.2, fires in the
    // same place, and would still accept this listener. What is gone is anything to draw WITH -
    // MultiBufferSource is deleted from the game, so a stage listener has nowhere to put geometry.
    // See RegionHighlightRenderer for what replaced it.
    //
    // AND THE OBVIOUS CALL IS THE WRONG ONE. submitCustomGeometry(poseStack, renderType, cb) is the
    // documented entry point and it routes BY RENDER TYPE: a blended type lands in the
    // translucentCustomGeometry bucket, which is drawn inside executeTranslucent() - BEFORE
    // translucent terrain. Translucent terrain writes depth. The curtain would be laid down first
    // and then painted over by every pane of glass and every block of water in front of it, which
    // is the exact failure the stage choice above existed to avoid.
    //
    // submitSpecial(RenderPhaseKey, SubmitNode) is NeoForge's escape hatch for naming the bucket
    // directly, and AFTER_TERRAIN is the one wanted. In 26.2's level pass the order is: solid
    // features, translucent features, outlines, TRANSLUCENT TERRAIN, AfterTranslucentBlocks, then
    // executeTranslucentAfterTerrain(), then AfterTranslucentParticles, then weather. So
    // AFTER_TERRAIN sits between the last two stage events this listener ever used - the same
    // position in the pipeline, for the fourth version running, reached by a third mechanism.
    @SubscribeEvent
    public static void onSubmitGeometry(SubmitCustomGeometryEvent event) {
        CustomFeatureRenderer.Submit node =
                RegionHighlightRenderer.buildSubmit(event.getLevelRenderState(), event.getPoseStack());
        if (node != null) {
            event.getSubmitNodeCollector().submitSpecial(RenderPhaseKeys.AFTER_TERRAIN, node);
        }
    }

    // Both HUD elements come off the same event, in the order they were previously registered in:
    // the chunk map sits in a corner and the readout under the crosshair, so they never overlap and
    // the order between them does not matter.
    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        ChunkDebugOverlay.renderGui(event.getGuiGraphics());
        RegionReadout.renderGui(event.getGuiGraphics());
    }

    // One handler for what used to be two, in different classes. Each still clears its own cache;
    // this only removes the duplicate subscription.
    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        RegionHighlightRenderer.onLoggingOut();
        ChunkDebugOverlay.onLoggingOut();
    }
}
