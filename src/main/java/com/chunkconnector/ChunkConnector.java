package com.chunkconnector;

import com.mojang.logging.LogUtils;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;

import org.slf4j.Logger;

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
@Mod(ChunkConnector.MODID)
public class ChunkConnector {
    public static final String MODID = "chunkconnector";
    public static final Logger LOGGER = LogUtils.getLogger();

    public ChunkConnector(IEventBus modEventBus, ModContainer modContainer) {
        Registration.register(modEventBus);
        // SYNCED config: every value here changes world behaviour rather than presentation, so it
        // belongs to whoever is running the world and is not something a client can disagree about.
        //
        // 26.3 IS THE FIRST RUNG BROKEN BY NEOFORGE RATHER THAN MINECRAFT. ModConfig.Type went from
        // {COMMON, CLIENT, SERVER, STARTUP} to {LOCAL, CLIENT, SYNCED, STARTUP} - the axis is now
        // "is it synchronised" rather than "which side owns it". SERVER is SYNCED: same ordinal,
        // same two-path loading (instance-wide config/ as primary, the world's serverconfig/ as an
        // override), and NeoForge's own javadoc still calls Type.SYNCED "server configs". NeoForge
        // moved its own server config to SYNCED in the same release.
        //
        // It is a rename with a user-visible edge. ModConfig.Type.extension() is name().toLowerCase(),
        // and the file is <modid>-<extension>.toml, so this config is chunkconnector-synced.toml here
        // and was chunkconnector-server.toml below. The loader has no migration for that - checked,
        // not assumed - so an existing file is not read and a fresh one is written with defaults. A
        // server operator upgrading across this boundary has to rename the file by hand.
        modContainer.registerConfig(ModConfig.Type.SYNCED, Config.SPEC);
    }
}
