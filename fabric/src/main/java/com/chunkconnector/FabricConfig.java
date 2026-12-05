package com.chunkconnector;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

/**
 * Fabric's half of the config, written by hand because Fabric API does not have a config system.
 *
 * <p>NeoForge and Forge both hand over a spec builder with comments, ranges and a TOML file, and
 * both put a SERVER-type config inside the world folder so a server owner's settings travel with
 * their save. There is no Fabric equivalent of any of that, so this class reproduces the parts that
 * are load-bearing and says so where it cannot.
 *
 * <p>THE RANGES ARE ENFORCED HERE, not by the file format. On the other two loaders
 * {@code defineInRange} rejects an out-of-bounds value before the mod ever sees it; here nothing
 * would, so {@link #clamp} does it on the way in from disk AND on the way in from a setter. Without
 * that, the admin screen on Fabric would accept a region size of 10000 that the same screen refuses
 * on NeoForge, and the divergence would only show up as a server dying under a preload.
 *
 * <p>The file lives at {@code <world>/serverconfig/chunkconnector-server.json} to match where Forge
 * and NeoForge put theirs. JSON rather than TOML because Gson ships with Minecraft and a TOML
 * parser does not: the format is not the point, the location and the clamping are.
 */
public final class FabricConfig {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static Config.AccessMode accessMode = Config.AccessMode.OWNER;
    private static boolean regionsEnabled = true;
    private static int maxRegionSize = 32;
    private static int maxChunksPerPlayer = -1;
    private static int preloadMargin = 4;

    // Null until a server starts. A setter firing before then would be a bug in the caller, not
    // something to paper over, so save() complains rather than guessing a path.
    private static Path file;

    public static void bind() {
        Config.ACCESS_MODE.bind(() -> accessMode, value -> {
            accessMode = value;
        }, FabricConfig::save);
        Config.REGIONS_ENABLED.bind(() -> regionsEnabled, value -> {
            regionsEnabled = value;
        }, FabricConfig::save);
        Config.MAX_REGION_SIZE.bind(() -> maxRegionSize, value -> {
            maxRegionSize = clamp("maxRegionSize", value, 1, 256);
        }, FabricConfig::save);
        Config.MAX_CHUNKS_PER_PLAYER.bind(() -> maxChunksPerPlayer, value -> {
            maxChunksPerPlayer = value;
        }, FabricConfig::save);
        Config.PRELOAD_MARGIN.bind(() -> preloadMargin, value -> {
            preloadMargin = clamp("preloadMarginChunks", value, 1, 32);
        }, FabricConfig::save);
    }

    /**
     * Called when the server is starting, which is the first moment the world path exists. Missing
     * file means first run: the defaults above are already correct, and save() writes them out so
     * the owner has something to edit.
     */
    public static void load(MinecraftServer server) {
        file = server.getWorldPath(LevelResource.ROOT)
                .resolve("serverconfig")
                .resolve("chunkconnector-server.json");
        if (!Files.exists(file)) {
            save();
            return;
        }
        try {
            JsonObject json = JsonParser.parseString(
                    Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            accessMode = readAccessMode(json);
            regionsEnabled = json.has("regionsEnabled")
                    ? json.get("regionsEnabled").getAsBoolean() : regionsEnabled;
            maxRegionSize = clamp("maxRegionSize", json.has("maxRegionSize")
                    ? json.get("maxRegionSize").getAsInt() : maxRegionSize, 1, 256);
            maxChunksPerPlayer = json.has("maxChunksPerPlayer")
                    ? json.get("maxChunksPerPlayer").getAsInt() : maxChunksPerPlayer;
            preloadMargin = clamp("preloadMarginChunks", json.has("preloadMarginChunks")
                    ? json.get("preloadMarginChunks").getAsInt() : preloadMargin, 1, 32);
        } catch (IOException | RuntimeException e) {
            // A broken file must not stop a server booting. The built-in defaults are all sane, so
            // say loudly what happened and carry on with them rather than refusing to start.
            ModInfo.LOGGER.error("Could not read {} - carrying on with the built-in defaults", file, e);
        }
    }

    private static Config.AccessMode readAccessMode(JsonObject json) {
        if (!json.has("accessMode")) {
            return accessMode;
        }
        String raw = json.get("accessMode").getAsString();
        for (Config.AccessMode mode : Config.AccessMode.values()) {
            if (mode.name().equalsIgnoreCase(raw)) {
                return mode;
            }
        }
        ModInfo.LOGGER.error("accessMode in {} is '{}', which is not one of {} - using {}",
                file, raw, java.util.Arrays.toString(Config.AccessMode.values()), accessMode);
        return accessMode;
    }

    private static int clamp(String name, int value, int min, int max) {
        if (value < min || value > max) {
            ModInfo.LOGGER.warn("{} was {}, which is outside [{}, {}] - clamping. NeoForge and Forge "
                    + "refuse this value outright; Fabric has no spec to refuse it with", name, value,
                    min, max);
            return Math.max(min, Math.min(max, value));
        }
        return value;
    }

    private static void save() {
        if (file == null) {
            ModInfo.LOGGER.error("A config value was changed before any server started, so there is "
                    + "no world folder to save it into - the change is in memory only");
            return;
        }
        JsonObject json = new JsonObject();
        json.addProperty("accessMode", accessMode.name());
        json.addProperty("regionsEnabled", regionsEnabled);
        json.addProperty("maxRegionSize", maxRegionSize);
        json.addProperty("maxChunksPerPlayer", maxChunksPerPlayer);
        json.addProperty("preloadMarginChunks", preloadMargin);
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(json) + System.lineSeparator(),
                    StandardCharsets.UTF_8);
        } catch (IOException e) {
            ModInfo.LOGGER.error("Could not write {} - the change is in memory only", file, e);
        }
    }

    private FabricConfig() {
    }
}
