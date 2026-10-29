package com.chunkconnector.region;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;

import com.chunkconnector.Config;

// Brings regions up and puts them back down, and is where this mod earns its existence.
//
// THE TWO TICKET DISTANCES ARE THE WHOLE MECHANISM. DistanceManager computes a ticket's level as
// `ChunkLevel.byStatus(FullChunkStatus.FULL) - distance`, and ChunkLevel's own constants are
// FULL=33, BLOCK_TICKING=32, ENTITY_TICKING=31. So:
//
//     distance 0  ->  level 33  ->  FULL           loaded, ticks NOTHING
//     distance 2  ->  level 31  ->  ENTITY_TICKING loaded, ticks block entities AND entities
//
// That first state is the valuable one: vanilla already has a first-class "loaded but completely
// inert" chunk, which is in fact the very state that causes the desync bug when a machine ends up
// straddling it. Rather than inventing tick suppression - which would mean mixing into tick loops,
// precisely where performance mods live - this mod borrows that state deliberately.
//
// The sequence is therefore: hold every chunk at distance 0 until all of them are present, then
// promote the lot to distance 2 in ONE tick. Ticket level changes are resolved in a single update
// pass, so every chunk begins ticking on the same tick. Release works the same way in reverse, so
// they stop together too.
//
// GETTING distance WRONG IS THE TRAP. A distance-0 ticket alone would load the chunks and leave
// them inert forever - faithfully reproducing the exact bug this mod exists to prevent, while
// looking like it was working.
public class RegionActivator {
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("chunkconnector:region", Comparator.comparingLong(ChunkPos::toLong));

    private static final int INERT = 0;
    private static final int TICKING = 2;

    private enum State {
        // No tickets held. Nothing loaded by us.
        DORMANT,
        // Every chunk ticketed at distance 0: present, but ticking nothing. Waiting for the last
        // one to arrive.
        WARMING,
        // Promoted to distance 2. The machine is running.
        ACTIVE
    }

    private final Map<UUID, State> states = new HashMap<>();

    public void tick(ServerLevel level) {
        RegionStore store = RegionStore.get(level);
        int margin = level.getServer().getPlayerList().getSimulationDistance()
                + Config.PRELOAD_MARGIN.get();

        for (ChunkRegion region : store.regions()) {
            State state = states.getOrDefault(region.id(), State.DORMANT);
            boolean wanted = anyPlayerNear(level, region, margin);

            switch (state) {
                case DORMANT -> {
                    if (wanted) {
                        applyTickets(level, region, INERT, true);
                        states.put(region.id(), State.WARMING);
                    }
                }
                case WARMING -> {
                    if (!wanted) {
                        applyTickets(level, region, INERT, false);
                        states.put(region.id(), State.DORMANT);
                    } else if (allPresent(level, region)) {
                        // The atomic promotion. Dropping the inert tickets and adding the ticking
                        // ones in the same tick nets out to a single level change per chunk, so
                        // the region starts ticking all at once rather than chunk by chunk.
                        applyTickets(level, region, INERT, false);
                        applyTickets(level, region, TICKING, true);
                        states.put(region.id(), State.ACTIVE);
                    }
                }
                case ACTIVE -> {
                    if (!wanted) {
                        applyTickets(level, region, TICKING, false);
                        states.put(region.id(), State.DORMANT);
                    }
                }
            }
        }

        // Regions deleted while held must not leak their tickets. Anything we still have state for
        // that no longer exists gets released; without this, removing a region mid-session would
        // pin its chunks until a restart.
        states.keySet().removeIf(id -> {
            if (store.byId(id) != null) {
                return false;
            }
            return true;
        });
    }

    // Releases everything this activator is holding. Called on shutdown so a reload starts from a
    // clean slate rather than inheriting stale state.
    public void releaseAll(ServerLevel level) {
        RegionStore store = RegionStore.get(level);
        for (Map.Entry<UUID, State> entry : states.entrySet()) {
            ChunkRegion region = store.byId(entry.getKey());
            if (region == null) {
                continue;
            }
            switch (entry.getValue()) {
                case WARMING -> applyTickets(level, region, INERT, false);
                case ACTIVE -> applyTickets(level, region, TICKING, false);
                case DORMANT -> {
                }
            }
        }
        states.clear();
    }

    // Called when a region's membership changes while it is held, so tickets follow the new shape
    // instead of pinning chunks that are no longer members.
    public void forget(ServerLevel level, ChunkRegion region) {
        State state = states.remove(region.id());
        if (state == State.WARMING) {
            applyTickets(level, region, INERT, false);
        } else if (state == State.ACTIVE) {
            applyTickets(level, region, TICKING, false);
        }
    }

    private void applyTickets(ServerLevel level, ChunkRegion region, int distance, boolean add) {
        ServerChunkCache source = level.getChunkSource();
        for (ChunkPos pos : region.chunks()) {
            if (add) {
                source.addRegionTicket(TICKET, pos, distance, pos);
            } else {
                source.removeRegionTicket(TICKET, pos, distance, pos);
            }
        }
    }

    // getChunkNow returns null until the chunk is actually available, so this is the "has the last
    // one arrived yet" test that gates promotion.
    private boolean allPresent(ServerLevel level, ChunkRegion region) {
        ServerChunkCache source = level.getChunkSource();
        for (ChunkPos pos : region.chunks()) {
            if (source.getChunkNow(pos.x, pos.z) == null) {
                return false;
            }
        }
        return true;
    }

    // Proximity rather than "is it loaded": asking whether a chunk is loaded would be circular,
    // since our own tickets would keep answering yes forever and the region could never stand down.
    // Measuring against players directly sidesteps that entirely - no ticket introspection needed.
    private boolean anyPlayerNear(ServerLevel level, ChunkRegion region, int margin) {
        for (ServerPlayer player : level.players()) {
            if (player.isSpectator()) {
                continue;
            }
            int px = player.chunkPosition().x;
            int pz = player.chunkPosition().z;
            if (!region.withinBoxOf(px, pz, margin)) {
                continue;
            }
            for (ChunkPos pos : region.chunks()) {
                if (Math.max(Math.abs(pos.x - px), Math.abs(pos.z - pz)) <= margin) {
                    return true;
                }
            }
        }
        return false;
    }
}
