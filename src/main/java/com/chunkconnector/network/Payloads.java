package com.chunkconnector.network;

import java.util.function.Consumer;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import com.chunkconnector.ChunkConnector;

// Every payload this mod sends, registered in one place.
//
// One registrar for the lot: the event hands out a registrar per call, and keeping a single one
// means the protocol version lives in exactly one spot rather than being repeated next to each
// payload and drifting apart.
//
// Handlers are injected as Consumers rather than imported. This class loads on a dedicated server
// too, so it must not name a client class; ChunkConnectorClient does the joining.
@EventBusSubscriber(modid = ChunkConnector.MODID)
public final class Payloads {

    public static Consumer<RegionSyncPayload> onRegionSync = payload -> {
    };

    public static Consumer<ChunkDebugPayload> onChunkDebug = payload -> {
    };

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("1");
        registrar.playToClient(RegionSyncPayload.TYPE, RegionSyncPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> onRegionSync.accept(payload)));
        registrar.playToClient(ChunkDebugPayload.TYPE, ChunkDebugPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> onChunkDebug.accept(payload)));
    }

    private Payloads() {
    }
}
