package com.chunkconnector.platform;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

/**
 * Binds the Net seam to Fabric's senders.
 *
 * <p>Split in two the same way the NeoForge module is, and for the same reason: the serverbound
 * half goes through {@code ClientPlayNetworking}, which is a client-only class, so it is bound from
 * the client entrypoint by {@link com.chunkconnector.client.FabricClientHooks} rather than here.
 * Loading this class on a dedicated server must not pull a client class in behind it.
 */
public final class FabricPackets {

    public static void bindCommon() {
        Net.bindToPlayer(FabricPackets::toPlayer);
    }

    private static void toPlayer(ServerPlayer player, CustomPacketPayload payload) {
        ServerPlayNetworking.send(player, payload);
    }

    private FabricPackets() {
    }
}
