package com.chunkconnector.region;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.annotation.Nullable;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;

// Every region in one dimension, persisted with that dimension's save data.
//
// Being per-level is doing real work here: SavedData is stored per dimension, so a region
// STRUCTURALLY cannot span dimensions. There is no validation to write and no rule to enforce -
// the storage shape makes the invalid state unrepresentable.
public class RegionStore extends SavedData {
    private static final String DATA_NAME = "chunkconnector_regions";

    private final Map<UUID, ChunkRegion> regions = new HashMap<>();
    // Chunk -> owning region. Derived from `regions`, never persisted - rebuilt on load so the two
    // can never disagree after a restart.
    private final Map<Long, UUID> byChunk = new HashMap<>();

    public static RegionStore get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(RegionStore::new, RegionStore::load), DATA_NAME);
    }

    // A read-only VIEW, not a copy. RegionActivator walks this once per level per tick, so the
    // copy was an allocation twenty times a second per dimension for a collection nobody mutates
    // while reading. Both mutating callers - AdminService.delete and RegionEditor.unlink - do
    // their removal outside any iteration of this.
    public Collection<ChunkRegion> regions() {
        return Collections.unmodifiableCollection(regions.values());
    }

    @Nullable
    public ChunkRegion regionAt(ChunkPos pos) {
        UUID id = byChunk.get(pos.toLong());
        return id == null ? null : regions.get(id);
    }

    // The same question asked without building a ChunkPos to ask it with. RegionActivator probes a
    // 5x5 box around every member of every woken region, once per level per tick, and the ChunkPos
    // that probe would allocate is dead the instant the lookup returns. ChunkPos.asLong is static,
    // so the caller can key straight into the index.
    //
    // Returns the id rather than the region because the caller only wants to know WHICH region, and
    // resolving that id back to an object is a second map lookup it does not need.
    @Nullable
    public UUID regionIdAt(long chunkKey) {
        return byChunk.get(chunkKey);
    }

    @Nullable
    public ChunkRegion byId(UUID id) {
        return regions.get(id);
    }

    public void addRegion(ChunkRegion region) {
        regions.put(region.id(), region);
        for (ChunkPos pos : region.chunks()) {
            byChunk.put(pos.toLong(), region.id());
        }
        setDirty();
    }

    public void removeRegion(ChunkRegion region) {
        regions.remove(region.id());
        byChunk.entrySet().removeIf(entry -> entry.getValue().equals(region.id()));
        setDirty();
    }

    // Re-points the chunk index at this region's current contents. Call after any mutation; the
    // index is derived state and this is the only thing keeping it honest.
    public void reindex(ChunkRegion region) {
        byChunk.entrySet().removeIf(entry -> entry.getValue().equals(region.id()));
        for (ChunkPos pos : region.chunks()) {
            byChunk.put(pos.toLong(), region.id());
        }
        setDirty();
    }

    // Applies a removal that may have disconnected the region, splitting it if so.
    //
    // Returns the regions that now exist in its place: empty if the region is gone entirely, one
    // if it stayed connected, several if it split. See ChunkRegion#connectedComponents for why
    // splitting is preferred over refusing the removal.
    public List<ChunkRegion> removeChunkAndSplit(ChunkRegion region, ChunkPos pos) {
        region.remove(pos);

        if (region.isEmpty()) {
            removeRegion(region);
            return List.of();
        }

        List<Set<ChunkPos>> components = region.connectedComponents();
        if (components.size() == 1) {
            reindex(region);
            return List.of(region);
        }

        // Disconnected. The original region keeps the first component so its id and ownership
        // survive; the rest become new regions under the same owner.
        removeRegion(region);
        List<ChunkRegion> result = new ArrayList<>();
        boolean first = true;
        for (Set<ChunkPos> component : components) {
            ChunkRegion piece = first
                    ? new ChunkRegion(region.id(), region.owner())
                    : new ChunkRegion(UUID.randomUUID(), region.owner());
            first = false;
            for (ChunkPos chunk : component) {
                piece.add(chunk);
            }
            addRegion(piece);
            result.add(piece);
        }
        return result;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (ChunkRegion region : regions.values()) {
            list.add(region.save());
        }
        tag.put("Regions", list);
        return tag;
    }

    public static RegionStore load(CompoundTag tag, HolderLookup.Provider registries) {
        RegionStore store = new RegionStore();
        ListTag list = tag.getList("Regions", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            ChunkRegion region = ChunkRegion.load(list.getCompound(i));
            // Discard rather than trust: an empty region is meaningless and would otherwise sit in
            // the index forever. Validating on load is cheaper than defending against it everywhere.
            if (region.isEmpty()) {
                continue;
            }
            store.regions.put(region.id(), region);
            for (ChunkPos pos : region.chunks()) {
                store.byChunk.put(pos.toLong(), region.id());
            }
        }
        return store;
    }
}
