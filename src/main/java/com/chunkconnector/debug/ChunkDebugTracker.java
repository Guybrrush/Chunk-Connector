package com.chunkconnector.debug;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import javax.annotation.Nullable;

import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.network.PacketDistributor;

import com.chunkconnector.network.ChunkDebugPayload;

// Feeds the debug overlay. Off for everyone until asked for, and then only for whoever asked.
//
// Reads each chunk's ticket level straight out of the chunk map rather than asking this mod what it
// thinks it is holding. That independence is the whole value: when a region misbehaves, what you
// need is a second opinion, not a prettier view of the same assumption.
public class ChunkDebugTracker {

    // 25x25 chunks. Wide enough to hold a region and the border it ticks, small enough to stay
    // legible in a screen corner at a few pixels per chunk.
    public static final int RADIUS = 12;

    // Every quarter second. Chunk states change when a player moves or a region wakes, neither of
    // which needs per-tick fidelity, and a full grid is a few hundred bytes.
    private static final int INTERVAL_TICKS = 5;

    private final Set<UUID> watching = new HashSet<>();

    // Returns false if the setting was already what was asked for, so the command can say so
    // instead of pretending something happened.
    public boolean setWatching(ServerPlayer player, boolean enabled) {
        boolean changed = enabled ? watching.add(player.getUUID()) : watching.remove(player.getUUID());
        if (changed && enabled) {
            // Straight away, so the overlay never appears blank and leaves the player wondering
            // whether the command took.
            send(player);
        }
        return changed;
    }

    public boolean isWatching(ServerPlayer player) {
        return watching.contains(player.getUUID());
    }

    public void forget(UUID id) {
        watching.remove(id);
    }

    public void tick(ServerLevel level) {
        if (watching.isEmpty() || level.getGameTime() % INTERVAL_TICKS != 0) {
            return;
        }
        for (ServerPlayer player : level.players()) {
            if (watching.contains(player.getUUID())) {
                send(player);
            }
        }
    }

    private void send(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        ChunkPos centre = player.chunkPosition();
        int span = RADIUS * 2 + 1;
        byte[] states = new byte[span * span];

        for (int row = 0; row < span; row++) {
            int chunkZ = centre.z - RADIUS + row;
            for (int column = 0; column < span; column++) {
                int chunkX = centre.x - RADIUS + column;
                states[row * span + column] = stateOf(level, chunkX, chunkZ);
            }
        }

        PacketDistributor.sendToPlayer(player, new ChunkDebugPayload(centre.x, centre.z, RADIUS, states));
    }

    private byte stateOf(ServerLevel level, int chunkX, int chunkZ) {
        ChunkHolder holder = visibleHolder(level, chunkX, chunkZ);
        if (holder == null) {
            return ChunkDebugPayload.UNLOADED;
        }
        // The ticket level is the authority: inBlockTickingRange and friends are all level tests,
        // so reading the level reports what will actually tick rather than what was intended.
        //
        // fullStatus, NOT ChunkLevel.isLoaded. isLoaded is true up to 33 plus the generation
        // radius, which takes in the border chunks that exist only so their neighbours can
        // generate - nothing in them is accessible, let alone ticking. Reporting those as loaded
        // would have this overlay overstate the very thing it is here to measure.
        return switch (ChunkLevel.fullStatus(holder.getTicketLevel())) {
            case ENTITY_TICKING -> ChunkDebugPayload.ENTITY_TICKING;
            case BLOCK_TICKING -> ChunkDebugPayload.BLOCK_TICKING;
            case FULL -> ChunkDebugPayload.LOADED;
            case INACCESSIBLE -> ChunkDebugPayload.UNLOADED;
        };
    }

    @Nullable
    private ChunkHolder visibleHolder(ServerLevel level, int chunkX, int chunkZ) {
        // The visible map, not the updating one: it is the copy that is safe to read mid-tick.
        return level.getChunkSource().chunkMap.getVisibleChunkIfPresent(ChunkPos.asLong(chunkX, chunkZ));
    }
}
