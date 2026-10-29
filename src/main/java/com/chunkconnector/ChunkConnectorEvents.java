package com.chunkconnector;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import com.chunkconnector.item.ChunkLinkerItem;
import com.chunkconnector.region.RegionActivator;
import com.chunkconnector.region.RegionEditor;

@EventBusSubscriber(modid = ChunkConnector.MODID)
public class ChunkConnectorEvents {

    // One activator serves every dimension: its state is keyed by region UUID, and those are
    // unique across levels, so there is nothing to collide.
    private static final RegionActivator ACTIVATOR = new RegionActivator();

    public static RegionActivator activator() {
        return ACTIVATOR;
    }

    // Driven every tick rather than on an interval. The whole point is that regions come up on a
    // known tick, and a slower cadence would reintroduce exactly the skew this mod removes. The
    // work per tick is a bounding-box test per region per player, with the chunk-by-chunk check
    // only for regions that pass it.
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        for (ServerLevel level : event.getServer().getAllLevels()) {
            ACTIVATOR.tick(level);
        }
    }

    // Left-click is an attack, so it never reaches the item's use path. Cancelling also stops the
    // player mining the block they were pointing at while unlinking its chunk.
    @SubscribeEvent
    public static void onLeftClick(PlayerInteractEvent.LeftClickBlock event) {
        if (!(event.getItemStack().getItem() instanceof ChunkLinkerItem)) {
            return;
        }
        event.setCanceled(true);
        if (event.getLevel().isClientSide || !(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        RegionEditor.unlink((ServerLevel) event.getLevel(), player,
                new ChunkPos(event.getPos()), ACTIVATOR);
    }

    // Tickets are runtime state, never saved. Releasing them on shutdown means a reload starts
    // from a clean slate and rebuilds them from the persisted regions, rather than inheriting
    // stale holds from the previous session.
    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        for (ServerLevel level : event.getServer().getAllLevels()) {
            ACTIVATOR.releaseAll(level);
        }
    }
}
