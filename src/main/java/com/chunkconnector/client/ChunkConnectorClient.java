package com.chunkconnector.client;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;

import com.chunkconnector.ChunkConnector;
import com.chunkconnector.network.RegionSync;

// A second mod entry point that only exists on a client.
//
// RegionSync is common code - it loads on a dedicated server too - so it cannot name
// ClientRegionCache itself. This is where the two are joined, and the dist on the annotation is
// what guarantees the join only ever happens where the client half exists.
@Mod(value = ChunkConnector.MODID, dist = Dist.CLIENT)
public class ChunkConnectorClient {

    public ChunkConnectorClient() {
        // Mod constructors run before the payload handlers are registered, let alone before any
        // packet could arrive, so there is nothing to wait for a setup event for.
        RegionSync.onReceived = ClientRegionCache::accept;
    }
}
