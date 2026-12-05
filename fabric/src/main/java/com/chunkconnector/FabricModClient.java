package com.chunkconnector;

import net.fabricmc.api.ClientModInitializer;

import com.chunkconnector.client.FabricClientHooks;

/**
 * The client entrypoint, named in fabric.mod.json under "client".
 *
 * <p>Fabric's split is by ENTRYPOINT rather than by annotation value: this class is only ever
 * loaded on a client, which is what keeps the client-only classes it reaches - renderers,
 * ClientPlayNetworking, HudElementRegistry - from being loaded on a dedicated server. The
 * equivalent on NeoForge is {@code @EventBusSubscriber(value = Dist.CLIENT)} and on Forge a
 * {@code FMLEnvironment.dist} check in the mod constructor.
 */
public class FabricModClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        FabricClientHooks.register();
    }
}
