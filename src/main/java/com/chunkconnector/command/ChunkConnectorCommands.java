package com.chunkconnector.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import com.chunkconnector.ChunkConnectorEvents;

// /chunkconnector debug <true|false>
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
                                        BoolArgumentType.getBool(context, "enabled"))))));
    }

    private static int debug(CommandSourceStack source, boolean enabled) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("The debug overlay belongs to a player."));
            return 0;
        }

        boolean changed = ChunkConnectorEvents.debugTracker().setWatching(player, enabled);
        if (!changed) {
            source.sendSuccess(() -> Component.literal(
                    "Chunk overlay was already " + (enabled ? "on" : "off") + "."), false);
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Chunk overlay " + (enabled ? "on" : "off")), false);
        return 1;
    }

    private ChunkConnectorCommands() {
    }
}
