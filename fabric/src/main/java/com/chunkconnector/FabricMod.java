package com.chunkconnector;

import net.fabricmc.api.ModInitializer;

import com.chunkconnector.network.FabricPayloads;
import com.chunkconnector.platform.FabricPackets;

/**
 * The common entrypoint, named in fabric.mod.json under "main".
 *
 * <p>Same five jobs as the NeoForge and Forge entrypoints, in the same order, with no loader
 * ceremony around them: Fabric calls this once, on the main thread, with the registries unfrozen
 * and nothing dispatched asynchronously. There is no mod bus to take a reference to and no
 * container to register a config against.
 *
 * <p>Nothing here may touch a client-only class. "main" runs on the dedicated server too, and a
 * class-loading failure at this point takes the server down.
 */
public class FabricMod implements ModInitializer {

    @Override
    public void onInitialize() {
        FabricRegistration.register();
        FabricPayloads.register();
        FabricPackets.bindCommon();
        FabricEvents.register();
        FabricConfig.bind();
    }
}
