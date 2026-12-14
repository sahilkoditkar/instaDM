// The Insights list reader (instadm-page.js) in real Chromium, with real
// layout and real scrolling: a mock "followers" page at
// https://www.instagram.com/me/<kind>/ (served by Playwright, nothing
// reaches Instagram) that loads 12 more rows each time you scroll near the
// bottom. Covers both an inner scroll box (Instagram's dialog on wide
// screens) and a list where the whole page scrolls (phones).
//   node tools/page-script-test/insights-browser-test.js
const { chromium, devices } = require('playwright');
const fs = require('fs');
const path = require('path');

const script = fs.readFileSync(path.join(__dirname, '../../app/src/main/assets/instadm-page.js'), 'utf8');
const FAST = { minDelay: 20, maxDelay: 40, restEvery: 0, waitForList: 1500, stallSteps: 3 };
let fail = 0;
const check = (name, ok, extra) => { if (!ok) fail++; console.log(`${ok ? 'PASS' : 'FAIL'} ${name}${extra ? ' (' + extra + ')' : ''}`); };

function mockHtml(kind, total, { suggested = 0, noList = false, pageScroll = false } = {}) {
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
  var scroller = ${pageScroll ? 'document.scrollingElement' : 'list'};
  function addRows() {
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
  // Like Instagram: more rows load when the bottom of the list comes into
  // view (whether or not anything scrolled), after a short "network" delay.
  var sentinel = document.createElement('div');
  sentinel.style.height = '1px';
  list.parentNode.insertBefore(sentinel, list.nextSibling);
  if (!${pageScroll}) list.appendChild(sentinel);
  new IntersectionObserver(function (entries, io) {
    if (!entries[0].isIntersecting || loading || shown >= total) return;
    loading = true;
    setTimeout(function () {
      addRows(); loading = false;
      if (!${pageScroll}) list.appendChild(sentinel); // keep it last
      io.unobserve(sentinel); io.observe(sentinel); // still in view: load again
    }, 15);
  }, { root: ${pageScroll} ? null : list }).observe(sentinel);
  if (!${noList}) addRows();
})();
</script></body></html>`;
}

(async () => {
  const browser = await chromium.launch();
  const ctx = await browser.newContext({ ...devices['Pixel 7'] });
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
    if (opts.testClock !== false) await page.addInitScript(() => { window.__instadmTest = true; });
    await page.addInitScript({ content: script });
    await page.goto(`https://www.instagram.com/me/${kind}/`);
    page.errors = errors;
    return page;
  }

  async function run(page, kind, target, opt = FAST, timeout = 30000) {
    const started = await page.evaluate(([k, t, o]) => window.__instadm.collect.start(k, 'me', t, o), [kind, target, opt]);
    const t0 = Date.now();
    let s;
    while (Date.now() - t0 < timeout) {
      s = JSON.parse(await page.evaluate(() => window.__instadm.collect.status()));
      if (!['running', 'waiting'].includes(s.state)) break;
      await page.waitForTimeout(50);
    }
    const names = JSON.parse(await page.evaluate(() => window.__instadm.collect.take()));
    return { started, status: s, names };
  }

  for (const pageScroll of [false, true]) {
    const label = pageScroll ? 'page scroll' : 'scroll box';
    const page = await open('followers', 230, { pageScroll });
    const { started, status, names } = await run(page, 'followers', 0);
    check(`[${label}] starts`, started === 'started');
    check(`[${label}] reads the whole list`, names.length === 230, `${names.length}, ${status.reason}`);
    check(`[${label}] ends at the end of the list`, status.state === 'done' && status.reason === 'end_of_list', status.reason);
    check(`[${label}] no duplicates`, new Set(names).size === names.length);
    check(`[${label}] never your own name or nav links`, !names.includes('me') && !names.includes('explore'));
    check(`[${label}] no requests of its own`, requests.length === 0, requests.join(' '));
    check(`[${label}] no page errors`, page.errors.length === 0, page.errors.join(' '));
    await page.close();
  }
  {
    // Loading stalls after 120 of 400 rows (slow network): it ends, but the
    // app must not call that the whole list (checked in CheckLimitsTest).
    const page = await open('followers', 120);
    const { status, names } = await run(page, 'followers', 400);
    check('a stalled list ends with fewer names than the count', status.reason === 'end_of_list' && names.length === 120,
      `${names.length} ${status.reason}`);
    await page.close();
  }
  {
    const page = await open('followers', 230);
    const { status, names } = await run(page, 'followers', 50);
    check('stops at the count Instagram shows', status.reason === 'reached_count' && names.length >= 50 && names.length < 80, `${names.length}`);
    await page.close();
  }
  for (const pageScroll of [false, true]) {
    const page = await open('following', 40, { suggested: 6, pageScroll });
    const { names } = await run(page, 'following', 0);
    check(`skips "Suggested for you" (${pageScroll ? 'page scroll' : 'scroll box'})`,
      names.length === 40 && !names.some(n => n.startsWith('stranger')), `${names.length}`);
    await page.close();
  }
  {
    const page = await open('followers', 500);
    await page.evaluate(o => window.__instadm.collect.start('followers', 'me', 0, o), { ...FAST, minDelay: 100, maxDelay: 100 });
    check('second start while running is refused',
      await page.evaluate(o => window.__instadm.collect.start('followers', 'me', 0, o), FAST) === 'busy');
    await page.waitForTimeout(350);
    await page.evaluate(() => window.__instadm.collect.stop());
    const s = JSON.parse(await page.evaluate(() => window.__instadm.collect.status()));
    check('Stop stops it', s.state === 'stopped' && s.reason === 'you_stopped' && s.count > 0, JSON.stringify(s));
    await page.close();
  }
  {
    const page = await open('followers', 500);
    await page.evaluate(o => window.__instadm.collect.start('followers', 'me', 0, o), { ...FAST, minDelay: 60, maxDelay: 60 });
    await page.waitForTimeout(200);
    await page.evaluate(() => {
      const box = document.createElement('div');
      box.setAttribute('role', 'dialog');
      box.textContent = 'Try Again Later. We restrict certain activity to protect our community.';
      document.body.appendChild(box);
    });
    await page.waitForTimeout(250);
    const s = JSON.parse(await page.evaluate(() => window.__instadm.collect.status()));
    check('stops at once on an Instagram limit message', s.state === 'limited', JSON.stringify(s));
    await page.close();
  }
  {
    const page = await open('followers', 500);
    await page.evaluate(o => window.__instadm.collect.start('followers', 'me', 0, o), { ...FAST, minDelay: 60, maxDelay: 60 });
    await page.waitForTimeout(150);
    await page.evaluate(() => history.pushState({}, '', '/me/'));
    await page.waitForTimeout(200);
    const s = JSON.parse(await page.evaluate(() => window.__instadm.collect.status()));
    check('stops when you leave the list', s.state === 'stopped' && s.reason === 'left_page', JSON.stringify(s));
    await page.close();
  }
  {
    const page = await open('followers', 0, { noList: true });
    const { status } = await run(page, 'followers', 0);
    check('gives up when no list shows', status.state === 'error' && status.reason === 'no_list', JSON.stringify(status));
    check("won't start on another page or name", await page.evaluate(() =>
      window.__instadm.collect.start('reels', 'me') === 'bad_args' &&
      window.__instadm.collect.start('followers', 'explore') === 'bad_args'));
    await page.close();
  }
  {
    // Phone layout (the whole page scrolls). Asking for more never raises the cap.
    const page = await open('followers', 1300, { pageScroll: true });
    const { status, names } = await run(page, 'followers', 0, { ...FAST, minDelay: 60, maxDelay: 80, maxNames: 5000 }, 90000);
    check('never reads more than 1,000 names', names.length === 1000 && status.reason === 'max_names', `${names.length} ${status.reason} after ${status.steps} scrolls`);
    await page.close();
  }
  {
    const page = await open('followers', 300, { testClock: false });
    await page.evaluate(o => window.__instadm.collect.start('followers', 'me', 0, o), FAST);
    await page.waitForTimeout(1500);
    const s = JSON.parse(await page.evaluate(() => window.__instadm.collect.status()));
    await page.evaluate(() => window.__instadm.collect.stop());
    check('real pages keep the slow pace (>= 2 s per scroll) whatever is passed', s.steps === 1 && s.count === 12, JSON.stringify(s));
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
