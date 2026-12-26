// Diary: what was asked, what was answered and what the camera saw, on one page (/diary).
// GLASSES_DIARY=1 turns it on. Everything stays in workdir/diary.jsonl on this computer.
import { appendFileSync, existsSync, readFileSync, readdirSync } from 'node:fs';
import path from 'node:path';
import { DIR, PHOTO_DIR, on } from './config.mjs';

export const DIARY_ON = on(process.env.GLASSES_DIARY);
const FILE = path.join(DIR, 'workdir', 'diary.jsonl');
const PHOTO = /^\d{4}-\d{2}\/[\w.-]+\.(jpg|png|webp|heic)$/;

export function write(entry) {
  if (!DIARY_ON) return;
  const photo = entry.photo ? path.relative(PHOTO_DIR, entry.photo) : undefined;
  appendFileSync(FILE, JSON.stringify({ t: Date.now(), ...entry, photo }) + '\n');
}

// Photos taken before the diary existed have their questions and answers in _journal.txt.
function oldPhotos(known) {
  if (!PHOTO_DIR || !existsSync(PHOTO_DIR)) return [];
  const found = [];
  for (const month of readdirSync(PHOTO_DIR).filter((d) => /^\d{4}-\d{2}$/.test(d))) {
    const journal = path.join(PHOTO_DIR, month, '_journal.txt');
    if (!existsSync(journal)) continue;
    for (const line of readFileSync(journal, 'utf8').split('\n')) {
      const [file, q, a] = line.split('\t');
      const at = file?.match(/^(\d{4}-\d{2}-\d{2})_(\d{2})-(\d{2})-(\d{2})/);
      if (!at || known.has(`${month}/${file}`)) continue;
      // The name is local time; the page shows it as it is.
      found.push({ local: `${at[1]}T${at[2]}:${at[3]}:${at[4]}`, q, a: (a || '').replace(/^→ —?/, '').trim(), photo: `${month}/${file}` });
    }
  }
  return found;
}

export function read(timeZone) {
  const own = existsSync(FILE)
    ? readFileSync(FILE, 'utf8').split('\n').filter(Boolean).flatMap((l) => { try { return [JSON.parse(l)]; } catch { return []; } })
    : [];
  for (const e of own) e.local = new Date(e.t).toLocaleString('sv-SE', { timeZone }).replace(' ', 'T');
  const all = [...own, ...oldPhotos(new Set(own.map((e) => e.photo)))];
  for (const e of all) if (e.photo && !existsSync(path.join(PHOTO_DIR, e.photo))) delete e.photo; // deleted by the user
  return all.sort((a, b) => b.local.localeCompare(a.local));
}

/** Path of a photo named in the diary, or null. */
export function photoFile(name) {
  if (!PHOTO_DIR || !PHOTO.test(name)) return null;
  const file = path.join(PHOTO_DIR, name);
  return existsSync(file) ? file : null;
}
