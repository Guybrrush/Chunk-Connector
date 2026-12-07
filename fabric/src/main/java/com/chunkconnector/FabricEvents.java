package com.chunkconnector;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.ChunkPos;

import com.chunkconnector.command.ChunkConnectorCommands;
import com.chunkconnector.item.ChunkLinkerItem;
import com.chunkconnector.network.RegionSync;
import com.chunkconnector.platform.Services;
import com.chunkconnector.region.RegionEditor;

/**
 * Every server-side event this mod listens to on Fabric.
 *
 * <p>Fabric's events are plain objects with a {@code register} method taking a lambda, which makes
 * this the shortest of the three modules. The differences from the Forge and NeoForge versions are
 * not in the wiring but in two places where the GRAIN of the event is different:
 *
 * <p>TICKING IS PER-LEVEL, NOT PER-SERVER. Forge and NeoForge give one server-tick event and the
 * handler loops over {@code getAllLevels()}; Fabric fires END_LEVEL_TICK once per level and hands
 * the level in. Same work, same order, one less loop - but it means there is no single moment per
 * tick on Fabric, so anything that needs to run once a tick across all levels would have to use a
 * server tick event instead. Nothing here does.
 *
 * <p>BOTH CLICKS COME FROM CALLBACKS, AND CANCELLING IS THE RETURN VALUE. UseBlockCallback replaces
 * the Forge family's {@code onItemUseFirst} override, so there is no item subclass on Fabric at
 * all; AttackBlockCallback replaces {@code PlayerInteractEvent.LeftClickBlock}. In both, returning
 * anything other than PASS stops vanilla handling - so the early returns say PASS for "not ours"
 * and the handled paths say SUCCESS. Getting that backwards does not fail to compile; it silently
 * lets the block break, which is the only reason the left-click handler exists.
 */
public final class FabricEvents {

    public static void register() {
        CommandRegistrationCallback.EVENT.register(
                (dispatcher, registry, environment) -> ChunkConnectorCommands.register(dispatcher));

        ServerTickEvents.END_LEVEL_TICK.register(level -> {
            Services.activator().tick(level);
            Services.debugTracker().tick(level);
        });

        // The config file lives in the world folder, so the earliest it can be read is when the
        // server knows which world it is opening.
        ServerLifecycleEvents.SERVER_STARTING.register(FabricConfig::load);

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            for (ServerLevel level : server.getAllLevels()) {
                Services.activator().releaseAll(level);
            }
        });

        ServerPlayConnectionEvents.JOIN.register(
                (handler, sender, server) -> RegionSync.sendTo(handler.getPlayer()));

        ServerPlayConnectionEvents.DISCONNECT.register(
                (handler, server) -> Services.debugTracker().forget(handler.getPlayer().getUUID()));

        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register(
                (player, origin, destination) -> RegionSync.sendTo(player));

        // The new player object, not the old one - the old one is already gone from the level.
        ServerPlayerEvents.AFTER_RESPAWN.register(
                (oldPlayer, newPlayer, alive) -> RegionSync.sendTo(newPlayer));

        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (!(player.getItemInHand(hand).getItem() instanceof ChunkLinkerItem)) {
                return InteractionResult.PASS;
            }
            return ChunkLinkerItem.useOnChunk(level, player, ChunkPos.containing(hit.getBlockPos()));
        });

        AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) -> {
            if (!(player.getItemInHand(hand).getItem() instanceof ChunkLinkerItem)) {
                return InteractionResult.PASS;
            }
            if (level.isClientSide() || !(player instanceof ServerPlayer serverPlayer)) {
                return InteractionResult.SUCCESS;
            }
            RegionEditor.unlink((ServerLevel) level, serverPlayer,
                    ChunkPos.containing(pos), Services.activator());
            return InteractionResult.SUCCESS;
        });
    }

    private FabricEvents() {
    }
}
