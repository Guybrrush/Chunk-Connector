package com.chunkconnector;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;

import com.chunkconnector.command.ChunkConnectorCommands;
import com.chunkconnector.item.ChunkLinkerItem;
import com.chunkconnector.network.RegionSync;
import com.chunkconnector.platform.Services;
import com.chunkconnector.region.RegionEditor;

// The same seven game events ChunkConnectorEvents listens to on NeoForge, subscribed the way Forge
// now wants them.
//
// FORGE RUNS EVENTBUS 7, where every event carries its own bus as a static field and listeners are
// added imperatively:
//
//     TickEvent.ServerTickEvent.Post.BUS.addListener(ForgeEvents::onServerTick);
//
// rather than being discovered by scanning a class for @SubscribeEvent. The annotation and
// Mod$EventBusSubscriber both still exist, but the per-event BUS fields are the mechanism the
// events themselves are written around, and they are what the MDK's eventbus-validator checks. So
// the wiring is a method call list instead of an annotated class, which also means it happens in a
// known order at a known moment rather than whenever class scanning reaches this file.
//
// The handler BODIES are unchanged from NeoForge's, because everything they touch - RegionEditor,
// RegionSync, Services, the commands - is in common/.
public final class ForgeEvents {

    public static void register() {
        RegisterCommandsEvent.BUS.addListener(ForgeEvents::onRegisterCommands);
        TickEvent.ServerTickEvent.Post.BUS.addListener(ForgeEvents::onServerTick);
        ServerStoppingEvent.BUS.addListener(ForgeEvents::onServerStopping);
        PlayerEvent.PlayerLoggedOutEvent.BUS.addListener(ForgeEvents::onLoggedOut);
        PlayerEvent.PlayerLoggedInEvent.BUS.addListener(ForgeEvents::onJoin);
        PlayerEvent.PlayerChangedDimensionEvent.BUS.addListener(ForgeEvents::onChangeDimension);
        PlayerEvent.PlayerRespawnEvent.BUS.addListener(ForgeEvents::onRespawn);
        PlayerInteractEvent.LeftClickBlock.BUS.addListener(ForgeEvents::onLeftClick);
    }

    private static void onRegisterCommands(RegisterCommandsEvent event) {
        ChunkConnectorCommands.register(event.getDispatcher());
    }

    private static void onServerTick(TickEvent.ServerTickEvent.Post event) {
        for (ServerLevel level : event.server().getAllLevels()) {
            Services.activator().tick(level);
            Services.debugTracker().tick(level);
        }
    }

    private static void onLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        Services.debugTracker().forget(event.getEntity().getUUID());
    }

    // A PREDICATE, not a void listener. EventBus 7 has no setCanceled: a cancellable event is
    // subscribed with addListener(Predicate) and returning true is what cancels it. So the early
    // returns have to say false - "not ours, leave it alone" - and every path that handled the
    // click says true. Getting this backwards would silently stop cancelling the vanilla block
    // break, which is the whole reason the handler exists.
    private static boolean onLeftClick(PlayerInteractEvent.LeftClickBlock event) {
        if (!(event.getItemStack().getItem() instanceof ChunkLinkerItem)) {
            return false;
        }
        if (event.getLevel().isClientSide() || !(event.getEntity() instanceof ServerPlayer player)) {
            return true;
        }
        RegionEditor.unlink((ServerLevel) event.getLevel(), player,
                ChunkPos.containing(event.getPos()), Services.activator());
        return true;
    }

    private static void onServerStopping(ServerStoppingEvent event) {
        for (ServerLevel level : event.getServer().getAllLevels()) {
            Services.activator().releaseAll(level);
        }
    }

    private static void onJoin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            RegionSync.sendTo(player);
        }
    }

    private static void onChangeDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            RegionSync.sendTo(player);
        }
    }

    private static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            RegionSync.sendTo(player);
        }
    }

    private ForgeEvents() {
    }
}
