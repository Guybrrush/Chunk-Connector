package com.chunkconnector.network;

import java.util.function.Consumer;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import com.chunkconnector.ChunkConnector;
import com.chunkconnector.admin.AdminService;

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

    public static Consumer<AdminDataPayload> onAdminData = payload -> {
    };

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("1");
        registrar.playToClient(RegionSyncPayload.TYPE, RegionSyncPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> onRegionSync.accept(payload)));
        registrar.playToClient(ChunkDebugPayload.TYPE, ChunkDebugPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> onChunkDebug.accept(payload)));
        registrar.playToClient(AdminDataPayload.TYPE, AdminDataPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> onAdminData.accept(payload)));

        // The only payload travelling upward. Handled directly rather than through an injected
        // Consumer: AdminService is server-side code, which a client is free to load and never
        // call, so there is no dist boundary to keep here.
        registrar.playToServer(AdminActionPayload.TYPE, AdminActionPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        AdminService.handle(player, payload);
                    }
                }));
    }

    private Payloads() {
    }
}
