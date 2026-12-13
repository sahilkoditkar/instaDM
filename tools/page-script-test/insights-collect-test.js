// Tests the Insights list reader in instadm-page.js against a mock
// "followers" page that loads more rows as it scrolls, like Instagram's.
// Runs in jsdom (no browser download needed):
//   npm i jsdom && node tools/page-script-test/insights-collect-test.js
// Nothing here talks to Instagram.
const fs = require('fs');
const path = require('path');
const { JSDOM } = require('jsdom');

const script = fs.readFileSync(path.join(__dirname, '../../app/src/main/assets/instadm-page.js'), 'utf8');
const FAST = { minDelay: 5, maxDelay: 10, restEvery: 0, waitForList: 300, stallSteps: 3 };
let fail = 0;
const check = (name, ok, extra) => { if (!ok) fail++; console.log(`${ok ? 'PASS' : 'FAIL'} ${name}${extra ? ' (' + extra + ')' : ''}`); };
const sleep = ms => new Promise(r => setTimeout(r, ms));

// A page at /me/<kind>/ whose list loads 12 rows at a time when scrolled near the bottom.
function mockPage(kind, total, { suggested = 0, noList = false, testClock = true } = {}) {
  const dom = new JSDOM(`<!doctype html><html><head></head><body>
    <nav><a href="/explore/">Explore</a><a href="/me/">Profile</a></nav>
    <header><a href="/me/">me</a><h1>${kind}</h1></header>
    <main><div id="list" style="overflow-y:auto;height:500px"></div></main>
  </body></html>`, { url: `https://www.instagram.com/me/${kind}/`, runScripts: 'outside-only', pretendToBeVisual: true });
  const w = dom.window, d = w.document, list = d.getElementById('list');
  w.__requests = 0;
  w.fetch = () => { w.__requests++; return Promise.reject(new Error('no network in tests')); };
  const RealXHR = w.XMLHttpRequest;
  w.XMLHttpRequest = function () { w.__requests++; return new RealXHR(); };
  let shown = 0, loading = false, top = 0;
  function addRows() {
    const n = Math.min(12, total - shown);
    for (let i = 0; i < n; i++, shown++) {
      const row = d.createElement('div');
      row.innerHTML = `<a href="/user${shown}/"><img alt=""></a><a href="/user${shown}/">user${shown}</a><button>Remove</button>`;
      list.appendChild(row);
    }
    if (shown >= total && suggested && !d.getElementById('sugg')) {
      const h = d.createElement('div'); h.id = 'sugg';
      h.innerHTML = '<span>Suggested for you</span>';
      for (let i = 0; i < suggested; i++) h.innerHTML += `<div><a href="/stranger${i}/">stranger${i}</a></div>`;
      list.appendChild(h);
    }
  }
  Object.defineProperty(list, 'clientHeight', { get: () => 500 });
  Object.defineProperty(list, 'scrollHeight', { get: () => Math.max(501, list.children.length * 60) });
  Object.defineProperty(list, 'scrollTop', {
    get: () => top,
    set: v => {
      top = Math.min(v, Math.max(0, list.scrollHeight - 500));
      if (!loading && shown < total && top + 500 >= list.scrollHeight - 100) {
        loading = true;
        setTimeout(() => { addRows(); loading = false; }, 3); // the "network"
      }
    },
  });
  if (!noList) addRows();
  if (testClock) w.__instadmTest = true; // lets the test speed up the timings (never the caps)
  w.eval(script);
  return w;
}

async function run(w, kind, target, opt = FAST, timeout = 8000) {
  const c = w.__instadm.collect;
  const started = c.start(kind, 'me', target, opt);
  const t0 = Date.now();
  let s;
  while (Date.now() - t0 < timeout) {
    s = JSON.parse(c.status());
    if (!['running', 'waiting'].includes(s.state)) break;
    await sleep(10);
  }
  return { started, status: s, names: JSON.parse(c.take()) };
}

(async () => {
  {
    const w = mockPage('followers', 230);
    const { started, status, names } = await run(w, 'followers', 0);
    check('starts', started === 'started');
    check('reads the whole list', names.length === 230, `${names.length}, ${status.reason}`);
    check('ends at the end of the list', status.state === 'done' && status.reason === 'end_of_list', status.reason);
    check('no duplicates', new Set(names).size === names.length);
    check('never your own name or nav links', !names.includes('me') && !names.includes('explore'));
    check('makes no requests of its own', w.__requests === 0);
    check('take() forgets the names', JSON.parse(w.__instadm.collect.take()).length === 0);
  }
  {
    const w = mockPage('followers', 230);
    const { status, names } = await run(w, 'followers', 50);
    check('stops at the count Instagram shows', status.reason === 'reached_count' && names.length >= 50 && names.length < 80, `${names.length}`);
  }
  {
    const w = mockPage('following', 40, { suggested: 6 });
    const { names } = await run(w, 'following', 0);
    check('skips "Suggested for you"', names.length === 40 && !names.some(n => n.startsWith('stranger')), `${names.length}`);
  }
  {
    const w = mockPage('followers', 500);
    const c = w.__instadm.collect;
    c.start('followers', 'me', 0, { ...FAST, minDelay: 30, maxDelay: 30 });
    check('second start while running is refused', c.start('followers', 'me', 0, FAST) === 'busy');
    await sleep(100);
    c.stop();
    const s = JSON.parse(c.status());
    check('Stop stops it', s.state === 'stopped' && s.reason === 'you_stopped' && s.count > 0, JSON.stringify(s));
  }
  {
    const w = mockPage('followers', 500);
    const c = w.__instadm.collect;
    c.start('followers', 'me', 0, { ...FAST, minDelay: 20, maxDelay: 20 });
    await sleep(60);
    const box = w.document.createElement('div');
    box.setAttribute('role', 'dialog');
    box.textContent = 'Try Again Later. We restrict certain activity to protect our community.';
    w.document.body.appendChild(box);
    await sleep(80);
    const s = JSON.parse(c.status());
    check('stops at once on an Instagram limit message', s.state === 'limited', JSON.stringify(s));
  }
  {
    const w = mockPage('followers', 500);
    const c = w.__instadm.collect;
    c.start('followers', 'me', 0, { ...FAST, minDelay: 20, maxDelay: 20 });
    await sleep(50);
    w.history.pushState({}, '', '/me/');
    await sleep(60);
    const s = JSON.parse(c.status());
    check('stops when you leave the list', s.state === 'stopped' && s.reason === 'left_page', JSON.stringify(s));
  }
  {
    const w = mockPage('followers', 0, { noList: true });
    const { status } = await run(w, 'followers', 0);
    check('gives up when no list shows', status.state === 'error' && status.reason === 'no_list', JSON.stringify(status));
  }
  {
    const w = mockPage('followers', 10);
    check('refuses other pages / names', w.__instadm.collect.start('reels', 'me') === 'bad_args' &&
      w.__instadm.collect.start('followers', 'explore') === 'bad_args');
    const { status } = await run(mockPage('followers', 10), 'following', 0);
    check("won't read a list you're not on", status.reason === 'left_page', status.reason);
  }
  {
    const w = mockPage('followers', 1300);
    const { status, names } = await run(w, 'followers', 0, { ...FAST, maxNames: 5000 }, 20000);
    check('never reads more than 1,000 names', names.length === 1000 && status.reason === 'max_names', `${names.length} ${status.reason}`);
  }
  {
    const w = mockPage('followers', 300, { testClock: false });
    const c = w.__instadm.collect;
    c.start('followers', 'me', 0, FAST);
    await sleep(300);
    const s = JSON.parse(c.status());
    c.stop();
    check('real pages keep the slow pace whatever is passed', s.steps === 1 && s.count === 12, JSON.stringify(s));
  }
  {
    const w = mockPage('followers', 0);
    w.document.querySelector('header').innerHTML +=
      '<a href="/me/followers/"><span>1,234</span> followers</a><a href="/me/following/"><span>1.2K</span> following</a>';
    const counts = JSON.parse(w.__instadm.followCounts('me'));
    check('reads exact counts, skips rounded ones', counts.followers === 1234 && counts.following === -1, JSON.stringify(counts));
  }
  console.log(fail ? `${fail} FAILED` : 'ALL PASS');
  process.exitCode = fail ? 1 : 0;
})();
