package com.chunkconnector.debug;

import java.util.HashMap;
import java.util.Map;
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

    // 25x25 chunks: enough to hold a region and the border it ticks, and small enough to read.
    public static final int DEFAULT_RADIUS = 12;

    // 65x65. Past this the grid stops being something you can take in at a glance, and the overlay
    // has to shrink its cells so far that a chunk is a few pixels. The payload stays small either
    // way - one byte a chunk, so even the largest grid is about 4kB a send.
    public static final int MAX_RADIUS = 32;

    // Every quarter second. Chunk states change when a player moves or a region wakes, neither of
    // which needs per-tick fidelity.
    private static final int INTERVAL_TICKS = 5;

    // Radius per watcher rather than a shared setting: the useful radius depends on what you are
    // looking at, and two people debugging different things should not fight over it.
    private final Map<UUID, Integer> watching = new HashMap<>();

    // Returns false when nothing changed, so the command can say so instead of pretending.
    public boolean setWatching(ServerPlayer player, boolean enabled, int radius) {
        if (!enabled) {
            if (watching.remove(player.getUUID()) == null) {
                return false;
            }
            // Told to stop, not just left unfed. Without this the client keeps drawing the last
            // grid it was sent and the overlay never goes away.
            PacketDistributor.sendToPlayer(player, ChunkDebugPayload.off());
            return true;
        }
        Integer previous = watching.put(player.getUUID(), radius);
        // Always sent, even when the setting is unchanged: it means turning the overlay on shows
        // something immediately, and re-running with a new radius takes effect on the same tick
        // rather than after the next interval.
        send(player, radius);
        return previous == null || previous != radius;
    }

    public void forget(UUID id) {
        watching.remove(id);
    }

    public void tick(ServerLevel level) {
        if (watching.isEmpty() || level.getGameTime() % INTERVAL_TICKS != 0) {
            return;
        }
        for (ServerPlayer player : level.players()) {
            Integer radius = watching.get(player.getUUID());
            if (radius != null) {
                send(player, radius);
            }
        }
    }

    private void send(ServerPlayer player, int radius) {
        ServerLevel level = player.level();
        ChunkPos centre = player.chunkPosition();
        int span = radius * 2 + 1;
        byte[] states = new byte[span * span];

        for (int row = 0; row < span; row++) {
            int chunkZ = centre.z() - radius + row;
            for (int column = 0; column < span; column++) {
                int chunkX = centre.x() - radius + column;
                states[row * span + column] = stateOf(level, chunkX, chunkZ);
            }
        }

        PacketDistributor.sendToPlayer(player, new ChunkDebugPayload(true, centre.x(), centre.z(), radius, states));
    }

    // The same reading the overlay is drawn from, for callers that want it as a value rather than
    // as a coloured square. /ckc inspect prints it; a test asserts on it. Both deserve the exact
    // measurement the overlay uses rather than a second implementation that could disagree with it.
    public byte stateAt(ServerLevel level, int chunkX, int chunkZ) {
        return stateOf(level, chunkX, chunkZ);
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
        return level.getChunkSource().chunkMap.getVisibleChunkIfPresent(ChunkPos.pack(chunkX, chunkZ));
    }
}
