package com.chunkconnector;


import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;

import com.chunkconnector.platform.NeoForgePackets;


// Chunk Connector: link adjacent chunks into a region that loads and unloads as one unit.
//
// THE PROBLEM, stated once so the rest of the codebase can refer back to it. Chunks start and
// stop ticking independently; a machine built across a chunk border does not. Minecraft also has
// more than one "loaded" state - a chunk can hold its blocks and block entities while ticking
// none of them - so a machine's halves can sit in genuinely different states at the same moment.
// When that happens, whichever half is still ticking runs blind against a frozen counterpart: a
// sequencer counts out instructions its driven assembly never performed, or a rotating part keeps
// turning with nothing left to tell it to stop. Nothing re-syncs afterwards, so the error is
// permanent.
//
// This is not specific to any one mod. It is a property of chunk loading, and it shows up
// wherever a machine spans a border and relies on its parts keeping step.
//
// THE APPROACH: a region is brought up with every chunk inert, and only begins ticking once all
// of them are present - all on the same tick. On the way out they stop together too. Nothing ever
// ticks against a frozen neighbour, so the desync has no window to occur in.
//
// WHAT THIS IS NOT: a chunkloader. A region holds chunks only while a player is near enough that
// they were about to load anyway, and releases everything once nobody is around. Away from
// players it costs nothing, which is what makes it defensible on servers where conventional
// always-on loaders are not.
@Mod(ModInfo.MODID)
public class ChunkConnector {

    public ChunkConnector(IEventBus modEventBus, ModContainer modContainer) {
        Registration.register(modEventBus);
        // Hand the loader-specific halves to the shared code before anything can use them. Both
        // are reached from the first server tick, which is long after this.
        NeoForgePackets.bindCommon();
        NeoForgeConfig.bind();
        // SERVER config: every value here changes world behaviour rather than presentation, so it
        // belongs to whoever is running the world and is not something a client can disagree about.
        modContainer.registerConfig(ModConfig.Type.SERVER, NeoForgeConfig.SPEC);
    }
}
