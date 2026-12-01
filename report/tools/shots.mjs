// Captures the report's screenshots from the running app (http://localhost:8080) with headless Chrome.
// Usage: node tools/shots.mjs <phase>   phases: setup, main, flows, mobile, errors
import { launch, page, sleep } from './cdp.mjs';
import { mkdirSync, writeFileSync, readFileSync, existsSync } from 'node:fs';

const BASE = 'http://localhost:8080';
const OUT = 'shots';
mkdirSync(OUT, { recursive: true });
const phase = process.argv[2] || 'main';
const STATE = 'build/state.json';
const state = existsSync(STATE) ? JSON.parse(readFileSync(STATE, 'utf8')) : {};
const save = () => writeFileSync(STATE, JSON.stringify(state, null, 1));

// Helpers that run inside the page.
const HELPERS = `
window.__csrf = async () => {
  const t = await (await fetch('/login', { credentials: 'same-origin' })).text();
  return new DOMParser().parseFromString(t, 'text/html').querySelector('input[name=_csrf]').value;
};
window.__signIn = async (fields) => {
  const csrf = await __csrf();
  const r = await fetch('/demo-login', { method: 'POST', body: new URLSearchParams(Object.assign({ _csrf: csrf }, fields)) });
  return r.url;
};
window.__metaCsrf = async (path) => {
  const t = await (await fetch(path || '/tower')).text();
  return new DOMParser().parseFromString(t, 'text/html').querySelector('meta[name=_csrf]').content;
};
window.__api = async (method, url, body) => {
  const csrf = await __metaCsrf();
  const r = await fetch(url, { method, headers: { 'Content-Type': 'application/json', 'X-CSRF-TOKEN': csrf, 'Accept': 'application/json' }, body: body ? JSON.stringify(body) : undefined });
  return r.status;
};
window.__form = async (url, fields, csrfPage) => {
  const csrf = await __metaCsrf(csrfPage);
  const r = await fetch(url, { method: 'POST', headers: { 'Accept': 'application/json', 'X-CSRF-TOKEN': csrf, 'Content-Type': 'application/x-www-form-urlencoded' }, body: new URLSearchParams(fields) });
  return r.status + ' ' + (r.ok ? '' : (await r.text()).slice(0, 200));
};
window.__parse = s => new DOMParser().parseFromString(s, 'text/html');
`;

const chrome = await launch();
const p = await page(chrome);
const desktop = () => p.viewport(1440, 900, 1.5);
const go = async (path, settle = 2500) => { await p.goto(BASE + path, settle); await p.eval(HELPERS); };
const as = async (fields) => { await go('/login', 500); await p.eval(`__signIn(${JSON.stringify(fields)})`); };
const shot = (name, opts) => p.shot(`${OUT}/${name}.jpg`, opts);

try {
  await desktop();

  if (phase === 'setup') {
    // A clean demo day, running at 30x so trucks spread out and new trips are dispatched.
    await go('/login', 500);
    const reset = await p.eval(`(async () => { const csrf = await __csrf(); const r = await fetch('/demo-reset', { method: 'POST', body: new URLSearchParams({ _csrf: csrf }) }); return r.status; })()`);
    console.log('reset', reset);
    await as({ as: 'dispatcher' });
    await go('/tower', 500);
    console.log('speed', await p.eval(`__api('POST', '/api/sim/speed', { speed: 30 })`), 'resume', await p.eval(`__api('POST', '/api/sim/resume')`));
  }

  if (phase === 'main') {
    // Sign-in page: the demo tab, then with the driver picker open.
    await go('/login', 1200);
    await shot('01-signin');
    await p.eval(`document.querySelectorAll('details.demo-pick')[1].open = true; 1`);
    await sleep(300);
    await shot('02-signin-drivers');
    await p.eval(`document.querySelectorAll('details.demo-pick')[1].open = false; document.querySelectorAll('details.demo-pick')[0].open = true; 1`);
    await sleep(300);
    await shot('03-signin-warehouses');

    // Control tower overview.
    await as({ as: 'dispatcher' });
    await go('/tower', 6000);
    await shot('04-tower');
  }

  // ---- helpers for the later phases
  const ev = e => p.eval(e);
  const click = async (sel, settle = 2500) => { await ev(`(document.querySelector(${JSON.stringify(sel)}) || (()=>{throw new Error('no ${'${'}sel}')})()).click(); 1`); await sleep(settle); await ev(HELPERS); };
  const submitForm = async (js, settle = 2500) => { await ev(`(() => { ${js} })(); 1`); await sleep(settle); await ev(HELPERS); };
  const step = async (name, fn) => { const id = name.slice(0, 2); if (!process.env.FORCE && (await import('node:fs')).readdirSync(OUT).some(f => f.startsWith(id + '-'))) { console.log('skip', name); return; } try { await fn(); console.log('ok', name); } catch (e) { console.log('FAIL', name, e.message); } };
  const loginAs = async (sel) => { await go('/login', 800); await click(sel, 2500); };
  const firstLink = (path, re) => ev(`(async () => { const h = await (await fetch(${JSON.stringify(path)})).text(); const m = h.match(${re}); return m ? m[1] : null; })()`);


  if (phase === 'analytics') {
    await loginAs('button[name=as][value=dispatcher]');
    await p.viewport(1440, 2300, 1.5);
    await go('/analytics', 7000);
    await shot('18-analytics');
    await desktop();
  }

  if (phase === 'people') {
    await loginAs('button[name=as][value=dispatcher]');
    const info = await ev(`(async () => {
      const d = __parse(await (await fetch('/shipments?status=OUT_FOR_DELIVERY')).text());
      const a = [...d.querySelectorAll('a[href^="/shipments/"]')].find(a => /^.shipments.[0-9]+$/.test(a.getAttribute('href'))); const href = a.getAttribute('href');
      const s = __parse(await (await fetch(href)).text());
      const dd = [...s.querySelectorAll('dt')].reduce((m, dt) => (m[dt.textContent.trim()] = dt.nextElementSibling?.textContent.trim(), m), {});
      return JSON.stringify({ href, n: a.textContent.trim(), dd });
    })()`);
    const sh = JSON.parse(info); console.log(sh);
    state.ship = sh; save();
    const pin = sh.dd['PIN code'];
    const wrongPin = pin === '111111' ? '222222' : '111111';

    // 4.3 booking: valid, then 4.4 refused (deadline already passed).
    await step('28 booked', async () => {
      await go('/shipments/new', 2500);
      await submitForm(`const f = document.querySelector('form.grid-2');
        const set = (n, v) => { f.querySelector('[name=' + n + ']').value = v; };
        set('recipientName', 'Harpreet Gill'); set('destName', 'Moga — Gill Agro Store'); set('destAddress', 'Main Bazaar, Moga');
        set('destPin', '142001'); set('weightKg', '180'); set('destLat', '30.8165'); set('destLng', '75.1717');
        f.requestSubmit();`, 3000);
      await shot('28-booked', { full: true, maxHeight: 1400 });
    });
    await step('34 refused rule', async () => {
      await go('/shipments/new', 2500);
      await submitForm(`const f = document.querySelector('form.grid-2');
        const set = (n, v) => { f.querySelector('[name=' + n + ']').value = v; };
        set('recipientName', 'Harpreet Gill'); set('destName', 'Moga — Gill Agro Store'); set('destAddress', 'Main Bazaar, Moga');
        set('destPin', '142001'); set('weightKg', '180'); set('destLat', '30.8165'); set('destLng', '75.1717'); set('deadline', '2026-11-01T10:00');
        f.requestSubmit();`, 3000);
      await shot('34-err-rule', { full: true, maxHeight: 1400 });
    });
    await step('33 404', async () => { await go('/trips/999999', 1500); await shot('33-err-404'); });

    // Customer side, signed out.
    await p.send('Network.clearBrowserCookies');
    await step('20 track form', async () => { await go('/track', 1500); await shot('20-track-form'); });
    await step('30 wrong pin', async () => {
      await submitForm(`const f = document.querySelector('form[action="/track"]'); f.n.value = ${JSON.stringify(sh.n)}; f.pin.value = '${wrongPin}'; f.requestSubmit();`, 2500);
      await shot('30-err-wrong-pin');
    });
    await step('21 track result', async () => {
      await go('/track', 1000);
      await submitForm(`const f = document.querySelector('form[action="/track"]'); f.n.value = ${JSON.stringify(sh.n)}; f.pin.value = '${pin}'; f.requestSubmit();`, 4500);
      await shot('21-track-result', { full: true, maxHeight: 2000 });
    });
    await step('22 help', async () => {
      await click('[data-help-tab="problem"]', 800);
      await ev(`document.querySelector('[data-help]').scrollIntoView(); 1`); await sleep(400);
      await shot('22-track-help');
    });
    await step('31 bad phone', async () => {
      await submitForm(`const f = document.querySelector('form[data-help-panel="problem"]'); f.querySelector('input[name=category][value=LATE]').checked = true;
        f.message.value = 'The parcel was promised by 6 pm, can you tell me when it will reach?'; f.phone.value = '12'; f.requestSubmit();`, 3000);
      await ev(`(document.querySelector('[data-help]') || document.body).scrollIntoView(); 1`); await sleep(400);
      await shot('31-err-phone');
    });
    await step('23 complaint sent', async () => {
      await submitForm(`const f = document.querySelector('form[data-help-panel="problem"]'); f.querySelector('input[name=category][value=LATE]').checked = true;
        f.message.value = 'The parcel was promised by 6 pm, can you tell me when it will reach?'; f.phone.value = '98765 43210'; f.requestSubmit();`, 3000);
      await ev(`(document.querySelector('[data-help]') || document.body).scrollIntoView(); 1`); await sleep(400);
      await shot('23-complaint-sent');
    });

    // Warehouse desk of that parcel's origin.
    await step('24 desk', async () => {
      await go('/login', 800);
      const origin = sh.dd['Ships from'] || '';
      console.log('origin', origin);
      await ev(`(() => { const bs = [...document.querySelectorAll('button[name=warehouseId]')]; const b = bs.find(b => ${JSON.stringify(origin)} && b.textContent.includes(${JSON.stringify(origin)}.split(' ')[0])) || bs[0]; b.click(); })(); 1`);
      await sleep(3000); await ev(HELPERS);
      await go('/desk', 3000);
      await shot('24-desk', { full: true, maxHeight: 2000 });
    });
    await step('25 complaint', async () => {
      const c = await ev(`(() => { const a = document.querySelector('a[href^="/complaints/"]'); return a ? a.getAttribute('href') : null; })()`);
      console.log('complaint', c);
      await go(c || '/complaints', 2500); await shot('25-complaint', { full: true, maxHeight: 1500 });
    });
    await step('32 403', async () => { await go('/tower', 1500); await shot('32-err-403'); });

    // Driver phone.
    await p.viewport(390, 844, 3, true);
    await step('26 driver', async () => {
      await go('/login', 800);
      await ev(`document.querySelector('button[name=driverId]').click(); 1`); await sleep(3000); await ev(HELPERS);
      await go('/driver', 2500); await shot('26-driver', { full: true, maxHeight: 1800 });
    });
    await step('27 driver started', async () => {
      const has = await ev(`!!document.querySelector('form[action*="/start"]')`);
      if (has) await submitForm(`document.querySelector('form[action*="/start"]').requestSubmit()`, 3000);
      else await submitForm(`document.querySelector('form[action$="/arrive"]').requestSubmit()`, 3000);
      await shot('27-driver-next', { full: true, maxHeight: 1800 });
    });
    await desktop();
  }
  if (phase === 'screens') {
    await loginAs('button[name=as][value=dispatcher]');
    // A driving simulated trip that is on track.
    const snap = JSON.parse(await ev(`fetch('/api/tower/snapshot').then(r => r.text())`));
    const pick = snap.trips.find(t => t.status === 'IN_PROGRESS' && t.riskBand === 'LOW' && t.condition === 'Driving' && t.driver !== 'Gurpreet Singh')
      || snap.trips.find(t => t.status === 'IN_PROGRESS' && t.driver !== 'Gurpreet Singh');
    state.trip = pick.tripId; state.tripCode = pick.code; save();
    console.log('trip', pick.code, pick.riskBand, pick.condition);

    await step('05 trip panel', async () => {
      await go('/tower', 5000);
      await ev(`document.querySelector('tr[data-trip="${pick.tripId}"]').click(); 1`);
      await sleep(3500);
      await shot('05-tower-trip');
    });
    await step('06 breakdown', async () => {
      console.log('scenario', await ev(`__api('POST', '/api/sim/trips/${pick.tripId}/scenario', { scenario: 'BREAKDOWN' })`));
      await sleep(14000);
      await go('/tower', 5000);
      await ev(`document.querySelector('tr[data-trip="${pick.tripId}"]').click(); 1`);
      await sleep(3500);
      await shot('06-tower-breakdown');
    });
    await step('07 incidents', async () => { await go('/incidents', 2000); await shot('07-incidents', { full: true, maxHeight: 1400 }); });
    await step('08 incident detail', async () => {
      const id = await ev(`(async () => { const h = await (await fetch('/incidents')).text(); const d = __parse(h); const a = [...d.querySelectorAll('a[href^="/incidents/"]')].find(a => a.textContent.includes(${JSON.stringify(pick.code)})); return a ? a.getAttribute('href').split('/').pop() : null; })()`);
      state.incident = id; save(); console.log('incident', id);
      await go('/incidents/' + id, 2500);
      await shot('08-incident-detail', { full: true, maxHeight: 2000 });
    });
    await step('09 send replacement', async () => {
      await go('/incidents/' + state.incident, 2000);
      const ack = await ev(`!!document.querySelector('form[action$="/acknowledge"]')`);
      if (ack) await submitForm(`document.querySelector('form[action$="/acknowledge"]').requestSubmit()`, 2500);
      await go('/incidents/' + state.incident, 2000);
      await submitForm(`document.querySelector('form.candidate').requestSubmit()`, 3500);
      await shot('09-incident-fixed', { full: true, maxHeight: 1800 });
    });
    await step('10 trips', async () => { await go('/trips', 2000); await shot('10-trips', { full: true, maxHeight: 1500 }); });
    await step('11 trip detail', async () => { await go('/trips/' + pick.tripId, 4000); await shot('11-trip-detail', { full: true, maxHeight: 2200 }); });
    await step('12 planning', async () => { await go('/planning', 4000); await shot('12-planning', { full: true, maxHeight: 1800 }); });
    await step('13 shipments', async () => { await go('/shipments', 2000); await shot('13-shipments', { full: true, maxHeight: 1500 }); });
    await step('14 new shipment', async () => { await go('/shipments/new', 3500); await shot('14-shipment-new', { full: true, maxHeight: 1600 }); });
    await step('15 vehicles', async () => { await go('/fleet/vehicles', 2000); await shot('15-vehicles', { full: true, maxHeight: 1600 }); });
    await step('16 vehicle detail', async () => {
      const v = await ev(`(async () => { const d = __parse(await (await fetch('/fleet/maintenance')).text()); const a = d.querySelector('a[href^="/fleet/vehicles/"]'); return a ? a.getAttribute('href') : '/fleet/vehicles/1'; })()`);
      await go(v, 2500); await shot('16-vehicle-detail', { full: true, maxHeight: 1800 });
    });
    await step('17 workshop', async () => { await go('/fleet/maintenance', 2000); await shot('17-workshop', { full: true, maxHeight: 1500 }); });
    await step('18 analytics', async () => { await go('/analytics', 4000); await shot('18-analytics', { full: true, maxHeight: 2600 }); });
    await step('19 drivers', async () => { await go('/fleet/drivers', 2000); await shot('19-drivers', { full: true, maxHeight: 1400 }); });
  }
} finally {
  p.close();
  chrome.close();
}
