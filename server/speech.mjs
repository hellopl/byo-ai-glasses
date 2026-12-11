// Cuts the answer into sentences while Claude is still writing it, so that the voice can start early.
const MIN = 12; // shorter pieces ("3.", "Mr.") wait for the next one
const SILENT = /^(молчу|silent)[.!]?$/i;
// Service replies that must not be spoken: [CAMERA] and the "not meant for me" word.
const maybeService = (s) => s.startsWith('[') || SILENT.test(s) || ['молчу', 'silent'].some((w) => w.startsWith(s.toLowerCase()));

export class SpeechStream {
  constructor(emit) { this.emit = emit; this.buf = ''; this.spoken = []; this.free = false; }

  // A piece of text, or null when Claude has finished a block of it.
  push(delta) {
    this.buf += delta ?? '';
    if (!this.free) {
      const start = this.buf.trim();
      if (!start || maybeService(start)) return;
      this.free = true;
    }
    let cut;
    while ((cut = this.boundary()) > 0) { this.say(this.buf.slice(0, cut)); this.buf = this.buf.slice(cut); }
    if (delta === null) { this.say(this.buf); this.buf = ''; }
  }

  // Call with the complete answer; returns what was said.
  end(answer) {
    if (this.free) this.say(this.buf);
    else { this.free = true; this.buf = ''; this.push(answer + '\n'); this.say(this.buf); }
    this.buf = '';
    return this.spoken.join(' ');
  }

  say(text) {
    const s = text.replace(/\[(КАМЕРА|CAMERA)\]/gi, '').replace(/\s+/g, ' ').trim();
    if (!s) return;
    this.spoken.push(s);
    this.emit(s);
  }

  // Index just past the first sentence end, or -1. "3.5" does not split.
  boundary() {
    for (const m of this.buf.matchAll(/[.!?…]+["»”)]*(?=\s)|[。！？]|\n/g)) {
      const end = m.index + m[0].length;
      if (this.buf.slice(0, end).trim().length >= (/[。！？]/.test(m[0]) ? 4 : MIN)) return end;
    }
    return -1;
  }
}
