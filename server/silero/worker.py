"""Local Silero TTS for Claude Glasses.

Keeps the model in memory and listens on 127.0.0.1:8788.
POST /tts {"text": "...", "speaker": "eugene"} -> audio/wav (24 kHz, mono, 16 bit).
Started by server.mjs (see startSilero); the model and the venv live next to it and are not in git.
"""
import io
import json
import os
import re
import sys
import textwrap
import threading
import time
import wave
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import torch
from num2words import num2words

sys.path.append(os.path.dirname(os.path.abspath(__file__)))  # isolated mode (-I) leaves it out
from latin import in_russian  # noqa: E402

HERE = os.path.dirname(os.path.abspath(__file__))
MODEL = os.path.join(HERE, "model", "v5_3_ru.pt")
PORT = int(os.environ.get("SILERO_PORT", "8788"))
RATE = 24000
MAX_LEN = 800  # Silero dislikes very long chunks
MAX_CHUNK = 200  # short chunks let another request's short phrase slip in between

torch.set_num_threads(4)
model = torch.package.PackageImporter(MODEL).load_pickle("tts_models", "model")


class ShortestFirst:
    """Queue for the model: shortest first. It is held for one chunk, not for the whole text."""

    def __init__(self):
        self.cond = threading.Condition()
        self.waiting = []
        self.busy = False

    def acquire(self, size):
        with self.cond:
            me = (size, time.monotonic(), threading.get_ident())
            self.waiting.append(me)
            while self.busy or min(self.waiting) != me:
                self.cond.wait()
            self.waiting.remove(me)
            self.busy = True

    def release(self):
        with self.cond:
            self.busy = False
            self.cond.notify_all()


queue = ShortestFirst()

UNITS = [  # (regex after the number, Russian plural forms: 1, 2-4, 5+)
    (r"\s*°\s*[CС]?", ("градус", "градуса", "градусов")),
    (r"\s*%", ("процент", "процента", "процентов")),
]


def plural(n, forms):
    n = abs(n) % 100
    if 10 < n < 20:
        return forms[2]
    n %= 10
    return forms[0] if n == 1 else forms[1] if 2 <= n <= 4 else forms[2]


def say_number(s):
    s = s.replace(",", ".")
    if "." in s:
        whole, frac = s.split(".", 1)
        return f"{num2words(int(whole), lang='ru')} и {num2words(int(frac), lang='ru')}"
    return num2words(int(s), lang="ru")


def normalize(text):
    text = re.sub(r"(\d)\s+(\d{3})\b", r"\1\2", text)  # 1 200 -> 1200
    for unit, forms in UNITS:
        def repl(m, forms=forms):
            num = m.group(1)
            last = int(num.replace(",", ".").split(".")[0])
            word = forms[1] if re.search(r"[.,]", num) else plural(last, forms)
            return f"{say_number(num)} {word}"
        text = re.sub(r"(-?\d+(?:[.,]\d+)?)" + unit, repl, text)
    text = in_russian(text)
    text = re.sub(r"(\d{1,2}):(\d{2})", lambda m: f"{say_number(m.group(1))} {say_number(m.group(2)) if m.group(2) != '00' else 'ноль ноль'}", text)
    text = re.sub(r"(^|[\s(])[-−](\d)", r"\1минус \2", text)
    text = re.sub(r"\d+(?:[.,]\d+)?", lambda m: say_number(m.group(0)), text)
    text = re.sub(r"[*_#`>\[\]]", "", text)
    return re.sub(r"\s+", " ", text).strip()


def chunks(text):
    parts, cur = [], ""
    for s in re.split(r"(?<=[.!?…])\s+", text):
        if cur and len(cur) + len(s) + 1 > MAX_CHUNK:
            parts.append(cur)
            cur = s
        else:
            cur = f"{cur} {s}".strip()
    if cur:
        parts.append(cur)
    # A single sentence over the limit: split by words, losing nothing.
    return [piece for p in parts for piece in textwrap.wrap(p, MAX_LEN, break_long_words=True)]


def synth(text, speaker):
    pcm = []
    for part in chunks(normalize(text)):
        queue.acquire(len(text))
        try:
            a = model.apply_tts(text=part, speaker=speaker, sample_rate=RATE, put_accent=True, put_yo=True)
        finally:
            queue.release()
        pcm.append((a.clamp(-1, 1) * 32767).short().numpy().tobytes())
    buf = io.BytesIO()
    with wave.open(buf, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(RATE)
        w.writeframes(b"".join(pcm))
    return buf.getvalue()


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path == "/health":
            self.send(200, "application/json", json.dumps({"ok": True, "speakers": model.speakers}).encode())
        else:
            self.send(404, "text/plain", b"not found")

    def do_POST(self):
        if self.path != "/tts":
            return self.send(404, "text/plain", b"not found")
        try:
            body = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))) or b"{}")
            text = str(body.get("text", "")).strip()[:4000]
            speaker = body.get("speaker") or "eugene"
            if not text or speaker not in model.speakers:
                return self.send(400, "text/plain", b"bad request")
            t = time.time()
            audio = synth(text, speaker)
            print(f"silero {speaker} {time.time() - t:.1f}s {len(audio)}b: {text[:60]}", flush=True)
            self.send(200, "audio/wav", audio)
        except Exception as e:  # noqa: BLE001
            print("silero error", repr(e), flush=True)
            self.send(500, "text/plain", str(e).encode())

    def send(self, code, ctype, data):
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, *args):
        pass


if __name__ == "__main__":
    if "--test" in sys.argv:
        print(normalize("В гостиной 19,8 °C, влажность 41%. Завтра -3°, в 7:30 1 200 мм."))
        sys.exit(0)
    synth("Привет.", "eugene")  # warm-up: the first synthesis is noticeably slower
    print(f"silero ready on {PORT}, speakers {model.speakers}", flush=True)
    ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
