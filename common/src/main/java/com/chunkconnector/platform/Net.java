package com.chunkconnector.platform;

import com.chunkconnector.ModInfo;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

// Sending a payload, without naming a loader.
//
// This is one of only two things the shared code genuinely cannot do for itself. Every loader has
// the same two operations - hand a payload to one player, hand a payload to the server - but each
// spells them differently: NeoForge has PacketDistributor and ClientPacketDistributor, Fabric has
// ServerPlayNetworking and ClientPlayNetworking. Registering the payload TYPES is loader-specific
// too, and deliberately stays out in the loader modules.
//
// The payload records themselves are shared, because CustomPacketPayload and StreamCodec are
// vanilla. That stops being true below Minecraft 1.20.2, where custom payloads did not exist yet,
// and this seam will have to widen to cover the older channel-based API.
//
// THE TWO DIRECTIONS ARE BOUND SEPARATELY, AND THAT IS NOT TIDINESS.
//
// On NeoForge the upward send lives on ClientPacketDistributor, which is a client-only class. One
// Sender implementation covering both directions would name it, and naming it is enough: a
// dedicated server loading that class dies. So the downward half is bound from the common entry
// point and the upward half from the client one, which is the same dist split the rest of this
// codebase already keeps. An unbound upward sender on a server is correct, not a mistake - nothing
// there should ever be sending to itself.
public final class Net {

    public interface ToPlayer {
        void send(ServerPlayer player, CustomPacketPayload payload);
    }

    public interface ToServer {
        void send(CustomPacketPayload payload);
    }

    private static ToPlayer toPlayer;
    private static ToServer toServer;

    public static void bindToPlayer(ToPlayer impl) {
        toPlayer = impl;
    }

    public static void bindToServer(ToServer impl) {
        toServer = impl;
    }

    public static void toPlayer(ServerPlayer player, CustomPacketPayload payload) {
        if (toPlayer == null) {
            complain("toPlayer");
            return;
        }
        toPlayer.send(player, payload);
    }

    public static void toServer(CustomPacketPayload payload) {
        if (toServer == null) {
            complain("toServer");
            return;
        }
        toServer.send(payload);
    }

    // Dropping packets silently would look like a desync bug and send someone hunting through the
    // region code for it. Say plainly that the loader module failed to wire itself up. Once per
    // direction: this can be reached from a tick, and a flooded log is its own problem.
    private static boolean complainedToPlayer;
    private static boolean complainedToServer;

    private static void complain(String direction) {
        if ("toPlayer".equals(direction)) {
            if (complainedToPlayer) {
                return;
            }
            complainedToPlayer = true;
        } else {
            if (complainedToServer) {
                return;
            }
            complainedToServer = true;
        }
        ModInfo.LOGGER.error("Net.bind{} was never called - this loader module did not wire up its "
                + "packet sender, so payloads in that direction are being dropped",
                direction.substring(0, 1).toUpperCase() + direction.substring(1));
    }

    private Net() {
    }
}
