package com.chunkconnector.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

import com.chunkconnector.ModInfo;
import com.chunkconnector.network.AdminDataPayload;
import com.chunkconnector.network.ChunkDebugPayload;
import com.chunkconnector.network.RegionSyncPayload;
import com.chunkconnector.platform.Net;

/**
 * Every client-side Fabric hook, and nothing else.
 *
 * <p>All three things drawn live in common/, because MC 1.21.9 settled on {@code LevelRenderState}
 * for level rendering and {@code GuiGraphics} was always the whole of what a HUD element needs.
 * Fabric hands over exactly those two: {@code WorldRenderContext.worldState()} is the same vanilla
 * {@code LevelRenderState} that NeoForge's RenderLevelStageEvent carries, and
 * {@code HudElement.render} takes the same {@code (GuiGraphics, DeltaTracker)} pair that Forge's
 * layer does. So this class is pure wiring, like its two counterparts.
 *
 * <p>NO PIPELINE REGISTRATION. NeoForge has RegisterRenderPipelinesEvent and is alone in that.
 * Nothing is lost: vanilla's {@code GlDevice.getPipeline} is a computeIfAbsent over a cache, so the
 * region pipeline compiles the first time it is drawn with. The NeoForge event is a startup warm-up,
 * not a requirement, which is why common/ exposes the pipeline as a field rather than expecting
 * every loader to have somewhere to hand it in.
 *
 * <p>WHICH RENDER EVENT IS STILL AN OPEN QUESTION. BEFORE_TRANSLUCENT is used because it is the
 * closest match by position in the frame to the AfterParticles stage the NeoForge module draws in,
 * with BEFORE_DEBUG_RENDER and END_MAIN as the alternatives. That is a claim about where in the
 * frame a translucent curtain looks right, so the screenshots decide it, not the class list - and
 * no screenshot has been taken on Fabric yet.
 */
public final class FabricClientHooks {

    private static final ResourceLocation HUD_LAYER =
            ResourceLocation.fromNamespaceAndPath(ModInfo.MODID, "region_overlay");

    public static void register() {
        WorldRenderEvents.BEFORE_TRANSLUCENT.register(context ->
                RegionHighlightRenderer.renderLevel(context.worldState(), context.matrices()));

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

    private static void renderGui(GuiGraphics graphics, DeltaTracker deltaTracker) {
        ChunkDebugOverlay.renderGui(graphics);
        RegionReadout.renderGui(graphics);
    }

    private FabricClientHooks() {
    }
}
