package com.chunkconnector.client;


import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Mth;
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

    // CELL SIZES ARE ALWAYS ODD. One pixel of each cell is the grid line, so the drawable fill is
    // cell - 1, and only an odd cell leaves an even fill. A dot is an even number of pixels wide,
    // so on an odd fill it cannot sit in the middle - it lands a pixel up and left, and the whole
    // grid of marks reads as skewed. Even cell sizes are rounded down rather than allowed.
    private static final int MAX_CELL = 11;
    // Five, not four, for the same reason. Below this a cell is a fill and a mark sharing three
    // usable pixels, which is the point at which the grid stops saying anything. A grid that would
    // need smaller cells is drawn bigger and allowed to take more of the screen instead - the
    // player asked for that radius.
    private static final int MIN_CELL = 5;
    // How much of the screen's shorter side the panel may take before cells start shrinking.
    private static final float MAX_SCREEN_FRACTION = 0.42F;

    private static final int PAD = 3;
    private static final int MARGIN = 4;

    private static final int PANEL = 0xC0000000;
    // Light grey, undimmed, unlike the region colours. An unlinked chunk is the background the map
    // is read against: bright enough that a region's own colour stands out of it, short of white,
    // which glares at this size and leaves too little contrast for the marks sitting on it.
    private static final int UNLINKED = 0xFFC9C9C9;

    // Four pixels of colour, inside a one pixel dark ring where the cell has room for it.
    //
    // The ring is what lets the fill be a full-strength region colour. Without it the mark has to
    // contrast against whatever hue the region happens to have drawn, and region hues come from a
    // UUID - so roughly a third of them land near one of the three mark colours. A red region with
    // a red mark is the case that matters: red means loaded-but-inert, which on a member chunk is
    // a region stuck warming, exactly the failure this overlay exists to catch.
    private static final int DOT = 2;
    private static final int RINGED_DOT = 4;
    private static final int RING = 0xFF101010;

    // Below this there is no room for a ring and a visible margin of fill both, so the dot is
    // drawn bare. Only reached at large radii, where the map is read as a shape rather than cell
    // by cell anyway.
    private static final int RING_MIN_FILL = 6;
    // The player marker: an arc centred on their chunk, pointing where they face.
    //
    // Red, and the only red that is not a dot. Black put it in with the grid lines it is supposed
    // to be read against, which is the one colour on this map that carries no meaning and so has
    // nothing to lose by being joined.
    private static final int MARKER_COLOUR = 0xFFFF2020;
    // Headings it snaps to. Sixteen is fine enough to point at a chunk and coarse enough that the
    // shape is stable while you turn.
    private static final int MARKER_STEPS = 16;
    private static final float MARKER_SWEEP = 90.0F;
    // Radii at the authored fill, scaled with the cell. The outer edge stops short of the
    // neighbouring cells' dots, which begin at 7. The inner edge reaches back over this cell's own
    // fill but stops short of its dot, whose corners reach 2.83 - so the marker still hides no
    // state anywhere, its own chunk's included.
    private static final float MARKER_INNER = 3.4F;
    private static final float MARKER_OUTER = 6.6F;
    private static final int MARKER_AUTHORED_FILL = 8;

    // Mid-tone rather than bright, so they read against the unlinked grey as well as against a
    // region's fill. The yellow is the one that forces this: a region's ticking border lands on
    // chunks that are not members, so that mark sits on an unlinked cell more often than not.
    private static final int MARK_LOADED = 0xFFE02B2B;
    private static final int MARK_BLOCK_TICKING = 0xFFE09000;
    private static final int MARK_ENTITY_TICKING = 0xFF18A347;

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

        GuiGraphicsExtractor graphics = event.getGuiGraphics();
        int span = grid.span();
        int available = (int) (Math.min(graphics.guiWidth(), graphics.guiHeight()) * MAX_SCREEN_FRACTION);
        // Rounded DOWN to odd, which is what keeps the dot centred - see MAX_CELL. Down rather than
        // up because the fraction above is a size budget, and rounding up would spend a pixel per
        // cell more than it allows. Clamped afterwards so the floor is never rounded below itself.
        int cell = Mth.clamp(((available / span) - 1) | 1, MIN_CELL, MAX_CELL);
        // One pixel of the panel's background shows between cells, which is where the grid lines
        // come from - cheaper and crisper than drawing them.
        int fill = cell - 1;

        int gridSize = span * cell - 1;
        int panel = gridSize + PAD * 2;
        int panelX = graphics.guiWidth() - MARGIN - panel;
        int panelY = graphics.guiHeight() - MARGIN - panel;

        graphics.fill(panelX, panelY, panelX + panel, panelY + panel, PANEL);
        graphics.text(minecraft.font,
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

        // The player, drawn last so it sits over the cells around it.
        // fill is even by construction, so halving it lands exactly on the cell's centre and the
        // arc stays symmetric about it.
        playerMarker(graphics, minecraft.player.getYRot(),
                gridX + grid.radius() * cell + fill / 2,
                gridY + grid.radius() * cell + fill / 2,
                fill);
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        ClientChunkDebug.clear();
    }

    private static void cell(GuiGraphicsExtractor graphics, ChunkDebugPayload grid,
                             int x, int y, int size, int chunkX, int chunkZ) {
        // By coordinate, not by ChunkPos: this runs once per cell per frame, and at radius 32 that
        // is 4225 cells - so building a ChunkPos here just to unpack it again was a quarter of a
        // million short-lived objects a second, for a lookup that needs no object at all.
        ClientRegionCache.Entry region = ClientRegionCache.at(chunkX, chunkZ);
        // Region colours are drawn at full strength. They were dimmed back when the mark was a
        // bright full-width plus and the fill had to stay out of its way; the ring does that job
        // now, and dimming only cost hue discrimination - which is the one thing these colours
        // exist for, since telling two regions apart is how a split becomes visible.
        int background = region == null ? UNLINKED : 0xFF000000 | region.colour();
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

        // A dot, not a plus. A plus ran a line across the cell in both axes, and those lines joined
        // up with the gaps between cells into long runs that the eye follows straight past the
        // marks it is meant to be reading. A block sits clear of the grid entirely.
        //
        // It also lands on the true centre, which a plus could not: cells are an even number of
        // pixels wide, so a one-pixel arm is always half a pixel off, and the whole grid of marks
        // reads as shifted up and left.
        if (size >= RING_MIN_FILL) {
            int inset = (size - RINGED_DOT) / 2;
            graphics.fill(x + inset, y + inset, x + inset + RINGED_DOT, y + inset + RINGED_DOT, RING);
            graphics.fill(x + inset + 1, y + inset + 1, x + inset + 1 + DOT, y + inset + 1 + DOT, mark);
            return;
        }
        int inset = (size - DOT) / 2;
        graphics.fill(x + inset, y + inset, x + inset + DOT, y + inset + DOT, mark);
    }

    // An arc of a circle centred on the player's chunk, pointing the way they face.
    //
    // There because the map has no fixed landmarks: chunks load and unload as you move, so the
    // marks shift under you and there is nothing to read your own motion against. Something that
    // holds still while the world turns around it gives the eye that reference.
    //
    // An arc rather than anything filled, because every pixel this draws is a pixel of the map it
    // hides. It rides in the gap between the origin cell's edge and the ring of dots around it, so
    // it covers no state at all - not its own chunk's, and not its neighbours'.
    // Rasterised here rather than blitted from a rotated texture.
    //
    // A rotated blit is resampled at whatever angle the player happens to be standing at, so the
    // shape changed shade and stair-stepping continuously as they turned - every frame a slightly
    // different smear. Working it out in whole pixels means each pixel is the marker colour or
    // nothing, and snapping the heading means there are only MARKER_STEPS shapes it can ever be.
    // Turn slowly and it holds still, then clicks to the next one.
    private static void playerMarker(GuiGraphicsExtractor graphics, float yaw, int centreX, int centreY, int fill) {
        float scale = fill / (float) MARKER_AUTHORED_FILL;
        float inner = MARKER_INNER * scale;
        float outer = MARKER_OUTER * scale;

        // Minecraft yaw is zero facing south and this map draws south downward, so a heading and
        // its direction on screen are half a turn apart before anything else.
        float step = 360.0F / MARKER_STEPS;
        float snapped = Math.round((yaw + 180.0F) / step) * step;
        // Screen y runs downward, so the arc's centre is measured the other way round from it.
        float facing = 90.0F - snapped;

        int span = Mth.ceil(outer);
        for (int oy = -span; oy <= span; oy++) {
            // Emitted as horizontal runs rather than a quad per pixel. Same picture, a tenth of
            // the geometry.
            int runStart = Integer.MIN_VALUE;
            for (int ox = -span; ox <= span + 1; ox++) {
                boolean on = ox <= span && inArc(ox, oy, inner, outer, facing);
                if (on && runStart == Integer.MIN_VALUE) {
                    runStart = ox;
                } else if (!on && runStart != Integer.MIN_VALUE) {
                    graphics.fill(centreX + runStart, centreY + oy, centreX + ox, centreY + oy + 1,
                            MARKER_COLOUR);
                    runStart = Integer.MIN_VALUE;
                }
            }
        }
    }

    private static boolean inArc(int offsetX, int offsetY, float inner, float outer, float facing) {
        float dx = offsetX + 0.5F;
        float dy = offsetY + 0.5F;
        float distance = Mth.sqrt(dx * dx + dy * dy);
        if (distance < inner || distance > outer) {
            return false;
        }
        float degrees = (float) Math.toDegrees(Math.atan2(-dy, dx));
        return Math.abs(Mth.wrapDegrees(degrees - facing)) <= MARKER_SWEEP / 2.0F;
    }

    private ChunkDebugOverlay() {
    }
}
