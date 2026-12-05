package com.chunkconnector;

import net.minecraftforge.common.ForgeConfigSpec;

// Forge's half of the Config seam. ModConfigSpec on NeoForge is this class, forked: the builder
// calls, the value types and the get/set/save surface are the same, so the only difference between
// this file and NeoForgeConfig is the import and the class name.
//
// The comments and the defaults are deliberately identical to NeoForge's. They are what a player
// reads in their own config file, and a value that silently defaults differently per loader would
// be a behaviour difference nobody would think to look for.
public class ForgeConfig {

    private static final ForgeConfigSpec.Builder BUILDER = new ForgeConfigSpec.Builder();

    public static final ForgeConfigSpec.EnumValue<Config.AccessMode> ACCESS_MODE = BUILDER
            .comment("Who may create and remove linked regions.",
                    "EVERYONE  - " + Config.AccessMode.EVERYONE.summary(),
                    "OWNER     - " + Config.AccessMode.OWNER.summary(),
                    "OPS_ONLY  - " + Config.AccessMode.OPS_ONLY.summary())
            .defineEnum("accessMode", Config.AccessMode.OWNER);

    public static final ForgeConfigSpec.BooleanValue REGIONS_ENABLED = BUILDER
            .comment("Whether linked regions are actually held loaded.",
                    "Turning this off keeps every region exactly as it is; they simply stop being",
                    "loaded until it is turned back on.")
            .define("regionsEnabled", true);

    public static final ForgeConfigSpec.IntValue MAX_REGION_SIZE = BUILDER
            .comment("Maximum number of chunks in a single linked region.",
                    "A machine large enough to need more than this is probably better split up.")
            .defineInRange("maxRegionSize", 32, 1, 256);

    public static final ForgeConfigSpec.IntValue MAX_CHUNKS_PER_PLAYER = BUILDER
            .comment("Maximum number of linked chunks one player may hold in total, across all of",
                    "their regions and every dimension.",
                    "-1 for no limit.",
                    "Lowering this does not remove existing regions; it only refuses new links",
                    "while a player is over.")
            .defineInRange("maxChunksPerPlayer", -1, -1, Integer.MAX_VALUE);

    public static final ForgeConfigSpec.IntValue PRELOAD_MARGIN = BUILDER
            .comment("Extra chunks beyond simulation distance at which a region begins loading.",
                    "Raise this if regions are still starting ragged; inert chunks cost almost nothing.")
            .defineInRange("preloadMarginChunks", 4, 1, 32);

    public static final ForgeConfigSpec SPEC = BUILDER.build();

    public static void bind() {
        Config.ACCESS_MODE.bind(ACCESS_MODE::get, ACCESS_MODE::set, ACCESS_MODE::save);
        Config.REGIONS_ENABLED.bind(REGIONS_ENABLED::get, REGIONS_ENABLED::set, REGIONS_ENABLED::save);
        Config.MAX_REGION_SIZE.bind(MAX_REGION_SIZE::get, MAX_REGION_SIZE::set, MAX_REGION_SIZE::save);
        Config.MAX_CHUNKS_PER_PLAYER.bind(
                MAX_CHUNKS_PER_PLAYER::get, MAX_CHUNKS_PER_PLAYER::set, MAX_CHUNKS_PER_PLAYER::save);
        Config.PRELOAD_MARGIN.bind(PRELOAD_MARGIN::get, PRELOAD_MARGIN::set, PRELOAD_MARGIN::save);
    }
}
