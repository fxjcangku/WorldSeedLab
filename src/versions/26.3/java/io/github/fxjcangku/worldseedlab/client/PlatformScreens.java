package io.github.fxjcangku.worldseedlab.client;

import io.github.fxjcangku.worldseedlab.client.probe.AutoDesertFootprintController;
import io.github.fxjcangku.worldseedlab.client.probe.ClientStrataGradientProbe;
import io.github.fxjcangku.worldseedlab.client.probe.WorldProbeController;
import io.github.fxjcangku.worldseedlab.client.ui.GlassDashboard;
import io.github.fxjcangku.worldseedlab.client.ui.WslCommandCenterScreen;
import io.github.fxjcangku.worldseedlab.client.web.LocalLoopbackWebBridge;
import io.github.fxjcangku.worldseedlab.core.evidence.AgentForensicRecorder;
import net.minecraft.client.Minecraft;

/** Minecraft 26.3 screen router using client.gui.setScreen(...). */
public final class PlatformScreens {
    private static AutoDesertFootprintController automatic;

    private PlatformScreens() {}

    public static void registerAutomatic(AutoDesertFootprintController controller) {
        automatic = controller;
    }

    public static void open(Minecraft minecraft, WorldProbeController controller) {
        open(minecraft, controller, automatic);
    }

    public static void open(Minecraft minecraft, WorldProbeController controller, AutoDesertFootprintController auto) {
        minecraft.gui.setScreen(new GlassDashboard(controller, auto));
    }

    public static void openMap(Minecraft client, WorldProbeController controller) {
        client.gui.setScreen(new GlassDashboard(controller, automatic));
    }

    public static void openCommandCenter(
            Minecraft client,
            WorldProbeController probe,
            AutoDesertFootprintController auto,
            ClientStrataGradientProbe strata,
            LocalLoopbackWebBridge webBridge
    ) {
        openCommandCenter(client, probe, auto, strata, webBridge, null);
    }

    public static void openCommandCenter(
            Minecraft client,
            WorldProbeController probe,
            AutoDesertFootprintController auto,
            ClientStrataGradientProbe strata,
            LocalLoopbackWebBridge webBridge,
            AgentForensicRecorder forensicRecorder
    ) {
        client.gui.setScreen(new WslCommandCenterScreen(probe, auto, strata, webBridge, forensicRecorder));
    }
}
