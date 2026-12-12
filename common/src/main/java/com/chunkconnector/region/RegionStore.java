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

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;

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
    // The id string is the same "chunkconnector_regions" that was passed to computeIfAbsent
    // before, and it is the file name under <world>/data, so it is load-bearing for existing
    // saves.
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

    // THE NAME IS AN ARGUMENT ON THIS LINE, not a field of a type object. 1.21.5 introduced
    // SavedDataType, which bundles the name, the constructor, the codec and the datafix type
    // together; here all four are handed over separately and the name is simply a string passed
    // to computeIfAbsent. It is the file name under <world>/data either way, so it is unchanged.
    //
    // Services.SAVED_DATA_FIX_TYPE OUTLIVES THE API THAT PROMPTED IT. The datafix type moved from
    // SavedDataType to SavedData.Factory's third component, and it is still the one part of this
    // that the two loaders disagree about - so the seam carries it here exactly as it did above.
    private static final String DATA_NAME = "chunkconnector_regions";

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
        return level.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(RegionStore::new, RegionStore::load,
                        Services.SAVED_DATA_FIX_TYPE.get()),
                DATA_NAME);
    }

    // THREE ARGUMENTS, NOT TWO, AND NEOFORGE WILL NOT TELL YOU. NeoForge adds a two-arg
    // SavedData.Factory, so the short form compiles there and fails on Fabric, which sees
    // vanilla's record and its three components - caught by compiling both modules rather than
    // one. Same trap as the null dataFixType that FabricRegistration documents, in the older
    // API's spelling.
    //
    // THE CODEC SURVIVES THE DESCENT, which is why these two methods are this short.
    //
    // Before 1.21.5 SavedData asked for save(CompoundTag, Provider) and a load of the same shape,
    // and the obvious port is to write both by hand against ListTag, the way the single-loader
    // 1.21.3 branch does. That would put two serialisation routes in one repo and define the
    // on-disk format twice, which is how the two drift apart. So the codec stays and these methods
    // only bridge it to the older signature.
    //
    // The format is therefore byte-identical to the branches above, and that is load-bearing
    // rather than tidy: a player moving from the single-loader 1.21.3 jar to this one is on the
    // SAME Minecraft version reading the SAME chunkconnector_regions.dat, so a format change here
    // would lose their regions with nothing in the log to explain it. Decoding still goes through
    // fromList, so the derived chunk index is built by addRegion rather than by hand - see the
    // note on CODEC above, which is the reason that matters.
    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        Tag encoded = CODEC.encodeStart(NbtOps.INSTANCE, this).getOrThrow();
        if (encoded instanceof CompoundTag written) {
            for (String key : written.getAllKeys()) {
                Tag value = written.get(key);
                if (value != null) {
                    tag.put(key, value);
                }
            }
        }
        return tag;
    }

    public static RegionStore load(CompoundTag tag, HolderLookup.Provider registries) {
        RegionStore store = CODEC.parse(NbtOps.INSTANCE, tag).result().orElseGet(RegionStore::new);
        // fromList already does this on the decode path. A failed parse returns a store that has
        // never been touched, and marking THAT dirty would rewrite the file from nothing.
        store.setDirty(false);
        return store;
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

}
