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

import com.mojang.serialization.Codec;

import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import com.chunkconnector.ModInfo;
import com.chunkconnector.platform.Services;

// Every region in one dimension, persisted with that dimension's save data.
//
// Being per-level is doing real work here: SavedData is stored per dimension, so a region
// STRUCTURALLY cannot span dimensions. There is no validation to write and no rule to enforce -
// the storage shape makes the invalid state unrepresentable.
public class RegionStore extends SavedData {
    private final Map<UUID, ChunkRegion> regions = new HashMap<>();
    // Chunk -> owning region. Derived from `regions`, never persisted - rebuilt on load so the two
    // can never disagree after a restart.
    private final Map<Long, UUID> byChunk = new HashMap<>();

    // 1.21.5 replaced SavedData's save/load pair with a SavedDataType: an id, a constructor for
    // when there is nothing on disk, and a Codec. The abstract `save(CompoundTag, Provider)` that
    // used to be overridden below is simply gone, which is why this is a rewrite rather than an
    // adjustment - there is no NBT hook left to adapt.
    //
    // 26.1 CHANGED THE ID FROM A STRING TO AN Identifier, WHICH MOVES THE FILE.
    //
    // SavedDataStorage resolves it as `id.withSuffix(".dat").resolveAgainst(<world>/data)`, and
    // Identifier.resolveAgainst is `root.resolve(namespace, path)` - so the id is now a DIRECTORY
    // plus a file name, not a file name. Vanilla moved with it: chunk_tickets.dat is now
    // data/minecraft/chunk_tickets.dat.
    //
    // So "chunkconnector_regions" becomes chunkconnector:regions -> data/chunkconnector/regions.dat.
    // The old hand-written prefix existed only because the id used to share one flat directory with
    // every other mod; the namespace does that job now, and keeping the prefix would mean
    // data/chunkconnector/chunkconnector_regions.dat.
    //
    // The alternative - Identifier.withDefaultNamespace("chunkconnector_regions") - would keep the
    // file name but put it in data/minecraft/, squatting in vanilla's namespace. Rejected.
    //
    // NOTHING MIGRATES THE OLD FILE. SavedDataStorage.readSavedData has no legacy fallback path, so
    // a save written by 1.21.11 loads here with no regions. That is not a regression this branch
    // can fix: a 1.21.11 world cannot be opened by 26.1 at all without vanilla's own world
    // upgrade, and vanilla relocated its own saved data in the same release.
    //
    // DECODING GOES THROUGH addRegion RATHER THAN POPULATING THE MAPS. The chunk index is derived
    // state and addRegion is the one place that keeps it in step; a codec that filled `regions`
    // directly would load a world whose index was empty, so regionAt would return null for every
    // chunk and every region would look unowned. The old load() built both maps by hand and had
    // to be read alongside addRegion to check they agreed.
    public static final Codec<RegionStore> CODEC = ChunkRegion.CODEC.listOf()
            .optionalFieldOf("Regions", List.of())
            .xmap(RegionStore::fromList, RegionStore::toList)
            .codec();

    // NOT a static initialiser. The datafix type comes from the loader module (see
    // Services.SAVED_DATA_FIX_TYPE), and a static field would capture it before the module has
    // had a chance to bind. Built on first use instead, which is inside a server tick.
    private static SavedDataType<RegionStore> type;

    private static SavedDataType<RegionStore> type() {
        if (type == null) {
            type = new SavedDataType<>(
                    Identifier.fromNamespaceAndPath(ModInfo.MODID, "regions"),
                    RegionStore::new, CODEC, Services.SAVED_DATA_FIX_TYPE.get());
        }
        return type;
    }

    private static RegionStore fromList(List<ChunkRegion> loaded) {
        RegionStore store = new RegionStore();
        for (ChunkRegion region : loaded) {
            // Discard rather than trust: an empty region is meaningless and would otherwise sit in
            // the index forever. Validating on load is cheaper than defending against it everywhere.
            if (region.isEmpty()) {
                continue;
            }
            store.addRegion(region);
        }
        // addRegion calls setDirty, which is wrong for a store that was just read off disk: it
        // would rewrite the file on the next save for no reason. Decoding is not a mutation.
        store.setDirty(false);
        return store;
    }

    private List<ChunkRegion> toList() {
        return List.copyOf(regions.values());
    }

    public static RegionStore get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(type());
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
        UUID id = byChunk.get(pos.pack());
        return id == null ? null : regions.get(id);
    }

    // The same question asked without building a ChunkPos to ask it with. RegionActivator probes a
    // 5x5 box around every member of every woken region, once per level per tick, and the ChunkPos
    // that probe would allocate is dead the instant the lookup returns. ChunkPos.pack is static,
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
            byChunk.put(pos.pack(), region.id());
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
            byChunk.put(pos.pack(), region.id());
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

}
