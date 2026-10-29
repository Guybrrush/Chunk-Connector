package com.chunkconnector.region;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;

// One linked region: a contiguous set of chunks that load, start ticking, and stop together.
//
// CONTIGUITY IS AN INVARIANT, not a preference, and several things depend on it:
//   - it bounds the shape, so a region cannot be a scattered set whose far half loads whenever
//     someone walks near the near half, dragging a load spike across the world;
//   - it keeps members in few region files on disk, so they come up closer together in time -
//     which directly shrinks the one window this mod cannot fully close;
//   - it makes "one region per chunk, merge on contact" a natural rule rather than an arbitrary one.
//
// Adjacency is ORTHOGONAL. A machine that only clips a chunk corner diagonally will in practice
// have real content in one of the orthogonal neighbours too, so requiring that chunk to be linked
// as well is both safer and easier to reason about than allowing corner-only connections.
public class ChunkRegion {
    private final UUID id;
    private UUID owner;
    private final Set<ChunkPos> chunks = new HashSet<>();

    public ChunkRegion(UUID id, UUID owner) {
        this.id = id;
        this.owner = owner;
    }

    public static ChunkRegion create(UUID owner, ChunkPos first) {
        ChunkRegion region = new ChunkRegion(UUID.randomUUID(), owner);
        region.chunks.add(first);
        return region;
    }

    public UUID id() {
        return id;
    }

    public UUID owner() {
        return owner;
    }

    public void setOwner(UUID owner) {
        this.owner = owner;
    }

    public Set<ChunkPos> chunks() {
        return Set.copyOf(chunks);
    }

    public int size() {
        return chunks.size();
    }

    public boolean contains(ChunkPos pos) {
        return chunks.contains(pos);
    }

    public void add(ChunkPos pos) {
        chunks.add(pos);
    }

    public void remove(ChunkPos pos) {
        chunks.remove(pos);
    }

    public boolean isEmpty() {
        return chunks.isEmpty();
    }

    public void addAll(ChunkRegion other) {
        chunks.addAll(other.chunks);
    }

    // Orthogonal neighbours only - see the class comment.
    public static ChunkPos[] orthogonalNeighbours(ChunkPos pos) {
        return new ChunkPos[] {
                new ChunkPos(pos.x + 1, pos.z),
                new ChunkPos(pos.x - 1, pos.z),
                new ChunkPos(pos.x, pos.z + 1),
                new ChunkPos(pos.x, pos.z - 1)
        };
    }

    public boolean isAdjacentTo(ChunkPos pos) {
        for (ChunkPos neighbour : orthogonalNeighbours(pos)) {
            if (chunks.contains(neighbour)) {
                return true;
            }
        }
        return false;
    }

    // Splits this region's chunks into connected components.
    //
    // Needed because REMOVING A CHUNK CAN DISCONNECT A REGION - take the middle out of a line and
    // the two halves are no longer linked. Refusing such removals would trap players (a line-shaped
    // region could then only be edited from its ends, which reads as the tool being broken), and
    // allowing a disconnected region would quietly abandon the invariant everything else relies on.
    // So the removal is allowed and the region splits.
    //
    // Worth being aware of the consequence: a machine spanning the split silently stops being
    // coherent. That is why regions render in distinct colours - a split shows up immediately as
    // "my farm is now two colours", which communicates it better than any chat message could.
    public List<Set<ChunkPos>> connectedComponents() {
        List<Set<ChunkPos>> components = new ArrayList<>();
        Set<ChunkPos> unvisited = new HashSet<>(chunks);

        while (!unvisited.isEmpty()) {
            ChunkPos start = unvisited.iterator().next();
            Set<ChunkPos> component = new HashSet<>();
            Deque<ChunkPos> queue = new ArrayDeque<>();
            queue.add(start);
            unvisited.remove(start);

            while (!queue.isEmpty()) {
                ChunkPos current = queue.poll();
                component.add(current);
                for (ChunkPos neighbour : orthogonalNeighbours(current)) {
                    if (unvisited.remove(neighbour)) {
                        queue.add(neighbour);
                    }
                }
            }
            components.add(component);
        }
        return components;
    }

    // Cheap rejection test for the proximity check, which runs every tick over every region. An
    // expanded bounding box can over-report for concave (L-shaped) regions, which is harmless: the
    // worst case is waking a region slightly early.
    public boolean withinBoxOf(int chunkX, int chunkZ, int margin) {
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (ChunkPos pos : chunks) {
            minX = Math.min(minX, pos.x);
            maxX = Math.max(maxX, pos.x);
            minZ = Math.min(minZ, pos.z);
            maxZ = Math.max(maxZ, pos.z);
        }
        return chunkX >= minX - margin && chunkX <= maxX + margin
                && chunkZ >= minZ - margin && chunkZ <= maxZ + margin;
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("Id", id);
        tag.putUUID("Owner", owner);
        long[] packed = new long[chunks.size()];
        int i = 0;
        for (ChunkPos pos : chunks) {
            packed[i++] = pos.toLong();
        }
        tag.putLongArray("Chunks", packed);
        return tag;
    }

    public static ChunkRegion load(CompoundTag tag) {
        ChunkRegion region = new ChunkRegion(tag.getUUID("Id"), tag.getUUID("Owner"));
        for (long packed : tag.getLongArray("Chunks")) {
            region.chunks.add(new ChunkPos(packed));
        }
        return region;
    }
}
