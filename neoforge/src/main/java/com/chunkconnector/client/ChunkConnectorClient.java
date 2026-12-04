package com.chunkconnector.client;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;

import com.chunkconnector.ModInfo;
import com.chunkconnector.network.Payloads;
import com.chunkconnector.platform.NeoForgePackets;

// A second mod entry point that only exists on a client.
//
// Payloads is common code - it loads on a dedicated server too - so it cannot name the client
// caches itself. This is where the two halves are joined, and the dist on the annotation is what
// guarantees the join only ever happens where the client half exists.
@Mod(value = ModInfo.MODID, dist = Dist.CLIENT)
public class ChunkConnectorClient {

    public ChunkConnectorClient() {
        // Mod constructors run before the payload handlers are registered, let alone before any
        // packet could arrive, so there is nothing to wait for a setup event for.
        // The upward half of the Net seam, bound here and nowhere else - see Net for why.
        NeoForgePackets.bindClient();
        Payloads.onRegionSync = ClientRegionCache::accept;
        Payloads.onChunkDebug = ClientChunkDebug::accept;
        Payloads.onAdminData = ClientAdminData::accept;
    }
}
