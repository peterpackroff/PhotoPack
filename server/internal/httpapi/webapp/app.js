'use strict';
// The web page of PhotoPack: the app in a browser. It talks to the same API, and logs in at DSM on the same address.
(function () {
// This file is also the worker that reads HEIC: browsers outside Apple cannot, so a free library (heif/) does it off
// the page.
if (typeof document === 'undefined') {
  importScripts('heif/libheif.js');
  const ready = fetch('heif/libheif.wasm').then((r) => r.arrayBuffer()).then((wasmBinary) => libheif({ wasmBinary }));
  onmessage = async (e) => {
    try {
      const image = new (await ready).HeifDecoder().decode(e.data)[0];
      const width = image.get_width(), height = image.get_height();
      image.display({ data: new Uint8ClampedArray(width * height * 4), width, height }, (shown) => {
        image.free();
        postMessage(shown ? { width, height, data: shown.data } : {});
      });
    } catch (err) { postMessage({}); }
  };
  return;
}
const base = location.pathname.replace(/web\/?$/, '');
const page = document.getElementById('page');
const layer = document.getElementById('layer');
const note = document.getElementById('note');
const overlay = document.getElementById('over');

// The button that opened the box on the screen stays sharp and blue: a copy of it lies over the blur, where the button is,
// and a touch on it closes the box (the owner, 2026-12-29). A box that takes the place of another keeps the same button.
let pressedButton = null, triggerCopy = null;
const press = (e) => {
  // A press in the box itself keeps the button that opened it, also while the next box is fetched.
  if (layer.contains(e.target)) return;
  const button = e.target.closest?.('button:not(.ph)');
  pressedButton = button ? { button, at: button.getBoundingClientRect() } : null;
};
addEventListener('pointerdown', press, true);
addEventListener('keydown', (e) => { if (e.key === 'Enter' || e.key === ' ') press(e); }, true);
new MutationObserver(() => {
  const veil = layer.querySelector(':scope > .veil');
  if (!veil) { triggerCopy = null; return; }
  if (!triggerCopy) {
    const { button, at } = pressedButton || {};
    if (!button || !at.width) return;
    triggerCopy = button.cloneNode(true);
    triggerCopy.classList.remove('over');
    triggerCopy.classList.add('trigger');
    triggerCopy.onclick = closeLayer;
    Object.assign(triggerCopy.style, { left: at.left + 'px', top: at.top + 'px', width: at.width + 'px', height: at.height + 'px' });
  }
  if (!triggerCopy.isConnected) veil.after(triggerCopy);
}).observe(layer, { childList: true });

// ---- small helpers ----
const svg = (name, size) => {
  const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  s.setAttribute('viewBox', '0 -960 960 960'); s.setAttribute('width', size || 24); s.setAttribute('height', size || 24); s.setAttribute('fill', 'currentColor');
  const p = document.createElementNS('http://www.w3.org/2000/svg', 'path'); p.setAttribute('d', ICONS[name] || ''); s.append(p); return s;
};
// The face finder: the bust with a large question mark across it, drawn as in the app (ui/Symbols.kt).
const faceFinder = () => {
  const s = svg('person');
  const mark = 'M424-320q0-81 14.5-116.5T500-514q41-36 62.5-62.5T584-637q0-41-27.5-68T480-732q-51 0-77.5 31T365-638l-103-44q21-64 77-111t141-47q105 0 161.5 58.5T698-641q0 50-21.5 85.5T609-475q-49 47-59.5 71.5T539-320H424Zm56 240q-33 0-56.5-23.5T400-160q0-33 23.5-56.5T480-240q33 0 56.5 23.5T560-160q0 33-23.5 56.5T480-80Z';
  for (const gap of [true, false]) {
    const p = document.createElementNS('http://www.w3.org/2000/svg', 'path');
    p.setAttribute('d', mark); p.setAttribute('transform', 'translate(96 -20) scale(0.8)');
    if (gap) { p.setAttribute('fill', '#F9F2E6'); p.setAttribute('stroke', '#F9F2E6'); p.setAttribute('stroke-width', '90'); }
    s.append(p);
  }
  return s;
};
// The people that belong together: the bust with a chain across it, drawn as the face finder.
const personLink = (ground) => {
  const s = svg('person');
  for (const gap of [true, false]) {
    const p = document.createElementNS('http://www.w3.org/2000/svg', 'path');
    p.setAttribute('d', ICONS.link); p.setAttribute('transform', 'translate(96 -20) scale(0.8)');
    if (gap) { p.setAttribute('fill', ground); p.setAttribute('stroke', ground); p.setAttribute('stroke-width', '90'); }
    s.append(p);
  }
  return s;
};
// h('div.a.b', {onclick}, children...)
const h = (tag, props, ...kids) => {
  const [name, ...classes] = tag.split('.');
  const e = document.createElement(name || 'div');
  if (classes.length) e.className = classes.join(' ');
  if (name === 'button') e.type = 'button';
  for (const [k, v] of Object.entries(props || {})) if (v !== undefined) e[k] = v;
  e.append(...kids.flat().filter((k) => k !== null && k !== undefined && k !== false));
  return e;
};
const btn = (text, run, plain) => h('button.btn' + (plain ? '.o' : ''), { onclick: act(run) }, text);
// A Save button shows "Saving..." and fills with blue while the save is on its way, and cannot be pressed again.
// The bar moves at the pace this kind of save has had before: even up to 95 % at that time, then slower and slower towards
// 99 %, so that it never stands still. The times are kept in the browser, the newest counting for half.
const savingFill = (elapsed, expected) => { const part = elapsed / expected; return part <= 1 ? 0.95 * part : 0.95 + 0.04 * (1 - Math.exp(1 - part)); };
const whileSaving = async (button, kind, run) => {
  if (button.classList.contains('saving')) return;
  const label = button.textContent;
  button.classList.add('saving');
  const fill = h('span.fill', { ariaHidden: 'true' }, t('Saving...'));
  button.replaceChildren(h('span', null, t('Saving...')), fill);
  const times = store.get('saveTimes', {}), expected = times[kind] || 1700, started = performance.now();
  let frame;
  const step = () => {
    // Where the bar shows how far an upload is, that is what counts.
    if (!button.classList.contains('progress')) fill.style.clipPath = `inset(0 ${(1 - savingFill(performance.now() - started, expected)) * 100}% 0 0)`;
    frame = requestAnimationFrame(step);
  };
  step();
  try {
    await run();
    const took = Math.round(performance.now() - started), all = store.get('saveTimes', {});
    if (took >= 100) store.set('saveTimes', { ...all, [kind]: all[kind] ? Math.round((all[kind] + took) / 2) : took });
  } finally { cancelAnimationFrame(frame); button.classList.remove('saving'); button.replaceChildren(label); }
};
const saveBtn = (kind, run) => { const b = h('button.btn', { onclick: act(() => whileSaving(b, kind, run)) }, t('Save')); return b; };
// Delete and Share are always shown as their icons, never as the words alone.
const iconBtn = (icon, label, run) => h('button.btn', { title: label, ariaLabel: label, onclick: act(run) }, svg(icon));
const round = (icon, label, run, on) => h('button.c' + (on ? '.on' : ''), { title: label, ariaLabel: label, onclick: act(run) }, svg(icon));
// The plus of the bottom bar is blue.
// Upload stands first in a plus menu, in blue (the owner, 2027-01-02).
const uploadRow = (album) => { const r = row('', t('Upload'), () => { closeLayer(); pickUpload(album); }); r.classList.add('up'); return r; };
const plus = (label, run) => { const b = round('add', label, run); b.classList.add('plus'); return b; };
const field = (placeholder, value, type) => h('input.field', { placeholder, value: value || '', type: type || 'text', ariaLabel: placeholder });
// The mark of a choice: a square with a thin line, blue with a cream tick when chosen. Lines that are not a choice have none.
const tick = (on) => h('i.tick' + (on ? '.on' : ''), null, on ? svg('check', 16) : null);
const check = (label, on) => { const box = h('input', { type: 'checkbox', checked: !!on }); const l = h('label', null, box, label); l.box = box; return l; };
// A line of an order: the name, and on the chosen one an arrow for the way it goes (up undefined on the others).
const arrowRow = (label, up, run) => h('button.r.arrow', { onclick: act(run) }, h('span', null, label), h('b', null, up === undefined ? '' : svg(up ? 'north' : 'south', 18)));
// Up for A–Z and oldest first, down for Z–A and newest first. A tap on the chosen order turns it round.
const chose = (order, by) => ({ by, up: order.by === by ? !order.up : by === 'name' });
// The mark of a filter: an empty square, with a brown tick as heavy as the icons in the chosen one.
const filterTick = (on) => h('i.tick.filter', null, on ? svg('check', 22) : null);
const filterRow = (icon, label, run, on, end) => h('button.r', { onclick: act(run), ariaPressed: String(!!on) }, h('b', null, filterTick(on)), h('b', null, icon ? svg(icon, 22) : ''), h('span', null, label), end ? svg('chevron_right', 30) : null);
// A folder with folders in it has the thin arrow right after its name: end is 'fold' when folded, 'open' when open.
const row = (icon, label, run, ticked, end) => h('button.r' + (end === 'fold' || end === 'open' ? '.after' : ''), { onclick: act(run) }, h('b', null, ticked === undefined ? '' : tick(ticked)), h('b', null, icon ? svg(icon, 22) : ''), h('span', null, label), end === 'fold' || end === 'open' ? foldArrow(end === 'open') : end ? svg('chevron_right', 30) : null);
let noteTimer = 0;
const say = (text) => { note.textContent = text; note.hidden = !text; clearTimeout(noteTimer); noteTimer = setTimeout(() => { note.hidden = true; }, 6000); };
// Every action says what went wrong in one place.
function act(run) { return async (event) => { if (event) event.stopPropagation(); try { await run(event); } catch (e) { say(e.message); } }; }
const store = {
  get: (k, d) => { try { return JSON.parse(localStorage.getItem('pp.' + k)) ?? d; } catch (e) { return d; } },
  set: (k, v) => localStorage.setItem('pp.' + k, JSON.stringify(v)),
};
const cap = (text) => text.charAt(0).toUpperCase() + text.slice(1);
const day = (iso) => new Date(iso).toLocaleDateString(LOCALE, { day: 'numeric', month: 'long', year: 'numeric', timeZone: 'UTC' });
const b64 = (buf) => btoa(String.fromCharCode(...new Uint8Array(buf))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
const unb64 = (s) => Uint8Array.from(atob(s.replace(/-/g, '+').replace(/_/g, '/')), (c) => c.charCodeAt(0));

document.documentElement.lang = LANG;
// The names of countries are told in the chosen language; English is as the server has it.
const regions = LANG !== 'en' && window.Intl && Intl.DisplayNames ? new Intl.DisplayNames([LOCALE], { type: 'region' }) : null;
const countryName = (code, name) => { try { return (regions && code && regions.of(String(code).toUpperCase())) || name; } catch (e) { return name; } };
const allPlaces = async () => {
  const data = await api('GET', 'places');
  for (const c of data.countries || []) c.name = countryName(c.code, c.name);
  return data;
};

// The flag of a language, 24 x 16.
const FLAGS = {
  da: [['rect', { width: 24, height: 16, fill: '#C8102E' }], ['path', { d: 'M7 0h3v16H7zM0 6.5h24v3H0z', fill: '#fff' }]],
  en: [['rect', { width: 24, height: 16, fill: '#012169' }], ['path', { d: 'M0 0l24 16M24 0L0 16', stroke: '#fff', 'stroke-width': 3 }],
    ['path', { d: 'M0 0l24 16M24 0L0 16', stroke: '#C8102E', 'stroke-width': 1.2 }], ['path', { d: 'M12 0v16M0 8h24', stroke: '#fff', 'stroke-width': 5 }],
    ['path', { d: 'M12 0v16M0 8h24', stroke: '#C8102E', 'stroke-width': 3 }]],
  fr: [['rect', { width: 24, height: 16, fill: '#fff' }], ['rect', { width: 8, height: 16, fill: '#0055A4' }], ['rect', { x: 16, width: 8, height: 16, fill: '#EF4135' }]],
  es: [['rect', { width: 24, height: 16, fill: '#AA151B' }], ['rect', { y: 4, width: 24, height: 8, fill: '#F1BF00' }]],
  de: [['rect', { width: 24, height: 16, fill: '#000' }], ['rect', { y: 5.33, width: 24, height: 5.34, fill: '#DD0000' }], ['rect', { y: 10.67, width: 24, height: 5.33, fill: '#FFCE00' }]],
};
const flag = (code) => {
  const ns = 'http://www.w3.org/2000/svg';
  const s = document.createElementNS(ns, 'svg');
  s.setAttribute('viewBox', '0 0 24 16'); s.setAttribute('width', 24); s.setAttribute('height', 16); s.setAttribute('aria-hidden', 'true');
  for (const [name, attributes] of FLAGS[code]) {
    const e = document.createElementNS(ns, name);
    for (const [k, v] of Object.entries(attributes)) e.setAttribute(k, v);
    s.append(e);
  }
  return s;
};
// A pill that shows the choice; a press opens the list of them. Each choice makes its own content.
const dropdown = (choices, value, chosen) => {
  const button = h('button.btn.o', { ariaExpanded: 'false' });
  const list = h('div.dd-list', { hidden: true });
  const open = (on) => {
    list.hidden = !on; button.ariaExpanded = String(on);
    if (button.lastChild && button.lastChild.tagName === 'svg') button.replaceChild(foldArrow(on, 1), button.lastChild);
  };
  const set = (v) => {
    const choice = choices.find((c) => c.value === v);
    button.replaceChildren(...(choice ? choice.make() : [String(v ?? '')]), foldArrow(button.ariaExpanded === 'true', 1));
  };
  button.onclick = () => open(list.hidden);
  list.append(...choices.map((c) => h('button', { onclick: act(() => { open(false); set(c.value); return chosen(c.value); }) }, c.make())));
  const e = h('div.dd', null, button, list);
  e.set = set;
  set(value);
  return e;
};

// ---- the session ----
let token = sessionStorage.getItem('pp.token') || localStorage.getItem('pp.token') || '';
let me = null;
const cookie = (value, extra) => {
  document.cookie = 'id=' + value + '; path=' + base + '; SameSite=Strict' + (location.protocol === 'https:' ? '; Secure' : '') + extra;
};
class LoggedOut extends Error {}
async function request(method, path, body, raw) {
  const headers = {};
  if (token) headers['X-SYNO-TOKEN'] = token;
  if (body && !raw) headers['Content-Type'] = 'application/json';
  if (raw) headers['Content-Type'] = 'application/octet-stream';
  const answer = await fetch(base + 'api/v1/' + path, { method, headers, body: raw ? body : body ? JSON.stringify(body) : undefined });
  if (answer.status === 401) { showStart(); throw new LoggedOut(t('Please log in again.')); }
  if (!answer.ok) {
    const data = await answer.json().catch(() => ({}));
    if (answer.status === 403 && data.error === 'this device is not trusted') { showUntrusted(); throw new LoggedOut(''); }
    throw Object.assign(new Error(tError(data.error)), { status: answer.status });
  }
  return answer;
}
async function api(method, path, body) {
  const answer = await request(method, path, body);
  return answer.status === 204 ? {} : answer.json();
}
// Pictures are fetched with the token, so they are turned into local addresses. The oldest are let go.
const pictures = new Map();
function picture(path) {
  let p = pictures.get(path);
  if (p) { pictures.delete(path); pictures.set(path, p); return p; }
  p = request('GET', path).then((a) => a.blob()).then((b) => { p.bytes = b.size; return URL.createObjectURL(b); });
  p.catch(() => pictures.delete(path));
  pictures.set(path, p);
  while (pictures.size > store.get('cache', 600)) {
    const [old, value] = pictures.entries().next().value;
    pictures.delete(old); value.then((u) => URL.revokeObjectURL(u)).catch(() => {});
  }
  return p;
}
const thumb = (id, size) => 'photos/' + encodeURIComponent(id) + '/thumbnail?size=' + (size || 'medium');
// ---- sharp pictures of HEIC, and "Convert to jpg" ----
// Not on iPhone, iPad and Mac, which show HEIC themselves. The JPG stays in this browser only.
const convertsHeic = !/iPhone|iPad|iPod|Macintosh/.test(navigator.userAgent);
const isHeic = (p) => /\.hei[cf]$/i.test(p.name || '');
const jpgKey = (p) => p.id + '|' + (p.turn || 0);
const jpgDb = () => new Promise((resolve, reject) => {
  const open = indexedDB.open('photopack', 1);
  open.onupgradeneeded = () => open.result.createObjectStore('jpg');
  open.onsuccess = () => resolve(open.result);
  open.onerror = () => reject(open.error);
});
const jpgDo = async (mode, work) => {
  const db = await jpgDb();
  return new Promise((resolve, reject) => {
    const tx = db.transaction('jpg', mode);
    const asked = work(tx.objectStore('jpg'));
    tx.oncomplete = () => { db.close(); resolve(asked && asked.result); };
    tx.onerror = tx.onabort = () => { db.close(); reject(tx.error); };
  });
};
// The oldest go when the chosen room is full.
const jpgKeep = async (key, blob) => {
  await jpgDo('readwrite', (s) => s.put({ blob, at: Date.now() }, key));
  const [keys, values] = await Promise.all([jpgDo('readonly', (s) => s.getAllKeys()), jpgDo('readonly', (s) => s.getAll())]);
  const all = keys.map((k, i) => ({ k, ...values[i] })).sort((a, b) => a.at - b.at);
  let used = all.reduce((sum, x) => sum + x.blob.size, 0);
  const room = store.get('jpgroom', 10240) * 1024 * 1024;
  for (const x of all) {
    if (used <= room || x.k === key) break;
    used -= x.blob.size;
    await jpgDo('readwrite', (s) => s.delete(x.k));
  }
};
const readHeic = (buffer) => new Promise((resolve, reject) => {
  const worker = new Worker(base + 'web/app.js');
  worker.onmessage = (e) => { worker.terminate(); if (e.data.data) resolve(new ImageData(e.data.data, e.data.width, e.data.height)); else reject(new Error('heic')); };
  worker.onerror = () => { worker.terminate(); reject(new Error('heic')); };
  worker.postMessage(buffer, [buffer]);
});
// An upright JPEG of the original, at most `max` on its longest side. One at a time: it takes much memory.
let making = Promise.resolve();
const makeJpg = (p, from, max = 4096) => {
  const made = making.then(async () => {
    const original = from || await (await request('GET', 'photos/' + encodeURIComponent(p.id) + '/original')).blob();
    const source = await createImageBitmap(original).catch(async () => createImageBitmap(await readHeic(await original.arrayBuffer())));
    const by = Math.min(1, max / Math.max(source.width, source.height));
    const w = Math.round(source.width * by), height = Math.round(source.height * by);
    const onItsSide = p.turn === 90 || p.turn === 270;
    const canvas = h('canvas', { width: onItsSide ? height : w, height: onItsSide ? w : height });
    const g = canvas.getContext('2d');
    g.translate(canvas.width / 2, canvas.height / 2); g.rotate((p.turn || 0) * Math.PI / 180);
    g.drawImage(source, -w / 2, -height / 2, w, height);
    source.close();
    return new Promise((resolve, reject) => canvas.toBlob((b) => (b ? resolve(b) : reject(new Error('jpg'))), 'image/jpeg', 0.9));
  });
  making = made.catch(() => {});
  return made;
};
// The address of the converted JPG, or null when this photo has not been converted here.
const convertedUrl = async (p) => {
  const kept = await jpgDo('readonly', (s) => s.get(jpgKey(p))).catch(() => null);
  return kept ? URL.createObjectURL(kept.blob) : null;
};
const sharpUrl = async (p) => {
  if (!isHeic(p)) return picture(thumb(p.id, 'zoom'));
  const kept = await convertedUrl(p);
  if (kept) return kept;
  const blob = await makeJpg(p);
  await jpgKeep(jpgKey(p), blob).catch(() => {});
  return URL.createObjectURL(blob);
};
const convertToJpg = async (photos) => {
  let done = 0;
  for (const p of photos) {
    try {
      if (!await jpgDo('readonly', (s) => s.getKey(jpgKey(p)))) await jpgKeep(jpgKey(p), await makeJpg(p));
      done++;
    } catch (e) { /* counted below */ }
  }
  say(done === photos.length ? t('{0} converted.', done) : t('{0} converted, {1} could not be converted.', done, photos.length - done));
};
// ---- download ----
// One file is saved as it is; several are put in one zip file. HEIC is made into JPG here, never on the server.

// The date, the place and the camera of a HEIC picture are put into the JPG made of it, which is already upright.
const withExif = async (from, jpg) => {
  const b = new Uint8Array(await from.arrayBuffer());
  const mark = (i, text) => [...text].every((c, k) => b[i + k] === c.charCodeAt(0));
  for (let i = 0; i < b.length - 10; i++) {
    if (!mark(i, 'Exif\0\0') || !(mark(i + 6, 'II*\0') || mark(i + 6, 'MM\0*'))) continue;
    const tiff = b.slice(i + 6, i + 6 + 65000);
    const view = new DataView(tiff.buffer), little = tiff[0] === 0x49;
    const first = view.getUint32(4, little);
    for (let k = 0; first + 2 <= tiff.length && k < view.getUint16(first, little); k++) {
      const at = first + 2 + 12 * k;
      if (at + 12 > tiff.length) break;
      if (view.getUint16(at, little) === 0x0112) view.setUint16(at + 8, 1, little);
    }
    const length = tiff.length + 8;
    const head = new Uint8Array([0xff, 0xd8, 0xff, 0xe1, length >> 8, length & 255, 0x45, 0x78, 0x69, 0x66, 0, 0]);
    return new Blob([head, tiff, jpg.slice(2)], { type: 'image/jpeg' });
  }
  return jpg;
};
const crcTable = Array.from({ length: 256 }, (_, n) => { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; return c >>> 0; });
// A zip file that only stores: pictures and videos are packed already.
const zipOf = async (files) => {
  const parts = [], index = [], used = new Set();
  let offset = 0;
  for (const file of files) {
    let name = file.name;
    for (let n = 1; used.has(name.toLowerCase()); n++) name = file.name.replace(/(\.[^.]*)?$/, ' (' + n + ')$1');
    used.add(name.toLowerCase());
    let crc = 0xffffffff;
    for (const byte of new Uint8Array(await file.blob.arrayBuffer())) crc = crcTable[(crc ^ byte) & 255] ^ (crc >>> 8);
    crc = (crc ^ 0xffffffff) >>> 0;
    const text = new TextEncoder().encode(name);
    const d = file.date;
    const time = (d.getHours() << 11) | (d.getMinutes() << 5) | (d.getSeconds() >> 1);
    const day = (Math.max(0, d.getFullYear() - 1980) << 9) | ((d.getMonth() + 1) << 5) | d.getDate();
    const record = (size, signature, at) => {
      const view = new DataView(new ArrayBuffer(size));
      view.setUint32(0, signature, true);
      // Version needed, names in UTF-8, stored, time, day, check sum, the two sizes and the length of the name.
      view.setUint16(at, 20, true); view.setUint16(at + 2, 0x0800, true); view.setUint16(at + 6, time, true); view.setUint16(at + 8, day, true);
      view.setUint32(at + 10, crc, true); view.setUint32(at + 14, file.blob.size, true); view.setUint32(at + 18, file.blob.size, true); view.setUint16(at + 22, text.length, true);
      return view;
    };
    const local = record(30, 0x04034b50, 4);
    const central = record(46, 0x02014b50, 6);
    central.setUint16(4, 20, true); central.setUint32(42, offset, true);
    parts.push(local, text, file.blob);
    index.push(central, text);
    offset += 30 + text.length + file.blob.size;
  }
  const size = index.reduce((sum, x) => sum + x.byteLength, 0);
  const end = new DataView(new ArrayBuffer(22));
  end.setUint32(0, 0x06054b50, true); end.setUint16(8, files.length, true); end.setUint16(10, files.length, true);
  end.setUint32(12, size, true); end.setUint32(16, offset, true);
  return new Blob([...parts, ...index, end], { type: 'application/zip' });
};
const saveFile = (name, blob) => {
  const a = h('a', { href: URL.createObjectURL(blob), download: name });
  document.body.append(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(a.href), 60000);
};
// A box with buttons has no X: Cancel closes it.
const askBox = (...kids) => dialog('', ...kids).firstChild.remove();
const progressBar = (label) => {
  const fill = h('span.fill', { ariaHidden: 'true' }, label);
  const bar = h('div.btn.saving.progress', null, h('span', null, label), fill);
  bar.to = (fraction) => { fill.style.clipPath = 'inset(0 ' + (100 - Math.round(100 * fraction)) + '% 0 0)'; };
  bar.to(0);
  return bar;
};
// The original or the video of a Live Photo, with how far it has come.
const fetchBlob = async (path, part) => {
  const response = await request('GET', path);
  const length = Number(response.headers.get('Content-Length'));
  if (!length || !response.body) return response.blob();
  const reader = response.body.getReader(), chunks = [];
  for (let got = 0; ;) {
    const { done: end, value } = await reader.read();
    if (end) break;
    chunks.push(value); got += value.length; part(got / length);
  }
  return new Blob(chunks, { type: response.headers.get('Content-Type') || '' });
};
const downloadPhotos = (photos) => {
  const live = photos.filter((p) => p.media === 'live').length;
  if (!live) return askJpg(photos, false);
  askBox(h('div', null, live === 1 ? t('Download the video of 1 Live Photo too?') : t('Download the video of {0} Live Photos too?', live)),
    h('div.foot.pair', null, btn(t('Photo only'), () => { closeLayer(); askJpg(photos, false); }, true), btn(t('Photo and video'), () => { closeLayer(); askJpg(photos, true); })));
};
const askJpg = (photos, videos) => {
  const heic = convertsHeic ? photos.filter(isHeic).length : 0;
  if (!heic || store.get('dljpg', false)) { runDownload(photos, videos, heic > 0); return; }
  const always = check(t("Don't ask again"), false);
  askBox(h('div', null, heic === 1 ? t('Convert 1 HEIC photo to JPG?') : t('Convert {0} HEIC photos to JPG?', heic)), always,
    h('div.foot.pair', null, cancel(), btn(t('Convert to JPG'), () => { if (always.box.checked) store.set('dljpg', true); closeLayer(); runDownload(photos, videos, true); })));
};
const runDownload = async (photos, videos, convert) => {
  const total = photos.length + (videos ? photos.filter((p) => p.media === 'live').length : 0);
  const zipped = total > 1;
  let stopped = false, automatic = true;
  const bar = progressBar(zipped ? t('Generating zip file...') : t('Downloading...'));
  const stop = () => btn(t('Cancel'), () => { stopped = true; closeLayer(); }, true);
  const foot = h('div.foot', null, stop());
  const auto = check(t('Download automatically when the file is packed and ready'), true);
  const close = btn(t('Close'), closeLayer, true);
  close.classList.add('brown');
  auto.box.onchange = () => { automatic = auto.box.checked; close.hidden = !automatic; foot.hidden = automatic; };
  foot.hidden = zipped;
  const box = h('div.dlg', null, bar, ...(zipped ? [auto, close] : []), foot);
  layer.replaceChildren(h('div.veil.dim'), box);
  const files = [];
  let done = 0, failed = 0;
  const add = (name, blob, p) => files.push({ name, blob, date: new Date(p.taken_at.slice(0, 19)) });
  for (const p of photos) {
    if (stopped) return;
    const path = 'photos/' + encodeURIComponent(p.id);
    const base = (p.name || p.id).replace(/\.[^.]*$/, '');
    try {
      let blob = await fetchBlob(path + '/original', (part) => bar.to((done + part) / total));
      let name = p.name || p.id + '.jpg';
      if (convert && isHeic(p)) { blob = await withExif(blob, await makeJpg(p, blob, 8192)); name = base + '.jpg'; }
      add(name, blob, p);
      bar.to(++done / total);
      if (videos && p.media === 'live') { add(base + '.mov', await fetchBlob(path + '/live', (part) => bar.to((done + part) / total)), p); bar.to(++done / total); }
    } catch (e) { failed++; }
  }
  if (stopped) return;
  const fail = () => say(t('{0} downloaded, {1} could not be.', photos.length - failed, failed));
  if (!files.length) { if (box.isConnected) closeLayer(); fail(); return; }
  const name = zipped ? 'PhotoPack.zip' : files[0].name;
  const file = zipped ? await zipOf(files) : files[0].blob;
  if (stopped) return;
  const hand = () => {
    saveFile(name, file);
    state.marked.clear(); redraw();
    if (failed) fail();
  };
  if (!automatic) {
    askBox(h('div', null, t('The file is ready.')), h('div.foot.pair', null, cancel(), btn(t('Download'), () => { closeLayer(); hand(); })));
    return;
  }
  hand();
  if (!box.isConnected) return;
  const last = progressBar(t('Downloading...'));
  box.replaceChildren(last);
  requestAnimationFrame(() => last.to(1));
  setTimeout(() => { if (box.isConnected) closeLayer(); }, 1200);
};

// Shown above the photos until it is closed. The first + is drawn as a plus in a circle.
const heicNote = () => {
  const text = t('Apple HEIC-images may occur blurred in preview. You can click + on selected images to choose "Convert to jpg".');
  const at = text.indexOf('+');
  const box = h('div.heicnote', null,
    h('span', null, text.slice(0, at), svg('add_circle', 18), text.slice(at + 1)),
    h('button', { title: t('Close'), ariaLabel: t('Close'), onclick: () => { store.set('heicnote', true); box.remove(); } }, svg('close', 20)));
  return box;
};

// A picture is only fetched when it comes into sight.
const seen = new IntersectionObserver((entries) => {
  for (const entry of entries) {
    if (!entry.isIntersecting) continue;
    seen.unobserve(entry.target);
    const img = entry.target;
    fill(img, 2000);
  }
}, { rootMargin: '600px' });
// A request can fail while the server is busy, so it is asked again for as long as the picture is on the page: a place
// that gave up stayed empty. The gradient runs until there is an answer. A file that has no thumbnail (415, 422) is not asked for again;
// a photo that is not found (404) may be on its way.
const fill = (img, wait) => picture(img.dataset.src).then((u) => { img.src = u; img.classList.remove('wait'); }).catch((e) => {
  img.parentElement?.classList.add('blank');
  if ([401, 415, 422].includes(e.status) || (e.status === 404 && !img.dataset.src.startsWith('photos/'))) { img.remove(); return; }
  setTimeout(() => { if (img.isConnected) fill(img, Math.min(wait * 2, 10000)); }, wait);
});
// The gradient over the place of a picture while it is fetched; all of them go in step.
const waiting = (img) => { img.classList.add('wait'); img.style.animationDelay = -(Date.now() % 1400) + 'ms'; return img; };
// An empty picture of the shape of the photo holds its place until it is here.
const holdPlace = (img, p) => {
  const by = 1000 / Math.max(p.width, p.height, 1000);
  const empty = '<svg xmlns="http://www.w3.org/2000/svg" width="' + (p.width * by || 1000) + '" height="' + (p.height * by || 1000) + '"/>';
  img.src = URL.createObjectURL(new Blob([empty], { type: 'image/svg+xml' }));
  img.onload = () => { URL.revokeObjectURL(img.src); img.onload = null; };
  return waiting(img);
};
// Empty fields stand where the content comes, with the gradient over them (the owner's choice, 2026-12-29).
const skel = (cls) => waiting(h('span.skel' + cls));
const skeleton = (kind) => {
  const many = (n, make) => Array.from({ length: n }, make);
  if (kind === 'faces') return h('div.faces', null, many(18, () => h('span.face', null, skel('.ph'), skel('.name'))));
  if (kind === 'albums') return h('div.albums', null, many(8, () => h('span.album', null, skel('.ph'), skel('.name'))));
  if (kind === 'lines') return h('div', null, many(8, () => skel('.row-line')));
  return h('div.squares', null, many(30, () => skel('.ph')));
};
// Shows the fields only when the answer is not here at once; a screen that was closed meanwhile is not opened again.
async function fetching(show, kind, work) {
  let main = null;
  const timer = setTimeout(() => { main = h('main', null, skeleton(kind)); show(main); }, 150);
  try {
    const answer = await work;
    if (main && !main.isConnected) return new Promise(() => {});
    return answer;
  } catch (e) {
    main?.replaceChildren();
    throw e;
  } finally { clearTimeout(timer); }
}
const lazy = (path) => { const img = waiting(h('img', { alt: '' })); img.dataset.src = path; seen.observe(img); return img; };

// ---- login ----
async function dsm(fields) {
  const answer = await fetch('/webapi/entry.cgi', { method: 'POST', body: new URLSearchParams({ api: 'SYNO.API.Auth', version: '6', ...fields }) });
  return answer.json();
}
const loginErrors = { 400: 'Wrong user name or password.', 401: 'This account is disabled.', 402: 'This account is not allowed to sign in.', 403: 'Enter the code from your authenticator app.', 404: 'The verification code is wrong. Try the next code.', 406: 'This account requires two-step verification.', 407: 'This connection is blocked after too many failed attempts.', 408: 'The password has expired. Change it on your server.', 409: 'The password has expired. Change it on your server.', 410: 'A new password is required. Change it on your server.' };

function forget() {
  token = ''; me = null;
  sessionStorage.removeItem('pp.token'); localStorage.removeItem('pp.token');
  cookie('', '; Max-Age=0');
}
// The bottom of every screen is kept for buttons, on a bar, always at the same place. The buttons of the row at the top
// are moved down to it; Back, Close, the search fields, the choice of tabs and a button marked 'top' stay where they are.
function dock(root) {
  const bar = h('div.bar');
  // A page has no footer: its plus floats at the bottom, and the other buttons go up into the header (the owner, 2027-01-02).
  const place = (b) => { if (root !== page) bar.append(b); else if (b.classList.contains('plus')) root.append(b); else topBar.querySelector('.search, .me').before(b); };
  root.querySelectorAll(':scope > .sub > .tools > .c, :scope > .sub > .tools > .btn').forEach((b) => { if (b.title !== t('Back') && b.title !== t('Close') && !b.classList.contains('top')) place(b); });
  root.querySelectorAll(':scope > .sub').forEach((s) => { if (!s.querySelector('button, input, h2')) s.remove(); });
  if (root !== page) root.append(bar);
}
// On the pages with a bar the actions on marked photos are in it too; what is marked and the X stay at the top. In a box and
// on a page with an arrow back the plus stays at the top.
function dockActions(head, bar) {
  if (!bar) return;
  bar.querySelector('.acts')?.remove();
  const acts = head?.querySelector('.acts');
  if (acts) bar.append(acts);
}
function screen(...kids) {
  closeOver(); closeLayer(); document.querySelector('.viewer')?.remove();
  page.replaceChildren(h('div.center', null, ...kids));
}
const logo = () => h('img', { src: 'web/logo.png', alt: 'PhotoPack', width: 100 });
// The screens of the login look as those of Mailpack do, with PhotoPack's own logo.
const gate = (...kids) => {
  closeOver(); closeLayer(); document.querySelector('.viewer')?.remove();
  page.replaceChildren(h('div.gate', null, logo(), ...kids));
};
// The marks in front of the fields: Font Awesome Free (solid user and lock), CC BY 4.0.
const MARKS = {
  user: 'M224 256c70.7 0 128-57.3 128-128S294.7 0 224 0 96 57.3 96 128s57.3 128 128 128zm89.6 32h-16.7c-22.2 10.2-46.9 16-72.9 16s-50.6-5.8-72.9-16h-16.7C60.2 288 0 348.2 0 422.4V464c0 26.5 21.5 48 48 48h352c26.5 0 48-21.5 48-48v-41.6c0-74.2-60.2-134.4-134.4-134.4z',
  lock: 'M400 224h-24v-72C376 68.2 307.8 0 224 0S72 68.2 72 152v72H48c-26.5 0-48 21.5-48 48v192c0 26.5 21.5 48 48 48h352c26.5 0 48-21.5 48-48V272c0-26.5-21.5-48-48-48zm-104 0H152v-72c0-39.7 32.3-72 72-72s72 32.3 72 72v72z',
};
const mark = (name) => {
  const ns = 'http://www.w3.org/2000/svg';
  const s = document.createElementNS(ns, 'svg'), p = document.createElementNS(ns, 'path');
  s.setAttribute('viewBox', '0 0 448 512'); s.setAttribute('aria-hidden', 'true');
  p.setAttribute('d', MARKS[name]); s.append(p);
  return h('span', null, s);
};
function showLogin() {
  forget();
  const account = field(t('User name')); account.autocomplete = 'username';
  const password = field(t('Password'), '', 'password'); password.autocomplete = 'current-password';
  const code = field(t('Verification code')); code.autocomplete = 'one-time-code';
  const codeRow = h('div.row', { hidden: true }, code);
  const form = h('form.gateform', null, h('div.row', null, mark('user'), account), h('div.row', null, mark('lock'), password), codeRow,
    h('button.primary', { type: 'submit' }, t('Log-in')));
  form.onsubmit = async (e) => {
    e.preventDefault();
    try {
      const fields = { method: 'login', account: account.value, passwd: password.value, format: 'sid', enable_syno_token: 'yes' };
      // DSM trusts this computer after a code, and does not ask for one here again.
      const trusted = 'pp.device.' + account.value.trim().toLowerCase();
      const device = localStorage.getItem(trusted);
      if (device) Object.assign(fields, { device_name: 'PhotoPack web', device_id: device });
      if (code.value.trim()) Object.assign(fields, { otp_code: code.value.trim(), enable_device_token: 'yes', device_name: 'PhotoPack web' });
      const answer = await dsm(fields);
      if (!answer.success) {
        const n = answer.error && answer.error.code;
        if (n === 403 || n === 404) codeRow.hidden = false;
        throw new Error(t(loginErrors[n] || 'Your server answered with an error.'));
      }
      token = answer.data.synotoken || '';
      if (answer.data.did) localStorage.setItem(trusted, answer.data.did);
      localStorage.setItem('pp.token', token);
      cookie(answer.data.sid, '; Max-Age=2592000');
      await showStart();
    } catch (err) { say(err.message); }
  };
  gate(form);
}

// Only trusted devices may show the photos, and this one is not: that is all it is told, until another device trusts it.
function showUntrusted() {
  if (page.querySelector('.untrusted')) return;
  lib.run++; lib.loading = false; lib.photos = [];
  keptList.clear(); searchKept = null;
  sessionStorage.removeItem('pp.settings');
  closeOver(); closeLayer(); document.querySelector('.viewer')?.remove();
  page.replaceChildren(h('div.sub', null, h('div.tools', null, heading('PhotoPack'))),
    h('main.setpage.untrusted', null, h('div.part', null,
      words(t('This device is not trusted, so your photos are not shown here.')),
      words(t('Open PhotoPack on a trusted device, and choose Settings and Security. Tick "Trusted" next to this device.')))),
    h('div.bar', null, btn(t('Log out'), logOut, true), btn(t('Try again'), async () => { page.replaceChildren(); await showStart(); })));
}
let starting = false;
async function showStart() {
  if (starting) return;
  starting = true;
  try {
    const headers = token ? { 'X-SYNO-TOKEN': token } : {};
    const answer = await fetch(base + 'api/v1/me', { headers });
    if (!answer.ok) { showLogin(); return; }
    me = await answer.json();
    const state = await (await fetch(base + 'api/v1/web/passkey', { headers })).json();
    // After a change of language: straight back in, if the passkey still holds.
    if (state.registered && sessionStorage.getItem('pp.settings') && (await fetch(base + 'api/v1/folders', { headers })).ok) { await openLibrary(); return; }
    if (!window.PublicKeyCredential) { gate(h('div.gateform.second', null, h('p', null, t('2-factor authentication is mandatory')))); say(t('Open PhotoPack with its https address in a browser with Face ID.')); return; }
    if (state.registered && state.verified && !faceEvery()) await openLibrary();
    else {
      gate(h('div.gateform.second', null,
        h('p', null, t('Peter loves you and wants to protect you. So he makes you use Face ID just ONCE, and then this device is remembered, so you will not need Face ID again. In return, you can use Face ID from now on. Otherwise it is only a matter of time before you get hacked.')),
        h('p', null, h('strong', null, t('Hugs'))),
        h('button.primary', { type: 'button', onclick: act(state.registered ? unlock : register) }, t(state.registered ? 'Sign in with passkey' : 'Add passkey')),
        state.registered ? h('button.secondary', { type: 'button', onclick: act(logOut) }, t('Use another account')) : null));
    }
  } finally { starting = false; }
}
// Whether Face ID is asked for every time the page is opened, or only when logging in on this device.
const faceEvery = () => store.get('faceEvery', false);
function faceChoice() {
  const c = check(t('Use Face ID every time you open PhotoPack'), faceEvery());
  c.box.onchange = () => { store.set('faceEvery', c.box.checked); };
  return c;
}
async function register() {
  const c = await api('POST', 'web/passkey/challenge');
  const made = await navigator.credentials.create({ publicKey: {
    challenge: unb64(c.challenge), rp: { id: c.rp_id, name: 'PhotoPack' },
    user: { id: unb64(c.user_id), name: c.user_name, displayName: c.user_name },
    pubKeyCredParams: [{ type: 'public-key', alg: -7 }, { type: 'public-key', alg: -257 }],
    authenticatorSelection: { userVerification: 'required', residentKey: 'preferred' }, attestation: 'none',
  } });
  await api('POST', 'web/passkey/register', {
    id: made.id, client_data: b64(made.response.clientDataJSON), auth_data: b64(made.response.getAuthenticatorData()),
    public_key: b64(made.response.getPublicKey()), algorithm: made.response.getPublicKeyAlgorithm(), keep: !faceEvery(),
  });
  await openLibrary();
}
async function unlock() {
  const c = await api('POST', 'web/passkey/challenge');
  const got = await navigator.credentials.get({ publicKey: {
    challenge: unb64(c.challenge), rpId: c.rp_id, userVerification: 'required',
    allowCredentials: c.ids.map((id) => ({ type: 'public-key', id: unb64(id) })),
  } });
  await api('POST', 'web/passkey/verify', {
    id: got.id, client_data: b64(got.response.clientDataJSON), auth_data: b64(got.response.authenticatorData), signature: b64(got.response.signature), keep: !faceEvery(),
  });
  await openLibrary();
}
async function logOut() {
  try { await forgetBrowser(); } catch (e) { /* the server forgets it when the push service does */ }
  try { await dsm({ method: 'logout', _sid: (document.cookie.match(/(?:^|; )id=([^;]*)/) || [])[1] || '' }); } catch (e) { /* the cookie goes all the same */ }
  lib.photos = []; pictures.clear();
  await keptList.clear(); searchKept = null;
  showLogin();
}

// ---- the library ----
const VIEWS = ['filled', 'adapted', 'actual', 'squares', 'detail'];
const VIEW_NAMES = { filled: 'Squares', adapted: 'Portrait', actual: 'Original', squares: 'Dates', detail: 'Details' };
// The owner's own icons of the views, as in the app (ui/ViewSymbols.kt).
const VIEW_ICONS = {
  filled: 'M0 0h8v8h-8zM10 0h8v8h-8zM20 0h8v8h-8zM0 10h8v8h-8zM10 10h8v8h-8zM20 10h8v8h-8zM0 20h8v8h-8zM10 20h8v8h-8zM20 20h8v8h-8z',
  adapted: 'M0 0h8v13h-8zM10 0h8v13h-8zM20 0h8v13h-8zM0 15h8v13h-8zM10 15h8v13h-8zM20 15h8v13h-8z',
  actual: 'M0 1.5h8v5h-8zM11.5 0h5v8h-5zM20 1.5h8v5h-8zM1.5 10h5v8h-5zM10 11.5h8v5h-8zM20 11.5h8v5h-8zM1.5 20h5v8h-5zM10 21.5h8v5h-8zM21.5 20h5v8h-5z',
  squares: 'M20 0h8v8h-8zM0 10h8v8h-8zM10 10h8v8h-8zM20 10h8v8h-8zM10 20h8v8h-8zM20 20h8v8h-8z',
  detail: 'M0 0h8v8h-8zM10 1h18v2h-18zM10 5h12v2h-12zM0 10h8v8h-8zM10 11h18v2h-18zM10 15h12v2h-12zM0 20h8v8h-8zM10 21h18v2h-18zM10 25h12v2h-12z',
};
const viewIcon = (view) => {
  const s = svg('');
  s.setAttribute('viewBox', '0 0 28 28');
  s.firstChild.setAttribute('d', VIEW_ICONS[view]);
  return s;
};
// How many photos stand on a row until the user zooms: the choice under Settings, or what fits the width.
const PER_ROW = [1, 3, 5, 7, 9, 11, 13, 15];
const galleryWidth = () => Math.max(320, page.clientWidth - 96);
const perRow = () => {
  const fits = galleryWidth() / store.get('cell', 170);
  return store.get('perRow', PER_ROW.reduce((best, n) => (Math.abs(n - fits) < Math.abs(best - fits) ? n : best)));
};
const cellSize = () => state.cell || Math.floor(galleryWidth() / perRow());
const cellWidth = () => (state.cell ? state.cell + 'px' : 'calc((100% - ' + (perRow() - 1) * 4 + 'px) / ' + perRow() + ' - 0.5px)');
const lib = { photos: [], folders: [], loading: false, run: 0 };
const state = {
  tab: 'photos', period: 'All', sort: 'captured', oldestFirst: false, filter: 'all', media: '', view: store.get('view', 'actual'),
  // The size of a photo after a zoom, in pixels; 0 is as chosen under Settings.
  cell: 0, showScreenshots: true, person: null, personIds: null, marked: new Set(), last: null,
};

async function openLibrary() {
  lib.folders = await api('GET', 'folders');
  // The setup of the first login, if it was not done here or in the app.
  if (me && !me.setup_done) { sessionStorage.removeItem('pp.settings'); showWelcome(); return; }
  state.tab = 'photos'; state.marked.clear();
  render();
  loadPhotos();
  if (sessionStorage.getItem('pp.settings')) { sessionStorage.removeItem('pp.settings'); showSettings(); }
  tellThisBrowser().catch(() => {});
  tellStorage();
  openNotified().catch((e) => say(e.message));
}
// The list of photos is kept in this browser, month by month, with what the server says each month hashes to. It is shown
// at once, and only the months that have another hash are asked for again.
const keptList = {
  do: async (mode, work) => {
    try {
      const db = await new Promise((resolve, reject) => {
        const open = indexedDB.open('photopack-list', 1);
        open.onupgradeneeded = () => open.result.createObjectStore('list');
        open.onsuccess = () => resolve(open.result);
        open.onerror = () => reject(open.error);
      });
      return await new Promise((resolve, reject) => {
        const tx = db.transaction('list', mode);
        const asked = work(tx.objectStore('list'));
        tx.oncomplete = () => { db.close(); resolve(asked && asked.result); };
        tx.onerror = tx.onabort = () => { db.close(); reject(tx.error); };
      });
    } catch (e) { return undefined; } // a browser that keeps nothing reads the list every time
  },
  async read() { const got = await this.do('readonly', (s) => s.get('mine')); return got && me && got.owner === me.id ? got.months : null; },
  write(months) { return me && this.do('readwrite', (s) => s.put({ owner: me.id, months }, 'mine')); },
  clear() { return this.do('readwrite', (s) => s.delete('mine')); },
};
const monthAfter = (month) => { const [y, m] = month.split('-').map(Number); return new Date(Date.UTC(y, m, 1)).toISOString().slice(0, 7); };
async function pagesOf(query, each) {
  let cursor = '';
  do {
    const data = await api('GET', 'photos?limit=500' + query + (cursor ? '&cursor=' + encodeURIComponent(cursor) : ''));
    if (each(data.items) === false) return;
    cursor = data.next_cursor || '';
  } while (cursor);
}
// With more months than this to read again, the whole list is quicker.
const MANY_MONTHS = 24;
async function loadPhotos() {
  const run = ++lib.run;
  lib.loading = true;
  try {
    const kept = await keptList.read();
    if (run !== lib.run) return;
    if (kept && !lib.photos.length) { lib.photos = kept.flatMap((m) => m.items); if (state.tab === 'photos') refresh(); }
    // Asked before the photos: a photo that changes in between gives its month another hash the next time.
    const months = await api('GET', 'photos/months').then((d) => d.items, (e) => { if (e instanceof LoggedOut) throw e; return null; });
    if (run !== lib.run) return;
    const had = new Map((kept || []).map((m) => [m.month, m]));
    const changed = months && kept ? months.filter((m) => had.get(m.month)?.hash !== m.hash) : null;
    let next;
    if (changed && changed.length <= MANY_MONTHS) {
      const fresh = new Map();
      for (const { month } of changed) {
        const items = [];
        await pagesOf('&from=' + month + '-01T00:00:00Z&to=' + monthAfter(month) + '-01T00:00:00Z', (page) => { items.push(...page); });
        if (run !== lib.run) return;
        fresh.set(month, items);
      }
      next = months.map((m) => ({ ...m, items: fresh.get(m.month) || had.get(m.month).items }));
      lib.photos = next.flatMap((m) => m.items);
    } else {
      const all = [];
      let first = !kept;
      await pagesOf('', (page) => {
        if (run !== lib.run) return false;
        all.push(...page);
        if (first) { lib.photos = all.slice(); if (state.tab === 'photos') refresh(); first = false; }
      });
      if (run !== lib.run) return;
      lib.photos = all;
      next = months && months.map((m) => ({ ...m, items: all.filter((p) => p.taken_at.startsWith(m.month)) }));
    }
    if (next) await keptList.write(next);
  } catch (e) {
    if (!(e instanceof LoggedOut)) say(e.message);
    // The connection was lost: the library is read again as soon as the server answers.
    const again = () => { if (run === lib.run) api('GET', 'me').then(() => openLibrary(), () => setTimeout(again, 3000)); };
    if (e instanceof TypeError) setTimeout(again, 3000);
  }
  if (run === lib.run) { lib.loading = false; if (state.tab === 'photos') refresh(); }
}
const byId = (ids) => lib.photos.filter((p) => ids.has(p.id));
// What the filter box is working on: the library, or the album that is open.
let narrowing = state, narrowed = () => render();
// Every album starts with everything shown; the view and the order stay.
const albumLook = { view: 'squares', sort: 'captured', oldestFirst: false, showScreenshots: true };
const freshLook = () => Object.assign(albumLook, { filter: 'all', media: '', team: '', person: null, personIds: null });
// The look of the open page: of the albums, or of the page of a person, which has more to choose from.
let openLook = albumLook;
const lookFiltered = () => openLook.filter !== 'all' || !!openLook.media || !!openLook.person || !!openLook.chosen && KINDS.some((k) => openLook.chosen[k].size);
// What the photos of a person can be narrowed to. Everybody who is chosen must be in a photo; of the places, albums and
// tags it is enough to have one of each.
const KINDS = ['people', 'places', 'albums', 'tags'];
const choiceName = (c) => (c.path ? folderTitle(c.path) : c.name || t('No place'));
function chosenShow({ chosen, choices }, id) {
  return KINDS.every((kind) => {
    const picked = choices[kind].filter((c) => chosen[kind].has(c.id));
    return !picked.length || (kind === 'people' ? picked.every((c) => c.photos.has(id)) : picked.some((c) => c.photos.has(id)));
  });
}
// What the filter of a place leaves; [of] is the place it belongs to, and another place begins with everything.
const placeLook = {};
function shown(all = lib.photos, s = state) {
  const list = all.filter((p) => {
    if (s.person && !s.personIds.has(p.id)) return false;
    if (s.chosen && !chosenShow(s, p.id)) return false;
    if (!s.showScreenshots && p.screenshot && s.media !== 'screenshot') return false;
    if (s.media === 'screenshot' && !p.screenshot) return false;
    if (s.media && s.media !== 'screenshot' && p.media !== s.media) return false;
    switch (s.filter) {
      case 'favourites': return p.favorite;
      case 'edited': return p.edited;
      case 'shared': return p.shared_with_me;
      case 'byme': return p.shared_by_me;
      case 'team': return (p.shared_in || []).some((where) => !s.team || inFolder(where, s.team));
      case 'unfiled': return !p.in_album;
      default: return true;
    }
  });
  const key = s.sort === 'added' ? 'added_at' : 'taken_at';
  const newest = list.sort((a, b) => (a[key] < b[key] ? 1 : a[key] > b[key] ? -1 : 0));
  const inOrder = s.oldestFirst ? newest.reverse() : newest;
  return s.sort === 'favourites' ? favouritesFirst(inOrder) : inOrder;
}
// The favorites first, and within each part the order that the list had.
const favouritesFirst = (list) => [...list.filter((p) => p.favorite), ...list.filter((p) => !p.favorite)];

const initials = () => {
  const parts = (me.name || '').split(/[\s._-]+/).filter(Boolean);
  return (parts.length > 1 ? parts[0][0] + parts[parts.length - 1][0] : (parts[0] || '?').slice(0, 2)).toUpperCase();
};
const account = () => h('button.me', { title: me.name, ariaLabel: t('Profile'), onclick: act(accountMenu) }, initials());
let topBar = null;
// The search stands beside the tabs; under Albums it looks among the albums (the owner, 2027-01-02).
let albumsShown = [];
const headerSearch = () => { const b = round('search', t('Search'), () => (state.tab === 'albums' ? albumSearchBox(albumsShown) : searchBox())); b.classList.add('search'); return b; };
// Marking is on while photos are marked, and after "Select photos" before any is (the owner, 2027-01-02).
const picking = () => !!state.picking || state.marked.size > 0;
const stopPicking = () => { state.picking = false; state.marked.clear(); };
const pickButton = () => { const b = h('button', { onclick: act(() => { if (picking()) stopPicking(); else state.picking = true; showMarks(); }) }, t('Select photos')); b.classList.add('selpick'); return b; };
// Plain blue text, not a button to look at. The header stays the same while photos are marked, with the plus before it.
function markHeader() {
  if (!topBar) return;
  topBar.querySelectorAll('.picked').forEach((e) => e.remove());
  let pick = topBar.querySelector('.selpick');
  if (!pick && picking()) { pick = pickButton(); topBar.querySelector('.me').before(pick); }
  topBar.classList.toggle('picking', picking());
  if (pick) pick.textContent = t(picking() ? 'Deselect photos' : 'Select photos');
  if (!picking()) return;
  const add = round('add', t('Add'), () => { if (!state.marked.size) throw new Error(t('Select photos first.')); return photoMenu(byId(state.marked)); });
  add.classList.add('picked');
  pick.before(add);
}
function frame(...kids) {
  const tab = (id, label) => h('button' + (state.tab === id ? '.on' : ''), { onclick: act(() => go(id)) }, label);
  closeOver(); closeLayer(); seen.disconnect();
  topBar = h('header', null, round('menu', t('Menu'), menuBox), h('nav', null, tab('photos', t('Photos')), tab('albums', t('Albums')), tab('delte', t('Shared'))), headerSearch(), state.tab === 'photos' ? pickButton() : null, account());
  page.replaceChildren(topBar, ...kids.filter(Boolean));
  markHeader();
  // A page with an arrow back has its buttons at the top only: no bar of shortcuts and no camera (the owner, 2026-12-30).
  if (kids[0]?.classList.contains('pagebar')) return;
  dock(page);
  topBar.querySelector('.selpick, .me').before(cameraButton());
}
// The camera button, at the far right of the bottom bar. On a phone it opens the phone's own camera, and what it takes is
// uploaded; a computer lets the user pick a file.
function shoot(accept) {
  const input = h('input', { type: 'file', accept, capture: 'environment' });
  input.onchange = act(() => upload([...input.files].map(shotFile), null));
  input.click();
}
// Named as in the app: photo- or video- and the time.
function shotFile(file) {
  const ending = (/\.[^.]+$/.exec(file.name) || [''])[0].toLowerCase();
  return new File([file], (file.type.startsWith('video/') ? 'video-' : 'photo-') + file.lastModified + ending, { type: file.type, lastModified: file.lastModified });
}
// The camera of Android does not switch between photo and video in the browser, so the button asks first.
function cameraButton() {
  const button = round('photo_camera', t('Camera'), () => (/android/i.test(navigator.userAgent)
    ? sortMenu(button, row('', t('Photo'), () => { closeLayer(); shoot('image/*'); }), row('', t('Video'), () => { closeLayer(); shoot('video/*'); }))
    : shoot('image/*,video/*')));
  button.classList.add('shoot');
  return button;
}
async function go(tab) {
  state.tab = tab; stopPicking(); cellOf = '';
  if (tab === 'photos') render();
  else if (tab === 'albums') await showAlbums();
  else showSharedFolder();
}
// Delte: every photo of the shared folders of the NAS, not those in a user's own home.
function showSharedFolder() {
  const shared = new Set(lib.folders.filter((f) => f.kind === 'shared').map((f) => f.id));
  const list = lib.photos.filter((p) => shared.has(p.folder_id)).sort((a, b) => (a.taken_at < b.taken_at ? 1 : -1));
  state.tab = 'delte';
  frame(rowBar(), h('main', null, list.length
    ? h('div.squares', null, list.map((p, i) => h('button.ph', { title: p.name, onclick: act(() => openViewer(list, i)) }, lazy(thumb(p.id)))))
    : btn(t('Share'), () => showShares('mine'))));
}
// The title of a page: one line, a long one two, and one that is longer still is written smaller, without breaking a word.
function fitHeading(el) {
  el.style.fontSize = '';
  let size = parseFloat(getComputedStyle(el).fontSize);
  const tooBig = () => el.scrollWidth > el.clientWidth || el.offsetHeight > 2.5 * parseFloat(getComputedStyle(el).lineHeight);
  while (size > 1 && tooBig()) el.style.fontSize = --size + 'px';
}
function heading(title) {
  const el = h('h2', null, title);
  let width = 0;
  new ResizeObserver(() => { if (el.clientWidth !== width) { width = el.clientWidth; fitHeading(el); } }).observe(el);
  return el;
}
const titleBar = (title, back, ...tools) => h('div.sub.pagebar', null, h('div.tools', null, round('arrow_back', t('Back'), back), heading(title)), h('div.tools', null, tools));
const rowBar = (...tools) => h('div.sub', null, h('div.tools', null, tools));

// The row above the photos. The account stands alone at the far right and never moves.
function libraryBar() {
  return h('div.sub', null, h('div.tools', null, plus(t('Upload'), () => pickUpload()), round('filter_list', t('Sort and filter'), filterBox, state.filter !== 'all' || !!state.media || !!state.person)));
}
let currentList = [];
let currentMain = null;
function render() {
  frame(libraryBar(), content());
}
function refresh() {
  if (state.tab !== 'photos') return;
  const top = currentMain ? currentMain.scrollTop : 0;
  const open = layer.childElementCount;
  if (open) { const main = content(); currentMain?.replaceWith(main); currentMain = main; document.querySelector('.scrub')?.remove(); addScrub(main); }
  else render();
  keepScroll = top;
}
function content() {
  const list = shown();
  currentList = list;
  const main = h('main');
  currentMain = main;
  takesDrops(main, () => null);
  if (convertsHeic && !store.get('heicnote', false) && list.some(isHeic)) main.append(heicNote());
  if (!list.length && lib.loading) { main.append(skeleton('squares')); return main; }
  if (!list.length) { main.append(h('p', null, t(lib.folders.length ? 'There are no photos in your folders yet.' : 'PhotoPack has no folders that you may see yet.'))); return main; }
  if (state.period !== 'All') { sizedFor(state.period); return periods(main, list); }
  sizedFor('photos/' + state.view);
  list.order = state.sort;
  grid(main, list, state.view);
  setTimeout(() => addScrub(main), 0);
  return main;
}
function addScrub(main) {
  document.querySelector('.scrub')?.remove();
  if (state.period !== 'All' || state.tab !== 'photos') return;
  const years = [...new Set(currentList.map((p) => p.taken_at.slice(0, 4)))];
  if (years.length < 2) return;
  page.append(h('div.scrub', null, years.map((y) => h('button', { onclick: () => main.showYear(y) }, y))));
}
// Years and Months, as in the app: every photo under the name of its year or month, the newest at the top. The rows fill
// from the right, and older sections are added below.
function periods(main, list) {
  const years = state.period === 'Years';
  const sections = [];
  // By favorites the years and months stay, with the favorites first in each.
  const byFavourite = state.sort === 'favourites';
  const byTaken = byFavourite ? [...list].sort((a, b) => (a.taken_at < b.taken_at ? 1 : a.taken_at > b.taken_at ? -1 : 0)) : list;
  if (byFavourite && state.oldestFirst) byTaken.reverse();
  for (const p of byTaken) {
    const key = (state.sort === 'added' ? p.added_at : p.taken_at).slice(0, years ? 4 : 7);
    if (!sections.length || sections[sections.length - 1].key !== key) sections.push({ key, items: [] });
    sections[sections.length - 1].items.push(p);
  }
  if (byFavourite) sections.forEach((s) => { s.items = favouritesFirst(s.items); });
  main.classList.add('periods');
  main.resized = () => main.style.setProperty('--n', Math.max(state.cell ? 1 : 3, Math.floor(galleryWidth() / cellSize())));
  main.resized();
  if (picking()) main.classList.add('marking');
  // As on the iPhone: a year opens its months, and a month all photos at that place.
  const open = (key) => {
    state.period = years ? 'Months' : 'All';
    render();
    currentMain.showYear(key);
  };
  let next = 0;
  const end = h('div', null, ' ');
  const more = (atLeast) => {
    let count = 0;
    while (next < sections.length && count < atLeast) {
      const s = sections[next++];
      const title = years ? s.key : cap(new Date(s.key + '-01T00:00:00Z').toLocaleDateString(LOCALE, { month: 'long', year: 'numeric', timeZone: 'UTC' }));
      const cells = s.items.map((p) => {
        const c = cell(p, list, main);
        const mark = c.onclick;
        c.onclick = (ev) => {
          if (ev.target.closest('.mark') || ev.shiftKey || ev.ctrlKey || ev.metaKey || picking()) { mark(ev); return; }
          open(p.taken_at.slice(0, years ? 4 : 7));
        };
        return c;
      });
      const box = h('section', null, h('h2', null, title), h('div.per', null, cells));
      box.dataset.key = s.key;
      main.insertBefore(box, end);
      count += s.items.length;
    }
  };
  main.append(end);
  main.showYear = (key) => {
    const at = sections.findIndex((s) => s.key.startsWith(key));
    if (at < 0) return;
    while (next <= at) more(120);
    main.querySelectorAll('section')[at].scrollIntoView();
  };
  setTimeout(() => {
    const back = keepScroll;
    keepScroll = 0;
    if (!next) more(120);
    while (back && next < sections.length && main.scrollHeight < back + main.clientHeight) more(120);
    if (back) main.scrollTop = back;
    new IntersectionObserver((e, o) => { if (e[0].isIntersecting) { more(120); if (next >= sections.length) o.disconnect(); else { o.unobserve(end); o.observe(end); } } }, { root: main, rootMargin: '800px' }).observe(end);
  }, 0);
  return main;
}

const monthAndYear = (month) => cap(new Date(month + '-01T00:00:00Z').toLocaleDateString(LOCALE, { month: 'long', year: 'numeric', timeZone: 'UTC' }));
// The photos of a place, a page of 500 at a time: [next] is where the rest begins.
const DATES = (from, to) => (from ? '&from=' + from + 'T00:00:00Z' : '') + (to ? '&to=' + to + 'T23:59:59Z' : '');
async function placePhotos(query, from, to) {
  const data = await api('GET', 'photos?limit=500&' + query + DATES(from, to));
  data.items.query = query + DATES(from, to);
  data.items.next = data.next_cursor || '';
  return data.items;
}
async function theRest(items) {
  while (items.next) {
    const data = await api('GET', 'photos?limit=500&' + items.query + '&cursor=' + encodeURIComponent(items.next));
    items.push(...data.items);
    items.next = data.next_cursor === items.next ? '' : data.next_cursor || '';
  }
}
const placeFiltered = () => placeLook.filter !== 'all' || !!placeLook.media || !!placeLook.person;
// The photos of a place, as in the app: under their months, with the years of them, the newest first, at the right of the
// name, and the filter of an open album with the days in it. dates: the days shown, show(from, to) and the key of the place.
async function showPlaceSet(title, items, back, dates, ...tools) {
  if (placeLook.of !== dates.key) Object.assign(placeLook, { view: 'squares', sort: 'captured', oldestFirst: false, showScreenshots: true, filter: 'all', media: '', team: '', person: null, personIds: null, of: dates.key, first: '' });
  // The day of the oldest photo is where the date picker begins.
  if (!dates.from) placeLook.first = dates.first || (items.length ? items.reduce((a, p) => (p.taken_at < a ? p.taken_at : a), items[0].taken_at) : '');
  placeLook.dates = dates;
  // Only every photo of the place can be narrowed or turned round, not the first page of them.
  const whole = () => (placeFiltered() || !placeLook.showScreenshots || placeLook.oldestFirst || placeLook.sort !== 'captured' ? theRest(items) : null);
  placeLook.changed = act(async () => { state.marked.clear(); await whole(); redraw(); });
  await whole();
  items.byMonth = true;
  items.look = placeLook;
  const years = items.map((p) => p.taken_at.slice(0, 4)).sort();
  const span = years.length ? h('span', null, years[0] === years[years.length - 1] ? years[0] : years[years.length - 1] + ' – ' + years[0]) : null;
  const filter = () => { const b = round('filter_list', t('Sort and filter'), () => filterBox('place'), placeFiltered() || !!(dates.from || dates.to)); b.classList.add('top'); return b; };
  showSet(title, items, back, span, filter, ...tools);
}
// The days as they are shown, the newest first, or one day alone.
const daysText = (from, to) => (from === to ? from : to + ' – ' + from);
// The line of the days in the filter: a tap opens the date picker, and the cross at chosen days takes them away.
function datesRow({ from, to, show }) {
  const open = () => datesBox(placeLook.first, from, to, show);
  return h('div.r.dates', null, h('button', { onclick: act(open) }, from ? daysText(from, to) : t('Start date – End date')),
    from ? clearDates(show) : h('button', { ariaLabel: t('Select dates'), onclick: act(open) }, svg('chevron_right', 30)));
}
const clearDates = (show) => h('button', { title: t('Remove the dates'), ariaLabel: t('Remove the dates'), onclick: act(() => { closeLayer(); return show(); }) }, svg('close', 24));
// The date picker, as in the app: a tap on the first day and one on the last; one tap alone is one day.
function datesBox(first, from, to, show) {
  const now = new Date().toISOString().slice(0, 7);
  let month = (from || first || now).slice(0, 7);
  const begin = [first, from].filter(Boolean).map((d) => d.slice(0, 7)).filter((m) => m >= '1900').sort()[0] || now;
  if (month < begin) month = begin;
  const letter = (i) => new Date(Date.UTC(2024, 0, 1 + i)).toLocaleDateString(LOCALE, { weekday: 'narrow', timeZone: 'UTC' });
  const months = h('div.months');
  for (let m = begin; m <= (now > month ? now : month);) {
    const [y, n] = m.split('-').map(Number), start = new Date(Date.UTC(y, n - 1, 1)), days = new Date(Date.UTC(y, n, 0)).getUTCDate();
    const cells = Array.from({ length: days }, (x, i) => { const b = h('button', { onclick: () => pick(b.dataset.day) }, h('span', null, String(i + 1))); b.dataset.day = m + '-' + String(i + 1).padStart(2, '0'); return b; });
    cells[0].style.gridColumnStart = (start.getUTCDay() + 6) % 7 + 1;
    const part = h('section', null, h('strong', null, monthAndYear(m)), h('div.week', null, cells));
    part.dataset.month = m;
    months.append(part);
    m = start.getUTCMonth() === 11 ? y + 1 + '-01' : y + '-' + String(n + 1).padStart(2, '0');
  }
  const says = h('span'), cross = clearDates(show);
  const ok = btn(t('OK'), () => { closeLayer(); return show(from, to || from); });
  const draw = () => {
    says.textContent = from ? day(from) + ' – ' + (to ? day(to) : t('End date')) : t('Start date – End date');
    cross.hidden = !from; ok.disabled = !from;
    for (const b of months.querySelectorAll('button')) {
      const d = b.dataset.day, last = to || from;
      b.classList.toggle('end', d === from || d === last);
      b.classList.toggle('from', d === from && last > from);
      b.classList.toggle('to', d === last && last > from);
      b.classList.toggle('in', !!from && d > from && d < last);
    }
  };
  const pick = (d) => { if (!from || to || d < from) { from = d; to = ''; } else to = d; draw(); };
  dialog(t('Select dates'), h('div.cal', null, h('div.says', null, says, cross), h('div.week', null, Array.from({ length: 7 }, (x, i) => h('span', null, letter(i)))), months,
    h('div.pair', null, cancel(), ok)));
  draw();
  months.scrollTop = months.querySelector('[data-month="' + month + '"]').offsetTop - months.offsetTop;
}

// Two fingers, on a screen or a trackpad, change the size of the photos, as in the app. It is not kept: every page and view
// begins with the size chosen under Settings. A list that can change has a resized(), which lays out what is drawn after state.cell.
const SMALLEST = 90, LARGEST = 400;
let cellOf = '';
function sizedFor(where) {
  if (cellOf !== where) { cellOf = where; state.cell = 0; }
}
let pinch = null;
function pinchStart(target, x, y) {
  let list = target;
  while (list && !list.resized) list = list.parentElement;
  if (!list || drag?.on) return false;
  dragEnd();
  const over = document.elementFromPoint(x, y)?.closest('.ph');
  pinch = { list, y, scroll: list.closest('main'), from: cellSize(), photo: over && list.contains(over) ? over : null };
  return true;
}
// The photo under the fingers stays there while everything round it changes.
function pinchTo(share) {
  const cell = Math.min(Math.max(LARGEST, pinch.from), Math.max(Math.min(SMALLEST, pinch.from), pinch.from * share));
  if (cell === state.cell) return;
  const at = () => { const r = pinch.photo.getBoundingClientRect(); return r.top + r.height * pinch.part; };
  if (pinch.photo && pinch.part === undefined) { const r = pinch.photo.getBoundingClientRect(); pinch.part = (pinch.y - r.top) / r.height; }
  state.cell = cell;
  pinch.list.resized();
  if (pinch.photo) pinch.scroll.scrollTop += at() - pinch.y;
}
const between = (ev) => Math.hypot(ev.touches[0].clientX - ev.touches[1].clientX, ev.touches[0].clientY - ev.touches[1].clientY);
addEventListener('touchstart', (ev) => {
  if (ev.touches.length !== 2) { pinch = null; return; }
  const [a, b] = ev.touches;
  if (pinchStart(ev.target, (a.clientX + b.clientX) / 2, (a.clientY + b.clientY) / 2)) pinch.apart = between(ev);
}, { passive: true, capture: true });
addEventListener('touchmove', (ev) => {
  if (!pinch?.apart || ev.touches.length !== 2) return;
  if (ev.cancelable) ev.preventDefault();
  pinchTo(between(ev) / pinch.apart);
}, { passive: false, capture: true });
for (const end of ['touchend', 'touchcancel']) addEventListener(end, () => { pinch = null; }, { passive: true, capture: true });
// A pinch on a trackpad arrives as the wheel with Ctrl, and in Safari as a gesture.
addEventListener('wheel', (ev) => {
  if (!ev.ctrlKey || !ev.deltaY || !pinchStart(ev.target, ev.clientX, ev.clientY)) return;
  ev.preventDefault();
  pinchTo(Math.exp(-ev.deltaY / 100));
  pinch = null;
}, { passive: false });
addEventListener('gesturestart', (ev) => {
  if (pinch?.apart) { ev.preventDefault(); return; }
  if (pinchStart(ev.target, ev.clientX, ev.clientY)) { ev.preventDefault(); pinch.gesture = true; }
});
addEventListener('gesturechange', (ev) => { if (pinch) ev.preventDefault(); if (pinch?.gesture) pinchTo(ev.scale); });
addEventListener('gestureend', () => { if (pinch?.gesture) pinch = null; });

// Sections are drawn as they are scrolled to, so that a library of many thousand photos stays quick.
function grid(main, list, view) {
  // By favorites the list is one run: the days would not stand in order.
  const dated = view === 'squares' && list.order !== 'favourites';
  const sections = [];
  if (list.places) {
    // Under each chosen place, in place of the days; a long one is drawn in parts.
    for (const place of list.places) {
      const items = list.filter((p) => place.photos.has(p.id));
      for (let i = 0; i < items.length; i += 120) sections.push({ title: i ? '' : choiceName(place), month: items[i].taken_at.slice(0, 7), items: items.slice(i, i + 120) });
    }
  } else if (dated) {
    for (const p of list) {
      const taken = (list.order || state.sort) === 'added' ? p.added_at : p.taken_at;
      const key = list.byMonth ? monthAndYear(taken.slice(0, 7)) : day(taken);
      if (!sections.length || sections[sections.length - 1].title !== key) sections.push({ title: key, month: p.taken_at.slice(0, 7), items: [] });
      sections[sections.length - 1].items.push(p);
    }
  } else {
    for (let i = 0; i < list.length; i += 120) sections.push({ month: list[i].taken_at.slice(0, 7), items: list.slice(i, i + 120) });
  }
  const boxes = [];
  main.resized = view === 'detail' ? null : () => {
    main.style.setProperty('--cell', cellWidth());
    for (const b of boxes) b.lines.replaceChildren(...linesOf(b.items, b.cells));
  };
  main.resized?.();
  if (picking()) main.classList.add('marking');
  let next = 0;
  const end = h('div', null, ' ');
  const more = (atLeast) => {
    let count = 0;
    while (next < sections.length && count < atLeast) {
      const s = sections[next++];
      const box = h('section', null, s.title ? h(list.places ? 'h4.ruled.place' : list.byMonth ? 'h4.ruled' : 'h4', null, list.byMonth || list.places ? h('span', null, s.title) : s.title) : null, view === 'actual' ? null : rowsOf(s.items, view, list, main));
      if (view === 'actual') {
        const cells = s.items.map((p) => cell(p, list, main)), lines = h('div', null, linesOf(s.items, cells));
        boxes.push({ items: s.items, cells, lines });
        box.append(lines);
      }
      box.dataset.month = s.month;
      main.insertBefore(box, end);
      count += s.items.length;
    }
  };
  main.append(end);
  main.showYear = (key) => {
    const at = sections.findIndex((s) => s.month.startsWith(key));
    if (at < 0) return;
    while (next <= at) more(120);
    main.querySelectorAll('section')[at].scrollIntoView();
  };
  setTimeout(() => {
    more(120);
    while (keepScroll && next < sections.length && main.scrollHeight < keepScroll + main.clientHeight) more(120);
    main.scrollTop = keepScroll;
    keepScroll = 0;
    new IntersectionObserver((e, o) => { if (e[0].isIntersecting) { more(120); if (next >= sections.length) o.disconnect(); else { o.unobserve(end); o.observe(end); } } }, { root: main, rootMargin: '800px' }).observe(end);
  }, 0);
}
function cell(p, list, main) {
  const img = lazy(thumb(p.id));
  const mark = h('span.mark', null, svg('check', 18));
  const e = h('button.ph' + (state.marked.has(p.id) ? '.marked' : ''), { title: p.name }, img, mark,
    p.shared_in ? h('span.shared', { title: t('Added to shared album') }, svg('check', 13)) : null,
    p.favorite ? h('span.fav', { title: t('Favourite') }, svg('favorite_fill', 18)) : null,
    p.media === 'video' ? h('span.kind', null, svg('play_arrow', 16)) : p.media === 'live' ? h('span.livemark', null, svg('motion_photos_on', 18), 'LIVE') : null);
  e.dataset.id = p.id;
  e.pick = {
    has: () => state.marked.has(p.id),
    set: (on) => { if (on) state.marked.add(p.id); else state.marked.delete(p.id); state.last = p.id; state.list = list; },
    show: showMarks,
  };
  e.onclick = (ev) => {
    if (ev.target.closest('.mark') || ev.shiftKey || ev.ctrlKey || ev.metaKey || picking()) { toggle(p, list, ev.shiftKey); return; }
    openViewer(list, list.indexOf(p));
  };
  return e;
}
// The lines of the view that keeps the shape of every photo, all as wide as the page.
function linesOf(items, cells) {
  const out = [];
  const width = galleryWidth(), size = cellSize();
  let line = [];
  let sum = 0;
  const ratio = (p) => { const r = p.width && p.height ? p.width / p.height : 1; return p.turn === 90 || p.turn === 270 ? 1 / r : r; };
  const flush = (full) => {
    if (!line.length) return;
    const height = full ? (width - 4 * (line.length - 1)) / sum : size;
    const r = h('div.row');
    r.style.height = height + 'px';
    for (const i of line) { const c = cells[i]; c.style.flex = full ? ratio(items[i]) + ' 1 0' : ''; c.style.width = full ? '' : height * ratio(items[i]) + 'px'; r.append(c); }
    out.push(r); line = []; sum = 0;
  };
  items.forEach((p, i) => { line.push(i); sum += ratio(p); if (sum * size >= width) flush(true); });
  flush(false);
  return out;
}
function rowsOf(items, view, list, main) {
  if (view === 'detail') return h('div.squares.list', null, items.map((p) => {
    const c = cell(p, list, main);
    return h('div.line', null, c, h('div', { onclick: () => c.click() }, h('span', null, p.name), h('span', null, day(p.taken_at)), p.place ? h('span', null, p.place) : null));
  }));
  return h('div.squares' + (view === 'filled' ? '.tight' : view === 'adapted' ? '.upright' : ''), null, items.map((p) => {
    const c = cell(p, list, main);
    const sideways = p.turn === 90 || p.turn === 270;
    if (view === 'adapted' && (sideways ? p.height > p.width : p.width > p.height)) c.querySelector('img').classList.add('turned');
    return c;
  }));
}
function toggle(p, list, range) {
  if (range && state.last) {
    const a = list.findIndex((x) => x.id === state.last), b = list.indexOf(p);
    if (a >= 0) for (const x of list.slice(Math.min(a, b), Math.max(a, b) + 1)) state.marked.add(x.id);
  } else if (!state.marked.delete(p.id)) state.marked.add(p.id);
  state.last = p.id;
  state.list = list;
  showMarks();
}
function showMarks() {
  currentMain?.querySelectorAll('.ph[data-id]').forEach((e) => e.classList.toggle('marked', state.marked.has(e.dataset.id)));
  currentMain?.classList.toggle('marking', picking());
  const host = overlay.querySelector('.selhost');
  if (host) return host.replaceChildren(...(picking() ? [selectionBar()] : []));
  markHeader();
}

// Marking by dragging, as in the app. A finger held on a photo marks it, and dragged on it marks everything from that photo
// to the one under it, in the order of the list, so up or down takes whole rows. While marking, setting off sideways or
// aslant does the same without holding, and up or down scrolls; a mouse drags any way. Starting on a marked photo unmarks.
// A photo takes part when it has a pick: has(), set(on) and show().
let drag = null;
let dragged = false;
function dragStart(ev) {
  dragged = false;
  if (drag) dragEnd();
  const e = ev.target.closest('.ph');
  if (!e?.pick || !ev.isPrimary || ev.button > 0) return;
  const main = e.closest('main');
  drag = { id: ev.pointerId, mouse: ev.pointerType === 'mouse', main, from: e, to: e, x: ev.clientX, y: ev.clientY, at: ev, on: false,
    marking: main.matches('.marking') || !!main.querySelector('.marking') || !!ev.target.closest('.mark') };
  if (!drag.mouse) drag.timer = setTimeout(dragOn, 500);
}
function dragOn() {
  clearTimeout(drag.timer);
  drag.on = true;
  dragged = true;
  drag.cells = [...drag.main.querySelectorAll('.ph')].filter((c) => c.pick);
  drag.before = drag.cells.map((c) => c.pick.has());
  drag.add = !drag.from.pick.has();
  dragTo(drag.from);
  drag.frame = requestAnimationFrame(dragScroll);
}
function dragTo(to) {
  // Sections further down are drawn while the list scrolls.
  const cells = [...drag.main.querySelectorAll('.ph')].filter((c) => c.pick);
  while (drag.cells.length < cells.length) { drag.before.push(cells[drag.cells.length].pick.has()); drag.cells.push(cells[drag.cells.length]); }
  drag.to = to;
  const a = drag.cells.indexOf(drag.from), b = drag.cells.indexOf(to);
  if (a < 0 || b < 0) return;
  drag.cells.forEach((c, i) => c.pick.set(i >= Math.min(a, b) && i <= Math.max(a, b) ? drag.add : drag.before[i]));
  drag.from.pick.show();
}
// The photo of the row under the finger that is nearest sideways, so that a finger beside the last row still counts.
function dragFollow() {
  let near = null, far = Infinity;
  for (const c of drag.main.querySelectorAll('.ph')) {
    if (!c.pick) continue;
    const r = c.getBoundingClientRect();
    const away = Math.abs((r.left + r.right) / 2 - drag.at.clientX);
    if (drag.at.clientY >= r.top && drag.at.clientY < r.bottom && away < far) { near = c; far = away; }
  }
  if (near && near !== drag.to) dragTo(near);
}
// Only within 72 px of an end of the list, gently faster the closer to it, at most 600 px a second, as in the app.
function dragScroll(time) {
  const r = drag.main.getBoundingClientRect(), edge = 72, y = drag.at.clientY;
  const share = (depth) => Math.min(Math.max(depth / edge, 0), 1) ** 2;
  const seconds = drag.time ? Math.min((time - drag.time) / 1000, 1 / 30) : 0;
  drag.time = time;
  // What is less than a whole pixel is kept for the next frame, as scrollTop may drop it.
  drag.rest = (drag.rest || 0) + 600 * seconds * (share(y - (r.bottom - edge)) - share(r.top + edge - y));
  const move = Math.trunc(drag.rest);
  drag.rest -= move;
  if (move) { drag.main.scrollTop += move; dragFollow(); }
  drag.frame = requestAnimationFrame(dragScroll);
}
function dragMove(ev) {
  if (!drag || ev.pointerId !== drag.id) return;
  drag.at = ev;
  if (drag.on) return dragFollow();
  const x = Math.abs(ev.clientX - drag.x), y = Math.abs(ev.clientY - drag.y);
  if (Math.hypot(x, y) <= 8) return;
  if (drag.marking && (drag.mouse || y < x * 1.7)) { dragOn(); dragFollow(); } else dragEnd();
}
function dragEnd() {
  if (!drag) return;
  clearTimeout(drag.timer);
  cancelAnimationFrame(drag.frame);
  drag = null;
}
addEventListener('pointerdown', dragStart, true);
addEventListener('pointermove', dragMove, true);
addEventListener('pointerup', dragEnd, true);
addEventListener('pointercancel', dragEnd, true);
addEventListener('touchmove', (ev) => { if (drag?.on) ev.preventDefault(); }, { passive: false, capture: true });
// The click that ends a drag is not a tap on the photo.
addEventListener('click', (ev) => { if (dragged) { dragged = false; ev.stopPropagation(); ev.preventDefault(); } }, true);
addEventListener('contextmenu', (ev) => { if (ev.target.closest('.ph')) ev.preventDefault(); });
addEventListener('dragstart', (ev) => { if (ev.target.closest('.ph')) ev.preventDefault(); });

// A screen that lies over the page, as a box of the app: rounded, the page blurred behind it, closed with an X.
// What is under it is kept, and is there again when the box is closed.
let under = null;
function closeOver() { overlay.replaceChildren(); under = null; placeLook.of = ''; }
function leaveOver() {
  const was = under;
  closeOver(); closeLayer();
  if (!was) return go('photos');
  state.marked.clear();
  state.tab = was.tab; currentMain = was.main; currentList = was.list; redraw = was.redraw;
  if (state.tab === 'photos') refresh();
}
function box(title, close, tools, ...body) {
  under = under || { tab: state.tab, main: currentMain, list: currentList, redraw };
  closeLayer();
  overlay.replaceChildren(h('div.veil.cover'), h('div.box', null,
    h('div.selhost', null, picking() ? selectionBar() : null),
    h('div.sub', null, h('div.tools', null, round('close', t('Close'), () => { state.marked.clear(); return close(); }), heading(title)), h('div.tools', null, tools)),
    ...body));
  dock(overlay.lastChild);
}
let redraw = () => refresh();
let keepScroll = 0;
let afterChange = null;

// ---- boxes ----
function closeLayer() { layer.replaceChildren(); }
// The X of a box is always at the same place: its top left corner.
const cross = () => round('close', t('Close'), closeLayer);
function drop(...kids) { layer.replaceChildren(h('div.veil', { onclick: closeLayer }), h('div.drop', null, h('div.top', null, cross()), ...kids)); return layer.lastChild; }
// The sort box hangs right under the icon that opened it, or right above one in the bottom bar, so that it is on the
// screen; the icon is blue meanwhile.
function sortMenu(button, ...rows) {
  menu(...rows);
  const box = layer.lastChild, at = button.getBoundingClientRect();
  box.classList.add('sorts');
  if (button.closest('.bar')) { box.style.top = 'auto'; box.style.bottom = document.documentElement.clientHeight - at.top + 8 + 'px'; }
  else box.style.top = at.bottom + 8 + 'px';
  box.style.right = document.documentElement.clientWidth - at.right + 'px';
  button.classList.add('on');
  new MutationObserver((changes, seen) => { if (!box.isConnected) { button.classList.remove('on'); seen.disconnect(); } }).observe(layer, { childList: true });
}
// The menu of a plus is a box as the one of the view, at its button (the owner, 2027-01-02).
function plusMenu(...rows) {
  const button = [...document.querySelectorAll('.c')].filter((b) => b.title === t('Add')).pop();
  menu(...rows);
  const box = layer.lastChild, at = button.getBoundingClientRect(), view = document.documentElement;
  if (at.top > view.clientHeight / 2) { box.style.top = 'auto'; box.style.bottom = view.clientHeight - at.top + 8 + 'px'; }
  else box.style.top = at.bottom + 8 + 'px';
  box.style.right = view.clientWidth - at.right + 'px';
}
// The box of the sorting icon has no X: a touch outside it, the button included, closes it.
function menu(...kids) { drop(...kids).firstChild.remove(); }
function dialog(title, ...kids) { layer.replaceChildren(h('div.veil.dim', { onclick: closeLayer }), h('div.dlg', null, h('div.top', null, cross(), title ? h('p', null, title) : null), ...kids)); return layer.lastChild; }
const cancel = () => btn(t('Cancel'), closeLayer, true);

// One field for every search: the magnifying glass, the text, a cross while something is written, and the filter inside it.
// The filter drops down under its button, with no cross; the button or a touch outside closes it.
function searchField(placeholder, menu, filtered, value) {
  const input = h('input', { placeholder, type: 'text', ariaLabel: placeholder, value: value || '' });
  const clear = h('button', { title: t('Close'), ariaLabel: t('Close'), hidden: !input.value, onclick: () => { input.value = ''; input.dispatchEvent(new Event('input')); input.focus(); } }, svg('close', 24));
  input.addEventListener('input', () => { clear.hidden = !input.value; });
  const el = h('div.sfield', null, svg('search', 24), input, clear);
  if (menu) {
    let drop = null;
    const away = (e) => { if (!drop.contains(e.target) && !button.contains(e.target)) close(); };
    const close = () => { if (drop) drop.remove(); drop = null; document.removeEventListener('pointerdown', away, true); };
    const button = h('button' + (filtered ? '.on' : ''), { title: t('Filter'), ariaLabel: t('Filter'), onclick: act(async () => {
      if (drop) return close();
      drop = h('div.fdrop', null, await menu(close));
      el.append(drop); document.addEventListener('pointerdown', away, true);
    }) }, svg('filter_list', 24));
    el.append(button);
  }
  return { el, input };
}
// The field for a name in Face training: a cross empties it while something is written, and there is no magnifying glass.
function nameSearch(placeholder) {
  const field = searchField(placeholder);
  field.el.firstChild.remove(); field.el.classList.add('name');
  return field;
}
// A line of a filter.
const pickRow = (icon, label, on, run) => filterRow(icon, label, run, on);
// "All Items" has no icon: its words stand where the icons of the others do, a little heavier.
function allItems(row) { row.children[1].remove(); row.classList.add('all'); return row; }
// A line that opens to more lines under it, a step in.
function unfold(head, open, lines) {
  const names = h('div', { hidden: !open }, lines);
  head.classList.toggle('open', open);
  head.onclick = (event) => { event.stopPropagation(); names.hidden = !names.hidden; head.classList.toggle('open', !names.hidden); };
  return h('div.persons', null, head, names);
}
const stepIn = (el, steps) => { el.style.paddingLeft = steps * 24 + 'px'; return el; };
// The lines of a filter: the shared ones together under Sharing, and Edited under Media Types (the owner, 2026-12-31).
// [done] closes the box and shows what was chosen; [again] shows it and keeps the box, for the switch of the screenshots.
function filterLines(look, done, again) {
  const filter = (icon, label, value) => filterRow(icon, label, () => { look.filter = value; look.media = ''; done(); }, look.filter === value && !look.media);
  const media = (icon, label, value) => filterRow(icon, label, () => { look.media = value; look.filter = 'all'; done(); }, look.media === value);
  // The shared albums: everything, one group, or one folder of it.
  const inTeam = look.filter === 'team' && !look.media;
  const teams = h('div');
  const fill = () => {
    const pick = (value, label, depth) => stepIn(filterRow('', label, () => { look.filter = 'team'; look.team = value; look.media = ''; done(); }, inTeam && look.team === value), depth);
    teams.replaceChildren(pick('', t('Added to shared album'), 1), ...team.albums.flatMap((a) => [pick(a.group, a.name, 2),
      ...a.folders.map((f) => pick(a.group + '/' + f.path, folderTitle(f.path), 2 + f.path.split('/').length))]));
  };
  const added = stepIn(filterRow('group', t('Added to shared album'), () => {}, inTeam, true), 1);
  const addedList = unfold(added, inTeam, teams);
  const open = added.onclick;
  added.onclick = (event) => { open(event); if (!teams.childElementCount) loadTeam().then(fill); };
  if (inTeam) loadTeam().then(fill);
  const sharing = ['shared', 'byme', 'team'].includes(look.filter) && !look.media;
  const mediaOpen = !!look.media || look.filter === 'edited' || !!look.keepMedia;
  delete look.keepMedia;
  const shots = () => filterRow('screenshot', t('Screenshots'), () => { look.showScreenshots = !look.showScreenshots; look.keepMedia = true; again(); }, look.showScreenshots);
  return [
    allItems(filter('', t('All Items'), 'all')),
    look.noFavourites ? null : filter('favorite', t('Favourites'), 'favourites'),
    unfold(row('share', t('Sharing'), () => {}, undefined, true), sharing,
      [stepIn(filter('group', t('Shared with You'), 'shared'), 1), stepIn(filter('share', t('Shared by Me'), 'byme'), 1), addedList]),
    filter('hide_image', t('Not in an Album'), 'unfiled'),
    unfold(row('photo_library', t('Media Types'), () => {}, undefined, true), mediaOpen,
      [...[['', 'Photos', 'photo'], ['', 'Live Photos', 'live'], ['', 'Videos', 'video'], ['', 'Screenshots', 'screenshot']].map(([icon, label, value]) => stepIn(media(icon, t(label), value), 1)),
        stepIn(filter('tune', t('Edited'), 'edited'), 1), h('small', null, t('Show:')), shots()]),
  ].filter(Boolean);
}
// "Persons", which opens to everybody with a name, A to Z. A tap on a name narrows to that person; on the chosen one, back.
function personChoices(chosen, choose) {
  const names = h('div', { hidden: true });
  const head = row('person', t('Persons'), async () => {
    names.hidden = !names.hidden; head.classList.toggle('open', !names.hidden);
    if (names.hidden || names.childElementCount) return;
    const people = ((await api('GET', 'people?limit=500')).items || []).filter((p) => p.name).sort((a, b) => a.name.localeCompare(b.name));
    names.replaceChildren(...people.map((p) => h('button.r.pick', { onclick: act(() => choose(p.id === chosen ? null : p)) },
      h('b', null, filterTick(p.id === chosen)), h('span.ph', null, facePic(p.cover_face_id)), h('span', null, p.name))));
  }, undefined, true);
  return h('div.persons', null, head, names);
}
// The photos that a person is in, every page.
async function photosOf(person) {
  const all = [];
  let cursor = '';
  do {
    const data = await api('GET', 'people/' + person.id + '/photos?limit=500' + (cursor ? '&cursor=' + encodeURIComponent(cursor) : ''));
    all.push(...data.items);
    cursor = data.next_cursor || '';
  } while (cursor);
  return all;
}
// Narrows the library to one person, or back to all.
async function choosePerson(person, look = state, after = render) {
  look.personIds = person ? new Set((await photosOf(person)).map((p) => p.id)) : null;
  look.person = person ? person.id : null;
  closeLayer(); after();
}
// "Together with", Places, Albums and Tags on the page of a person: each opens to its choices, more than one can be
// chosen, and the names of the chosen ones are blue (the owner, 2026-12-30). The box stays open while choosing.
function personFilterRows(look) {
  const kind = (key, icon, label) => {
    const choices = look.choices[key], chosen = look.chosen[key];
    if (!choices.length) return null;
    if (chosen.size) look.unfolded.add(key);
    const names = h('div', { hidden: !look.unfolded.has(key) }, choices.map((c) => h('button.r.pick' + (chosen.has(c.id) ? '.chosen' : ''), {
      ariaPressed: String(chosen.has(c.id)),
      onclick: () => {
        const at = layer.lastChild.scrollTop;
        if (!chosen.delete(c.id)) chosen.add(c.id);
        state.marked.clear(); narrowed(); filterBox('album');
        layer.lastChild.scrollTop = at;
      },
    }, h('b', null, filterTick(chosen.has(c.id))), key === 'people' ? h('span.ph', null, facePic(c.cover_face_id)) : null, h('span', null, choiceName(c)))));
    const head = row(icon, label, () => {
      names.hidden = !names.hidden; head.classList.toggle('open', !names.hidden);
      if (names.hidden) look.unfolded.delete(key); else look.unfolded.add(key);
    }, undefined, true);
    head.classList.toggle('open', !names.hidden);
    return h('div.persons', null, head, names);
  };
  return [kind('people', 'person', t(look.persons || 'Together with')), kind('places', 'location_on', t('Places')), kind('albums', 'folder', t('Albums')), kind('tags', 'sell', t('Tags'))].filter(Boolean);
}
// The whole box, or only its order or only its filter, as the two buttons of the search have it.
function filterBox(part) {
  // An open album and a place have their own look; a place also has its days.
  const inPlace = part === 'place', inAlbum = part === 'album' || inPlace, look = inPlace ? placeLook : inAlbum ? openLook : state;
  narrowing = look;
  narrowed = inPlace ? placeLook.changed : inAlbum ? () => redraw() : () => render();
  const seg = h('div.seg', null, ['Years', 'Months', 'All'].map((p) => h('button' + (state.period === p ? '.on' : ''), { onclick: () => { state.period = p; closeLayer(); render(); } }, t(p))));
  // The views side by side as icons.
  const views = h('div.views', null, VIEWS.map((v) => h('button' + (look.view === v ? '.on' : ''), { title: t(VIEW_NAMES[v]), ariaLabel: t(VIEW_NAMES[v]), ariaPressed: String(look.view === v), onclick: () => {
    look.view = v;
    closeLayer(); narrowed();
  } }, viewIcon(v))));
  // Added and Captured on one line: a tap on the chosen one turns it round; the other one starts with the newest first.
  const by = (label, value) => h('button' + (look.sort === value ? '.on' : ''), { onclick: () => {
    look.oldestFirst = look.sort === value && !look.oldestFirst;
    look.sort = value; closeLayer(); narrowed();
  } }, t(label), look.sort === value ? svg(look.oldestFirst ? 'north' : 'south', 18) : null);
  const order = h('div.seg' + (look.noFavourites ? '' : '.three'), null, by('Added', 'added'), by('Captured', 'captured'), look.noFavourites ? null : by('Favourites', 'favourites'));
  const again = () => {
    const at = layer.lastChild.scrollTop;
    narrowed(); filterBox(part);
    layer.lastChild.scrollTop = at;
  };
  const filters = [h('small.head', null, t('Filter:')),
    ...filterLines(look, () => { closeLayer(); narrowed(); }, again),
    ...(look.chosen ? personFilterRows(look) : [personChoices(look.person, (p) => choosePerson(p, narrowing, narrowed))])];
  // In the search the filter also has what to search among; a tap on the chosen one takes the choice away.
  const kind = (icon, label, value) => filterRow(icon, label, () => { searchKind = searchKind === value ? '' : value; closeLayer(); return searchBox(); }, searchKind === value);
  const kinds = [kind('person', t('People'), 'people'), kind('location_on', t('Places'), 'places'), kind('folder', t('Albums'), 'albums'), kind('sell', t('Tags'), 'tags'), h('hr')];
  if (part === 'order') menu(order);
  else if (part === 'filter') menu(...kinds, ...filters);
  else if (inAlbum) menu(views, order, h('hr'), ...(inPlace ? [datesRow(placeLook.dates), h('hr')] : []), ...filters);
  else menu(seg, views, order, h('hr'), ...filters);
  layer.lastChild.classList.add('sorts');
  if (part !== 'order' && part !== 'filter') underFilter();
}
// The filter's box, the lists opened from it and the search are wide and hang right under their icon at the top, which is
// blue meanwhile.
const underFilter = () => hangUnder('Sort and filter');
function hangUnder(label) {
  // The last one: a page over another has its own.
  const button = [...document.querySelectorAll('.sub button[aria-label="' + t(label) + '"], #page>header>button[aria-label="' + t(label) + '"]')].pop(), box = layer.lastChild;
  if (!button || !button.offsetParent) return;
  const at = button.getBoundingClientRect(), wasOn = button.classList.contains('on');
  box.classList.add('wide');
  // Everything behind the box is blurred; only the icon it hangs from stays sharp. A touch on it closes, as anywhere outside.
  layer.firstChild.classList.add('dim');
  button.classList.add('over');
  new MutationObserver((changes, seen) => { if (!layer.querySelector('.drop.wide')) { button.classList.remove('over'); seen.disconnect(); } }).observe(layer, { childList: true });
  box.style.top = at.bottom + 8 + 'px';
  box.style.right = document.documentElement.clientWidth - at.right + 'px';
  box.style.maxHeight = 'calc(100% - ' + (at.bottom + 16) + 'px)';
  if (wasOn) return;
  button.classList.add('on');
  new MutationObserver((changes, seen) => { if (!layer.querySelector('.drop.wide')) { button.classList.remove('on'); seen.disconnect(); } }).observe(layer, { childList: true });
}
function menuBox() {
  const item = (icon, label, run) => h('button.act', { onclick: act(run) }, h('span.c', null, svg(icon)), h('small', null, label));
  const opened = dialog('', h('div.faces.three', null,
    item('favorite', t('Favourites'), showFavourites),
    item('share', t('Sharing'), () => { if (state.marked.size) shareBox([...state.marked]); else { closeLayer(); say(t('Select photos to share first.')); } }),
    item('folder_shared', t('Shared items'), () => showShares('mine')), item('location_on', t('Geotags'), showPlaces),
    item('person', t('People'), showPeople),
    // Only for those who may change tags, as in Settings.
    me.manage_tags ? item('sell', t('Tags'), () => showTags('', leaveOver)) : null),
  h('div.head.lined', null, h('hr'), h('span', null, t('Face recognition')), h('hr')),
  h('div.faces.three', null, FACE_WAYS.map(([icon, label, open]) => item(icon, t(label), () => open())),
    h('button.act', { onclick: act(() => showWho()) }, h('span.c', null, faceFinder()), h('small', null, t('Who is it?')))));
  // Help at the top right, on the line of the cross.
  opened.firstChild.append(h('button.helpword', { onclick: act(showHelp) }, svg('question_mark'), t('Help')));
}
// Help for the whole app, one dropdown for each subject. help.json is a copy of the app's files/help.json.
let helpTexts = null;
async function showHelp() {
  closeLayer();
  helpTexts = helpTexts || await fetch('web/help.json').then((a) => { if (!a.ok) throw new Error(t('Help')); return a.json(); });
  const topics = helpTexts[LANG] || helpTexts.en;
  box(t('Help'), leaveOver, [], h('main', null, h('div.folds', null, topics.map((topic) => foldRow(topic.title,
    () => topic.parts.map(([head, text]) => h('div.helppart', null, h('b', null, head), h('div', null, text))))))));
}
// The menu of the circle hangs under it and has no X: a touch outside it, the circle included, closes it (the owner, 2027-01-02).
function accountMenu() {
  menu(row('person', t('Profile'), () => dialog(me.name, h('div', null, (me.groups || []).join(', ')), me.is_admin ? h('div', null, t('Administrator')) : null, btn(t('OK'), closeLayer))),
    row('settings', t('Settings'), showSettings), h('hr'), row('logout', t('Log out'), logOut));
  layer.lastChild.lastChild.classList.add('strong');
  layer.lastChild.style.top = document.querySelector('.me').getBoundingClientRect().bottom + 8 + 'px';
}

// ---- search ----
let searchKind = '';
// What the search looks among, as it was last read: shown at once, and read again behind it.
let searchKept = null;
async function searchBox() {
  const hint = t({ people: 'Search people', places: 'Search places', albums: 'Search albums', tags: 'Search tags' }[searchKind] || 'Search...');
  const { el, input } = searchField(hint, (close) => [
    personChoices(state.person, choosePerson),
    ...[['location_on', 'Places', 'places'], ['folder', 'Albums', 'albums'], ['sell', 'Tags', 'tags']].map(([icon, label, value]) => pickRow(icon, t(label), searchKind === value, () => { searchKind = searchKind === value ? '' : value; close(); return searchBox(); })),
    h('hr'),
    ...filterLines(state, () => { closeLayer(); render(); }, () => { render(); searchBox(); }),
  ], !!searchKind || state.filter !== 'all' || !!state.person);
  const results = h('div.tools');
  const box = drop(h('h2', null, t('Recents')), h('div.tools.find', null, el, round('swap_vert', t('Sort'), () => filterBox('order'))), results);
  box.classList.add('search');
  hangUnder('Search');
  input.focus();
  if (!searchKept || searchKept.owner !== me?.id) searchKept = { owner: me?.id, tags: [], albums: { items: [] }, places: {}, own: { places: [] }, people: [] };
  const found = searchKept;
  const shows = (k) => !searchKind || searchKind === k;
  const showList = async (title, query) => { closeLayer(); const data = await api('GET', 'photos?limit=500&' + query); showSet(title, data.items, leaveOver); };
  const group = (title, items) => items.length ? [h('small', null, title), h('div.chips', null, items)] : [];
  const chip = (text, run) => h('button.chip', { onclick: act(run) }, text);
  const draw = () => {
    const { own, people } = found;
    const tagList = found.tags, albumList = found.albums.items || [];
    const placeList = (found.places.countries || []).flatMap((c) => [{ name: c.name, q: 'country=' + c.code }, ...(c.places || []).map((p) => ({ name: p.name, q: 'country=' + c.code + '&place=' + encodeURIComponent(p.name) }))]);
    const q = input.value.trim().toLowerCase();
    const hit = (s) => !q || s.toLowerCase().includes(q);
    const found = q && !searchKind ? lib.photos.filter((p) => p.name.toLowerCase().includes(q)).slice(0, 6) : [];
    const year = new Date().getFullYear();
    results.style.flexDirection = 'column'; results.style.alignItems = 'stretch';
    results.replaceChildren(
      ...(q || searchKind ? [] : [h('div.chips', null, [chip(t('Recently Viewed'), () => { closeLayer(); showSet(t('Recently Viewed'), byId(new Set(store.get('viewed', []))), leaveOver); }), chip(t('Recently Shared'), () => showShares('mine')), chip(t('Trips in {0}', year), () => showList(t('Trips in {0}', year), 'from=' + year + '-01-01T00:00:00Z'))])]),
      ...group(t('People'), people.filter((p) => shows('people') && (q || searchKind) && hit(p.name)).slice(0, 8).map((p) => chip(p.name, () => showPerson(p)))),
      ...group(t('Own places'), own.places.filter((p) => shows('places') && hit(p.name)).slice(0, 8).map((p) => chip(p.name, () => showOwnPlace(p, leaveOver)))),
      ...group(t('Places'), placeList.filter((p) => shows('places') && hit(p.name)).slice(0, 8).map((p) => chip(p.name, () => showList(p.name, p.q)))),
      ...group(t('Albums'), (albumList || []).filter((a) => shows('albums') && hit(albumTitle(a))).slice(0, 8).map((a) => chip(albumTitle(a), () => showAlbum(a)))),
      ...group(t('Tags'), (tagList || []).filter((t) => shows('tags') && hit(t.name)).slice(0, 12).map((t) => chip(t.name, () => showList(t.name, 'tag=' + encodeURIComponent(t.name))))),
      ...(found.length ? [h('small', null, t('Photos')), h('div.squares', null, found.map((p) => h('button.ph', { title: p.name, onclick: () => { closeLayer(); openViewer(found, found.indexOf(p)); } }, lazy(thumb(p.id, 'small')))))] : []));
    if ((q || searchKind) && !results.childElementCount) results.append(h('p', null, t('Nothing found.')));
  };
  // Shown at once with what is here; each list is filled in as it comes.
  input.oninput = draw;
  draw();
  const fill = (name, asked) => asked.then((value) => { found[name] = value; if (box.isConnected) draw(); }, () => {});
  await Promise.all([
    fill('tags', api('GET', 'tags')),
    fill('albums', api('GET', 'albums')),
    fill('places', allPlaces()),
    fill('own', ownPlaces()),
    fill('people', api('GET', 'people?limit=500').then((d) => (d.items || []).filter((p) => p.name))),
  ]);
}
// A list of photos that is not the whole library: a search, an album, a person, a place.
function lookedAt(items) {
  const list = shown(items, items.look);
  list.order = items.look.sort;
  const { chosen, choices } = items.look;
  if (chosen?.places.size) list.places = choices.places.filter((c) => chosen.places.has(c.id));
  list.byMonth = items.byMonth;
  return list;
}
const lookButton = () => round('filter_list', t('Sort and filter'), () => filterBox('album'), lookFiltered());
function showSet(title, items, back, ...tools) {
  // A node with the class "lead" stands first in the page, under the buttons at the top.
  const lead = tools.find((x) => x?.classList?.contains('lead'));
  const given = tools.filter((x) => x !== lead);
  const asPage = back === showAlbums;
  under = asPage ? null : under || { tab: state.tab, main: currentMain, list: currentList, redraw };
  const place = title + '/' + performance.now();
  const draw = () => {
    const main = h('main');
    if (items.look && items.look !== placeLook) openLook = items.look; // a place lies over the page, which keeps its own
    sizedFor(place + (items.look ? items.look.view : ''));
    // A button that shows how things are is made anew each time.
    const tools = given.map((x) => (typeof x === 'function' ? x() : x));
    // An open album has the filter button, and shows what its box leaves.
    const list = items.look ? lookedAt(items) : items;
    currentMain = main; currentList = list;
    if (asPage) frame(titleBar(title, () => { state.marked.clear(); redraw = () => refresh(); return back(); }, ...tools, ...(items.look ? [lookButton()] : [])), main);
    else box(title, back, [...tools, items.look && items.look !== placeLook ? lookButton() : null], main);
    if (lead) main.append(lead);
    if (!list.length) main.append(h('p', null, t('Nothing here yet')));
    else grid(main, list, items.look ? items.look.view : 'squares');
  };
  state.tab = 'set'; redraw = () => { keepScroll = currentMain.scrollTop; draw(); };
  draw();
}

// ---- actions on marked photos ----
function selectionBar() {
  return h('header.sel', null, round('close', t('Close'), () => { stopPicking(); showMarks(); }), h('div.acts', null,
    round('add', t('Add'), () => { if (!state.marked.size) throw new Error(t('Select photos first.')); return photoMenu(byId(state.marked)); })));
}
async function bulk(path, body) {
  let changed = 0, failed = 0;
  for (let i = 0; i < body.photo_ids.length; i += 500) {
    const result = await api('POST', path, { ...body, photo_ids: body.photo_ids.slice(i, i + 500) });
    changed += result.changed || 0; failed += (result.failed || []).length;
  }
  say(failed ? t('{0} changed, {1} could not be.', changed, failed) : t('{0} changed.', changed));
  done();
}
function done(keep) { if (!keep) { stopPicking(); closeLayer(); redraw(); } loadPhotos(); if (afterChange && document.querySelector('.viewer')) afterChange(); }
const atEnd = (...kids) => h('div.end', null, kids);
function deleteBox(ids, after) {
  dialog(t('Move {0} to the recycle bin?', ids.length), atEnd(iconBtn('delete', t('Delete'), async () => {
    await bulk('photos/delete', { photo_ids: ids });
    for (const list of [lib.photos, currentList]) for (let i = list.length - 1; i >= 0; i--) if (ids.includes(list[i].id)) list.splice(i, 1);
    redraw();
    if (after) after();
  })));
}
function dateBox(ids, photo) {
  const first = photo || lib.photos.find((p) => p.id === ids[0]);
  const input = field(t('Date'), first ? first.taken_at.slice(0, 16) : '', 'datetime-local');
  dialog(t('Date'), input, atEnd(saveBtn('photo-date', () => { if (input.value) return bulk('photos/date', { photo_ids: ids, taken_at: input.value + ':00Z' }); })));
}

// ---- the menu of the three dots ----
// What is added to a photo at the top, then Move to album, Share and Favourite, Adjust date, Copy and Duplicate, and Delete. It is for marked photos: the
// large view has no plus, and what can be done with that photo stands under the swipe up.
function photoMenu(photos) {
  const ids = photos.map((p) => p.id);
  const one = photos.length === 1 ? photos[0] : null;
  const top = (icon, label, run) => h('button.topact', { onclick: act(() => { closeLayer(); return run(); }) }, svg(icon), h('span', null, label));
  const line = (icon, label, run) => row(icon, label, () => { closeLayer(); return run(); });
  const favorite = photos.every((p) => p.favorite);
  dialog('',
    h('div.tops', null, one ? top('person', t('Person'), () => peopleOnPhoto(one)) : null, top('location_on', t('Location'), () => addLocation(ids)), top('sell', t('Tags'), () => tagBox(ids))),
    h('hr'), line('folder', t('Move to album'), () => addToAlbum(ids)),
    h('hr'), line('share', t('Share'), () => shareBox(ids)),
    photos.some((p) => p.shared_in) ? line('close', t('Take back sharing'), () => takeBack(ids)) : null,
    line('download', t('Download'), () => downloadPhotos(photos)),
    line('favorite', t(favorite ? 'Unfavourite' : 'Favourite'), () => bulk('photos/favorite', { photo_ids: ids, favorite: !favorite })),
    convertsHeic && photos.some(isHeic) ? line('', t('Convert to jpg'), () => convertToJpg(photos.filter(isHeic))) : null,
    h('hr'), line('info', t('Adjust date'), () => dateBox(ids)),
    h('hr'), h('div.tops', null, one ? top('content_copy', t('Copy'), () => copyPhoto(one.id)) : null, top('library_add', t('Duplicate'), () => bulk('photos/duplicate', { photo_ids: ids }))),
    h('hr'), line('delete', t('Delete'), () => deleteBox(ids)));
}

// ---- tags ----
// The icons of the tags there are, the most used first; a tap gives the tag or takes it away. What the photos have stands
// at the top beside the X.
let tagWrites = Promise.resolve();
// The search of tags with the sorting button beside it and its list; `sorted` leaves the order as it is until one is chosen.
function tagTools(searchBar, changed) {
  let sort = '', up = true;
  const menu = h('div.tagsort', { hidden: true });
  const button = round('swap_vert', t('Sort'), () => { menu.hidden = !menu.hidden; draw(); });
  const draw = () => {
    button.classList.toggle('on', !menu.hidden);
    menu.replaceChildren(...[['name', 'A–Z', true], ['created', 'Date created', false]].map(([by, label, first]) => {
      const on = sort === by;
      return h('button', { ariaSelected: String(on), onclick: act(() => { if (on) up = !up; else { sort = by; up = first; } menu.hidden = true; draw(); changed(); }) },
        h('span', null, t(label)), svg((on ? up : first) ? 'arrow_upward' : 'arrow_downward', 18));
    }));
  };
  const order = (a, b) => (up ? 1 : -1) * (sort === 'created' ? a.created - b.created : a.name.localeCompare(b.name, LOCALE));
  return { tools: h('div.tagtools', null, searchBar, button, menu), sorted: (tags) => (sort ? [...tags].sort(order) : tags), chosen: () => sort };
}
async function tagBox(ids) {
  const [icons, first] = await Promise.all([symbols(), ids.length === 1 ? api('GET', 'photos/' + encodeURIComponent(ids[0])).catch(() => null) : null]);
  let known = await api('GET', 'tags').catch(() => []);
  const chosen = new Set(first ? first.tags || [] : []);
  const has = (name) => [...chosen].find((c) => c.toLowerCase() === name.toLowerCase());
  const iconOf = (name) => known.find((t) => t.name.toLowerCase() === name.toLowerCase() && t.icon)?.icon;
  const { el: searchBar, input: search } = searchField(t('Search tags'));
  const grid = h('div.taggrid');
  const cats = h('div');
  // As many tags as possible in one look, until a sorting is chosen.
  let category = '';
  const { tools, sorted, chosen: sortChosen } = tagTools(searchBar, () => draw());
  // The widest first, each on the first line with room for it.
  const pack = (items) => {
    const room = grid.clientWidth, lines = [];
    for (const [el, width] of items.map((el) => [el, el.offsetWidth]).sort((a, b) => b[1] - a[1])) {
      let line = lines.find((l) => l.used + 12 + width <= room);
      if (!line) lines.push(line = { used: -12, items: [] });
      line.used += 12 + width;
      line.items.push(el);
    }
    grid.replaceChildren(...lines.flatMap((l) => l.items));
  };
  const mine = h('div.mine');
  const write = (path, name, icon) => {
    tagWrites = tagWrites.then(async () => {
      if (icon) await api('POST', 'tags/icon', { name, icon });
      const r = await api('POST', path, { photo_ids: ids.slice(0, 500), tags: [name] });
      const failed = (r.failed || []).length;
      if (failed) say(t('{0} files could not be tagged.', failed));
      known = await api('GET', 'tags');
      if (grid.isConnected) draw();
      done(true);
    }).catch((e) => say(e.message));
  };
  const toggle = (name) => {
    const had = has(name);
    if (had) { chosen.delete(had); write('tags/remove', name); } else { chosen.add(name); write('tags', name); }
    draw();
  };
  const draw = () => {
    mine.replaceChildren(...[...chosen].map((n) => h('button.has', { title: t('Remove {0}', n), ariaLabel: t('Remove {0}', n), onclick: () => toggle(n) }, h('span.c.small' + (iconOf(n) ? '' : '.named'), null, iconOf(n) ? icons.icon(iconOf(n), 24) : n), svg('close', 18))));
    const wanted = search.value.trim().toLowerCase();
    cats.replaceChildren(categoryRow(category, (c) => { category = c; draw(); }));
    const shown = sorted(known.filter((t) => t.name.toLowerCase().includes(wanted) && (!category || t.category === category)));
    const items = shown.map((t) => {
      let timer = 0, held = false;
      const b = h('button.tag' + (has(t.name) ? '.on' : '') + (t.icon ? '' : '.text'), { title: t.name, ariaLabel: t.name }, t.icon ? icons.icon(t.icon, 26) : h('span', null, t.name), h('small', null, t.name));
      b.onpointerdown = () => { held = false; timer = setTimeout(() => { held = true; b.classList.add('named'); }, 500); };
      b.onpointerup = b.onpointerleave = b.onpointercancel = () => { clearTimeout(timer); b.classList.remove('named'); };
      b.onclick = () => { if (!held) toggle(t.name); };
      return b;
    });
    grid.replaceChildren(...items);
    if (!sortChosen()) pack(items);
  };
  search.oninput = draw;
  const choose = () => {
    const box = dialog('', tools, cats, grid, atEnd(btn(t('+ Create tag'), () => newTag({ name: '', icon: '' }))));
    box.firstChild.append(mine);
    box.classList.add('full');
    draw();
  };
  const newTag = (draft) => {
    const name = field(t('New tag'), draft.name);
    name.oninput = () => { draft.name = name.value; };
    const add = h('button.addicon.link', { onclick: act(() => { closeLayer(); return pickIcon(draft.icon, (icon) => { draft.icon = icon; newTag(draft); }, () => newTag(draft)); }) }, t('+ Add icon'));
    dialog(t('New tag'), name, atEnd(draft.icon ? icons.icon(draft.icon, 24) : null, add), atEnd(saveBtn('tag', () => {
      const tag = draft.name.trim();
      if (!tag) return;
      chosen.add(tag);
      write('tags', tag, draft.icon);
      choose();
    })));
    // The X of a new tag goes back to the tags.
    const x = layer.lastChild.querySelector('.top .c');
    x.onclick = act(choose);
  };
  choose();
}
async function copyPhoto(id) {
  const url = await picture(thumb(id, 'large'));
  const img = new Image(); img.src = url; await img.decode();
  const canvas = h('canvas', { width: img.width, height: img.height });
  canvas.getContext('2d').drawImage(img, 0, 0);
  const png = await new Promise((ok) => canvas.toBlob(ok, 'image/png'));
  await navigator.clipboard.write([new ClipboardItem({ 'image/png': png })]);
  say(t('Copied.'));
}
async function addToAlbum(ids) {
  const albums = await api('GET', 'albums');
  const list = (albums.items || albums).filter((a) => a.writable);
  const { el: searchBar, input: search } = searchField(t('Search albums'));
  const rows = h('div');
  const move = async (folder, path, create) => {
    const r = await api('POST', 'albums/move', { folder_id: folder, path, photo_ids: ids.slice(0, 500), create });
    say((r.failed || []).length ? t('Photos that could not be moved: {0}', r.failed.length) : t('Photos moved: {0}', r.moved));
    done();
  };
  const draw = () => rows.replaceChildren(...list.filter((a) => albumTitle(a).toLowerCase().includes(search.value.toLowerCase())).map((a) => row('folder', albumTitle(a), () => move(a.folder_id, a.path, false))));
  search.oninput = draw; draw();
  dialog(t('Move to album'), searchBar, rows, atEnd(btn(t('+ New album'), () => newAlbum((folder, name) => move(folder, name, true)))));
}
function newAlbum(run) {
  const folders = lib.folders.filter((f) => f.rights.upload);
  if (!folders.length) { dialog(t('You may not make albums in any folder.'), btn(t('OK'), closeLayer)); return; }
  const where = h('select.field', null, folders.map((f) => h('option', { value: f.id }, f.name)));
  const name = field(t('Name'));
  dialog(t('New album'), folders.length > 1 ? where : null, name, atEnd(btn(t('Create'), () => { if (name.value.trim()) return run(where.value, name.value.trim()); })));
}

// ---- places ----
function placeBox(ids, after) {
  const { el: searchBar, input: search } = searchField(t('Search a city'));
  const rows = h('div');
  const write = check(t('Also write the place into the photo files'), false);
  const map = h('div.map', null, h('canvas'));
  let world = null, chosen = null;
  const save = async () => {
    if (!chosen) throw new Error(t('Choose a city first.'));
    const r = await api('POST', 'geotags', { photo_ids: ids, action: 'set', country: chosen.country, place: chosen.name, latitude: chosen.latitude, longitude: chosen.longitude, write_files: write.box.checked });
    say(t('The place of {0} photos was changed.', r.changed)); done(); if (after) after(r);
  };
  search.oninput = act(async () => {
    const found = search.value.trim().length < 2 ? [] : await api('GET', 'cities?limit=5&q=' + encodeURIComponent(search.value.trim()));
    rows.replaceChildren(...found.map((c) => row('location_on', c.name + ', ' + countryName(c.country, c.country_name), () => {
      chosen = c; search.value = c.name; rows.replaceChildren();
      if (world) world.show(c.longitude, c.latitude);
    })));
  });
  dialog(t('+ Add a location'), searchBar, rows, map, write, h('div.tools', null, cancel(), btn(t('OK'), save))).classList.add('tall');
  search.focus();
  act(async () => { world = await worldMap(map); if (chosen) world.show(chosen.longitude, chosen.latitude); })();
}
async function addLocation(ids) {
  const draft = { lat: 56, lon: 10.5, zoom: 6, radius: 20, pin: true, at: null };
  let chosen = null, asked = 0;
  const { el: addressBar, input: address } = searchField(t('Search address'));
  const found = h('div.found');
  const pin = h('button.pinpoint', { title: t('Location'), ariaLabel: t('Location'), hidden: true }, svg('location_on', 40));
  // The blue tick in the field is OK; it is there when the field says the address of the pin.
  const ok = h('button.ok', { title: t('OK'), ariaLabel: t('OK'), hidden: true, onclick: act(async () => {
    // A place name is at most 100 characters.
    const r = await api('POST', 'geotags', { photo_ids: ids, action: 'set', country: chosen.country || '', place: chosen.address.slice(0, 100).trim(), latitude: draft.at.lat, longitude: draft.at.lon });
    close();
    say(t('The place of {0} photos was changed.', r.changed));
    done();
  }) }, svg('check', 24));
  const map = h('div.map.street', null, h('canvas'), pin, h('div.over-map', null, addressBar, found));
  const veil = h('div.veil.cover.top');
  const el = h('div.box.top.locate');
  const close = () => { veil.remove(); el.remove(); };
  el.append(map, round('close', t('Close'), close));
  document.body.insertBefore(veil, layer); document.body.insertBefore(el, layer);
  const street = streetMap(map, draft);
  addressBar.append(ok);
  const fill = (x) => { chosen = x; address.value = x ? x.address : ''; ok.hidden = !x; };
  const put = (at) => { asked++; draft.at = at; pin.hidden = false; found.replaceChildren(); fill(null); street(); };
  const ask = act(async () => {
    const mine = ++asked;
    const list = await api('GET', 'addresses?lat=' + draft.at.lat + '&lon=' + draft.at.lon);
    if (mine === asked) fill(list[0] || null);
  });
  // A click on the map places the pin, the pin can be dragged, and a click on the pin asks where it stands.
  movePin(map, pin, draft, put, ask, ask);
  // The address search is sent with Enter: the service does not allow a search for every letter.
  address.oninput = () => { ok.hidden = !chosen || address.value !== chosen.address; };
  searchAddress(address, found, (x) => {
    Object.assign(draft, { lat: x.latitude, lon: x.longitude, zoom: 17 });
    put({ lat: x.latitude, lon: x.longitude });
    fill(x);
  });
}
// A click on the map puts the pin there, and the pin can be dragged. placed is called after a click on the map, tapped after a
// click on the pin, and dropped when the pin is let go after a drag.
function movePin(map, pin, draft, put, placed, tapped, dropped) {
  const canvas = map.querySelector('canvas');
  canvas.onclick = (e) => { const r = canvas.getBoundingClientRect(); put(draft.under(e.clientX - r.left, e.clientY - r.top)); placed(); };
  let dragged = false;
  pin.onpointerdown = (e) => {
    pin.setPointerCapture(e.pointerId);
    const from = { x: e.clientX, y: e.clientY };
    let last = from;
    dragged = false;
    pin.onpointermove = (m) => {
      if (!dragged && Math.hypot(m.clientX - from.x, m.clientY - from.y) < 8) return;
      dragged = true;
      const at = draft.over(draft.at);
      put(draft.under(at.x + m.clientX - last.x, at.y + m.clientY - last.y));
      last = { x: m.clientX, y: m.clientY };
    };
  };
  pin.onpointerup = pin.onpointercancel = () => { const held = pin.onpointermove; pin.onpointermove = null; if (held && dragged && dropped) dropped(); };
  pin.onclick = () => { if (!dragged && tapped) tapped(); dragged = false; };
}
function searchAddress(address, found, chosen) {
  address.onkeydown = act(async (e) => {
    if (e.key !== 'Enter' || address.value.trim().length < 2) return;
    const list = await api('GET', 'addresses?q=' + encodeURIComponent(address.value.trim()));
    found.replaceChildren(...(list.length ? list.map((x) => h('button.line', { onclick: () => { found.replaceChildren(); chosen(x); } }, x.address)) : [h('p', null, t('Nothing found.'))]));
  });
}
// ---- the place of a photo on a map ----
const mapStyle = () => store.get('mapstyle', 'simple');
const hasPosition = (p) => Number.isFinite(p.latitude) && Number.isFinite(p.longitude);
const metresBetween = (a, b) => {
  const north = (a.lat - b.lat) * 111195, east = (a.lon - b.lon) * 111195 * Math.cos(a.lat * Math.PI / 180);
  return Math.hypot(north, east);
};
const DISTANCES = [50, 100, 250, 500, 1000, 5000];
const distanceField = (metres, changed) => {
  const field = h('select.field', { ariaLabel: t('Distance') }, DISTANCES.map((m) => h('option', { value: m, selected: m === metres }, m < 1000 ? m + ' m' : m / 1000 + ' km')));
  field.onchange = () => changed(Number(field.value));
  return field;
};
// What stands above an opened photo about where it was taken: the town, or as much of the address as is chosen under
// Settings, View. The town stands there until the address is known, and stays when it cannot be had.
const askedAddresses = new Map();
async function placeWords(p, still) {
  const shown = store.get('placeshown', 'town');
  if (shown === 'town' || !hasPosition(p)) return p.place;
  const at = p.latitude + ',' + p.longitude;
  if (!askedAddresses.has(at)) {
    // Leafing through many photos asks for none of them.
    await new Promise((next) => setTimeout(next, 400));
    if (!still()) return p.place;
    const found = await api('GET', 'addresses?lat=' + p.latitude + '&lon=' + p.longitude).catch(() => []);
    if (!found[0]) return p.place;
    askedAddresses.set(at, found[0]);
  }
  const a = askedAddresses.get(at);
  if (shown === 'street') return [a.street, a.place].filter(Boolean).join(', ') || a.address;
  return a.street && a.country_name ? a.address + ', ' + countryName(a.country, a.country_name) : a.address;
}
// Every photo taken within so many metres of a place, the newest first.
async function photosNear(at, metres) {
  const north = metres / 111195, east = north / Math.max(0.01, Math.cos(at.lat * Math.PI / 180));
  const all = new Map();
  let cursor = '';
  do {
    const data = await api('GET', 'photos?limit=500&bbox=' + [at.lat - north, at.lon - east, at.lat + north, at.lon + east].join(',') + (cursor ? '&cursor=' + encodeURIComponent(cursor) : ''));
    for (const p of data.items) if (hasPosition(p) && metresBetween(at, { lat: p.latitude, lon: p.longitude }) <= metres) all.set(p.id, p);
    cursor = data.next_cursor || '';
  } while (cursor);
  return [...all.values()].sort((a, b) => b.taken_at.localeCompare(a.taken_at));
}
// Where a photo was taken, on a map, with the photos taken near it (the owner, 2026-12-30). The pin is moved with a click on
// the map, by dragging it, or by a search; then the question comes whether only this photo or all of them get the new place.
function showPhotoPlace(photo) {
  const origin = { lat: photo.latitude, lon: photo.longitude };
  // The ring fills about as much of the map whatever its distance, a little below the middle: the field lies over the top.
  const viewOf = (at, metres) => {
    const zoom = Math.min(17, 16 - Math.log2(metres / 100));
    const perPixel = 40075016.686 * Math.cos(at.lat * Math.PI / 180) / (256 * 2 ** zoom);
    return { lat: at.lat + 50 * perPixel / 111195, lon: at.lon, zoom };
  };
  let metres = 100, near = null, asked = 0, looked = 0;
  const draft = { ...viewOf(origin, metres), radius: 20, pin: true, at: origin, ring: { ...origin, metres } };
  const { el: addressBar, input: address } = searchField(t('Search address'));
  const found = h('div.found');
  const pin = h('button.pinpoint', { title: t('Location'), ariaLabel: t('Location') }, svg('location_on', 40));
  const map = h('div.map.street', null, h('canvas'), pin, h('div.over-map', null, addressBar, found));
  const count = h('span.cmd'), pick = h('div.pick');
  const strip = store.get('mapstrip', false);
  const photos = strip ? h('div.strip.nearstrip') : h('main.near');
  box('', leaveOver, [], map, h('div.nearhead', null, count, pick), photos);
  const el = overlay.lastChild;
  el.classList.add('locate', 'photoplace');
  el.querySelectorAll(':scope > .sub, :scope > .bar').forEach((e) => e.remove());
  el.append(round('close', t('Close'), leaveOver));
  const street = streetMap(map, draft);
  const text = () => (near.length === 1 ? t('1 photo within') : t('{0} photos within', near.length));
  const draw = () => {
    count.textContent = near ? text() : '';
    const open = (p) => () => openViewer(near, near.indexOf(p));
    const list = near || [];
    if (strip) {
      const half = list.map((p) => stripThumb(p, p.id === photo.id, open(p)));
      photos.replaceChildren(...half);
      photos.querySelector('.cur')?.scrollIntoView({ inline: 'center', block: 'nearest' });
    } else photos.replaceChildren(h('div.squares', null, list.map((p) => h('button.ph' + (p.id === photo.id ? '.cur' : ''), { title: p.name, onclick: open(p) }, lazy(thumb(p.id))))));
  };
  const look = async () => {
    const mine = ++looked;
    near = null;
    const list = await photosNear(origin, metres);
    if (mine !== looked) return;
    near = list.some((p) => p.id === photo.id) ? list : [photo, ...list];
    draw();
  };
  const choose = async (to) => {
    metres = to;
    pick.replaceChildren(distanceField(metres, choose));
    draft.ring.metres = metres;
    if (draft.at === origin) Object.assign(draft, viewOf(origin, metres));
    street();
    await look().catch((e) => say(e.message));
  };
  const put = (at) => { asked++; draft.at = at; found.replaceChildren(); street(); };
  const back = () => { closeLayer(); asked++; draft.at = origin; address.value = ''; Object.assign(draft, viewOf(origin, metres)); street(); };
  // Only this photo, or all that were taken near the old place.
  const question = (to) => {
    const at = draft.at;
    let all = true;
    const rows = h('div'), change = btn(t('Change'), async () => {
      const ids = all ? near.map((p) => p.id) : [photo.id];
      const name = (to.place || to.address).slice(0, 100).trim();
      let changed = 0;
      // The server takes this many in one change.
      for (let i = 0; i < ids.length; i += 10000) {
        const r = await api('POST', 'geotags', { photo_ids: ids.slice(i, i + 10000), action: 'set', country: to.country || '', place: name, latitude: at.lat, longitude: at.lon });
        changed += r.changed;
      }
      leaveOver();
      done();
      say(t('The place of {0} photos was changed.', changed));
    });
    const redrawRows = () => {
      const line = (on, words, value) => h('button.askline', { role: 'radio', ariaChecked: String(on), onclick: () => { all = value; redrawRows(); } }, tick(on), h('span', null, words));
      rows.replaceChildren(line(!all, t('Only this photo'), false), line(all, !near ? t('All photos taken within this distance of the old location')
        : near.length === 1 ? t('The 1 photo taken within this distance of the old location') : t('All {0} photos taken within this distance of the old location', near.length), true));
      // Only a complete list may be changed as a whole.
      change.disabled = all && !near;
    };
    const within = distanceField(metres, async (value) => { all = true; const looking = choose(value); redrawRows(); await looking; redrawRows(); });
    redrawRows();
    layer.replaceChildren(h('div.veil.clear', { onclick: back }), h('div.ask', null, h('h2', null, t('Change location')), h('p', null, to.address), rows, h('div.within', null, within),
      h('div.asks', null, btn(t('Cancel'), back, true), change)));
  };
  const ask = act(async () => {
    const mine = ++asked;
    const list = await api('GET', 'addresses?lat=' + draft.at.lat + '&lon=' + draft.at.lon);
    if (mine !== asked) return;
    if (!list[0]) throw new Error(t('Nothing found.'));
    address.value = list[0].address;
    question(list[0]);
  });
  movePin(map, pin, draft, put, ask, null, ask);
  searchAddress(address, found, (x) => {
    Object.assign(draft, viewOf({ lat: x.latitude, lon: x.longitude }, metres));
    put({ lat: x.latitude, lon: x.longitude });
    address.value = x.address;
    question(x);
  });
  const first = asked;
  api('GET', 'addresses?lat=' + origin.lat + '&lon=' + origin.lon).then((list) => { if (first === asked && list[0] && !address.value) address.value = list[0].address; }).catch(() => {});
  choose(metres);
}
const PLACE_PARAMS = (c, place) => (c ? 'country=' + c.code + (place ? '&place=' + encodeURIComponent(place) : '') : 'no_place=true');
async function showPlaces() {
  closeLayer();
  placeLook.of = ''; // the next place begins with everything
  const [data, own, icons] = await fetching((main) => box(t('Geotags'), leaveOver, [], main), 'lines', Promise.all([allPlaces(), ownPlaces(), symbols()]));
  const { el: searchBar, input: search } = searchField(t('Search'));
  const rows = h('div');
  const folded = {};
  let geoOrder = { by: 'count', up: false }; // the country with the most photos first, until an order is chosen
  const summary = (n) => t(n.count === 1 ? '{0} photo' : '{0} photos', n.count) + (n.count && n.first ? ' · ' + String(n.last).slice(0, 10) + ' – ' + String(n.first).slice(0, 10) : '');
  const line = (name, n, open, icon, arrow) => h('div.line', null,
    h('button.place', { onclick: act(open) }, icon || null, h('span', null, h('strong', null, name), h('br'), h('small', null, summary(n)))), arrow || null);
  // The photos taken within about 150 m of an address.
  const atAddress = async (x) => {
    return showArea([x.latitude - 0.0015, x.longitude - 0.0025, x.latitude + 0.0015, x.longitude + 0.0025].join(','), showPlaces, x.address);
  };
  const draw = () => {
    const wanted = search.value.trim().toLowerCase();
    const hit = (t) => String(t).toLowerCase().includes(wanted);
    const countries = [...data.countries].sort((a, b) => (geoOrder.up ? 1 : -1) * (geoOrder.by === 'count' ? a.count - b.count : geoOrder.by === 'date' ? String(a.last).localeCompare(String(b.last)) : a.name.localeCompare(b.name)))
      .filter((c) => hit(c.name) || (c.places || []).some((p) => hit(p.name)));
    rows.replaceChildren(
      ...own.places.filter((p) => hit(p.name)).map((p) => line(p.name, p, () => showOwnPlace(p, showPlaces), placeMark(p, icons, 24))),
      ...countries.flatMap((c, i) => {
        const addresses = own.addresses.filter((x) => String(x.country).toUpperCase() === c.code.toUpperCase());
        // The top country is open to begin with.
        const open = !(folded[c.code] ?? i !== 0);
        const arrow = addresses.length ? h('button.fold' + (open ? '.open' : ''), { title: t(open ? 'Fold' : 'Unfold'), ariaLabel: t(open ? 'Fold' : 'Unfold'), onclick: () => { folded[c.code] = open; draw(); } }, foldArrow(open)) : null;
        return [line(c.name, c, () => showPlace(c), null, arrow), ...(open ? addresses.map((x) => h('button.line.address', { onclick: act(() => atAddress(x)) }, x.address)) : [])];
      }),
      ...(data.no_place && hit(t('No place')) ? [line(t('No place'), data.no_place, () => showPlace(null))] : []));
    if (!rows.childElementCount) rows.append(h('p', null, wanted ? t('Nothing found.') : t('There are no photos to sort by place yet.')));
  };
  search.oninput = draw; draw();
  state.tab = 'geotags';
  const create = own.can_create ? h('button.btn', { onclick: act(() => newPlace()) }, svg('add'), t('New place')) : null;
  const byButton = round('swap_vert', t('Sort'), () => { const sort = (label, by) => arrowRow(label, geoOrder.by === by ? geoOrder.up : undefined, () => { geoOrder = chose(geoOrder, by); closeLayer(); draw(); rows.parentElement.scrollTop = 0; }); sortMenu(byButton, sort(t('Date'), 'date'), sort(t('A–Z'), 'name')); });
  box(t('Geotags'), leaveOver, [searchBar, byButton,
    h('button.btn.o', { onclick: act(showMap) }, svg('location_on'), t('Map')), create], h('main', null, rows));
}
// The photos taken inside a box of the map; without a name it is headed by the city most of them were taken in.
async function showArea(bbox, back, name, from, to) {
  const items = await placePhotos('bbox=' + bbox, from, to);
  const title = name ?? mainPlace(items);
  return showPlaceSet(title, items, back, { key: bbox, from, to, show: (a, b) => showArea(bbox, back, title, a, b) });
}
async function showPlace(country, place, from, to) {
  const items = await fetching((main) => box(t('Geotags'), showPlaces, [], main), 'squares', placePhotos(PLACE_PARAMS(country, place), from, to));
  const again = () => { redraw = () => refresh(); return showPlace(country, place, from, to); };
  const marked = () => { if (!state.marked.size) throw new Error(t('Select photos first.')); return [...state.marked]; };
  const change = async (action) => {
    const r = await api('POST', 'geotags', { photo_ids: marked(), action });
    state.marked.clear();
    await again();
    if (r.batch_id) dialog(t('The place of {0} photos was changed.', r.changed), btn(t('Undo'), async () => { await api('POST', 'geotags/' + r.batch_id + '/undo'); closeLayer(); await again(); }, true), btn(t('OK'), closeLayer));
  };
  const cities = country ? country.places || [] : [];
  const nextCity = () => { const i = cities.findIndex((c) => c.name === place); return showPlace(country, i + 1 < cities.length ? cities[i + 1].name : undefined, from, to); };
  // These come with the marking, as in the app.
  const picked = (b) => { b.classList.add('selonly'); return b; };
  return showPlaceSet(country ? country.name : t('No place'), items, showPlaces,
    { key: country ? country.code : 'none', first: country?.first, from, to, show: (a, b) => showPlace(country, place, a, b) }, cities.length ? btn(place || t('All places'), nextCity, true) : null,
    picked(btn(t('Set place'), () => placeBox(marked(), again))),
    picked(btn(t('Remove place'), () => change('clear'), true)), picked(btn(t('Reset place'), () => change('reset'), true)));
}
// Everything under a place that was tapped above a picture: the photos taken in a city of that name, in whatever country,
// and the photos with a tag of that name, the newest first.
async function showNamedPlace(name, from, to) {
  const found = await fetching((main) => box(name, leaveOver, [], main), 'squares', (async () => {
    const countries = ((await allPlaces()).countries || []).filter((c) => (c.places || []).some((p) => p.name === name));
    const all = new Map();
    for (const query of [...countries.map((c) => PLACE_PARAMS(c, name)), 'tag=' + encodeURIComponent(name)]) {
      let cursor = '';
      do {
        const data = await api('GET', 'photos?limit=500&' + query + DATES(from, to) + (cursor ? '&cursor=' + encodeURIComponent(cursor) : ''));
        for (const p of data.items) all.set(p.id, p);
        cursor = data.next_cursor || '';
      } while (cursor);
    }
    return [...all.values()].sort((a, b) => b.taken_at.localeCompare(a.taken_at));
  })());
  return showPlaceSet(name, found, leaveOver, { key: 'name ' + name, from, to, show: (a, b) => showNamedPlace(name, a, b) });
}
// The map is drawn here from the borders that come with PhotoPack: no picture tiles from anywhere else.
let borders = null;
async function worldMap(map, points, open, own) {
  borders = borders || await fetch('web/world.bin').then((a) => a.arrayBuffer());
  const v = new DataView(borders);
  let at = 0;
  const rings = [];
  for (let n = v.getUint32(at), i = (at += 4, 0); i < n; i++) {
    const count = v.getUint32(at); at += 4;
    const ring = [];
    for (let j = 0; j < count; j++, at += 4) ring.push([v.getInt16(at) / 100, v.getInt16(at + 2) / 100]);
    rings.push(ring);
  }
  const wx = (lon) => (lon + 180) / 360 * 1000;
  const wy = (lat) => { const r = Math.max(-85.0511, Math.min(85.0511, lat)) * Math.PI / 180; return (1 - Math.log(Math.tan(Math.PI / 4 + r / 2)) / Math.PI) / 2 * 1000; };
  const canvas = map.querySelector('canvas');
  const width = map.clientWidth, height = map.clientHeight;
  canvas.width = width; canvas.height = height;
  // It opens zoomed in so that it fills the whole box, around Europe (10° east, 50° north).
  const clamp = (v, low) => Math.min(0, Math.max(low, v));
  let scale = Math.max(width, height) / 1000, ox = clamp(width / 2 - wx(10) * scale, width - 1000 * scale), oy = clamp(height / 2 - wy(50) * scale, height - 1000 * scale);
  let marked = null;
  const draw = () => {
    const g = canvas.getContext('2d');
    g.fillStyle = '#E0D0C0'; g.fillRect(0, 0, width, height);
    g.fillStyle = '#F9F2E6'; g.strokeStyle = '#E0D0C0';
    for (const ring of rings) {
      g.beginPath();
      ring.forEach(([lon, lat], i) => g[i ? 'lineTo' : 'moveTo'](ox + wx(lon) * scale, oy + wy(lat) * scale));
      g.closePath(); g.fill(); g.stroke();
    }
    if (marked) {
      g.fillStyle = '#0255C9'; g.beginPath();
      g.arc(ox + wx(marked[0]) * scale, oy + wy(marked[1]) * scale, 8, 0, 2 * Math.PI); g.fill();
    }
    if (!points) return;
    const groups = new Map();
    for (const p of points) {
      const x = ox + wx(p.longitude) * scale, y = oy + wy(p.latitude) * scale;
      const key = Math.floor((x - ox) / 60) + ':' + Math.floor((y - oy) / 60);
      const c = groups.get(key) || { x: 0, y: 0, n: 0, s: 90, w: 180, north: -90, e: -180 };
      c.x += x * p.count; c.y += y * p.count; c.n += p.count;
      c.s = Math.min(c.s, p.south); c.w = Math.min(c.w, p.west); c.north = Math.max(c.north, p.north); c.e = Math.max(c.e, p.east);
      groups.set(key, c);
    }
    map.querySelectorAll('.pin').forEach((e) => e.remove());
    for (const p of own || []) {
      const pin = h('button.pin', { title: p.name, ariaLabel: p.name, onclick: act(p.open) }, p.icon);
      pin.style.left = ox + wx(p.longitude) * scale + 'px'; pin.style.top = oy + wy(p.latitude) * scale + 'px';
      map.append(pin);
    }
    for (const c of groups.values()) {
      const pin = h('button.pin', { onclick: act(() => open(c)) }, String(c.n));
      pin.style.left = c.x / c.n + 'px'; pin.style.top = c.y / c.n + 'px';
      map.append(pin);
    }
  };
  // The point of the map under (x - dx, y - dy) ends up under (x, y), zoomed by the factor.
  const moveBy = (x, y, dx, dy, factor) => {
    const next = Math.max(width / 1000, Math.min(1500, scale * factor));
    ox = x - (x - dx - ox) * next / scale; oy = y - (y - dy - oy) * next / scale; scale = next; draw();
  };
  map.onwheel = (e) => {
    e.preventDefault();
    const at = map.getBoundingClientRect();
    moveBy(e.clientX - at.left, e.clientY - at.top, 0, 0, e.deltaY < 0 ? 1.3 : 1 / 1.3);
  };
  mapGestures(map, moveBy);
  draw();
  return {
    show(lon, lat) { marked = [lon, lat]; scale = width / 1000 * 40; ox = width / 2 - wx(lon) * scale; oy = height / 2 - wy(lat) * scale; draw(); },
  };
}
// One finger drags a map and two pinch it, also when they start on a pin; a finger that stays still is a tap on the pin.
function mapGestures(element, move) {
  const fingers = new Map();
  let moving = false, travelled = 0;
  const middle = () => {
    const all = [...fingers.values()];
    const x = all.reduce((sum, p) => sum + p.x, 0) / all.length, y = all.reduce((sum, p) => sum + p.y, 0) / all.length;
    return { x, y, spread: all.reduce((sum, p) => sum + Math.hypot(p.x - x, p.y - y), 0) / all.length };
  };
  element.onpointerdown = (e) => {
    if (!fingers.size) { moving = false; travelled = 0; }
    fingers.set(e.pointerId, { x: e.clientX, y: e.clientY });
  };
  element.onpointermove = (e) => {
    if (!fingers.has(e.pointerId)) return;
    if (e.pointerType === 'mouse' && !e.buttons) { fingers.delete(e.pointerId); return; }
    const before = middle();
    fingers.set(e.pointerId, { x: e.clientX, y: e.clientY });
    const now = middle(), dx = now.x - before.x, dy = now.y - before.y;
    travelled += Math.hypot(dx, dy);
    if (!moving && fingers.size < 2 && travelled < 8) return;
    moving = true;
    // Held by the map from now on: the pins are drawn anew while it moves.
    for (const id of fingers.keys()) if (!element.hasPointerCapture(id)) element.setPointerCapture(id);
    const at = element.getBoundingClientRect();
    move(now.x - at.left, now.y - at.top, dx, dy, before.spread && now.spread ? now.spread / before.spread : 1);
  };
  element.onpointerup = element.onpointercancel = (e) => fingers.delete(e.pointerId);
  // The end of a drag or a pinch is no tap.
  element.addEventListener('click', (e) => { if (moving && e.detail) { e.stopPropagation(); e.preventDefault(); } }, true);
}
// The city most of the photos were taken in.
function mainPlace(items) {
  const count = new Map();
  for (const p of items) if (p.place) count.set(p.place, (count.get(p.place) || 0) + 1);
  return [...count].sort((a, b) => b[1] - a[1])[0]?.[0] || '';
}
async function showMap() {
  placeLook.of = '';
  const [points, own, icons] = await Promise.all([api('GET', 'places/map'), ownPlaces(), symbols()]);
  const map = h('div.map', null, h('canvas'));
  state.tab = 'geotags';
  box(t('Geotags'), leaveOver, [h('button.btn.o', { onclick: act(showPlaces) }, svg('format_list_bulleted'), t('List'))], map);
  await worldMap(map, points, (c) => showArea([c.s, c.w, c.north, c.e].join(','), showMap),
    own.places.map((p) => ({ ...p, icon: placeMark(p, icons, 44), open: () => showOwnPlace(p, showMap) })));
}

// ---- own places ----
const ownPlaces = () => api('GET', 'myplaces').catch(() => ({ places: [], addresses: [], can_create: false }));
async function showOwnPlace(place, back, from, to) {
  const items = await placePhotos('own_place=' + encodeURIComponent(place.id), from, to);
  closeLayer();
  return showPlaceSet(place.name, items, back, { key: 'own ' + place.id, first: place.first, from, to, show: (a, b) => showOwnPlace(place, back, a, b) });
}
// What stands for a place: its picture, cut round, or else its icon.
function placeMark(p, icons, size) {
  if (!p.picture) return icons.icon(p.icon, size);
  const img = h('img.placepic', { alt: '', src: 'data:image/jpeg;base64,' + p.picture });
  img.style.width = img.style.height = size + 'px';
  return img;
}
// The middle of a picture as a square JPEG of 256 pixels, in base64.
async function squareJpeg(url) {
  const img = await loadImage(url);
  const side = 256, small = Math.min(img.naturalWidth, img.naturalHeight);
  const canvas = document.createElement('canvas');
  canvas.width = canvas.height = side;
  canvas.getContext('2d').drawImage(img, (img.naturalWidth - small) / 2, (img.naturalHeight - small) / 2, small, small, 0, 0, side, side);
  return canvas.toDataURL('image/jpeg', 0.8).split(',')[1];
}
// A picture taken now (capture) or chosen among the files of the device.
function devicePicture(capture, chosen) {
  const input = h('input', { type: 'file', accept: 'image/*' });
  if (capture) input.setAttribute('capture', 'environment');
  input.onchange = act(async () => {
    const file = input.files[0];
    if (!file) return;
    const url = URL.createObjectURL(file);
    try { await chosen(await squareJpeg(url)); } finally { URL.revokeObjectURL(url); }
  });
  input.click();
}
// The photos of PhotoPack, the newest first: a click on one makes it the picture of the place.
async function pickOwnPhoto(chosen, back) {
  const grid = h('div.squares');
  const more = btn(t('More'), () => next(), true);
  let cursor = '';
  const next = async () => {
    const data = await api('GET', 'photos?limit=60' + (cursor ? '&cursor=' + encodeURIComponent(cursor) : ''));
    grid.append(...data.items.map((p) => h('button.ph', { title: p.name, onclick: act(async () => chosen(await squareJpeg(await picture(thumb(p.id) + '&fit=square')))) }, lazy(thumb(p.id) + '&fit=square'))));
    cursor = data.next_cursor || '';
    more.hidden = !cursor;
  };
  await next();
  box(t('Photos in PhotoPack'), back, [], h('main', null, grid, more));
}
// A thin arrow: down when folded, up when open.
function foldArrow(open, width) {
  const ns = 'http://www.w3.org/2000/svg';
  const e = document.createElementNS(ns, 'svg');
  e.setAttribute('viewBox', '0 0 14 8'); e.setAttribute('width', 14); e.setAttribute('height', 8); e.setAttribute('fill', 'none');
  e.setAttribute('stroke', 'currentColor'); e.setAttribute('stroke-width', width || 1.5); e.setAttribute('stroke-linecap', 'round');
  const p = document.createElementNS(ns, 'path'); p.setAttribute('d', open ? 'M0 8 7 0l7 8' : 'M0 0l7 8 7-8'); e.append(p); return e;
}
// Every outlined Material Symbol, read once: a line each with the name, Google's subject of it and the path.
let symbolSet = null;
function symbols() {
  symbolSet = symbolSet || fetch('web/symbols.txt').then((a) => { if (!a.ok) { symbolSet = null; throw new Error(t('The icons could not be fetched. Try again.')); } return a.text(); }).then((text) => {
    const all = new Map();
    for (const line of text.split('\n')) { const [name, subject, d] = line.trim().split('\t'); if (d) all.set(name, { subject, d }); }
    return {
      all,
      icon(name, size) {
        const e = svg('', size); e.firstChild.setAttribute('d', (all.get(name) || { d: '' }).d); return e;
      },
    };
  });
  return symbolSet;
}

async function newPlace(kept) {
  const icons = await symbols();
  let draft = kept;
  if (!draft) draft = { name: '', icon: '', picture: '', query: '', address: '', ...await mostPhotos() };
  state.tab = 'geotags';
  const name = field(t('Name, e.g. Home'), draft.name);
  const { map, start } = placeMap(draft);
  const save = saveBtn('place', async () => {
    const place = { name: draft.name.trim(), icon: draft.icon || 'image', latitude: draft.lat, longitude: draft.lon, radius: Math.round(draft.radius), address: draft.address };
    // Only sent when there is one. The icon goes with it: an app from before shows that.
    if (draft.picture) place.picture = draft.picture;
    await api('POST', 'myplaces', place);
    await showPlaces();
  });
  const ready = () => { save.disabled = !draft.name.trim() || !(draft.icon || draft.picture); };
  name.oninput = () => { draft.name = name.value; ready(); };
  // What stands for the place: an icon, a photo taken now, or one from a gallery.
  const use = (jpeg) => { draft.picture = jpeg; return newPlace(draft); };
  const circle = (label, mark, run, on) => h('span', null, h('button.c' + (on ? '.on' : ''), { title: label, ariaLabel: label, onclick: act(run) }, mark), label);
  const gallery = () => {
    const from = (label, run) => row('', label, () => { closeLayer(); return run(); });
    menu(from(t('Photos on this device'), () => devicePicture(false, use)), from(t('Photos in PhotoPack'), () => pickOwnPhoto(use, () => newPlace(draft))));
  };
  const marks = h('div.marks', null,
    circle(t('Icon'), draft.picture ? placeMark(draft, icons, 58) : icons.icon(draft.icon || 'image', 26),
      () => pickIcon(draft.icon, (icon) => { draft.icon = icon; draft.picture = ''; return newPlace(draft); }, () => newPlace(draft)), !draft.picture && !!draft.icon),
    circle(t('Camera'), icons.icon('photo_camera', 26), () => devicePicture(true, use)),
    circle(t('Gallery'), icons.icon('photo_library', 26), gallery));
  box(t('New place'), showPlaces, [save], h('div.fields', null, name), map, marks);
  ready();
  start();
}

function pickIcon(current, chosen, back) {
  return symbols().then((icons) => {
    let marked = current, subject = '', shown = [], next = 0;
    const { el: searchBar, input: search } = searchField(t('Search'), (close) => {
      const pick = (value) => () => { subject = value; close(); draw(); };
      return [pickRow('', t('All'), !subject, pick('')), ...subjects.map((x) => pickRow('', t(x), subject === x, pick(x)))];
    });
    const grid = h('div.icons');
    const main = h('main.pages', null, grid);
    // The wheel of a mouse goes sideways too.
    grid.onwheel = (e) => { if (e.deltaY) { e.preventDefault(); grid.scrollLeft += e.deltaY; } };
    const veil = h('div.veil.cover.top');
    const el = h('div.box.top');
    const close = () => { veil.remove(); el.remove(); };
    const ok = btn(t('OK'), () => { close(); return chosen(marked); });
    ok.hidden = !marked;
    const more = () => {
      grid.append(...shown.slice(next, next + 200).map((n) => h('button.c' + (marked === n ? '.on' : ''), { title: n.replace(/_/g, ' '), ariaLabel: n.replace(/_/g, ' '), onclick: (e) => {
        marked = marked === n ? '' : n;
        grid.querySelectorAll('.c.on').forEach((c) => c.classList.remove('on'));
        if (marked) e.currentTarget.classList.add('on');
        ok.hidden = !marked;
      } }, icons.icon(n, 24))));
      next += 200;
    };
    const draw = () => {
      const wanted = search.value.trim().toLowerCase().replace(/ /g, '_');
      shown = [...icons.all.keys()].filter((n) => n.includes(wanted) && (!subject || icons.all.get(n).subject === subject));
      next = 0; grid.replaceChildren(); more(); grid.scrollLeft = 0;
    };
    grid.onscroll = () => { if (next < shown.length && grid.scrollLeft + grid.clientWidth * 2 > grid.scrollWidth) more(); };
    search.oninput = draw;
    const subjects = [...new Set([...icons.all.values()].map((x) => x.subject).filter(Boolean))].sort();
    const x = round('close', t('Close'), () => { close(); return back(); });
    el.append(h('div.sub', null, h('div.tools', null, x, h('h2', null, t('Icon')))), h('div.fields', null, searchBar), main, h('div.bar', null, ok));
    document.body.insertBefore(veil, layer); document.body.insertBefore(el, layer);
    draw();
  }).catch((e) => say(e.message));
}

// The street map is drawn here from the vector tiles that PhotoPack fetches, in the four colours. The circle lies in the
// middle: the map is moved under it, and zooming changes its radius, which stands over it.
const tileCache = new Map();
const tileWaits = new Map();
function readTile(buffer) {
  const bytes = new Uint8Array(buffer);
  const text = new TextDecoder();
  const reader = (at, end) => ({
    more: () => at < end,
    number() { let v = 0, m = 1, c; do { c = bytes[at++]; v += (c & 127) * m; m *= 128; } while (c & 128 && at < end); return v; },
    sub() { const n = this.number(); const r = reader(at, at + n); at += n; return r; },
    text: () => text.decode(bytes.subarray(at, end)),
    skip(wire) { if (wire === 0) this.number(); else if (wire === 1) at += 8; else if (wire === 2) this.sub(); else if (wire === 5) at += 4; else throw new Error(t('The map could not be read.')); },
  });
  const layers = {};
  const tile = reader(0, bytes.length);
  while (tile.more()) {
    const key = tile.number();
    if (key >> 3 !== 3) { tile.skip(key & 7); continue; }
    const layer = tile.sub();
    let name = '', extent = 4096;
    const keys = [], values = [], features = [];
    while (layer.more()) {
      const k = layer.number();
      if (k >> 3 === 1) name = layer.sub().text();
      else if (k >> 3 === 2) features.push(layer.sub());
      else if (k >> 3 === 3) keys.push(layer.sub().text());
      else if (k >> 3 === 4) { const v = layer.sub(); let t = ''; while (v.more()) { const x = v.number(); if (x >> 3 === 1) t = v.sub().text(); else v.skip(x & 7); } values.push(t); }
      else if (k >> 3 === 5) extent = layer.number();
      else layer.skip(k & 7);
    }
    if (!['water', 'building', 'transportation', 'transportation_name'].includes(name)) continue;
    layers[name] = { extent, features: features.map((f) => {
      const out = { type: 0, tags: {}, parts: [] };
      while (f.more()) {
        const k = f.number();
        if (k >> 3 === 2) { const p = f.sub(); while (p.more()) { const a = keys[p.number()], b = values[p.number()]; out.tags[a] = b; } }
        else if (k >> 3 === 3) out.type = f.number();
        else if (k >> 3 === 4) {
          const g = f.sub();
          let x = 0, y = 0, part = [];
          const zig = (v) => (v % 2 ? -(v + 1) / 2 : v / 2);
          while (g.more()) {
            const c = g.number(), id = c & 7;
            if (id === 7) { if (part.length) part.push(part[0]); continue; }
            for (let i = c >>> 3; i > 0; i--) {
              if (id === 1) { if (part.length) out.parts.push(part); part = []; }
              x += zig(g.number()); y += zig(g.number()); part.push([x, y]);
            }
          }
          if (part.length) out.parts.push(part);
        } else f.skip(k & 7);
      }
      return out;
    }) };
  }
  return layers;
}
// How far the circle of a place is from its middle to its edge on the screen, and the least zoom, where it is about 50 km.
const CIRCLE = 90, CIRCLE_ZOOM = 8;
// The zoom where the circle is so many metres.
const zoomFor = (radius, lat) => Math.log2(40075016.686 * Math.cos(lat * Math.PI / 180) * CIRCLE / (256 * radius));
// The street map with the circle and its radius, and the address search over it.
function placeMap(draft) {
  const { el: addressBar, input: address } = searchField(t('Search address'), null, false, draft.query);
  const found = h('div.found');
  const map = h('div.map.street', null, h('canvas'), h('span.radius'), h('div.over-map', null, addressBar, found));
  // The address search is sent with Enter: the service does not allow a search for every letter.
  address.oninput = () => { draft.query = address.value; };
  address.onkeydown = act(async (e) => {
    if (e.key !== 'Enter' || address.value.trim().length < 2) return;
    const list = await api('GET', 'addresses?q=' + encodeURIComponent(address.value.trim()));
    found.replaceChildren(...(list.length ? list.map((x) => h('button.line', { onclick: () => {
      Object.assign(draft, { address: x.address, query: x.address, lat: x.latitude, lon: x.longitude, zoom: zoomFor(150, x.latitude) });
      if (draft.moved) draft.moved();
      address.value = x.address; found.replaceChildren(); draw();
    } }, x.address)) : [h('p', null, t('Nothing found.'))]));
  });
  let draw = () => {};
  return { map, start: () => { draw = streetMap(map, draft); } };
}
// Where a new circle begins: where the most photos are.
async function mostPhotos() {
  const points = await api('GET', 'places/map').catch(() => []);
  const most = points.reduce((m, p) => (!m || p.count > m.count ? p : m), null);
  return most ? { lat: most.latitude, lon: most.longitude, zoom: zoomFor(150, most.latitude) } : { lat: 56, lon: 10.5, zoom: CIRCLE_ZOOM };
}
// draft.ring is a circle of so many metres that stays at its place; draft.still is only a picture of a map; draft.style is
// how it is drawn, and otherwise as chosen under Settings, View.
function streetMap(map, draft) {
  const canvas = map.querySelector('canvas'), said = map.querySelector('.radius');
  const width = map.clientWidth, height = map.clientHeight;
  canvas.width = width; canvas.height = height;
  const g = canvas.getContext('2d');
  const EARTH = 40075016.686;
  const world = () => 256 * 2 ** draft.zoom;
  const mx = (lon) => (lon + 180) / 360;
  const my = (lat) => { const r = Math.max(-85, Math.min(85, lat)) * Math.PI / 180; return (1 - Math.log(Math.tan(Math.PI / 4 + r / 2)) / Math.PI) / 2; };
  const perPixel = () => EARTH * Math.cos(draft.lat * Math.PI / 180) / world();
  const path = (parts, scale, x, y, close) => {
    for (const part of parts) { part.forEach(([px, py], i) => g[i ? 'lineTo' : 'moveTo'](x + px * scale, y + py * scale)); if (close) g.closePath(); }
  };
  // Between a point of the map and a place on the earth.
  draft.under = (px, py) => {
    const size = world(), x = mx(draft.lon) + (px - width / 2) / size, y = my(draft.lat) + (py - height / 2) / size;
    return { lon: Math.max(0, Math.min(1, x)) * 360 - 180, lat: Math.atan(Math.sinh(Math.PI * (1 - 2 * Math.max(0, Math.min(1, y))))) * 180 / Math.PI };
  };
  draft.over = (at) => ({ x: (mx(at.lon) - mx(draft.lon)) * world() + width / 2, y: (my(at.lat) - my(draft.lat)) * world() + height / 2 });
  const draw = () => {
    if (!map.isConnected) return;
    const size = world(), left = mx(draft.lon) * size - width / 2, top = my(draft.lat) * size - height / 2;
    const z = Math.max(0, Math.min(14, Math.floor(draft.zoom))), tile = size / 2 ** z, last = 2 ** z - 1;
    const clamp = (v) => Math.max(0, Math.min(last, Math.floor(v)));
    g.fillStyle = '#F9F2E6'; g.fillRect(0, 0, width, height);
    const style = draft.style || mapStyle();
    const names = new Set();
    const labels = [];
    for (let tx = clamp(left / tile); tx <= clamp((left + width) / tile); tx++) {
      for (let ty = clamp(top / tile); ty <= clamp((top + height) / tile); ty++) {
        const key = z + '/' + tx + '/' + ty;
        if (!tileCache.has(key)) {
          if (tileCache.size > 64) tileCache.clear();
          tileCache.set(key, null);
          tileWaits.set(key, new Set());
          request('GET', 'tiles/' + key).then((a) => a.arrayBuffer()).then((b) => { const waits = tileWaits.get(key) || []; tileCache.set(key, readTile(b)); tileWaits.delete(key); waits.forEach((again) => again()); }).catch(() => { tileCache.delete(key); tileWaits.delete(key); });
        }
        // Several maps may wait for the same tile.
        tileWaits.get(key)?.add(draw);
        const data = tileCache.get(key);
        if (!data) continue;
        const x = tx * tile - left, y = ty * tile - top;
        const scale = (layer) => tile / layer.extent;
        g.save(); g.beginPath(); g.rect(x, y, tile, tile); g.clip();
        g.fillStyle = '#E0D0C0';
        for (const name of ['water', 'building']) {
          const layer = data[name];
          if (!layer || (name === 'building' && style === 'simple')) continue;
          g.beginPath();
          for (const f of layer.features) if (f.type === 3) path(f.parts, scale(layer), x, y, true);
          g.fill('evenodd');
          if (name === 'building' && style === 'houses') { g.strokeStyle = '#62200C'; g.lineWidth = 1; g.stroke(); }
        }
        const roads = data.transportation;
        if (roads) {
          g.strokeStyle = '#62200C'; g.lineCap = 'round'; g.lineJoin = 'round';
          const widths = { motorway: 6, trunk: 6, primary: 6, secondary: 4, tertiary: 4, path: 1, track: 1, rail: 0, transit: 0, ferry: 0 };
          // The simple map leaves out the paths.
          for (const w of style === 'simple' ? [2, 4, 6] : [1, 2, 4, 6]) {
            g.lineWidth = w; g.beginPath();
            for (const f of roads.features) if (f.type === 2 && (widths[f.tags.class] ?? 2) === w) path(f.parts, scale(roads), x, y, false);
            g.stroke();
          }
        }
        g.restore();
        const named = data.transportation_name;
        // Names of streets only when near enough to tell the streets apart.
        if (named && draft.zoom >= 15 && style !== 'simple') {
          for (const f of named.features) {
            const part = f.parts[0];
            if (!f.tags.name || !part) continue;
            const [px, py] = part[Math.floor(part.length / 2)];
            labels.push([f.tags.name, x + px * scale(named), y + py * scale(named)]);
          }
        }
      }
    }
    g.font = '13px -apple-system,Segoe UI,sans-serif'; g.textBaseline = 'top';
    for (const [name, x, y] of labels) {
      if (x < 0 || x > width || y < 0 || y > height || names.has(name)) continue;
      names.add(name);
      g.fillStyle = '#F9F2E6'; g.fillRect(x, y, g.measureText(name).width, 16);
      g.fillStyle = '#62200C'; g.fillText(name, x, y);
    }
    if (draft.ring) {
      const at = draft.over(draft.ring);
      g.strokeStyle = '#0255C9'; g.lineWidth = 2;
      g.beginPath(); g.arc(at.x, at.y, draft.ring.metres / perPixel(), 0, 2 * Math.PI); g.stroke();
    }
    if (draft.pin) {
      if (draft.at) {
        const at = draft.over(draft.at), pin = map.querySelector('.pinpoint');
        pin.style.left = at.x + 'px'; pin.style.top = at.y + 'px';
      }
      return;
    }
    // The circle keeps its size on the screen: how far the map is zoomed says how large it is on the earth.
    const circle = CIRCLE;
    draft.radius = circle * perPixel();
    g.strokeStyle = '#0255C9'; g.fillStyle = '#0255C9'; g.lineWidth = 2;
    g.beginPath(); g.arc(width / 2, height / 2, circle, 0, 2 * Math.PI); g.stroke();
    g.beginPath(); g.arc(width / 2, height / 2, 5, 0, 2 * Math.PI); g.fill();
    const m = Math.round(draft.radius);
    said.replaceChildren(t('Radius') + ': ', h('b', null, m < 1000 ? m + ' m' : (m / 1000).toLocaleString(LOCALE, { minimumFractionDigits: 1, maximumFractionDigits: 1 }) + ' km'));
  };
  if (draft.still) { draw(); return draw; }
  const zoomTo = (zoom) => { draft.zoom = Math.max(draft.pin ? 3 : CIRCLE_ZOOM, Math.min(18, zoom)); if (draft.moved) draft.moved(); draw(); };
  canvas.onwheel = (e) => { e.preventDefault(); zoomTo(draft.zoom + (e.deltaY < 0 ? 0.5 : -0.5)); };
  mapGestures(canvas, (px, py, dx, dy, factor) => {
    const size = world(), x = mx(draft.lon) - dx / size, y = my(draft.lat) - dy / size;
    draft.lon = Math.max(0, Math.min(1, x)) * 360 - 180;
    draft.lat = Math.atan(Math.sinh(Math.PI * (1 - 2 * Math.max(0, Math.min(1, y))))) * 180 / Math.PI;
    zoomTo(draft.zoom + Math.log2(factor));
  });
  draw();
  return draw;
}

// ---- people ----
// Does the name hold what is typed? Spaces and capital letters do not count.
const squash = (s) => s.replace(/\s+/g, '').toLowerCase();
const holdsTyped = (name, typed) => squash(name).includes(squash(typed));
const facePic = (id) => (id ? lazy('faces/' + encodeURIComponent(id) + '/crop') : svg('person', 64));
const trainingButton = (person, back) => h('button.c', { title: t('Face training'), ariaLabel: t('Face training'), onclick: act(() => showTraining(person, back)) }, faceFinder());
async function showPeople() {
  closeLayer();
  const training = () => trainingButton();
  // The button of Face training is always there, also while the people are being fetched (the owner, 2026-12-30).
  const [status, people, groups] = await fetching((main) => box(t('People'), leaveOver, [training()], main), 'faces', Promise.all([api('GET', 'people/status'), api('GET', 'people?limit=500&filter=named'), peopleGroups()]));
  state.tab = 'people';
  const name = nameField(t('Group name'), '', async (value) => { const r = await api('POST', 'people-groups', { name: value }); await showGroup(r.id); });
  name.hidden = true;
  const groupRow = h('div.tools', null, groups.map((g) => btn(g.name, () => showGroup(g.id), true)), btn(t('+ New group'), () => { name.hidden = !name.hidden; name.focus(); }, true));
  const text = !status.enabled ? t('An administrator has switched face recognition off.') : status.state === 'working' ? t('{0} of {1} photos read', status.photos_done, status.photos_total) : '';
  // Nobody to show: said in the middle, with the way to Face training under it (the button keeps its own width).
  const none = status.enabled && !people.items.length;
  box(t('People'), leaveOver, [training()], none ? h('div.center', null, text ? h('p', null, text) : null, h('p', null, t('No people identified')), h('div', null, btn(t('Face training'), () => showTraining()))) : h('main', null, text ? h('p', null, text) : null, groupRow, name,
    h('div.faces', null, people.items.map((p) => h('button.face', { onclick: act(() => showPerson(p)) }, h('span.ph', null, facePic(p.cover_face_id)), h('span', null, p.name || t('Unnamed')), h('small', null, photoCount(p.photos)))))));
  // What is suggested, last on the page.
  if (status.enabled) {
    const choices = h('div.setpage', null, h('div.part', null, sectionHead(t('Suggestions')), peopleControls()));
    const list = overlay.lastChild.querySelector('main');
    if (list) list.append(choices); else overlay.lastChild.querySelector(':scope > .bar').before(choices);
  }
}
// "Who is it?": every person as a circle. mode 'unknown' keeps those that are linked to nobody and have no name, mode
// 'linked' shows those that look like the same one, chained together (the owner, 2027-01-02).
async function showWho(mode = '', order = null) {
  closeLayer();
  const title = t(mode === 'unknown' ? 'People who are not recognised' : 'Who is it?');
  const data = await fetching((main) => box(title, leaveOver, [], main), 'faces', api('GET', 'people/who'));
  state.tab = 'people';
  const ids = data.items.map((p) => p.id);
  order = order || ids;
  const at = (id) => { const i = order.indexOf(id); return i < 0 ? order.length : i; };
  const people = [...data.items].sort((a, b) => at(a.id) - at(b.id));
  const shuffle = () => {
    const mixed = [...ids];
    for (let i = mixed.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); [mixed[i], mixed[j]] = [mixed[j], mixed[i]]; }
    return showWho(mode, mixed);
  };
  const pick = (want) => () => showWho(mode === want ? '' : want, order);
  const linking = round('person', t('Linked people'), pick('linked'), mode === 'linked');
  linking.replaceChildren(personLink(mode === 'linked' ? '#0255C9' : '#F9F2E6'));
  const tools = [round('person_off', t('People who are not recognised'), pick('unknown'), mode === 'unknown'), linking, round('shuffle', t('Shuffle'), shuffle)];
  const circle = (p) => h('button.face', { title: p.name || t('Unnamed'), ariaLabel: p.name || t('Unnamed'), onclick: act(() => showPerson({ ...p, back: () => showWho(mode, order) })) }, h('span.ph', null, facePic(p.cover_face_id)));
  const byId = new Map(data.items.map((p) => [p.id, p]));
  const linked = new Set(data.links.flat());
  let content;
  if (mode === 'linked') {
    const sets = data.links.map((set) => set.map((id) => byId.get(id))).sort((a, b) => Math.min(...a.map((p) => at(p.id))) - Math.min(...b.map((p) => at(p.id))));
    content = sets.map((set) => {
      const others = (p) => set.filter((o) => o.id !== p.id).map((o) => o.id);
      // A tap on a face asks for the name of the whole set.
      const naming = h('div.naming');
      const ask = () => {
        const name = nameField(t('Name'), set.find((p) => p.name)?.name || '', async (value) => { await api('POST', 'people/who/name', { ids: set.map((p) => p.id), name: value }); await showWho(mode, order); });
        naming.replaceChildren(name);
        name.focus();
      };
      const faces = set.flatMap((p, i) => [i ? svg('link') : null, h('div.cell', null,
        h('button.face', { title: p.name || t('Unnamed'), ariaLabel: p.name || t('Unnamed'), onclick: act(ask) }, h('span.ph', null, facePic(p.cover_face_id))),
        h('button.x', { title: t('Remove from link'), ariaLabel: t('Remove from link'), onclick: act(async () => { await api('POST', 'people/' + p.id + '/unlink', { others: others(p) }); await showWho(mode, order); }) }, svg('close', 16)))]);
      return h('div.linked', null, h('div.chain', null, faces), naming);
    });
  } else {
    const shown = mode === 'unknown' ? people.filter((p) => !p.name && !linked.has(p.id)) : people;
    content = shown.length ? [h('div.faces.who', null, shown.map(circle))] : [];
  }
  box(title, leaveOver, tools, content.length ? h('main', null, content) : h('div.center', null, h('p', null, t('No people identified'))));
}
// Groups of people: every change is saved at once. A server without them has none.
const peopleGroups = async () => (await api('GET', 'people-groups').catch(() => ({}))).items || [];
const setMember = (group, person, member) => api(member ? 'PUT' : 'DELETE', 'people-groups/' + group + '/people/' + person);
// A field that is saved with Enter (Done on a phone's keyboard), and when it is left.
function nameField(placeholder, value, save) {
  const input = field(placeholder, value);
  let saved = value;
  const done = act(async () => { const v = input.value.trim(); if (v && v !== saved) { saved = v; await save(v); } });
  input.onkeydown = (e) => { if (e.key === 'Enter') done(e); };
  input.onblur = done;
  return input;
}
const faceButton = (p, run) => h('button.face', { onclick: act(run) }, h('span.ph', null, facePic(p.cover_face_id)), h('span', null, p.name || t('Unnamed')));
// One group, as the page of a person: the name, the adding and removing of people and the deleting are under Edit.
async function showGroup(id, editing) {
  closeLayer();
  const group = (await peopleGroups()).find((g) => g.id === id);
  if (!group) return showPeople();
  const edit = !!(editing && group.mine);
  const name = field(t('Group name'), group.name);
  let saved = group.name, saving = null;
  const save = () => {
    const typed = name.value.trim();
    if (!typed || typed === saved) return saving;
    saved = typed;
    saving = api('POST', 'people-groups/' + id + '/name', { name: typed }).catch((e) => say(e.message));
    return saving;
  };
  name.onchange = save;
  const remove = () => dialog(t('Delete the group “{0}”? The people and photos stay.', group.name),
    iconBtn('delete', t('Delete group'), async () => { await api('DELETE', 'people-groups/' + id); await showPeople(); }), cancel());
  const faces = h('div.faces', null, group.people.map((p) => h('div.cell', null, faceButton({ ...p, name: p.name && p.name.trim().split(' ')[0] }, () => showPerson({ ...p, back: () => showGroup(id) })),
    edit ? h('button.x', { title: t('Remove from group'), ariaLabel: t('Remove from group'), onclick: act(async () => { await save(); await setMember(id, p.id, false); await showGroup(id, true); }) }, svg('close', 16)) : null)));
  const tools = group.mine ? [btn(t('Edit'), async () => { await save(); await showGroup(id, !edit); }, !edit)] : [];
  // The trash can and the word stand at opposite sides at the bottom, both in brown.
  const away = edit ? h('div.away', null, h('button', { title: t('Delete group'), ariaLabel: t('Delete group'), onclick: act(remove) }, svg('delete')), h('button', { onclick: act(remove) }, t('Delete'))) : null;
  box(group.name, showPeople, tools, h('main.group', null,
    group.mine ? null : h('p', null, t('From {0}', group.owner_name)),
    edit ? name : null,
    edit ? h('div.tools', null, btn(t('+ Add people'), async () => { await save(); await addToGroup(group); })) : null,
    faces, away));
}
async function addToGroup(group) {
  const people = ((await api('GET', 'people?limit=500&filter=named')).items || []);
  const chosen = new Set(group.people.map((p) => p.id));
  let order = Promise.resolve();
  const cells = people.map((p) => {
    const mark = h('i.pick' + (chosen.has(p.id) ? '.on' : ''), null, svg('check', 16));
    const button = faceButton(p, () => {
      const member = !chosen.has(p.id);
      if (member) chosen.add(p.id); else chosen.delete(p.id);
      mark.classList.toggle('on', member);
      order = order.then(() => setMember(group.id, p.id, member)).catch((e) => say(e.message));
    });
    button.append(mark);
    return button;
  });
  box(group.name, async () => { await order; await showGroup(group.id, true); }, [], h('main', null, h('div.faces', null, cells)));
}
async function showPersonGroups(person) {
  closeLayer();
  const mine = (await peopleGroups()).filter((g) => g.mine);
  const lines = mine.map((g) => {
    const member = g.people.some((p) => p.id === person.id);
    return row('', g.name, async () => { await setMember(g.id, person.id, !member); await showPersonGroups(person); }, member);
  });
  const name = nameField(t('+ New group'), '', async (value) => {
    const r = await api('POST', 'people-groups', { name: value });
    await setMember(r.id, person.id, true);
    await showPersonGroups(person);
  });
  box(person.name, () => showPerson(person), [], h('main', null, lines, name));
}
// Who else is in the photos of a person, and their places, albums and tags, each with the ids of its photos.
async function personChoicesOf(person) {
  return choicesOf(await api('GET', 'people/' + person.id + '/filters'));
}
function choicesOf(data) {
  return Object.fromEntries(KINDS.map((k) => [k, data[k].map((c) => ({ ...c, photos: new Set(c.in.map((i) => data.photos[i])) }))]));
}
// The page of the favorites: their grid with the filter of the page of a person (the owner, 2026-12-31).
async function showFavourites() {
  closeLayer();
  const [photos, choices] = await fetching((main) => box(t('Favourites'), leaveOver, [], main), 'squares', Promise.all([
    (async () => {
      const all = [];
      let cursor = '';
      do {
        const data = await api('GET', 'photos?favorite=true&limit=500' + (cursor ? '&cursor=' + encodeURIComponent(cursor) : ''));
        all.push(...data.items);
        cursor = data.next_cursor || '';
      } while (cursor);
      return all;
    })(),
    api('GET', 'favorites/filters').then(choicesOf),
  ]));
  photos.look = { view: 'actual', sort: 'captured', oldestFirst: false, showScreenshots: true, filter: 'all', media: '', team: '', person: null, personIds: null,
    choices, chosen: Object.fromEntries(KINDS.map((k) => [k, new Set()])), unfolded: new Set(), persons: 'Persons', noFavourites: true };
  showSet(t('Favourites'), photos, leaveOver);
}
async function showPerson(who, editing) {
  const person = { ...who };
  const [photos, choices] = await fetching((main) => box(person.name || t('Unnamed'), person.back || showPeople, [], main), 'squares',
    Promise.all([photosOf(person), editing ? null : personChoicesOf(person)]));
  const data = { items: photos };
  // Edit: the name, the faces and the two ways to check them. The name saves itself.
  const name = field(t('Name'), person.name);
  let saving = null;
  const save = () => {
    const typed = name.value.trim();
    if (!typed || typed === person.name) return saving;
    const before = person.name;
    person.name = typed;
    saving = api('POST', 'people/' + person.id + '/name', { name: typed }).then((r) => { person.id = r.person_id; }, (e) => { person.name = before; say(e.message); });
    return saving;
  };
  name.onchange = save;
  const again = async () => { closeLayer(); await showPerson(person, true); };
  // A tapped face is shown large: say that it is not this person, or leave it.
  const large = (id) => {
    const d = dialog('', h('div.stage', null, h('span.ph.card', null, facePic(id))),
      h('div.savebar', null, btn(t('Not a person'), async () => { await api('POST', 'faces/' + id + '/ignore'); await again(); }, true)),
      h('div.foot.pair', null, btn(t('Not {0}', person.name || t('Unnamed')), async () => { await api('POST', 'faces/' + id + '/unassign'); await again(); }), btn(t('Cancel'), closeLayer, true)));
    d.classList.add('big');
  };
  // The two ways to check who is in the person stand at the top, opposite the X.
  const checks = editing && person.name ? h('div.tools', null, round('group', t('Check faces'), () => showCheckGrid(person)), round('swap_horiz', t('Swipe faces'), () => showSwipe(person))) : null;
  const reset = h('button.plain', { onclick: act(() => dialog(t('Only the choices you made yourself are reset.'), btn(t('Reset'), async () => { await api('DELETE', 'people/' + person.id + '/choices'); closeLayer(); say(t('Saved')); await showPeople(); }), cancel())) }, t('Reset face-recognition for this person'));
  const lead = h('div.who.lead', null, h('span.ph', null, facePic(person.cover_face_id)));
  const tools = [person.name ? btn(t('Groups'), () => showPersonGroups(person), true) : null,
    btn(t('Edit'), async () => { await save(); await showPerson(person, !editing); }, !editing), checks];
  const title = person.name || t('Unnamed');
  if (!editing) {
    // It opens as the gallery does, and has the filter of the gallery (the owner, 2026-12-30).
    data.items.look = { view: 'actual', sort: 'captured', oldestFirst: false, showScreenshots: true, filter: 'all', media: '', team: '', person: null, personIds: null,
      choices, chosen: Object.fromEntries(KINDS.map((k) => [k, new Set()])), unfolded: new Set() };
    return showSet(title, data.items, person.back || showPeople, lead, ...tools, trainingButton(person.name ? person : undefined, () => showPerson(person)));
  }
  const f = await api('GET', 'people/' + person.id + '/faces?limit=500');
  state.tab = 'set'; redraw = () => {};
  const main = h('main', null, lead, name, person.name ? personDays(person, again) : null, h('h3.facehead', null, t('Recognised in...')),
    h('div.faces', null, f.items.map((face) => h('button.face', { onclick: act(() => large(face.id)) }, h('span.ph', null, facePic(face.id))))), reset);
  currentMain = main; currentList = data.items;
  box(title, person.back || showPeople, tools, main);
}
// The day a person was born, with the cross that sets the day of death, which then has a field of its own. Only under
// Edit (the owner, 2026-12-31). A tap on a field opens the calendar, which starts in the year 2000 when no day is set.
function personDays(person, saved) {
  const el = h('div.days');
  const draw = (days) => {
    const save = async (born, died) => {
      try { await api('PUT', 'people/' + person.id + '/dates', { born, died }); } catch (e) { return say(e.message); }
      // The faces from before the birth have left the person.
      if (born !== days.born && born) return saved();
      draw({ born, died });
    };
    const line = (value, label, icon, death, end) => h('div.dayline', null,
      h('div.field.day', null,
        h('button.pick', { ariaLabel: label, onclick: act(() => calendar(label, value, async (picked) => { await (death ? save(days.born, picked) : save(picked, days.died)); })) }, svg(icon), h('span', null, value ? (value.length === 4 ? value : day(value)) : label)),
        value ? h('button.clear', { title: t('Close'), ariaLabel: t('Close'), onclick: act(() => (death ? save(days.born, '') : save('', days.died))) }, svg('close')) : null),
      end);
    const cross = round('cross', t('Date of death'), () => calendar(t('Date of death'), days.died, (picked) => save(days.born, picked)), Boolean(days.died));
    el.replaceChildren(line(days.born, t('Birthday'), 'calendar_today', false, cross),
      days.died ? line(days.died, t('Date of death'), 'cross', true, h('span.room')) : '');
  };
  api('GET', 'people/' + person.id).then((p) => draw({ born: p.born || '', died: p.died || '' })).catch((e) => say(e.message));
  return el;
}
// A calendar in a box: the month and the year are chosen in the two lists, the day in the grid.
function calendar(title, value, save) {
  let yearOnly = value.length === 4;
  let picked = yearOnly ? '' : value || '';
  let [year, month = 1] = (value || '2000-01-01').split('-').map(Number);
  const two = (n) => String(n).padStart(2, '0');
  const months = h('select.field', { ariaLabel: t('Month'), onchange: () => { month = Number(months.value); draw(); } }, Array.from({ length: 12 }, (x, i) => h('option', { value: i + 1 }, monthName(i + 1))));
  const last = new Date().getFullYear();
  const years = h('select.field', { ariaLabel: t('Year'), onchange: () => { year = Number(years.value); draw(); } }, Array.from({ length: last - 1800 + 1 }, (x, i) => h('option', { value: last - i }, String(last - i))));
  const grid = h('div.calendar'), yearGrid = h('div.yeargrid'), lists = h('div.pair.calhead', null, months, years);
  const only = h('input', { type: 'checkbox', onchange: () => { yearOnly = only.checked; draw(); yearGrid.querySelector('.on')?.scrollIntoView({ block: 'center' }); } });
  only.checked = yearOnly;
  const ok = h('button.btn', { onclick: act(async () => { closeLayer(); await save(yearOnly ? String(year) : picked); }) }, t('Save'));
  const draw = () => {
    months.value = month; years.value = year;
    lists.hidden = grid.hidden = yearOnly; yearGrid.hidden = !yearOnly;
    if (yearOnly) {
      yearGrid.replaceChildren(...Array.from({ length: last - 1900 + 1 }, (x, i) => h('button' + (1900 + i === year ? '.on' : ''), { onclick: () => { year = 1900 + i; const at = yearGrid.scrollTop; draw(); yearGrid.scrollTop = at; } }, String(1900 + i))));
      ok.disabled = false;
      return;
    }
    const start = new Date(Date.UTC(year, month - 1, 1)).getUTCDay(), count = new Date(Date.UTC(year, month, 0)).getUTCDate();
    const cells = Array.from({ length: count }, (x, i) => {
      const iso = year + '-' + two(month) + '-' + two(i + 1);
      return h('button' + (iso === picked ? '.on' : ''), { onclick: () => { picked = iso; draw(); } }, String(i + 1));
    });
    cells[0].style.gridColumnStart = (start + 6) % 7 + 1;
    const letters = Array.from({ length: 7 }, (x, i) => h('span', null, new Date(Date.UTC(2024, 0, 1 + i)).toLocaleDateString(LOCALE, { weekday: 'narrow', timeZone: 'UTC' })));
    grid.replaceChildren(...letters, ...cells);
    ok.disabled = !picked;
  };
  draw();
  dialog(title, lists, grid, yearGrid, h('label', null, only, t('Only the year')), atEnd(ok));
  yearGrid.querySelector('.on')?.scrollIntoView({ block: 'center' });
}
// The three pages that recognise faces. Two of them ask about one person: the one given, or else the one chosen first.
// Each has the icons of the two others at the top (the owner, 2026-12-30).
const FACE_WAYS = [['face', 'Face training', (person, back) => showTraining(person, back)],
  ['group', 'Check faces', (person, back) => (person ? showCheckGrid(person, back) : chooseFaces('Check faces'))],
  ['swap_horiz', 'Swipe faces', (person, back) => (person ? showSwipe(person, back) : chooseFaces('Swipe faces'))]];
const otherWays = (now, person, back, before = async () => {}) => FACE_WAYS.filter(([, label]) => label !== now)
  .map(([icon, label, open]) => round(icon, t(label), async () => { await before(); await open(person, back); }));
async function chooseFaces(label) {
  closeLayer();
  const tools = () => otherWays(label);
  const people = await fetching((main) => box(t(label), leaveOver, tools(), main), 'faces', api('GET', 'people?limit=500&filter=named'));
  state.tab = 'people';
  const open = FACE_WAYS.find((way) => way[1] === label)[2];
  box(t(label), leaveOver, tools(), people.items.length
    ? h('main', null, h('div.faces', null, people.items.map((p) => faceButton(p, () => open(p, () => chooseFaces(label))))))
    : h('div.center', null, h('p', null, t('No people identified')), h('div', null, btn(t('Face training'), () => showTraining()))));
}
// The picture that the person is known by, and the question; at the right end Reset, an icon without a ring.
const checkHead = (person, reset) => h('div.who.ask', null, h('span.ph', null, facePic(person.cover_face_id)), h('span', null, t('Is this {0}?', person.name)),
  h('button.reset', { title: t('Reset'), ariaLabel: t('Reset'), onclick: act(reset) }, svg('restart_alt', 30)));
const checkFaces = async (person) => (await api('GET', 'people/' + person.id + '/check?limit=30')).face_ids;
const answerFace = (person, id, yes) => api('POST', 'faces/' + id + '/answer', { person_id: person.id, yes });
// The light of Swipe faces, as in the app (ui/SwipeGlow.kt): a thin red strip at the left and a green one at the right.
// While the face is dragged, the colour of the side that it leaves is pulled out by the finger, and the colour of the side
// that it is pushed to lies on half the picture and closes round it. Both follow the line of the finger.
const NO_RED = '#F44336', YES_GREEN = '#4CAF50';
function swipeGlow(main) {
  const layer = (over, inner) => {
    const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    s.setAttribute('class', over ? 'glow over' : 'glow');
    s.innerHTML = inner;
    return s;
  };
  const blur = (id, by) => '<filter id="glow' + id + '" x="-200" y="-200" width="4000" height="4000" filterUnits="userSpaceOnUse"><feGaussianBlur stdDeviation="' + by + '"/></filter>';
  const fade = (id, stops) => '<linearGradient id="glow' + id + '" gradientUnits="userSpaceOnUse">' + stops.map(([at, alpha]) => '<stop offset="' + at + '" stop-opacity="' + alpha + '"/>').join('') + '</linearGradient>';
  const behind = layer(false, '<defs>' + blur('Rest', 4) + blur('Wide', 14) + fade('Pull', [[0, 0.7], [0.4, 0.36], [1, 0.06]]) + '</defs>'
    + '<g opacity=".3" filter="url(#glowRest)"><path data-l="left" fill="' + NO_RED + '"/><path data-l="right" fill="' + YES_GREEN + '"/></g>'
    + '<g opacity=".35"><path data-l="pull" fill="url(#glowPull)" filter="url(#glowWide)"/></g>');
  const over = layer(true, '<defs>' + blur('Near', 11) + blur('Soft', 6) + blur('Line', 1.5) + fade('Side', [[0, 1], [0.3, 0.8], [1, 0.45]])
    + fade('Tint', [[0, 0.75], [0.4, 0.42], [0.75, 0.14], [1, 0]]) + fade('Band', [[0, 1], [0.45, 0.9], [0.75, 0.45], [1, 0]]) + fade('Edge', [[0, 1], [0.45, 0.9], [0.75, 0.4], [1, 0]]) + '</defs>'
    + '<g opacity=".35"><circle data-l="tint" fill="url(#glowTint)"/></g><g opacity=".35"><path data-l="near" fill="url(#glowSide)" filter="url(#glowNear)"/></g>'
    + '<g opacity=".35"><path data-l="band" fill="url(#glowBand)" filter="url(#glowSoft)"/><path data-l="edge" fill="url(#glowEdge)" filter="url(#glowLine)"/></g>');
  const part = (name) => (behind.querySelector('[data-l=' + name + ']') || over.querySelector('[data-l=' + name + ']'));
  const hold = (v, a, b) => Math.min(b, Math.max(a, v));
  // An area from the side of the page and in to where `out` says, from top to bottom.
  const side = (right, width, top, bottom, out) => {
    const x = (w) => (right ? width - w : w).toFixed(1);
    let d = 'M' + x(-20) + ' ' + top;
    for (let n = 0; n <= 64; n++) { const y = top + (bottom - top) * n / 64; d += 'L' + x(out(y)) + ' ' + y.toFixed(1); }
    return d + 'L' + x(-20) + ' ' + bottom + 'Z';
  };
  const place = (id, color, x1, y1, x2, y2) => {
    const g = main.querySelector('#glow' + id);
    for (const [k, v] of Object.entries({ x1, y1, x2, y2 })) g.setAttribute(k, v);
    for (const s of g.children) s.setAttribute('stop-color', color);
  };
  // How far the face is pushed, where it stands at rest ({x, y, r}), where the finger is and the slope of its line.
  const draw = (pull = 0, rest, finger, slope) => {
    const area = main.getBoundingClientRect(), width = main.clientWidth, height = main.clientHeight;
    const middle = innerHeight / 2 - area.top, half = height * 0.225;
    const bow = (y) => Math.max(0, Math.sin(Math.PI * ((y - middle) / half + 1) / 2));
    for (const right of [false, true]) part(right ? 'right' : 'left').setAttribute('d', side(right, width, middle - half, middle + half, (y) => 3 * bow(y) ** 0.5));
    const parts = ['pull', 'tint', 'near', 'band', 'edge'].map(part);
    if (Math.abs(pull) < 1) { for (const e of parts) e.style.opacity = 0; return; }
    const no = pull < 0, color = no ? NO_RED : YES_GREEN, scale = rest.r / 136.5, x = rest.x + pull, y = rest.y;
    const strength = Math.min(1, Math.abs(pull) / (68 * scale));
    const ahead = no ? finger.x : width - finger.x;
    const near = hold(finger.y + slope * ahead, y - 110 * scale, y + 110 * scale);
    const far = hold(finger.y - slope * (width - ahead), middle - half * 0.7, middle + half * 0.7);
    const turn = Math.atan2(near - y, 138 * scale), ux = (no ? -1 : 1) * Math.cos(turn), uy = Math.sin(turn);
    const grip = Math.PI * Math.min(1, Math.abs(pull) / (92 * scale)), edge = Math.max(0, no ? x : width - x) / Math.cos(turn);
    const along = (id, from, to) => place(id, color, x + from * ux, y + from * uy, x + to * ux, y + to * uy);
    const fromSide = (id, right, tone) => place(id, tone, right ? width : 0, 0, right ? width - 70 : 70, 0);
    for (const e of parts) e.style.opacity = strength;
    part('band').style.opacity = part('edge').style.opacity = 1;
    fromSide('Pull', no, no ? YES_GREEN : NO_RED);
    part('pull').setAttribute('d', side(no, width, middle - half, middle + half, (v) => strength * (4 * bow(v) ** 0.5 + 44 * Math.exp(-(((v - far) / 58) ** 2)) * bow(v) ** 0.1)));
    const tint = part('tint'), lit = Math.min(136 * scale, edge);
    for (const [k, v] of Object.entries({ cx: x, cy: y, r: rest.r })) tint.setAttribute(k, v);
    along('Tint', lit, lit - 176 * scale);
    fromSide('Side', !no, color);
    // Drawn to the circle as by a magnet: slowly at first, and in over the picture.
    const reach = strength * strength * (hold(rest.x - rest.r - Math.abs(pull), 0, 58.5) + 55);
    part('near').setAttribute('d', side(!no, width, y - 240, y + 240, (v) => reach * (0.75 * Math.exp(-(Math.abs((v - y) / 112) ** 3)) + 0.35 * Math.exp(-(((v - near) / 60) ** 2)) * Math.exp(-(((v - y) / 150) ** 4))) - 2));
    // The band round the circle thins out at its ends and slips in over the edge of the picture.
    const from = Math.atan2(uy, ux);
    for (const [name, id, thick] of [['band', 'Band', 14], ['edge', 'Edge', 5]]) {
      const point = (u, out) => {
        const v = Math.max(0, (Math.abs(u) - 0.3) / 0.7), z = (138 - 7 * v * v) * scale + out * thick / 2 * (1 - v * v), a = from + grip * u;
        return (x + z * Math.cos(a)).toFixed(1) + ' ' + (y + z * Math.sin(a)).toFixed(1);
      };
      const line = [];
      for (let n = -60; n <= 60; n++) line.push(point(n / 60, 1));
      for (let n = 60; n >= -60; n--) line.push(point(n / 60, -1));
      part(name).setAttribute('d', 'M' + line.join('L') + 'Z');
      along(id, Math.min(138 * scale, edge), 138 * scale * Math.cos(grip));
    }
  };
  return { behind, over, draw };
}
// The places of the answered faces, in the order that they are filled: they pile up like balls against the side of the
// screen, so no column is ever more than one higher than the next one (the owner, 2026-12-30).
const facePile = (rows) => [...Array(rows * 4).keys()].map((i) => ({ row: i >> 2, col: i % 4 })).sort((a, b) => a.row + a.col - b.row - b.col || b.col - a.col);
// One face at a time: swipe right for yes, left for no. Every swipe is sent at once. A tap on an answered face brings it up
// to be swiped again, while it stays where it is. Reset takes the answered faces off the screen and changes no answer.
async function showSwipe(person, back = () => showPerson(person)) {
  const tools = () => otherWays('Swipe faces', person, back);
  let queue = await fetching((main) => box(t('Swipe faces'), back, tools(), main), 'faces', checkFaces(person));
  const answered = new Set();
  let order = Promise.resolve();
  let tapped = null;
  // The swipes that can be taken back, the latest last.
  const swipes = [];
  const stage = h('div.stage');
  const pools = { no: [], yes: [] };
  const sides = { no: h('div.pool.no'), yes: h('div.pool.yes') };
  const holder = h('div.pools', null, sides.no, sides.yes);
  const drawPools = () => {
    // Four across. As many rows as there is room for under the large face, seven at most.
    const cell = (sides.no.clientWidth - 18) / 4, step = cell + 6;
    const face = Math.min(300, innerWidth * 0.7);
    const rows = Math.max(2, Math.min(7, Math.floor((main.clientHeight - 72 - 24 - face - 24 - 32 + 6) / step)));
    holder.style.height = 32 + rows * step - 6 + 'px';
    const places = facePile(rows);
    for (const side of ['no', 'yes']) {
      const shown = pools[side].slice(0, places.length).reverse();
      // The word stands over the faces just below it, the second column, and not over the outer one, which may be higher.
      const under = Math.max(Math.min(shown.length, 1), shown.filter((_, i) => places[i].col === 1).length);
      const word = h('b', null, t(side === 'no' ? 'No' : 'Yes'));
      word.style.bottom = (under ? under * step - 2 : 0) + 'px';
      sides[side].replaceChildren(word, ...shown.map((id, i) => {
        const chip = h('button.ph' + (id === tapped ? '.on' : ''), { title: t('Swipe again'), onclick: () => { tapped = id; draw(); } }, facePic(id));
        chip.style.cssText = 'width:' + cell + 'px;height:' + cell + 'px;bottom:' + places[i].row * step + 'px;' + (side === 'no' ? 'left:' : 'right:') + places[i].col * step + 'px';
        return chip;
      }));
    }
  };
  const draw = () => {
    drawPools();
    glow.draw();
    const id = tapped || queue[0];
    const back = swipes.length ? h('button.link.undo', { onclick: act(undo) }, t('Undo')) : '';
    if (!id) { stage.replaceChildren(h('p', null, t('Nothing is left to ask about.')), back); return; }
    const card = h('span.ph.card', null, facePic(id));
    stage.replaceChildren(card, back);
  };
  // The latest face comes up again, and what was answered about it is taken back on the server.
  const undo = () => {
    const last = swipes.pop();
    if (!last) return;
    for (const side of ['no', 'yes']) pools[side] = pools[side].filter((x) => x !== last.id);
    if (last.before) pools[last.before].unshift(last.id);
    if (last.fromQueue) {
      answered.delete(last.id);
      queue = [last.id, ...queue.filter((x) => x !== last.id)];
      tapped = null;
    } else tapped = last.id;
    order = order.then(() => api('DELETE', 'faces/' + last.id + '/answer?person_id=' + encodeURIComponent(person.id))).catch((e) => say(e.message));
    draw();
  };
  // The answers go one after another, so that the last one about a face is the one that stays.
  const answer = (yes) => {
    const again = tapped;
    const id = again || queue.shift();
    tapped = null;
    swipes.push({ id, before: ['no', 'yes'].find((side) => pools[side].includes(id)), fromQueue: !again });
    answered.add(id);
    for (const side of ['no', 'yes']) pools[side] = pools[side].filter((x) => x !== id);
    pools[yes ? 'yes' : 'no'].unshift(id);
    order = order.then(() => answerFace(person, id, yes)).catch((e) => say(e.message));
    if (!again && !queue.length) order = order.then(async () => { queue = queue.concat((await checkFaces(person)).filter((x) => !answered.has(x) && !queue.includes(x))); draw(); }).catch((e) => say(e.message));
    draw();
  };
  const main = h('main.check.swipe', null, checkHead(person, () => { pools.no = []; pools.yes = []; tapped = null; swipes.length = 0; draw(); }), stage, holder);
  const glow = swipeGlow(main);
  main.prepend(glow.behind);
  main.append(glow.over);
  // The whole field from under the question to the bottom is swiped, not only the face itself.
  let from = null, rest = null, card = null, dragging = false;
  const still = () => { from = null; dragging = false; if (card) card.style.transform = ''; glow.draw(); };
  main.onpointerdown = (e) => {
    card = stage.querySelector('.card');
    if (!card || e.target.closest('.undo') || e.clientY < stage.getBoundingClientRect().top) return;
    e.preventDefault();
    const c = card.getBoundingClientRect(), m = main.getBoundingClientRect();
    from = { x: e.clientX, y: e.clientY };
    rest = { x: c.left + c.width / 2 - m.left, y: c.top + c.height / 2 - m.top, r: c.width / 2 };
  };
  main.onpointermove = (e) => {
    if (!from) return;
    const moved = e.clientX - from.x, m = main.getBoundingClientRect();
    // A tap on an answered face stays a tap: the drag only takes the pointer once it has moved.
    if (!dragging) {
      if (Math.abs(moved) < 8) return;
      dragging = true;
      main.setPointerCapture(e.pointerId);
    }
    card.style.transform = 'translateX(' + moved + 'px) rotate(' + moved / 40 + 'deg)';
    glow.draw(moved, rest, { x: e.clientX - m.left, y: e.clientY - m.top }, Math.max(-1, Math.min(1, (e.clientY - from.y) / Math.max(24, Math.abs(moved)))));
  };
  main.onpointercancel = still;
  main.onpointerup = (e) => {
    const moved = from && dragging ? e.clientX - from.x : 0;
    still();
    if (card && Math.abs(moved) > card.offsetWidth / 4) answer(moved > 0);
  };
  box(t('Swipe faces'), back, tools(), main);
  draw();
  const resized = () => { if (main.isConnected) { drawPools(); glow.draw(); } else removeEventListener('resize', resized); };
  addEventListener('resize', resized);
}
// Many faces at once: the cross marks a face that is not the person. Next sends the marked ones as "no" and the others
// that have been on the screen as "yes", and fetches new ones; leaving sends only the "no". Reset takes the crosses away.
async function showCheckGrid(person, back = () => showPerson(person)) {
  const marked = new Set();
  const grid = h('div.faces');
  const onScreen = new Set();
  const watch = new IntersectionObserver((entries) => entries.forEach((e) => { if (e.isIntersecting) onScreen.add(e.target.dataset.id); }), { threshold: 0.5 });
  const confirm = async () => { for (const id of onScreen) if (!marked.has(id)) await answerFace(person, id, true); onScreen.clear(); watch.disconnect(); };
  const send = async () => { for (const id of marked) await answerFace(person, id, false); marked.clear(); };
  const load = async () => {
    const ids = await checkFaces(person);
    grid.replaceChildren(...(ids.length ? ids.map((id) => {
      const cell = h('div.cell', null, h('span.ph', null, facePic(id)));
      cell.append(h('button.x.big', { title: t('Not this person'), ariaLabel: t('Not this person'), onclick: () => {
        if (!marked.delete(id)) marked.add(id);
        cell.classList.toggle('gone', marked.has(id));
      } }, svg('close', 18)));
      cell.dataset.id = id;
      watch.observe(cell);
      return cell;
    }) : [h('p', null, t('Nothing is left to ask about.'))]));
    grid.parentElement?.scrollTo(0, 0);
  };
  const reset = () => { marked.clear(); for (const cell of grid.querySelectorAll('.gone')) cell.classList.remove('gone'); };
  const next = btn(t('Next'), async () => {
    next.disabled = true;
    try { await confirm(); await send(); await load(); } finally { next.disabled = false; }
  });
  const tools = () => otherWays('Check faces', person, back, send);
  await fetching((main) => box(t('Check faces'), back, tools(), main), 'faces', load());
  box(t('Check faces'), async () => { await send(); await back(); }, tools(),
    h('main', null, checkHead(person, reset), grid), h('div.nextbar', null, next));
}
async function showTraining(person, back) {
  closeLayer();
  // Kept from one question to the next; opened by itself, the page knows nobody.
  const tools = () => otherWays('Face training', person, back);
  const again = () => showTraining(person, back);
  const data = await fetching((main) => box(t('Face training'), back || leaveOver, tools(), main), 'faces', api('GET', 'people/training/next?limit=1'));
  state.tab = 'training';
  const item = data.items[0];
  const show = (content) => box(t('Face training'), back || leaveOver, tools(), content);
  if (!item) { show(h('div.center', null, h('p', null, t('Nothing is left to ask about.')))); return; }
  const { el: nameField, input: name } = nameSearch(t('Name'));
  // The field is emptied as soon as the name is sent.
  const save = async (value) => {
    if (!value) return;
    name.value = ''; name.dispatchEvent(new Event('input'));
    await api('POST', 'people/' + item.person_id + '/name', { name: value, faces: item.face_ids }); await again();
  };
  // While a name is typed, the known names that match it stand over the field instead of the suggestions.
  const known = h('div.people-list');
  known.style.cssText = 'display:none;flex:none;min-height:0;width:100%;max-width:420px';
  let people = [];
  const match = () => {
    const typed = name.value.trim();
    known.replaceChildren(...(typed ? people.filter((x) => holdsTyped(x.name, typed)).map((x) => h('button.person-row', { onclick: act(() => save(x.name)) }, h('span.ph', null, facePic(x.cover_face_id)), h('span.chip', null, x.name))) : []));
    known.style.display = known.childElementCount ? 'flex' : 'none';
    const sugs = nameField.parentElement?.querySelector('.sugs');
    if (sugs) sugs.style.display = typed ? 'none' : '';
  };
  name.oninput = match;
  name.onkeydown = (e) => { if (e.key === 'Enter') act(() => save(name.value.trim()))(); };
  // The face that is shown large (the one tapped among the small ones, else the leftmost) and the faces that get the name.
  const sample = h('div.sample');
  const photos = item.photo_ids || [];
  let shown = item.face_ids[0];
  const drawSample = () => {
    const at = item.face_ids.indexOf(shown);
    const photo = photos[at] || (at === 0 ? item.photo_id : '');
    const chosen = shown;
    sample.replaceChildren(
      // A tap on the large face opens the whole photo, to point at or draw around the right face.
      h('button.big', photo ? { title: t('Add person'), onclick: act(() => peopleOnPhoto({ id: photo, name: '' }, async (tag) => { if (tag.face_id !== chosen) await api('POST', 'faces/' + chosen + '/unassign'); await again(); })) } : {}, h('span.ph', null, facePic(chosen))),
      item.face_ids.length > 1 ? h('div.small', null, item.face_ids.map((id) => h('div.one' + (id === shown ? '.on' : ''), null,
        h('button.face', { onclick: () => { shown = id; drawSample(); } }, h('span.ph', null, facePic(id))),
        h('button.x', { title: t('Not the same person: take this face out'), ariaLabel: t('Not the same person: take this face out'), onclick: act(() => takeOut(id)) }, svg('close', 16))))) : '');
  };
  // No other face takes the place of one that is taken out: the name is given to what is left.
  const takeOut = async (id) => {
    await api('POST', 'faces/' + id + '/unassign');
    const at = item.face_ids.indexOf(id);
    item.face_ids.splice(at, 1);
    photos.splice(at, 1);
    if (!item.face_ids.length) { await again(); return; }
    if (at === 0) item.photo_id = photos[0] || '';
    if (id === shown) shown = item.face_ids[0];
    drawSample();
  };
  drawSample();
  show(h('div.center', null,
    sample,
    item.suggestions.length ? h('div.sugs', null, item.suggestions.map((s) => h('div.sug', null,
      h('button.who', { title: s.name, onclick: act(() => save(s.name)) }, h('span.ph', null, s.cover_face_id ? facePic(s.cover_face_id) : null), s.name.trim().split(' ')[0]),
      h('button.no', { title: t('Not {0}', s.name), ariaLabel: t('Not {0}', s.name), onclick: act(async () => { await api('POST', 'people/' + item.person_id + '/reject', { person_id: s.person_id, faces: item.face_ids }); await again(); }) }, h('span', null, svg('close')))))) : null,
    known,
    nameField,
    h('div.tools', null, saveBtn('face-name', () => save(name.value.trim())), btn(t('Skip'), async () => { await api('POST', 'people/' + item.person_id + '/skip', { faces: item.face_ids }); await again(); }, true),
      btn(t('Not a person'), async () => { await api('POST', 'people/' + item.person_id + '/not-a-person', { faces: item.face_ids }); await again(); }, true)),
    // Alone at the bottom, away from Skip: an underlined text, and a tap does it at once.
    h('div.end', null, h('button.ignore', { onclick: act(async () => { await api('POST', 'people/' + item.person_id + '/ignore', { faces: item.face_ids }); await again(); }) }, t('Ignore person forever')))));
  people = (await api('GET', 'people?filter=names')).items;
  match();
}

// ---- albums ----
const monthName = (month) => cap(new Date(Date.UTC(2000, month - 1, 1)).toLocaleDateString(LOCALE, { month: 'long', timeZone: 'UTC' }));
// The month of a folder "01" to "12" that lies in a year or right in the attached folder, as in the app.
const albumMonth = (a) => /^(0[1-9]|1[0-2])$/.test(a.name) && /^\d\d$|(^|\/)\d{4}\/\d\d$/.test(a.path || a.name) ? Number(a.name) : 0;
const albumTitle = (a) => albumMonth(a) ? monthName(albumMonth(a)) : a.name;
// What a folder is called where only its path is known, and the path with that as its last part.
const folderTitle = (path) => albumTitle({ name: path.split('/').pop(), path });
const folderTitlePath = (path) => path.replace(/[^/]*$/, () => folderTitle(path));
const albumOrder = (a) => albumMonth(a) ? a.name : a.name.toLowerCase();
let albumSort = { by: 'created', up: false };
let albumKind = ''; // what the search of Albums lists: albums, or people, places or tags
async function showAlbums() {
  closeLayer();
  const data = await fetching((main) => frame(main), 'albums', api('GET', 'albums'));
  await loadTeam();
  const list = data.items || data;
  state.tab = 'albums';
  albumsShown = list;
  const cards = h('div.albums', null, albumCards(list, ''));
  if (!list.length) cards.append(h('p', null, t('There are no albums yet.')));
  const shared = team.albums.length ? [sectionHead(t('Shared albums')), h('div.albums', null, team.albums.map(teamCard)), h('div.head.bare', null, h('b', null, t('Albums')))] : [];
  const add = () => plusMenu(uploadRow(), row('folder', t('New album'), () => newAlbum(async (folder, name) => { await api('POST', 'albums', { folder_id: folder, name }); closeLayer(); await showAlbums(); })));
  frame(rowBar(plus(t('Add'), add),
    round('filter_list', t('Filter'), () => albumFilterBox(list), !!albumKind)), h('main', null, shared, cards));
}
function albumCards(list, q) {
  const made = (a) => String(a.created || a.day || '');
  const sorted = [...list].sort((a, b) => (albumSort.up ? 1 : -1) * (albumSort.by === 'name' ? albumOrder(a).localeCompare(albumOrder(b)) : made(a).localeCompare(made(b))));
  return sorted.filter((a) => albumTitle(a).toLowerCase().includes(q)).map((a) => h('button.album', { onclick: act(() => { closeLayer(); return showAlbum(a); }) },
    h('span.ph.blank', null, a.covers && a.covers.length ? lazy(thumb(a.covers[0])) : null), h('div', null, albumTitle(a)), h('small', null, photoCount(a.count))));
}
// Albums are searched in a box: the close cross at the top left, the field with the filter, and what is found.
async function albumSearchBox(list) {
  const { el, input } = searchField(t({ people: 'Search people', places: 'Search places', tags: 'Search tags' }[albumKind] || 'Search albums'), (close) => albumFilterRows(list, close), !!albumKind);
  const results = h('div');
  const box = drop(h('div.tools.find', null, el), results);
  hangUnder('Search');
  input.focus();
  const open = async (title, query) => { closeLayer(); const data = await api('GET', 'photos?limit=500&' + query); showSet(title, data.items, showAlbums); };
  const chip = (text, run) => h('button.chip', { onclick: act(run) }, text);
  let found = [];
  if (albumKind === 'people') found = ((await api('GET', 'people?limit=500')).items || []).filter((p) => p.name).map((p) => [p.name, () => showPerson(p)]);
  if (albumKind === 'places') found = ((await allPlaces()).countries || []).flatMap((c) => [[c.name, () => open(c.name, 'country=' + c.code)], ...(c.places || []).map((p) => [p.name, () => open(p.name, 'country=' + c.code + '&place=' + encodeURIComponent(p.name))])]);
  if (albumKind === 'tags') found = (await api('GET', 'tags')).map((t) => [t.name, () => open(t.name, 'tag=' + encodeURIComponent(t.name))]);
  const draw = () => {
    const q = input.value.trim().toLowerCase();
    if (!albumKind || albumKind === 'albums') { results.className = 'albums'; results.replaceChildren(...albumCards(list, q)); }
    else { results.className = 'chips'; results.replaceChildren(...found.filter((f) => f[0].toLowerCase().includes(q)).map((f) => chip(f[0], f[1]))); }
    if (!results.childElementCount) results.append(h('p', null, t('Nothing found.')));
  };
  input.oninput = draw;
  if (box.isConnected) draw();
}
// What is searched among, and at the bottom, on its own, how the albums are ordered. A tap on the chosen kind takes it away.
function albumFilterBox(list) {
  const kind = (icon, label, value) => filterRow(icon, label, () => {
    albumKind = albumKind === value ? '' : value;
    closeLayer();
    return showAlbums().then(() => (albumKind ? albumSearchBox(list) : null));
  }, albumKind === value);
  const sort = (label, by) => arrowRow(label, albumSort.by === by ? albumSort.up : undefined, () => { albumSort = chose(albumSort, by); closeLayer(); return showAlbums(); });
  menu(personChoices(null, async (p) => { closeLayer(); if (p) showSet(p.name, await photosOf(p), showAlbums); }), kind('location_on', t('Places'), 'places'), kind('folder', t('Albums'), 'albums'), kind('sell', t('Tags'), 'tags'),
    h('hr'), sort(t('Date created'), 'created'), sort(t('Name'), 'name'));
  layer.lastChild.classList.add('sorts');
}
// The filter inside the albums' search field.
function albumFilterRows(list, close) {
  const kind = (icon, label, value) => pickRow(icon, t(label), albumKind === value, () => { albumKind = albumKind === value ? '' : value; close(); closeLayer(); return albumSearchBox(list); });
  return [personChoices(null, async (p) => { close(); closeLayer(); if (p) showSet(p.name, await photosOf(p), showAlbums); }),
    kind('location_on', 'Places', 'places'), kind('folder', 'Albums', 'albums'), kind('sell', 'Tags', 'tags')];
}
async function showAlbum(a) {
  closeLayer();
  const data = await fetching((main) => frame(main), 'squares', api('GET', 'photos?limit=500&folder_id=' + a.folder_id + '&album=' + encodeURIComponent(a.path)));
  freshLook();
  albumLook.of = '';
  data.items.look = albumLook;
  showSet(albumTitle(a), data.items, showAlbums,
    round('add', t('Add'), () => albumAddMenu(a, data.items)));
  takesDrops(currentMain, () => a);
  if (a.writable && !data.items.length) deleteAlbumButton(a);
}
// Only an album with nothing in it, no folder either, can be deleted.
async function deleteAlbumButton(a) {
  const main = currentMain;
  const all = await api('GET', 'albums');
  if ((all.items || all).some((x) => x.folder_id === a.folder_id && x.path.startsWith(a.path + '/'))) return;
  main.append(h('button.delalbum', { onclick: act(async () => {
    await api('POST', 'albums/delete', { folder_id: a.folder_id, path: a.path });
    await showAlbums();
  }) }, h('span', null, t('Delete album')), svg('delete_filled')));
}

// The plus of an open album: Upload, when it may be written to, and Share of the marked photos, or else the whole album.
function albumAddMenu(a, items) {
  const line = (label, run) => row('', label, () => { closeLayer(); return run(); });
  plusMenu(
    a.writable ? uploadRow(a) : null,
    line(t('Share'), () => {
      if (!items.length) throw new Error(t('There are no photos in this album.'));
      shareBox(state.marked.size ? [...state.marked] : items.map((p) => p.id), state.marked.size ? null : a);
    }));
}

// ---- upload ----
function pickUpload(album) {
  const input = h('input', { type: 'file', multiple: true, accept: 'image/*,video/*' });
  input.onchange = act(() => upload([...input.files], album));
  input.click();
}
// Files and whole folders are dropped anywhere on the page. They go where the view on top would upload them.
let drops = [];
function takesDrops(main, album) { drops = [...drops.filter((d) => d.main.isConnected), { main, album }]; }
let dropMark = null;
const dropTarget = () => drops.filter((d) => d.main.isConnected).pop();
const unmarkDrop = () => { dropMark?.remove(); dropMark = null; };
addEventListener('dragover', (e) => {
  if (!e.dataTransfer.types.includes('Files')) return;
  // A file that is dropped where nothing takes it is not opened by the browser either.
  e.preventDefault();
  if (dropTarget() && !dropMark) { dropMark = h('div.dropping.over'); document.body.append(dropMark); }
});
addEventListener('dragleave', (e) => { if (!e.relatedTarget) unmarkDrop(); });
addEventListener('drop', act(async (e) => {
  if (!e.dataTransfer.types.includes('Files')) return;
  e.preventDefault();
  unmarkDrop();
  const target = dropTarget();
  if (!target) return;
  const files = await droppedFiles(e.dataTransfer);
  if (files.length) await upload(files, target.album());
}));
const MEDIA = /\.(jpe?g|png|gif|webp|bmp|tiff?|heic|heif|dng|raw|cr2|cr3|nef|arw|orf|rw2|mp4|mov|m4v|avi|mkv|webm|3gp|mts|m2ts)$/i;
// The dropped files. A folder is read with all below it, and each file keeps the folders it lay in, which become albums.
async function droppedFiles(data) {
  // The entries must be taken before the first wait; the list is emptied after it.
  const dropped = [...data.items].filter((i) => i.kind === 'file').map((i) => ({ entry: i.webkitGetAsEntry?.(), file: i.getAsFile() }));
  const found = [];
  const walk = async (entry, into) => {
    if (entry.isFile) {
      const file = await new Promise((done, fail) => entry.file(done, fail));
      // Only photos and videos are taken out of a folder.
      if (MEDIA.test(file.name)) found.push({ file, into });
      return;
    }
    const reader = entry.createReader(), below = into ? into + '/' + entry.name : entry.name;
    // A folder is handed out a part at a time, until nothing is left.
    for (;;) {
      const part = await new Promise((done, fail) => reader.readEntries(done, fail));
      if (!part.length) return;
      for (const one of part) if (!one.name.startsWith('.')) await walk(one, below);
    }
  };
  for (const { entry, file } of dropped) {
    if (entry?.isDirectory) await walk(entry, '');
    else if (file) found.push({ file, into: '' });
  }
  return found;
}
const SHOT_PREFIX = 'Screenshot - ';
// What can stand in the name of a file; it does not begin with a space or a dot.
const cleanPrefix = (text) => text.replace(/[\u0000-\u001f\u007f/\\:*?"<>|]/g, '').replace(/^[\s.]+/, '').slice(0, 64);
// The text that goes before the names of screenshots: the user's own, and none when the field is empty.
const shotPrefix = (settings) => cleanPrefix(settings.screenshotText ?? SHOT_PREFIX);
// Gives the screenshots that are on the server already the prefix; the server keeps the ending of the file.
async function renameScreenshots() {
  const prefix = shotPrefix(store.get('upload', {}));
  if (!prefix) return;
  await loadPhotos();
  // A text that was used before is taken away, so that there are never two.
  const used = [SHOT_PREFIX, ...(store.get('upload', {}).usedTexts || [])].sort((a, b) => b.length - a.length);
  const items = lib.photos.filter((p) => p.screenshot && !p.name.startsWith(prefix))
    .map((p) => ({ photo_id: p.id, name: prefix + p.name.replace(/\.[^.]*$/, '').slice(used.find((x) => p.name.startsWith(x))?.length || 0) }));
  let renamed = 0;
  for (let i = 0; i < items.length; i += 100) renamed += (await api('POST', 'photos/rename', { items: items.slice(i, i + 100) })).renamed || 0;
  say(t('Screenshots renamed: {0}', renamed));
  await loadPhotos();
}
const uploadFolder = (settings, folders) => (folders.find((f) => f.id === settings.folder) || ownFolder(folders) || folders[0])?.id;
// Moves the screenshots that lie directly in the folder of the upload into the folder of their own.
async function moveScreenshots() {
  await loadPhotos();
  const settings = store.get('upload', {});
  const folder = uploadFolder(settings, lib.folders.filter((f) => f.rights.upload));
  if (!folder) throw new Error(t('You may not upload to any folder yet.'));
  const path = [folder === settings.folder ? settings.path || '' : '', settings.screenshotFolder || 'Screenshots'].filter(Boolean).join('/');
  const ids = lib.photos.filter((p) => p.screenshot && p.folder_id === folder).map((p) => p.id);
  let moved = 0;
  for (let i = 0; i < ids.length; i += 500) moved += Object.keys((await api('POST', 'albums/move', { folder_id: folder, path, create: true, unsorted_only: true, photo_ids: ids.slice(i, i + 500) })).ids || {}).length;
  say(t('Screenshots moved: {0}', moved));
  await loadPhotos();
}
// Each of the files is a File, or { file, into } with the folders it was dropped in.
async function upload(files, album) {
  const settings = store.get('upload', {});
  const folders = lib.folders.filter((f) => f.rights.upload);
  const folder = album ? album.folder_id : uploadFolder(settings, folders);
  const prefix = settings.screenshotPrefix ? shotPrefix(settings) : '';
  if (!folder) throw new Error(t('You may not upload to any folder yet.'));
  let ok = 0, failed = 0;
  for (const [i, one] of files.entries()) {
    const file = one.file || one;
    say(t('Uploading, left: {0}', files.length - i));
    const taken = new Date(file.lastModified);
    const shot = /screenshot|screen shot/i.test(file.name);
    // The chosen folder may lie deep below the attached one; screenshots go to their own folder below it.
    const chosen = folder === settings.folder ? settings.path || '' : '';
    const base = album ? album.path : settings.screenshots && shot && !one.into ? [chosen, settings.screenshotFolder || 'Screenshots'].filter(Boolean).join('/') : chosen;
    const into = [base, one.into].filter(Boolean).join('/');
    let name = settings.dateInName && !/\d{4}[-,]\d\d[-,]\d\d|\d\d-\d\d-\d{4}/.test(file.name) ? datedName(settings.nameFormat, taken.toISOString(), file.name, dateStyle(settings)) : file.name;
    if (shot && prefix && !name.startsWith(prefix)) name = prefix + name;
    let body = file;
    if (settings.convertHeic && isHeic(file)) {
      // One that cannot be converted is sent as it is.
      try {
        body = await withExif(file, await makeJpg({}, file, Infinity));
        name = name.replace(/\.hei[cf]$/i, '.jpg');
      } catch (e) { body = file; }
    }
    const query = new URLSearchParams({ name, taken_at: taken.toISOString().slice(0, 19) + 'Z', on_conflict: 'keep_both' });
    if (into) query.set('album', into);
    try { await request('PUT', 'folders/' + folder + '/files?' + query, body, true); ok++; } catch (e) { if (e instanceof LoggedOut) return; failed++; }
  }
  say(failed ? t('Uploaded: {0}, failed: {1}', ok, failed) : t('Uploaded: {0}', ok));
  loadPhotos();
  if (album) await showAlbum(album);
  await tellStorage();
}

// ---- shared albums ----
// The albums of the user's DSM groups. They stand on top under Albums.
let team = { albums: [], auto: { enabled: false, destinations: {} } };
const loadTeam = async () => { team = await api('GET', 'team').catch(() => team); return team; };
// "Photos: 12" with the number semi-bold (the owner, 2027-01-02).
const photoCount = (n) => { const [before, after] = t('Photos: {0}', '\u0001').split('\u0001'); return [before, h('b.num', null, String(n)), after]; };
const sectionHead = (text) => h('div.head', null, h('hr'), h('b', null, text), h('hr'));
const teamCard = (a) => h('button.album', { onclick: act(() => showTeam(a.group, '')) },
  h('span.ph.blank', null, a.covers.length ? lazy(thumb(a.covers[0])) : null), h('div', null, a.name), h('small', null, photoCount(a.count)));
const inFolder = (where, wanted) => where === wanted || where.startsWith(wanted + '/');
// The folders right below a folder of a shared album.
const foldersIn = (a, sub) => a.folders.filter((f) => (sub ? f.path.startsWith(sub + '/') : true) && !f.path.slice(sub ? sub.length + 1 : 0).includes('/'));
async function showTeam(group, sub) {
  closeLayer();
  const a = (await loadTeam()).albums.find((x) => x.group === group);
  if (!a) return showAlbums();
  const query = 'photos?limit=500&folder_id=' + a.folder_id + (sub ? '&album=' + encodeURIComponent(sub) : '');
  const items = (await api('GET', query)).items;
  if (albumLook.of !== group + '/' + sub) { freshLook(); albumLook.of = group + '/' + sub; }
  items.look = openLook = albumLook;
  const title = sub ? folderTitle(sub) : a.name;
  const back = sub ? () => showTeam(group, sub.split('/').slice(0, -1).join('/')) : showAlbums;
  const tools = [
    a.can_mkdir || (a.can_invite && !sub) ? round('add', t('Add'), () => teamAddMenu(a, sub)) : null,
  ].filter(Boolean);
  // Edit stands at the top, right beside the circle with the initials (the owner, 2027-01-02).
  const edit = sub ? null : btn(t('Edit'), () => renameFolder({ id: a.folder_id, name: a.name }, () => showTeam(a.group, '')), true);
  const main = h('main');
  currentMain = main; currentList = items; state.tab = 'set';
  redraw = act(() => showTeam(group, sub));
  const list = lookedAt(items);
  currentList = list;
  frame(titleBar(title, () => { state.marked.clear(); redraw = () => refresh(); return back(); }, ...tools, lookButton(), edit), main);
  sizedFor(group + '/' + sub + '/' + albumLook.view);
  const folders = foldersIn(a, sub);
  if (folders.length) main.append(h('div.chips', null, folders.map((f) => h('button.chip', { onclick: act(() => showTeam(group, f.path)) }, folderTitle(f.path)))));
  if (list.length) { const photos = h('div'); main.append(photos); grid(photos, list, albumLook.view); } else if (!folders.length) main.append(h('p', null, t('Nothing here yet')));
}
// The plus of a shared album. Somebody is invited to see all of it, so that stands only at its top.
function teamAddMenu(a, sub) {
  plusMenu(a.can_mkdir ? uploadRow({ folder_id: a.folder_id, path: sub }) : null, a.can_mkdir ? row('folder', t('New album'), () => newTeamFolder(a, sub)) : null,
    a.can_invite && !sub ? row('person', t('Invite'), () => teamInviteBox(a)) : null);
}
// Invites persons outside the group to see the album. The administrator sees them in the window for permissions.
async function teamInviteBox(a) {
  const people = await api('GET', 'team/people?group=' + encodeURIComponent(a.group));
  if (!people.length) { dialog(t('Invite') + ' · ' + a.name, h('span', null, t('There is nobody to invite.'))); return; }
  const chosen = new Set();
  let hours = 0;
  const send = async () => {
    await api('POST', 'shares', { kind: 'users', folder_id: a.folder_id, user_ids: [...chosen], expires_in_hours: hours });
    closeLayer();
    say(t('Invited'));
  };
  // The same line as in Settings: the box, 12, and the text.
  const line = (label, on, pick) => { const l = check(label, on); l.box.onchange = () => { pick(); draw(); }; return l; };
  const draw = () => {
    const top = layer.lastChild?.scrollTop || 0;
    const box = dialog(t('Invite') + ' · ' + a.name, h('small', null, t('Can only view')),
      ...people.map((name) => line(name, chosen.has(name), () => { if (!chosen.delete(name)) chosen.add(name); })),
      h('hr'), h('small', null, t('Expires after')),
      ...LIFETIMES.map(([v, label]) => line(t(label), hours === v, () => { hours = v; })),
      chosen.size ? primary(btn(t('Invite'), send)) : null);
    box.classList.add('big');
    box.scrollTop = top;
  };
  draw();
}
function newTeamFolder(a, sub) {
  const name = field(t('Name'));
  dialog(t('New album'), name, atEnd(saveBtn('team-folder', async () => {
    if (!name.value.trim()) return;
    await api('POST', 'team/folders', { group: a.group, path: [sub, name.value.trim()].filter(Boolean).join('/') });
    closeLayer();
    await showTeam(a.group, sub);
  })));
}
// Only the user's own folder gets the name itself; any other name is only what the user sees.
function renameFolder(f, after) {
  const name = field(t('Name'), f.name);
  dialog(t('Rename'), name, f.own ? '' : h('p.inset', null, t('Only you see this name.')), atEnd(saveBtn('rename', async () => {
    if (!name.value.trim()) return;
    await api('PUT', 'folders/' + f.id + '/name', { name: name.value.trim() });
    lib.folders = await api('GET', 'folders');
    closeLayer();
    await after();
  })));
}
// Sharing to a shared album: a new folder, or into one that is there. source is { photo_ids } or a whole album.
async function teamShareBox(source, name) {
  const albums = (await loadTeam()).albums.filter((a) => a.can_upload !== false);
  if (!albums.length) { dialog(t('You have no shared album.'), btn(t('OK'), closeLayer)); return; }
  const select = (options) => h('select.field', null, options.map(([value, label]) => h('option', { value }, label)));
  const where = select(albums.map((a) => [a.group, a.name]));
  const chosen = () => albums.find((a) => a.group === where.value);
  const send = async (path, create) => {
    const r = await api('POST', 'team/share', { group: where.value, path, create, ...source });
    closeLayer();
    state.marked.clear(); redraw(); loadPhotos();
    say((r.failed || []).length ? t('{0} changed, {1} could not be.', r.changed, r.failed.length) : t('Shared'));
  };
  const merge = () => {
    const folder = select([['', chosen().name], ...chosen().folders.map((f) => [f.path, folderTitlePath(f.path)])]);
    dialog(t('Merge into existing folder'), folder, atEnd(btn(t('Share'), () => send(folder.value, false)), cancel()));
  };
  const fresh = () => {
    const folder = field(t('Name of the folder'), name || '');
    dialog(t('Create new folder'), folder, atEnd(btn(t('Share'), () => { if (folder.value.trim()) return send(folder.value.trim(), true); }), cancel()));
  };
  const create = btn(t('Create new folder'), fresh);
  const allow = () => { create.hidden = !chosen().can_mkdir; };
  where.onchange = allow; allow();
  dialog(t('Shared album'), where, create, btn(t('Merge into existing folder'), merge, true), cancel());
}
const takeBack = (ids) => dialog(t('Take back the sharing?'), h('span', null, t('The copies are removed from the shared albums. Your own photos stay.')),
  atEnd(btn(t('Take back'), async () => { await bulk('team/revoke', { photo_ids: ids }); await loadPhotos(); }), cancel()));
// New photos are shared by themselves: one folder for each group, off to begin with.
function sharingControls() {
  const group = h('div.group');
  act(async () => {
    await loadTeam();
    const albums = team.albums.filter((a) => a.can_upload !== false);
    const on = check(t('Share new photos to shared albums automatically'), team.auto.enabled);
    const picks = albums.map((a) => ({ group: a.group, select: choices([['', t('Off')], ['.', a.name], ...a.folders.map((f) => [f.path, folderTitlePath(f.path)])], team.auto.destinations[a.group] || ''), name: a.name }));
    const list = h('div.group', { hidden: !team.auto.enabled }, picks.map((p) => titled(t('Where in "{0}" should the photos go?', p.name), p.select)));
    const save = act(async () => {
      list.hidden = !on.box.checked;
      const destinations = {};
      for (const p of picks) if (p.select.value) destinations[p.group] = p.select.value;
      team.auto = await api('PUT', 'team/auto', { enabled: on.box.checked, destinations });
    });
    on.box.onchange = save;
    picks.forEach((p) => { p.select.onchange = save; });
    group.append(on, list, words(t('You can always take a shared photo back.')));
  })();
  return group;
}

// ---- sharing ----
// The button that does it stands at the bottom right of the box.
const primary = (button) => h('div.foot', null, button);
const LIFETIMES = [[0, 'Never'], [1, '1 hour'], [24, '1 day'], [168, '7 days'], [720, '30 days'], [8760, '1 year']];
function shareBox(ids, album) {
  let kind = 'group', hours = 0, group = '', files = null;
  // The phone's own share dialog; a browser without one does not offer the choice.
  const canSend = !!(navigator.canShare && navigator.canShare({ files: [new File([''], 'a.jpg', { type: 'image/jpeg' })] }));
  const password = field(t('Password (optional, at least 6 characters)'), '', 'password'); password.autocomplete = 'new-password';
  const download = check(t('Allow download'), true);
  const once = check(t('One-time download'), false);
  const invited = field(t('Who is it for? (name, email or phone)'));
  const draw = () => {
    // One ticked row for each choice, as in the other boxes; the groups stand in under their choice.
    const choose = (value, label) => row('', label, () => { kind = value; draw(); }, kind === value);
    const kinds = [choose('group', t('Share with group')),
      kind === 'group' ? h('div.under', null, (me.groups || []).map((g) => row('', g, () => { group = group === g ? '' : g; draw(); }, group === g))) : null,
      canSend ? choose('others', t('Share with others')) : null, choose('link', t('Share link')),
      row('', t('Shared album'), () => teamShareBox(album ? { source_folder_id: album.folder_id, source_album: album.path } : { photo_ids: ids.slice(0, 500) }, album ? albumTitle(album) : ''))];
    const times = LIFETIMES.map(([v, label]) => row('', t(label), () => { hours = v; draw(); }, hours === v));
    const names = (input) => input.value.split(',').map((s) => s.trim()).filter(Boolean);
    const create = async () => {
      const body = { kind, photo_ids: ids.slice(0, 1000), expires_in_hours: hours };
      if (kind === 'group') body.group = group;
      if (kind === 'link') Object.assign(body, { password: password.value, allow_download: download.box.checked, one_time_download: once.box.checked, recipients: names(invited) });
      const share = await api('POST', 'shares', body);
      state.marked.clear(); redraw();
      if (!share.url) { closeLayer(); say(t('Shared')); return; }
      const link = field(t('Link'), new URL(share.url, location.origin).href);
      dialog(t('Copy the link now. It is not shown again.'), link, btn(t('Copy link'), async () => { await navigator.clipboard.writeText(link.value); say(t('Copied')); }), btn(t('OK'), closeLayer, true)).classList.add('big');
    };
    // The files are fetched first: the browser opens its share dialog only right after a press.
    const fetchFiles = async () => {
      const got = [];
      for (const [i, id] of ids.entries()) {
        say(t('Fetching photos, left: {0}', ids.length - i));
        const blob = await (await request('GET', 'photos/' + encodeURIComponent(id) + '/original')).blob();
        const photo = lib.photos.find((p) => p.id === id);
        got.push(new File([blob], (photo && photo.name) || id + '.jpg', { type: blob.type }));
      }
      say('');
      files = got;
      draw();
    };
    const send = async () => {
      try { await navigator.share({ files }); } catch (e) { if (e.name !== 'AbortError') throw new Error(t('The photos could not be shared.')); return; }
      state.marked.clear(); redraw(); closeLayer();
    };
    const heading = [t('Share · {0} selected', ids.length), h('small', null, t('Share with')), ...kinds.filter(Boolean)];
    // As large as the other large boxes.
    if (kind === 'others') { dialog(...heading, files ? primary(iconBtn('share', t('Share'), send)) : primary(btn(t('Fetch photos'), fetchFiles))).classList.add('big'); return; }
    dialog(...heading, ...(kind === 'link' ? [h('hr'), password, download, once, invited] : []), h('hr'), h('small', null, t('Expires after')), ...times,
      kind === 'group' && !group ? null : primary(iconBtn('share', t('Share'), create))).classList.add('big');
  };
  draw();
}
async function showShares(scope) {
  closeLayer();
  const list = await api('GET', 'shares?scope=' + (scope === 'mine' ? 'mine' : 'with_me'));
  state.tab = 'delte';
  const change = (s) => {
    const days = h('select.field', null, [['', 'Expires after'], [0, 'Never'], [1, '1 hour'], [24, '1 day'], [168, '7 days'], [720, '30 days'], [8760, '1 year']].map(([v, label]) => h('option', { value: v }, t(label))));
    const password = field(t('New password'), '', 'password');
    const patch = async (body) => { await api('PATCH', 'shares/' + s.id, body); closeLayer(); await showShares(scope); };
    dialog(s.title || t('Change'), days, s.kind === 'link' ? password : null,
      saveBtn('share-link', () => patch({ ...(days.value !== '' ? { expires_in_hours: Number(days.value) } : {}), ...(password.value ? { password: password.value } : {}) })),
      s.password_protected ? btn(t('Remove password'), () => patch({ password: '' }), true) : null, cancel());
  };
  const open = async (s) => {
    const data = await api('GET', 'shares/' + s.id + '/photos?limit=500');
    showShared(s, data.items, scope);
  };
  const card = (s) => {
    const live = s.state === 'live';
    const facts = [t({ link: 'Link', users: 'People', group: 'Group' }[s.kind]), t('Photos: {0}', s.item_count), live ? (s.expires_at.startsWith('9999') ? t('Never expires') : t('Expires {0}', day(s.expires_at))) : t('Stopped'), s.downloads ? t('Downloads: {0}', s.downloads) : null, s.password_protected ? t('Password protected') : null, s.mine ? null : t('From {0}', s.owner.name)].filter(Boolean).join(' · ');
    const remove = act(async () => { await api('DELETE', 'shares/' + s.id); await showShares(scope); });
    return h('div.card.share', null, h('div', null, h('strong', null, s.title || (s.recipients || []).concat(s.user_ids || [], s.groups || []).join(', ') || t('Link')), h('br'), h('small', null, facts)),
      h('div.tools', null, live ? btn(t('Photos'), () => open(s), true) : null, s.mine && live ? btn(t('Change'), () => change(s), true) : null, s.mine ? h('button.btn', { onclick: remove }, t(live ? 'Stop sharing' : 'Remove')) : null));
  };
  const seg = h('div.seg', null, h('button' + (scope === 'mine' ? '.on' : ''), { onclick: act(() => showShares('mine')) }, t('By me')), h('button' + (scope === 'mine' ? '' : '.on'), { onclick: act(() => showShares('with')) }, t('With me')));
  frame(rowBar(seg), h('main', null, list.length ? list.map(card) : h('p', null, t('Nothing is shared.'))));
}
// Photos of a share have their own addresses: the user may have no right to the folder.
function showShared(share, items, scope) {
  const src = (p, what) => 'shares/' + share.id + '/photos/' + p.id + '/' + what;
  state.tab = 'delte';
  box(share.title || t('Shared items'), leaveOver, [], h('main', null, h('div.squares', null, items.map((p) => h('button.ph', { title: p.name, onclick: act(async () => {
    const url = await picture(src(p, 'original'));
    dialog(p.name, p.media === 'video' ? h('video', { src: url, controls: true, width: 390 }) : h('img', { src: url, width: 390, alt: p.name }), btn(t('OK'), closeLayer));
  }) }, lazy(src(p, 'thumbnail?size=medium')))))));
}

// ---- notifications ----
// The folder of a message that was tapped is kept while the user logs in.
const notified = () => { if (/^#folder=/.test(location.hash)) { sessionStorage.setItem('pp.open', location.hash.slice(1)); history.replaceState(null, '', location.pathname + location.search); } };
notified();
window.addEventListener('hashchange', () => { notified(); if (me) openNotified().catch((e) => say(e.message)); });
async function openNotified() {
  const kept = sessionStorage.getItem('pp.open');
  if (!kept) return;
  sessionStorage.removeItem('pp.open');
  const q = new URLSearchParams(kept), id = q.get('folder'), path = q.get('path');
  const folder = lib.folders.find((f) => f.id === id);
  if (!folder) return;
  if (path) {
    const album = ((await api('GET', 'albums')).items || []).find((a) => a.folder_id === id && a.path === path);
    if (album) await showAlbum(album);
    return;
  }
  const data = await fetching((main) => frame(main), 'squares', api('GET', 'photos?limit=500&folder_id=' + id));
  showSet(folder.name, data.items, showAlbums);
}
const canPush = () => 'serviceWorker' in navigator && 'PushManager' in window && 'Notification' in window;
const pushSubscription = async () => {
  const worker = canPush() && await navigator.serviceWorker.getRegistration(base + 'web/');
  return worker ? worker.pushManager.getSubscription() : null;
};
// Gives the server the address of this browser, when the user has chosen folders. Asking for the permission is only
// possible while the user clicks.
async function tellThisBrowser() {
  if (!canPush()) return;
  if (Notification.permission !== 'granted') return;
  const info = await api('GET', 'notifications');
  if (!info.web_key || !Object.values(info.push || {}).some(Boolean)) return;
  const worker = await navigator.serviceWorker.register(base + 'web/sw.js');
  // The page lies outside the scope of the worker, so it waits for the worker itself and not for "ready".
  const starting = worker.installing || worker.waiting;
  if (!worker.active && starting) await new Promise((done) => starting.addEventListener('statechange', () => { if (starting.state === 'activated') done(); }));
  const sub = await worker.pushManager.getSubscription() || await worker.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: unb64(info.web_key) });
  const keys = sub.toJSON().keys;
  await api('PUT', 'notifications/device', { kind: 'web', token: sub.endpoint, p256dh: keys.p256dh, auth: keys.auth, lang: LANG });
}
async function forgetBrowser() {
  const sub = await pushSubscription();
  if (sub) await api('DELETE', 'notifications/device', { token: sub.endpoint });
}
// The folders to be told about: any number, and a ticked folder takes what is below it with it.
function notifyTree() {
  const rows = h('div.rowlist');
  const open = new Set(), chosen = new Set();
  let albums = [];
  const key = (id, path) => id + '/' + path;
  const covered = (id, path) => {
    const parts = path ? path.split('/') : [];
    return parts.some((_, i) => chosen.has(key(id, parts.slice(0, i).join('/'))));
  };
  const inside = (id, path) => albums.filter((a) => a.folder_id === id && a.path.split('/').slice(0, -1).join('/') === path)
    .sort((a, b) => a.name.localeCompare(b.name));
  const save = async () => {
    const folders = [...chosen].map((k) => ({ folder_id: k.slice(0, k.indexOf('/')), path: k.slice(k.indexOf('/') + 1) }));
    await api('PUT', 'notifications', { folders });
  };
  const line = (id, path, name, depth) => {
    const k = key(id, path), under = inside(id, path), isOpen = open.has(k), above = covered(id, path);
    const unfold = () => { if (isOpen) open.delete(k); else open.add(k); draw(); };
    const choose = async () => {
      if (above) return;
      if (chosen.has(k)) chosen.delete(k);
      else {
        for (const other of [...chosen]) if (other.startsWith(id + '/') && (path === '' || other.startsWith(k + '/'))) chosen.delete(other);
        chosen.add(k);
      }
      draw();
      await save();
    };
    const el = folderLine(name, depth, above || chosen.has(k), choose, isOpen, under.length ? unfold : null);
    return [el, ...(isOpen ? under.flatMap((a) => line(id, a.path, a.name, depth + 1)) : [])];
  };
  const draw = () => rows.replaceChildren(...lib.folders.flatMap((f) => line(f.id, '', f.name, 0)));
  Promise.all([api('GET', 'notifications'), api('GET', 'albums')]).then(([info, list]) => {
    albums = list.items || [];
    for (const f of info.folders) {
      chosen.add(key(f.folder_id, f.path));
      const parts = f.path ? f.path.split('/') : [];
      parts.forEach((_, i) => open.add(key(f.folder_id, parts.slice(0, i).join('/'))));
    }
    draw();
  }).catch((e) => say(e.message));
  return rows;
}

// The messages that the user wants, as push and as e-mail, each with its own ticks. Every change is kept at once.
const NOTIFY_DAYS = [0, 1, 2, 3, 5, 7, 14, 30];
const often = (days) => (days === 0 ? t('At once') : days === 1 ? t('Every day') : days === 30 ? t('Every month') : t('Every {0} days', days));
const MESSAGES = [['shared', 'New content is shared with me'], ['folders', 'New photos in a shared album'], ['unshared', 'New photos that are not shared'],
  ['storage', 'My storage is almost full'], ['bin', 'The recycle bin is almost full']];
function messageControls() {
  const parts = h('div.sections');
  act(async () => {
    const info = await api('GET', 'notifications');
    const set = (change) => api('PUT', 'notifications/settings', { ...change, lang: LANG });
    const number = (key, values, label) => {
      const select = choices(values.map((v) => [v, label(v)]), info[key]);
      select.onchange = act(() => set({ [key]: Number(select.value) }));
      return select;
    };
    // Which folders and how often is the same for both ways: it stands once, under the push row, or under the mail row
    // when only that is on.
    const below = {
      folders: h('div.group.below', null, number('folder_days', NOTIFY_DAYS, often), notifyTree()),
      unshared: h('div.group.below', null, number('unshared_over', [10, 25, 50, 75, 100, 500], (n) => t('More than {0} photos', n)), number('unshared_days', NOTIFY_DAYS, often)),
    };
    const note = words('');
    const explain = () => {
      const wanted = Object.values(info.push).some(Boolean);
      note.textContent = !wanted ? '' : !canPush() ? t('Add PhotoPack to the home screen to get notifications.') : Notification.permission === 'denied' ? t('Allow notifications for PhotoPack in your browser.') : '';
      note.hidden = !note.textContent;
    };
    const ticks = { push: {}, mail_on: {} };
    const place = () => {
      for (const [key, el] of Object.entries(below)) {
        const row = info.push[key] ? ticks.push[key] : info.mail_on[key] ? ticks.mail_on[key] : null;
        el.hidden = !row;
        if (row) row.after(el);
      }
    };
    const list = (way, kinds) => h('div.ticks', null, kinds.map(([key, label]) => {
      const line = ticks[way][key] = check(t(label), info[way][key]);
      line.box.onchange = act(async () => {
        info[way][key] = line.box.checked;
        place();
        // The browser asks for the permission only while the user clicks.
        if (way === 'push' && line.box.checked && canPush() && Notification.permission === 'default') await Notification.requestPermission();
        explain();
        await set({ [way]: { [key]: line.box.checked } });
        if (way === 'push' && line.box.checked) await tellThisBrowser();
      });
      return line;
    }));
    parts.append(part('Push messages', list('push', MESSAGES), note));
    // Only when the administrator has set up a mail server that works.
    if (info.mail) {
      const address = field(t('E-mail'), info.email, 'email');
      address.onchange = act(() => set({ email: address.value.trim() }));
      parts.append(part('E-mail', titled(t('E-mail'), address), list('mail_on', MESSAGES)));
    }
    place();
    explain();
  })();
  return parts;
}

// ---- settings and recycle bin ----
// The forms of a name with the date, as in the app: the date first, with the time, or the date last.
const NAME_FORMATS = ['DateFirst', 'DateTimeFirst', 'DateLast'];
const DATE_STYLES = ['Comma', 'Iso', 'Danish', 'American'];
function datedDay(style, iso) {
  const [y, m, d] = iso.slice(0, 10).split('-');
  return style === 'Comma' ? y + ',' + m + ',' + d : style === 'Danish' ? d + '-' + m + '-' + y : style === 'American' ? m + '-' + d + '-' + y : y + '-' + m + '-' + d;
}
// Names with the date had the form 2026-12-27 before there was a choice: they go on like that.
const dateStyle = (saved) => saved.dateStyle || (saved.dateInName ? 'Iso' : 'Comma');
function datedName(format, iso, name, style) {
  const date = datedDay(style, iso);
  if (format === 'DateTimeFirst') return date + '_' + iso.slice(11, 16).replace(':', '.') + ' ' + name;
  if (format !== 'DateLast') return date + ' ' + name;
  const dot = name.lastIndexOf('.');
  return dot > 0 ? name.slice(0, dot) + ' ' + date + name.slice(dot) : name + ' ' + date;
}
// One folder in a list to choose from: a tap anywhere on the line runs "run", and only the arrow unfolds. "unfold" is
// null for a folder with nothing in it.
function folderLine(name, depth, on, run, isOpen, unfold) {
  const line = row('folder', name, run, on);
  line.children[0].style.marginLeft = depth * 34 + 'px';
  if (!unfold) return line;
  const label = t(isOpen ? 'Fold' : 'Unfold');
  return h('div.folderline', { onclick: act(run) }, line, h('button.fold', { title: label, ariaLabel: label, onclick: act(unfold) }, foldArrow(isOpen)));
}
// The folder that new photos go to, however deep: closed it shows the chosen one, a tap unfolds the folders below, and
// the arrow of a folder unfolds what is in it. The choice is written into "saved".
// The user's own PhotoPack folder is where new photos go until another is chosen.
const ownFolder = (folders) => folders.find((f) => f.own);

function folderTree(saved, changed) {
  const rows = h('div.rowlist');
  const folders = lib.folders.filter((f) => f.rights.upload);
  if (!folders.length) return h('span', null, t('You may not upload to any folder yet.'));
  if (!folders.some((f) => f.id === saved.folder)) { saved.folder = (ownFolder(folders) || folders[0]).id; saved.path = ''; }
  saved.path = saved.path || '';
  const open = new Set();
  let albums = [];
  const inside = (id, path) => albums.filter((a) => a.folder_id === id && a.path.split('/').slice(0, -1).join('/') === path)
    .sort((a, b) => a.name.localeCompare(b.name));
  const line = (id, path, name, depth, may) => {
    const key = id + '/' + path, under = inside(id, path), isOpen = open.has(key);
    const unfold = () => { if (isOpen) open.delete(key); else open.add(key); draw(); };
    const choose = () => { saved.folder = id; saved.path = path; changed(); draw(); };
    // A folder that may not be chosen unfolds by a tap on the line.
    const el = folderLine(name, depth, saved.folder === id && saved.path === path, may ? choose : unfold, isOpen, under.length ? unfold : null);
    return [el, ...(isOpen ? under.flatMap((a) => line(id, a.path, a.name, depth + 1, a.writable)) : [])];
  };
  const draw = () => rows.replaceChildren(...folders.flatMap((f) => line(f.id, '', f.name, 0, true)));
  const closed = () => {
    const name = saved.path.split('/').pop() || folders.find((f) => f.id === saved.folder).name;
    rows.replaceChildren(row('folder', name, async () => {
      albums = (await api('GET', 'albums')).items || [];
      const parts = saved.path ? saved.path.split('/') : [];
      parts.forEach((_, i) => open.add(saved.folder + '/' + parts.slice(0, i).join('/')));
      draw();
    }, true, 'fold'));
  };
  closed();
  return rows;
}
// Keeps some of the choices of the upload, and leaves the others as they are: they stand in two places in Settings.
const keepUpload = (some) => store.set('upload', { ...store.get('upload', {}), ...some });
// How a name is before and after the change.
const beforeAfter = (after) => words(t('Before:') + ' IMG_0042.jpg', h('br'), t('After:') + ' ', after);
function dateNameControls() {
  const saved = store.get('upload', {});
  const heic = check(t('Upload HEIC photos as JPG'), saved.convertHeic);
  heic.box.onchange = () => keepUpload({ convertHeic: heic.box.checked });
  const dated = check(t('Rewrite your images...'), saved.dateInName);
  const day = choices(DATE_STYLES.map((s) => [s, datedDay(s, '2026-12-28')]), dateStyle(saved));
  const example = (format) => datedName(format, '2026-12-28T14:30:05', 'IMG_0042.jpg', day.value);
  const form = choices(NAME_FORMATS.map((f) => [f, example(f)]), saved.nameFormat || 'DateFirst');
  const after = h('span', null, example(form.value));
  const names = h('div.group', { hidden: !saved.dateInName }, day, form, beforeAfter(after));
  dated.box.onchange = form.onchange = day.onchange = () => {
    keepUpload({ dateInName: dated.box.checked, nameFormat: form.value, dateStyle: day.value });
    names.hidden = !dated.box.checked;
    // The forms are shown with the chosen date.
    for (const option of form.querySelectorAll('option')) option.textContent = example(option.value);
    after.textContent = example(form.value);
  };
  return [heic, dated, names];
}
function screenshotNameControls() {
  const saved = store.get('upload', {});
  const prefixed = check(t('Put a text before the name of screenshots'), saved.screenshotPrefix);
  const renamed = check(t('Rename screenshots already uploaded'), saved.renameScreenshots);
  const text = field(t('Text before the name'), shotPrefix(saved));
  text.maxLength = 64;
  const after = h('span', null, text.value + 'IMG_0042.jpg');
  const names = h('div.group', { hidden: !saved.screenshotPrefix }, titled(t('Text before the name'), text), beforeAfter(after), renamed);
  prefixed.box.onchange = () => { names.hidden = !prefixed.box.checked; keepUpload({ screenshotPrefix: prefixed.box.checked }); };
  text.oninput = () => { after.textContent = cleanPrefix(text.value) + 'IMG_0042.jpg'; };
  text.onchange = act(async () => {
    text.value = cleanPrefix(text.value);
    const before = store.get('upload', {}), old = shotPrefix(before);
    if (old === text.value) return;
    keepUpload({ screenshotText: text.value, usedTexts: [...new Set([...(before.usedTexts || []), old])].filter(Boolean).slice(-20) });
    if (renamed.box.checked) await renameScreenshots();
  });
  renamed.box.onchange = act(async () => { keepUpload({ renameScreenshots: renamed.box.checked }); if (renamed.box.checked) await renameScreenshots(); });
  return [prefixed, names];
}
function screenshotControls() {
  const saved = store.get('upload', {});
  const shots = check(t('Place screenshots in their own folder'), saved.screenshots);
  const name = field(t('Name of the folder'), saved.screenshotFolder || 'Screenshots');
  const moved = check(t('Move screenshots already uploaded to this folder'), saved.moveScreenshots);
  const folder = h('div.group', { hidden: !saved.screenshots }, titled(t('Name of the folder'), name), moved);
  shots.box.onchange = name.onchange = () => { folder.hidden = !shots.box.checked; keepUpload({ screenshots: shots.box.checked, screenshotFolder: name.value.trim() }); };
  moved.box.onchange = act(async () => { keepUpload({ moveScreenshots: moved.box.checked }); if (moved.box.checked) await moveScreenshots(); });
  return [shots, folder, screenshotNameControls()];
}
// The page Upload, the same under Settings and in the setup.
function uploadParts() {
  const saved = store.get('upload', {});
  return [part('', titled(t('Where to store your photos'), folderTree(saved, () => keepUpload({ folder: saved.folder, path: saved.path })))),
    part('Screenshots', screenshotControls()), part('File names', dateNameControls())];
}
// Two figures are as much as a guess can say.
const roughly = (n) => { const unit = 10 ** Math.max(0, Math.floor(Math.log10(Math.max(n, 1))) - 1); return Math.round(n / unit) * unit; };
function cacheControls() {
  const room = choices([250, 500, 1024, 2048, 5120, 10240, 20480, 51200].map((n) => [n, n < 1024 ? n + ' MB' : n / 1024 + ' GB']), store.get('jpgroom', 10240), true);
  // How many photos that is, by the size of those kept now. Nothing is said while there are none.
  const about = h('span');
  const guess = async () => {
    const kept = await jpgDo('readonly', (s) => s.getAll()).catch(() => []);
    const each = kept.reduce((sum, x) => sum + x.blob.size, 0) / kept.length;
    about.textContent = each ? t('(~{0} photos)', roughly(Number(room.value) * 1024 * 1024 / each)) : '';
  };
  room.onchange = () => { store.set('jpgroom', Number(room.value)); guess(); };
  if (convertsHeic) guess();
  const cache = choices([200, 600, 2000].map((n) => [n, t('{0} photos', n)]), store.get('cache', 600), true);
  cache.onchange = () => store.set('cache', Number(cache.value));
  return [convertsHeic ? titled(t('Maximum size'), h('div.cacheroom', null, room, about)) : null, titled(t('Photos kept ready'), cache)];
}
// What the cache takes up now: the photos made into jpg, and the pictures kept ready.
async function cacheUsed() {
  const kept = await jpgDo('readonly', (s) => s.getAll()).catch(() => []);
  return kept.reduce((sum, x) => sum + x.blob.size, 0) + [...pictures.values()].reduce((sum, p) => sum + (p.bytes || 0), 0);
}
function peopleControls() {
  const least = dropdown([1, 2, 3, 4, 5, 10, 20].map((n) => ({ value: n, make: () => [h('span', null, String(n))] })), '', (n) => api('PUT', 'people/preferences', { min_photos: n }).then((p) => identify(p.min_photos)));
  const leastText = h('span');
  const identify = (n) => { leastText.textContent = t('Identify {0} similar faces before suggesting person', n); };
  const front = check(t('Only suggest faces seen from the front'), false);
  front.box.onchange = act(async () => { await api('PUT', 'people/preferences', { front_only: front.box.checked }); });
  api('GET', 'people/preferences').then((p) => { least.set(p.min_photos); identify(p.min_photos); front.box.checked = p.front_only; }).catch(() => {});
  return [titled(leastText, least), front];
}
function languageControl() {
  // The page is loaded anew in the chosen language, and comes back here.
  const language = dropdown(LANGUAGES.map(([code, name]) => ({ value: code, make: () => [flag(code), h('span', null, name)] })), LANG, (code) => {
    store.set('lang', code);
    sessionStorage.setItem('pp.settings', '1');
    location.reload();
  });
  return language;
}
// One group of Settings: closed it is a framed dropdown; open it is filled with the edge colour in a brown line, and its
// choices stand under it in a brown frame of their own.
// Several can be open. What is in it is made each time it is opened. A filled one has the edge colour also when it is
// closed. A page that is drawn again says with `open` that it was open, and is told by `toggled`.
function foldRow(title, content, { filled, open, toggled } = {}) {
  const button = h('button.btn.o.foldrow' + (filled ? '.filled' : ''), { ariaExpanded: 'false' });
  const body = h('div.card.foldbody.parts', { hidden: true });
  const draw = () => button.replaceChildren(h('span', null, title), foldArrow(!body.hidden, 1));
  button.onclick = act(() => {
    body.hidden = !body.hidden;
    button.ariaExpanded = String(!body.hidden);
    draw();
    body.replaceChildren();
    if (!body.hidden) body.append(...[content()].flat(Infinity).filter(Boolean));
    if (toggled) toggled(!body.hidden);
  });
  draw();
  if (open) button.onclick();
  return h('div.fold-group', null, button, body);
}
// ---- the pages of Settings, all of one shape ----
// A page has parts, each under its title between two lines. A choice has its question right above its field: "titled" is
// the only way to set words over a field. The rooms are in app.css.
const words = (...kids) => h('span.words', null, kids);
const titled = (question, ...fields) => h('div.choice', null, h('span.cmd', null, question), fields);
const part = (title, ...content) => h('div.part', null, title ? sectionHead(t(title)) : null, content.flat(Infinity));
const choices = (list, value, short) => h('select.field' + (short ? '.short' : ''), null, list.map(([v, label]) => h('option', { value: v, selected: v === value }, label)));
const usedNow = (amount) => h('span', null, t('Used now:') + ' ', amount);
const settingsPage = (title, ...parts) => { closeLayer(); box(t(title), showSettings, [], h('main.setpage', null, parts.flat())); };
// A row of Settings that opens a page of its own: the arrow of the dropdowns, turned to the right.
const pageRow = (title, open) => h('button.btn.o.foldrow.page', { onclick: act(open) }, h('span', null, title), foldArrow(false, 1));
// What is shown: a tick for every folder the user may read. The same under Settings and in the setup, under the words of
// each. Every tick is kept at once.
function viewChoice(intro) {
  const rows = h('div.rowlist');
  let view = null;
  const draw = () => rows.replaceChildren(...view.folders.map((f) => row('folder', f.name, async () => {
    f.shown = !f.shown; draw();
    await api('PUT', 'view', { hidden: view.folders.filter((x) => !x.shown).map((x) => x.id) });
    loadPhotos();
  }, f.shown)));
  act(async () => { view = await api('GET', 'view'); draw(); })();
  return [words(intro), rows];
}
// How the gallery opens: its view, and how many photos stand on a row, with a sample of it. A zoom in the gallery does not
// change this.
function galleryControls() {
  const views = h('div.tagcats.viewcats'), sample = h('div.rowsample');
  const number = choices(PER_ROW.map((n) => [n, String(n)]), perRow(), true);
  const drawViews = () => views.replaceChildren(...VIEWS.map((v) => {
    const on = store.get('view', 'actual') === v, name = t(VIEW_NAMES[v]);
    return h('div.cat', null, h('button.c' + (on ? '.on' : ''), { title: name, ariaLabel: name, ariaPressed: String(on), onclick: () => { store.set('view', v); state.view = v; drawViews(); } }, viewIcon(v)), h('small', null, name));
  }));
  const drawSample = () => {
    const n = Number(number.value);
    sample.style.gridTemplateColumns = 'repeat(' + n + ',1fr)';
    sample.replaceChildren(...Array.from({ length: 2 * n }, () => h('i')));
  };
  number.onchange = () => { store.set('perRow', Number(number.value)); state.cell = 0; drawSample(); };
  drawViews(); drawSample();
  return [titled(t('Default view'), views), titled(t('Photos per row'), number), sample];
}
function showView() {
  settingsPage('View',
    part('Folders', viewChoice(t('Besides your personal folder you may have access to shared group folders and other content that you are invited to. Choose what you want to see in the app.'))),
    part('Gallery', galleryControls()),
    part('Photo strip', stripChoice()),
    placeChoice());
  drawSamples();
}
// What stands above an opened photo about its place, the three ways to draw the map, and where the photos near an opened one
// lie on its map. The chosen one has a tick or the brown ring.
let drawSamples = () => {};
function placeChoice() {
  const place = { lat: 54.9205, lon: 9.5935 };
  const sampleMap = (style, zoom, pinned) => {
    const map = h('div.map.sample', null, h('canvas'), pinned ? h('span.pinpoint', null, svg('location_on', 40)) : null);
    map.draw = () => streetMap(map, { ...place, zoom, radius: 20, pin: true, at: pinned ? place : null, still: true, style });
    return map;
  };
  const near = [sampleMap(null, 15), sampleMap(null, 15)];
  const ticks = h('div.rowlist'), maps = h('div.samples'), nears = h('div.samples');
  const set = (key, value) => () => { store.set(key, value); draw(); };
  const sample = (name, on, run, ...kids) => h('button.map-sample' + (on ? '.on' : ''), { ariaPressed: String(on), onclick: run }, h('span', null, name), ...kids);
  const styles = [['simple', t('Simple')], ['streets', t('Streets')], ['houses', t('Houses')]].map(([style, name]) => [style, name, sampleMap(style, 16, true)]);
  const draw = () => {
    const shown = store.get('placeshown', 'town'), style = mapStyle(), strip = store.get('mapstrip', false);
    ticks.replaceChildren(...[['town', t('Town'), 'Gråsten'], ['street', t('Street and town'), 'Torvet, Gråsten'], ['full', t('Full address'), 'Torvet 1, 6300 Gråsten, ' + countryName('DK', 'Denmark')]]
      .map(([value, name, example]) => h('button.askline', { role: 'radio', ariaChecked: String(value === shown), onclick: set('placeshown', value) }, tick(value === shown), h('span', null, h('b', null, name), example))));
    maps.replaceChildren(...styles.map(([value, name, map]) => sample(name, value === style, set('mapstyle', value), map)));
    nears.replaceChildren(
      sample(t('Below'), !strip, set('mapstrip', false), h('span.mini', null, near[0], h('span.minigrid', null, Array.from({ length: 12 }, (_, i) => h(i === 5 ? 'i.cur' : 'i'))))),
      sample(t('Strip'), strip, set('mapstrip', true), h('span.mini.low', null, near[1], h('span.ministrip', null, Array.from({ length: 9 }, (_, i) => h(i === 4 ? 'i.cur' : 'i'))))));
    drawSamples();
  };
  // A map is drawn when it is on the page and has its size.
  drawSamples = () => { for (const map of [...styles.map((s) => s[2]), ...near]) if (map.isConnected) map.draw(); };
  draw();
  return [part('Place above the photo', ticks), part('Map', maps), part('Photos by the map', nears)];
}
// The two kinds of strip under an opened photo, drawn as empty boxes: a tap chooses, and the chosen one has the brown ring.
function stripChoice() {
  const sample = (name, cropped, widths) => h('button.strip-sample', { onclick: () => { store.set('stripcrop', cropped); draw(); } }, h('span', null, name),
    h('span.thumbs', null, widths.map((width, index) => {
      // The middle one is the chosen photo, with its blue frame.
      const box = h(index === (widths.length - 1) / 2 ? 'i.cur' : 'i');
      box.style.width = (box.className ? width + 6 : width) + 'px';
      return box;
    })));
  const samples = [sample(t('Original'), false, [85, 48, 85, 99, 48, 85, 64]), sample(t('Cropped'), true, [48, 48, 48, 54, 48, 48, 48])];
  const draw = () => samples.forEach((s, index) => {
    const on = (index === 1) === store.get('stripcrop', false);
    s.classList.toggle('on', on);
    s.ariaPressed = String(on);
  });
  draw();
  return samples;
}
// ---- the room that the administrator has given the user ----
const roomSize = (bytes) => {
  const gb = bytes / 2 ** 30;
  return gb >= 1 || !bytes ? (Math.round(gb * 10) / 10).toLocaleString(LOCALE) + ' GB' : Math.max(1, Math.round(bytes / 2 ** 20)) + ' MB';
};
// Told once when the chosen part is used, and once when a photo has no room.
async function tellStorage() {
  const room = await api('GET', 'storage').catch(() => null);
  if (!room || !room.notice || layer.firstChild) return;
  const sentence = room.notice === 'full' ? 'Your storage is full: {0} of {1} used. New photos are not uploaded until there is room. Nothing is deleted.' : 'You have used {0} of {1}.';
  dialog('', h('h2', null, t('Warning')), h('span', null, t(sentence, roomSize(room.used), roomSize(room.limit))));
  await api('PUT', 'storage', { told: room.notice }).catch(() => {});
}
// A blue button with its icon before its words.
const iconWordBtn = (icon, label, run) => h('button.btn.wordbtn', { onclick: act(run) }, svg(icon), h('span', null, label));
// Everything that takes up room.
function showStorage() {
  const room = words(), cached = h('b'), binned = h('b');
  const readRoom = async () => {
    const now = await api('GET', 'storage');
    room.replaceChildren(now.limit ? t('You have {0} of storage.', roomSize(now.limit)) : t('You have unlimited storage.'), h('br'), usedNow(h('b', null, roomSize(now.used))));
  };
  const readCache = async () => { cached.textContent = roomSize(await cacheUsed()); };
  const readBin = async () => { binned.textContent = roomSize((await api('GET', 'recycle/size')).bytes); };
  const readAgain = () => Promise.all([readRoom(), readBin()]);
  settingsPage('Storage',
    part('Storage limit', room),
    part('Cache', cacheControls(), words(usedNow(cached)), iconWordBtn('delete', t('Clear cache'), async () => {
      pictures.clear();
      await jpgDo('readwrite', (s) => s.clear()).catch(() => {});
      await readCache();
    })),
    part('Recycle bin', recycleControls(words(usedNow(binned)), readAgain),
      iconWordBtn('delete', t('Empty recycle bin'), () => askPurge(null, async () => { closeLayer(); await readAgain(); }))));
  act(readAgain)(); act(readCache)();
}
// When something happened, by the clock of this computer.
function atTime(iso) {
  const at = new Date(iso), clock = at.toLocaleTimeString(LOCALE, { hour: 'numeric', minute: '2-digit' });
  const ago = (days) => { const d = new Date(); d.setDate(d.getDate() - days); return d.toDateString() === at.toDateString(); };
  if (ago(0)) return t('Today at {0}', clock);
  if (ago(1)) return t('Yesterday at {0}', clock);
  const year = at.getFullYear() === new Date().getFullYear() ? {} : { year: 'numeric' };
  return t('{0} at {1}', at.toLocaleDateString(LOCALE, { day: 'numeric', month: 'long', ...year }), clock);
}
const placeOf = (x) => (x.home ? t('home network') : x.place);
// Face ID, the devices that may show the photos, and the latest log-ins.
function showSecurity() {
  const devices = part('Devices'), logins = part('Latest log-ins');
  devices.hidden = logins.hidden = true;
  const change = (path, body) => act(async () => {
    try { draw(await api('PUT', 'security' + path, body)); } catch (e) {
      // Nothing was changed: the ticks go back to what the server has.
      draw(await api('GET', 'security'));
      throw e.status === 409 ? new Error(t('At least one device must be trusted.')) : e;
    }
  })();
  const draw = (now) => {
    const only = check(t('Only show photos on trusted devices'), now.trusted_only);
    only.box.onchange = () => change('', { trusted_only: only.box.checked });
    devices.replaceChildren(devices.firstChild, only, words(t('Other devices show no photos until you have approved them here.')), ...now.devices.map((d) => {
      const trusted = check(t('Trusted'), d.trusted);
      trusted.box.onchange = () => change('/devices/' + encodeURIComponent(d.id), { trusted: trusted.box.checked });
      return h('div.device', null, h('span', null, d.current ? t('{0}, this device', d.name) : d.name, h('br'), [atTime(d.at), placeOf(d)].filter(Boolean).join(', ')), trusted);
    }));
    logins.replaceChildren(logins.firstChild, ...now.logins.map((l) => words(atTime(l.at), h('br'), [l.device, placeOf(l)].filter(Boolean).join(', '))));
    // The list of places is free when it is named where it is used.
    if ([...now.devices, ...now.logins].some((x) => x.place)) logins.append(h('small.words', null, h('a', { href: 'https://db-ip.com', target: '_blank', rel: 'noopener' }, 'IP Geolocation by DB-IP')));
    devices.hidden = false;
    logins.hidden = !now.logins.length;
  };
  settingsPage('Security', part('Face ID', faceChoice()), devices, logins);
  act(async () => draw(await api('GET', 'security')))();
}
function showSettings() {
  closeLayer();
  state.tab = 'settings';
  // Only for someone who has a shared album.
  const sharing = pageRow(t('Sharing'), () => settingsPage('Sharing', part('', sharingControls())));
  sharing.hidden = !team.albums.length;
  loadTeam().then(() => { sharing.hidden = !team.albums.length; });
  box(t('Settings'), leaveOver, [], h('main', null, h('div.folds', null,
    languageControl(),
    sharing,
    pageRow(t('Upload'), () => settingsPage('Upload', uploadParts())),
    pageRow(t('View'), showView),
    pageRow(t('Storage'), showStorage),
    pageRow(t('Messages'), () => settingsPage('Messages', messageControls())),
    pageRow(t('Log'), showLog),
    pageRow(t('Security'), showSecurity),
    pageRow(t('Show recycle bin'), showRecycle))));
}
// What a change of tags did, as a sentence.
function tagChangeText(from, to, changed) {
  const one = changed === 1;
  if (from.length === 1) {
    return to ? t(one ? 'The tag “{0}” was renamed to “{1}” in {2} photo' : 'The tag “{0}” was renamed to “{1}” in {2} photos', from[0], to, changed)
      : t(one ? 'The tag “{0}” was deleted from {1} photo' : 'The tag “{0}” was deleted from {1} photos', from[0], changed);
  }
  const names = t('{0}” and “{1}', from.slice(0, -1).join(', '), from.at(-1));
  return to ? t(one ? 'The tags “{0}” were merged into “{1}” in {2} photo' : 'The tags “{0}” were merged into “{1}” in {2} photos', names, to, changed)
    : t(one ? 'The tags “{0}” were deleted from {1} photo' : 'The tags “{0}” were deleted from {1} photos', names, changed);
}
// What each kind of change in the log did, as a sentence, and what is asked before it is taken back.
const changeText = {
  tags: (c) => tagChangeText(c.from, c.to || '', c.changed),
  names: (c) => t(c.changed === 1 ? '{0} file in “{1}” was renamed' : '{0} files in “{1}” were renamed', c.changed, c.folder || ''),
  places: (c) => {
    const one = c.changed === 1;
    if (c.action === 'set') return t(one ? 'The location was changed to “{0}” in {1} photo' : 'The location was changed to “{0}” in {1} photos', c.to || countryName(c.country, c.country_name), c.changed);
    if (c.action === 'clear') return t(one ? 'The location was removed from {0} photo' : 'The location was removed from {0} photos', c.changed);
    return t(one ? '{0} photo got the location of the file back' : '{0} photos got the location of the file back', c.changed);
  },
  deleted: (c) => t(c.changed === 1 ? '{0} photo was moved to the recycle bin' : '{0} photos were moved to the recycle bin', c.changed),
};
const changeUndo = {
  tags: 'Give the photos the tags they had before?',
  names: 'Give the files their old names back? Automatic renaming of new files in this folder is stopped too.',
  places: 'Give the photos the location they had before?',
  deleted: 'Take the photos back from the recycle bin?',
};
// Said only when there is something to say: that a change is going on, was stopped or taken back, or that files failed.
const changeState = (state, failed) => [state === 'done' ? null : h('span', null, cap(t(state))), failed ? h('span', null, t('{0} failed', failed)) : null];
// The page Log (LS-6 of the owner's drawings, 2026-12-30), as in the app: whether the user's own changes are kept, how many
// of them, the latest ones with Undo, and Clear log. What is deleted from the log cannot be undone any more.
function showLog() {
  const main = h('main.setpage');
  box(t('Log'), showSettings, [], main);
  const back = overlay.lastChild.querySelector('.sub .c');
  back.title = back.ariaLabel = t('Back');
  back.replaceChildren(svg('arrow_back'));
  const problem = words();
  problem.hidden = true;
  const keep = check(t('Keep a log of my changes'), true);
  const size = h('select.field.short', null, [100, 500, 1000, 0].map((n) => h('option', { value: n }, n ? t('{0} entries', n) : t('All'))));
  const list = h('div.group', { hidden: true });
  // The headings and the button of this page have as much over them as the title of a part.
  const over = (el) => { el.classList.add('over'); return el; };
  let timer = 0;
  const run = async (what) => {
    closeLayer();
    problem.hidden = true;
    try { await what(); } catch (e) { problem.textContent = e.message; problem.hidden = false; }
    await load();
  };
  const warn = () => dialog('', h('h2', null, t('Warning')), h('span', null, t('Everything in your log is deleted. Your changes stay, but they can no longer be undone.')),
    atEnd(iconBtn('delete', t('Delete'), () => run(() => api('DELETE', 'log')))));
  const entry = (c) => h('div.tagrun', null, h('span', null, day(c.at) + '  ' + c.user),
    h('span', null, changeText[c.kind](c)),
    changeState(c.state, c.failed),
    c.undo ? btn(t('Undo'), () => dialog('', h('span', null, t(changeUndo[c.kind])),
      atEnd(btn(t('Yes'), () => run(() => api('POST', c.undo, {}))))), true) : null);
  const load = async () => {
    clearTimeout(timer);
    const now = await api('GET', 'log');
    keep.box.checked = now.on;
    size.value = now.size;
    list.replaceChildren(...(now.items.length ? [titled(t('Latest changes'), h('div.entries', null, now.items.map(entry))),
      over(iconWordBtn('delete', t('Clear log'), warn))] : []));
    list.hidden = !now.items.length;
    if (now.items.some((c) => c.state === 'running' || c.state === 'undoing')) timer = setTimeout(() => { if (main.isConnected) act(load)(); }, 2000);
  };
  keep.box.onchange = act(() => run(() => api('PUT', 'log', { on: keep.box.checked })));
  size.onchange = act(() => run(() => api('PUT', 'log', { size: Number(size.value) })));
  main.append(part('', problem, keep, words(t('When this is off, Log is no longer shown at the bottom, and new changes cannot be undone.')),
    over(titled(t('Log size'), size)), words(t('When there are more, the oldest are deleted. They can no longer be undone.')), over(list)));
  act(load)();
}
// Every tag, and every name made in PhotoPack, on a page of its own. The four icons at the top are the main categories
// and filter the tags. A tap marks a tag; the blue button in the bottom bar renames the one marked or merges several. A place
// has a location of its own: a tap opens it, and holding it marks it. The light brown button makes a tag of the chosen
// category. The log with undo stands fast at the bottom.
const TAG_CATEGORIES = [['location_on', 'Places'], ['beach_access', 'Holidays'], ['celebration', 'Events'], ['person', 'People']];
// The row of the four categories; the chosen one is brown, and a tap on it takes the choice away.
function categoryRow(chosen, choose) {
  return h('div.tagcats', null, TAG_CATEGORIES.map(([icon, label]) => {
    // Holidays is kept as beach_access; the owner chose the suitcase for it.
    const b = round(icon === 'beach_access' ? 'travel' : icon, t(label), () => choose(chosen === icon ? '' : icon), chosen === icon);
    b.ariaPressed = String(chosen === icon);
    return h('div.cat', null, b, h('small', null, t(label)));
  }));
}
const TAG_NEW = {
  '': ['+ Create new tag', 'New tag'], location_on: ['+ Create new place', 'New place'], beach_access: ['+ Create new holiday', 'New holiday'],
  celebration: ['+ Create new event', 'New event'], person: ['+ Create new person', 'New person'],
};
// The box of a tag that is a place: its name and the circle on the map. Without a tag it makes a new one. The location is
// only sent when it has been chosen, so that a place that has none does not get where the map happens to be.
async function placeTag(tag, typed) {
  const at = tag && tag.place;
  const draft = { query: at ? at.address || '' : '', address: at ? at.address || '' : '' };
  Object.assign(draft, at ? { lat: at.latitude, lon: at.longitude, zoom: zoomFor(at.radius, at.latitude) } : await mostPhotos());
  const name = field(t('Name, e.g. Home'), tag ? tag.name : typed || '');
  name.maxLength = 64;
  let chosen = false;
  const { map, start } = placeMap(draft);
  const problem = h('p', { hidden: true });
  const attempt = async (path, body) => {
    try { await api('POST', path, body); } catch (e) { problem.textContent = e.message; problem.hidden = false; return; }
    showTags('location_on');
  };
  const save = saveBtn('place', () => {
    const to = name.value.trim(), body = { category: 'location_on' };
    if (chosen) body.place = { latitude: draft.lat, longitude: draft.lon, radius: Math.round(draft.radius), address: draft.address };
    return tag ? attempt('admin/tags/change', { from: [tag.name], to, ...body }) : attempt('admin/tags/new', { name: to, ...body });
  });
  const ready = () => { save.disabled = !name.value.trim() || !(tag || chosen); };
  draft.moved = () => { chosen = true; ready(); };
  name.oninput = ready;
  const remove = tag && (tag.count || tag.made) ? h('button.textlink.first', { onclick: act(() => dialog('', h('span', null, t('Delete {0} from all photos? The photos stay.', tag.name)),
    atEnd(btn(t('Yes'), () => { closeLayer(); return attempt('admin/tags/change', { from: [tag.name], to: '' }); })))) }, t('Delete')) : null;
  box(tag ? tag.name : t('New place'), () => showTags('location_on'), [save], h('div.fields', null, name), problem, map);
  if (remove) overlay.lastChild.querySelector(':scope > .bar').prepend(remove);
  ready();
  start();
}
// Back goes to where the page was opened from: Settings or the menu.
let leaveTags = showSettings;
function showTags(startFilter = '', leave = leaveTags) {
  leaveTags = leave;
  const main = h('main.tagpage');
  box(t('Tags'), leave, [], main);
  // The search, the sorting and the categories stay while the tags scroll under them (the owner, 2026-12-30).
  const { el: searchBar, input: search } = searchField(t('Search tags'));
  const { tools, sorted } = tagTools(searchBar, () => draw());
  search.oninput = () => draw();
  const cats = h('div');
  main.before(h('div.tagtop', null, tools, cats));
  // When each tag was made, for the sorting by date.
  let made = new Map();
  const page = overlay.lastChild, back = page.querySelector('.sub .c'), bar = page.querySelector(':scope > .bar');
  back.title = back.ariaLabel = t('Back');
  back.replaceChildren(svg('arrow_back'));
  const marked = new Set();
  const problem = h('p');
  const log = h('div.fixedlog', { hidden: true });
  page.append(log);
  let data, filter = startFilter, timer = 0, logOpen = false;
  const run = async (what) => {
    closeLayer();
    problem.textContent = '';
    try { await what(); marked.clear(); } catch (e) { problem.textContent = e.message; }
    await load();
  };
  const change = (from, to, category) => run(() => api('POST', 'admin/tags/change', { from, to, category }));
  const ask = (question, what) => dialog('', h('span', null, question), atEnd(btn(t('Yes'), () => run(what))));
  // The box of Rename and Merge: the names on top of each other, the categories under them.
  const changeBox = () => {
    const tags = data.tags.filter((x) => marked.has(x.name));
    const from = tags.map((x) => x.name), merge = from.length > 1;
    let keep = from[0], category = (tags.find((x) => x.category) || {}).category || '';
    const name = field(t('New name'), keep);
    name.maxLength = 64;
    const card = h('div.tagbox', { role: 'dialog' });
    const draw = () => {
      const save = btn(t(merge ? 'Merge' : 'Rename'), () => {
        const to = merge ? keep : name.value.trim();
        if (to) return change(from, to, category);
      });
      // A name that no file has as a tag cannot be taken out of any file.
      const remove = tags.some((x) => x.count || x.made) ? h('button.textlink', { onclick: act(() => ask(t('Delete {0} from all photos? The photos stay.', from.join(', ')), () => api('POST', 'admin/tags/change', { from, to: '' }))) }, t('Delete')) : null;
      card.replaceChildren(h('div.end', null, cross()),
        ...(merge ? from.map((n) => { const b = btn(n, () => { keep = n; draw(); }, n !== keep); b.ariaPressed = String(n === keep); return b; }) : [name]),
        categoryRow(category, (c) => { category = c; draw(); }), save, ...(remove ? [remove] : []));
    };
    draw();
    layer.replaceChildren(h('div.veil.dim', { onclick: closeLayer }), card);
  };
  // The box of a new tag: a name, and the four categories when none was chosen on the page. A place goes on to its map.
  const newBox = () => {
    if (filter === 'location_on') return placeTag(null);
    let category = filter;
    const name = field(t(TAG_NEW[filter][1]), '');
    name.maxLength = 64;
    const card = h('div.tagbox', { role: 'dialog' });
    const wrong = h('p', { hidden: true });
    const paint = () => card.replaceChildren(h('div.end', null, cross()), name, wrong,
      ...(filter ? [] : [categoryRow(category, (c) => { if (c === 'location_on') return placeTag(null, name.value.trim()); category = c; paint(); })]),
      btn(t('Save'), async () => {
        if (!name.value.trim()) return;
        try { await api('POST', 'admin/tags/new', { name: name.value.trim(), category }); } catch (e) { wrong.textContent = e.message; wrong.hidden = false; return; }
        closeLayer();
        await load();
      }));
    paint();
    layer.replaceChildren(h('div.veil.dim', { onclick: closeLayer }), card);
    name.focus();
  };
  const draw = () => {
    if (!data) return;
    const busy = data.runs.some((r) => r.state === 'running' || r.state === 'undoing');
    const may = data.write_files && !busy;
    const wanted = search.value.trim().toLowerCase();
    const chips = sorted(data.tags.filter((x) => (!filter || x.category === filter) && x.name.toLowerCase().includes(wanted))
      .map((x) => ({ ...x, created: made.get(x.name.toLowerCase()) || 0 }))).map((tag) => {
      const on = marked.has(tag.name);
      const mark = () => { if (on) marked.delete(tag.name); else marked.add(tag.name); draw(); };
      const place = tag.category === 'location_on';
      let held = false, hold = 0;
      const chip = h('button.chip' + (on ? '.on' : ''), { ariaPressed: String(on), onclick: act(() => { if (held) return; if (place && !marked.size) return placeTag(tag); mark(); }) }, tag.name);
      if (place && !marked.size) {
        chip.onpointerdown = () => { held = false; hold = setTimeout(() => { held = true; mark(); }, 500); };
        chip.onpointerup = chip.onpointerleave = chip.onpointercancel = () => clearTimeout(hold);
        chip.oncontextmenu = (e) => e.preventDefault();
      }
      return chip;
    });
    const lines = () => data.runs.map((r) => h('div.tagrun', null,
      h('span', null, day(r.created_at) + '  ' + r.user),
      h('span', null, tagChangeText(r.from, r.to || '', r.changed)),
      changeState(r.state, r.failed),
      may && r.state !== 'undone' && (r.changed > 0 || r.state === 'stopped') ? btn(t('Undo'), () => ask(t('Give the photos the tags they had before?'), () => api('POST', 'admin/tags/runs/' + r.id + '/undo', {})), true) : null));
    cats.replaceChildren(categoryRow(filter, (c) => { filter = c; draw(); }), h('button.btn.o.make', { onclick: act(newBox) }, t(TAG_NEW[filter][0])));
    main.replaceChildren(
      problem,
      data.write_files ? '' : h('p', null, t('Writing into the files is switched off, so tags cannot be changed.')),
      data.tags.length ? h('div.chips.tagchips', null, chips) : h('p', null, t('No photo has a tag yet.')));
    // Who has switched the log off under Settings, Log does not have the bar either.
    const logged = data.log !== false && data.runs.length > 0;
    log.hidden = !logged;
    const seen = log.scrollTop;
    if (logged) log.replaceChildren(foldRow(t('Log'), lines, { filled: true, open: logOpen, toggled: (on) => { logOpen = on; } }));
    log.scrollTop = seen;
    // The bar is there only while something is marked.
    bar.hidden = !marked.size;
    const act1 = btn(t(marked.size > 1 ? 'Merge' : 'Rename'), changeBox);
    act1.disabled = busy;
    bar.replaceChildren(...(marked.size ? [act1] : []));
  };
  const load = async () => {
    clearTimeout(timer);
    const [now, known] = await Promise.all([api('GET', 'admin/tags'), api('GET', 'tags').catch(() => [])]);
    data = now;
    made = new Map(known.map((x) => [x.name.toLowerCase(), x.created]));
    for (const n of [...marked]) if (!data.tags.some((x) => x.name === n)) marked.delete(n);
    draw();
    if (data.runs.some((r) => r.state === 'running' || r.state === 'undoing')) timer = setTimeout(() => { if (main.isConnected) act(load)(); }, 2000);
  };
  bar.hidden = true;
  act(load)();
}
// The rules that empty the recycle bin, as in the app: every one is off until chosen, and kept at once. One that would
// delete photos right away asks first.
function recycleControls(used, changed) {
  const rules = [
    ['max_gigabytes', t('Size of the recycle bin'), [0, 1, 5, 10, 50], (n) => n + ' GB'],
    ['older_than_days', t('Delete when older than'), [0, 30, 90, 180, 365], (n) => t('{0} days', n)],
    ['max_photos', t('Delete the oldest when there are more than'), [0, 100, 500, 1000, 5000], (n) => t('{0} photos', n)],
  ];
  let saved = null;
  // Whether something in the recycle bin breaks a rule already.
  const deletesNow = async (key, n) => {
    if (!n) return false;
    if (key === 'max_gigabytes') return (await api('GET', 'recycle/size')).bytes > n * 2 ** 30;
    const { items } = await api('GET', 'recycle');
    return key === 'max_photos' ? items.length > n : items.some((x) => Date.now() - new Date(x.deleted_at) > n * 86400000);
  };
  const fields = rules.map(([key, label, values, say]) => {
    const select = choices(values.map((n) => [n, n ? say(n) : t('Off')]), 0, true);
    select.disabled = true;
    select.onchange = act(async () => {
      const n = Number(select.value), before = saved[key];
      const save = async () => {
        try { saved = await api('PUT', 'recycle/rules', { ...saved, [key]: n }); } finally { select.value = saved[key]; }
        if (changed) await changed();
      };
      // Until it is confirmed the field shows what counts.
      select.value = before;
      if (!(await deletesNow(key, n))) { await save(); return; }
      dialog('', h('h2', null, t('Warning')), h('span', null, t('Photos that match these rules will be deleted permanently. This cannot be undone.')),
        atEnd(iconBtn('delete', t('Delete'), async () => { closeLayer(); await save(); })));
    });
    return { key, select, el: titled(label, select) };
  });
  api('GET', 'recycle/rules').then((now) => { saved = now; for (const f of fields) { f.select.value = now[f.key]; f.select.disabled = false; } }).catch(() => {});
  return [words(t('Photos you delete in PhotoPack go to your own recycle bin. The recycle bin takes room from your total storage.')),
    fields[0].el, used || null, words(t('When the recycle bin is full, the oldest photos are deleted permanently.')), fields[1].el, fields[2].el];
}

// ---- the setup of the first login, as in the app ----
// The language is chosen first, and then the one square button.
function showWelcome() {
  screen(h('div.card.welcome', null, h('h3', null, t('Welcome to PhotoPack')),
    h('p', null, t('PhotoPack is a gallery and media organiser, which helps you free up space on your device.')),
    h('p', null, t('All images that are uploaded to PhotoPack are stored securely and backed up, and can safely be removed from your native device.')),
    languageControl(),
    h('button.square', { onclick: act(async () => { await loadTeam(); await chooseFolder(() => showGuide(0)); }) }, t('Get started →'))));
}
// Where the user's own PhotoPack folder shall be: asked once, before the setup, as in the app.
async function chooseFolder(next) {
  const mine = await api('GET', 'myfolder').catch(() => ({ ask: false }));
  if (!mine.ask) return next();
  let chosen = '/PhotoPack';
  const open = new Set(), under = new Map();
  const rows = h('div.rowlist'), where = h('p'), problem = h('p');
  const named = (p) => (p === '/PhotoPack' ? 'PhotoPack' : p.split('/').slice(1).map((part, i) => (!i && part === 'home' ? t('Home') : part)).concat('PhotoPack').join(' / '));
  const load = async (path) => under.set(path, await api('GET', 'myfolder/places?path=' + encodeURIComponent(path)));
  const line = (place, depth) => {
    // PhotoPack's own folder has nothing to unfold.
    if (place.path === '/PhotoPack') {
      const own = row('folder', place.name, () => { chosen = place.path; problem.textContent = ''; draw(); }, chosen === place.path);
      return [own];
    }
    const isOpen = open.has(place.path);
    const unfold = async () => { if (isOpen) open.delete(place.path); else { if (!under.has(place.path)) await load(place.path); open.add(place.path); } draw(); };
    const choose = () => { chosen = place.path; problem.textContent = ''; draw(); };
    const el = folderLine(!depth && place.name === 'home' ? t('Home') : place.name, depth, chosen === place.path, choose, isOpen, unfold);
    return [el, ...(isOpen ? under.get(place.path).flatMap((p) => line(p, depth + 1)) : [])];
  };
  const draw = () => {
    where.textContent = t('Your photos go to {0}.', named(chosen));
    if (mine.can_choose) rows.replaceChildren(...under.get('').flatMap((p) => line(p, 0)));
  };
  if (mine.can_choose) await load('');
  draw();
  const make = (parent) => api('POST', 'myfolder', { parent });
  const done = async () => { lib.folders = await api('GET', 'folders'); await next(); };
  closeOver(); closeLayer();
  page.replaceChildren(
    h('main.guide.parts', null, h('div.card.parts', null, h('b.title', null, t('Your PhotoPack folder')), h('span', null, t('PhotoPack makes a folder of its own for your photos.')),
      mine.can_choose ? titled(t('Make the folder in'), rows) : null, where, problem),
    h('div.guidenext', null,
      h('button.later', { onclick: act(async () => { await make('/PhotoPack').catch(() => {}); await done(); }) }, t('Set up later')),
      btn(t('Next'), async () => { try { await make(chosen); } catch (e) { problem.textContent = t(e.message); return; } await done(); }))));
}
function showGuide(at) {
  const pages = [
    // The question of the first part is the title of the frame, so it is not asked a second time inside.
    ['Where to store your photos', () => { const parts = uploadParts(); parts[0].querySelector('.cmd').remove(); return parts; }],
    ['View', () => part('', viewChoice(t('Choose which photos you want to see in the app. You can change the choice later under "Settings".')))],
    ['Cache and people', () => [part('', cacheControls()), part('People', peopleControls()), messageControls()]],
    ['Recycle bin', () => part('', recycleControls())],
    // Only for someone who has a shared album.
    ...(team.albums.length ? [['Sharing', () => part('', sharingControls())]] : []),
    // Nothing to choose: what can be done later, under Settings.
    ['Good to know', () => part('',
      me.manage_tags ? words(t(me.is_admin ? 'As an administrator you can rename, merge and delete tags. You find this in the menu under Tags.' : 'You have permission to rename, merge and delete tags. You find this in the menu under Tags.')) : null,
      words(t('Everything you have chosen here can be changed later under Settings.')),
      words(t('Under Settings you can also clear the cache.')))],
  ];
  const [title, make] = pages[at], last = at === pages.length - 1;
  // Every page stands in a frame with its title inside; the recycle bin brings a frame of its own.
  const body = h('div.setpage', null, make());
  const framed = title === 'Recycle bin' ? body : h('div.card', null, h('h3', null, t(title)), body);
  const done = async () => { await api('PUT', 'me/setup'); me.setup_done = true; await openLibrary(); };
  closeOver(); closeLayer();
  page.replaceChildren(
    h('main.guide.parts', null, h('b', null, (at + 1) + '/' + pages.length + ' - ' + t('Set up PhotoPack')), framed,
      h('div.guidenext', null, h('button.later', { onclick: act(done) }, t('Set up later')), btn(t(last ? 'Done' : 'Next'), () => (last ? done() : showGuide(at + 1))))));
}

// Asked before anything in the recycle bin is deleted for good: the chosen ones, or everything.
function askPurge(chosen, done) {
  dialog('', h('h2', null, t('Warning')), h('span', null, t(chosen ? 'The selected photos and videos will be permanently deleted and can never be restored.' : 'All photos and videos in the recycle bin will be permanently deleted and can never be restored.')),
    atEnd(iconBtn('delete', t('Delete'), async () => {
      const answer = await api('POST', 'recycle/purge', chosen ? { items: chosen } : { all: true });
      await done();
      if (answer.failed.length) say(t('{0} could not be deleted.', answer.failed.length));
    })));
}
// A deleted photo, large.
function largeRecycled(item) {
  const img = h('img', { alt: item.name, style: 'max-width:100%;max-height:100%;object-fit:contain' });
  const stage = h('div.stage', null, img);
  dialog(item.name, stage).classList.add('big');
  picture('recycle/thumbnail?' + new URLSearchParams({ folder_id: item.folder_id, path: item.path, size: 'large' }))
    .then((url) => { img.src = url; }, () => stage.replaceChildren(h('p', null, t('This photo cannot be shown.'))));
}
async function showRecycle() {
  closeLayer();
  const data = await fetching((main) => box(t('Recycle bin'), showSettings, [], main), 'squares', api('GET', 'recycle'));
  const { bytes } = await api('GET', 'recycle/size');
  state.tab = 'recycle';
  state.marked.clear();
  // Only what the user deleted is here, and only that can be put back or deleted for good.
  const marked = new Set();
  let asList = store.get('recycleView', 'list') !== 'grid';
  let order = store.get('recycleSort', { by: 'deleted_at', up: false });
  const items = () => [...marked].map((item) => ({ folder_id: item.folder_id, path: item.path }));
  const restore = btn(t('Restore'), async () => {
    const answer = await api('POST', 'recycle/restore', { items: items() });
    await showRecycle();
    if (answer.failed.length) say(t('{0} could not be restored.', answer.failed.length));
  });
  restore.hidden = true;
  const purge = () => askPurge(marked.size ? items() : null, showRecycle);
  const selected = h('button.purge', { onclick: act(purge) }, t('Delete selected'));
  const empty = iconWordBtn('delete', t('Empty recycle bin'), () => askPurge(null, showRecycle));
  const used = words(usedNow(h('b', null, roomSize(bytes))));
  const main = h('main.recycle');
  const view = round('grid_view', t('Grid'), () => { asList = !asList; store.set('recycleView', asList ? 'list' : 'grid'); draw(); });
  const sort = round('swap_vert', t('Sort'), () => {
    const line = (by, label) => arrowRow(t(label), order.by === by ? order.up : undefined, () => {
      order = chose(order, by);
      store.set('recycleSort', order); closeLayer(); draw(); main.scrollTop = 0;
    });
    sortMenu(sort, line('taken_at', 'Date'), line('name', 'Name'), line('deleted_at', 'Date deleted'));
  });
  const draw = () => {
    const label = t(asList ? 'Grid' : 'List');
    view.replaceChildren(svg(asList ? 'grid_view' : 'format_list_bulleted'));
    view.title = label; view.ariaLabel = label;
    const key = (item) => (order.by === 'name' ? item.name.toLowerCase() : item[order.by]);
    const sorted = [...data.items].sort((a, b) => (key(a) < key(b) ? -1 : key(a) > key(b) ? 1 : 0));
    if (!order.up) sorted.reverse();
    const squares = h('div.squares' + (asList ? '.list' : ''), null);
    const show = () => {
      squares.querySelectorAll('.ph').forEach((c) => c.classList.toggle('marked', c.pick.has()));
      squares.classList.toggle('marking', marked.size > 0);
      restore.hidden = !marked.size;
      selected.hidden = !marked.size;
    };
    squares.append(...sorted.map((item) => {
      const cell = h('button.ph.blank', { title: item.path }, lazy('recycle/thumbnail?' + new URLSearchParams({ folder_id: item.folder_id, path: item.path })), h('span.mark', null, svg('check', 18)));
      cell.pick = { has: () => marked.has(item), set: (on) => { if (on) marked.add(item); else marked.delete(item); }, show };
      // As in the gallery: a tap shows the photo large; its circle marks it, and while photos are marked a tap marks.
      cell.onclick = (ev) => {
        if (ev.target.closest('.mark') || ev.shiftKey || ev.ctrlKey || ev.metaKey || marked.size) { cell.pick.set(!cell.pick.has()); show(); return; }
        largeRecycled(item);
      };
      if (!asList) return cell;
      const words = h('div', { onclick: () => cell.click() }, h('span', null, item.name), h('small', null, item.taken_at.slice(0, 10)), h('small', null, t('Deleted {0}', item.deleted_at.slice(0, 10))));
      return h('div.line', null, cell, words);
    }));
    main.replaceChildren(empty, used, ...(data.items.length ? [squares, selected] : [h('p', null, t('Nothing here yet'))]));
    show();
  };
  box(t('Recycle bin'), showSettings, [view, sort], main);
  draw();
  overlay.lastChild.querySelector(':scope > .bar').append(restore);
}

// ---- who is in a photo, and editing a picture (opened from the large view) ----
// Both lie over the large view: the people in a box, the editing with its Save in the bar at the bottom.
function panel(title, action, ...body) {
  const veil = h('div.veil.cover.top');
  const el = h('div.box.top');
  const close = () => { veil.remove(); el.remove(); };
  el.append(h('div.sub', null, h('div.tools', null, round('close', t('Close'), close), h('h2', null, title))), ...body, h('div.bar', null, action));
  document.body.insertBefore(veil, layer); document.body.insertBefore(el, layer);
  return close;
}
const loadImage = (url) => new Promise((resolve, reject) => { const i = new Image(); i.onload = () => resolve(i); i.onerror = () => reject(new Error(t('This photo cannot be shown.'))); i.src = url; });
const clamp = (v, lo, hi) => Math.min(hi, Math.max(lo, v));
// Where the pointer is, in fractions of the element.
const spot = (e, el) => { const r = el.getBoundingClientRect(); return { x: clamp((e.clientX - r.left) / r.width, 0, 1), y: clamp((e.clientY - r.top) / r.height, 0, 1) }; };
const place = (el, b) => { el.style.left = b.x * 100 + '%'; el.style.top = b.y * 100 + '%'; el.style.width = b.w * 100 + '%'; el.style.height = b.h * 100 + '%'; };

async function peopleOnPhoto(p, added) {
  const path = 'photos/' + encodeURIComponent(p.id) + '/people';
  let tags = [], face = '', mark = null;
  const img = h('img', { alt: p.name, draggable: false });
  const marks = h('div.marks');
  const zoomed = h('div.zoom', null, img, marks);
  const stage = h('div.marking-pic.zoomable', null, zoomed);
  const names = h('div.chips'), known = h('div.people-list');
  const name = field(t('Name'));
  const show = () => {
    const boxes = tags.filter((t) => t.box.w > 0).map((t) => { const d = h('div.frame' + (t.face_id === face ? '.on' : ''), { title: t.name || '' }); place(d, t.box); return d; });
    if (mark) { const d = h('div.frame.on'); place(d, mark); boxes.push(d); }
    marks.replaceChildren(...boxes);
    names.replaceChildren(...tags.filter((t) => t.name).map((t) => h('button.chip.on', { onclick: act(async () => { await api('POST', 'faces/' + t.face_id + '/unassign'); await load(); }) }, t.name + '  ×')));
  };
  const load = async () => { tags = (await api('GET', path)).items; show(); };
  const add = async (who) => {
    if (!who.trim()) return;
    const tag = await api('POST', path, { name: who.trim(), face_id: face || undefined, box: !face && mark ? mark : undefined });
    if (added) { closeLayer(); await added(tag); return; }
    name.value = ''; face = ''; mark = null; match();
    await load();
  };
  // Zoom: a pinch or the wheel, a double tap in and out again, and two fingers (or the right button) move the zoomed
  // picture; one finger or the left button still taps a face or drags a frame.
  let zoom = 1, x = 0, y = 0, filled = 1, started = false, sharp = false, from = null, tapped = null, panned = null;
  const fingers = new Map();
  const zoomTo = (to, cx, cy, dx = 0, dy = 0) => {
    // What is under (cx, cy) stays there, and the picture always covers its place.
    const r = stage.getBoundingClientRect(), mx = cx - r.left - r.width / 2, my = cy - r.top - r.height / 2;
    to = clamp(to, 1, 5);
    const w = Math.max(0, (img.clientWidth * to - r.width) / 2), ht = Math.max(0, (img.clientHeight * to - r.height) / 2);
    x = clamp(mx - (mx - x) * to / zoom + dx, -w, w);
    y = clamp(my - (my - y) * to / zoom + dy, -ht, ht);
    zoom = to;
    zoomed.style.transform = 'translate(' + x + 'px,' + y + 'px) scale(' + zoom + ')';
    zoomed.style.setProperty('--zoom', zoom);
    // Zooming fetches more pixels, and the picture changes to them when they are there.
    if (sharp || zoom <= 1 || img.classList.contains('wait')) return;
    sharp = true;
    sharpUrl(p).then((u) => { const next = new Image(); next.src = u; return next.decode().then(() => { if (img.isConnected) img.src = u; }); }).catch(() => {});
  };
  // The picture starts zoomed so far that it fills its place.
  new ResizeObserver(() => {
    if (started || !img.clientWidth || !stage.clientWidth) return;
    started = true;
    filled = clamp(Math.max(stage.clientWidth / img.clientWidth, stage.clientHeight / img.clientHeight), 1, 5);
    const r = stage.getBoundingClientRect();
    zoomTo(filled, r.left + r.width / 2, r.top + r.height / 2);
  }).observe(img);
  stage.onwheel = (e) => { e.preventDefault(); zoomTo(zoom * Math.exp(-e.deltaY / (e.ctrlKey ? 100 : 500)), e.clientX, e.clientY); };
  stage.oncontextmenu = (e) => e.preventDefault();
  const pair = () => { const [m, n] = [...fingers.values()]; return { d: Math.hypot(m.x - n.x, m.y - n.y), x: (m.x + n.x) / 2, y: (m.y + n.y) / 2 }; };
  stage.onpointerdown = (e) => {
    stage.setPointerCapture(e.pointerId);
    if (e.button) { panned = { x: e.clientX, y: e.clientY }; return; }
    fingers.set(e.pointerId, { x: e.clientX, y: e.clientY });
    if (fingers.size > 1) { from = null; mark = null; show(); return; }
    from = { at: spot(e, marks), x: e.clientX, y: e.clientY, dragged: false };
  };
  stage.onpointermove = (e) => {
    if (panned) { zoomTo(zoom, e.clientX, e.clientY, e.clientX - panned.x, e.clientY - panned.y); panned = { x: e.clientX, y: e.clientY }; return; }
    if (!fingers.has(e.pointerId)) return;
    const was = fingers.size > 1 ? pair() : null;
    fingers.set(e.pointerId, { x: e.clientX, y: e.clientY });
    if (was) { const now = pair(); zoomTo(zoom * now.d / was.d, was.x, was.y, now.x - was.x, now.y - was.y); return; }
    if (!from) return;
    if (!from.dragged && Math.hypot(e.clientX - from.x, e.clientY - from.y) < 8) return;
    from.dragged = true; face = '';
    const to = spot(e, marks);
    const b = { x: Math.min(from.at.x, to.x), y: Math.min(from.at.y, to.y), w: Math.abs(to.x - from.at.x), h: Math.abs(to.y - from.at.y) };
    // The smallest mark is as small on the screen, however far the picture is zoomed in.
    mark = b.w * zoom >= 0.03 && b.h * zoom >= 0.03 ? b : null;
    show();
  };
  stage.onpointerup = (e) => {
    panned = null;
    if (!fingers.delete(e.pointerId) || !from) return;
    const { at, dragged } = from;
    from = null;
    if (dragged) return;
    if (tapped && e.timeStamp - tapped.at < 300 && Math.hypot(e.clientX - tapped.x, e.clientY - tapped.y) < 30) {
      tapped = null;
      zoomTo(zoom > 1 ? 1 : filled * 2, e.clientX, e.clientY);
      return;
    }
    tapped = { at: e.timeStamp, x: e.clientX, y: e.clientY };
    const hit = tags.find((t) => t.box.w > 0 && at.x >= t.box.x && at.x <= t.box.x + t.box.w && at.y >= t.box.y && at.y <= t.box.y + t.box.h);
    face = hit ? hit.face_id : ''; mark = null; show();
  };
  stage.onpointercancel = (e) => { panned = null; fingers.delete(e.pointerId); from = null; };
  // The suggestions are the names that hold what is typed.
  const match = () => { for (const chip of known.children) chip.hidden = !holdsTyped(chip.textContent, name.value); };
  name.oninput = match;
  name.onkeydown = (e) => { if (e.key === 'Enter') act(() => add(name.value))(); };
  holdPlace(img, p);
  picture(thumb(p.id, 'large')).then((u) => { img.onload = null; img.src = u; img.classList.remove('wait'); }).catch((e) => say(e.message));
  await load();
  const people = await api('GET', 'people?filter=names');
  known.replaceChildren(...people.items.filter((x) => x.name).map((x) => h('button.person-row', { onclick: act(() => add(x.name)) }, h('span.ph', null, facePic(x.cover_face_id)), h('span.chip', null, x.name))));
  match();
  // The window in its full height: the large picture, the names in a list that rolls, the name field at the bottom.
  dialog(t('Add person'), h('div.tagger', null, stage, names, known,
    h('div.tools', null, name, btn(t('+ Add'), () => add(name.value))))).classList.add('add-person');
}

// The same numbers as the app and the server. All four go from -1 to 1; warmth is cold below 0 and warm above it.
function colorMatrix(brightness, contrast, saturation, warmth) {
  if (!brightness && !contrast && !saturation && !warmth) return null;
  const s = 1 + saturation, c = 1 + contrast / 2, add = 128 * (1 - c) + brightness * 100;
  const luma = [0.2126, 0.7152, 0.0722], gain = [1 + warmth / 10, 1, 1 - warmth / 10], out = new Array(20).fill(0);
  for (let row = 0; row < 3; row++) {
    for (let col = 0; col < 3; col++) out[row * 5 + col] = gain[row] * c * (luma[col] * (1 - s) + (row === col ? s : 0));
    out[row * 5 + 4] = gain[row] * add;
  }
  out[18] = 1;
  return out;
}
async function editPicture(p, saved) {
  if (p.media === 'video') { say(t('Videos cannot be edited.')); return; }
  const source = await loadImage(await picture(thumb(p.id, 'large')));
  const whole = () => ({ x: 0, y: 0, w: 1, h: 1 });
  const s = { rotate: 0, flip: false, angle: 0, crop: whole(), brightness: 0, contrast: 0, saturation: 0, warmth: 0, light: false, turnedLeft: false };
  const canvas = h('canvas'), frame = h('div.frame.on.crop', null, h('i.nw'), h('i.ne'), h('i.sw'), h('i.se'));
  const stage = h('div.marking-pic.cropping', null, canvas, frame);
  const tools = h('div.edit-tools');
  const paint = () => {
    const side = s.rotate % 180 !== 0;
    const w = side ? source.naturalHeight : source.naturalWidth, height = side ? source.naturalWidth : source.naturalHeight;
    canvas.width = w; canvas.height = height;
    const g = canvas.getContext('2d', { willReadFrequently: true });
    const rad = s.angle * Math.PI / 180;
    const zoom = Math.cos(rad) + Math.abs(Math.sin(rad)) * Math.max(w / height, height / w);
    g.translate(w / 2, height / 2); g.rotate(rad); g.scale(zoom * (s.flip ? -1 : 1), zoom); g.rotate(s.rotate * Math.PI / 180);
    g.drawImage(source, -source.naturalWidth / 2, -source.naturalHeight / 2);
    const m = colorMatrix(s.brightness, s.contrast, s.saturation, s.warmth);
    if (m) {
      const data = g.getImageData(0, 0, w, height), d = data.data;
      for (let i = 0; i < d.length; i += 4) {
        const r = d[i], gr = d[i + 1], b = d[i + 2];
        d[i] = m[0] * r + m[1] * gr + m[2] * b + m[4];
        d[i + 1] = m[5] * r + m[6] * gr + m[7] * b + m[9];
        d[i + 2] = m[10] * r + m[11] * gr + m[12] * b + m[14];
      }
      g.putImageData(data, 0, 0);
    }
    place(frame, s.crop);
  };
  // A corner of the frame is dragged, or the whole frame.
  let held = null;
  frame.onpointerdown = (e) => { held = { corner: e.target === frame ? '' : e.target.className, last: spot(e, stage) }; frame.setPointerCapture(e.pointerId); };
  frame.onpointerup = () => { held = null; };
  frame.onpointermove = (e) => {
    if (!held) return;
    const now = spot(e, stage), dx = now.x - held.last.x, dy = now.y - held.last.y;
    held.last = now;
    let x0 = s.crop.x, y0 = s.crop.y, x1 = x0 + s.crop.w, y1 = y0 + s.crop.h;
    const c = held.corner;
    if (c) {
      if (c[1] === 'w') x0 = clamp(x0 + dx, 0, x1 - 0.1); else x1 = clamp(x1 + dx, x0 + 0.1, 1);
      if (c[0] === 'n') y0 = clamp(y0 + dy, 0, y1 - 0.1); else y1 = clamp(y1 + dy, y0 + 0.1, 1);
    } else {
      const mx = clamp(dx, -x0, 1 - x1), my = clamp(dy, -y0, 1 - y1);
      x0 += mx; x1 += mx; y0 += my; y1 += my;
    }
    s.crop = { x: x0, y: y0, w: x1 - x0, h: y1 - y0 };
    place(frame, s.crop);
  };
  // A slider with its sign in front of it and a track that shows what it does. It holds for a moment at 0 when it is
  // dragged across it.
  const slider = (label, key, limit, step, sign, track) => {
    const input = h('input.' + track, { type: 'range', min: -limit, max: limit, step, value: s[key], ariaLabel: label });
    let from = null;
    input.oninput = () => {
      const to = Number(input.value);
      let next = to;
      if (from !== null && Math.abs(to - from) < limit * 0.08) next = 0;
      else if (from === null && s[key] * to < 0) { from = to; next = 0; }
      else from = null;
      if (next !== to) input.value = next;
      s[key] = next; paint();
    };
    input.onchange = () => { from = null; };
    return h('label.amount', null, sign, input);
  };
  // A round button of the tool strip; arc is where its blue quarter (or half) starts, in degrees from three o'clock.
  const tool = (cls, label, on, run, arc, sweep, ...kids) => {
    const button = h('button.etool' + cls + (on ? '.on' : ''), { title: label, ariaLabel: label, ariaPressed: String(!!on), onclick: act(run) }, ...kids);
    if (arc !== null) {
      const ns = 'http://www.w3.org/2000/svg', ring = document.createElementNS(ns, 'svg'), circle = document.createElementNS(ns, 'circle');
      const length = 2 * Math.PI * 21;
      ring.setAttribute('class', 'arc'); ring.setAttribute('viewBox', '0 0 44 44');
      for (const [k, v] of Object.entries({ cx: 22, cy: 22, r: 21, 'stroke-dasharray': length * sweep / 360 + ' ' + length, transform: 'rotate(' + arc + ' 22 22)' })) circle.setAttribute(k, v);
      ring.append(circle); button.append(ring);
    }
    return button;
  };
  const palette = () => h('span.palette');
  const controls = () => {
    frame.hidden = s.light;
    // How far the picture is turned as it is seen: a mirrored picture is turned the other way on the server.
    const turned = s.flip ? (360 - s.rotate) % 360 : s.rotate;
    const turn = (left) => {
      const seen = left ? 270 : 90;
      s.rotate = (s.rotate + (s.flip ? 360 - seen : seen)) % 360; s.turnedLeft = left; s.crop = whole();
      controls(); paint();
    };
    tools.replaceChildren(...(s.light
      ? [slider(t('Brightness'), 'brightness', 1, 0.01, svg('brightness_7'), 'bright'), slider(t('Contrast'), 'contrast', 1, 0.01, svg('contrast'), 'contrast'),
        slider(t('Colour'), 'saturation', 1, 0.01, palette(), 'colour'), slider(t('Cool'), 'warmth', 1, 0.01, svg('ac_unit'), 'cold')]
      : [slider(t('Straighten'), 'angle', 45, 0.5, svg('square_foot'), 'straight')]),
      h('div.etools', null,
        tool('', t('Rotate left'), false, () => turn(true), turned === 270 ? 180 : turned === 180 && s.turnedLeft ? 90 : null, 90, svg('rotate_left')),
        tool('', t('Rotate right'), false, () => turn(false), turned === 90 ? 270 : turned === 180 && !s.turnedLeft ? 0 : null, 90, svg('rotate_right')),
        tool('', t('Mirror'), false, () => { s.flip = !s.flip; s.angle = -s.angle; s.crop.x = 1 - s.crop.x - s.crop.w; controls(); paint(); }, s.flip ? 270 : null, 180, svg('flip')),
        tool('', t('Crop'), !s.light, () => { s.light = false; controls(); }, null, 0, svg('crop')),
        tool('.wide', t('Light and colour'), s.light, () => { s.light = true; controls(); }, null, 0, svg('brightness_7', 28), palette(), svg('ac_unit', 28))));
  };
  const reset = () => { Object.assign(s, { rotate: 0, flip: false, angle: 0, crop: whole(), brightness: 0, contrast: 0, saturation: 0, warmth: 0 }); controls(); paint(); };
  let close = null;
  const save = () => {
    const color = colorMatrix(s.brightness, s.contrast, s.saturation, s.warmth);
    const c = s.crop, cropped = c.x > 0.001 || c.y > 0.001 || c.w < 0.999 || c.h < 0.999;
    if (!s.rotate && !s.flip && !s.angle && !cropped && !color) return;
    const send = (mode) => {
      closeLayer();
      return whileSaving(saveButton, 'photo-edit', async () => {
        await api('POST', 'photos/' + encodeURIComponent(p.id) + '/edit', { mode, rotate: s.rotate, flip: s.flip, angle: s.angle, crop: cropped ? c : undefined, color: color || undefined });
        close();
        if (mode === 'overwrite') await forgetPictures(p.id);
        say(t('Saved.'));
        await saved();
      });
    };
    dialog(t('Overwriting cannot be undone.'), btn(t('Save as a copy'), () => send('copy')), btn(t('Overwrite the original'), () => send('overwrite'), true));
  };
  const saveButton = h('button.btn', { onclick: act(() => save()) }, t('Save'));
  controls(); paint();
  close = panel('', h('div.edit-bar', null, h('button.ereset', { onclick: act(reset) }, svg('restart_alt', 18), t('Reset')), saveButton),
    h('main.tagger.edit', null, h('div.edit-stage', null, stage), tools));
  // A page that fills the screen has a back arrow, not a cross.
  const back = tools.closest('.box').querySelector('.sub .c');
  back.replaceChildren(svg('arrow_back')); back.title = back.ariaLabel = t('Back');
}
// The file has changed: its pictures are fetched anew, past what the browser has kept.
async function forgetPictures(id) {
  const start = 'photos/' + encodeURIComponent(id) + '/';
  for (const key of [...pictures.keys()]) if (key.startsWith(start)) pictures.delete(key);
  for (const path of [thumb(id, 'small'), thumb(id), thumb(id, 'large'), start + 'original']) {
    await fetch(base + 'api/v1/' + path, { headers: token ? { 'X-SYNO-TOKEN': token } : {}, cache: 'reload' }).catch(() => {});
  }
}

// ---- the details under the large picture ----
const clock = (iso) => iso.slice(11, 16).replace(':', '.');
// What was typed under a photo and is not saved yet: the name of its file and its caption. Null is untouched.
const newName = (edits) => { const typed = (edits.name ?? '').trim(); return typed && typed !== edits.stem() ? typed : null; };
const newCaption = (edits) => (edits.caption !== null && edits.caption !== (edits.p.caption || '') ? edits.caption : null);
const photoEdits = (p) => ({ p, name: null, caption: null, stem: () => (p.name.lastIndexOf('.') > 0 ? p.name.slice(0, p.name.lastIndexOf('.')) : p.name) });
// Saves what was changed; true when something was.
async function saveEdits(edits) {
  const path = 'photos/' + encodeURIComponent(edits.p.id);
  const name = newName(edits), caption = newCaption(edits);
  if (caption !== null) {
    await api('POST', path + '/caption', { caption });
    edits.p.caption = caption;
  }
  if (name !== null) {
    await api('POST', path + '/name', { name });
    Object.assign(edits.p, await api('GET', path));
  }
  return name !== null || caption !== null;
}
function detailsList(p, symbolsRead, redrawn, edits) {
  const card = (run, ...kids) => h('div.card.detail-card', run ? { onclick: act(run) } : {}, ...kids);
  const link = (text) => h('span.link.right', null, text);
  const people = h('div.who');
  api('GET', 'photos/' + encodeURIComponent(p.id) + '/people').then((r) => people.replaceChildren(...[...new Set(r.items.map((t) => t.name).filter(Boolean))].map((n) => h('span.name', null, n)))).catch(() => {});
  // The tags of this photo, each with its whole name; the cross takes it off the photo.
  const tags = h('div.tagrow');
  const drawTags = (all, icons) => tags.replaceChildren(...(p.tags || []).map((name) => {
    const icon = all.find((x) => x.name.toLowerCase() === name.toLowerCase())?.icon;
    const remove = h('button', { title: t('Remove {0}', name), ariaLabel: t('Remove {0}', name), onclick: act(async () => {
      const r = await api('POST', 'tags/remove', { photo_ids: [p.id], tags: [name] });
      if ((r.failed || []).length) { say(t('The tag could not be saved.')); return; }
      Object.assign(p, await api('GET', 'photos/' + encodeURIComponent(p.id)));
      redrawn();
      loadPhotos();
    }) }, svg('close', 18));
    return h('span.owntag', { title: name }, icon && icons ? icons.icon(icon, 24) : h('span', null, name), remove);
  }), h('span.link', null, t('+ Add tags')));
  drawTags([], null);
  Promise.all([api('GET', 'tags'), symbolsRead]).then(([all, icons]) => drawTags(all, icons)).catch(() => {});

  const caption = field(t('Caption'), edits.caption ?? p.caption ?? '');
  caption.hidden = edits.caption === null || newCaption(edits) === null;
  const captionText = p.caption ? h('span.grow', null, p.caption) : link(t('+ Add a caption'));
  captionText.hidden = !caption.hidden;
  // The name of the file can be typed in after "Edit name".
  const name = field(t('File name'), edits.name ?? edits.stem());
  name.hidden = newName(edits) === null;
  const nameText = h('span.grow', null, edits.stem());
  const nameRow = h('div.daterow', { hidden: !name.hidden, onclick: () => { name.hidden = false; nameRow.hidden = true; name.focus(); } }, nameText, h('span.link', null, t('Edit name')));
  // Save shows only when something was changed.
  const save = act(async () => {
    if (!await saveEdits(edits)) return;
    edits.name = edits.caption = null;
    redrawn();
    loadPhotos();
  });
  const saveButton = saveBtn('photo-details', save);
  const saveBar = h('div.savebar', null, saveButton);
  const changed = () => { saveBar.hidden = newName(edits) === null && newCaption(edits) === null; };
  caption.oninput = () => { edits.caption = caption.value; changed(); };
  name.oninput = () => { edits.name = name.value; changed(); };
  caption.onkeydown = (e) => { if (e.key === 'Enter') saveButton.click(); };
  name.onkeydown = (e) => {
    if (e.key !== 'Enter') return;
    if (newName(edits) !== null) { saveButton.click(); return; }
    edits.name = null; name.value = edits.stem(); name.hidden = true; nameRow.hidden = false; changed();
  };
  changed();
  const when = day(p.taken_at) + ' • ' + clock(p.taken_at);
  return [h('div.details', null,
    card(() => addToAlbum([p.id]), svg('folder', 26), link(t('Move to album'))),
    card(() => peopleOnPhoto(p), svg('person', 26), people, h('span.link', null, t('+ Add person'))),
    card(() => addLocation([p.id]), svg('location_on', 26), p.place ? [h('span.grow', null, p.place), h('span.link', null, t('Adjust location'))] : link(t('+ Add a location'))),
    card(() => tagBox([p.id]), svg('sell', 26), tags),
    card(() => { caption.hidden = false; captionText.hidden = true; caption.focus(); }, svg('edit', 26), captionText, caption),
    h('div.card.datecard', null, h('div.daterow', { onclick: act(() => dateBox([p.id], p)) }, h('span.grow', null, when), h('span.link', null, t('Adjust date'))), nameRow, name, p.width ? h('span', null, Math.round(p.width * p.height / 1e6) + ' MP • ' + p.width + ' × ' + p.height) : null),
    card(() => copyPhoto(p.id), svg('content_copy', 26), link(t('Copy'))),
    card(() => bulk('photos/duplicate', { photo_ids: [p.id] }), svg('library_add', 26), link(t('Duplicate'))),
    card(() => downloadPhotos([p]), svg('download', 26), link(t('Download'))),
    convertsHeic && isHeic(p) ? card(() => convertToJpg([p]), link(t('Convert to jpg'))) : null,
    p.shared_in ? card(() => takeBack([p.id]), svg('close', 26), link(t('Take back sharing'))) : null), saveBar];
}

// ---- the large view ----
// A photo in a strip, in the shape of the photo or cropped, as chosen under Settings, View.
function stripThumb(q, current, run) {
  const button = h('button.ph' + (current ? '.cur' : ''), { title: q.name, onclick: run }, lazy(thumb(q.id, 'medium')));
  if (!store.get('stripcrop', false) && q.width > 0 && q.height > 0) {
    const shape = q.turn === 90 || q.turn === 270 ? q.height / q.width : q.width / q.height;
    button.style.width = (current ? 74 * shape + 6 : 64 * shape) + 'px';
  }
  return button;
}
// The header stays above the large view and the boxes; a press in it puts them away first (the owner, 2027-01-02).
document.addEventListener('click', (e) => {
  if (!e.target.closest?.('#page>header button:not(.me):not([aria-label="' + t('Menu') + '"])')) return;
  document.querySelector('.viewer>header>.c')?.click();
  if (document.querySelector('.box')) closeOver();
}, true);
function openViewer(list, at) {
  let side = '', edits = null;
  const view = h('div.viewer');
  document.querySelector('.viewer')?.remove();
  // Put away, or on to the next photo: what was typed is saved by itself.
  const leave = () => {
    const left = edits;
    edits = null;
    if (left) act(async () => { if (await saveEdits(left)) loadPhotos(); })();
  };
  const close = () => { leave(); view.remove(); document.removeEventListener('keydown', keys); };
  const keys = (e) => {
    if (!view.isConnected) { document.removeEventListener('keydown', keys); return; }
    if (layer.childElementCount || e.target.tagName === 'INPUT' || document.querySelector('.box.top')) return;
    if (e.key === 'Escape') { if (side) { side = ''; draw(); } else close(); }
    // The newest is at the right, as in the app.
    if (e.key === 'ArrowLeft') move(1);
    if (e.key === 'ArrowRight') move(-1);
  };
  const move = (by) => { if (at + by >= 0 && at + by < list.length) { at += by; draw(); } };
  // The strip leafs when it is dragged or wheeled: one photo for each thumbnail's width. It is drawn anew for every photo,
  // so the drag is followed on the view, which stays.
  let drag = null, leafed = false, rolled = 0;
  const step = 50;
  view.addEventListener('pointerdown', (e) => {
    leafed = false;
    if (!e.button && e.target.closest('.strip')) drag = { id: e.pointerId, x: e.clientX };
  });
  view.addEventListener('pointermove', (e) => {
    if (!drag || drag.id !== e.pointerId) return;
    if (!leafed) {
      if (Math.abs(e.clientX - drag.x) < 8) return;
      leafed = true;
      view.setPointerCapture(e.pointerId);
    }
    // The newest is at the right: pulling to the right brings the older ones to the middle.
    while (e.clientX - drag.x >= step) { drag.x += step; move(1); }
    while (drag.x - e.clientX >= step) { drag.x -= step; move(-1); }
  });
  view.addEventListener('pointerup', () => { drag = null; });
  view.addEventListener('pointercancel', () => { drag = null; });
  // A drag is not a press on the thumbnail where it ends.
  view.addEventListener('click', (e) => { if (leafed && e.detail) { leafed = false; e.stopPropagation(); } }, true);
  view.addEventListener('wheel', (e) => {
    if (!e.target.closest('.strip')) return;
    e.preventDefault();
    rolled += e.deltaX || e.deltaY;
    while (rolled >= step) { rolled -= step; move(1); }
    while (rolled <= -step) { rolled += step; move(-1); }
  }, { passive: false });
  const draw = () => {
    const p = list[at];
    if (edits && (!side || edits.p !== p)) leave();
    if (side) edits ||= photoEdits(p);
    store.set('viewed', [p.id, ...store.get('viewed', []).filter((x) => x !== p.id)].slice(0, 100));
    const pic = h('div.pic');
    const img = h('img', { alt: p.name });
    pic.append(holdPlace(img, p));
    Promise.resolve(isHeic(p) ? convertedUrl(p) : null).then((kept) => kept || picture(thumb(p.id, 'large'))).then((u) => { img.onload = null; img.src = u; img.classList.remove('wait'); })
      .catch(() => { img.remove(); if (p.media !== 'video') pic.append(h('p', null, t('This photo cannot be shown.'))); });
    const play = async (path, loop) => {
      const url = await picture(path);
      const video = h('video', { src: url, autoplay: true, loop, controls: !loop, playsInline: true });
      // A Live photo: the still stays alone until the video has a picture of its own, so nothing blinks.
      if (loop) { video.style.visibility = 'hidden'; video.onplaying = () => { video.style.visibility = ''; }; }
      video.onerror = () => say(t('This video cannot be played.'));
      pic.append(video);
      return video;
    };
    if (p.media === 'video') pic.append(round('play_arrow', t('Play'), () => play('photos/' + p.id + '/original')));
    // A Live photo plays, round and round, for as long as LIVE or the picture itself is held.
    let playing = null, holding = 0;
    const start = () => { playing ||= play('photos/' + p.id + '/live', true); };
    const stop = () => { clearTimeout(holding); if (playing) { playing.then((v) => v.remove()).catch(() => {}); playing = null; } };
    if (p.media === 'live') {
      const live = h('button.kind', null, 'LIVE');
      live.onpointerdown = start;
      live.onpointerup = live.onpointerleave = live.onpointercancel = stop;
      // A long touch must not open the browser's own menu.
      pic.oncontextmenu = (e) => e.preventDefault();
      pic.style.userSelect = pic.style.webkitUserSelect = pic.style.webkitTouchCallout = 'none';
      pic.append(live);
    }
    // The chosen one in the middle, with a half of the strip on each side. Each has the strip's height and the width
    // of its own shape, so that nothing of it is cut off.
    const thumbButton = (q) => stripThumb(q, q === p, () => { at = list.indexOf(q); draw(); });
    const half = (from, to) => h('div.half', null, list.slice(Math.max(0, from), Math.max(0, to)).map(thumbButton));
    const strip = h('div.strip', null, half(at - 9, at), thumbButton(p), half(at + 1, at + 10));
    const adjust = async (run) => { await run(); const fresh = await api('GET', 'photos/' + p.id); Object.assign(p, fresh); draw(); };
    const icon = (name, label, run) => h('button.free', { title: label, ariaLabel: label, onclick: act(run) }, svg(name, 24));
    const heart = icon(p.favorite ? 'favorite_fill' : 'favorite', t('Favourite'), () => adjust(() => api('POST', 'photos/favorite', { photo_ids: [p.id], favorite: !p.favorite })));
    if (p.favorite) heart.classList.add('on');
    const bar = h('div.vbar', null,
      icon('share', t('Share'), () => shareBox([p.id])),
      h('div.middle', null, heart,
        icon('person', t('Add person'), () => peopleOnPhoto(p)),
        icon('crop', t('Edit'), () => editPicture(p, async () => { await loadPhotos(); const fresh = await api('GET', 'photos/' + p.id); Object.assign(p, fresh); draw(); }))),
      icon('delete', t('Delete'), () => deleteBox([p.id], () => { if (list[at] === p) list.splice(at, 1); if (!list.length) close(); else { at = Math.min(at, list.length - 1); draw(); } })));
    const when = new Date(p.taken_at).toLocaleDateString(LOCALE, { day: 'numeric', month: 'long', timeZone: 'UTC' });
    // A swipe up on the picture (or the wheel) shows the details, a swipe down puts them away.
    const show = (on) => { if (!!side !== on) { side = on ? 'info' : ''; draw(); } };
    let from = null;
    // Zoom as in the app: a pinch both ways, a double tap in and out again, and one finger moves the zoomed picture.
    let zoom = 1, x = 0, y = 0, moved = 0, tapped = null;
    const fingers = new Map();
    const place = () => {
      const w = img.clientWidth * (zoom - 1) / 2, h2 = img.clientHeight * (zoom - 1) / 2;
      x = Math.max(-w, Math.min(w, x));
      y = Math.max(-h2, Math.min(h2, y));
      for (const b of pic.querySelectorAll('button')) b.style.visibility = zoom > 1 ? 'hidden' : '';
      for (const e of pic.querySelectorAll('img, video:not([controls])')) e.style.transform = zoom > 1 ? 'translate(' + x + 'px,' + y + 'px) scale(' + zoom + ')' : '';
    };
    // Zooming fetches more pixels, and the picture changes to them when they are there.
    let sharp = false;
    const sharpen = () => {
      if (sharp || zoom <= 1 || p.media === 'video' || img.classList.contains('wait')) return;
      sharp = true;
      sharpUrl(p).then((u) => { const next = new Image(); next.src = u; return next.decode().then(() => { if (img.isConnected) img.src = u; }); }).catch(() => {});
    };
    const zoomTo = (to) => { zoom = Math.max(1, Math.min(5, to)); place(); sharpen(); };
    const apart = () => { const [a, b] = [...fingers.values()]; return Math.hypot(a.x - b.x, a.y - b.y); };
    pic.onpointerdown = (e) => {
      if (e.button || e.target.closest('button, video[controls]')) return;
      pic.setPointerCapture(e.pointerId);
      fingers.set(e.pointerId, { x: e.clientX, y: e.clientY });
      if (fingers.size === 1) { from = { x: e.clientX, y: e.clientY }; moved = 0; } else from = null;
      clearTimeout(holding);
      // Held still: it plays, and letting go is then neither a tap nor a swipe.
      if (p.media === 'live' && from) holding = setTimeout(() => { if (from && moved < 10) { from = null; start(); } }, 500);
    };
    pic.onpointermove = (e) => {
      const was = fingers.get(e.pointerId);
      if (!was) return;
      const before = fingers.size > 1 ? apart() : 0;
      fingers.set(e.pointerId, { x: e.clientX, y: e.clientY });
      const dx = e.clientX - was.x, dy = e.clientY - was.y;
      moved += Math.hypot(dx, dy);
      if (moved >= 10) clearTimeout(holding);
      if (before) { x += dx / 2; y += dy / 2; zoomTo(zoom * apart() / before); }
      else if (zoom > 1) { x += dx; y += dy; place(); }
    };
    pic.onpointerup = (e) => {
      stop();
      if (!fingers.delete(e.pointerId) || !from) return;
      const dx = e.clientX - from.x, dy = e.clientY - from.y;
      from = null;
      if (moved < 10) {
        if (tapped && e.timeStamp - tapped.at < 300 && Math.hypot(e.clientX - tapped.x, e.clientY - tapped.y) < 30) {
          tapped = null;
          x = y = 0;
          zoomTo(zoom > 1 ? 1 : 2);
        } else tapped = { at: e.timeStamp, x: e.clientX, y: e.clientY };
      } else if (zoom === 1 && Math.abs(dy) > 48 && Math.abs(dy) > Math.abs(dx)) show(dy < 0);
      else if (zoom === 1 && Math.abs(dx) > 48) move(dx > 0 ? 1 : -1);
    };
    pic.onpointercancel = (e) => { stop(); fingers.delete(e.pointerId); from = null; };
    img.draggable = false;
    // A pinch on a trackpad arrives as the wheel with Ctrl.
    pic.onwheel = (e) => {
      if (!e.deltaY) return;
      if (e.ctrlKey) { e.preventDefault(); zoomTo(zoom * Math.exp(-e.deltaY / 100)); }
      else if (zoom === 1) show(e.deltaY > 0);
    };
    if (side && p.screenshot) pic.append(h('span.shot', null, t('Screenshot')));
    afterChange = async () => { const fresh = await api('GET', 'photos/' + p.id).catch(() => null); if (fresh) { Object.assign(p, fresh); draw(); } };
    // Without a position there is nothing to show on a map, only the photos of that name.
    const words = h('span', null, p.place);
    if (p.place) placeWords(p, () => words.isConnected).then((text) => { words.textContent = text; });
    view.classList.toggle('open', !!side);
    view.replaceChildren(
      h('header', null, round('arrow_back', t('Back'), close), h('span.when', null, when)),
      h('div.vw', null, p.place ? h('div.where', { role: 'button', tabIndex: 0, onclick: act(() => { close(); return hasPosition(p) ? showPhotoPlace(p) : showNamedPlace(p.place); }) }, svg('location_on', 18), words) : null, h('div.stage', null, pic)),
      ...(side ? detailsList(p, symbols(), draw, edits) : [strip]), bar);
  };
  document.body.insertBefore(view, layer);
  document.addEventListener('keydown', keys);
  draw();
}

let resize = 0;
addEventListener('resize', () => { clearTimeout(resize); resize = setTimeout(() => { if (me && state.tab === 'photos' && state.view === 'actual' && !layer.childElementCount) refresh(); }, 200); });
// A server that cannot be reached is asked again every few seconds, and said only once.
const startWeb = (quiet) => showStart().catch((e) => {
  if (!quiet) say(e.message);
  if (e instanceof TypeError) setTimeout(() => startWeb(true), 3000);
});
startWeb();
})();

// Every dropdown opens our own list: narrower than the field, its sides where the straight line of the field begins, and a
// blue line round the chosen one. The select stays as the field, so its value and events work as before.
(() => {
  let list = null, owner = null;
  const close = () => { if (list) list.remove(); if (owner) owner.classList.remove('open'); list = owner = null; };
  const open = (select) => {
    const same = owner === select;
    close();
    if (same || select.disabled) return;
    const box = select.getBoundingClientRect();
    owner = select;
    select.classList.add('open');
    list = document.createElement('div');
    list.className = 'ddl';
    list.setAttribute('role', 'listbox');
    for (const option of select.options) {
      const line = document.createElement('button');
      line.type = 'button';
      line.setAttribute('role', 'option');
      line.setAttribute('aria-selected', String(option.selected));
      line.textContent = option.textContent;
      line.disabled = option.disabled;
      line.onclick = () => {
        close();
        if (select.value !== option.value) {
          select.value = option.value;
          select.dispatchEvent(new Event('input', { bubbles: true }));
          select.dispatchEvent(new Event('change', { bubbles: true }));
        }
        select.focus();
      };
      list.append(line);
    }
    list.style.left = box.left + 22 + 'px';
    list.style.minWidth = Math.max(box.width - 44, 0) + 'px';
    (select.closest('dialog') || document.body).append(list);
    const room = window.innerHeight - box.bottom - 12;
    list.style.maxHeight = Math.max(room, 180) + 'px';
    list.style.top = (room < 180 ? Math.max(box.top - list.offsetHeight - 4, 8) : box.bottom + 4) + 'px';
    const chosen = list.querySelector('[aria-selected=true]');
    if (chosen) chosen.focus();
  };
  const hit = (e) => e.target.closest && e.target.closest('select');
  const press = (e) => { const select = hit(e); if (select) { e.preventDefault(); open(select); } else if (list && !list.contains(e.target)) close(); };
  document.addEventListener('mousedown', press);
  // A touch screen opens its own wheel unless the touch itself is taken.
  let moved = false;
  document.addEventListener('touchstart', () => { moved = false; }, { passive: true });
  document.addEventListener('touchmove', () => { moved = true; }, { passive: true });
  document.addEventListener('touchend', (e) => { if (!moved) press(e); }, { passive: false });
  document.addEventListener('keydown', (e) => {
    if (e.key === 'Escape' && list) { e.stopPropagation(); close(); return; }
    const select = hit(e);
    if (select && ['Enter', ' ', 'ArrowDown', 'ArrowUp'].includes(e.key)) { e.preventDefault(); open(select); }
  }, true);
  window.addEventListener('resize', close);
  document.addEventListener('scroll', (e) => { if (list && e.target !== list) close(); }, true);
})();
