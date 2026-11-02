package com.chunkconnector.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;

import java.util.Locale;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import com.chunkconnector.ChunkConnectorEvents;
import com.chunkconnector.Config;
import com.chunkconnector.admin.AdminService;
import com.chunkconnector.debug.ChunkDebugTracker;

// /ckc map on [radius] | off
// /ckc admin_panel on | off
// /ckc access [everyone | owner | ops_only]
//
// on and off are literals rather than a boolean argument, so tab completion offers the two words
// that actually mean something here instead of true and false.
public final class ChunkConnectorCommands {

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("ckc")
                .then(map())
                .then(adminPanel())
                .then(access()));
    }

    // Operators only: this is server policy, not a personal preference.
    //
    // The modes are enumerated from AccessMode rather than written out, so a mode added later turns
    // up here as a completion without anyone remembering to add it.
    private static LiteralArgumentBuilder<CommandSourceStack> access() {
        LiteralArgumentBuilder<CommandSourceStack> node = Commands.literal("access")
                .requires(source -> source.hasPermission(2))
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
    private static LiteralArgumentBuilder<CommandSourceStack> adminPanel() {
        return Commands.literal("admin_panel")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("on").executes(context -> adminPanel(context.getSource(), true)))
                .then(Commands.literal("off").executes(context -> adminPanel(context.getSource(), false)));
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

    private static int adminPanel(CommandSourceStack source, boolean open) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("The admin panel belongs to a player."));
            return 0;
        }
        if (open) {
            AdminService.open(player);
        } else {
            AdminService.close(player);
        }
        return 1;
    }

    private ChunkConnectorCommands() {
    }
}
