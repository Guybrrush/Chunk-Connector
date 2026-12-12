package com.chunkconnector.network;

import java.util.function.Consumer;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import com.chunkconnector.ModInfo;
import com.chunkconnector.admin.AdminService;

// Every payload this mod sends, registered in one place.
//
// One registrar for the lot: the event hands out a registrar per call, and keeping a single one
// means the protocol version lives in exactly one spot rather than being repeated next to each
// payload and drifting apart.
//
// Handlers are injected as Consumers rather than imported. This class loads on a dedicated server
// too, so it must not name a client class; ChunkConnectorClient does the joining.
// THE BUS IS NAMED HERE, AND A FLOOR PROBE IS WHY.
//
// RegisterPayloadHandlersEvent is an IModBusEvent, and on NeoForge 21.0 the annotation's default
// was the game bus, which refused it outright with "IModBusEvent events are not allowed on the
// common NeoForge bus" and stopped the mod loading. So earlier branches pass
// `bus = EventBusSubscriber.Bus.MOD`, and so does this one.
//
// From 21.1 the argument was deprecated for removal: AutomaticEventSubscriber was said to pick
// the bus per METHOD by testing each event for IModBusEvent, making it redundant. By 21.5 the
// real annotation had only `value` and `modid`, with `bus` surviving as a compatibility shim. At
// 21.8 the shim is gone and the argument is a compile error - which is why the branches above
// cannot name it and do not need to.
//
// THAT DEPRECATION NOTE DESCRIBES THE ANNOTATION'S SHAPE, NOT ITS BEHAVIOUR, and the difference
// is a crash. Omitting the argument compiles perfectly well against 21.5.101 - this branch did,
// and jarred - and then NeoForge 21.5.74 refuses the mod at CONSTRUCT with the exact 21.0 error:
//
//     Failed to register class Lcom/chunkconnector/network/Payloads; with EventBusSubscriber
//     ... IModBusEvent events are not allowed on the common NeoForge bus! Use a mod bus instead.
//
// So per-method selection is not in force across the whole 1.21.5 line, wherever it did arrive.
// Naming the bus is correct on every build of this line and costs nothing, where leaving it out
// is a runtime failure on an unknown part of it. Read off a probe of 21.5.74, not from the
// deprecation note - this is the compile-clean-and-dead-on-arrival case the floor probe exists
// to catch, and the plainest example in this repo of why class presence is necessary and not
// sufficient.
@EventBusSubscriber(modid = ModInfo.MODID, bus = EventBusSubscriber.Bus.MOD)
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
