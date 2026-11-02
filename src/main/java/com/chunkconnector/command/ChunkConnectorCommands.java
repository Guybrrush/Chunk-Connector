package com.chunkconnector.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import com.chunkconnector.ChunkConnectorEvents;
import com.chunkconnector.debug.ChunkDebugTracker;

// /chunkconnector debug <true|false> [radius]
//
// Open to anyone, not operators. It shows a player the load state of the chunks around themselves,
// which is not privileged information, and gating it would put it out of reach in exactly the place
// it is most useful: a single-player world created without cheats.
public final class ChunkConnectorCommands {

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("chunkconnector")
                .then(Commands.literal("debug")
                        .then(Commands.argument("enabled", BoolArgumentType.bool())
                                .executes(context -> debug(context.getSource(),
                                        BoolArgumentType.getBool(context, "enabled"),
                                        ChunkDebugTracker.DEFAULT_RADIUS))
                                // Radius matters because a region can easily be longer than the
                                // default grid, and a map that stops short of the far end is no use
                                // for the thing you most want to check.
                                .then(Commands.argument("radius",
                                                IntegerArgumentType.integer(1, ChunkDebugTracker.MAX_RADIUS))
                                        .executes(context -> debug(context.getSource(),
                                                BoolArgumentType.getBool(context, "enabled"),
                                                IntegerArgumentType.getInteger(context, "radius")))))));
    }

    private static int debug(CommandSourceStack source, boolean enabled, int radius) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("The debug overlay belongs to a player."));
            return 0;
        }

        boolean changed = ChunkConnectorEvents.debugTracker().setWatching(player, enabled, radius);
        if (!enabled) {
            source.sendSuccess(() -> Component.literal(
                    changed ? "Chunk overlay off" : "Chunk overlay was already off."), false);
            return changed ? 1 : 0;
        }

        // The size is always reported back, which is what makes the optional argument discoverable
        // without anyone having to read the command's help.
        int span = radius * 2 + 1;
        source.sendSuccess(() -> Component.literal(
                "Chunk overlay on — " + span + "×" + span + " chunks"), false);
        return 1;
    }

    private ChunkConnectorCommands() {
    }
}
