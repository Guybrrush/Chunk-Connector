package com.chunkconnector;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.eventbus.api.bus.BusGroup;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;

import com.chunkconnector.client.ForgeClientHooks;
import com.chunkconnector.network.ForgePayloads;
import com.chunkconnector.platform.ForgePackets;

// Forge's entry point.
//
// THE CONSTRUCTOR TAKES NOTHING. FMLModContainer reflects for getDeclaredConstructor() with an
// empty argument array, so a constructor with parameters is not an overload it will look for - it
// is a NoSuchMethodException at mod construction, long after everything compiles. NeoForge injects
// (IEventBus, ModContainer) there; Forge hands the same things over through
// FMLJavaModLoadingContext.get() instead.
//
// The NeoForge module also splits this across ChunkConnector and ChunkConnectorClient, because
// @Mod(dist = Dist.CLIENT) gives it a second entry point that only runs on a client. Forge has one,
// so the client half is reached through an explicit FMLEnvironment check, kept in its own method so
// the client classes are only resolved where they exist.
@Mod(ModInfo.MODID)
public class ForgeMod {

    public ForgeMod() {
        FMLJavaModLoadingContext context = FMLJavaModLoadingContext.get();
        BusGroup modBus = context.getModBusGroup();

        ForgeRegistration.ITEMS.register(modBus);
        ForgeRegistration.TICKET_TYPES.register(modBus);
        BuildCreativeModeTabContentsEvent.getBus(modBus).addListener(ForgeRegistration::addCreative);

        ForgeRegistration.register();
        ForgeEvents.register();

        // Touching the class is what builds the channel; it is a static field rather than an event
        // handler because nothing it registers needs a loaded registry.
        ForgePayloads.channel();
        ForgePackets.bind();
        ForgeConfig.bind();

        // SERVER config: every value changes world behaviour rather than presentation, so it
        // belongs to whoever runs the world. Forge keeps registerConfig on the loading context
        // rather than on the container, and takes the spec as an IConfigSpec.
        context.registerConfig(ModConfig.Type.SERVER, ForgeConfig.SPEC);

        if (FMLEnvironment.dist == Dist.CLIENT) {
            clientInit(modBus);
        }
    }

    // Kept in its own method so the client classes are only resolved when it is actually called.
    private static void clientInit(BusGroup modBus) {
        ForgeClientHooks.register(modBus);
        ForgePayloads.onRegionSync = com.chunkconnector.client.ClientRegionCache::accept;
        ForgePayloads.onChunkDebug = com.chunkconnector.client.ClientChunkDebug::accept;
        ForgePayloads.onAdminData = com.chunkconnector.client.ClientAdminData::accept;
    }
}
