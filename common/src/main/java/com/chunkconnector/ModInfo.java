package com.chunkconnector;

import com.mojang.logging.LogUtils;

import org.slf4j.Logger;

// The mod's identity, in common so that shared code does not have to reach into a loader class for
// it. The id is also what every ResourceLocation in the mod is namespaced with, so it has to be
// the same string in all three jars.
public final class ModInfo {
    public static final String MODID = "chunkconnector";
    public static final Logger LOGGER = LogUtils.getLogger();

    private ModInfo() {
    }
}
