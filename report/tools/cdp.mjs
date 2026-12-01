// Minimal headless-Chrome driver over the DevTools protocol (Node's built-in fetch + WebSocket).
// Uses a throwaway profile folder, never the user's own Chrome profile.
import { spawn } from 'node:child_process';
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const CHROME = 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const sleep = ms => new Promise(r => setTimeout(r, ms));

export async function launch(port = 9333) {
  const profile = mkdtempSync(join(tmpdir(), 'report-chrome-'));
  const proc = spawn(CHROME, ['--headless=new', `--remote-debugging-port=${port}`, `--user-data-dir=${profile}`,
    '--hide-scrollbars', '--allow-file-access-from-files', '--no-first-run', '--no-default-browser-check', '--disable-gpu', 'about:blank'], { stdio: 'ignore' });
  for (let i = 0; i < 50; i++) {
    try { await fetch(`http://127.0.0.1:${port}/json/version`); break; } catch { await sleep(200); }
  }
  const close = () => { try { proc.kill(); } catch {} setTimeout(() => { try { rmSync(profile, { recursive: true, force: true }); } catch {} }, 1500); };
  return { port, close };
}

export async function page(chrome) {
  const res = await fetch(`http://127.0.0.1:${chrome.port}/json/new?about:blank`, { method: 'PUT' });
  const target = await res.json();
  const ws = new WebSocket(target.webSocketDebuggerUrl);
  await new Promise((ok, fail) => { ws.onopen = ok; ws.onerror = fail; });
  let id = 0;
  const pending = new Map();
  const listeners = [];
  ws.onmessage = ev => {
    const msg = JSON.parse(ev.data);
    if (msg.id && pending.has(msg.id)) {
      const { ok, fail } = pending.get(msg.id);
      pending.delete(msg.id);
      msg.error ? fail(new Error(msg.error.message)) : ok(msg.result);
    } else if (msg.method) {
      listeners.forEach(l => l(msg));
    }
  };
  const send = (method, params = {}) => new Promise((ok, fail) => {
    const n = ++id;
    pending.set(n, { ok, fail });
    ws.send(JSON.stringify({ id: n, method, params }));
  });
  await send('Page.enable');
  await send('Runtime.enable');
  const p = {
    send,
    async viewport(width, height, scale = 2, mobile = false) {
      await send('Emulation.setDeviceMetricsOverride', { width, height, deviceScaleFactor: scale, mobile });
    },
    async goto(url, settle = 1500) {
      const loaded = new Promise(ok => {
        const l = msg => { if (msg.method === 'Page.loadEventFired') { listeners.splice(listeners.indexOf(l), 1); ok(); } };
        listeners.push(l);
      });
      await send('Page.navigate', { url });
      await Promise.race([loaded, sleep(15000)]);
      await sleep(settle);
    },
    async eval(expression) {
      const r = await send('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true });
      if (r.exceptionDetails) throw new Error('eval: ' + (r.exceptionDetails.exception?.description || r.exceptionDetails.text));
      return r.result.value;
    },
    async shot(file, opts = {}) {
      const params = { format: opts.format || 'jpeg', quality: opts.quality || 88, captureBeyondViewport: !!(opts.full || opts.clip) };
      if (opts.clip) params.clip = { ...opts.clip, scale: 1 };
      if (opts.full) {
        const m = await send('Page.getLayoutMetrics');
        params.clip = { x: 0, y: 0, width: m.cssContentSize.width, height: Math.min(m.cssContentSize.height, opts.maxHeight || 4000), scale: 1 };
      }
      const r = await send('Page.captureScreenshot', params);
      writeFileSync(file, Buffer.from(r.data, 'base64'));
    },
    async pdf(file, opts = {}) {
      const r = await send('Page.printToPDF', {
        paperWidth: 8.27, paperHeight: 11.69, printBackground: true, preferCSSPageSize: true,
        displayHeaderFooter: !!opts.footer, headerTemplate: '<span></span>', footerTemplate: opts.footer || '<span></span>',
        marginTop: 0, marginBottom: 0, marginLeft: 0, marginRight: 0, generateDocumentOutline: false, ...opts.extra
      });
      writeFileSync(file, Buffer.from(r.data, 'base64'));
    },
    close() { ws.close(); }
  };
  return p;
}

export { sleep };
