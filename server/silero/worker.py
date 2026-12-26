"""Local Silero TTS for BYO AI Glasses.

Keeps the model in memory and listens on 127.0.0.1:8788.
POST /tts {"text": "...", "speaker": "eugene"} -> audio/wav (24 kHz, mono, 16 bit).
With "stream": true -> audio/pcm (the same samples without a header), sent piece by piece as they are made;
"cut": false keeps a long first sentence whole.
Started by server.mjs (see startSilero); the model and the venv live next to it and are not in git.
"""
import ctypes
import io
import json
import os
import re
import select
import socket
import sys
import textwrap
import threading
import time
import wave
from concurrent.futures import ThreadPoolExecutor
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

# glibc gives threads memory pools of their own and hardly ever returns them: a busy evening left 25 pools of
# 60 MB. Two are enough. This has to run before torch starts its threads; other systems have no such call.
try:
    libc = ctypes.CDLL(None)
    libc.mallopt(-8, 2)  # M_ARENA_MAX
except (OSError, AttributeError):
    libc = None

import torch  # noqa: E402
from num2words import num2words  # noqa: E402

sys.path.append(os.path.dirname(os.path.abspath(__file__)))  # isolated mode (-I) leaves it out
from latin import in_russian  # noqa: E402

HERE = os.path.dirname(os.path.abspath(__file__))
MODEL = os.path.join(HERE, "model", "v5_3_ru.pt")
PORT = int(os.environ.get("SILERO_PORT", "8788"))
RATE = 24000
# Insurance against slow memory growth: the process ends once a night and server.mjs starts it again.
# Local time HH:MM; empty = never.
RESTART_AT = os.environ.get("SILERO_RESTART_AT", "04:30")
QUIET = 120  # seconds without speech before the nightly restart
MAX_LEN = 800  # Silero dislikes very long chunks
MAX_CHUNK = 200  # short chunks let another request's short phrase slip in between
FIRST_CHUNK = 90  # streaming: a longer first sentence is cut at a comma, so that the sound starts sooner
FIRST_MIN = 30  # but not into scraps: their intonation is poor

model = torch.package.PackageImporter(MODEL).load_pickle("tts_models", "model")
# After the load: the Silero package itself calls torch.set_num_threads(1) when it is imported.
# One core stays free for the rest of the machine (Home Assistant).
torch.set_num_threads(max(1, (os.cpu_count() or 2) - 1))


class ShortestFirst:
    """Queue for the model: shortest first. It is held for one chunk, not for the whole text."""

    def __init__(self):
        self.cond = threading.Condition()
        self.waiting = []
        self.busy = False
        self.used = time.monotonic()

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
            self.used = time.monotonic()
            self.cond.notify_all()

    def close_if_quiet(self, seconds):
        """Takes the queue for good if nobody has spoken for that long."""
        with self.cond:
            if self.busy or self.waiting or time.monotonic() - self.used < seconds:
                return False
            self.busy = True
            return True


queue = ShortestFirst()


def nightly_restart():
    """Ends the process at RESTART_AT, or later in the night at the first quiet moment."""
    while time.strftime("%H:%M") != RESTART_AT:
        time.sleep(20)
    while not queue.close_if_quiet(QUIET):
        time.sleep(10)
    print("silero: nightly restart", flush=True)
    os._exit(0)


# The model always runs in the same thread: with a new one for every request its buffers were never reused.
engine = ThreadPoolExecutor(1, thread_name_prefix="silero")
TRIM_AFTER = 20  # seconds without work
idle = None


def trim_when_idle():
    """Gives unused memory back to the system once nothing has been said for a while."""
    global idle
    if libc is None or not hasattr(libc, "malloc_trim"):
        return
    if idle:
        idle.cancel()
    idle = threading.Timer(TRIM_AFTER, lambda: engine.submit(libc.malloc_trim, 0))
    idle.daemon = True
    idle.start()


def say(text, speaker):
    """Raw audio of one part."""
    a = model.apply_tts(text=text, speaker=speaker, sample_rate=RATE, put_accent=True, put_yo=True)
    return (a.clamp(-1, 1) * 32767).short().numpy().tobytes()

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


STRESS_FILE = os.path.join(HERE, "stress.txt")
_stress = {"mtime": None, "rules": []}


def stress_rules():
    """Words with a fixed stress from stress.txt (yours, not in git), reloaded when the file changes."""
    try:
        mtime = os.path.getmtime(STRESS_FILE)
    except OSError:
        return []
    if mtime != _stress["mtime"]:
        rules = []
        with open(STRESS_FILE, encoding="utf-8") as f:
            for line in f:
                line = line.split("#", 1)[0].strip()
                if "=" in line:
                    word, form = (s.strip() for s in line.split("=", 1))
                    if word and form:
                        rules.append((re.compile(r"(?<!\w)" + re.escape(word) + r"(?!\w)", re.IGNORECASE), form))
        _stress.update(mtime=mtime, rules=rules)
    return _stress["rules"]


def add_stress(text):
    """Puts Silero's "+" stress marks on the words from stress.txt."""
    for rx, form in stress_rules():
        text = rx.sub(lambda m, form=form: (form[0].upper() if m.group(0)[0].isupper() else form[0].lower()) + form[1:], text)
    return text


def normalize(text):
    text = add_stress(text)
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


def cut_first(parts):
    """Cuts a long first part at the first sentence end or clause boundary."""
    if not parts or len(parts[0]) <= FIRST_CHUNK:
        return parts
    first = parts[0]
    for mark in (r"[.!?…]\s+", r"[,;:]\s+|\s[—–-]\s+"):
        ends = [m.end() for m in re.finditer(mark, first) if FIRST_MIN <= m.end() <= len(first) - FIRST_MIN]
        if ends and ends[0] <= FIRST_CHUNK:
            return [first[: ends[0]].strip(), first[ends[0] :].strip(), *parts[1:]]
    return parts


def pieces(text, speaker, cut=False):
    """Raw audio of the text, part by part."""
    parts = chunks(normalize(text))
    for part in cut_first(parts) if cut else parts:
        queue.acquire(len(part))
        try:
            pcm = engine.submit(say, part, speaker).result()
        finally:
            queue.release()
            trim_when_idle()
        yield pcm


def synth(text, speaker):
    buf = io.BytesIO()
    with wave.open(buf, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(RATE)
        w.writeframes(b"".join(pieces(text, speaker)))
    return buf.getvalue()


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"  # chunked answers: a broken stream is not mistaken for a finished one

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
            if body.get("stream") is True:
                return self.stream(text, speaker, t, body.get("cut") is not False)
            audio = synth(text, speaker)
            print(f"silero {speaker} {time.time() - t:.1f}s {len(audio)}b: {text[:60]}", flush=True)
            self.send(200, "audio/wav", audio)
        except Exception as e:  # noqa: BLE001
            print("silero error", repr(e), flush=True)
            self.send(500, "text/plain", str(e).encode())

    def listener_left(self):
        ready, _, _ = select.select([self.connection], [], [], 0)
        return bool(ready) and self.connection.recv(1, socket.MSG_PEEK) == b""

    def stream(self, text, speaker, t, cut):
        source = pieces(text, speaker, cut)
        piece = next(source)  # an error before any sound is still an ordinary 500
        first = time.time() - t
        self.close_connection = True
        self.send_response(200)
        self.send_header("Content-Type", f"audio/pcm;rate={RATE}")
        self.send_header("Transfer-Encoding", "chunked")
        self.send_header("Connection", "close")
        self.end_headers()
        size = 0
        try:
            while piece is not None:
                self.wfile.write(b"%x\r\n%s\r\n" % (len(piece), piece))
                self.wfile.flush()
                size += len(piece)
                if self.listener_left():  # interrupted: free the model for the next answer
                    raise BrokenPipeError
                piece = next(source, None)
            self.wfile.write(b"0\r\n\r\n")
        except (BrokenPipeError, ConnectionResetError):
            print(f"silero: the listener left after {size}b", flush=True)
            return
        except Exception as e:  # noqa: BLE001 — headers are out: break the connection, the client sees a cut stream
            print("silero stream error", repr(e), flush=True)
            return
        print(f"silero {speaker} first {first:.1f}s, all {time.time() - t:.1f}s {size}b: {text[:60]}", flush=True)

    def send(self, code, ctype, data):
        self.close_connection = True
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, *args):
        pass


if __name__ == "__main__":
    if "--test" in sys.argv:
        print(normalize("В гостиной 19,8 °C, влажность 41%. Завтра -3°, в 7:30 1 200 мм."))
        sys.exit(0)
    synth("Привет.", "eugene")  # warm-up: the first synthesis is noticeably slower
    if RESTART_AT:
        threading.Thread(target=nightly_restart, daemon=True).start()
    print(f"silero ready on {PORT}, speakers {model.speakers}", flush=True)
    ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
