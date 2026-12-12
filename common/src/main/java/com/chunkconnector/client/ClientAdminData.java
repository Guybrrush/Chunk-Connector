package com.chunkconnector.client;

import net.minecraft.client.Minecraft;

import com.chunkconnector.network.AdminDataPayload;

// Routes an admin update to the screen, opening or closing it as the server says.
//
// The server drives this entirely - it decides whether the panel is open, and every refresh is a
// fresh list from it. So an operator who loses permission mid-session has the panel taken away on
// their next action rather than keeping a stale one.
public final class ClientAdminData {

    public static void accept(AdminDataPayload payload) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!payload.open()) {
            if (minecraft.gui.screen() instanceof AdminPanelScreen) {
                minecraft.gui.setScreen(null);
            }
            return;
        }
        // Updated in place when already open, so a refresh does not throw away the drilled-in owner
        // or the scroll position.
        if (minecraft.gui.screen() instanceof AdminPanelScreen screen) {
            screen.setData(payload.regions());
        } else {
            minecraft.gui.setScreen(new AdminPanelScreen(payload.regions()));
        }
    }

    private ClientAdminData() {
    }
}
