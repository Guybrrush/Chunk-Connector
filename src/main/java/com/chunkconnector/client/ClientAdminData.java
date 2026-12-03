package com.chunkconnector.client;

import net.minecraft.client.Minecraft;

import com.chunkconnector.network.AdminDataPayload;

// Routes an admin update to the screen, opening or closing it as the server says.
//
// The server drives this entirely - it decides whether the panel is open, and every refresh is a
// fresh list from it. So an operator who loses permission mid-session has the panel taken away on
// their next action rather than keeping a stale one.
public final class ClientAdminData {

    // THE SCREEN NO LONGER BELONGS TO Minecraft. At 26.2 the `Minecraft.screen` field and
    // `Minecraft.setScreen(Screen)` are both gone; screen ownership moved to `Gui`, which gained
    // `screen()`, `setScreen(Screen)` and a layer stack (`pushScreenLayer`, `popScreenLayer`,
    // `clearScreenLayers`). `Minecraft.gui` is a public final field, so the access is a hop longer
    // and nothing else about it changes.
    //
    // `Minecraft.setScreenAndShow(Screen)` survives and forwards to `gui.setScreen`, but it also
    // forces a frame - it exists for the disconnect path, where the screen has to appear before
    // the level is torn down. Using it here would render an extra frame on every admin refresh,
    // so the plain `gui.setScreen` is the straight replacement.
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
