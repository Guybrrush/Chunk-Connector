package com.chunkconnector.network;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;

import com.chunkconnector.platform.Net;
import com.chunkconnector.Config;
import com.chunkconnector.region.ChunkRegion;
import com.chunkconnector.region.RegionEditor;
import com.chunkconnector.region.RegionStore;

// Publishing regions to the clients that draw them. Registration of the payload itself lives in
// Payloads, with the rest of them.
public class RegionSync {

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
        Net.toPlayer(player, new RegionSyncPayload(Config.MAX_REGION_SIZE.get(), entries));
    }

    // After an edit, everyone in that dimension needs the new picture - not just the editor.
    // A split in particular has to show up for anyone looking at it, since the whole reason
    // splitting is allowed rather than refused is that the colours make it self-evident.
    public static void sendToAll(ServerLevel level) {
        for (ServerPlayer player : level.players()) {
            sendTo(player);
        }
    }

    private RegionSync() {
    }
}
