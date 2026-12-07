package com.chunkconnector.item;

import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ChunkPos;

// NeoForge's half of the wand's use hook.
//
// onItemUseFirst is a NeoForge extension method on Item - vanilla has nothing like it - so the
// override cannot live in common/. Only the wiring is here; the behaviour is in
// ChunkLinkerItem.useOnChunk, shared with every other loader.
public class NeoForgeChunkLinkerItem extends ChunkLinkerItem {

    public NeoForgeChunkLinkerItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        return useOnChunk(context.getLevel(), context.getPlayer(),
                ChunkPos.containing(context.getClickedPos()));
    }
}
