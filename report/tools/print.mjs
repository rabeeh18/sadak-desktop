// node tools/print.mjs in.html out.pdf [in2.html out2.pdf ...]
import { launch, page } from './cdp.mjs';
import { pathToFileURL } from 'node:url';
import { resolve } from 'node:path';
const args = process.argv.slice(2);
const chrome = await launch(9351); const p = await page(chrome);
try {
  for (let i = 0; i < args.length; i += 2) {
    await p.goto(pathToFileURL(resolve(args[i])).href, 1500);
    await p.eval(`document.fonts.ready.then(() => Promise.all([...document.images].map(i => i.complete ? 1 : new Promise(r => { i.onload = i.onerror = r; })))).then(() => 1)`);
    await p.pdf(args[i + 1]);
    console.log('printed', args[i + 1]);
  }
} finally { p.close(); chrome.close(); }
