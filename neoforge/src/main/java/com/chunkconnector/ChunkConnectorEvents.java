package com.chunkconnector;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import com.chunkconnector.command.ChunkConnectorCommands;
import com.chunkconnector.item.ChunkLinkerItem;
import com.chunkconnector.network.RegionSync;
import com.chunkconnector.platform.Services;
import com.chunkconnector.region.RegionEditor;

@EventBusSubscriber(modid = ModInfo.MODID)
public class ChunkConnectorEvents {

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        ChunkConnectorCommands.register(event.getDispatcher());
    }

    // Driven every tick rather than on an interval. The whole point is that regions come up on a
    // known tick, and a slower cadence would reintroduce exactly the skew this mod removes. The
    // work per tick is a bounding-box test per region per player, with the chunk-by-chunk check
    // only for regions that pass it.
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        for (ServerLevel level : event.getServer().getAllLevels()) {
            Services.activator().tick(level);
            // After the activator, so the overlay shows the state the activator has just settled on
            // rather than the one it is about to leave.
            Services.debugTracker().tick(level);
        }
    }

    // The overlay is per-player runtime state, so a departing player should not leave an entry
    // behind for whoever next joins with their UUID recycled by a profile change.
    @SubscribeEvent
    public static void onLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        Services.debugTracker().forget(event.getEntity().getUUID());
    }

    // Left-click is an attack, so it never reaches the item's use path. Cancelling also stops the
    // player mining the block they were pointing at while unlinking its chunk.
    @SubscribeEvent
    public static void onLeftClick(PlayerInteractEvent.LeftClickBlock event) {
        if (!(event.getItemStack().getItem() instanceof ChunkLinkerItem)) {
            return;
        }
        event.setCanceled(true);
        if (event.getLevel().isClientSide() || !(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        RegionEditor.unlink((ServerLevel) event.getLevel(), player,
                ChunkPos.containing(event.getPos()), Services.activator());
    }

    // Tickets are runtime state, never saved. Releasing them on shutdown means a reload starts
    // from a clean slate and rebuilds them from the persisted regions, rather than inheriting
    // stale holds from the previous session.
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        for (ServerLevel level : event.getServer().getAllLevels()) {
            Services.activator().releaseAll(level);
        }
    }

    // A joining player holds no regions yet, and regions are per-dimension, so an arriving or
    // respawning player is holding a picture of somewhere else entirely until this replaces it.
    //
    // These three used to sit on RegionSync itself. The sending is shared code now, but subscribing
    // to a player event is not - so the handlers moved here and RegionSync kept only the sending.
    @SubscribeEvent
    public static void onJoin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            RegionSync.sendTo(player);
        }
    }

    @SubscribeEvent
    public static void onChangeDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            RegionSync.sendTo(player);
        }
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            RegionSync.sendTo(player);
        }
    }
}
