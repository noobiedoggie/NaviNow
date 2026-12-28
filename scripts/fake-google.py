"""Stands in for Google in CI: same addresses, same messages, no key. Lets the emulator play a whole conversation."""
import base64, json, math, re, struct, sys
from aiohttp import web, WSMsgType

KEY = "test-key-0123456789-abcdef"
steps = ["open", "tap", "done"]


def log(*a): print(*a, flush=True)


def beep(seconds):
    n = int(24000 * seconds)
    return base64.b64encode(struct.pack(f"<{n}h", *(int(6000 * math.sin(i * .06)) for i in range(n)))).decode()


def decide(text):
    """The next action of a task: open the settings, go into the network page, finish."""
    row = re.search(r'(?m)^(\d+) \w+ "[^"]*Network', text)
    if steps[0] == "open": name, args = "open_app", {"name": "Settings"}
    elif steps[0] == "tap" and not row: return "wait", {"seconds": 1, "label": "J'attends"}
    elif steps[0] == "tap": name, args = "tap", {"id": int(row[1])}
    else: name, args = "done", {"success": True, "summary": "C'est ouvert."}
    if len(steps) > 1: steps.pop(0)
    return name, {**args, "label": f"Test {name}"}


async def helium(req):
    body = await req.json()
    parts = body["contents"][0]["parts"]
    log("HELIUM key", req.headers.get("x-goog-api-key") == KEY, "image", any("inlineData" in p for p in parts), "-> saturated")
    return web.json_response({"error": {"code": 503, "message": "The model is overloaded.", "status": "UNAVAILABLE"}}, status=503)


async def live(req):
    ws = web.WebSocketResponse(max_msg_size=0)
    await ws.prepare(req)
    setup = json.loads((await ws.receive()).data)["setup"]
    agent = "Never speak" in setup["systemInstruction"]["parts"][0]["text"]
    who = "AGENT" if agent else "VOICE"
    log(who, setup["model"], "key", req.headers.get("x-goog-api-key") == KEY)
    # Google answers in binary frames.
    send = lambda o: ws.send_bytes(json.dumps(o).encode())
    await send({"setupComplete": {}})
    heard, asked, image = 0, False, False

    async def speak(text):
        await send({"serverContent": {"outputTranscription": {"text": text}}})
        await send({"serverContent": {"modelTurn": {"parts": [{"inlineData": {"mimeType": "audio/pcm;rate=24000", "data": beep(1.2)}}]}}})
        await send({"serverContent": {"turnComplete": True}})

    async for m in ws:
        if m.type not in (WSMsgType.TEXT, WSMsgType.BINARY): break
        o = json.loads(m.data)
        rt = o.get("realtimeInput", {})
        if "video" in rt: image = True
        if "audio" in rt:
            heard += 1
            if heard == 25 and not asked and len(steps) == 3:  # only once: later conversations get no answer at all
                asked = True
                log("VOICE heard the microphone")
                await send({"serverContent": {"inputTranscription": {"text": "Ouvre la page réseau des paramètres"}}})
                await send({"toolCall": {"functionCalls": [{"id": "c1", "name": "run_task", "args": {"goal": "Ouvre la page réseau des paramètres"}}]}})
        if "toolResponse" in o:
            log("VOICE tool answer", json.dumps(o["toolResponse"]))
            await speak("Je lance ça.")
        if "text" in rt:
            if agent:
                name, args = decide(rt["text"])
                log("AGENT image", image, "->", name)
                await send({"toolCall": {"functionCalls": [{"id": "a", "name": name, "args": args}]}})
            else:
                log("VOICE told:", rt["text"])
                await speak("C'est ouvert.")
    log(who, "closed after", heard, "sounds")
    return ws


app = web.Application(client_max_size=64 << 20)
app.router.add_post("/v1beta/models/{m}:generateContent", helium)
app.router.add_get("/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent", live)
web.run_app(app, host="127.0.0.1", port=int(sys.argv[1]), print=None)
