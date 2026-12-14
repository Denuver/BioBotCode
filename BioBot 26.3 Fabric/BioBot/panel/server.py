#!/usr/bin/env python3
# BioBot / BotLink - Copyright (c) 2026 Denuver (https://github.com/Denuver). All rights reserved. See LICENSE.txt.
"""BotLink server: bots (Fabric mod) <-> this server <-> browser panel.

Run:  pip install -r requirements.txt
      python server.py --token MY_SECRET --port 8765
Open: http://localhost:8765
"""
import argparse
import json
import pathlib
import time

from aiohttp import web, WSMsgType

ROOT = pathlib.Path(__file__).parent
bots = {}   # name -> {"ws", "status", "map", "frame", "since"}
uis = {}    # ws -> set(names watched) or None (=all)


async def send_json(ws, data):
    try:
        await ws.send_str(json.dumps(data))
    except Exception:
        pass


async def broadcast(data):
    for ws in list(uis):
        await send_json(ws, data)


async def broadcast_frame(name, jpeg):
    nb = name.encode()
    payload = bytes([len(nb)]) + nb + jpeg
    for ws, watch in list(uis.items()):
        if watch is None or name in watch:
            try:
                await ws.send_bytes(payload)
            except Exception:
                pass


async def bot_ws(request):
    app = request.app
    if request.query.get("token") != app["token"]:
        return web.Response(status=403, text="bad token")
    name = request.query.get("name", "bot")[:32]
    ws = web.WebSocketResponse(max_msg_size=8 * 1024 * 1024, heartbeat=20)
    await ws.prepare(request)

    old = bots.get(name)
    if old:
        await old["ws"].close()
    b = {"ws": ws, "status": {}, "map": None, "frame": None, "since": time.time()}
    bots[name] = b
    await broadcast({"type": "bot_join", "name": name})
    print(f"[+] bot {name} connected")
    try:
        async for msg in ws:
            if msg.type == WSMsgType.TEXT:
                try:
                    data = json.loads(msg.data)
                except ValueError:
                    continue
                data["name"] = name
                t = data.get("type")
                if t == "status":
                    b["status"] = data
                elif t == "map":
                    b["map"] = data
                await broadcast(data)
            elif msg.type == WSMsgType.BINARY:
                raw = msg.data
                if len(raw) < 2:
                    continue
                nl = raw[0]
                jpeg = raw[1 + nl:]
                b["frame"] = jpeg
                await broadcast_frame(name, jpeg)
    finally:
        if bots.get(name) is b:
            del bots[name]
            await broadcast({"type": "bot_leave", "name": name})
        print(f"[-] bot {name} disconnected")
    return ws


async def ui_ws(request):
    if request.query.get("token") != request.app["token"]:
        return web.Response(status=403, text="bad token")
    ws = web.WebSocketResponse(max_msg_size=1024 * 1024, heartbeat=20)
    await ws.prepare(request)
    uis[ws] = None

    await send_json(ws, {
        "type": "hello",
        "bots": [{"name": n, "status": b["status"]} for n, b in bots.items()],
    })
    for n, b in bots.items():
        if b["map"]:
            await send_json(ws, b["map"])
        if b["frame"]:
            nb = n.encode()
            await ws.send_bytes(bytes([len(nb)]) + nb + b["frame"])

    try:
        async for msg in ws:
            if msg.type != WSMsgType.TEXT:
                continue
            try:
                data = json.loads(msg.data)
            except ValueError:
                continue
            t = data.get("type")
            if t == "cmd":
                text = str(data.get("text", "")).strip()
                targets = data.get("targets") or []
                if not text:
                    continue
                sent = []
                for n in targets:
                    b = bots.get(n)
                    if b:
                        await b["ws"].send_str(json.dumps({"type": "cmd", "text": text}))
                        sent.append(n)
                await send_json(ws, {"type": "cmd_ack", "text": text, "sent": sent})
                print(f"[cmd] {text!r} -> {sent}")
            elif t == "watch":
                names = data.get("names")
                uis[ws] = set(names) if names is not None else None
    finally:
        uis.pop(ws, None)
    return ws


async def index(_request):
    return web.FileResponse(ROOT / "static" / "index.html")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--host", default="0.0.0.0")
    ap.add_argument("--port", type=int, default=8765)
    ap.add_argument("--token", default="changeme")
    args = ap.parse_args()

    app = web.Application()
    app["token"] = args.token
    app.add_routes([
        web.get("/", index),
        web.get("/ws/bot", bot_ws),
        web.get("/ws/ui", ui_ws),
    ])
    print(f"BotLink panel: http://localhost:{args.port}   token={args.token}")
    web.run_app(app, host=args.host, port=args.port, print=None)


if __name__ == "__main__":
    main()
