import { launch, page } from './cdp.mjs';
const BASE='http://localhost:8080';
const chrome = await launch(9340); const p = await page(chrome);
try {
  await p.goto(BASE+'/login', 500);
  const expr = process.argv[2];
  await p.eval(`(async()=>{const t=await (await fetch('/login')).text();const c=new DOMParser().parseFromString(t,'text/html').querySelector('input[name=_csrf]').value;await fetch('/demo-login',{method:'POST',body:new URLSearchParams({_csrf:c,as:'dispatcher'})});})()`);
  console.log(await p.eval(expr));
} finally { p.close(); chrome.close(); }
