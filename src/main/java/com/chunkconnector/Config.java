package com.chunkconnector;

import net.neoforged.neoforge.common.ModConfigSpec;

// Server-side config. Everything here affects world behaviour rather than presentation, so it
// belongs to the server and is not something a client can disagree about.
public class Config {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    // Who may create and remove regions.
    //
    // Note the deliberately missing combination: "players may create, only operators may remove".
    // That state is unreachable on purpose - it leaves players able to make mistakes they cannot
    // undo, which fills the world with junk regions and turns every cleanup into an admin ticket.
    // Either players manage their own regions or the whole feature is operator-managed.
    public enum AccessMode {
        // Anyone may create, and anyone may remove anyone's.
        EVERYONE("anyone creates, anyone removes"),
        // Anyone may create; only the owner (or an operator) may remove. The sensible default.
        OWNER("anyone creates, only the owner or an operator removes"),
        // Operators only, for both. For curated servers that want regions around their own public
        // builds without players making their own.
        OPS_ONLY("operators only, for both");

        private final String summary;

        AccessMode(String summary) {
            this.summary = summary;
        }

        // Used for both the config file comment and what /ckc access prints, so the explanation a
        // server owner reads in the file is the one the command gives them.
        public String summary() {
            return summary;
        }
    }

    public static final ModConfigSpec.EnumValue<AccessMode> ACCESS_MODE = BUILDER
            .comment("Who may create and remove linked regions.",
                    "EVERYONE  - " + AccessMode.EVERYONE.summary(),
                    "OWNER     - " + AccessMode.OWNER.summary(),
                    "OPS_ONLY  - " + AccessMode.OPS_ONLY.summary())
            // No worldRestart()/gameRestart(), which leaves the spec at RestartType.NONE - that is
            // what lets /ckc access update the cached value immediately rather than writing a file
            // nothing re-reads until the world is reloaded.
            .defineEnum("accessMode", AccessMode.OWNER);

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
}
