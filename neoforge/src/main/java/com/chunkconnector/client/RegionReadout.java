package com.chunkconnector.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

import com.chunkconnector.ModInfo;
import com.chunkconnector.ChunkConnector;
import com.chunkconnector.item.ChunkLinkerItem;

// Point at a linked chunk while holding the Linker and it says how big that region is and whose.
//
// Drawn just under the crosshair, in its own space, rather than through the action bar. The action
// bar is shared ground - item names, other mods, the game's own messages - and something that wants
// to be on screen continuously has no business sitting there. Under the crosshair it is also where
// the player is already looking, which is the point of a readout about what they are looking at.
//
// Entirely client-side. The client already holds every region in its dimension for the highlight,
// so asking the server what you are pointing at would be a round trip for something already in
// hand - and would lag a frame or two behind the outline drawn around it.
@EventBusSubscriber(modid = ModInfo.MODID, value = Dist.CLIENT)
public final class RegionReadout {

    // Clear of the crosshair, which is 15 pixels tall and centred.
    private static final int BELOW_CROSSHAIR = 12;

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return;
        }
        if (!(player.getMainHandItem().getItem() instanceof ChunkLinkerItem
                || player.getOffhandItem().getItem() instanceof ChunkLinkerItem)) {
            return;
        }

        ClientRegionCache.Entry region = ClientRegionCache.at(targetChunk(minecraft, player));
        if (region == null || ClientRegionCache.maxRegionSize() == 0) {
            // Nothing drawn for an unlinked chunk. The absence of an outline around it already says
            // so, and a permanent "not linked" under the crosshair would be in the way.
            return;
        }

        // The owner is always named, including your own regions. Leaving it off yours would make
        // the line mean two different things depending on who linked the chunk, and on a
        // single-player world it would never appear at all.
        //
        // It is also the only thing that says whose a region is, now that every region is drawn at
        // full strength. That is the right division: hue is spent entirely on telling regions
        // apart, which is what it is good at, and ownership is said in words, which hue is bad at.
        String text = region.chunks().size() + "/" + ClientRegionCache.maxRegionSize()
                + " — " + region.ownerName();

        GuiGraphics graphics = event.getGuiGraphics();
        // Tinted to match the outline drawn around the same region, so the number and the fence it
        // describes are visibly the same thing. Shadowed, since it sits over open world.
        graphics.drawCenteredString(minecraft.font, text,
                graphics.guiWidth() / 2,
                graphics.guiHeight() / 2 + BELOW_CROSSHAIR,
                0xFF000000 | region.colour());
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
