import { launch, page } from './cdp.mjs';
import { readFileSync } from 'node:fs';
const src = readFileSync('build/cs.json', 'utf8');
const c = await launch(9335); const p = await page(c);
try {
  await p.goto('about:blank', 200);
  const lines = JSON.parse(src).split('\n');
  console.log(await p.eval(`(async () => { const m = (await import('https://cdn.jsdelivr.net/npm/mermaid@11.4.1/dist/mermaid.esm.min.mjs')).default;
    try { await m.parse(${src}); return 'ok'; } catch (e) { return String(e.message || e).slice(0, 500); } })()`));
} finally { p.close(); c.close(); }
