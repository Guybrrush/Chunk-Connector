package com.chunkconnector.region;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.resources.ResourceKey;
import java.util.Comparator;

import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

import com.chunkconnector.platform.Services;
import com.chunkconnector.ModInfo;
import com.chunkconnector.Config;

// Brings regions up and puts them back down, and is where this mod earns its existence.
//
// THE TWO TICKET RADII ARE THE WHOLE MECHANISM. TicketStorage computes a ticket's level as
// `ChunkLevel.byStatus(FullChunkStatus.FULL) - radius`, and ChunkLevel's own constants are
// FULL=33, BLOCK_TICKING=32, ENTITY_TICKING=31. So:
//
//     radius 0  ->  level 33  ->  FULL           loaded, ticks NOTHING
//     radius 2  ->  level 31  ->  ENTITY_TICKING loaded, ticks block entities AND entities
//
// That first state is the valuable one: vanilla already has a first-class "loaded but completely
// inert" chunk, which is in fact the very state that causes the desync bug when a machine ends up
// straddling it. Rather than inventing tick suppression - which would mean mixing into tick loops,
// precisely where performance mods live - this mod borrows that state deliberately.
//
// The sequence is therefore: hold every chunk at radius 0 until all of them are present, then
// promote the lot to radius 2 in ONE tick. Ticket level changes are resolved in a single update
// pass, so every chunk begins ticking on the same tick. Release works the same way in reverse, so
// they stop together too.
//
// GETTING radius WRONG IS THE TRAP. A radius-0 ticket alone would load the chunks and leave
// them inert forever - faithfully reproducing the exact bug this mod exists to prevent, while
// looking like it was working.
//
// ONE TICKET TYPE, TWO RADII - NOT TWO TYPES. 1.21.5 split ticket bookkeeping into a loading
// tracker and a simulation tracker, and TicketType.TicketUse now says which of them a type feeds.
// That makes "load but do not simulate" declarable, so registering a LOADING-only type for the
// inert phase looks like the intended way to express WARMING. It is not used here, deliberately.
//
// A LOADING-only ticket and a radius-0 LOADING_AND_SIMULATION ticket produce the same thing - a
// chunk at level 33, which ChunkLevel.fullStatus calls FULL and which therefore ticks nothing
// either way - so the two phases would gain no behavioural difference from the split. What they
// would lose is the atomic promotion. With one type, the removal and the addition below are the
// same type at different levels, and getTicketLevelAt recomputes the minimum over the chunk's
// ticket list in one pass; with two types the inert ticket would have to be dropped from the
// loading tracker while the active one entered both trackers, which is two trackers converging on
// a state rather than one list being re-minimised. The single-type version is the one whose
// one-tick guarantee can be reasoned about, so it stays until there is a reason it cannot.
//
// TICKET LEVELS PROPAGATE, which shapes the whole edge of a region. ChunkTracker spreads a level
// to all eight neighbours at level+1 and outward from there; that is how vanilla turns a single
// PLAYER ticket into a full simulation-distance disc. Both the loading and the simulation tracker
// are ChunkTrackers, so both still propagate. So a member at level 31 unavoidably leaves:
//
//     member           31  entity ticking
//     one chunk out    32  BLOCK_TICKING - block entities there DO tick
//     two chunks out   33  loaded, inert
//     beyond           34+ not loaded
//
// There is no opting out. Propagation takes the minimum of what reaches a chunk, so no ticket we
// add can push a neighbour's level back up. Every region block-ticks a one-chunk border, and the
// consequence players actually meet is this: UNLINKING A CHUNK THAT STILL BORDERS THE REGION DOES
// NOT STOP IT TICKING. It reads exactly like the mod ignoring the edit, so RegionEditor says so.
//
// AND IT REACHES INTO OTHER REGIONS, which is why regions do not wake on player proximity alone.
// Propagation does not stop at a region boundary: if an active region's bleed lands on a dormant
// region's members, those members tick while the rest of their own region stays frozen - this
// mod's promise broken inside a region someone linked specifically to stop that. A player can
// never cause it, because their own disc reaches simulationDistance + 2 and a region wakes at
// simulationDistance + PRELOAD_MARGIN, which is further; a neighbouring region can, because
// nothing was measuring it. So wantedRegions closes the wake set under "within two chunks of
// something already awake", and regions that near each other rise and sleep as one group. See
// testing/neighbour-pass.ps1.
//
// Dropping to radius 1 would buy a clean inert border - member 32, border 33 - at the cost of
// members never entity ticking. Scheduled block ticks would survive that, but every contraption in
// motion is an entity, so Create's moving machines would freeze: the headline case. A border that
// ticks is the cheaper compromise.
//
// WHAT "ALL AT ONCE" IS AND IS NOT. Within a tick, ServerLevel runs scheduled block ticks BEFORE
// the chunk source updates ticket levels, and block entities and entities after it. So on the tick
// a region is promoted, its block entities and entities begin and its scheduled block ticks begin
// one tick later; random ticks and spawning wait on a per-chunk future and may also be a tick
// behind. Those offsets are a property of the tick itself and apply to every member equally, so
// nothing inside a region is ever out of step with anything else inside it - which is the promise.
//
// THE ONE GENUINE HOLE is not the promotion but WARMING, and only while a player stands inside the
// region. A region can never be DORMANT underneath someone - anyPlayerNear measures zero - so the
// only question is how one comes to be WARMING under them. Three ways in, and walking is not one:
//
//   - Logging in inside it, or teleporting in. Their PLAYER ticket is already there when the region
//     first evaluates, and tickets take the minimum, so members near them tick while the far ones
//     are still inert.
//   - Editing it. RegionEditor calls forget() first, which releases the tickets outright, so the
//     region re-warms with the player standing in it. This is the routine one: it happens every
//     time a live region is extended.
//
// Walking in cannot do it, which is what PRELOAD_MARGIN buys: a region wakes simulationDistance +
// margin chunks out and finishes warming long before a player's own tickets reach a member.
//
// The edit case costs exactly one tick. MinecraftServer.tickChildren ticks the levels, THEN handles
// packets - so the click's forget() and the fresh inert tickets from the following
// ServerTickEvent.Post are both queued for the same runAllUpdates and net to level 33. Members
// outside the player's own range sit inert for that one tick, allPresent passes immediately since
// they are still loaded, and they promote back together. Treating an edit as an atomic restart of
// the whole region is the intent; one tick is what it costs.
public class RegionActivator {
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

    // A region stuck in WARMING this long has something wrong with it, not something slow.
    private static final int STUCK_WARNING_TICKS = 600;

    private static final class Held {
        private State state = State.DORMANT;
        private int ticks;
        private boolean warned;

        private void enter(State next) {
            this.state = next;
            this.ticks = 0;
            this.warned = false;
        }
    }

    // Split by dimension, NOT one flat map keyed by region id.
    //
    // Region ids are unique across levels, so one map looks like it would do - but RegionStore is
    // per-level SavedData and tick() runs once per level per tick. A flat map cannot tell "this
    // region was deleted" from "this region belongs to a level I am not looking at", so the
    // housekeeping pass below would drop every other dimension's state on every tick. A region
    // would then restart from DORMANT each tick, re-acquire its inert tickets, and never survive
    // long enough in WARMING to be promoted: loaded forever, ticking never. That is the trap the
    // class comment warns about, reached by way of a map key rather than a wrong distance.
    private final Map<ResourceKey<Level>, Map<UUID, Held>> states = new HashMap<>();

    public void tick(ServerLevel level) {
        RegionStore store = RegionStore.get(level);
        Map<UUID, Held> levelStates = statesFor(level);

        // Switched off: let go of everything and stop. releaseAll reads each region's recorded
        // state to know which distance to release, so it has to run while that state is still
        // here - and it clears up after itself, which makes every later tick a cheap no-op until
        // the switch goes back.
        if (!Config.REGIONS_ENABLED.get()) {
            if (!levelStates.isEmpty()) {
                releaseAll(level);
            }
            return;
        }

        int margin = playerReach(level) + Config.PRELOAD_MARGIN.get();
        Set<UUID> awake = wantedRegions(level, store, margin);

        for (ChunkRegion region : store.regions()) {
            Held held = levelStates.computeIfAbsent(region.id(), id -> new Held());
            held.ticks++;
            boolean wanted = awake.contains(region.id());

            switch (held.state) {
                case DORMANT -> {
                    if (wanted) {
                        applyTickets(level, region, INERT, true);
                        held.enter(State.WARMING);
                    }
                }
                case WARMING -> {
                    if (!wanted) {
                        applyTickets(level, region, INERT, false);
                        held.enter(State.DORMANT);
                    } else if (allPresent(level, region)) {
                        // THE ATOMIC PROMOTION. Three vanilla facts make this land on one tick for
                        // the whole region, and all three have to hold - breaking any one of them
                        // reintroduces a per-chunk stagger that would be very hard to see:
                        //
                        // 1. Nothing is applied until the next DistanceManager.runAllUpdates. Both
                        //    calls below only queue work, so the removal's higher level is
                        //    superseded by the addition's lower one before anything reads it. The
                        //    chunk goes 33 -> 31 in one step and never shows an intermediate.
                        // 2. runAllUpdates resolves the whole queue in one synchronous pass -
                        //    simulationChunkTracker.runAllUpdates() first, then
                        //    loadingChunkTracker.runDistanceUpdates(Integer.MAX_VALUE), an
                        //    unbounded budget. Every member's level flips inside that one call,
                        //    and ServerChunkCache.tick runs it before it ticks anything. (These
                        //    two were tickingTicketsTracker and ticketTracker before 1.21.5; the
                        //    split is the same, and so is the ordering this depends on.)
                        // 3. What gates a chunk's contents is only that level. Block entity
                        //    tickers and tick containers are registered when a chunk reaches FULL
                        //    (ChunkStatusTasks), which is during WARMING - so by now every member
                        //    is already registered and waiting, and the sole remaining gate is
                        //    ServerLevel.shouldTickBlocksAt, a synchronous read of the tracker
                        //    from 2. No per-chunk future stands between a member and its first
                        //    tick.
                        //
                        // Hence: do not split these two calls across ticks, and do not move this to
                        // ServerTickEvent.Pre expecting it to be equivalent - Post guarantees no
                        // level has ticked between the queueing and the apply.
                        applyTickets(level, region, INERT, false);
                        applyTickets(level, region, TICKING, true);
                        held.enter(State.ACTIVE);
                    } else if (!held.warned && held.ticks > STUCK_WARNING_TICKS) {
                        // Worth saying out loud, because the symptom is silence. A region that
                        // never leaves WARMING is loaded and inert, which from inside the game is
                        // indistinguishable from not being loaded at all: no machine runs, and
                        // nothing complains.
                        held.warned = true;
                        ModInfo.LOGGER.warn(
                                "Region {} in {} has waited {} ticks to start: {} of {} chunks never arrived."
                                        + " Its chunks are loaded but ticking nothing.",
                                region.id(), level.dimension().location(), held.ticks,
                                missingCount(level, region), region.size());
                    }
                }
                case ACTIVE -> {
                    if (!wanted) {
                        applyTickets(level, region, TICKING, false);
                        held.enter(State.DORMANT);
                    }
                }
            }
        }

        // Housekeeping for regions that vanished without going through RegionEditor, which releases
        // their tickets first. Only this level's own entries are eligible: an id missing from this
        // store says nothing about a region in another dimension.
        levelStates.keySet().removeIf(id -> store.byId(id) == null);
    }

    // Releases everything this activator is holding. Called on shutdown so a reload starts from a
    // clean slate rather than inheriting stale state.
    public void releaseAll(ServerLevel level) {
        RegionStore store = RegionStore.get(level);
        Map<UUID, Held> levelStates = statesFor(level);
        for (Map.Entry<UUID, Held> entry : levelStates.entrySet()) {
            ChunkRegion region = store.byId(entry.getKey());
            if (region == null) {
                continue;
            }
            switch (entry.getValue().state) {
                case WARMING -> applyTickets(level, region, INERT, false);
                case ACTIVE -> applyTickets(level, region, TICKING, false);
                case DORMANT -> {
                }
            }
        }
        // Only this level's entries: shutdown calls this once per level, and clearing the lot on
        // the first call would leave every other dimension holding its tickets.
        levelStates.clear();
    }

    // Called when a region's membership changes while it is held, so tickets follow the new shape
    // instead of pinning chunks that are no longer members.
    public void forget(ServerLevel level, ChunkRegion region) {
        Held held = statesFor(level).remove(region.id());
        if (held == null) {
            return;
        }
        if (held.state == State.WARMING) {
            applyTickets(level, region, INERT, false);
        } else if (held.state == State.ACTIVE) {
            applyTickets(level, region, TICKING, false);
        }
    }

    // For the admin panel. A region with no entry has never been evaluated on this level, which is
    // indistinguishable from dormant - no tickets either way.
    public String stateName(ServerLevel level, ChunkRegion region) {
        Held held = statesFor(level).get(region.id());
        return held == null ? State.DORMANT.name() : held.state.name();
    }

    private Map<UUID, Held> statesFor(ServerLevel level) {
        return states.computeIfAbsent(level.dimension(), key -> new HashMap<>());
    }

    // The 1.21.5 call takes no value argument, where addRegionTicket used to take the ChunkPos
    // twice - once as the position and once as the ticket's own value. Nothing is lost: tickets
    // are now held in a map keyed by chunk, and within a chunk two tickets are the same ticket
    // when their type and level match (TicketStorage.isTicketSameTypeAndLevel). The value existed
    // to tell one region ticket from another on the same chunk, and the per-chunk list does that
    // now. The comparator that came with it is gone for the same reason.
    //
    // Which also means removal is by VALUE, not by identity: removeTicketWithRadius builds a
    // throwaway Ticket with the same type and radius and removes whatever matches it. So the
    // radius passed here has to be the one the ticket was added with, which is why the state
    // machine records WARMING and ACTIVE separately rather than inferring the radius.
    // NO REGISTRY, NO LOADER SEAM, because before 1.21.5 a TicketType is not a registry object.
    // It is created with a name and a comparator and compared by identity, so both loader modules
    // had nothing to register and Services.REGION_TICKET had nothing to carry - the seam is gone
    // from this branch rather than bound twice to the same vanilla call.
    //
    // THE COMPARATOR IS PART OF THE OLD CONTRACT. A ticket carries a VALUE here, and the type
    // needs to be able to order two values to deduplicate them; from 1.21.5 the value went away
    // and with it the comparator. Ordering by the packed long is the same total order vanilla
    // uses for its own chunk-valued types.
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create(ModInfo.MODID + ":region", Comparator.comparingLong(ChunkPos::toLong));

    private void applyTickets(ServerLevel level, ChunkRegion region, int radius, boolean add) {
        ServerChunkCache source = level.getChunkSource();
        for (ChunkPos pos : region.chunks()) {
            if (add) {
                source.addRegionTicket(TICKET, pos, radius, pos);
            } else {
                source.removeRegionTicket(TICKET, pos, radius, pos);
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

    // Only for the stuck-region warning, so the message can say how far off it is. The hot path
    // uses allPresent, which stops at the first absent chunk.
    private int missingCount(ServerLevel level, ChunkRegion region) {
        ServerChunkCache source = level.getChunkSource();
        int missing = 0;
        for (ChunkPos pos : region.chunks()) {
            if (source.getChunkNow(pos.x, pos.z) == null) {
                missing++;
            }
        }
        return missing;
    }

    // How far out a player makes chunks tick on their own - the thing PRELOAD_MARGIN is measured
    // from, because the race it prevents is a member starting to tick from the player's own ticket
    // while the rest of the region is still inert.
    //
    // The SMALLER of the two distances, not the simulation distance alone. Simulation distance
    // only feeds tickingTicketsTracker, which decides what ticks among the chunks that exist;
    // loading is driven separately by view distance. A chunk past view distance is never loaded,
    // so simulation distance cannot tick it, and the real reach is whichever runs out first.
    //
    // They are usually equal and this made no difference for a long time. Set simulation distance
    // above view distance - which a test here did - and taking simulation distance alone inflates
    // the margin by the gap, so regions stay awake chunks beyond anywhere a player could have
    // woken them, looking stuck.
    private int playerReach(ServerLevel level) {
        PlayerList players = level.getServer().getPlayerList();
        return Math.min(players.getViewDistance(), players.getSimulationDistance());
    }

    // How far an ACTIVE member drags its surroundings up with it, and the reason a region cannot be
    // woken on player proximity alone.
    //
    // A member sits at level 31. ChunkTracker spreads a level to all eight neighbours at level+1
    // and outward from there, so one chunk out is 32 (BLOCK_TICKING - block entities there DO tick)
    // and two out is 33 (loaded, inert). Three out is 34, which is not loaded at all. Hence 2.
    private static final int BLEED = 2;

    // Which regions should be held up this tick.
    //
    // WHY THIS IS NOT JUST anyPlayerNear PER REGION. It used to be, and that left a region able to
    // half-wake its neighbour. Propagation does not stop at a region boundary: an ACTIVE region's
    // members drag everything within BLEED chunks up with them, and if what they land on happens to
    // be another region's members, those members tick while the rest of their own region stays
    // frozen. The margin was sized so a PLAYER could never do this - a player's own disc reaches
    // simulationDistance + 2, and the margin is simulationDistance + PRELOAD_MARGIN, which is
    // further - so proximity to a player was a complete answer for players and no answer at all for
    // regions.
    //
    // That is this mod's own promise broken inside a region a player linked specifically to stop it:
    // a sequencer in the dragged-up chunk keeps counting while the thing it drives sits still.
    //
    // THE ONLY AVAILABLE REPAIR IS TO WAKE THE NEIGHBOUR. Propagation takes the minimum of what
    // reaches a chunk, so no ticket this mod adds can push a member's level back UP - a dragged-up
    // chunk cannot be made inert again while its neighbour is active. The split can only be closed
    // from the other side, by bringing the rest of that region up to meet it.
    //
    // So: start from the regions a player wants, then close the set under "within BLEED chunks of
    // something already in it". Closure rather than a single pass because the region we just woke
    // now bleeds into ITS neighbours, and stopping after one step would simply move the split one
    // region along.
    //
    // CHAINS WAKE TOGETHER, which is the cost. Regions strung within BLEED chunks of each other
    // form one group that rises and sleeps as a unit, so a line of them laid end to end is woken by
    // a player near any one of them. That is the honest reading of what they are - one tick
    // neighbourhood - but it does mean a player can hold more chunks up than the region they walked
    // past. Leave a three chunk gap between regions meant to sleep independently.
    private Set<UUID> wantedRegions(ServerLevel level, RegionStore store, int margin) {
        Set<UUID> wanted = new HashSet<>();
        Deque<ChunkRegion> pending = new ArrayDeque<>();
        for (ChunkRegion region : store.regions()) {
            if (anyPlayerNear(level, region, margin) && wanted.add(region.id())) {
                pending.add(region);
            }
        }
        // One region cannot bleed into anything, and that is the overwhelmingly common case. Skip
        // the box probing entirely rather than walk it to discover there is nobody to find.
        if (wanted.isEmpty() || store.regions().size() < 2) {
            return wanted;
        }
        while (!pending.isEmpty()) {
            ChunkRegion region = pending.removeFirst();
            for (ChunkPos pos : region.chunks()) {
                for (int dx = -BLEED; dx <= BLEED; dx++) {
                    for (int dz = -BLEED; dz <= BLEED; dz++) {
                        UUID id = store.regionIdAt(ChunkPos.asLong(pos.x + dx, pos.z + dz));
                        // Its own members land here constantly - every region is within BLEED of
                        // itself - and wanted.add returns false for those, so they cost a set
                        // lookup and nothing else.
                        if (id != null && wanted.add(id)) {
                            ChunkRegion other = store.byId(id);
                            if (other != null) {
                                pending.add(other);
                            }
                        }
                    }
                }
            }
        }
        return wanted;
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
