// Renders every figure in tools/diagrams.html to a PNG in assets/diagrams/.
import { launch, page, sleep } from './cdp.mjs';
import { mkdirSync } from 'node:fs';
import { pathToFileURL } from 'node:url';

mkdirSync('assets/diagrams', { recursive: true });
const chrome = await launch(9334);
const p = await page(chrome);
try {
  await p.viewport(1600, 1200, 2);
  await p.goto(pathToFileURL('tools/diagrams.html').href, 500);
  for (let i = 0; i < 60 && !(await p.eval('!!window.__diagramsReady')); i++) await sleep(250);
  await sleep(500);
  console.log("errors:", await p.eval(`[...document.querySelectorAll(".mermaid")].filter(m => !m.querySelector("svg") || m.textContent.includes("Syntax error")).length`));
  const figs = await p.eval(`[...document.querySelectorAll('.fig')].map(f => { const r = f.getBoundingClientRect(); return { id: f.id, x: r.x + scrollX, y: r.y + scrollY, w: r.width, h: r.height }; })`);
  for (const f of figs) {
    await p.shot(`assets/diagrams/${f.id}.png`, { format: 'png', clip: { x: f.x, y: f.y, width: f.w, height: f.h } });
    console.log(f.id, Math.round(f.w), 'x', Math.round(f.h));
  }
} finally { p.close(); chrome.close(); }
