package com.chunkconnector.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

import java.util.Collection;
import java.util.Locale;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;

import com.chunkconnector.ChunkConnectorEvents;
import com.chunkconnector.Config;
import com.chunkconnector.admin.AdminService;
import com.chunkconnector.debug.ChunkDebugTracker;
import com.chunkconnector.region.ChunkRegion;
import com.chunkconnector.region.RegionEditor;
import com.chunkconnector.region.RegionStore;

// /ckc map on [radius] | off
// /ckc inspect [radius]
// /ckc admin_panel
// /ckc access [everyone | owner | ops_only]
// /ckc regions [enable | disable]
//
// on and off are literals rather than a boolean argument, so tab completion offers the two words
// that actually mean something here instead of true and false.
public final class ChunkConnectorCommands {

    // The op gate for the three subcommands that change what the mod does for everyone.
    //
    // 1.21.11 replaced `source.hasPermission(2)` with a named permission tested through a
    // `PermissionCheck`, built once here because Brigadier calls `requires` on every suggestion
    // for every player. `Permissions.COMMANDS_GAMEMASTER` is `HasCommandLevel(GAMEMASTERS)`,
    // which is level 2 — the same question the old call asked, and the same one AdminService and
    // RegionEditor ask through the player's own PermissionSet.
    private static final PermissionCheck OPERATOR =
            new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER);

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("ckc")
                .then(map())
                .then(inspect())
                .then(adminPanel())
                .then(access())
                .then(regions()));
    }

    // The chunk map, as text.
    //
    // The overlay answers the same question and answers it better for a human - but a square of
    // colour cannot be asserted on, logged, or diffed between two runs, and those are exactly the
    // things a test of this mod needs. Both read ChunkDebugTracker.stateAt, so the printed grid and
    // the drawn one cannot disagree; if they ever appear to, one of the two is the bug.
    //
    // Anyone may run it, matching the map. It reveals nothing the overlay does not already show.
    private static LiteralArgumentBuilder<CommandSourceStack> inspect() {
        return Commands.literal("inspect")
                .executes(context -> inspect(context.getSource(), INSPECT_DEFAULT_RADIUS))
                .then(Commands.argument("radius",
                                IntegerArgumentType.integer(0, INSPECT_MAX_RADIUS))
                        .executes(context -> inspect(context.getSource(),
                                IntegerArgumentType.getInteger(context, "radius"))));
    }

    // Smaller than the overlay's, because this goes to chat a line at a time. 9x9 is enough to hold
    // a region and the border it ticks.
    private static final int INSPECT_DEFAULT_RADIUS = 4;
    private static final int INSPECT_MAX_RADIUS = 8;

    private static final char[] STATE_CHARS = { '.', 'L', 'B', 'E' };

    private static int inspect(CommandSourceStack source, int radius) throws CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        ServerLevel level = player.level();
        ChunkDebugTracker tracker = ChunkConnectorEvents.debugTracker();
        ChunkPos centre = player.chunkPosition();

        send(source, "inspect centre=" + centre.x() + "," + centre.z()
                + " dim=" + level.dimension().identifier()
                + " radius=" + radius
                + " legend=.:unloaded L:loaded B:block E:entity");

        for (int chunkZ = centre.z() - radius; chunkZ <= centre.z() + radius; chunkZ++) {
            StringBuilder row = new StringBuilder();
            for (int chunkX = centre.x() - radius; chunkX <= centre.x() + radius; chunkX++) {
                row.append(STATE_CHARS[tracker.stateAt(level, chunkX, chunkZ)]);
            }
            send(source, "z=" + chunkZ + " " + row);
        }

        // Every region in the dimension, not only those inside the grid. The question a test most
        // wants answered is about a region it has deliberately walked away from, which is precisely
        // the one that will not be on screen.
        int index = 0;
        Collection<ChunkRegion> regions = RegionStore.get(level).regions();
        for (ChunkRegion region : regions) {
            int[] counts = new int[STATE_CHARS.length];
            for (ChunkPos pos : region.chunks()) {
                counts[tracker.stateAt(level, pos.x(), pos.z())]++;
            }
            send(source, "region " + (++index) + "/" + regions.size()
                    + " owner=" + RegionEditor.resolveName(level, region.owner())
                    + " chunks=" + region.size()
                    + " unloaded=" + counts[0]
                    + " loaded=" + counts[1]
                    + " block=" + counts[2]
                    + " entity=" + counts[3]);
        }
        if (regions.isEmpty()) {
            send(source, "no regions in this dimension");
        }
        return 1;
    }

    // Prefixed and unformatted on purpose: this output is read by scripts as often as by people.
    private static void send(CommandSourceStack source, String line) {
        source.sendSuccess(() -> Component.literal("[ckc] " + line), false);
    }

    // Operators only: it changes what the mod does for everyone on the server.
    private static LiteralArgumentBuilder<CommandSourceStack> regions() {
        return Commands.literal("regions")
                .requires(Commands.hasPermission(OPERATOR))
                .executes(context -> reportRegions(context.getSource()))
                .then(Commands.literal("enable").executes(context -> setRegions(context.getSource(), true)))
                .then(Commands.literal("disable").executes(context -> setRegions(context.getSource(), false)));
    }

    private static int reportRegions(CommandSourceStack source) {
        boolean enabled = Config.REGIONS_ENABLED.get();
        source.sendSuccess(() -> Component.literal(enabled
                ? "Regions are being held loaded."
                : "Regions are stored but not being held loaded."), false);
        return 1;
    }

    private static int setRegions(CommandSourceStack source, boolean enabled) {
        if (Config.REGIONS_ENABLED.get() == enabled) {
            source.sendSuccess(() -> Component.literal(
                    "Regions were already " + (enabled ? "enabled" : "disabled") + "."), false);
            return 0;
        }
        Config.REGIONS_ENABLED.set(enabled);
        Config.REGIONS_ENABLED.save();

        // Says what was NOT done as well as what was, because the whole reason to reach for this
        // is fear of losing the regions.
        source.sendSuccess(() -> Component.literal(enabled
                ? "Regions enabled — they will be held loaded again from the next tick."
                : "Regions disabled — every region is kept, they are just no longer held loaded."), true);
        return 1;
    }

    // Operators only: this is server policy, not a personal preference.
    //
    // The modes are enumerated from AccessMode rather than written out, so a mode added later turns
    // up here as a completion without anyone remembering to add it.
    private static LiteralArgumentBuilder<CommandSourceStack> access() {
        LiteralArgumentBuilder<CommandSourceStack> node = Commands.literal("access")
                .requires(Commands.hasPermission(OPERATOR))
                .executes(context -> reportAccess(context.getSource()));
        for (Config.AccessMode mode : Config.AccessMode.values()) {
            node.then(Commands.literal(mode.name().toLowerCase(Locale.ROOT))
                    .executes(context -> setAccess(context.getSource(), mode)));
        }
        return node;
    }

    private static int reportAccess(CommandSourceStack source) {
        Config.AccessMode mode = Config.ACCESS_MODE.get();
        source.sendSuccess(() -> Component.literal("Access: " + mode.name() + " — " + mode.summary()), false);
        return 1;
    }

    private static int setAccess(CommandSourceStack source, Config.AccessMode mode) {
        if (Config.ACCESS_MODE.get() == mode) {
            source.sendSuccess(() -> Component.literal("Access was already " + mode.name() + "."), false);
            return 0;
        }
        Config.ACCESS_MODE.set(mode);
        // Written through to the world's serverconfig file, so the change survives a restart rather
        // than quietly reverting the next time the world loads.
        Config.ACCESS_MODE.save();

        // Broadcast to operators: it changes what every player on the server is allowed to do, so
        // the other admins should see it happen.
        source.sendSuccess(() -> Component.literal("Access: " + mode.name() + " — " + mode.summary()), true);
        return 1;
    }

    // Open to anyone. It shows a player the load state of the chunks around themselves, which is
    // not privileged information, and gating it would put it out of reach in exactly the place it
    // is most useful: a single-player world created without cheats.
    private static LiteralArgumentBuilder<CommandSourceStack> map() {
        return Commands.literal("map")
                .then(Commands.literal("on")
                        .executes(context -> map(context.getSource(), true, ChunkDebugTracker.DEFAULT_RADIUS))
                        // A region is easily longer than the default grid, and a map that stops
                        // short of the far end is no use for the thing you most want to check.
                        .then(Commands.argument("radius",
                                        IntegerArgumentType.integer(1, ChunkDebugTracker.MAX_RADIUS))
                                .executes(context -> map(context.getSource(), true,
                                        IntegerArgumentType.getInteger(context, "radius")))))
                .then(Commands.literal("off")
                        .executes(context -> map(context.getSource(), false, ChunkDebugTracker.DEFAULT_RADIUS)));
    }

    // Operators only, and checked again on every action the panel sends. This one does show other
    // players' holdings and can delete them.
    //
    // No on/off: it opens a modal screen, which closes with Escape like every other screen in the
    // game. A command to close something you can already close is a second way to do the same
    // thing, and the wrong one to reach for.
    private static LiteralArgumentBuilder<CommandSourceStack> adminPanel() {
        return Commands.literal("admin_panel")
                .requires(Commands.hasPermission(OPERATOR))
                .executes(context -> adminPanel(context.getSource()));
    }

    private static int map(CommandSourceStack source, boolean enabled, int radius) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("The chunk map belongs to a player."));
            return 0;
        }

        boolean changed = ChunkConnectorEvents.debugTracker().setWatching(player, enabled, radius);
        if (!enabled) {
            source.sendSuccess(() -> Component.literal(
                    changed ? "Chunk map off" : "Chunk map was already off."), false);
            return changed ? 1 : 0;
        }

        // The size is always reported back, which is what makes the optional argument discoverable
        // without anyone having to read the command's help.
        int span = radius * 2 + 1;
        source.sendSuccess(() -> Component.literal("Chunk map on — " + span + "×" + span + " chunks"), false);
        return 1;
    }

    private static int adminPanel(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("The admin panel belongs to a player."));
            return 0;
        }
        AdminService.open(player);
        return 1;
    }

    private ChunkConnectorCommands() {
    }
}
