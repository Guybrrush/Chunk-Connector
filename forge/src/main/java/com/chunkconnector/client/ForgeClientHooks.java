package com.chunkconnector.client;

import com.mojang.blaze3d.framegraph.FramePass;
import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.client.FramePassManager;
import net.minecraftforge.eventbus.api.bus.BusGroup;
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

    // AddGuiOverlayLayersEvent IS A MOD-BUS EVENT on this line, so it is reached through
    // getBus(modBus) rather than a static BUS field: Forge gives the static field to game-bus
    // events only, and AddFramePassEvent on the line above is one. That is the whole reason this
    // method needs the group handed to it.
    public static void register(BusGroup modBus) {
        AddFramePassEvent.BUS.addListener(ForgeClientHooks::onAddFramePass);
        AddGuiOverlayLayersEvent.getBus(modBus).addListener(ForgeClientHooks::onAddGuiLayers);
        ClientPlayerNetworkEvent.LoggingOut.BUS.addListener(ForgeClientHooks::onLoggingOut);
    }

    private static void onAddFramePass(AddFramePassEvent event) {
        event.addPass(REGION_PASS, new RegionPass());
    }

    // A FRAME PASS MUST DECLARE THE TARGET IT DRAWS INTO, and not merely so the graph binds it:
    // FrameGraphBuilder culls passes, and a pass that declares nothing is culled before it ever
    // runs. This pass used to declare nothing, on the reasoning that it could draw into whatever
    // was already bound - true of NeoForge's RenderLevelStageEvent and Fabric's WorldRenderEvents,
    // where you are called from inside vanilla's own pass, and false here, where the pass is your
    // own and the graph decides whether to run it. The mod loaded, ran, logged and asserted
    // perfectly on Forge while drawing nothing at all.
    //
    // identifyPassesToKeep() seeds the keep-set from exactly two places - the latest writer of an
    // imported external resource, and any pass that called disableCulling() - then reaches the
    // rest transitively through requires() and the handles they read. Declaring no targets put
    // this pass in neither set and made it reachable from nothing, so its Runnable was dropped.
    //
    // Writing main is the fix rather than a trick, because it is how vanilla's own passes stay
    // alive: LevelRenderer imports "main" as an external resource and writes it through
    // readsAndWrites fifteen times, and calls disableCulling exactly never. Forge inserts its
    // passes last of all, so main's current handle is the one late_debug wrote, and taking it
    // makes this pass the final writer of main - the keep-seed - which also puts the curtain over
    // everything the frame has drawn. That is a touch later than the AfterParticles stage the
    // NeoForge module draws in, which is a claim about where a translucent curtain looks right,
    // so the screenshots decide it rather than the graph.
    //
    // AN ANONYMOUS CLASS, NOT A LAMBDA. PassDefinition is not reliably a functional interface:
    // on 60.0.19, the measured floor, all four of its methods are default, and
    // executes(LevelRenderState) only becomes abstract later in the line. A lambda needs exactly
    // one abstract method and binds to whichever one that is at COMPILE time; overriding by name
    // needs only the methods to exist, which is the weaker claim and the true one here.
    private static final class RegionPass implements FramePassManager.PassDefinition {

        // targets() IS THE ONE METHOD THE WHOLE ADMITTED RANGE REACHES, and that is measured.
        //
        // PassDefinition read out of all 35 published Forge 58 universal jars with javap, which
        // also found this branch's floor:
        //
        //   58.0.0 .. 58.0.9    FramePassManager does not exist; the mod cannot load at all
        //   58.0.10 .. 58.1.19  targets(bundle, pass) and executes() are both ABSTRACT
        //   58.1.20 .. 58.1.26  both are default, and extracts(bundle, pass, deltaTracker) arrives
        //
        // So across every build the range admits, targets() is either the abstract method that
        // MUST be implemented or a default that the newer extracts delegates straight into.
        // Overriding the three-argument extracts instead would declare nothing below 58.1.20,
        // where it does not exist - the pass would go back to being culled over the older
        // twenty-two builds, which is the very bug this is fixing.
        //
        // It is deprecated for removal from 1.21.10, and the branches above this one show both
        // halves of that playing out: at Forge 61 executes(LevelRenderState) becomes the abstract
        // one, and at Forge 64 targets() is gone and the pass overrides both extracts overloads.
        @SuppressWarnings("removal")
        @Override
        public void targets(LevelTargetBundle bundle, FramePass pass) {
            bundle.main = pass.readsAndWrites(bundle.main);
        }

        // executes() TAKES NOTHING ON THIS LINE. Forge 58's PassDefinition declares
        // extracts(bundle, pass, deltaTracker), targets(bundle, pass) and a bare executes(); the
        // LevelRenderState parameter arrives with MC 1.21.9, along with the class itself. So the
        // camera has to be fetched rather than received, and the game renderer is where every
        // loader's own accessor ultimately reads it from anyway.
        @Override
        public void executes() {
            RegionHighlightRenderer.renderLevel(
                    Minecraft.getInstance().gameRenderer.getMainCamera().getPosition(), new PoseStack());
        }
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
