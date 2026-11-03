package com.chunkconnector.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

import com.chunkconnector.ChunkConnector;
import com.chunkconnector.network.ChunkDebugPayload;

// A chunk map in the corner of the screen, showing what is loaded and what is ticking.
//
// Two independent things are drawn per cell, because they answer two different questions. The fill
// says what a chunk BELONGS to - plain grey for unlinked, the region's own colour otherwise. The
// mark says what the chunk IS DOING, read off its ticket level by the server. Keeping them separate
// is the point: "linked" and "ticking" coming apart is the entire class of bug this mod deals with,
// and a single combined colour per cell would hide exactly the disagreement worth seeing.
@EventBusSubscriber(modid = ChunkConnector.MODID, value = Dist.CLIENT)
public final class ChunkDebugOverlay {

    private static final int MAX_CELL = 7;
    // Below four pixels a cell is a fill and a mark sharing three usable pixels, which is the point
    // at which the grid stops saying anything. A grid that would need smaller cells is drawn bigger
    // and allowed to take more of the screen instead - the player asked for that radius.
    private static final int MIN_CELL = 4;
    // How much of the screen's shorter side the panel may take before cells start shrinking.
    private static final float MAX_SCREEN_FRACTION = 0.42F;

    private static final int PAD = 3;
    private static final int MARGIN = 4;

    private static final int PANEL = 0xC0000000;
    // Full white, undimmed, unlike the region colours. An unlinked chunk is the background the map
    // is read against, and leaving it bright is what makes a region's own colour stand out of it.
    private static final int UNLINKED = 0xFFFFFFFF;
    private static final int PLAYER_OUTLINE = 0xFFFFFFFF;

    // Mid-tone rather than bright, so they read against white as well as against a region's fill.
    // The yellow is the one that forces this: a region's ticking border lands on chunks that are
    // not members, so a bright yellow mark would be sitting on a white cell more often than not.
    private static final int MARK_LOADED = 0xFFE02B2B;
    private static final int MARK_BLOCK_TICKING = 0xFFE09000;
    private static final int MARK_ENTITY_TICKING = 0xFF18A347;

    // The fill is a background, so it is held well below full brightness. The marks are drawn at
    // full strength on top, and would be lost against a bright cell otherwise - a yellow mark on a
    // yellow region especially.
    private static final float FILL_BRIGHTNESS = 0.45F;

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        ChunkDebugPayload grid = ClientChunkDebug.latest();
        if (grid == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) {
            return;
        }

        GuiGraphics graphics = event.getGuiGraphics();
        int span = grid.span();
        int available = (int) (Math.min(graphics.guiWidth(), graphics.guiHeight()) * MAX_SCREEN_FRACTION);
        int cell = Mth.clamp(available / span, MIN_CELL, MAX_CELL);
        // One pixel of the panel's background shows between cells, which is where the grid lines
        // come from - cheaper and crisper than drawing them.
        int fill = cell - 1;

        int gridSize = span * cell - 1;
        int panel = gridSize + PAD * 2;
        int panelX = graphics.guiWidth() - MARGIN - panel;
        int panelY = graphics.guiHeight() - MARGIN - panel;

        graphics.fill(panelX, panelY, panelX + panel, panelY + panel, PANEL);
        graphics.drawString(minecraft.font,
                "chunk " + grid.centreX() + ", " + grid.centreZ() + "  (" + span + "×" + span + ")",
                panelX, panelY - 10, 0xFFCCCCCC);

        int gridX = panelX + PAD;
        int gridY = panelY + PAD;

        for (int row = 0; row < span; row++) {
            int chunkZ = grid.centreZ() - grid.radius() + row;
            for (int column = 0; column < span; column++) {
                int chunkX = grid.centreX() - grid.radius() + column;
                cell(graphics, grid, gridX + column * cell, gridY + row * cell, fill, chunkX, chunkZ);
            }
        }

        // The player's own chunk, so the grid can be read against where you are standing. Drawn
        // last to sit over the cell fills around it.
        outline(graphics, gridX + grid.radius() * cell - 1, gridY + grid.radius() * cell - 1, fill + 2);
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        ClientChunkDebug.clear();
    }

    private static void cell(GuiGraphics graphics, ChunkDebugPayload grid,
                             int x, int y, int size, int chunkX, int chunkZ) {
        ClientRegionCache.Entry region = ClientRegionCache.at(new ChunkPos(chunkX, chunkZ));
        // Only the region colours are dimmed. Dimming white too would turn every unlinked chunk
        // grey, and the whole grid would sit at one brightness with nothing standing out of it.
        int background = region == null ? UNLINKED : dim(region.colour());
        graphics.fill(x, y, x + size, y + size, background);

        int mark = switch (grid.at(chunkX, chunkZ)) {
            case ChunkDebugPayload.LOADED -> MARK_LOADED;
            case ChunkDebugPayload.BLOCK_TICKING -> MARK_BLOCK_TICKING;
            case ChunkDebugPayload.ENTITY_TICKING -> MARK_ENTITY_TICKING;
            // Unloaded chunks are left bare. An absent mark reads as "nothing happening here"
            // faster than any symbol would.
            default -> 0;
        };
        if (mark == 0) {
            return;
        }

        // A plus rather than a cross: at these sizes a diagonal is a few stair steps and reads as
        // mud, while a plus stays square to the pixel grid at any GUI scale. Arms run the full
        // width of the cell and are always one pixel thick, so the same shape survives down to a
        // three-pixel cell with the corners still showing which region it belongs to.
        int middle = size / 2;
        graphics.fill(x, y + middle, x + size, y + middle + 1, mark);
        graphics.fill(x + middle, y, x + middle + 1, y + size, mark);
    }

    private static void outline(GuiGraphics graphics, int x, int y, int size) {
        graphics.fill(x, y, x + size, y + 1, PLAYER_OUTLINE);
        graphics.fill(x, y + size - 1, x + size, y + size, PLAYER_OUTLINE);
        graphics.fill(x, y, x + 1, y + size, PLAYER_OUTLINE);
        graphics.fill(x + size - 1, y, x + size, y + size, PLAYER_OUTLINE);
    }

    private static int dim(int rgb) {
        int red = (int) (((rgb >> 16) & 0xFF) * FILL_BRIGHTNESS);
        int green = (int) (((rgb >> 8) & 0xFF) * FILL_BRIGHTNESS);
        int blue = (int) ((rgb & 0xFF) * FILL_BRIGHTNESS);
        return 0xFF000000 | (red << 16) | (green << 8) | blue;
    }

    private ChunkDebugOverlay() {
    }
}
