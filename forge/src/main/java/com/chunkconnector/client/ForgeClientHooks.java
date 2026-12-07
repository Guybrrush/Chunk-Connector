package com.chunkconnector.client;

import com.mojang.blaze3d.framegraph.FramePass;
import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.resources.Identifier;
import net.minecraftforge.client.FramePassManager;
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

    private static final Identifier REGION_PASS =
            Identifier.fromNamespaceAndPath(ModInfo.MODID, "region_highlight");

    public static void register() {
        AddFramePassEvent.BUS.addListener(ForgeClientHooks::onAddFramePass);
        AddGuiOverlayLayersEvent.BUS.addListener(ForgeClientHooks::onAddGuiLayers);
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
    // everything the frame has drawn. That is a touch later than the stage the NeoForge module
    // draws in, which is a claim about where a translucent curtain looks right, so the screenshots
    // decide it rather than the graph.
    //
    // AN ANONYMOUS CLASS, NOT A LAMBDA, and the reason moved rather than went away. On Forge 60
    // PassDefinition was not reliably a functional interface at all - on 60.0.19 all four of its
    // methods were default, and executes(LevelRenderState) only became abstract later in the line,
    // so a lambda would have bound to whichever method was abstract at COMPILE time. On 64 it IS a
    // functional interface: executes is the single abstract method.
    //
    // A lambda is still wrong here, for the simpler reason that this pass needs TWO methods. The
    // extracts override below is what keeps the pass from being culled, and a lambda can only
    // supply executes. Overriding by name needs only the methods to exist, which is the weaker
    // claim and the true one on both lines.
    private static final class RegionPass implements FramePassManager.PassDefinition {

        // FORGE 64 REMOVED targets(), WHICH THE COMMENT THIS REPLACES HAD ANTICIPATED.
        //
        // The branch before this one overrode targets(LevelTargetBundle, FramePass), and said that
        // when Forge removed it the replacement would be a thing to measure rather than guess at.
        // Measured. At 64.1.6 the interface is:
        //
        //   extracts(bundle, pass)                 default, deprecated, forRemoval since 26.2
        //   extracts(bundle, pass, deltaTracker)   default, delegates to the two-argument one
        //   executes(state)                        abstract
        //
        // BOTH ARE OVERRIDDEN, AND THAT IS THE MEASUREMENT, NOT BELT AND BRACES. Reading
        // PassDefinition out of all 24 published Forge 64 universal jars with javap - the method
        // the 1.21.10 comment below describes, for the bug it describes - puts a break inside the
        // line:
        //
        //   64.0.0 .. 64.0.13   extracts(bundle, pass) is ABSTRACT; no three-argument form exists
        //   64.0.14 .. 64.1.6   both are default, and insertForgePasses calls the three-argument one
        //
        // So a pass overriding only the three-argument form is not a PassDefinition at all below
        // 64.0.14: the two-argument one is left unimplemented and the first frame dies with the
        // same AbstractMethodError that 60.0.0 produced one Minecraft line down. Overriding only
        // the two-argument form would work everywhere today and break on 26.2, where it is
        // scheduled for removal.
        //
        // Overriding both reaches all 24 builds and survives the removal, for four lines and one
        // suppression. The alternative was declaring forge_version_range=[64.0.14,) and shutting
        // out 13 builds that work.
        //
        // WHAT THEY WRITE IS THE SAME LINE, and that part is not cosmetic. Forge's own javadoc now
        // spells out what cost a run to find here: a pass that binds no target is reachable from
        // nothing, identifyPassesToKeep drops its Runnable, and the curtain silently never draws.
        // Writing main is both the required fallback binding and what puts the curtain over
        // everything the frame has already drawn.
        @SuppressWarnings("removal")
        @Override
        public void extracts(LevelTargetBundle bundle, FramePass pass) {
            bundle.main = pass.readsAndWrites(bundle.main);
        }

        @Override
        public void extracts(LevelTargetBundle bundle, FramePass pass, DeltaTracker deltaTracker) {
            bundle.main = pass.readsAndWrites(bundle.main);
        }

        @Override
        public void executes(LevelRenderState renderState) {
            RegionHighlightRenderer.renderLevel(renderState, new PoseStack());
        }
    }

    private static void onAddGuiLayers(AddGuiOverlayLayersEvent event) {
        event.getLayeredDraw().add(REGION_PASS, ForgeClientHooks::renderGui);
    }

    private static void renderGui(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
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
