package com.chunkconnector.client;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import com.chunkconnector.ModInfo;

/**
 * Every client-side NeoForge event this mod listens to, and nothing else.
 *
 * <p>THERE ARE NO MOD-BUS LISTENERS TO SEPARATE ON THIS LINE, so everything is here and the class
 * is single-bus by accident rather than by care. The branches from 1.21.5 up register a render
 * pipeline on the mod bus and have to keep it in a class of its own, because the annotation picks
 * one bus for the whole class there; Minecraft has no pipelines to register before 1.21.5, so
 * NeoForgeClientModBus does not exist here. Anything mod-bus added later needs its own class
 * again - see that file on 1.21.5-multiloader for what goes wrong otherwise.
 *
 * <p>All three things drawn - the region curtain, the chunk map and the crosshair readout - live in
 * common/ now, because MC 1.21.9 settled on {@code LevelRenderState} for level rendering and
 * {@code GuiGraphics} was always the whole of what a HUD element needs. Both are vanilla, so the
 * bodies have nothing loader-specific left in them and this class is pure wiring.
 */
@EventBusSubscriber(modid = ModInfo.MODID, value = Dist.CLIENT)
public final class NeoForgeClientHooks {

    private NeoForgeClientHooks() {
    }

    // AFTER PARTICLES, and since 1.21.8 that is said by the PARAMETER TYPE rather than by a check.
    //
    // AT 1.21.5 THE STAGE IS A FIELD, NOT A TYPE, which is why this method cannot be shared with
    // the branches above. RenderLevelStageEvent is still a concrete class carrying a Stage here, so
    // every listener is called for every stage and has to open by rejecting the ones it does not
    // want. From 1.21.8 the class is abstract with one subclass per stage, and the bus refuses a
    // listener registered against the abstract parent - "Register a listener to one of its
    // subclasses instead!" - which is how this very jar comes to be rejected on 1.21.8 despite
    // every symbol in it resolving.
    //
    // The stage CHOICE is unchanged on both sides and is still deliberate: the curtain is
    // translucent and has to be drawn after everything it blends over, and after particles is the
    // last stage before weather.
    // Kept here rather than in common/ because it is a fact about NeoForge's bus, not about drawing.
    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            return;
        }
        RegionHighlightRenderer.renderLevel(event.getCamera().getPosition(), event.getPoseStack());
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
