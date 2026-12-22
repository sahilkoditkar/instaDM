// The page script must not slow down chat scrolling, and must still hold a
// reel still however its viewer opens. Also: re-reading an inbox reports only
// what changed, and tapping the tab you're on goes to the top.
//   node tools/page-script-test/scroll-test.js

const { chromium, devices } = require('playwright');
const fs = require('fs');
const path = require('path');
const http = require('http');

const script = fs.readFileSync(path.join(__dirname, '../../app/src/main/assets/instadm-page.js'), 'utf8');
const row = (i, ago) => `<div role="listitem" id="r${i}" style="height:72px"><img alt="friend_${i}'s profile picture" width="40" height="40"><div>Friend ${i}</div><div>hello · <span>${ago}</span></div></div>`;
const html = `<!doctype html><meta name="viewport" content="width=device-width"><body style="margin:0">
<main id="list" style="height:100vh;overflow-y:auto">${Array.from({ length: 40 }, (_, i) => row(i, '2h')).join('')}</main>`;

// Notes, as listeners are added and removed, which touchmove ones may cancel scrolling.
const spy = `(function () {
  var live = window.__blocking = new Map(), add = EventTarget.prototype.addEventListener, rem = EventTarget.prototype.removeEventListener;
  EventTarget.prototype.addEventListener = function (t, f, o) { if (t === 'touchmove') live.set(f, !(o && o.passive)); return add.apply(this, arguments); };
  EventTarget.prototype.removeEventListener = function (t, f) { if (t === 'touchmove') live.delete(f); return rem.apply(this, arguments); };
})();`;

(async () => {
  const server = http.createServer((q, r) => { r.setHeader('content-type', 'text/html'); r.end(html); });
  await new Promise(r => server.listen(0, '127.0.0.1', r));
  const browser = await chromium.launch();
  const ctx = await browser.newContext({ ...devices['Pixel 7'] });
  await ctx.addInitScript({ content: spy + script });
  const page = await ctx.newPage();
  const errors = [];
  page.on('pageerror', e => errors.push(String(e)));
  await page.goto(`http://127.0.0.1:${server.address().port}/direct/inbox/`);
  await page.waitForTimeout(500);
  let fail = 0;
  const check = (name, ok, detail = '') => { if (!ok) fail++; console.log(`${ok ? 'PASS' : 'FAIL'} ${name} ${detail}`); };
  const blocking = () => page.evaluate(() => [...window.__blocking.values()].filter(Boolean).length);

  check('chats: nothing can hold up scrolling', await blocking() === 0);

  // A viewer opens by adding a playing video: held before the first touch.
  await page.evaluate(() => {
    const d = document.createElement('div');
    d.id = 'viewer';
    d.innerHTML = '<video style="position:fixed;inset:0;width:100vw;height:100vh"></video>';
    document.body.appendChild(d);
  });
  await page.waitForTimeout(400);
  check('viewer added: swipes can be held, before any touch', await blocking() === 1);
  await page.evaluate(() => document.getElementById('viewer').remove());
  await page.evaluate(() => { document.getElementById('r0').append('x'); });
  await page.waitForTimeout(400);
  check('viewer gone: scrolling is free again', await blocking() === 0);

  // A viewer that was in the page all along and is shown when its video starts.
  await page.evaluate(() => {
    const v = document.createElement('video');
    v.id = 'v2'; v.style.cssText = 'position:fixed;inset:0;width:100vw;height:100vh;display:none';
    document.body.appendChild(v);
  });
  await page.waitForTimeout(400);
  check('hidden viewer: scrolling stays free', await blocking() === 0);
  await page.evaluate(() => { const v = document.getElementById('v2'); v.style.display = 'block'; v.dispatchEvent(new Event('play')); });
  await page.waitForTimeout(150);
  check('its video starts: swipes can be held', await blocking() === 1);
  await page.evaluate(() => { document.getElementById('v2').remove(); history.pushState({}, '', '/direct/t/5/'); });
  await page.waitForTimeout(150);
  check('page changed: free again', await blocking() === 0);
  await page.evaluate(() => history.pushState({}, '', '/direct/inbox/'));

  const harvest = me => page.evaluate(m => JSON.parse(window.__instadm.harvest(m)), me);
  const first = await harvest('me');
  check('first read: every chat', first.inbox.length === 40, String(first.inbox.length));
  const again = await harvest('me');
  check('second read: nothing new, still counted as seen', again.inbox.length === 0 && again.stats.inboxRows === 40, JSON.stringify(again.stats));
  await page.evaluate(() => { document.querySelector('#r7 span').textContent = '1m'; });
  const moved = await harvest('me');
  check('one chat moved on: only that one', moved.inbox.length === 1 && moved.inbox[0].user === 'friend_7' && moved.inbox[0].agoSec === 60, JSON.stringify(moved.inbox));
  check('another account: read afresh', (await harvest('other')).inbox.length === 40);

  await page.evaluate(() => { document.getElementById('list').scrollTop = 900; window.__instadm.toTop(); });
  await page.waitForTimeout(900);
  check('back to the top', await page.evaluate(() => document.getElementById('list').scrollTop) === 0);

  check('no page errors', errors.length === 0, errors.join('; '));
  console.log(fail ? `${fail} FAILED` : 'ALL PASS');
  process.exitCode = fail ? 1 : 0;
  await browser.close();
  server.close();
})();
