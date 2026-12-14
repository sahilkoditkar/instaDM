// The Insights list reader (instadm-page.js) in real Chromium, with real
// layout and real scrolling. A mock "followers" page at
// https://www.instagram.com/me/<kind>/ (served by Playwright; nothing
// reaches Instagram) loads 12 more rows whenever the end of the list comes
// into view, like Instagram's. The test plays the person: it scrolls with
// touch-like wheel moves while the reader, which never scrolls itself, reads
// the names. Covers an inner scroll box (wide screens) and a list where the
// whole page scrolls (phones).
//   node tools/page-script-test/insights-browser-test.js
const { chromium, devices } = require('playwright');
const fs = require('fs');
const path = require('path');

const script = fs.readFileSync(path.join(__dirname, '../../app/src/main/assets/instadm-page.js'), 'utf8');
let fail = 0;
const check = (name, ok, extra) => { if (!ok) fail++; console.log(`${ok ? 'PASS' : 'FAIL'} ${name}${extra ? ' (' + extra + ')' : ''}`); };

function mockHtml(kind, total, { suggested = 0, pageScroll = false } = {}) {
  const box = pageScroll ? '' : 'overflow-y:auto;height:500px;';
  return `<!doctype html><html><head><meta name="viewport" content="width=device-width"></head>
<body style="margin:0;font:14px sans-serif">
<nav style="position:fixed;bottom:0;left:0;right:0;height:48px;background:#fff">
  <a href="/explore/">Explore</a><a href="/me/"><img alt="me's profile picture" width="1" height="1"></a></nav>
<header><a href="/me/">me</a><h1>${kind}</h1></header>
<main><div id="list" style="${box}"></div></main>
<script>
(function () {
  var total = ${total}, suggested = ${suggested}, shown = 0, loading = false;
  var list = document.getElementById('list');
  window.__loads = 0;
  function addRows() {
    window.__loads++;
    var n = Math.min(12, total - shown);
    for (var i = 0; i < n; i++, shown++) {
      var row = document.createElement('div');
      row.style.height = '60px';
      row.innerHTML = '<a href="/user' + shown + '/"><img alt="" width="40" height="40"></a>' +
        '<a href="/user' + shown + '/">user' + shown + '</a> <button>Remove</button>';
      list.appendChild(row);
    }
    if (shown >= total && suggested && !document.getElementById('sugg')) {
      var h = document.createElement('div'); h.id = 'sugg';
      var html = '<span>Suggested for you</span>';
      for (var j = 0; j < suggested; j++) html += '<div style="height:60px"><a href="/stranger' + j + '/">stranger' + j + '</a></div>';
      h.innerHTML = html;
      list.appendChild(h);
    }
  }
  var sentinel = document.createElement('div');
  sentinel.style.height = '1px';
  if (${pageScroll}) list.parentNode.insertBefore(sentinel, list.nextSibling); else list.appendChild(sentinel);
  new IntersectionObserver(function (entries, io) {
    if (!entries[0].isIntersecting || loading || shown >= total) return;
    loading = true;
    setTimeout(function () {
      addRows(); loading = false;
      if (!${pageScroll}) list.appendChild(sentinel);
      io.unobserve(sentinel); io.observe(sentinel);
    }, 15);
  }, { root: ${pageScroll} ? null : list }).observe(sentinel);
  addRows();
})();
</script></body></html>`;
}

(async () => {
  const browser = await chromium.launch();
  const ctx = await browser.newContext({ ...devices['Pixel 7'], hasTouch: true });
  let requests = [];

  async function open(kind, total, opts = {}) {
    const page = await ctx.newPage();
    const errors = [];
    page.on('pageerror', e => errors.push(String(e)));
    requests = [];
    await page.route('**/*', route => {
      const url = route.request().url();
      if (url === `https://www.instagram.com/me/${kind}/`) {
        return route.fulfill({ contentType: 'text/html', body: mockHtml(kind, total, opts) });
      }
      requests.push(url);
      return route.fulfill({ status: 404, body: '' });
    });
    await page.addInitScript({ content: script });
    await page.goto(`https://www.instagram.com/me/${kind}/`);
    page.errors = errors;
    page.pageScroll = !!opts.pageScroll;
    return page;
  }

  const status = page => page.evaluate(() => JSON.parse(window.__instadm.collect.status()));
  const take = page => page.evaluate(() => JSON.parse(window.__instadm.collect.take()));

  // The person: flick down a screen at a time, at a human-ish pace, until
  // the reader is done or the list stops growing.
  async function scrollLikeAPerson(page, { flicks = 400, pause = 60 } = {}) {
    await page.mouse.move(200, 300);
    let lastHeight = -1, still = 0;
    for (let i = 0; i < flicks; i++) {
      const s = await status(page);
      if (s.state !== 'reading') return s;
      await page.mouse.wheel(0, 600);
      await page.waitForTimeout(pause);
      const h = await page.evaluate(p => (p ? document.scrollingElement : document.getElementById('list')).scrollHeight, page.pageScroll);
      still = h === lastHeight ? still + 1 : 0;
      lastHeight = h;
      if (still > 8) break; // reached the bottom
    }
    return status(page);
  }

  const start = (page, kind, target) =>
    page.evaluate(([k, t]) => window.__instadm.collect.start(k, 'me', t), [kind, target]);

  for (const pageScroll of [false, true]) {
    const label = pageScroll ? 'page scroll' : 'scroll box';
    const page = await open('followers', 230, { pageScroll });
    check(`[${label}] starts`, await start(page, 'followers', 230) === 'started');
    // Nothing moves until the person scrolls: the reader never scrolls itself.
    await page.waitForTimeout(1500);
    const before = await status(page);
    const pos = await page.evaluate(p => (p ? document.scrollingElement : document.getElementById('list')).scrollTop, pageScroll);
    check(`[${label}] never scrolls by itself`, pos === 0 && before.count < 230 && before.state === "reading", `scrollTop ${pos}, ${JSON.stringify(before)}`);
    const s = await scrollLikeAPerson(page);
    const names = await take(page);
    check(`[${label}] reads the whole list as you scroll`, s.state === 'done' && s.reason === 'reached_count' && names.length === 230,
      `${names.length} ${s.state} ${s.reason}`);
    check(`[${label}] no duplicates`, new Set(names).size === names.length);
    check(`[${label}] never your own name or nav links`, !names.includes('me') && !names.includes('explore'));
    check(`[${label}] no requests of its own`, requests.length === 0, requests.join(' '));
    check(`[${label}] no page errors`, page.errors.length === 0, page.errors.join(' '));
    check(`[${label}] take() empties`, (await take(page)).length === 0);
    await page.close();
  }
  for (const pageScroll of [false, true]) {
    // Fewer rows than the count (hidden accounts): you reach the bottom and tap Done.
    const page = await open('following', 40, { suggested: 6, pageScroll });
    await start(page, 'following', 42);
    const s = await scrollLikeAPerson(page);
    await page.evaluate(() => window.__instadm.collect.finish());
    const after = await status(page);
    const names = await take(page);
    check(`Done at the bottom; skips "Suggested for you" (${pageScroll ? 'page scroll' : 'scroll box'})`,
      s.state === 'reading' && after.state === 'done' && after.reason === 'you_finished' &&
      names.length === 40 && !names.some(n => n.startsWith('stranger')), `${names.length} ${after.reason}`);
    await page.close();
  }
  {
    // Fast flicks (no pause between them) still catch every name.
    const page = await open('followers', 300, { pageScroll: true });
    await start(page, 'followers', 300);
    const s = await scrollLikeAPerson(page, { pause: 0 });
    const names = await take(page);
    check('fast flicking misses nobody', s.reason === 'reached_count' && names.length === 300, `${names.length} ${s.reason}`);
    await page.close();
  }
  {
    const page = await open('followers', 500);
    await start(page, 'followers', 500);
    check('second start while reading is refused', await start(page, 'followers', 500) === 'busy');
    await page.evaluate(() => window.__instadm.collect.stop());
    const s = await status(page);
    check('Stop stops it', s.state === 'stopped' && s.reason === 'you_stopped', JSON.stringify(s));
    await page.close();
  }
  {
    const page = await open('followers', 500);
    await start(page, 'followers', 500);
    await page.evaluate(() => {
      const box = document.createElement('div');
      box.setAttribute('role', 'dialog');
      box.textContent = 'Try Again Later. We restrict certain activity to protect our community.';
      document.body.appendChild(box);
    });
    await page.waitForTimeout(600);
    const s = await status(page);
    check('stops on an Instagram limit message', s.state === 'limited', JSON.stringify(s));
    await page.close();
  }
  {
    const page = await open('followers', 500);
    await start(page, 'followers', 500);
    await page.evaluate(() => history.pushState({}, '', '/me/'));
    await page.waitForTimeout(600);
    const s = await status(page);
    check('stops reading when you leave the list', s.state === 'stopped' && s.reason === 'left_page', JSON.stringify(s));
    await page.close();
  }
  {
    const page = await open('followers', 10);
    check("won't start for another page or name", await page.evaluate(() =>
      window.__instadm.collect.start('reels', 'me') === 'bad_args' &&
      window.__instadm.collect.start('followers', 'explore') === 'bad_args'));
    check("won't read a list you're not on", await start(page, 'following', 10) === 'started' &&
      (await page.waitForTimeout(50), (await status(page)).reason === 'left_page'));
    await page.close();
  }
  {
    const page = await open('followers', 0);
    await page.evaluate(() => {
      document.querySelector('header').insertAdjacentHTML('beforeend',
        '<a href="/me/followers/"><span>1,234</span> followers</a><a href="/me/following/"><span>1.2K</span> following</a>');
    });
    const counts = JSON.parse(await page.evaluate(() => window.__instadm.followCounts('me')));
    check('reads exact counts, skips rounded ones', counts.followers === 1234 && counts.following === -1, JSON.stringify(counts));
    await page.close();
  }

  await browser.close();
  console.log(fail ? `${fail} FAILED` : 'ALL PASS');
  process.exitCode = fail ? 1 : 0;
})();
