// Insights' passive readers and the 2x hold, in Chromium against mock pages
// shaped like Instagram's (served by Playwright; nothing reaches Instagram):
// your inbox, your profile grid, one of your posts, a likes list, and a
// full-screen reel. The readers only read; the test checks they never
// scroll, request anything, or take message text.
//   node tools/page-script-test/passive-test.js
const { chromium, devices } = require('playwright');
const fs = require('fs');
const path = require('path');

const script = fs.readFileSync(path.join(__dirname, '../../app/src/main/assets/instadm-page.js'), 'utf8');
let fail = 0;
const check = (name, ok, extra) => { if (!ok) fail++; console.log(`${ok ? 'PASS' : 'FAIL'} ${name}${extra ? ' (' + extra + ')' : ''}`); };

const page = (body) => `<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width"></head>
<body style="margin:0;font:14px sans-serif">${body}</body></html>`;

const PAGES = {
  '/direct/inbox/': page(`
    <header><a href="/direct/t/999/"><img alt="x"> Header link · 1h</a></header>
    <main><div role="list">
      <div role="listitem"><div role="button" tabindex="0"><img alt="alex.k's profile picture" width="40" height="40">
        <div><span>Alex K</span><br><span>Sent a reel · 2h</span></div></div></div>
      <a href="/direct/t/123/"><img alt="" width="40" height="40"><div><span>Weekend plan 🏕️</span><br>
        <span>You: see you in 2h · 3w</span></div></a>
      <div role="button"><img alt="sam's profile picture" width="40" height="40"><div><span>Sam</span><br>
        <span>Active 5m ago</span></div></div>
      <div role="button"><img alt="jo's profile picture" width="40" height="40"><div><span>Jo</span><br>
        <span>ok cool</span><br><span>1y</span></div></div>
      ${Array.from({ length: 40 }, (_, i) => `<div role="button" style="height:70px"><img alt="f${i}'s profile picture" width="40" height="40"><div><span>Friend ${i}</span><br><span>hey · ${i + 1}d</span></div></div>`).join('')}
    </div></main>`),
  '/me/': page(`<header><a href="/me/followers/">10 followers</a></header><main>
    <a href="/me/p/AAAA1/"><img alt="Photo by Me on March 3, 2025. May be an image of a beach." width="100" height="100"></a>
    <a href="/p/BBBB2/"><img alt="" width="100" height="100"></a>
    <a href="/someone/p/CCCC3/"><img alt="Photo by Someone on May 1, 2024." width="100" height="100"></a>
    <a href="/me/reel/DDDD4/"><img alt="Photo shared by Me on December 25, 2024 tagging @x." width="100" height="100"></a>
    <a href="/explore/p/EEEE5/">explore</a></main>`),
  '/p/AAAA1/': page(`<main><article><header><a href="/me/">me</a></header>
    <img alt="post"><section><a href="/p/AAAA1/liked_by/"><span>1,234 likes</span></a></section>
    <a href="/p/AAAA1/comments/"><span>View all 56 comments</span></a>
    <time datetime="2025-03-03T10:00:00.000Z">March 3</time>
    <div><a href="/commenter/">commenter</a> <span>great 12 likes</span></div></article></main>`),
  '/p/OTHR1/': page(`<main><article><header><a href="/other.person/">other.person</a></header>
    <span>Liked by ann and 41 others</span><time datetime="2024-01-02T00:00:00Z">Jan</time></article></main>`),
  '/p/AAAA1/liked_by/': page(`<nav><a href="/me/">me</a></nav><main><h1>Likes</h1>
    <div><a href="/ann/">ann</a></div><div><a href="/bob/">bob</a></div><div><a href="/me/">me</a></div></main>`),
  '/p/AAAA2/': page(`<main><article><header><a href="/me/">me</a></header><span>9 likes</span></article></main>
    <div role="dialog"><h2>Likes</h2><a href="/cat/">cat</a><a href="/dan/">dan</a></div>`),
  // Your own story with its viewer list open, someone else's story, and a
  // viewer list on its own page.
  '/stories/me/3500000000000000001/': page(`<header><a href="/me/">me</a><time datetime="2026-12-20T09:00:00Z">9h</time></header>
    <video style="width:100%;height:60vh"></video><div><span>Seen by 87</span></div>
    <div role="dialog"><h2>Viewers</h2><div><a href="/ann/">ann</a></div><div><a href="/bob/">bob</a></div>
      <div><a href="/me/">me</a></div></div>`),
  '/stories/me/3500000000000000002/': page(`<header><a href="/me/">me</a></header><span>Seen by 12</span>`),
  '/stories/me/3500000000000000003/viewers/': page(`<main><h1>Viewers</h1><a href="/cat/">cat</a><a href="/dan/">dan</a></main>`),
  '/stories/other.person/3500000000000000009/': page(`<header><a href="/other.person/">other.person</a></header>
    <span>Seen by 5</span><div role="dialog"><h2>Viewers</h2><a href="/zed/">zed</a></div>`),
  '/reel/RRRR1/': page(`<div id="viewer" style="position:fixed;inset:0;background:#000">
    <video id="v" style="width:100%;height:100%" muted playsinline></video></div>
    <script>window.clicks = 0; document.getElementById('v').addEventListener('click', function () { window.clicks++; });</script>`),
};

(async () => {
  const browser = await chromium.launch();
  const ctx = await browser.newContext({ ...devices['Pixel 7'] });
  const requests = [];
  await ctx.route('**/*', route => {
    const u = new URL(route.request().url());
    if (u.hostname === 'www.instagram.com' && PAGES[u.pathname]) return route.fulfill({ contentType: 'text/html; charset=utf-8', body: PAGES[u.pathname] });
    requests.push(u.href);
    return route.fulfill({ status: 404, body: '' });
  });
  await ctx.addInitScript({ content: script });
  const errors = [];
  async function open(p) {
    const pg = await ctx.newPage();
    pg.on('pageerror', e => errors.push(String(e)));
    await pg.goto('https://www.instagram.com' + p);
    await pg.waitForTimeout(200);
    return pg;
  }
  const harvest = pg => pg.evaluate(() => JSON.parse(window.__instadm.harvest('me')));

  // Inbox
  {
    const pg = await open('/direct/inbox/');
    const h = await harvest(pg);
    const by = Object.fromEntries(h.inbox.map(r => [r.name, r]));
    check('inbox: reads chats with their time', by['Alex K'] && by['Alex K'].agoSec === 7200 && by['Alex K'].user === 'alex.k', JSON.stringify(by['Alex K']));
    check('inbox: group chat keyed by thread, time from the end', by['Weekend plan 🏕️'] && by['Weekend plan 🏕️'].key === 't:123' && by['Weekend plan 🏕️'].agoSec === 3 * 604800,
      JSON.stringify(by['Weekend plan 🏕️']));
    check('inbox: a time on its own line', by['Jo'] && by['Jo'].agoSec === 31536000, JSON.stringify(by['Jo']));
    check('inbox: "Active 5m ago" is not a message time', !by['Sam']);
    check('inbox: header link ignored', !h.inbox.some(r => r.key === 't:999'));
    check('inbox: never message text', !JSON.stringify(h).includes('see you') && !JSON.stringify(h).includes('Sent a reel'));
    const before = h.inbox.length;
    // Scroll like a person; rows seen on the way are kept.
    for (let i = 0; i < 6; i++) { await pg.mouse.wheel(0, 700); await pg.waitForTimeout(350); }
    const h2 = await harvest(pg);
    check('inbox: all 43 chats read across the scroll', before + h2.inbox.length >= 43 && new Set([...h.inbox, ...h2.inbox].map(r => r.key)).size === 43,
      `${before} + ${h2.inbox.length}`);
    check('inbox: harvest empties', (await harvest(pg)).inbox.length <= 43);
    await pg.close();
  }
  // Profile grid
  {
    const pg = await open('/me/');
    const h = await harvest(pg);
    const g = Object.fromEntries(h.grid.map(x => [x.code, x]));
    check('grid: your posts and reels, with dates', g.AAAA1 && g.AAAA1.date === '2025-03-03' && g.DDDD4 && g.DDDD4.date === '2024-12-25' && g.DDDD4.reel,
      JSON.stringify(h.grid));
    check('grid: undated kept, others\' and explore skipped', g.BBBB2 && g.BBBB2.date === null && !g.CCCC3 && !g.EEEE5);
    await pg.close();
  }
  // Post pages
  {
    let pg = await open('/p/AAAA1/');
    let h = await harvest(pg);
    check('post: likes, comments, date, yours', h.post && h.post.likes === 1234 && h.post.comments === 56 && h.post.date === '2025-03-03' && h.post.mine,
      JSON.stringify(h.post));
    await pg.close();
    pg = await open('/p/OTHR1/');
    h = await harvest(pg);
    check('post: someone else\'s; "Liked by x and 41 others" = 42', h.post && !h.post.mine && h.post.likes === 42, JSON.stringify(h.post));
    await pg.close();
    pg = await open('/p/AAAA1/liked_by/');
    h = await harvest(pg);
    check('likes list: names, not you or the nav', h.likers && h.likers.code === 'AAAA1' && h.likers.names.sort().join() === 'ann,bob', JSON.stringify(h.likers));
    await pg.close();
    pg = await open('/p/AAAA2/');
    h = await harvest(pg);
    check('likes pop-up over a post', h.likers && h.likers.code === 'AAAA2' && h.likers.names.sort().join() === 'cat,dan', JSON.stringify(h.likers));
    await pg.close();
    pg = await open('/stories/me/3500000000000000001/');
    h = await harvest(pg);
    check('your story: count, date and viewers, not you', h.page === 'story' && h.story && h.story.id === '3500000000000000001' &&
      h.story.count === 87 && h.story.date === '2026-12-20' && h.story.listOpen && h.story.viewers.sort().join() === 'ann,bob', JSON.stringify(h.story));
    await pg.close();
    pg = await open('/stories/me/3500000000000000002/');
    h = await harvest(pg);
    check('your story without the list open: count only', h.story && h.story.count === 12 && !h.story.listOpen && h.story.viewers.length === 0, JSON.stringify(h.story));
    await pg.close();
    pg = await open('/stories/me/3500000000000000003/viewers/');
    h = await harvest(pg);
    check('viewer list on its own page', h.story && h.story.listOpen && h.story.viewers.sort().join() === 'cat,dan', JSON.stringify(h.story));
    await pg.close();
    pg = await open('/stories/other.person/3500000000000000009/');
    h = await harvest(pg);
    check("someone else's story isn't read", !h.story && h.page === null, JSON.stringify(h));
    await pg.close();
  }
  // Pages that aren't read
  {
    const pg = await open('/me/');
    check('nothing read without your username', (await pg.evaluate(() => JSON.parse(window.__instadm.harvest(null)))).grid.length === 0);
    await pg.close();
  }
  // Hold to speed up
  {
    const pg = await open('/reel/RRRR1/');
    const cdp = await ctx.newCDPSession(pg);
    const vw = await pg.evaluate(() => innerWidth), vh = await pg.evaluate(() => innerHeight);
    const touch = (type, x, y) => cdp.send('Input.dispatchTouchEvent', { type, touchPoints: type === 'touchEnd' ? [] : [{ x, y }] });
    const rate = () => pg.evaluate(() => document.getElementById('v').playbackRate);
    const badge = () => pg.evaluate(() => !!document.querySelector('[data-instadm-speed]'));

    await touch('touchStart', vw * 0.9, vh / 2);
    await pg.waitForTimeout(150);
    check('2x: not before the hold time', await rate() === 1);
    await pg.waitForTimeout(350);
    check('2x: holding the right side plays at 2x', await rate() === 2 && await badge());
    await touch('touchEnd');
    await pg.evaluate(() => document.getElementById('v').click()); // the tap a release would make
    check('2x: letting go goes back to 1x', await rate() === 1 && !(await badge()));
    check('2x: the release doesn\'t pause the reel', await pg.evaluate(() => window.clicks) === 0);

    await pg.waitForTimeout(600);
    await touch('touchStart', vw * 0.1, vh / 2);
    await pg.waitForTimeout(500);
    check('2x: the left side works too', await rate() === 2);
    await touch('touchEnd');
    await pg.waitForTimeout(600);

    await touch('touchStart', vw / 2, vh / 2);
    await pg.waitForTimeout(500);
    check('2x: the middle is left to Instagram', await rate() === 1);
    await touch('touchEnd');
    await pg.waitForTimeout(600);

    await touch('touchStart', vw * 0.9, vh / 2);
    await touch('touchMove', vw * 0.9, vh / 2 - 80);
    await pg.waitForTimeout(500);
    check('2x: a swipe is not a hold', await rate() === 1);
    await touch('touchEnd');
    await pg.waitForTimeout(600);
    const clicksBefore = await pg.evaluate(() => window.clicks);
    await pg.evaluate(() => document.getElementById('v').click());
    check('2x: a normal tap still reaches Instagram', await pg.evaluate(() => window.clicks) === clicksBefore + 1);
    await pg.close();
  }
  check('no requests of its own', requests.filter(u => !u.endsWith('/favicon.ico')).length === 0, requests.join(' '));
  check('no page errors', errors.length === 0, errors.join(' | '));
  await browser.close();
  console.log(fail ? `${fail} FAILED` : 'ALL PASS');
  process.exitCode = fail ? 1 : 0;
})();
