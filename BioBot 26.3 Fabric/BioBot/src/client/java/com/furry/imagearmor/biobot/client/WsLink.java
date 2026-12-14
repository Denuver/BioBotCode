/*
 * BioBot / BotLink - Copyright (c) 2026 Denuver (https://github.com/Denuver)
 * All rights reserved. Copying, redistributing or passing this code off as your own is prohibited. See LICENSE.txt.
 */
package com.furry.imagearmor.biobot.client;

import com.google.gson.JsonObject;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/** Auto-reconnecting WebSocket client (JDK built-in, no extra libs). */
public final class WsLink implements WebSocket.Listener {
    private final String url;
    private final String token;
    private final String name;
    private final Consumer<String> onCommand;

    private volatile WebSocket ws;
    private final StringBuilder partial = new StringBuilder();
    private final AtomicInteger pending = new AtomicInteger();
    private final ExecutorService sender = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "botlink-send");
        t.setDaemon(true);
        return t;
    });

    public WsLink(String url, String token, String name, Consumer<String> onCommand) {
        this.url = url;
        this.token = token;
        this.name = name;
        this.onCommand = onCommand;
    }

    public void start() {
        Thread t = new Thread(this::loop, "botlink-connect");
        t.setDaemon(true);
        t.start();
    }

    public boolean isOpen() {
        WebSocket w = ws;
        return w != null && !w.isOutputClosed();
    }

    private void loop() {
        HttpClient client = HttpClient.newHttpClient();
        while (true) {
            try {
                if (!isOpen()) {
                    String full = url + (url.contains("?") ? "&" : "?")
                            + "token=" + URLEncoder.encode(token, StandardCharsets.UTF_8)
                            + "&name=" + URLEncoder.encode(name, StandardCharsets.UTF_8);
                    ws = client.newWebSocketBuilder()
                            .connectTimeout(Duration.ofSeconds(5))
                            .buildAsync(URI.create(full), this)
                            .get(8, TimeUnit.SECONDS);
                }
            } catch (Exception e) {
                ws = null;
            }
            try {
                Thread.sleep(3000);
            } catch (InterruptedException ignored) {
                return;
            }
        }
    }

    public void sendJson(JsonObject o) {
        sendText(o.toString());
    }

    public void sendText(String s) {
        WebSocket w = ws;
        if (w == null) return;
        pending.incrementAndGet();
        sender.execute(() -> {
            try {
                w.sendText(s, true).get(5, TimeUnit.SECONDS);
            } catch (Exception ignored) {
            } finally {
                pending.decrementAndGet();
            }
        });
    }

    /** Frame layout: [1 byte nameLen][name utf8][jpeg bytes]. Dropped when the link is congested. */
    public void sendFrame(byte[] jpeg) {
        WebSocket w = ws;
        if (w == null || pending.get() > 2) return;
        byte[] nb = name.getBytes(StandardCharsets.UTF_8);
        ByteBuffer buf = ByteBuffer.allocate(1 + nb.length + jpeg.length);
        buf.put((byte) nb.length).put(nb).put(jpeg).flip();
        pending.incrementAndGet();
        sender.execute(() -> {
            try {
                w.sendBinary(buf, true).get(5, TimeUnit.SECONDS);
            } catch (Exception ignored) {
            } finally {
                pending.decrementAndGet();
            }
        });
    }

    /* ---------------- Listener ---------------- */

    @Override
    public void onOpen(WebSocket webSocket) {
        webSocket.request(1);
    }

    @Override
    public java.util.concurrent.CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
        partial.append(data);
        if (last) {
            String s = partial.toString();
            partial.setLength(0);
            try {
                com.google.gson.JsonObject o = com.google.gson.JsonParser.parseString(s).getAsJsonObject();
                if ("cmd".equals(o.get("type").getAsString())) {
                    onCommand.accept(o.get("text").getAsString());
                }
            } catch (Exception ignored) {
            }
        }
        webSocket.request(1);
        return null;
    }

    @Override
    public java.util.concurrent.CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
        ws = null;
        return null;
    }

    @Override
    public void onError(WebSocket webSocket, Throwable error) {
        ws = null;
    }
}
