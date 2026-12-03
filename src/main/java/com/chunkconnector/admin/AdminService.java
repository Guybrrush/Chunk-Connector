package com.chunkconnector.admin;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import javax.annotation.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permission;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.network.PacketDistributor;

import com.chunkconnector.ChunkConnectorEvents;
import com.chunkconnector.network.AdminActionPayload;
import com.chunkconnector.network.AdminDataPayload;
import com.chunkconnector.network.RegionSync;
import com.chunkconnector.region.ChunkRegion;
import com.chunkconnector.region.RegionEditor;
import com.chunkconnector.region.RegionStore;

// The server half of the admin panel.
//
// EVERY entry point re-checks permission. The command that opens the panel is gated, but a packet
// is not a command - anything can send one, in any order, at any time, whether or not the panel was
// ever opened. So the gate lives here, on each action, rather than on the way in.
public final class AdminService {

    // 1.21.11 REPLACED NUMERIC OP LEVELS WITH NAMED PERMISSIONS, and this is the one place in the
    // port where the two models have to be reconciled rather than renamed.
    //
    // `hasPermissions(2)` asked "is this player at op level 2 or above". The levels still exist as
    // `PermissionLevel` — ALL(0), MODERATORS(1), GAMEMASTERS(2), ADMINS(3), OWNERS(4) — but a
    // player now carries a `PermissionSet` and is asked about a named `Permission` instead.
    // `Permissions.COMMANDS_GAMEMASTER` is `new Permission.HasCommandLevel(GAMEMASTERS)`, so it
    // is the *same* question, still satisfied by level 2 and above and by nothing below it.
    //
    // The tempting alternative is to mint a `Permission.Atom` of this mod's own, so a server could
    // grant region administration without granting /gamemode. That is a better model and it is
    // deliberately not taken here: it would mean this branch gates on something no other branch
    // has, so the same server config would behave differently on 1.21.10 and 1.21.11. A port
    // keeps the behaviour; changing who may administer regions is a feature.
    private static final Permission PERMISSION = Permissions.COMMANDS_GAMEMASTER;

    public static boolean mayUse(ServerPlayer player) {
        return player.permissions().hasPermission(PERMISSION);
    }

    public static void open(ServerPlayer player) {
        send(player, true);
    }

    // Not a command - the panel is a modal screen and closes with Escape. This is for the two cases
    // where the SERVER decides the panel should go away: the viewer no longer has permission, and a
    // teleport that moves them out from under it.
    static void close(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, new AdminDataPayload(false, List.of()));
    }

    public static void handle(ServerPlayer player, AdminActionPayload payload) {
        if (!mayUse(player)) {
            // Closed rather than merely refused: if the client is showing a panel it should not
            // have, the right answer is to take it away, not to argue with it.
            close(player);
            return;
        }
        switch (payload.action()) {
            case REFRESH -> send(player, true);
            case TELEPORT -> teleport(player, payload.regionId());
            case DELETE -> delete(player, payload.regionId());
        }
    }

    private static void teleport(ServerPlayer player, UUID regionId) {
        Located located = find(player.level().getServer(), regionId);
        if (located == null) {
            // Gone since the panel was drawn. Refreshing says so better than a message would.
            send(player, true);
            return;
        }
        ChunkPos anchor = anchorOf(located.region());
        int x = anchor.getMiddleBlockX();
        int z = anchor.getMiddleBlockZ();
        // Loads the chunk if it is not already, which is fine - it is about to be stood in.
        int y = located.level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);

        // The six-argument overload this used to call is gone from 1.21.3. Its replacement takes a
        // set of axes to treat as RELATIVE to where the player already is; an empty set means every
        // coordinate is absolute, which is what a teleport to a region's anchor wants. The trailing
        // `true` resets the camera to the player - the one other thing the old overload did for
        // free. Dismounting is handled inside the new call, so nothing is lost there either.
        player.teleportTo(located.level(), x + 0.5, y, z + 0.5,
                Set.of(), player.getYRot(), player.getXRot(), true);
        player.sendSystemMessage(Component.literal("Teleported to "
                        + RegionEditor.resolveName(located.level(), located.region().owner())
                        + "'s region in " + located.level().dimension().identifier())
                .withStyle(ChatFormatting.GRAY));
        // Closed, not refreshed. The client shuts the panel when it asks to be moved, and a
        // refresh would have the server open it straight back up over wherever it just landed.
        close(player);
    }

    private static void delete(ServerPlayer player, UUID regionId) {
        Located located = find(player.level().getServer(), regionId);
        if (located == null) {
            send(player, true);
            return;
        }
        ServerLevel level = located.level();
        ChunkRegion region = located.region();
        String owner = RegionEditor.resolveName(level, region.owner());
        int size = region.size();

        // forget() before the store removal, so the tickets are released while the region still
        // knows which chunks it held. Removing it first would strand them until a restart.
        ChunkConnectorEvents.activator().forget(level, region);
        RegionStore.get(level).removeRegion(region);
        RegionSync.sendToAll(level);

        player.sendSystemMessage(Component.literal(
                        "Removed " + owner + "'s " + size + " chunk region in " + level.dimension().identifier())
                .withStyle(ChatFormatting.GRAY));
        send(player, true);
    }

    private static void send(ServerPlayer player, boolean open) {
        PacketDistributor.sendToPlayer(player, new AdminDataPayload(open, gather(player.level().getServer())));
    }

    private static List<AdminDataPayload.Entry> gather(MinecraftServer server) {
        List<AdminDataPayload.Entry> entries = new ArrayList<>();
        for (ServerLevel level : server.getAllLevels()) {
            for (ChunkRegion region : RegionStore.get(level).regions()) {
                ChunkPos anchor = anchorOf(region);
                entries.add(new AdminDataPayload.Entry(
                        region.id(),
                        region.owner(),
                        RegionEditor.resolveName(level, region.owner()),
                        level.dimension().identifier(),
                        region.size(),
                        anchor.x,
                        anchor.z,
                        ChunkConnectorEvents.activator().stateName(level, region)));
            }
        }
        return entries;
    }

    // Lowest packed position, so a region always reports the same anchor. An arbitrary-but-stable
    // choice beats a "first" that depends on hash order and moves between refreshes.
    private static ChunkPos anchorOf(ChunkRegion region) {
        ChunkPos best = null;
        for (ChunkPos pos : region.chunks()) {
            if (best == null || pos.toLong() < best.toLong()) {
                best = pos;
            }
        }
        return best == null ? new ChunkPos(0, 0) : best;
    }

    @Nullable
    private static Located find(MinecraftServer server, UUID regionId) {
        for (ServerLevel level : server.getAllLevels()) {
            ChunkRegion region = RegionStore.get(level).byId(regionId);
            if (region != null) {
                return new Located(level, region);
            }
        }
        return null;
    }

    private record Located(ServerLevel level, ChunkRegion region) {
    }

    private AdminService() {
    }
}
