package com.chunkconnector.client;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.annotation.Nullable;

import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;

import com.chunkconnector.network.RegionSyncPayload;

// The client's picture of the regions in its current dimension. Replaced wholesale on every sync
// rather than patched, so it cannot drift out of step with the server's view.
public final class ClientRegionCache {
    private static final List<Entry> REGIONS = new ArrayList<>();
    private static final Map<Long, Entry> BY_CHUNK = new HashMap<>();

    // Server config, so it arrives with the sync rather than being guessed at. Zero until the first
    // one lands, which the readout treats as "not known yet" rather than printing n/0.
    private static int maxRegionSize;

    // chunks is kept for iteration and members for lookup: the highlight walks every chunk and
    // asks about each of its four neighbours, so a membership test runs four times per chunk per
    // frame and wants to be a hash lookup rather than a list scan.
    public record Entry(UUID id, String ownerName, boolean mine, List<ChunkPos> chunks,
                        Set<Long> members, int colour) {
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
            Set<Long> members = new HashSet<>(raw.chunks().length * 2);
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
