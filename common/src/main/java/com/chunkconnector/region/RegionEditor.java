package com.chunkconnector.region;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.server.players.NameAndId;
import net.minecraft.sounds.SoundEvent;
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

    // "Is this player an operator", which up to 1.21.10 was `hasPermissions(2)`.
    //
    // 1.21.11 replaced numeric op levels with named permissions. The levels survive as
    // `PermissionLevel`, and `Permissions.COMMANDS_GAMEMASTER` is defined as
    // `HasCommandLevel(GAMEMASTERS)` — level 2 — so this asks exactly what the old call asked.
    // Named once here because the two public methods below must not be able to drift apart, and
    // because AdminService gates on the same permission for the same reason; see the longer note
    // there for why this mod does not mint a permission of its own yet.
    private static boolean isOp(ServerPlayer player) {
        return player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }

    public static boolean mayCreate(ServerPlayer player) {
        return switch (Config.ACCESS_MODE.get()) {
            case EVERYONE, OWNER -> true;
            case OPS_ONLY -> isOp(player);
        };
    }

    public static boolean mayRemove(ServerPlayer player, ChunkRegion region) {
        if (isOp(player)) {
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

        // The player's own ceiling, checked before anything else about the shape of the edit. A
        // link adds exactly one chunk to their total whatever else it does - create a region,
        // extend one, or merge several of theirs into one - so this is the whole test, and it is
        // the same test for all three cases.
        //
        // Checked before the per-region cap deliberately: if the player has no allowance left then
        // no edit of any shape will go through, and saying so is more use than a message about the
        // size of this one region.
        int ownCap = Config.MAX_CHUNKS_PER_PLAYER.get();
        if (ownCap >= 0 && linkedChunksOf(level.getServer(), player.getUUID()) >= ownCap) {
            refuse(player, Component.literal("You have your limit of " + ownCap
                    + " linked chunks. Unlink one to make room."));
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

        // No size confirmation for an ordinary link: the readout under the crosshair is already
        // showing n/x for the chunk being pointed at, and it updates from the sync above. Only the
        // things the readout cannot show get said out loud.
        if (mine.size() > 1) {
            inform(player, Component.literal("Merged " + mine.size() + " regions"));
        } else if (foreignNeighbour) {
            inform(player, Component.literal("Not connected — neighbour is someone else's"));
        }
        // The experience-orb pickup chime rather than a block sound. Linking does nothing TO the
        // world - no block changes, nothing is placed - so a block sound would promise an effect
        // that is not there. The pickup chime is the game's existing noise for "that has been
        // recorded", which is exactly what a link is.
        //
        // One sound per click, including a merge. The action bar already says a merge happened, and
        // a second noise layered on the same click would read as two separate events.
        notifySound(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.6F, 1.0F);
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
            inform(player, Component.literal("Region removed"));
        } else if (result.size() > 1) {
            // Splitting is allowed rather than refused, because refusing would mean a line-shaped
            // region could only ever be edited from its ends. What a split MEANS is on the Linker's
            // tooltip; all that is worth saying in the moment is that one happened, since the
            // highlight is about to show it in two colours anyway.
            for (ChunkRegion piece : result) {
                activator.forget(level, piece);
            }
            inform(player, Component.literal("Split into " + result.size() + " regions"));
        }
        notifySound(player, SoundEvents.AMETHYST_BLOCK_BREAK, 0.5F, 1.0F);
    }

    // Everything one player has linked, counted fresh, across every dimension.
    //
    // Walked rather than kept in a counter. A link is a deliberate click, not something that
    // happens on a tick, so the walk costs nothing anyone can measure - and a running total per
    // player would be a second source of truth to keep correct through merges, splits, admin
    // deletions and worlds being loaded, which is exactly the kind of bookkeeping that silently
    // goes wrong.
    private static int linkedChunksOf(MinecraftServer server, UUID owner) {
        int total = 0;
        for (ServerLevel level : server.getAllLevels()) {
            for (ChunkRegion region : RegionStore.get(level).regions()) {
                if (region.owner().equals(owner)) {
                    total += region.size();
                }
            }
        }
        return total;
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
    // is needed. The server's name cache has them, since a player must have joined to make a
    // region in the first place.
    //
    // 1.21.10 SPLIT THE OLD GameProfileCache IN TWO, AND ONLY ONE HALF IS SAFE HERE.
    //
    // `getProfileCache()` is gone. Services now exposes `nameToIdCache()` and `profileResolver()`,
    // and `profileResolver().fetchById(uuid)` is the one that looks like the obvious replacement -
    // it even returns a GameProfile. It is the wrong one. Its cache loader calls
    // MinecraftSessionService.fetchProfile, which is a BLOCKING HTTP REQUEST to Mojang's session
    // server; this method runs on the server thread, for every row of the admin panel, and would
    // return nothing at all on a LAN or offline-mode server.
    //
    // `nameToIdCache().get(uuid)` is an in-memory map read backed by usercache.json, which is
    // exactly what the old call did. It returns NameAndId rather than GameProfile, which is all
    // that was ever wanted here.
    //
    // GameProfile also became a record in this version's authlib, so getName() is now name().
    public static String resolveName(ServerLevel level, UUID owner) {
        ServerPlayer online = level.getServer().getPlayerList().getPlayer(owner);
        if (online != null) {
            return online.getGameProfile().name();
        }
        return level.getServer().services().nameToIdCache()
                .get(owner)
                .map(NameAndId::name)
                .orElse(owner.toString().substring(0, 8));
    }

    // Everything the wand says goes to the action bar, never chat.
    //
    // These are momentary answers to a click, not a record worth keeping - and chat is a record,
    // shared with whatever else is writing to it. Someone linking thirty chunks would otherwise
    // bury their own conversation under the tool. What a player needs to UNDERSTAND rather than be
    // told once lives on the Linker's tooltip, where it can be read deliberately.    //
    // 26.1 REMOVED displayClientMessage(Component, boolean), which both of these used. Passing
    // `true` to it is exactly what sendOverlayMessage does: at 1.21.11 displayClientMessage was a
    // one-line forward to sendSystemMessage(component, actionBar), and sendOverlayMessage is
    // sendSystemMessage(component, true). Same packet, same chat-visibility gate, and named for
    // what these two methods were already asking for.

    private static void refuse(ServerPlayer player, Component reason) {
        player.sendOverlayMessage(reason.copy().withStyle(ChatFormatting.RED));
        notifySound(player, SoundEvents.VILLAGER_NO, 0.6F, 1.0F);
    }

    private static void inform(ServerPlayer player, Component message) {
        player.sendOverlayMessage(message.copy().withStyle(ChatFormatting.GRAY));
    }

    // A sound only the player who clicked can hear.
    //
    // 1.21.11 removed `ServerPlayer.playNotifySound`, which is what the three call sites above
    // used. This is that method's body, which is the point: the obvious substitute is
    // `level.playSound(...)`, and it is wrong here. That broadcasts to everyone in earshot, so a
    // second player standing nearby would hear the refusal buzz for a click they did not make.
    // These sounds are the wand answering one person.
    //
    // Sent at the player's own position so the client does not attenuate it, and with a random
    // seed per call, both exactly as the removed method did.
    private static void notifySound(ServerPlayer player, SoundEvent sound, float volume, float pitch) {
        player.connection.send(new ClientboundSoundPacket(
                BuiltInRegistries.SOUND_EVENT.wrapAsHolder(sound),
                SoundSource.PLAYERS,
                player.getX(), player.getY(), player.getZ(),
                volume, pitch, player.getRandom().nextLong()));
    }

    private RegionEditor() {
    }
}
