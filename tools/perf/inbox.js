// Times reading an unchanged 150-chat inbox, which the app does over and over
// while you're on it.
//
//   node tools/perf/inbox.js [other-page-script.js ...]     compares scripts

const { chromium, devices } = require('playwright');
const fs = require('fs');
const path = require('path');
const http = require('http');

const own = path.join(__dirname, '../../app/src/main/assets/instadm-page.js');
const scripts = [...process.argv.slice(2), own];

let rows = '';
for (let i = 0; i < 150; i++) {
  rows += `<div role="listitem" style="height:72px"><img alt="friend_${i}'s profile picture" width="40" height="40"><div><span>Friend ${i}</span></div>` +
    `<div><span>You: see you there</span><span> · ${1 + i % 20}h</span></div></div>`;
}
const html = `<!doctype html><meta name="viewport" content="width=device-width"><body style="margin:0"><main id="list" style="height:100vh;overflow-y:auto">${rows}</main>`;
const quantile = (a, q) => [...a].sort((x, y) => x - y)[Math.min(a.length - 1, Math.floor(a.length * q))];

async function measure(file, base) {
  const browser = await chromium.launch();
  const ctx = await browser.newContext({ ...devices['Pixel 7'] });
  await ctx.addInitScript({ content: fs.readFileSync(file, 'utf8') });
  const page = await ctx.newPage();
  await page.goto(base + '/direct/inbox/');
  await page.waitForTimeout(800);
  const cdp = await ctx.newCDPSession(page);
  await cdp.send('Emulation.setCPUThrottlingRate', { rate: 4 });

  // Reading the same inbox 40 times, with something moving on the page between reads.
  const read = await page.evaluate(() => {
    const times = [];
    let chats = 0;
    for (let i = 0; i < 40; i++) {
      document.getElementById('list').style.paddingTop = (i % 2) + 'px';
      const t = performance.now();
      const h = JSON.parse(window.__instadm.harvest('me'));
      times.push(performance.now() - t);
      if (i === 0) chats = h.inbox.length;
    }
    return { times: times.slice(1), chats };
  });

  await browser.close();
  return read;
}

(async () => {
  const server = http.createServer((q, r) => { r.setHeader('content-type', 'text/html'); r.end(html); });
  await new Promise(r => server.listen(0, '127.0.0.1', r));
  const base = `http://127.0.0.1:${server.address().port}`;
  for (const file of scripts) {
    const m = await measure(file, base);
    console.log(path.relative(process.cwd(), file));
    console.log(`  median ${quantile(m.times, 0.5).toFixed(2)} ms, 95th ${quantile(m.times, 0.95).toFixed(2)} ms  (${m.chats} chats)`);
  }
  server.close();
})();
