/*
 * BioBot / BotLink - Copyright (c) 2026 Denuver (https://github.com/Denuver)
 * All rights reserved. Copying, redistributing or passing this code off as your own is prohibited. See LICENSE.txt.
 */
package com.furry.imagearmor.biobot.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

public class BotLink {

    /** config/biobot.json */
    public static class Config {
        public String url = "ws://127.0.0.1:8765/ws/bot";
        public String token = "changeme";
        public String name = "";        // empty = Minecraft username
        public int fps = 4;             // first-person frames per second (1..20)
        public int width = 480;         // jpeg width in px
        public float quality = 0.6f;    // jpeg quality 0..1
        public int mapEveryTicks = 40;  // map refresh period
    }

    private static final int MAP_SIZE = 96; // 6x6 chunks, multiple of 16

    private Config cfg;
    private WsLink link;
    private int tick;
    private volatile boolean capturing;

    public void init() {
        cfg = loadConfig();
        Minecraft mc = Minecraft.getInstance();
        String name = cfg.name.isBlank() ? mc.getUser().getName() : cfg.name;

        link = new WsLink(cfg.url, cfg.token, name, Commands::run);
        link.start();

        ClientTickEvents.END_CLIENT_TICK.register(this::onTick);

        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (overlay || !link.isOpen()) return;
            JsonObject o = new JsonObject();
            o.addProperty("type", "chat");
            o.addProperty("text", message.getString());
            link.sendJson(o);
        });
    }

    private Config loadConfig() {
        Path p = FabricLoader.getInstance().getConfigDir().resolve("biobot.json");
        Gson gson = new GsonBuilder().setPrettyPrinting().create();
        try {
            if (Files.exists(p)) {
                Config c = gson.fromJson(Files.readString(p), Config.class);
                if (c != null) return c;
            }
            Config c = new Config();
            Files.writeString(p, gson.toJson(c));
            return c;
        } catch (Exception e) {
            return new Config();
        }
    }

    /* ---------------------------------------------------------------- tick */

    private void onTick(Minecraft mc) {
        tick++;
        LocalPlayer p = mc.player;
        ClientLevel level = mc.level;
        if (p == null || level == null || !link.isOpen()) return;

        if (tick % 10 == 0) link.sendJson(status(mc, p, level));
        if (tick % Math.max(1, cfg.mapEveryTicks) == 0) link.sendJson(map(p, level));
        if (tick % Math.max(1, 20 / Math.max(1, Math.min(20, cfg.fps))) == 0) capture(mc);
    }

    private static String dimOf(ClientLevel level) {
        // "ResourceKey[minecraft:dimension / minecraft:overworld]" -> "minecraft:overworld"
        String s = level.dimension().toString();
        int i = s.lastIndexOf("/ ");
        if (i >= 0) s = s.substring(i + 2);
        return s.replace("]", "").trim();
    }

    private JsonObject status(Minecraft mc, LocalPlayer p, ClientLevel level) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "status");
        o.addProperty("x", p.getX());
        o.addProperty("y", p.getY());
        o.addProperty("z", p.getZ());
        o.addProperty("yaw", p.getYRot());
        o.addProperty("pitch", p.getXRot());
        o.addProperty("dim", dimOf(level));
        o.addProperty("hp", p.getHealth());
        o.addProperty("food", p.getFoodData().getFoodLevel());
        o.addProperty("item", p.getMainHandItem().getHoverName().getString());
        o.addProperty("server", mc.getCurrentServer() != null ? mc.getCurrentServer().ip : "singleplayer");

        JsonArray arr = new JsonArray();
        for (Player other : level.players()) {
            if (other == p) continue;
            JsonObject po = new JsonObject();
            po.addProperty("n", other.getName().getString());
            po.addProperty("x", other.getX());
            po.addProperty("z", other.getZ());
            arr.add(po);
        }
        o.add("players", arr);
        return o;
    }

    /* ----------------------------------------------------------------- map */

    private JsonObject map(LocalPlayer p, ClientLevel level) {
        final int S = MAP_SIZE;
        int ox = (Math.floorDiv(p.getBlockX(), 16) - S / 32) * 16;
        int oz = (Math.floorDiv(p.getBlockZ(), 16) - S / 32) * 16;
        boolean ceiling = level.dimensionType().hasCeiling();

        int[] heights = new int[S * S];
        int[] colors = new int[S * S]; // 0 = unknown
        BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();

        for (int dz = 0; dz < S; dz++) {
            for (int dx = 0; dx < S; dx++) {
                int x = ox + dx, z = oz + dz;
                int i = dz * S + dx;
                if (!level.hasChunk(x >> 4, z >> 4)) continue;

                int y;
                if (ceiling) {
                    y = Math.min(p.getBlockY() + 2, level.getMaxY());
                    while (y > level.getMinY()) {
                        mp.set(x, y, z);
                        if (!level.getBlockState(mp).isAir()) break;
                        y--;
                    }
                } else {
                    y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
                }
                mp.set(x, y, z);
                BlockState st = level.getBlockState(mp);
                int col = st.getMapColor(level, mp).col;
                if (col == 0) col = 0x101010;
                heights[i] = y;
                colors[i] = col;
            }
        }

        byte[] rgb = new byte[S * S * 3];
        for (int dz = 0; dz < S; dz++) {
            for (int dx = 0; dx < S; dx++) {
                int i = dz * S + dx;
                int col = colors[i];
                if (col == 0) continue;
                int r = (col >> 16) & 255, g = (col >> 8) & 255, b = col & 255;
                int yn = dz > 0 && colors[i - S] != 0 ? heights[i - S] : heights[i];
                float m = heights[i] > yn ? 1.12f : heights[i] < yn ? 0.84f : 1.0f;
                r = Math.min(255, Math.max(1, (int) (r * m)));
                g = Math.min(255, Math.max(1, (int) (g * m)));
                b = Math.min(255, Math.max(1, (int) (b * m)));
                rgb[i * 3] = (byte) r;
                rgb[i * 3 + 1] = (byte) g;
                rgb[i * 3 + 2] = (byte) b;
            }
        }

        JsonObject o = new JsonObject();
        o.addProperty("type", "map");
        o.addProperty("dim", dimOf(level));
        o.addProperty("ox", ox);
        o.addProperty("oz", oz);
        o.addProperty("size", S);
        o.addProperty("rgb", Base64.getEncoder().encodeToString(rgb));
        return o;
    }

    /* -------------------------------------------------------- first person */

    private void capture(Minecraft mc) {
        if (capturing) return;
        capturing = true;
        try {
            Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), img -> {
                try {
                    byte[] jpg = toJpeg(img);
                    if (jpg != null) link.sendFrame(jpg);
                } catch (Throwable ignored) {
                } finally {
                    try { img.close(); } catch (Throwable ignored) {}
                    capturing = false;
                }
            });
        } catch (Throwable t) {
            capturing = false;
        }
    }

    private byte[] toJpeg(NativeImage img) throws Exception {
        int w = img.getWidth(), h = img.getHeight();
        int tw = Math.max(64, Math.min(w, cfg.width));
        int th = Math.max(36, tw * h / w);
        BufferedImage bi = new BufferedImage(tw, th, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < th; y++) {
            int sy = y * h / th;
            for (int x = 0; x < tw; x++) {
                bi.setRGB(x, y, img.getPixel(x * w / tw, sy) & 0xFFFFFF); // ARGB
            }
        }
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpg").next();
        ImageWriteParam param = writer.getDefaultWriteParam();
        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        param.setCompressionQuality(cfg.quality);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (MemoryCacheImageOutputStream ios = new MemoryCacheImageOutputStream(bos)) {
            writer.setOutput(ios);
            writer.write(null, new IIOImage(bi, null, null), param);
        } finally {
            writer.dispose();
        }
        return bos.toByteArray();
    }
}
