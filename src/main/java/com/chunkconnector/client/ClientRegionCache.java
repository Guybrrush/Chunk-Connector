package com.chunkconnector.client;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import javax.annotation.Nullable;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;

import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;

import com.chunkconnector.network.RegionSyncPayload;

// The client's picture of the regions in its current dimension. Replaced wholesale on every sync
// rather than patched, so it cannot drift out of step with the server's view.
public final class ClientRegionCache {
    private static final List<Entry> REGIONS = new ArrayList<>();

    // A primitive-keyed map, because the chunk map overlay looks a chunk up once per cell per
    // frame - 4225 of them at radius 32. A Map<Long, Entry> boxes the key on every one of those,
    // which is a quarter of a million throwaway Longs a second for nothing. fastutil ships with
    // Minecraft and is what the game itself uses for exactly this.
    private static final Long2ObjectOpenHashMap<Entry> BY_CHUNK = new Long2ObjectOpenHashMap<>();

    // Server config, so it arrives with the sync rather than being guessed at. Zero until the first
    // one lands, which the readout treats as "not known yet" rather than printing n/0.
    private static int maxRegionSize;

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

    public static void accept(RegionSyncPayload payload) {
        REGIONS.clear();
        BY_CHUNK.clear();
        maxRegionSize = payload.maxRegionSize();
        for (RegionSyncPayload.Entry raw : payload.regions()) {
            List<ChunkPos> chunks = new ArrayList<>(raw.chunks().length);
            LongSet members = new LongOpenHashSet(raw.chunks().length);
            for (long packed : raw.chunks()) {
                chunks.add(new ChunkPos(packed));
                members.add(packed);
            }
            Entry entry = new Entry(raw.id(), raw.ownerName(), raw.ownedByViewer(), chunks, members,
                    colourFor(raw.id(), raw.ownedByViewer()));
            REGIONS.add(entry);
            for (long packed : raw.chunks()) {
                BY_CHUNK.put(packed, entry);
            }
        }
    }

    public static List<Entry> regions() {
        return REGIONS;
    }

    @Nullable
    public static Entry at(ChunkPos pos) {
        return BY_CHUNK.get(pos.toLong());
    }

    // By coordinate, for the highlight renderer. It asks about a neighbouring chunk up to four
    // times per member chunk per frame, and the ChunkPos it had to build first existed only to be
    // unpacked again on the next line.
    @Nullable
    public static Entry at(int chunkX, int chunkZ) {
        return BY_CHUNK.get(ChunkPos.asLong(chunkX, chunkZ));
    }

    // Leaving a world has to wipe this, or the next world joined would be drawn with the previous
    // one's regions until its first sync arrives.
    public static void clear() {
        REGIONS.clear();
        BY_CHUNK.clear();
        maxRegionSize = 0;
    }

    public static int maxRegionSize() {
        return maxRegionSize;
    }

    // A stable colour per region, derived from its id so it survives relogs and never shuffles
    // while you are looking at it. Distinct colours are load-bearing rather than decorative: a
    // region that splits becomes two colours, which is how a player finds out that a machine
    // spanning the split just stopped being coherent.
    //
    // Other players' regions are deliberately desaturated. They are context, not something you can
    // act on - only your own regions connect to what you place.
    private static int colourFor(UUID id, boolean mine) {
        float hue = ((id.hashCode() & 0x7FFFFFFF) % 360) / 360.0F;
        return mine ? Mth.hsvToRgb(hue, 0.85F, 1.0F) : Mth.hsvToRgb(hue, 0.2F, 0.65F);
    }

    private ClientRegionCache() {
    }
}
