package com.chunkconnector.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.annotation.Nullable;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

import com.chunkconnector.network.AdminActionPayload;
import com.chunkconnector.network.AdminDataPayload;

// Every region on the server, grouped by who linked it.
//
// Two levels deep on purpose. The first question an operator has is "who is using this and how
// much", which is a list of people; the second is "which of their regions, and what is it doing",
// which only matters once the first is answered. A single flat list of every region would answer
// the second question badly and the first not at all.
//
// Nothing here decides anything. Every button sends a request and waits for the server to send the
// list back - so what the panel shows is always what the server just said, never what the panel
// believed would happen.
public class AdminPanelScreen extends Screen {

    private static final int ROW_HEIGHT = 20;
    private static final int TOP = 38;
    private static final int BOTTOM_MARGIN = 36;

    private static final int ROW_BACKGROUND = 0x40FFFFFF;
    private static final int ROW_HOVER = 0x70FFFFFF;
    private static final int ACTION = 0xFF2A2A2A;
    private static final int ACTION_HOVER = 0xFF4A4A4A;
    private static final int DANGER = 0xFF802020;

    // A destructive action behind one misclick is a bad trade for a saved keystroke, and a modal
    // confirm for something this small is worse. The button asks once and forgets if ignored.
    private static final long CONFIRM_WINDOW_MS = 3000L;

    private record Owner(UUID id, String name, int chunks, List<AdminDataPayload.Entry> regions) {
    }

    private List<AdminDataPayload.Entry> regions;
    private List<Owner> owners = List.of();

    @Nullable
    private Owner selected;
    private int scroll;

    @Nullable
    private UUID pendingDelete;
    private long pendingDeleteUntil;

    public AdminPanelScreen(List<AdminDataPayload.Entry> regions) {
        super(Component.literal("Chunk Connector — regions"));
        this.regions = regions;
    }

    public void setData(List<AdminDataPayload.Entry> updated) {
        this.regions = updated;
        regroup();
    }

    @Override
    protected void init() {
        regroup();
        int y = this.height - 26;
        addRenderableWidget(Button.builder(Component.literal("Refresh"),
                        button -> ClientPacketDistributor.sendToServer(AdminActionPayload.refresh()))
                .bounds(this.width / 2 - 104, y, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), button -> onClose())
                .bounds(this.width / 2 + 4, y, 100, 20).build());
    }

    // Live data is the point of the panel, and a paused world would freeze the very states it
    // exists to report.
    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private void regroup() {
        Map<UUID, List<AdminDataPayload.Entry>> byOwner = new LinkedHashMap<>();
        for (AdminDataPayload.Entry entry : regions) {
            byOwner.computeIfAbsent(entry.owner(), id -> new ArrayList<>()).add(entry);
        }

        List<Owner> built = new ArrayList<>();
        for (Map.Entry<UUID, List<AdminDataPayload.Entry>> group : byOwner.entrySet()) {
            int chunks = 0;
            for (AdminDataPayload.Entry entry : group.getValue()) {
                chunks += entry.size();
            }
            group.getValue().sort(Comparator.comparingInt(AdminDataPayload.Entry::size).reversed());
            built.add(new Owner(group.getKey(), group.getValue().get(0).ownerName(), chunks, group.getValue()));
        }
        // Biggest first: the reason to open this is almost always to find who is using the most.
        built.sort(Comparator.comparingInt(Owner::chunks).reversed());
        this.owners = built;

        // The drilled-in owner may have been deleted out from under us by the refresh that
        // triggered this, so re-resolve rather than hold a stale object.
        if (selected != null) {
            UUID previous = selected.id();
            selected = built.stream().filter(owner -> owner.id().equals(previous)).findFirst().orElse(null);
        }
        scroll = Mth.clamp(scroll, 0, Math.max(0, rowCount() * ROW_HEIGHT - listHeight()));
    }

    private int rowCount() {
        return selected == null ? owners.size() : selected.regions().size();
    }

    private int listHeight() {
        return this.height - TOP - BOTTOM_MARGIN;
    }

    // 26.1 RENAMED GuiGraphics TO GuiGraphicsExtractor AND render() TO extractRenderState().
    //
    // This is the name catching up with what the class has done since 1.21.6: it no longer draws
    // anything, it appends entries to a GuiRenderState that is submitted and drawn later. The
    // Renderable interface declares extractRenderState now, so an override still called render
    // compiles against nothing and fails @Override - which is exactly how this surfaced.
    //
    // The drawing calls moved with it: drawString -> text, drawCenteredString -> centeredText.
    // Same parameters in the same order, same dropShadow default of true, so every call below is
    // the same call under a new name. fill, enableScissor, disableScissor, guiWidth and guiHeight
    // were left alone.
    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);

        Component heading = selected == null
                ? Component.literal(owners.size() + " owners, " + regions.size() + " regions")
                : Component.literal("< " + selected.name() + " — " + selected.regions().size() + " regions");
        graphics.centeredText(this.font, this.title, this.width / 2, 12, 0xFFFFFFFF);
        graphics.text(this.font, heading, left(), 26, 0xFFAAAAAA);

        int listTop = TOP;
        int listBottom = this.height - BOTTOM_MARGIN;
        graphics.fill(left() - 2, listTop - 2, right() + 2, listBottom + 2, 0x60000000);

        graphics.enableScissor(left() - 2, listTop, right() + 2, listBottom);
        if (selected == null) {
            renderOwners(graphics, mouseX, mouseY, listTop);
        } else {
            renderRegions(graphics, mouseX, mouseY, listTop);
        }
        graphics.disableScissor();

        if (rowCount() == 0) {
            graphics.centeredText(this.font, Component.literal("No linked regions"),
                    this.width / 2, listTop + 12, 0xFF888888);
        }
    }

    private void renderOwners(GuiGraphicsExtractor graphics, int mouseX, int mouseY, int listTop) {
        for (int i = 0; i < owners.size(); i++) {
            Owner owner = owners.get(i);
            int y = rowY(listTop, i);
            if (offScreen(y, listTop)) {
                continue;
            }
            boolean hovered = hovering(mouseX, mouseY, left(), y, right(), y + ROW_HEIGHT - 2, listTop);
            graphics.fill(left(), y, right(), y + ROW_HEIGHT - 2, hovered ? ROW_HOVER : ROW_BACKGROUND);
            graphics.text(this.font, owner.name(), left() + 6, y + 6, 0xFFFFFFFF);

            String summary = owner.chunks() + " chunks · " + owner.regions().size() + " regions";
            graphics.text(this.font, summary,
                    right() - 6 - this.font.width(summary), y + 6, 0xFFBBBBBB);
        }
    }

    private void renderRegions(GuiGraphicsExtractor graphics, int mouseX, int mouseY, int listTop) {
        for (int i = 0; i < selected.regions().size(); i++) {
            AdminDataPayload.Entry region = selected.regions().get(i);
            int y = rowY(listTop, i);
            if (offScreen(y, listTop)) {
                continue;
            }
            graphics.fill(left(), y, right(), y + ROW_HEIGHT - 2, ROW_BACKGROUND);

            String label = region.size() + " chunks  "
                    + region.dimension().getPath() + "  @ " + (region.anchorX() * 16) + ", " + (region.anchorZ() * 16);
            graphics.text(this.font, label, left() + 6, y + 6, 0xFFFFFFFF);
            graphics.text(this.font, region.state(), left() + 6 + this.font.width(label) + 8, y + 6,
                    stateColour(region.state()));

            action(graphics, mouseX, mouseY, listTop, goBounds(y), "Go", ACTION);
            boolean confirming = region.id().equals(pendingDelete) && System.currentTimeMillis() < pendingDeleteUntil;
            action(graphics, mouseX, mouseY, listTop, deleteBounds(y),
                    confirming ? "Sure?" : "Delete", confirming ? DANGER : ACTION);
        }
    }

    private void action(GuiGraphicsExtractor graphics, int mouseX, int mouseY, int listTop,
                        int[] bounds, String label, int colour) {
        boolean hovered = hovering(mouseX, mouseY, bounds[0], bounds[1], bounds[2], bounds[3], listTop);
        graphics.fill(bounds[0], bounds[1], bounds[2], bounds[3],
                hovered && colour == ACTION ? ACTION_HOVER : colour);
        int centre = (bounds[0] + bounds[2]) / 2;
        graphics.centeredText(this.font, label, centre, bounds[1] + 4, 0xFFFFFFFF);
    }

    private int[] goBounds(int y) {
        return new int[] {right() - 112, y + 1, right() - 72, y + ROW_HEIGHT - 3};
    }

    private int[] deleteBounds(int y) {
        return new int[] {right() - 68, y + 1, right() - 6, y + ROW_HEIGHT - 3};
    }

    // 1.21.10 replaced (double, double, int) with (MouseButtonEvent, boolean) across the whole
    // GuiEventListener hierarchy. The event carries the position and button that used to be three
    // arguments, and the extra boolean is whether this click was a double-click - which this screen
    // has no use for, since a second click on a delete button is the confirm step and must be
    // counted as its own click rather than folded into a double.
    //
    // Unpacked immediately so the body below is the same code as on every other branch.
    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }
        // 26.3 RENUMBERED THE MOUSE BUTTONS, and this is the only place in the mod that named one
        // by its number. InputConstants.MOUSE_BUTTON_LEFT was 0 up to and including 26.2; from
        // 26.3 it is 1, with middle 2 and right 3. The set is one-based now rather than carrying
        // GLFW's own numbering, where left is 0.
        //
        // So a literal 0 stopped matching the left button and started matching nothing at all:
        // every click was rejected here, two lines before the row loop, and the owner rows went
        // silent. The footer buttons kept working throughout, because super.mouseClicked had
        // already handed those to vanilla widgets, which compare against the constant rather
        // than a literal - which is why this looked like a bug in the row hit test and is not.
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) {
            return false;
        }
        double mouseX = event.x();
        double mouseY = event.y();
        int listTop = TOP;

        // The heading doubles as the way back out, which keeps the footer to two buttons whichever
        // level you are on.
        if (selected != null && mouseY >= 24 && mouseY < 36 && mouseX >= left() && mouseX <= right()) {
            selected = null;
            scroll = 0;
            return true;
        }

        for (int i = 0; i < rowCount(); i++) {
            int y = rowY(listTop, i);
            if (offScreen(y, listTop) || !hovering((int) mouseX, (int) mouseY, left(), y, right(),
                    y + ROW_HEIGHT - 2, listTop)) {
                continue;
            }
            if (selected == null) {
                selected = owners.get(i);
                scroll = 0;
                return true;
            }
            return clickRegion(selected.regions().get(i), (int) mouseX, (int) mouseY, y);
        }
        return false;
    }

    private boolean clickRegion(AdminDataPayload.Entry region, int mouseX, int mouseY, int y) {
        if (within(mouseX, mouseY, goBounds(y))) {
            ClientPacketDistributor.sendToServer(new AdminActionPayload(AdminActionPayload.Action.TELEPORT, region.id()));
            onClose();
            return true;
        }
        if (within(mouseX, mouseY, deleteBounds(y))) {
            boolean confirming = region.id().equals(pendingDelete) && System.currentTimeMillis() < pendingDeleteUntil;
            if (confirming) {
                pendingDelete = null;
                ClientPacketDistributor.sendToServer(new AdminActionPayload(AdminActionPayload.Action.DELETE, region.id()));
            } else {
                pendingDelete = region.id();
                pendingDeleteUntil = System.currentTimeMillis() + CONFIRM_WINDOW_MS;
            }
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int maximum = Math.max(0, rowCount() * ROW_HEIGHT - listHeight());
        scroll = Mth.clamp(scroll - (int) (scrollY * ROW_HEIGHT), 0, maximum);
        return true;
    }

    private int rowY(int listTop, int index) {
        return listTop + index * ROW_HEIGHT - scroll;
    }

    private boolean offScreen(int y, int listTop) {
        return y + ROW_HEIGHT < listTop || y > this.height - BOTTOM_MARGIN;
    }

    // Rows are scrolled under a clipped viewport, so a row drawn partly outside it must not accept
    // clicks on the part that is not visible.
    private boolean hovering(int mouseX, int mouseY, int x1, int y1, int x2, int y2, int listTop) {
        return mouseY >= listTop && mouseY <= this.height - BOTTOM_MARGIN
                && mouseX >= x1 && mouseX <= x2 && mouseY >= y1 && mouseY <= y2;
    }

    private boolean within(int mouseX, int mouseY, int[] bounds) {
        return mouseX >= bounds[0] && mouseX <= bounds[2] && mouseY >= bounds[1] && mouseY <= bounds[3];
    }

    private int left() {
        return Math.max(20, this.width / 2 - 180);
    }

    private int right() {
        return Math.min(this.width - 20, this.width / 2 + 180);
    }

    private static int stateColour(String state) {
        return switch (state) {
            case "ACTIVE" -> 0xFF40E060;
            case "WARMING" -> 0xFFFFD020;
            default -> 0xFF888888;
        };
    }
}
