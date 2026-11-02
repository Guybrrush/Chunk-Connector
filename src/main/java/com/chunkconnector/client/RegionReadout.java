package com.chunkconnector.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

import com.chunkconnector.ChunkConnector;
import com.chunkconnector.item.ChunkLinkerItem;

// Point at a linked chunk while holding the Linker and it says how big that region is and whose.
//
// Entirely client-side. The client already holds every region in its dimension for the highlight,
// so asking the server what you are pointing at would be a round trip for something already in
// hand - and would lag a frame or two behind the outline drawn around it.
@EventBusSubscriber(modid = ChunkConnector.MODID, value = Dist.CLIENT)
public final class RegionReadout {

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.gui == null) {
            return;
        }
        if (!(player.getMainHandItem().getItem() instanceof ChunkLinkerItem
                || player.getOffhandItem().getItem() instanceof ChunkLinkerItem)) {
            return;
        }

        ClientRegionCache.Entry region = ClientRegionCache.at(targetChunk(minecraft, player));
        if (region == null || ClientRegionCache.maxRegionSize() == 0) {
            // Nothing written for an unlinked chunk. The absence of an outline around it already
            // says so, and a line saying "not linked" every tick would be noise over the top of it.
            // Leaving it alone also lets whatever was there fade out on its own.
            return;
        }

        String text = region.chunks().size() + "/" + ClientRegionCache.maxRegionSize();
        if (!region.mine()) {
            text += " — " + region.ownerName();
        }
        // Tinted to match the outline drawn around the same region, so the number and the fence it
        // describes are visibly the same thing.
        minecraft.gui.setOverlayMessage(
                Component.literal(text).withStyle(Style.EMPTY.withColor(TextColor.fromRgb(region.colour()))),
                false);
    }

    // What you are pointing at, falling back to what you are standing in. A player checking a region
    // is as likely to be stood in it looking at the sky as aiming at a block in it.
    private static ChunkPos targetChunk(Minecraft minecraft, LocalPlayer player) {
        if (minecraft.hitResult instanceof BlockHitResult hit
                && minecraft.hitResult.getType() == HitResult.Type.BLOCK) {
            return new ChunkPos(hit.getBlockPos());
        }
        return player.chunkPosition();
    }

    private RegionReadout() {
    }
}
