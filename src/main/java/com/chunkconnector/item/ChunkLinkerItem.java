package com.chunkconnector.item;

import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

import com.chunkconnector.ChunkConnectorEvents;
import com.chunkconnector.region.RegionEditor;

// The linking wand. Right-click adds a chunk, left-click removes it (handled in
// ChunkConnectorEvents, since left-click is an attack rather than an item use).
//
// onItemUseFirst, NOT useOn. Vanilla runs the BLOCK's interaction before the item's, so a normal
// useOn wand would open the chest or machine GUI you were pointing at instead of linking the
// chunk - and the chunks worth linking are precisely the ones full of such blocks. NeoForge's
// hook documents itself as "called when the item is used, before the block is activated", which
// is exactly the priority a wand needs.
public class ChunkLinkerItem extends Item {

    // The rules live here rather than in chat.
    //
    // Everything this explains - that regions must touch, that removing a middle chunk splits one,
    // that a live region keeps a one chunk border ticking - is a thing a player needs to understand
    // once, not be told every time they click. Saying it on each action was noise; saying it here
    // means it can be read deliberately, and re-read.
    private static final String[] TOOLTIP = {
            "tooltip.chunkconnector.chunk_linker.use",
            "tooltip.chunkconnector.chunk_linker.remove",
            "tooltip.chunkconnector.chunk_linker.contiguous",
            "tooltip.chunkconnector.chunk_linker.split",
            "tooltip.chunkconnector.chunk_linker.border",
            "tooltip.chunkconnector.chunk_linker.rights"
    };

    public ChunkLinkerItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context,
                                List<Component> tooltipComponents, TooltipFlag tooltipFlag) {
        for (String key : TOOLTIP) {
            tooltipComponents.add(Component.translatable(key).withStyle(ChatFormatting.GRAY));
        }
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        Level level = context.getLevel();
        Player player = context.getPlayer();
        if (player == null) {
            return InteractionResult.PASS;
        }
        // Consumed on both sides so the client doesn't also run the block's own interaction and
        // briefly open a GUI that the server never agreed to.
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }

        ChunkPos pos = new ChunkPos(context.getClickedPos());
        RegionEditor.link((ServerLevel) level, (ServerPlayer) player, pos,
                ChunkConnectorEvents.activator());
        return InteractionResult.SUCCESS;
    }
}
