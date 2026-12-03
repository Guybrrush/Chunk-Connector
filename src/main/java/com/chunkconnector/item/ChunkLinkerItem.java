package com.chunkconnector.item;

import java.util.function.Consumer;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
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

    // 1.21.5 replaced the `List<Component>` the lines used to be added to with a Consumer, and
    // added a TooltipDisplay parameter saying which parts of the tooltip the stack wants shown -
    // the data component behind hiding enchantments or attribute modifiers on a specific stack.
    //
    // These lines are the item's own instructions, not the display of a component, so there is
    // nothing in TooltipDisplay that applies to them and it is deliberately ignored. The method
    // is marked @Deprecated in Item itself without a replacement for this case; that is vanilla
    // steering callers towards components, which these are not.
    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay tooltipDisplay,
                                Consumer<Component> tooltipAdder, TooltipFlag tooltipFlag) {
        for (String key : TOOLTIP) {
            tooltipAdder.accept(Component.translatable(key).withStyle(ChatFormatting.GRAY));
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
        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }

        ChunkPos pos = ChunkPos.containing(context.getClickedPos());
        RegionEditor.link((ServerLevel) level, (ServerPlayer) player, pos,
                ChunkConnectorEvents.activator());
        return InteractionResult.SUCCESS;
    }
}
