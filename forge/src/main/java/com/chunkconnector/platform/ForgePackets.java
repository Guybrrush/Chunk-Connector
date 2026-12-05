package com.chunkconnector.platform;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.PacketDistributor;

import com.chunkconnector.network.ForgePayloads;

// Forge's half of the Net seam.
//
// NOT split by dist, and that is a real difference rather than an oversight. NeoForge puts the
// upward send on ClientPacketDistributor, a client-only class, which is what forces Net to be bound
// from two different places. Forge keeps both directions on PacketDistributor - PLAYER down,
// SERVER up - and that class loads anywhere, so both binds can happen in the mod constructor.
//
// Net's two-sided shape is kept anyway because it is the stricter of the two: a seam that satisfies
// NeoForge satisfies Forge, and the reverse is not true. Binding both from common code here is safe
// precisely because neither direction names a client class.
public final class ForgePackets {

    public static void bind() {
        Net.bindToPlayer(ForgePackets::toPlayer);
        Net.bindToServer(ForgePackets::toServer);
    }

    private static void toPlayer(ServerPlayer player, CustomPacketPayload payload) {
        ForgePayloads.channel().send(payload, PacketDistributor.PLAYER.with(player));
    }

    private static void toServer(CustomPacketPayload payload) {
        ForgePayloads.channel().send(payload, PacketDistributor.SERVER.noArg());
    }

    private ForgePackets() {
    }
}
