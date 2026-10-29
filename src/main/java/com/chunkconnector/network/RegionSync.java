package com.chunkconnector.network;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import com.chunkconnector.ChunkConnector;
import com.chunkconnector.region.ChunkRegion;
import com.chunkconnector.region.RegionEditor;
import com.chunkconnector.region.RegionStore;

@EventBusSubscriber(modid = ChunkConnector.MODID)
public class RegionSync {

    // Set by the client during setup. Common code (this class loads on a dedicated server too)
    // must never reference client classes directly, so the handler is injected as a plain
    // Consumer instead of imported.
    public static Consumer<RegionSyncPayload> onReceived = payload -> {
    };

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("1");
        registrar.playToClient(RegionSyncPayload.TYPE, RegionSyncPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> onReceived.accept(payload)));
    }

    public static void sendTo(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        RegionStore store = RegionStore.get(level);

        List<RegionSyncPayload.Entry> entries = new ArrayList<>();
        for (ChunkRegion region : store.regions()) {
            long[] packed = new long[region.size()];
            int i = 0;
            for (ChunkPos pos : region.chunks()) {
                packed[i++] = pos.toLong();
            }
            entries.add(new RegionSyncPayload.Entry(
                    region.id(),
                    RegionEditor.resolveName(level, region.owner()),
                    region.owner().equals(player.getUUID()),
                    packed));
        }
        PacketDistributor.sendToPlayer(player, new RegionSyncPayload(entries));
    }

    // After an edit, everyone in that dimension needs the new picture - not just the editor.
    // A split in particular has to show up for anyone looking at it, since the whole reason
    // splitting is allowed rather than refused is that the colours make it self-evident.
    public static void sendToAll(ServerLevel level) {
        for (ServerPlayer player : level.players()) {
            sendTo(player);
        }
    }

    @SubscribeEvent
    public static void onJoin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            sendTo(player);
        }
    }

    // Regions are per-dimension, so a player arriving in a new one holds a cache describing
    // somewhere else entirely until this replaces it.
    @SubscribeEvent
    public static void onChangeDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            sendTo(player);
        }
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            sendTo(player);
        }
    }

    private RegionSync() {
    }
}
