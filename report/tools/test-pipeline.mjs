import { launch, page } from './cdp.mjs';
import { pathToFileURL } from 'node:url';
const c = await launch();
try {
  const p = await page(c);
  const f = u => pathToFileURL(u).href;
  await p.goto(f('build/dummy.html'), 300);
  await p.pdf('build/dummy.pdf', { footer: '<div style="width:100%;text-align:center;font:10pt Times New Roman;margin-bottom:12mm"><span class="pageNumber"></span></div>' });
  await p.goto(f('build/border.html'), 300);
  await p.pdf('build/border.pdf');
  p.close();
} finally { c.close(); }
console.log('ok');
