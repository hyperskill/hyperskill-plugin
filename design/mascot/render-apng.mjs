#!/usr/bin/env node
// Renders the animated mascot SVGs into animated PNGs (APNG) with a transparent background.
//
//   node render-apng.mjs                       -> every mascot-*.svg here into mascot-*.apng, 256x256, 30 frames a second
//   node render-apng.mjs --svg mascot-wink.svg --size 512 --fps 25 --out big.apng
//   node render-apng.mjs --frames frames       -> also keeps every frame as frames/mascot-wink/frame-000.png ...
//   node render-apng.mjs --svg mascot-wink.svg --times 0,1.3 --frames stills   -> only these stills, no APNG
//   node render-apng.mjs --svg mascot-head.svg --size 64   -> a still SVG into mascot-head-64.png
//
// Needs Node 22 or newer and an installed Chrome, Edge or Chromium: set CHROME_PATH if it is not found.
// No npm packages and no FFmpeg: the browser is driven over the DevTools protocol, and the APNG is written here.
// The animations, CSS and SMIL, are paused and set to each frame's time, so the frames don't depend on how fast the
// machine is.

import { spawn, execFileSync } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { basename, dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { crc32, deflateSync, inflateSync } from 'node:zlib';

const here = dirname(fileURLToPath(import.meta.url));
const args = parseArgs(process.argv.slice(2));
const svgPaths = args.svg ? [resolve(args.svg)]
  : readdirSync(here).filter(n => /^mascot-.+\.svg$/.test(n)).sort().map(n => join(here, n));
if (!svgPaths.length) throw new Error(`No mascot-*.svg in ${here}`);
if (svgPaths.length > 1 && (args.out || args.times)) throw new Error('--out and --times need one --svg');
const [width, height = width] = String(args.size ?? '256').split('x').map(Number);
const fps = Number(args.fps ?? 30);
const framesDir = args.frames ? resolve(args.frames) : null;
const stillTimes = args.times ? String(args.times).split(',').map(Number) : null;

const browserPath = findBrowser();
const profile = mkdtempSync(join(tmpdir(), 'mascot-render-'));
const browser = spawn(browserPath, [
  '--headless=new', '--disable-gpu', '--hide-scrollbars', '--no-first-run', '--no-default-browser-check',
  '--disable-extensions', '--remote-debugging-port=0', `--user-data-dir=${profile}`, 'about:blank',
], { stdio: 'ignore' });

try {
  const cdp = await connect(await devToolsUrl(profile));
  const { targetId } = await cdp.send('Target.createTarget', { url: 'about:blank' });
  const { sessionId } = await cdp.send('Target.attachToTarget', { targetId, flatten: true });
  const page = (method, params) => cdp.send(method, params, sessionId);

  await page('Page.enable');
  await page('Emulation.setDeviceMetricsOverride', { width, height, deviceScaleFactor: 1, mobile: false });
  await page('Emulation.setDefaultBackgroundColorOverride', { color: { r: 0, g: 0, b: 0, a: 0 } });
  await page('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-reduced-motion', value: 'no-preference' }] });
  for (const svgPath of svgPaths) await render(cdp, sessionId, page, svgPath);
  await cdp.send('Browser.close').catch(() => {});
  cdp.close();
} finally {
  browser.kill();
  await new Promise(r => setTimeout(r, 300));
  rmSync(profile, { recursive: true, force: true, maxRetries: 5 });
}

async function render(cdp, sessionId, page, svgPath) {
  const name = basename(svgPath, '.svg');
  const outPath = resolve(args.out ?? svgPath.replace(/\.svg$/, '.apng'));
  // With several SVGs each one keeps its frames in a folder of its own
  const frameDir = framesDir && svgPaths.length > 1 ? join(framesDir, name) : framesDir;

  const loaded = cdp.once('Page.loadEventFired', sessionId);
  await page('Page.navigate', { url: pathToFileURL(svgPath).href });
  await loaded;

  // CSS animations and SMIL ones (<animate> and the like) are both paused and moved to each frame's time
  const info = await evaluate(page, `(() => {
    const css = document.getAnimations();
    css.forEach(a => a.pause());
    const svg = document.documentElement;
    if (svg.pauseAnimations) svg.pauseAnimations();
    const smil = [...document.querySelectorAll('animate, animateTransform, animateMotion, set')];
    const seconds = v => /ms$/.test(v) ? parseFloat(v) : /s$/.test(v) ? parseFloat(v) * 1000 : parseFloat(v) * 1000;
    const durations = css.map(a => Number(a.effect.getTiming().duration) || 0)
      .concat(smil.map(a => seconds(a.getAttribute('dur') || '0') || 0));
    return { count: css.length + smil.length, duration: Math.max(0, ...durations) };
  })()`);
  if (!info.count || !info.duration) {
    // A still picture, such as the head icons: skipped when every SVG is rendered, a PNG when it is asked for by name
    if (svgPaths.length > 1) { console.log(`${svgPath}: not animated, skipped`); return; }
    const png = resolve(args.out ?? svgPath.replace(/\.svg$/, `-${width}.png`));
    const { data } = await page('Page.captureScreenshot', { format: 'png', fromSurface: true });
    writeFileSync(png, Buffer.from(data, 'base64'));
    console.log(`${png}: ${width}x${height}, not animated`);
    return;
  }

  const capture = async (ms) => {
    await evaluate(page, `(async () => {
      document.getAnimations().forEach(a => { a.currentTime = ${ms}; });
      const svg = document.documentElement;
      if (svg.setCurrentTime) svg.setCurrentTime(${ms} / 1000);
      await new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)));
    })()`);
    const { data } = await page('Page.captureScreenshot', { format: 'png', fromSurface: true });
    return Buffer.from(data, 'base64');
  };

  if (frameDir) mkdirSync(frameDir, { recursive: true });
  if (stillTimes) {
    for (const s of stillTimes) {
      const file = join(frameDir ?? here, `still-${s.toFixed(2)}s.png`);
      writeFileSync(file, await capture(s * 1000));
      console.log(file);
    }
  } else {
    const count = Math.max(1, Math.round(info.duration / 1000 * fps));
    const frames = [];
    for (let i = 0; i < count; i++) {
      const png = await capture(i * info.duration / count);
      if (frameDir) writeFileSync(join(frameDir, `frame-${String(i).padStart(3, '0')}.png`), png);
      // Whole milliseconds that add up to the loop exactly
      const delay = Math.round((i + 1) * info.duration / count) - Math.round(i * info.duration / count);
      frames.push({ ...decodePng(png), delay });
    }
    const apng = encodeApng(frames);
    writeFileSync(outPath, apng);
    console.log(`${outPath}: ${frames.length} frames, ${width}x${height}, ${info.duration}ms loop, ${(apng.length / 1024).toFixed(0)} KiB`);
  }
}

function parseArgs(list) {
  const out = {};
  for (let i = 0; i < list.length; i++) {
    const m = list[i].match(/^--([\w-]+)(?:=(.*))?$/);
    if (!m) throw new Error(`Unknown argument ${list[i]}`);
    out[m[1]] = m[2] ?? list[++i];
  }
  return out;
}

function findBrowser() {
  if (process.env.CHROME_PATH) return process.env.CHROME_PATH;
  const candidates = {
    win32: [
      `${process.env['PROGRAMFILES(X86)']}\\Microsoft\\Edge\\Application\\msedge.exe`,
      `${process.env.PROGRAMFILES}\\Google\\Chrome\\Application\\chrome.exe`,
      `${process.env.LOCALAPPDATA}\\Google\\Chrome\\Application\\chrome.exe`,
      `${process.env.PROGRAMFILES}\\Microsoft\\Edge\\Application\\msedge.exe`,
    ],
    darwin: [
      '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
      '/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge',
      '/Applications/Chromium.app/Contents/MacOS/Chromium',
    ],
  }[process.platform] ?? [];
  for (const c of candidates) if (existsSync(c)) return c;
  for (const name of ['google-chrome', 'google-chrome-stable', 'chromium', 'chromium-browser', 'microsoft-edge']) {
    try { return execFileSync('which', [name], { encoding: 'utf8' }).trim(); } catch { /* next */ }
  }
  throw new Error('No Chrome, Edge or Chromium found: set CHROME_PATH');
}

async function devToolsUrl(dir) {
  const file = join(dir, 'DevToolsActivePort');
  for (let i = 0; i < 150; i++) {
    if (existsSync(file)) {
      const [port, path] = readFileSync(file, 'utf8').trim().split('\n');
      if (port && path) return `ws://127.0.0.1:${port}${path}`;
    }
    await new Promise(r => setTimeout(r, 100));
  }
  throw new Error('The browser did not open its DevTools port');
}

async function connect(url) {
  const ws = new WebSocket(url);
  await new Promise((ok, fail) => { ws.onopen = ok; ws.onerror = () => fail(new Error(`Cannot connect to ${url}`)); });
  let id = 0;
  const pending = new Map();
  const waiters = [];
  ws.onmessage = ({ data }) => {
    const msg = JSON.parse(data);
    if (msg.id && pending.has(msg.id)) {
      const { ok, fail } = pending.get(msg.id);
      pending.delete(msg.id);
      msg.error ? fail(new Error(`${msg.error.message} ${msg.error.data ?? ''}`)) : ok(msg.result);
    } else if (msg.method) {
      for (const w of [...waiters]) {
        if (w.method === msg.method && w.sessionId === msg.sessionId) { waiters.splice(waiters.indexOf(w), 1); w.ok(msg.params); }
      }
    }
  };
  return {
    send: (method, params = {}, sessionId) => new Promise((ok, fail) => {
      const msgId = ++id;
      pending.set(msgId, { ok, fail });
      ws.send(JSON.stringify({ id: msgId, method, params, ...(sessionId ? { sessionId } : {}) }));
    }),
    once: (method, sessionId) => new Promise(ok => waiters.push({ method, sessionId, ok })),
    close: () => ws.close(),
  };
}

async function evaluate(page, expression) {
  const { result, exceptionDetails } = await page('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true });
  if (exceptionDetails) throw new Error(exceptionDetails.exception?.description ?? exceptionDetails.text);
  return result.value;
}

// PNG: only what the browser writes, 8 bits a channel, RGB or RGBA, not interlaced
function decodePng(buf) {
  let pos = 8, w, h, type;
  const idat = [];
  while (pos < buf.length) {
    const len = buf.readUInt32BE(pos), name = buf.toString('latin1', pos + 4, pos + 8), body = buf.subarray(pos + 8, pos + 8 + len);
    if (name === 'IHDR') {
      w = body.readUInt32BE(0); h = body.readUInt32BE(4); type = body[9];
      if (body[8] !== 8 || (type !== 6 && type !== 2) || body[12] !== 0) throw new Error('Unexpected PNG format from the browser');
    } else if (name === 'IDAT') idat.push(body);
    pos += 12 + len;
  }
  const bpp = type === 6 ? 4 : 3, stride = w * bpp, raw = inflateSync(Buffer.concat(idat));
  const rgba = Buffer.alloc(w * h * 4);
  let prev = Buffer.alloc(stride);
  for (let y = 0; y < h; y++) {
    const filter = raw[y * (stride + 1)];
    const line = Buffer.from(raw.subarray(y * (stride + 1) + 1, (y + 1) * (stride + 1)));
    for (let x = 0; x < stride; x++) {
      const a = x >= bpp ? line[x - bpp] : 0, b = prev[x], c = x >= bpp ? prev[x - bpp] : 0;
      line[x] = (line[x] + [0, a, b, (a + b) >> 1, paeth(a, b, c)][filter]) & 255;
    }
    for (let x = 0; x < w; x++) {
      line.copy(rgba, (y * w + x) * 4, x * bpp, x * bpp + bpp);
      if (bpp === 3) rgba[(y * w + x) * 4 + 3] = 255;
    }
    prev = line;
  }
  return { width: w, height: h, rgba };
}

function paeth(a, b, c) {
  const p = a + b - c, pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c);
  return pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
}

// APNG: the first frame is the whole picture; every next one is only the rectangle that changed, written over it.
// A frame identical to the previous one only makes the previous one last longer.
function encodeApng(frames) {
  const { width: w, height: h } = frames[0];
  const parts = [];
  let prev = null;
  for (const f of frames) {
    const box = prev ? changedBox(prev, f.rgba, w, h) : { x: 0, y: 0, w, h };
    if (!box) { parts[parts.length - 1].delay += f.delay; continue; }
    parts.push({ ...box, delay: f.delay, data: deflateSync(filtered(f.rgba, w, box), { level: 9 }) });
    prev = f.rgba;
  }
  const chunks = [chunk('IHDR', Buffer.concat([u32(w, h), Buffer.from([8, 6, 0, 0, 0])]))];
  chunks.push(chunk('acTL', u32(parts.length, 0)));
  let seq = 0;
  parts.forEach((p, i) => {
    const fctl = Buffer.alloc(26);
    fctl.writeUInt32BE(seq++, 0); fctl.writeUInt32BE(p.w, 4); fctl.writeUInt32BE(p.h, 8);
    fctl.writeUInt32BE(p.x, 12); fctl.writeUInt32BE(p.y, 16);
    fctl.writeUInt16BE(p.delay, 20); fctl.writeUInt16BE(1000, 22);
    fctl[24] = 0; fctl[25] = 0; // keep the canvas, replace the rectangle (transparent pixels included)
    chunks.push(chunk('fcTL', fctl));
    chunks.push(i === 0 ? chunk('IDAT', p.data) : chunk('fdAT', Buffer.concat([u32(seq++), p.data])));
  });
  chunks.push(chunk('IEND', Buffer.alloc(0)));
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), ...chunks]);
}

function changedBox(a, b, w, h) {
  let x0 = w, y0 = h, x1 = -1, y1 = -1;
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const i = (y * w + x) * 4;
      if (a[i] !== b[i] || a[i + 1] !== b[i + 1] || a[i + 2] !== b[i + 2] || a[i + 3] !== b[i + 3]) {
        if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y;
      }
    }
  }
  return x1 < 0 ? null : { x: x0, y: y0, w: x1 - x0 + 1, h: y1 - y0 + 1 };
}

// The rows of the rectangle, each with the PNG filter that leaves the smallest numbers
function filtered(rgba, w, box) {
  const stride = box.w * 4, out = Buffer.alloc((stride + 1) * box.h);
  let prev = Buffer.alloc(stride);
  for (let y = 0; y < box.h; y++) {
    const start = ((box.y + y) * w + box.x) * 4, line = rgba.subarray(start, start + stride);
    let best = null, bestSum = Infinity, bestType = 0;
    for (let type = 0; type < 5; type++) {
      const cand = Buffer.alloc(stride);
      let sum = 0;
      for (let x = 0; x < stride; x++) {
        const a = x >= 4 ? line[x - 4] : 0, b = prev[x], c = x >= 4 ? prev[x - 4] : 0;
        const v = (line[x] - [0, a, b, (a + b) >> 1, paeth(a, b, c)][type]) & 255;
        cand[x] = v; sum += v < 128 ? v : 256 - v;
      }
      if (sum < bestSum) { bestSum = sum; best = cand; bestType = type; }
    }
    out[y * (stride + 1)] = bestType;
    best.copy(out, y * (stride + 1) + 1);
    prev = line;
  }
  return out;
}

function u32(...values) {
  const nums = values.flat();
  const buf = Buffer.alloc(nums.length * 4);
  nums.forEach((v, i) => buf.writeUInt32BE(v, i * 4));
  return buf;
}

function chunk(name, body) {
  const head = Buffer.alloc(8);
  head.writeUInt32BE(body.length, 0);
  head.write(name, 4, 'latin1');
  const crc = Buffer.alloc(4);
  crc.writeUInt32BE(crc32(Buffer.concat([head.subarray(4), body])) >>> 0, 0);
  return Buffer.concat([head, body, crc]);
}
