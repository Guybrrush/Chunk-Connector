package com.chunkconnector.network;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import net.minecraft.server.level.ServerPlayer;

import com.chunkconnector.admin.AdminService;

/**
 * Fabric's payload wiring, and the loader that asks for the least of the three.
 *
 * <p>There is no channel object and no protocol version: a payload type is registered against a
 * direction, and a handler is registered against a type. {@link PayloadTypeRegistry#clientboundPlay()}
 * and {@code serverboundPlay()} are declared over {@code RegistryFriendlyByteBuf} and their register
 * method
 * takes a {@code StreamCodec<? super B, T>}, so the shared codecs in common/ - which are declared
 * over the wider {@code FriendlyByteBuf} - are accepted as they are. NeoForge does the same. FORGE
 * IS THE ODD ONE OUT, needing a narrowing adapter, which is worth knowing before assuming the
 * Forge module's shape is the portable one.
 *
 * <p>No enqueueWork either. Both NeoForge and Forge hand a handler a context whose
 * {@code enqueueWork} moves work off the netty thread; Fabric's networking API already calls
 * handlers on the main thread, so the lambdas here are the bodies that are wrapped elsewhere. That
 * is a real divergence rather than a convenience: wrapping again would be harmless, but assuming
 * the Fabric handler runs off-thread and locking accordingly would not be.
 *
 * <p>The TYPES are registered here, in the common entrypoint, because both sides have to agree on
 * them. Only the SERVERBOUND handler is here; the clientbound ones live in the client module, since
 * ClientPlayNetworking is a client-only class and touching it from common code is what makes a mod
 * crash on a dedicated server.
 */
public final class FabricPayloads {

    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(RegionSyncPayload.TYPE, RegionSyncPayload.STREAM_CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ChunkDebugPayload.TYPE, ChunkDebugPayload.STREAM_CODEC);
        PayloadTypeRegistry.clientboundPlay().register(AdminDataPayload.TYPE, AdminDataPayload.STREAM_CODEC);
        PayloadTypeRegistry.serverboundPlay().register(AdminActionPayload.TYPE, AdminActionPayload.STREAM_CODEC);

        ServerPlayNetworking.registerGlobalReceiver(AdminActionPayload.TYPE, (payload, context) -> {
            ServerPlayer player = context.player();
            if (player != null) {
                AdminService.handle(player, payload);
            }
        });
    }

    private FabricPayloads() {
    }
}
