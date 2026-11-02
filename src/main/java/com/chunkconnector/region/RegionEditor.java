package com.chunkconnector.region;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.ChunkPos;

import com.chunkconnector.Config;
import com.chunkconnector.network.RegionSync;

// All the rules for editing regions, in one place so the wand's two buttons cannot drift apart.
//
// Every refusal here is spoken. A click that silently does nothing is indistinguishable from a
// broken tool, and these refusals are not rare edge cases - "that chunk belongs to someone else"
// and "this merge would exceed the cap" are things players will hit while using the thing
// normally. Each one says what happened and, where it matters, who to ask.
public class RegionEditor {

    public static boolean mayCreate(ServerPlayer player) {
        return switch (Config.ACCESS_MODE.get()) {
            case EVERYONE, OWNER -> true;
            case OPS_ONLY -> player.hasPermissions(2);
        };
    }

    public static boolean mayRemove(ServerPlayer player, ChunkRegion region) {
        if (player.hasPermissions(2)) {
            return true;
        }
        return switch (Config.ACCESS_MODE.get()) {
            case EVERYONE -> true;
            case OWNER -> region.owner().equals(player.getUUID());
            case OPS_ONLY -> false;
        };
    }

    public static void link(ServerLevel level, ServerPlayer player, ChunkPos pos, RegionActivator activator) {
        if (!mayCreate(player)) {
            refuse(player, Component.literal("Only operators may create linked regions here."));
            return;
        }

        RegionStore store = RegionStore.get(level);
        ChunkRegion existing = store.regionAt(pos);
        if (existing != null) {
            // Not a failure worth sulking about - most often it means the region is already set up,
            // which is exactly what a second player wondering about a shared build needs to hear.
            inform(player, Component.literal("Already linked")
                    .append(ownerSuffix(level, existing, player)));
            return;
        }

        // Only this player's own regions connect. Someone else's adjacent region is left alone,
        // which is why regions need no claim or permission model: linking grants nothing over the
        // chunks, so one person linking a shared build is enough for everybody.
        List<ChunkRegion> mine = new ArrayList<>();
        boolean foreignNeighbour = false;
        for (ChunkPos neighbour : ChunkRegion.orthogonalNeighbours(pos)) {
            ChunkRegion region = store.regionAt(neighbour);
            if (region == null || mine.contains(region)) {
                continue;
            }
            if (region.owner().equals(player.getUUID())) {
                mine.add(region);
            } else {
                foreignNeighbour = true;
            }
        }

        int cap = Config.MAX_REGION_SIZE.get();
        int combined = 1;
        for (ChunkRegion region : mine) {
            combined += region.size();
        }
        if (combined > cap) {
            // Refused outright rather than joining one of them: with two candidates there is no
            // way to tell which the player meant, and silently picking is worse than not acting.
            refuse(player, Component.literal(mine.size() > 1
                    ? "Connecting these regions would be " + combined + " chunks (limit " + cap + ")."
                    : "That region is already at the " + cap + " chunk limit."));
            return;
        }

        ChunkRegion target;
        if (mine.isEmpty()) {
            target = ChunkRegion.create(player.getUUID(), pos);
            store.addRegion(target);
        } else {
            target = mine.get(0);
            activator.forget(level, target);
            target.add(pos);
            // Merge on contact: a new chunk touching several of the player's regions fuses them.
            for (int i = 1; i < mine.size(); i++) {
                ChunkRegion absorbed = mine.get(i);
                activator.forget(level, absorbed);
                target.addAll(absorbed);
                store.removeRegion(absorbed);
            }
            store.reindex(target);
        }

        // Clients draw the highlight from their own copy of the regions, so every edit has to be
        // republished - and to everyone in the dimension, not just the editor. Done here rather
        // than at the call sites so no future way of editing a region can forget it.
        RegionSync.sendToAll(level);

        Component message = Component.literal(target.size() + "/" + cap);
        if (mine.size() > 1) {
            message = Component.literal("Merged " + mine.size() + " regions — " + target.size() + "/" + cap);
        }
        player.displayClientMessage(message, true);
        player.playNotifySound(SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.6F, 1.4F);

        if (foreignNeighbour) {
            inform(player, Component.literal("Not connected to the adjacent region — it belongs to someone else."));
        }
    }

    public static void unlink(ServerLevel level, ServerPlayer player, ChunkPos pos, RegionActivator activator) {
        RegionStore store = RegionStore.get(level);
        ChunkRegion region = store.regionAt(pos);
        if (region == null) {
            inform(player, Component.literal("That chunk is not linked."));
            return;
        }
        if (!mayRemove(player, region)) {
            refuse(player, Component.literal("That region belongs to " + ownerName(level, region) + "."));
            return;
        }

        activator.forget(level, region);
        List<ChunkRegion> result = store.removeChunkAndSplit(region, pos);
        RegionSync.sendToAll(level);
        int cap = Config.MAX_REGION_SIZE.get();

        if (result.isEmpty()) {
            player.displayClientMessage(Component.literal("Region removed"), true);
        } else if (result.size() == 1) {
            player.displayClientMessage(Component.literal(result.get(0).size() + "/" + cap), true);
        } else {
            // Splitting is allowed rather than refused, because refusing would mean a line-shaped
            // region could only ever be edited from its ends. The warning matters though: a machine
            // spanning the split has just stopped being coherent.
            for (ChunkRegion piece : result) {
                activator.forget(level, piece);
            }
            inform(player, Component.literal("Region split into " + result.size()
                    + " — anything spanning the split is no longer linked together."));
        }
        player.playNotifySound(SoundEvents.AMETHYST_BLOCK_BREAK, SoundSource.PLAYERS, 0.5F, 1.0F);

        if (bordersAnyRegion(store, pos)) {
            // Said out loud because the alternative is a player concluding the tool is broken.
            // Chunk ticket levels spread to neighbouring chunks, so a chunk touching a live region
            // keeps block ticking no matter what it is a member of - see RegionActivator.
            inform(player, Component.literal(
                    "Still bordering a linked region, so it keeps ticking while that one is awake."));
        }
    }

    // All eight neighbours, not the four that linking uses: ticket levels propagate diagonally too,
    // so a chunk touching a region only at a corner is still inside its ticking border.
    private static boolean bordersAnyRegion(RegionStore store, ChunkPos pos) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                if (store.regionAt(new ChunkPos(pos.x + dx, pos.z + dz)) != null) {
                    return true;
                }
            }
        }
        return false;
    }

    private static Component ownerSuffix(ServerLevel level, ChunkRegion region, ServerPlayer viewer) {
        if (region.owner().equals(viewer.getUUID())) {
            return Component.literal("");
        }
        return Component.literal(" — owned by " + ownerName(level, region));
    }

    private static String ownerName(ServerLevel level, ChunkRegion region) {
        return resolveName(level, region.owner());
    }

    // Regions outlive their owners' sessions, and an admin looking at one is most likely doing so
    // precisely when that player is offline - so a raw UUID would be useless exactly when the name
    // is needed. The server's profile cache has them, since a player must have joined to make a
    // region in the first place.
    public static String resolveName(ServerLevel level, UUID owner) {
        ServerPlayer online = level.getServer().getPlayerList().getPlayer(owner);
        if (online != null) {
            return online.getGameProfile().getName();
        }
        return level.getServer().getProfileCache()
                .get(owner)
                .map(profile -> profile.getName())
                .orElse(owner.toString().substring(0, 8));
    }

    private static void refuse(ServerPlayer player, Component reason) {
        player.displayClientMessage(reason.copy().withStyle(ChatFormatting.RED), false);
        player.playNotifySound(SoundEvents.VILLAGER_NO, SoundSource.PLAYERS, 0.6F, 1.0F);
    }

    private static void inform(ServerPlayer player, Component message) {
        player.displayClientMessage(message.copy().withStyle(ChatFormatting.GRAY), false);
    }

    private RegionEditor() {
    }
}
