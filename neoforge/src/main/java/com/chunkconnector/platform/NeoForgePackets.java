package com.chunkconnector.platform;

import net.neoforged.neoforge.network.PacketDistributor;

// NeoForge's half of the Net seam.
//
// Split in two by dist for the reason Net documents: the client direction must never be reached
// from common or server code. The two methods are deliberately in separate call paths rather than
// one bind() that does both.
//
// ONE DISTRIBUTOR AT 1.21.5, where the branches above have two. PacketDistributor carries both
// directions here; the client-only ClientPacketDistributor that bindClient uses from 1.21.8 does
// not exist yet. So the split above is this branch keeping the shape on purpose rather than the
// compiler enforcing it, and it has to stay: bindClient is still only called from client code.
public final class NeoForgePackets {

    public static void bindCommon() {
        Net.bindToPlayer(PacketDistributor::sendToPlayer);
    }

    public static void bindClient() {
        Net.bindToServer(PacketDistributor::sendToServer);
    }

    private NeoForgePackets() {
    }
}
