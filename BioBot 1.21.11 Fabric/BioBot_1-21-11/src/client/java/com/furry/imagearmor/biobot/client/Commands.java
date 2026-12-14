/*
 * BioBot / BotLink - Copyright (c) 2026 Denuver (https://github.com/Denuver)
 * All rights reserved. Copying, redistributing or passing this code off as your own is prohibited. See LICENSE.txt.
 */
package com.furry.imagearmor.biobot.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

import java.lang.reflect.Method;

/** Runs a command received from the panel on the client main thread. */
public final class Commands {
    private Commands() {}

    public static void run(String text) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> runNow(mc, text));
    }

    private static void runNow(Minecraft mc, String text) {
        text = text.trim();
        if (text.isEmpty()) return;
        LocalPlayer p = mc.player;
        if (p == null || p.connection == null) return;

        if (text.startsWith("#")) {
            // Baritone command. Try the API first, otherwise fall back to a normal chat line
            // (Baritone intercepts messages that start with its prefix).
            if (!baritone(text.substring(1).trim())) {
                p.connection.sendChat(text);
            }
        } else if (text.startsWith("/")) {
            p.connection.sendCommand(text.substring(1));
        } else {
            p.connection.sendChat(text);
        }
    }

    /** baritone.api.BaritoneAPI.getProvider().getPrimaryBaritone().getCommandManager().execute(cmd) via reflection. */
    private static boolean baritone(String cmd) {
        try {
            Class<?> api = Class.forName("baritone.api.BaritoneAPI");
            Class<?> providerI = Class.forName("baritone.api.IBaritoneProvider");
            Class<?> baritoneI = Class.forName("baritone.api.IBaritone");
            Class<?> cmI = Class.forName("baritone.api.command.manager.ICommandManager");

            Object provider = api.getMethod("getProvider").invoke(null);
            Object baritone = providerI.getMethod("getPrimaryBaritone").invoke(provider);
            Object cm = baritoneI.getMethod("getCommandManager").invoke(baritone);
            Method exec = cmI.getMethod("execute", String.class);
            exec.invoke(cm, cmd);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
