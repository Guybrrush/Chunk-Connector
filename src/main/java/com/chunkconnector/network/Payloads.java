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
// THE MOD BUS, named rather than left to the default.
//
// RegisterPayloadHandlersEvent is an IModBusEvent, and the annotation's default bus is the game
// bus. NeoForge 21.1 and up tolerate the mismatch and route the event anyway; 21.0 refuses
// outright with "IModBusEvent events are not allowed on the common NeoForge bus", and the mod
// does not load at all. Saying which bus is meant costs nothing and is correct everywhere.
//
// 21.1 onwards marks `bus` deprecated for removal, for the same reason it tolerates the mismatch:
// it routes mod bus events itself and considers the argument redundant. It stays anyway. This
// branch does not claim 1.21, so deleting it would not break anything here - but the line would
// then differ from the 1.21.1 branch, where deleting it silently drops 1.21 support, and a
// divergence that small is exactly the kind that gets merged the wrong way.
//
// By 1.21.5 the real annotation has only `value` and `modid` - `bus` survives as a compatibility
// shim, and AutomaticEventSubscriber picks the bus per METHOD by testing the event for
// IModBusEvent. So this line is now purely decorative, still compiles with a deprecation warning,
// and will stop compiling on whichever version drops the shim. That is the rung to delete it on,
// and at that point the 1.21 branches will be far enough behind for the divergence not to matter.
@EventBusSubscriber(modid = ChunkConnector.MODID, bus = EventBusSubscriber.Bus.MOD)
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
