package com.chunkconnector.client;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent;

import com.chunkconnector.ModInfo;

/**
 * The client's MOD-BUS listeners, which on this line cannot sit with the game-bus ones.
 *
 * <p>ONE BUS PER CLASS AT 21.5.74, and that is what split this off NeoForgeClientHooks. The
 * annotation chooses a bus for the whole class, so a class holding both kinds of event is refused
 * at CONSTRUCT whichever bus it names - and the error names only the first method it trips over,
 * so a mixed class looks like a single stray listener rather than an arrangement that cannot work:
 *
 * <pre>
 *     Failed to register class Lcom/chunkconnector/client/NeoForgeClientHooks; with
 *     EventBusSubscriber ... onRegisterPipelines(RegisterRenderPipelinesEvent) has SubscribeEvent
 *     annotation, but takes an argument that is not valid for this bus
 *     ... IModBusEvent events are not allowed on the common NeoForge bus!
 * </pre>
 *
 * <p>From 21.1 the `bus` argument was deprecated on the grounds that AutomaticEventSubscriber
 * tests each event for IModBusEvent and picks the bus PER METHOD, which would have made a mixed
 * class fine and this one unnecessary. A probe of 21.5.74 says otherwise - see the long note in
 * Payloads, where the same discovery cost the whole mod its load. The branches above 1.21.8 do
 * sort per method, which is why they keep all of this in one class and cannot even name a bus.
 *
 * <p>So this class exists for the oldest builds of this line and is harmless on the newest. It
 * holds exactly the mod-bus listeners and no drawing: the bodies are all in common/.
 */
@EventBusSubscriber(modid = ModInfo.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class NeoForgeClientModBus {

    private NeoForgeClientModBus() {
    }

    // Pipelines are handed to the client's pipeline compiler before anything draws with them.
    // NeoForge is the only one of the three loaders with an event for it; on Forge and Fabric the
    // pipeline compiles on first draw instead, which is why common/ exposes the pipeline as a field
    // rather than expecting every module to have somewhere to register it.
    @SubscribeEvent
    public static void onRegisterPipelines(RegisterRenderPipelinesEvent event) {
        event.registerPipeline(RegionHighlightRenderer.REGION_SURFACE_PIPELINE);
    }
}
