package com.chunkconnector.client;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import javax.annotation.Nullable;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;

import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;

import com.chunkconnector.network.RegionSyncPayload;

// The client's picture of the regions in its current dimension. Replaced wholesale on every sync
// rather than patched, so it cannot drift out of step with the server's view.
//
// READ FROM THE RENDER THREAD, AND ONE OF ITS WRITERS IS NOT ON THE RENDER THREAD. That is not a
// theoretical distinction - it crashed the client.
//
// accept() is fine, and it is worth saying why so nobody "fixes" it later. All three loaders hand
// a payload over on the main thread: NeoForge and Forge through context.enqueueWork, and Fabric
// because its payload handlers are documented as running there ("This is called on the render
// thread", ClientPlayNetworking). ClientAdminData relies on exactly that when it calls setScreen.
//
// clear() is the one that is not, and the loaders disagree about it. NeoForge and Forge fire
// ClientPlayerNetworkEvent.LoggingOut from Minecraft.disconnect(), on the main thread. Fabric's
// ClientPlayConnectionEvents.DISCONNECT carries no such guarantee and is invoked from
// ClientPlayNetworkAddon when the connection drops - off the netty thread. So a server shutting
// down while the player stood in a region with the linker out wiped this cache in the middle of
// the render thread's iteration of it, and the client died with a ConcurrentModificationException
// inside RegionHighlightRenderer. On Fabric only, from a bug that was this class's alone.
//
// "Replaced wholesale" is now literally true rather than nearly true. It used to mean clear() and
// refill THE SAME ArrayList, which is a window during which the list holds neither the old
// contents nor the new ones - and the renderer may be holding an iterator over it. Now every
// update builds new collections and swaps a single reference. A reader takes one look at that
// reference and then owns an immutable snapshot that nothing will touch: it sees all of the old
// state or all of the new, never the gap between them, and no interleaving can produce a third
// answer.
//
// Written to be correct whatever thread a loader chooses, rather than correct as long as every
// loader keeps choosing the main one. The crash was a loader differing about that, and nothing
// here should have to be revisited when the next one does.
//
// This is also why the two collections live in one record rather than in two volatile fields.
// Swapping them one after the other would leave a window where the region list is new and the
// chunk index is still old - harmless-looking, and exactly the kind of inconsistency that shows
// up once a month as a highlight drawn in the wrong place.
public final class ClientRegionCache {

    private record Snapshot(List<Entry> regions, Long2ObjectMap<Entry> byChunk, int maxRegionSize) {
    }

    private static final Snapshot EMPTY =
            new Snapshot(List.of(), Long2ObjectMaps.emptyMap(), 0);

    private static volatile Snapshot current = EMPTY;

    // chunks is kept for iteration and members for lookup: the highlight walks every chunk and
    // asks about each of its four neighbours, so a membership test runs four times per chunk per
    // frame and wants to be a hash lookup rather than a list scan.
    // LongSet rather than Set<Long>: contains() is the single most-called method in the mod's
    // client half. The highlight asks it four times per chunk to find the perimeter and twice
    // more per drawn side to decide whether a corner turns, every frame. Through Set<Long> each
    // of those boxed a long first.
    public record Entry(UUID id, String ownerName, boolean mine, List<ChunkPos> chunks,
                        LongSet members, int colour) {
        public boolean contains(int chunkX, int chunkZ) {
            return members.contains(ChunkPos.asLong(chunkX, chunkZ));
        }
    }

    // A primitive-keyed map, because the chunk map overlay looks a chunk up once per cell per
    // frame - 4225 of them at radius 32. A Map<Long, Entry> boxes the key on every one of those,
    // which is a quarter of a million throwaway Longs a second for nothing. fastutil ships with
    // Minecraft and is what the game itself uses for exactly this.
    public static void accept(RegionSyncPayload payload) {
        List<Entry> regions = new ArrayList<>(payload.regions().size());
        Long2ObjectOpenHashMap<Entry> byChunk = new Long2ObjectOpenHashMap<>();
        for (RegionSyncPayload.Entry raw : payload.regions()) {
            List<ChunkPos> chunks = new ArrayList<>(raw.chunks().length);
            LongSet members = new LongOpenHashSet(raw.chunks().length);
            for (long packed : raw.chunks()) {
                chunks.add(new ChunkPos(packed));
                members.add(packed);
            }
            Entry entry = new Entry(raw.id(), raw.ownerName(), raw.ownedByViewer(),
                    List.copyOf(chunks), members, colourFor(raw.id()));
            regions.add(entry);
            for (long packed : raw.chunks()) {
                byChunk.put(packed, entry);
            }
        }
        // The one write. Everything above is local until this line, so no reader can see a
        // half-built picture no matter which thread this is running on.
        current = new Snapshot(List.copyOf(regions), byChunk, payload.maxRegionSize());
    }

    // The caller gets an immutable snapshot, not a view. Iterating it is safe while a sync
    // lands: the list it is walking is no longer the one the cache will answer with, and nothing
    // mutates it. A frame drawn across an update shows the state from when it started, which is
    // the correct answer to "what did the client know when this frame began".
    public static List<Entry> regions() {
        return current.regions();
    }

    @Nullable
    public static Entry at(ChunkPos pos) {
        return current.byChunk().get(pos.toLong());
    }

    // By coordinate, for the highlight renderer. It asks about a neighbouring chunk up to four
    // times per member chunk per frame, and the ChunkPos it had to build first existed only to be
    // unpacked again on the next line.
    @Nullable
    public static Entry at(int chunkX, int chunkZ) {
        return current.byChunk().get(ChunkPos.asLong(chunkX, chunkZ));
    }

    // Leaving a world has to wipe this, or the next world joined would be drawn with the previous
    // one's regions until its first sync arrives.
    public static void clear() {
        current = EMPTY;
    }

    public static int maxRegionSize() {
        return current.maxRegionSize();
    }

    // A stable colour per region, derived from its id so it survives relogs and never shuffles
    // while you are looking at it. Distinct colours are load-bearing rather than decorative: a
    // region that splits becomes two colours, which is how a player finds out that a machine
    // spanning the split just stopped being coherent.
    //
    // EVERY region is drawn at full strength, including other people's. They used to be
    // desaturated on the grounds that they are context rather than something you can act on, and
    // on a shared server that reasoning fails twice. A washed-out region reads as disabled rather
    // than as somebody else's - the one thing a boundary must never say by accident. And it is
    // worst exactly where it matters most: when two regions meet, telling them apart is the whole
    // job, and draining one of colour is the opposite of helping.
    //
    // Ownership is said in words, by the readout under the crosshair, where it does not have to
    // compete with hue for the same channel.
    private static int colourFor(UUID id) {
        float hue = ((id.hashCode() & 0x7FFFFFFF) % 360) / 360.0F;
        return Mth.hsvToRgb(hue, 0.85F, 1.0F);
    }

    private ClientRegionCache() {
    }
}
