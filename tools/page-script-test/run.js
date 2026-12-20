const { chromium, devices } = require('playwright');
const fs = require('fs');
(async () => {
  const path = require("path");
  const fixture = path.join(__dirname, "fixture.html");
  const script = path.join(__dirname, "../../app/src/main/assets/instadm-page.js");
  const browser = await chromium.launch();
  const ctx = await browser.newContext({ ...devices['Pixel 7'] });
  await ctx.addInitScript({ content: fs.readFileSync(script, 'utf8') }); // like document-start
  const page = await ctx.newPage();
  const errors = [];
  page.on('pageerror', e => errors.push(String(e)));
  await page.goto('file://' + fixture);
  await page.waitForTimeout(2000);
  const vis = id => page.evaluate(i => { const e = document.getElementById(i); if (!e) return 'removed'; return e.offsetParent !== null || getComputedStyle(e).position === 'fixed' && getComputedStyle(e).display !== 'none' && !e.closest('[data-instadm-hidden]') ? 'visible' : 'hidden'; }, id);
  const expect = {
    c1: 'hidden', c3: 'visible', c3back: 'visible', c3name: 'visible', c3info: 'visible', c3open: 'hidden',
    navhome: 'hidden', navreels: 'hidden', navexplore: 'hidden', navdm: 'visible',
    c4: 'visible', c7: 'visible', c7msg: 'visible', c7box: 'visible', c8: 'visible', c9: 'visible',
    c6: 'removed', c10: 'hidden',
    tabbar: 'hidden', tabcreate: 'hidden', tabprofile: 'hidden', c12: 'visible', c12box: 'visible', c13: 'visible', c13link: 'visible',
  };
  let fail = 0;
  for (const [id, want] of Object.entries(expect)) {
    const got = await vis(id);
    const ok = got === want; if (!ok) fail++;
    console.log(`${ok ? 'PASS' : 'FAIL'} ${id}: want ${want}, got ${got}`);
  }
  const check = (name, ok) => { if (!ok) fail++; console.log(`${ok ? 'PASS' : 'FAIL'} ${name}`); };
  // App health counters: tab bar found and hidden, banners counted apart from it.
  const h = await page.evaluate(() => window.__instadm.health());
  check(`health: tab bar seen and hidden ${JSON.stringify(h)}`, h.tabLinks >= 2 && h.tabBar >= 1);
  check('health: banners counted without the tab bar', h.removed >= 1 &&
    h.removed === (await page.evaluate(() => window.__instadm.hidden - window.__instadm.tabBarsHidden + window.__instadm.dismissed)));
  // Username detection: from Instagram's own Profile button only.
  check('username from nav', await page.evaluate(() => window.__instadm.findUsername(false)) === 'me');
  // Two different "Profile" buttons: don't guess.
  await page.evaluate(() => { const n = document.querySelector('nav'); const a = document.createElement('a'); a.href = '/other/'; a.setAttribute('href', '/other/'); a.textContent = 'Profile'; n.appendChild(a); });
  check('ambiguous gives up', await page.evaluate(() => window.__instadm.findUsername(false)) === null);
  // No nav at all: one request to the current-user endpoint, 'pending' until it answers.
  await page.evaluate(() => {
    document.querySelectorAll('nav, [data-instadm-tabbar]').forEach(n => n.remove());
    window.__calls = [];
    window.fetch = (url, opts) => { window.__calls.push(url); return Promise.resolve({ ok: true, json: () => Promise.resolve({ user: { username: 'Fetched.Name' } }) }); };
  });
  check('no fetch unless allowed', await page.evaluate(() => window.__instadm.findUsername(false)) === null);
  check('fetch pending', await page.evaluate(() => window.__instadm.findUsername(true)) === 'pending');
  await page.waitForTimeout(100);
  check('fetched username', await page.evaluate(() => window.__instadm.findUsername(true)) === 'fetched.name');
  check('one request, to current_user', await page.evaluate(() => window.__calls.length === 1 && /current_user/.test(window.__calls[0])));
  check('friend avatar never used', !(await page.evaluate(() => JSON.stringify(window.__calls))).includes('friend'));
  console.log('dismissClicks', await page.evaluate(() => window.dismissClicks), 'stats', JSON.stringify(await page.evaluate(() => window.__instadm)));
  console.log('page errors', errors.length ? errors : 'none');
  console.log(fail ? `${fail} FAILED` : 'ALL PASS');
  process.exitCode = fail || errors.length ? 1 : 0;
  await browser.close();
})();
