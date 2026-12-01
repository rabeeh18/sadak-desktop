// node tools/pages.mjs file.pdf from to perRow width out.png
import { launch, page, sleep } from './cdp.mjs';
import { pathToFileURL } from 'node:url';
import { resolve } from 'node:path';
const [file, from, to, perRow, width, out] = process.argv.slice(2);
const chrome = await launch(9361); const p = await page(chrome);
try {
  const W = +perRow * (+width + 8) + 8;
  const rows = Math.ceil((+to - +from + 1) / +perRow);
  const H = rows * (Math.round(+width * 1.414) + 8) + 8;
  await p.viewport(W, H, 1);
  await p.goto(pathToFileURL(resolve('tools/pdfview.html')).href, 1500);
  console.log(await p.eval(`render(${JSON.stringify(pathToFileURL(resolve(file)).href)}, ${from}, ${to}, ${width})`));
  await sleep(300);
  await p.shot(out, { format: 'png' });
} finally { p.close(); chrome.close(); }
