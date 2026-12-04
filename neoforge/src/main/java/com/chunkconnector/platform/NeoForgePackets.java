package com.chunkconnector.platform;

import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.network.PacketDistributor;

// NeoForge's half of the Net seam.
//
// Split in two by dist for the reason Net documents: ClientPacketDistributor is client-only, so
// bindClient must never be reached from common or server code. The two methods are deliberately
// in separate call paths rather than one bind() that does both.
public final class NeoForgePackets {

    public static void bindCommon() {
        Net.bindToPlayer(PacketDistributor::sendToPlayer);
    }

    public static void bindClient() {
        Net.bindToServer(ClientPacketDistributor::sendToServer);
    }

    private NeoForgePackets() {
    }
}
