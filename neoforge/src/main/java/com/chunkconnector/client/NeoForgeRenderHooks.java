package com.chunkconnector.client;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import com.chunkconnector.ModInfo;

/**
 * Binds NeoForge's client events to the loader-neutral renderer in common/.
 *
 * <p>Everything here is wiring. The drawing itself, and all 600-odd lines of vertex maths behind
 * it, lives in {@link RegionHighlightRenderer} because MC 1.21.9 made {@code LevelRenderState} the
 * object every loader hands over, so there is nothing loader-specific left in the body.
 */
@EventBusSubscriber(modid = ModInfo.MODID, value = Dist.CLIENT)
public final class NeoForgeRenderHooks {

    private NeoForgeRenderHooks() {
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
    // Kept here rather than in common/ because it is a fact about NeoForge's bus, not about drawing.
    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent.AfterParticles event) {
        RegionHighlightRenderer.renderLevel(event.getLevelRenderState(), event.getPoseStack());
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        RegionHighlightRenderer.onLoggingOut();
    }
}
