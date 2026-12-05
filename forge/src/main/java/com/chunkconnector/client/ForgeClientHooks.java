package com.chunkconnector.client;

import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.client.event.AddGuiOverlayLayersEvent;
import net.minecraftforge.client.event.AddFramePassEvent;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;

import com.chunkconnector.ModInfo;

// Forge's client wiring, against an API that is further from NeoForge's than anything else in this
// port - and yet reaches the same three shared bodies.
//
// THERE IS NO RenderLevelStageEvent on Forge, and no stage enum: the whole client/event package has
// nothing for drawing in the level. MC 1.21.9 replaced that machinery with a frame graph, and Forge
// exposes it directly - AddFramePassEvent adds a named pass, and the pass is handed the same
// LevelRenderState that NeoForge's event carries. That is why RegionHighlightRenderer could move to
// common/ instead of being written a second time: the two loaders disagree about how you get called
// and agree completely about what you are given.
//
// The PoseStack is fresh here because a frame pass has none to offer. The shared body only pushes,
// translates by the camera offset and reads the matrix back, so starting from identity is exactly
// what it wants - see the note on the seam in RegionHighlightRenderer.
//
// THERE IS ALSO NO PIPELINE REGISTRATION anywhere in Forge - no counterpart to
// RegisterRenderPipelinesEvent, and no class in any Forge artifact so much as mentions
// RenderPipeline. None is needed: vanilla's GlDevice.getPipeline is a computeIfAbsent that compiles
// on first draw, and precompiling is only a startup warm-up over the vanilla set. So the pipeline
// this mod builds is simply used, and compiles the first time the curtain is drawn.
public final class ForgeClientHooks {

    private static final ResourceLocation REGION_PASS =
            ResourceLocation.fromNamespaceAndPath(ModInfo.MODID, "region_highlight");

    public static void register() {
        AddFramePassEvent.BUS.addListener(ForgeClientHooks::onAddFramePass);
        AddGuiOverlayLayersEvent.BUS.addListener(ForgeClientHooks::onAddGuiLayers);
        ClientPlayerNetworkEvent.LoggingOut.BUS.addListener(ForgeClientHooks::onLoggingOut);
    }

    private static void onAddFramePass(AddFramePassEvent event) {
        // PassDefinition has one abstract method - executes(LevelRenderState) - so it is a SAM, and
        // the default extracts() is left alone: this pass draws into the targets already bound
        // rather than declaring any of its own.
        event.addPass(REGION_PASS, state -> RegionHighlightRenderer.renderLevel(state, new PoseStack()));
    }

    private static void onAddGuiLayers(AddGuiOverlayLayersEvent event) {
        event.getLayeredDraw().add(REGION_PASS, ForgeClientHooks::renderGui);
    }

    private static void renderGui(GuiGraphics graphics, DeltaTracker deltaTracker) {
        ChunkDebugOverlay.renderGui(graphics);
        RegionReadout.renderGui(graphics);
    }

    private static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        RegionHighlightRenderer.onLoggingOut();
        ChunkDebugOverlay.onLoggingOut();
    }

    private ForgeClientHooks() {
    }
}
