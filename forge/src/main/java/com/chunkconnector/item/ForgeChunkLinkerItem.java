package com.chunkconnector.item;

import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ChunkPos;

// Forge's half of the wand's use hook.
//
// onItemUseFirst is a Forge-FAMILY extension method on Item - it exists on both Forge and NeoForge
// and on neither vanilla nor Fabric - so the override cannot live in common/. This file is
// therefore character-for-character what NeoForgeChunkLinkerItem is, which is the clearest possible
// statement of where the two loaders still agree. Only the wiring is here; the behaviour is in
// ChunkLinkerItem.useOnChunk, shared with every loader including Fabric, which reaches it from
// UseBlockCallback instead.
public class ForgeChunkLinkerItem extends ChunkLinkerItem {

    public ForgeChunkLinkerItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        return useOnChunk(context.getLevel(), context.getPlayer(),
                ChunkPos.containing(context.getClickedPos()));
    }
}
