package com.chunkconnector.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import com.chunkconnector.ChunkConnector;

// A square of chunk load states around a player, for the debug overlay.
//
// This has to come from the server because the client genuinely cannot work it out. Chunk data is
// sent for everything in view distance regardless of whether it ticks, so a client sees no
// difference between a chunk running machines and one frozen solid - which is precisely the
// distinction worth looking at.
//
// States are raw enough to be trusted: each one is read off the chunk's own ticket level rather
// than inferred from anything this mod believes. If the overlay and the mod disagree, the overlay
// is right.
// shown is how the overlay is turned off. Simply ceasing to send leaves the client drawing the
// last grid it received, forever - a frozen map that still looks live, which on a tool for reading
// live chunk state is worse than no map at all.
public record ChunkDebugPayload(boolean shown, int centreX, int centreZ, int radius, byte[] states)
        implements CustomPacketPayload {

    private static final byte[] NO_STATES = new byte[0];

    public static ChunkDebugPayload off() {
        return new ChunkDebugPayload(false, 0, 0, 0, NO_STATES);
    }

    public static final byte UNLOADED = 0;
    // Level 33. Blocks and block entities are present and none of them tick.
    public static final byte LOADED = 1;
    // Level 32. Block entities tick, entities do not. This is the state a region's border lands in,
    // and having no way to see it is what made that border so confusing to diagnose.
    public static final byte BLOCK_TICKING = 2;
    // Level 31 or lower. Fully running.
    public static final byte ENTITY_TICKING = 3;

    public static final CustomPacketPayload.Type<ChunkDebugPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(ChunkConnector.MODID, "chunk_debug"));

    public static final StreamCodec<FriendlyByteBuf, ChunkDebugPayload> STREAM_CODEC = StreamCodec.of(
            (buf, payload) -> {
                buf.writeBoolean(payload.shown());
                if (!payload.shown()) {
                    return;
                }
                buf.writeVarInt(payload.centreX());
                buf.writeVarInt(payload.centreZ());
                buf.writeVarInt(payload.radius());
                buf.writeByteArray(payload.states());
            },
            buf -> {
                if (!buf.readBoolean()) {
                    return off();
                }
                int centreX = buf.readVarInt();
                int centreZ = buf.readVarInt();
                int radius = buf.readVarInt();
                return new ChunkDebugPayload(true, centreX, centreZ, radius, buf.readByteArray());
            });

    public int span() {
        return radius * 2 + 1;
    }

    // Row-major, north to south then west to east, so index arithmetic matches how the grid is
    // drawn and neither end has to think about the other's ordering.
    public byte at(int chunkX, int chunkZ) {
        int column = chunkX - centreX + radius;
        int row = chunkZ - centreZ + radius;
        if (column < 0 || row < 0 || column >= span() || row >= span()) {
            return UNLOADED;
        }
        return states[row * span() + column];
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
