// Checks that Back closes a reel viewer or pop-up drawn over a chat, instead
// of leaving the chat. Runs the app's own closeOverlay/overlayOpen on a mock.
const { chromium, devices } = require('playwright');
const fs = require('fs');
const path = require('path');

const CHAT = `<!doctype html><meta charset="utf-8">
<style>body{margin:0;font:14px sans-serif} #thread{height:80vh;overflow:auto}
 .viewer{position:fixed;inset:0;background:#000;display:none} .viewer video{width:100vw;height:90vh;display:block}
 svg{width:24px;height:24px}</style>
<header><a id="back" aria-label="Back" href="#">&lt;</a> Friend
  <div role="button" id="headerClose"><svg aria-label="Close"></svg></div></header>
<div id="thread"><p>hi</p><video id="inline" style="width:120px;height:200px"></video></div>
<textarea placeholder="Message..."></textarea>
<!-- 1. A reel viewer with its own Close button, not marked as a dialog. -->
<div class="viewer" id="v1"><div role="button" id="v1close"><svg aria-label="Close"></svg></div><div><video></video></div></div>
<!-- 2. A viewer with no Close button that closes on Escape. -->
<div class="viewer" id="v2"><video></video></div>
<!-- 3. A viewer nothing closes. -->
<div class="viewer" id="v3"><video></video></div>
<!-- 4. A pop-up (e.g. likes list). -->
<div role="dialog" id="d1" style="display:none;position:fixed;top:20%;left:5%;width:90%;height:40%;background:#fff">
  Likes <button aria-label="Close" id="d1close">x</button></div>
<script>
  window.clicks = [];
  document.addEventListener('click', e => { const b = e.target.closest('[id]'); if (b) window.clicks.push(b.id); }, true);
  document.getElementById('v1close').onclick = () => { document.getElementById('v1').style.display = 'none'; };
  document.getElementById('d1close').onclick = () => { document.getElementById('d1').style.display = 'none'; };
  document.addEventListener('keydown', e => { if (e.key === 'Escape') document.getElementById('v2').style.display = 'none'; });
  window.show = id => { document.getElementById(id).style.display = 'block'; };
</script>`;

(async () => {
  const script = fs.readFileSync(path.join(__dirname, '../../app/src/main/assets/instadm-page.js'), 'utf8');
  const browser = await chromium.launch();
  const ctx = await browser.newContext({ ...devices['Pixel 7'] });
  await ctx.addInitScript({ content: script });
  const page = await ctx.newPage();
  const errors = [];
  page.on('pageerror', e => errors.push(String(e)));
  await page.route('**/*', r => r.fulfill({ contentType: 'text/html; charset=utf-8', body: CHAT }));
  await page.goto('https://www.instagram.com/direct/t/123/');
  let fail = 0;
  const check = (name, ok, detail) => { if (!ok) fail++; console.log(`${ok ? 'PASS' : 'FAIL'} ${name} ${detail}`); };
  const back = (dialogsOnly = false) => page.evaluate(d => window.__instadm.closeOverlay(d), dialogsOnly);
  const open = (dialogsOnly = false) => page.evaluate(d => window.__instadm.overlayOpen(d), dialogsOnly);
  const shown = id => page.evaluate(i => getComputedStyle(document.getElementById(i)).display !== 'none', id);
  const clicks = () => page.evaluate(() => window.clicks.splice(0));

  let r = await back();
  check('plain chat: nothing to close, go back a page', r === 'none' && !(await open()), `result=${r}`);
  check('the small video in the chat is not a viewer', (await clicks()).length === 0, '');

  await page.evaluate(() => show('v1'));
  r = await back();
  const c1 = await clicks();
  check('reel viewer: closed with its own Close button', r === 'closed' && !(await shown('v1')), `result=${r}`);
  check("chat's own buttons left alone", !c1.includes('back') && !c1.includes('headerClose'), `clicks=${c1}`);

  await page.evaluate(() => show('v2'));
  r = await back();
  check('viewer without a Close button: Escape closes it', r === 'escape' && !(await open()), `result=${r}`);
  check('no other button clicked', (await clicks()).length === 0, '');

  await page.evaluate(() => show('v3'));
  r = await back();
  const stillOpen = await open();
  check('viewer nothing closes: app then goes back a page', r === 'escape' && stillOpen, `result=${r} open=${stillOpen}`);
  check('header Close not clicked', !(await clicks()).includes('headerClose'), '');
  await page.evaluate(() => { document.getElementById('v3').style.display = 'none'; });

  await page.evaluate(() => show('d1'));
  r = await back();
  check('pop-up: closed with its Close button', r === 'closed' && !(await shown('d1')), `result=${r}`);

  // On a post/reel page the video is the page: dialogsOnly ignores it.
  await page.evaluate(() => show('v3'));
  r = await back(true);
  check('reel page: video is not closed, Back goes back', r === 'none' && !(await open(true)), `result=${r}`);
  await page.evaluate(() => show('d1'));
  r = await back(true);
  check('reel page: a pop-up is still closed', r === 'closed' && !(await shown('d1')), `result=${r}`);

  check('no page errors', errors.length === 0, errors.join(' | '));
  await browser.close();
  console.log(fail ? `${fail} FAILED` : 'ALL PASS');
  process.exit(fail ? 1 : 0);
})();
