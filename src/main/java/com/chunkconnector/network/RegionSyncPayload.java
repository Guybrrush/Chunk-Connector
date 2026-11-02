package com.chunkconnector.network;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import com.chunkconnector.ChunkConnector;

// Regions, pushed to a client so it can draw them.
//
// Needed at all because regions live in the server's SavedData and the client has no idea they
// exist. The highlight is the one feature that cannot be done server-side, so this is the minimum
// that has to cross the wire: enough to draw the shape, colour it consistently, and name its owner.
//
// Pushed on join, on dimension change, and after any edit - never polled. Regions change rarely
// (a player deliberately clicking a wand), so there is nothing to poll for, and a push means the
// client's view can never lag behind an edit it just made.
//
// Scope is the player's current dimension rather than a radius around them. Simpler, and correct
// for the single-player and small-server case this is built for; a server with very many regions
// would want a distance filter, which is a change to this one method rather than to the protocol.
// maxRegionSize rides along because it is server config and the readout shows "n/x" - without the
// cap the client could only ever report half of that. It costs a couple of bytes per sync and saves
// the client guessing at a value only the server knows.
public record RegionSyncPayload(int maxRegionSize, List<Entry> regions) implements CustomPacketPayload {

    // ownedByViewer is resolved server-side rather than sent as a raw owner UUID: the client only
    // ever needs the yes/no to pick a colour, and the name for display, so the UUID itself would be
    // handing out slightly more about other players than the feature requires.
    public record Entry(UUID id, String ownerName, boolean ownedByViewer, long[] chunks) {
    }

    public static final CustomPacketPayload.Type<RegionSyncPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(ChunkConnector.MODID, "regions"));

    // Written by hand rather than composed from codecs: the shape is a short list of flat records,
    // and a manual pair reads more clearly than the nested StreamCodec composition would.
    public static final StreamCodec<FriendlyByteBuf, RegionSyncPayload> STREAM_CODEC = StreamCodec.of(
            (buf, payload) -> {
                buf.writeVarInt(payload.maxRegionSize());
                buf.writeVarInt(payload.regions().size());
                for (Entry entry : payload.regions()) {
                    buf.writeUUID(entry.id());
                    buf.writeUtf(entry.ownerName());
                    buf.writeBoolean(entry.ownedByViewer());
                    buf.writeVarInt(entry.chunks().length);
                    for (long packed : entry.chunks()) {
                        buf.writeLong(packed);
                    }
                }
            },
            buf -> {
                int maxRegionSize = buf.readVarInt();
                int count = buf.readVarInt();
                List<Entry> entries = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    UUID id = buf.readUUID();
                    String owner = buf.readUtf();
                    boolean mine = buf.readBoolean();
                    int chunkCount = buf.readVarInt();
                    long[] chunks = new long[chunkCount];
                    for (int c = 0; c < chunkCount; c++) {
                        chunks[c] = buf.readLong();
                    }
                    entries.add(new Entry(id, owner, mine, chunks));
                }
                return new RegionSyncPayload(maxRegionSize, entries);
            });

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
