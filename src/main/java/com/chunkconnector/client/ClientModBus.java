package com.chunkconnector.client;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent;

import com.chunkconnector.ChunkConnector;

/**
 * The client's MOD-BUS listeners, which on this line cannot share a class with the game-bus ones.
 *
 * <p>ONE BUS PER CLASS AT 21.5.74, and that is the whole reason this is not a method on
 * RegionHighlightRenderer. The annotation picks a bus for the entire class, so a class holding both
 * kinds of event is refused at CONSTRUCT whichever bus it names. The error names only the first
 * method it trips over, which makes a mixed class read as one stray listener rather than as an
 * arrangement that cannot work at all:
 *
 * <pre>
 *     Failed to register class Lcom/chunkconnector/client/RegionHighlightRenderer; with
 *     EventBusSubscriber ... onRegisterPipelines(RegisterRenderPipelinesEvent) has SubscribeEvent
 *     annotation, but takes an argument that is not valid for this bus
 *     ... IModBusEvent events are not allowed on the common NeoForge bus!
 * </pre>
 *
 * <p>From 21.1 the `bus` argument was deprecated on the grounds that AutomaticEventSubscriber tests
 * each event for IModBusEvent and selects the bus PER METHOD, which would make a mixed class fine
 * and this class unnecessary. On this line that is not yet true: per-method selection arrived
 * between 21.5.78 and 21.5.79, and below that the deprecated argument is the only thing that
 * decides. See the long note in Payloads, where the same discovery cost the mod its entire load.
 *
 * <p>THIS IS WHAT LETS THE BRANCH DECLARE [21.5.74,) RATHER THAN [21.5.79,). The range used to
 * start at 21.5.79 because the mixed class could not load below it - a floor the mod imposed on
 * itself rather than one the API imposed. 21.5.74 is the oldest build this line published, so with
 * the split there is nothing left below the floor to refuse.
 *
 * <p>It holds the mod-bus listeners and no drawing: the geometry stays in RegionHighlightRenderer.
 */
@EventBusSubscriber(modid = ChunkConnector.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class ClientModBus {

    private ClientModBus() {
    }

    // Pipelines have to be handed to the client's pipeline compiler before anything draws with them;
    // an unregistered one has no compiled program behind it. RegisterRenderPipelinesEvent fires on
    // the mod bus, client side only, after vanilla's own are in.
    @SubscribeEvent
    public static void onRegisterPipelines(RegisterRenderPipelinesEvent event) {
        event.registerPipeline(RegionHighlightRenderer.REGION_SURFACE_PIPELINE);
    }
}
