package com.chunkconnector.network;

import java.util.UUID;

import net.minecraft.Util;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import com.chunkconnector.ChunkConnector;

// What the admin panel asks the server to do.
//
// The only payload this mod sends upward, and the only one that can change the world from the
// client's side - so the server treats everything in it as a request, never an instruction. The
// permission check and the region lookup both happen again on arrival: a packet can be sent by
// anything, whether or not it ever ran the command that opens the panel.
public record AdminActionPayload(Action action, UUID regionId) implements CustomPacketPayload {

    public enum Action {
        REFRESH,
        TELEPORT,
        DELETE
    }

    public static AdminActionPayload refresh() {
        return new AdminActionPayload(Action.REFRESH, Util.NIL_UUID);
    }

    public static final CustomPacketPayload.Type<AdminActionPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(ChunkConnector.MODID, "admin_action"));

    public static final StreamCodec<FriendlyByteBuf, AdminActionPayload> STREAM_CODEC = StreamCodec.of(
            (buf, payload) -> {
                buf.writeEnum(payload.action());
                buf.writeUUID(payload.regionId());
            },
            buf -> new AdminActionPayload(buf.readEnum(Action.class), buf.readUUID()));

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
