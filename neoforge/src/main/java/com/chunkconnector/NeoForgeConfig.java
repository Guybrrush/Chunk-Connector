package com.chunkconnector;

import net.neoforged.neoforge.common.ModConfigSpec;

// Server-side config. Everything here affects world behaviour rather than presentation, so it
// belongs to the server and is not something a client can disagree about.
public class NeoForgeConfig {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();


    public static final ModConfigSpec.EnumValue<Config.AccessMode> ACCESS_MODE = BUILDER
            .comment("Who may create and remove linked regions.",
                    "EVERYONE  - " + Config.AccessMode.EVERYONE.summary(),
                    "OWNER     - " + Config.AccessMode.OWNER.summary(),
                    "OPS_ONLY  - " + Config.AccessMode.OPS_ONLY.summary())
            // No worldRestart()/gameRestart(), which leaves the spec at RestartType.NONE - that is
            // what lets /ckc access update the cached value immediately rather than writing a file
            // nothing re-reads until the world is reloaded.
            .defineEnum("accessMode", Config.AccessMode.OWNER);

    // The master switch, for taking the mod out of the picture without taking the regions with it.
    //
    // Turning this off stops regions being held up and nothing else: every region stays stored,
    // stays drawn, and stays editable, so turning it back on resumes exactly where it left off.
    // That is the point - the use for this is answering "is Chunk Connector doing this?" on a
    // server, and an answer that costs the players their regions is not one anyone will use.
    public static final ModConfigSpec.BooleanValue REGIONS_ENABLED = BUILDER
            .comment("Whether linked regions are actually held loaded.",
                    "Turning this off keeps every region exactly as it is; they simply stop being",
                    "loaded until it is turned back on.")
            .define("regionsEnabled", true);

    // A cap is necessary rather than merely tidy: every chunk in an active region is a chunk being
    // kept loaded, and nothing stops a player chaining adjacent chunks across the world. Contiguity
    // bounds the SHAPE but not the size.
    public static final ModConfigSpec.IntValue MAX_REGION_SIZE = BUILDER
            .comment("Maximum number of chunks in a single linked region.",
                    "A machine large enough to need more than this is probably better split up.")
            .defineInRange("maxRegionSize", 32, 1, 256);

    // The other cap: on everything one player has linked, rather than on any one of their regions.
    //
    // maxRegionSize bounds a machine. This bounds a player, and the two answer different questions:
    // a 32 chunk ceiling per region does not stop someone linking twenty regions of thirty-two.
    // Nothing about the shape of an edit can express "you have had your share", so this is a
    // second, independent ceiling rather than a refinement of the first.
    //
    // Per player and not per server deliberately. A server-wide total is the fairer-sounding
    // number and the worse one to live with: it is first-come-first-served, so the first player to
    // link a large build spends everyone else's allowance, and the only way to free any is to ask
    // them to give it up. A per-player cap is the same protection with the cost landing on whoever
    // incurred it.
    //
    // Counted across every dimension, because what it limits is one player's total footprint, and
    // a chunk held in the Nether is as expensive as one held in the overworld.
    //
    // -1 (no limit) by default. The right number depends entirely on hardware and player count,
    // and a default guess would be wrong for nearly everyone - too low and it refuses links on a
    // machine that could easily afford them, too high and it is a limit in name only. Operators who
    // need a ceiling know what theirs is.
    //
    // Lowering it never touches regions that already exist. A cap that deleted work when an
    // operator edited a config file would be a trap; this only refuses NEW links while a player is
    // over, and the excess drains as they unlink things themselves.
    //
    // No exemption for operators, matching maxRegionSize, which has none either. An operator who
    // wants more raises the number; an operator who is quietly unbounded cannot tell whether the
    // limit they set is one anybody can work within.
    public static final ModConfigSpec.IntValue MAX_CHUNKS_PER_PLAYER = BUILDER
            .comment("Maximum number of linked chunks one player may hold in total, across all of",
                    "their regions and every dimension.",
                    "-1 for no limit.",
                    "Lowering this does not remove existing regions; it only refuses new links",
                    "while a player is over.")
            .defineInRange("maxChunksPerPlayer", -1, -1, Integer.MAX_VALUE);

    // How far beyond simulation distance a player must be before a region starts waking up.
    //
    // This margin is what makes the whole thing work, and it is not a performance tuning knob.
    // Chunks are brought up INERT and only start ticking once they are all present; if the wake-up
    // only began when a player was already in range, the first chunk would receive the player's own
    // ticket - and start ticking - while the rest were still loading. The margin buys the time to
    // have everything ready BEFORE that happens, so the whole region can start on one tick.
    //
    // Too small and the race returns. Costing almost nothing (inert chunks burn no tick time), so
    // err generous.
    public static final ModConfigSpec.IntValue PRELOAD_MARGIN = BUILDER
            .comment("Extra chunks beyond simulation distance at which a region begins loading.",
                    "Raise this if regions are still starting ragged; inert chunks cost almost nothing.")
            .defineInRange("preloadMarginChunks", 4, 1, 32);

    public static final ModConfigSpec SPEC = BUILDER.build();

    // Hand these values to the shared code, which knows nothing about ModConfigSpec.
    //
    // Bound rather than copied: /ckc access and /ckc enable change the live value, and a snapshot
    // taken at startup would leave the region code acting on the old one until a restart.
    public static void bind() {
        Config.ACCESS_MODE.bind(ACCESS_MODE::get, ACCESS_MODE::set, ACCESS_MODE::save);
        Config.REGIONS_ENABLED.bind(REGIONS_ENABLED::get, REGIONS_ENABLED::set, REGIONS_ENABLED::save);
        Config.MAX_REGION_SIZE.bind(MAX_REGION_SIZE::get, MAX_REGION_SIZE::set, MAX_REGION_SIZE::save);
        Config.MAX_CHUNKS_PER_PLAYER.bind(
                MAX_CHUNKS_PER_PLAYER::get, MAX_CHUNKS_PER_PLAYER::set, MAX_CHUNKS_PER_PLAYER::save);
        Config.PRELOAD_MARGIN.bind(PRELOAD_MARGIN::get, PRELOAD_MARGIN::set, PRELOAD_MARGIN::save);
    }
}
