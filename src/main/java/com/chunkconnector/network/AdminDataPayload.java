package com.chunkconnector.network;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import com.chunkconnector.ChunkConnector;

// Every region on the server, for the admin panel.
//
// Flat rather than grouped by owner. Grouping is a presentation choice and the panel makes it
// client-side in one pass; sending it pre-grouped would bake one view of the data into the
// protocol and make a second view - by dimension, say - a protocol change.
//
// Unlike RegionSyncPayload this crosses every dimension, and it does carry owner UUIDs: the panel
// is operators only, acts on regions by owner, and an operator can already see all of this with
// server access.
public record AdminDataPayload(boolean open, List<Entry> regions) implements CustomPacketPayload {

    // anchorX/anchorZ are a member chunk, so the panel can offer to teleport to the region without
    // the client having to hold its whole shape. state is the activator's own view - what the
    // region is actually doing right now, which is the question an operator opens this to answer.
    public record Entry(UUID id, UUID owner, String ownerName, ResourceLocation dimension,
                        int size, int anchorX, int anchorZ, String state) {
    }

    public static final CustomPacketPayload.Type<AdminDataPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(ChunkConnector.MODID, "admin_data"));

    public static final StreamCodec<FriendlyByteBuf, AdminDataPayload> STREAM_CODEC = StreamCodec.of(
            (buf, payload) -> {
                buf.writeBoolean(payload.open());
                buf.writeVarInt(payload.regions().size());
                for (Entry entry : payload.regions()) {
                    buf.writeUUID(entry.id());
                    buf.writeUUID(entry.owner());
                    buf.writeUtf(entry.ownerName());
                    buf.writeResourceLocation(entry.dimension());
                    buf.writeVarInt(entry.size());
                    buf.writeVarInt(entry.anchorX());
                    buf.writeVarInt(entry.anchorZ());
                    buf.writeUtf(entry.state());
                }
            },
            buf -> {
                boolean open = buf.readBoolean();
                int count = buf.readVarInt();
                List<Entry> entries = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    entries.add(new Entry(
                            buf.readUUID(),
                            buf.readUUID(),
                            buf.readUtf(),
                            buf.readResourceLocation(),
                            buf.readVarInt(),
                            buf.readVarInt(),
                            buf.readVarInt(),
                            buf.readUtf()));
                }
                return new AdminDataPayload(open, entries);
            });

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
