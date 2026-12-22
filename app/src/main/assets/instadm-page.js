/*
 * Injected into instagram.com by InstaDM.
 *
 * 1. Hides the Home, Explore and Reels buttons, app-store / open-in-app links,
 *    and Instagram's own bottom tab bar (the app has its own native bar).
 * 2. Removes "Open the app" / "Use the app" banners and pop-ups.
 * 3. Locks the full-screen reel viewer: a reel opened from a DM plays, but
 *    swiping up/down to the next reel does nothing.
 * 4. Small app-like polish: no grey tap flash, gentle fade when switching
 *    chats, pop-ups that ease in.
 * 5. Finds the logged-in username for the app's Profile tab (when asked).
 * 6. Insights: while you scroll your own followers / following list, reads
 *    the usernames that appear on screen (see below). Never scrolls itself.
 *    Also notes, passively, your inbox's chat names and times, your posts'
 *    dates, likes and likers, for the app's Insights screen.
 * 7. Hold the left or right side of a full-screen reel to play it at 2x.
 * 8. Back closes a reel viewer or pop-up before leaving the page under it.
 * 9. Reports what worked, for the app's App health screen (counts only).
 *
 * Banner detection is deliberately cautious. It only acts on text that is
 * inside an element pinned to the screen (position fixed/sticky) or a dialog,
 * never on text inside chats: a pinned box that contains a text box (the
 * message composer) or a lot of text (a conversation) is never touched.
 * Pop-ups are closed with their own "Not now" / "Close" button when they have
 * one, so the page doesn't stay greyed out; otherwise they are hidden.
 *
 * Plain ES5 with no dependencies, so it runs on old WebViews too.
 */
(function () {
  'use strict';
  if (window.__instadm) return;
  // Counters, readable from devtools/tests: what the script did and what it cost.
  window.__instadm = { hidden: 0, dismissed: 0, tabBarsHidden: 0, scans: 0, scanMs: 0, maxScanMs: 0 };

  var HIDE_CSS =
    'a[href="/"], a[href="/explore/"], a[href^="/explore/"],' +
    'a[href="/reels/"], a[href^="/reels/"],' +
    'a[href*="play.google.com/store"], a[href*="apps.apple.com"],' +
    'a[href^="intent:"], a[href^="instagram:"]' +
    '{ display: none !important; }' +
    '[data-instadm-hidden] { display: none !important; }' +
    // App-like polish. Only broad, layout-neutral rules (opacity, the
    // pop-up's own transform), so nothing moves or breaks if Instagram
    // restructures its page.
    'html { -webkit-tap-highlight-color: transparent; }' + // inherited by everything
    '@keyframes instadm-fade { from { opacity: 0; } to { opacity: 1; } }' +
    '@keyframes instadm-pop { from { opacity: 0; transform: translateY(12px) scale(.98); }' +
    ' to { opacity: 1; transform: none; } }' +
    '.instadm-route-in { animation: instadm-fade .2s ease-out both; }' +
    '[role="dialog"] { animation: instadm-pop .2s cubic-bezier(.2,.8,.2,1) both; }' +
    '@media (prefers-reduced-motion: reduce) {' +
    ' .instadm-route-in, [role="dialog"] { animation: none !important; } }';

  // "Open app", "Use the app", "Get the Instagram app", "See this post in the app", ...
  var APP_TEXT = new RegExp(
    '\\b(open|use|get|download|install|switch to|continue (in|on)|' +
      '(see|view|watch) (this|more|it)( \\w+)? (in|on))' +
      ' (the )?(instagram )?app\\b|' +
      '\\bopen instagram\\b|' +
      '\\b(better|best|easier|more) (in|on) the (instagram )?app\\b',
    'i'
  );
  // Every phrase above has one of these in it; checking for them first skips
  // the slow pattern for nearly all the text on the page.
  var APP_WORD = /app|instagram/i;
  function appText(t) { return APP_WORD.test(t) && APP_TEXT.test(t); }
  var DISMISS_TEXT = new RegExp(
    '^(not now|close|dismiss|no,? thanks|cancel|' +
      '(continue|stay) (in|on|with) (the )?(browser|web|website|mobile web)|' +
      'use (the )?(web|browser|website))$',
    'i'
  );
  var MAX_BOX_TEXT = 300; // more text than this = probably content, not a banner
  var MAX_MATCH_TEXT = 200;
  var MAX_CLIMB = 12;
  var handledDialogs = typeof WeakSet === 'function' ? new WeakSet() : null;

  function addStyle() {
    if (document.getElementById('instadm-style')) return;
    var root = document.head || document.documentElement;
    if (!root) return;
    var s = document.createElement('style');
    s.id = 'instadm-style';
    s.textContent = HIDE_CSS;
    root.appendChild(s);
  }

  function textOf(el) {
    return (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim();
  }

  function isPinned(el) {
    if (el.getAttribute) {
      var role = el.getAttribute('role');
      if (role === 'dialog' || role === 'alertdialog' || el.getAttribute('aria-modal') === 'true') {
        return true;
      }
    }
    var pos = window.getComputedStyle(el).position;
    return pos === 'fixed' || pos === 'sticky';
  }

  function isDialog(el) {
    var role = el.getAttribute('role');
    return role === 'dialog' || role === 'alertdialog' || el.getAttribute('aria-modal') === 'true';
  }

  function hasTextInput(el) {
    return !!el.querySelector('textarea, input[type="text"], input:not([type]), [contenteditable="true"], [role="textbox"]');
  }

  function interactive(el) {
    return el.querySelectorAll('a, button, [role="button"], [role="link"]');
  }

  function isAppOrDismissControl(el) {
    var t = textOf(el);
    var label = el.getAttribute('aria-label') || '';
    return appText(t) || DISMISS_TEXT.test(t) || DISMISS_TEXT.test(label) ||
      /^(close|dismiss)$/i.test(label) || t === '×' || t === '✕';
  }

  /** The control (button/link) containing node, if any, within the box. */
  function controlFor(node, box) {
    var el = node;
    while (el && el !== box) {
      if (el.matches && el.matches('a, button, [role="button"], [role="link"]')) return el;
      el = el.parentElement;
    }
    return null;
  }

  function hide(el) {
    if (el.hasAttribute('data-instadm-hidden')) return;
    el.setAttribute('data-instadm-hidden', '');
    window.__instadm.hidden++;
  }

  function tryDismiss(box) {
    var controls = interactive(box);
    for (var i = 0; i < controls.length; i++) {
      var c = controls[i];
      var t = textOf(c);
      var label = c.getAttribute('aria-label') || '';
      if (DISMISS_TEXT.test(t) || DISMISS_TEXT.test(label) || /^(close|dismiss)$/i.test(label)) {
        c.click();
        window.__instadm.dismissed++;
        return true;
      }
    }
    return false;
  }

  /** Grow from the pinned box to wrappers that hold nothing else (e.g. a dimmed backdrop). */
  function outermostWrapper(box) {
    var boxText = textOf(box);
    var el = box;
    while (el.parentElement && el.parentElement !== document.body &&
           el.parentElement !== document.documentElement &&
           textOf(el.parentElement) === boxText && isPinned(el.parentElement)) {
      el = el.parentElement;
    }
    return el;
  }

  function handleMatch(textNode) {
    if (!textNode.isConnected) return; // removed by an earlier match in this scan
    var start = textNode.parentElement;
    if (!start || start.closest('[data-instadm-hidden]')) return;

    // Find the nearest pinned ancestor; text that isn't pinned is page content.
    var box = null;
    var el = start;
    for (var i = 0; el && i < MAX_CLIMB; i++, el = el.parentElement) {
      if (el === document.body || el === document.documentElement) break;
      if (isPinned(el)) { box = el; break; }
    }
    if (!box) return;
    if (hasTextInput(box)) return; // composer / conversation: never touch
    if (textOf(box).length > MAX_BOX_TEXT) return; // too much content to be a banner

    var control = controlFor(textNode.parentElement, box);
    var others = 0;
    var all = interactive(box);
    for (var j = 0; j < all.length; j++) {
      if (!isAppOrDismissControl(all[j])) others++;
    }

    if (isDialog(box) || box.querySelector('[role="dialog"], [aria-modal="true"]')) {
      if (handledDialogs) {
        if (handledDialogs.has(box)) return; // already clicked "Not now" once
        handledDialogs.add(box);
      }
      if (tryDismiss(box)) {
        // If the page didn't remove it, hide it ourselves.
        setTimeout(function () { if (box.isConnected) hide(outermostWrapper(box)); }, 400);
      } else {
        hide(outermostWrapper(box));
      }
      return;
    }
    if (others > 1 && control) {
      // A real header/toolbar that also has an "Open app" button: hide just the button.
      hide(control);
      return;
    }
    if (others > 1) return; // pinned bar with other controls but the text isn't a button: leave it
    hide(outermostWrapper(box));
  }

  // ---- Instagram's bottom tab bar --------------------------------------------
  // Recognised by what it is rather than by class names (which change): a
  // short, full-width box pinned to the bottom of the screen holding at least
  // two of Instagram's main links. Never a box with a text box in it, so the
  // message composer can't be mistaken for it.
  var TAB_LINKS = 'a[href="/"], a[href="/explore/"], a[href="/reels/"], a[href="/direct/inbox/"]';

  function tabBarFor(link) {
    var vw = window.innerWidth, vh = window.innerHeight;
    var el = link.parentElement;
    for (var i = 0; el && el !== document.body && i < MAX_CLIMB; i++, el = el.parentElement) {
      var pos = window.getComputedStyle(el).position;
      if (pos !== 'fixed' && pos !== 'sticky') continue;
      var r = el.getBoundingClientRect();
      var atBottom = r.bottom >= vh - 4 && r.top >= vh / 2;
      if (!atBottom || r.width < vw * 0.9 || r.height > 120) return null;
      if (hasTextInput(el) || el.querySelectorAll(TAB_LINKS).length < 2) return null;
      return el;
    }
    return null;
  }

  /** Whether any changed element is, or holds, one of those links (no layout needed). */
  var tabCheck = true;
  function touchesTabLinks(nodes) {
    for (var i = 0; i < nodes.length; i++) {
      var n = nodes[i];
      if (n.nodeType === 1 && (n.matches(TAB_LINKS) || n.querySelector(TAB_LINKS))) return true;
    }
    return false;
  }

  function hideTabBar() {
    var links = document.querySelectorAll(TAB_LINKS);
    for (var i = 0; i < links.length; i++) {
      if (links[i].closest('[data-instadm-hidden]')) continue;
      var bar = tabBarFor(links[i]);
      if (bar) {
        bar.setAttribute('data-instadm-tabbar', '');
        if (!bar.hasAttribute('data-instadm-hidden')) window.__instadm.tabBarsHidden++;
        hide(bar);
      }
    }
  }

  // ---- Your username, for the app's Profile tab ----------------------------
  // Read only from the Profile button in Instagram's own navigation (the link
  // to "/<you>/" holding your profile picture or the word Profile), never from
  // chats, where links to other people's profiles are everywhere. If two
  // different names turn up, give up rather than guess. The app asks for it
  // when you tap Profile; findUsername(true) may then make one
  // request to Instagram's own "current user" endpoint, which its website
  // uses itself, and answers 'pending' until it's back.
  var RESERVED = ('direct explore reels reel p tv stories accounts challenge two_factor ' +
    'auth_platform about legal developer web api emails session oauth privacy help graphql ' +
    'ajax static data').split(' ');
  var USERNAME = /^[a-z0-9._]{1,30}$/;

  function cleanName(u) {
    u = (u || '').toLowerCase();
    return USERNAME.test(u) && RESERVED.indexOf(u) < 0 ? u : null;
  }

  function usernameFromNav() {
    var found = null;
    var links = document.querySelectorAll(
      'nav a[href], [role="navigation"] a[href], [data-instadm-tabbar] a[href]');
    for (var i = 0; i < links.length; i++) {
      var a = links[i];
      var m = /^\/([^\/?#]+)\/?$/.exec(a.getAttribute('href') || '');
      var u = m && cleanName(m[1]);
      if (!u) continue;
      var img = a.querySelector('img[alt]');
      var alt = img ? (img.getAttribute('alt') || '').toLowerCase() : '';
      var label = (a.getAttribute('aria-label') || '') + ' ' + textOf(a);
      if (alt.indexOf(u + "'s profile picture") !== 0 && !/\bprofile\b/i.test(label)) continue;
      if (found && found !== u) return null; // two candidates: don't guess
      found = u;
    }
    return found;
  }

  var fetched = null, fetching = false;
  function fetchUsername() {
    if (fetching || typeof fetch !== 'function') return;
    fetching = true;
    fetch('/api/v1/accounts/current_user/?edit=true', {
      credentials: 'include',
      headers: { 'X-IG-App-ID': '936619743392459', 'X-Requested-With': 'XMLHttpRequest' },
    }).then(function (r) { return r.ok ? r.json() : null; })
      .then(function (j) { fetched = cleanName(j && j.user && j.user.username); })
      .catch(function () { /* the app falls back to asking */ })
      .then(function () { fetching = false; window.__instadm.usernameLookups++; });
  }

  window.__instadm.usernameLookups = 0;
  window.__instadm.findUsername = function (mayFetch) {
    var u = null;
    try { u = usernameFromNav(); } catch (e) { /* fall through */ }
    if (u) return u;
    if (fetched) return fetched;
    if (!mayFetch) return null;
    if (!fetching && window.__instadm.usernameLookups > 0) { // already tried once
      window.__instadm.usernameLookups = 0;
      return null;
    }
    fetchUsername();
    return 'pending';
  };

  // ---- Scanning --------------------------------------------------------------
  // The first scan walks the whole page. After that only what changed is
  // checked (new elements, edited text outside the message box), with a full
  // re-check at most every FULL_SCAN_MS as a safety net. Typing in the
  // message box is ignored entirely: it can't create a banner.
  var FULL_SCAN_MS = 5000;
  var MAX_DIRTY = 400; // more changes than this at once: just re-check everything
  var dirty = [];
  var needFull = true;
  var lastFull = 0;

  function inEditable(node) {
    var el = node.nodeType === 1 ? node : node.parentElement;
    return !!(el && el.closest && el.closest('[contenteditable="true"], [role="textbox"], textarea, input'));
  }

  function onMutations(records) {
    for (var i = 0; i < records.length; i++) {
      var r = records[i];
      if (r.type === 'childList') {
        for (var j = 0; j < r.addedNodes.length; j++) {
          var n = r.addedNodes[j];
          if ((n.nodeType === 1 || n.nodeType === 3) && !inEditable(n)) dirty.push(n);
        }
      } else if (r.type === 'characterData' && !inEditable(r.target)) {
        dirty.push(r.target);
      }
    }
    if (dirty.length > MAX_DIRTY) { dirty = []; needFull = true; }
    if (dirty.length || needFull) schedule();
  }

  var editableFilter = {
    acceptNode: function (n) {
      if (n.nodeType === 3) return NodeFilter.FILTER_ACCEPT;
      // Skip the message box and everything inside it.
      if (n.isContentEditable || n.tagName === 'TEXTAREA' || n.tagName === 'INPUT' ||
          (n.getAttribute && n.getAttribute('role') === 'textbox')) {
        return NodeFilter.FILTER_REJECT;
      }
      return NodeFilter.FILTER_SKIP;
    },
  };

  function collectMatches(root, out) {
    if (root.nodeType === 3) {
      var tv = root.nodeValue;
      if (tv && tv.length <= MAX_MATCH_TEXT && appText(tv)) out.push(root);
      return;
    }
    var walker = document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT, editableFilter, false);
    var node;
    while ((node = walker.nextNode())) {
      var v = node.nodeValue;
      if (v && v.length <= MAX_MATCH_TEXT && appText(v)) out.push(node);
    }
  }

  function scan() {
    var t0 = performance.now();
    try { scanInner(); } finally {
      var ms = performance.now() - t0;
      var st = window.__instadm;
      st.scans++;
      st.scanMs += ms;
      if (ms > st.maxScanMs) st.maxScanMs = ms;
    }
  }

  function scanInner() {
    addStyle();
    var body = document.body;
    if (!body) return;
    var now = Date.now();
    if (!needFull && dirty.length && now - lastFull > FULL_SCAN_MS) needFull = true;
    // Finding the tab bar means measuring the layout, so only do it when it
    // could have changed: full re-checks, page changes, or new tab links.
    if (tabCheck || needFull || touchesTabLinks(dirty)) {
      tabCheck = false;
      try { hideTabBar(); } catch (e) { /* never break the page */ }
    }
    var roots;
    if (needFull) {
      roots = [body];
      needFull = false;
      lastFull = now;
    } else {
      roots = dirty;
    }
    dirty = [];
    var matches = [];
    for (var r = 0; r < roots.length; r++) {
      if (roots[r].isConnected) collectMatches(roots[r], matches);
    }
    for (var i = 0; i < matches.length; i++) {
      try { handleMatch(matches[i]); } catch (e) { /* never break the page */ }
    }
  }

  var pending = false;
  function schedule() {
    if (pending) return;
    pending = true;
    setTimeout(function () { pending = false; scan(); checkViewer(); }, 250);
  }

  // ---- Gentle fade when moving between the inbox and a chat ----------------
  // Instagram changes pages with history.pushState; fade the main area in
  // after each change. Opacity only: transforms would shift pinned elements.
  function fadeMain() {
    var main = document.querySelector('main, [role="main"]');
    if (!main) return;
    main.classList.remove('instadm-route-in');
    void main.offsetWidth; // restart the animation
    main.classList.add('instadm-route-in');
    setTimeout(function () { main.classList.remove('instadm-route-in'); }, 300);
  }
  var lastPath = location.pathname;
  function onRoute() {
    if (location.pathname === lastPath) return;
    lastPath = location.pathname;
    setTimeout(fadeMain, 30); // let the new page render first
    checkViewerSoon();
    tabCheck = true; // the new page may bring Instagram's tab bar back
    schedule();
  }
  ['pushState', 'replaceState'].forEach(function (name) {
    var original = history[name];
    history[name] = function () {
      var result = original.apply(this, arguments);
      try { onRoute(); } catch (e) { /* never break navigation */ }
      return result;
    };
  });
  window.addEventListener('popstate', onRoute);

  // ---- Reel viewer: watch the one you opened, no scrolling to the next ----
  // The viewer opens on top of the chat without changing the address, so it
  // is recognised by what it is: a video filling most of the screen. While
  // one is on screen, vertical swipes are cancelled and any scroll that still
  // happens (e.g. scripted) is put back. Horizontal moves and taps (play,
  // pause, mute, the X) still work; close it with the X or Back.
  function fullScreenVideo() {
    var videos = document.getElementsByTagName('video');
    var vw = window.innerWidth, vh = window.innerHeight;
    for (var i = 0; i < videos.length; i++) {
      var r = videos[i].getBoundingClientRect();
      if (r.width >= vw * 0.8 && r.height >= vh * 0.6 &&
          r.top < vh / 2 && r.bottom > vh / 2) {
        return videos[i];
      }
    }
    return null;
  }

  function scrollersAround(el) {
    var list = [];
    for (var n = el.parentElement; n; n = n.parentElement) {
      var oy = window.getComputedStyle(n).overflowY;
      if ((oy === 'auto' || oy === 'scroll') && n.scrollHeight > n.clientHeight) {
        list.push({ el: n, top: n.scrollTop });
      }
    }
    var doc = document.scrollingElement;
    if (doc) list.push({ el: doc, top: doc.scrollTop });
    return list;
  }

  var lock = null; // { x, y, scrollers } while a touch starts on a reel viewer
  var touchStart = null;

  document.addEventListener('touchstart', function (e) {
    var t = e.touches[0];
    touchStart = t ? { x: t.clientX, y: t.clientY } : null;
    var video = fullScreenVideo();
    lock = video ? { scrollers: scrollersAround(video) } : null;
    watchSwipes(!!video);
  }, { capture: true, passive: true });

  function blockVerticalMove(e, x, y) {
    if (!lock || !touchStart) return;
    var dx = Math.abs(x - touchStart.x), dy = Math.abs(y - touchStart.y);
    if (dy > 8 && dy > dx) {
      if (e.cancelable) e.preventDefault();
      e.stopImmediatePropagation(); // keep Instagram's own swipe code from seeing it
      window.__instadm.reelSwipesBlocked = (window.__instadm.reelSwipesBlocked || 0) + 1;
    }
  }

  function onTouchMove(e) {
    var t = e.touches[0];
    if (t) holdMoved(t); // before the lock below can swallow the move
    if (t) blockVerticalMove(e, t.clientX, t.clientY);
  }

  // A touchmove listener that may cancel the move makes the phone ask the
  // page before every bit of scrolling, so a busy page means jerky chats. So
  // it can only cancel while a viewer is open; the rest of the time it just
  // listens and chats scroll on their own thread. The viewer is noticed when
  // its video starts, when the page changes, or at the latest on the first
  // touch (and that touch's scroll is still put back, below).
  var cancelling = null;
  function watchSwipes(on) {
    if (on === cancelling) return;
    cancelling = on;
    document.removeEventListener('touchmove', onTouchMove, true);
    document.addEventListener('touchmove', onTouchMove, { capture: true, passive: !on });
    document.removeEventListener('wheel', onWheel, true);
    if (on) document.addEventListener('wheel', onWheel, { capture: true, passive: false });
  }
  function checkViewer() {
    if (cancelling || document.getElementsByTagName('video').length) watchSwipes(!!fullScreenVideo());
  }
  function checkViewerSoon() { // viewers slide in: look again once they have
    setTimeout(checkViewer, 60);
    setTimeout(checkViewer, 500);
  }
  ['loadedmetadata', 'play', 'playing'].forEach(function (type) {
    document.addEventListener(type, checkViewerSoon, { capture: true, passive: true });
  });
  window.addEventListener('resize', checkViewerSoon, { passive: true });

  document.addEventListener('pointermove', function (e) {
    if (e.pointerType === 'touch') blockVerticalMove(e, e.clientX, e.clientY);
  }, { capture: true, passive: false });

  document.addEventListener('scroll', function (e) {
    if (!lock) return;
    if (!fullScreenVideo()) { lock = null; return; } // viewer closed
    var target = e.target === document ? document.scrollingElement : e.target;
    for (var i = 0; i < lock.scrollers.length; i++) {
      var s = lock.scrollers[i];
      if (s.el === target && Math.abs(s.el.scrollTop - s.top) > 1) {
        s.el.scrollTop = s.top;
      }
    }
  }, { capture: true, passive: true });

  function onWheel(e) {
    if (fullScreenVideo() && e.cancelable) e.preventDefault();
  }
  watchSwipes(false);

  // ---- Reading your own followers / following list (Insights) ---------------
  // Only while you're doing an Insights check. The app opens your own
  // /<you>/followers/ or /<you>/following/ page and YOU scroll it; this just
  // reads the usernames that appear on screen. It never scrolls, taps or
  // requests anything itself, so Instagram sees nothing but you scrolling.
  // It stops reading at the count your profile shows, when you tap Done or
  // Stop, if you leave the page, or when Instagram shows a "try again later"
  // message. Names stay in the page until the app takes them; nothing is sent.
  var LIMIT_TEXT = /\b(try again later|please wait a few minutes|we restrict certain activity|action blocked|temporarily blocked|too many requests)\b/i;
  var SUGGESTED_TEXT = /^\s*(suggested for you|suggestions for you|suggested)\s*$/i;
  var READ_EVERY = 400; // ms; also on scroll, at most every 150 ms

  var collect = { state: 'idle', kind: null, me: null, names: [], seen: {}, count: 0, reason: null, target: 0 };
  var readLinks = typeof WeakSet === 'function' ? new WeakSet() : null;
  var readTimer = null, lastRead = 0, suggested = null;

  function profileLinkName(a, me) {
    var m = /^\/([A-Za-z0-9._]{1,30})\/?$/.exec(a.getAttribute('href') || '');
    var u = m && cleanName(m[1]);
    return u && u !== me ? u : null;
  }

  // "Suggested for you" under your following list: those aren't yours. Found
  // by its text node (no layout work), and remembered while it's on the page.
  function suggestedHeading(scope) {
    if (suggested && suggested.isConnected) return suggested;
    suggested = null;
    var walker = document.createTreeWalker(scope, NodeFilter.SHOW_TEXT, null, false);
    var t;
    while ((t = walker.nextNode())) {
      if (t.nodeValue.length < 40 && SUGGESTED_TEXT.test(t.nodeValue)) {
        suggested = t.parentElement;
        return suggested;
      }
    }
    return null;
  }

  function onListPage(kind, me) {
    var p = location.pathname.toLowerCase().replace(/\/+$/, '');
    return p === '/' + me + '/' + kind;
  }

  // Instagram's "try again later" pop-up. Only short dialogs are read (the
  // followers list itself is a dialog on wide screens).
  function limitShown() {
    var boxes = document.querySelectorAll('[role="dialog"], [role="alertdialog"]');
    for (var i = 0; i < boxes.length; i++) {
      var t = boxes[i].textContent || '';
      if (t.length < 600 && LIMIT_TEXT.test(t)) return true;
    }
    return false;
  }

  function stopCollect(state, reason) {
    if (readTimer) clearInterval(readTimer);
    readTimer = null;
    document.removeEventListener('scroll', onListScroll, true);
    collect.state = state;
    collect.reason = reason || null;
  }

  function readNow() {
    if (collect.state !== 'reading') return;
    lastRead = Date.now();
    if (!onListPage(collect.kind, collect.me)) return stopCollect('stopped', 'left_page');
    if (limitShown()) return stopCollect('limited', 'instagram_limit');
    var dialog = document.querySelector('[role="dialog"]');
    var scope = dialog || document.querySelector('main') || document.body;
    if (!scope) return;
    var all = scope.querySelectorAll('a[href]');
    var fresh = [];
    for (var i = 0; i < all.length; i++) {
      if (readLinks && readLinks.has(all[i])) continue;
      fresh.push(all[i]);
    }
    if (!fresh.length) return;
    var cut = suggestedHeading(scope);
    for (var j = 0; j < fresh.length; j++) {
      var a = fresh[j];
      if (cut && (cut.compareDocumentPosition(a) & 4 /* FOLLOWING */)) continue; // re-checked later
      if (readLinks) readLinks.add(a);
      if (a.closest('nav, header, [role="navigation"], [data-instadm-tabbar]')) continue;
      var u = profileLinkName(a, collect.me);
      if (u && !collect.seen[u]) { collect.seen[u] = true; collect.names.push(u); collect.count++; }
    }
    if (collect.target && collect.count >= collect.target) stopCollect('done', 'reached_count');
  }

  function onListScroll() {
    if (Date.now() - lastRead >= 150) readNow();
  }

  window.__instadm.collect = {
    // kind: 'followers' or 'following'; me: your username; target: the count
    // your profile shows (reading stops there), or 0 if unknown.
    start: function (kind, me, target) {
      me = cleanName(me);
      if (!me || (kind !== 'followers' && kind !== 'following')) return 'bad_args';
      if (collect.state === 'reading') return 'busy';
      collect = { state: 'reading', kind: kind, me: me, names: [], seen: {}, count: 0, reason: null,
        target: target > 0 ? target : 0 };
      readLinks = typeof WeakSet === 'function' ? new WeakSet() : null;
      suggested = null;
      readTimer = setInterval(readNow, READ_EVERY);
      document.addEventListener('scroll', onListScroll, { capture: true, passive: true });
      readNow();
      return 'started';
    },
    // You tapped Done: read what's on screen one last time and finish.
    finish: function () {
      if (collect.state !== 'reading') return;
      readNow();
      if (collect.state === 'reading') stopCollect('done', 'you_finished');
    },
    stop: function () {
      if (collect.state === 'reading') stopCollect('stopped', 'you_stopped');
    },
    status: function () {
      return JSON.stringify({
        state: collect.state, kind: collect.kind, count: collect.count,
        target: collect.target, reason: collect.reason,
      });
    },
    // The names read since the last take(), then forgotten by the page.
    take: function () {
      var names = JSON.stringify(collect.names);
      collect.names = [];
      return names;
    },
  };

  // ---- Back closes what's open on top -------------------------------------
  // A reel opened in a chat plays in a viewer drawn over the chat, with no
  // page of its own in the history, so the phone's Back would leave the chat
  // too. The app asks here first: close the viewer (or a pop-up) with its own
  // Close button, or Escape, and only go back a page if nothing was open.
  // The Close button is looked for only inside the viewer, never in the page
  // around it: the chat's own Back arrow would take you to the chat list.
  var CLOSE_LABEL = /^(close|dismiss)$/i;

  function visible(el) { return el.getClientRects().length > 0; }

  function topDialog() {
    var d = document.querySelectorAll('[role="dialog"], [aria-modal="true"]');
    for (var i = d.length - 1; i >= 0; i--) if (visible(d[i])) return d[i];
    return null;
  }

  function closeButtonIn(scope) {
    var els = scope.querySelectorAll('[aria-label]');
    for (var i = 0; i < els.length; i++) {
      if (!CLOSE_LABEL.test((els[i].getAttribute('aria-label') || '').trim()) || !visible(els[i])) continue;
      return els[i].closest('button, [role="button"], a') || els[i];
    }
    return null;
  }

  // The smallest box around the video that has a Close button, stopping
  // before the box that holds the chat (its message box).
  function viewerCloseButton(video) {
    for (var el = video.parentElement, n = 0; el && el !== document.body && n < 12; el = el.parentElement, n++) {
      if (hasTextInput(el)) return null;
      var b = closeButtonIn(el);
      if (b) return b;
    }
    return null;
  }

  // Tapping the tab you're on: back to the top of the page or its main list.
  window.__instadm.toTop = function () {
    var smooth = !(window.matchMedia && matchMedia('(prefers-reduced-motion: reduce)').matches);
    var el = document.elementFromPoint(window.innerWidth / 2, window.innerHeight / 2);
    for (; el; el = el.parentElement) {
      if (el.scrollTop > 0) el.scrollTo({ top: 0, behavior: smooth ? 'smooth' : 'auto' });
    }
    window.scrollTo({ top: 0, behavior: smooth ? 'smooth' : 'auto' });
  };

  window.__instadm.overlayOpen = function (dialogsOnly) {
    return !!(topDialog() || (!dialogsOnly && fullScreenVideo()));
  };

  window.__instadm.closeOverlay = function (dialogsOnly) {
    var dialog = topDialog(), video = dialogsOnly ? null : fullScreenVideo();
    if (!dialog && !video) return 'none';
    var btn = dialog ? closeButtonIn(dialog) : null;
    if (!btn && video) btn = viewerCloseButton(video);
    if (btn) { btn.click(); return 'closed'; }
    var target = document.activeElement || document.body;
    ['keydown', 'keyup'].forEach(function (type) {
      target.dispatchEvent(new KeyboardEvent(type, { key: 'Escape', code: 'Escape', keyCode: 27, which: 27, bubbles: true }));
    });
    return 'escape';
  };

  // ---- Passive readers for Insights: your DMs list, your posts, likes ------
  // Nothing here scrolls, taps or requests anything. While you're on one of
  // these pages, it notes what is already on screen (also as you scroll),
  // and the app collects it every few seconds with harvest():
  // - your inbox: each chat's name and how long ago it was active ("2h",
  //   "3w"). Never message text.
  // - your profile grid: each post's code and date (from Instagram's own
  //   picture descriptions, "Photo by ... on March 3, 2024").
  // - one of your posts: its like and comment counts and date.
  // - a post's likes list: the usernames on it.
  // - one of your own stories: its viewer count and, while you have its
  //   viewer list open, the usernames on it.
  var AGO_UNITS = { s: 1, m: 60, min: 60, h: 3600, d: 86400, w: 604800, y: 31536000 };
  var AGO_END = /[·•]\s*(\d+)\s*(min|s|m|h|d|w|y)\s*$/i;
  var AGO_ALONE = /^(\d+)\s*(min|s|m|h|d|w|y)$/i;
  var MONTHS = 'january february march april may june july august september october november december'.split(' ');
  var GRID_DATE = /\bon ([A-Z][a-z]+) (\d{1,2}), (\d{4})/;
  var passiveMe = null, passiveLast = 0;
  var harvestBuf = null;
  function resetHarvest() {
    harvestBuf = { inbox: {}, grid: {}, post: null, likers: null, story: null,
      stats: { inboxRows: 0, inboxNoTime: 0, inboxFromPicture: 0, gridItems: 0, gridDated: 0 } };
  }
  resetHarvest();

  // Inbox rows already read, and the text they had: measuring a row's text
  // makes the browser lay the page out, so only rows that changed are read.
  var rowText = typeof WeakMap === 'function' ? new WeakMap() : null;

  function passivePage(me) {
    var raw = location.pathname, p = raw.replace(/\/+$/, '') + '/';
    if (/^\/direct\/inbox\//i.test(p)) return { kind: 'inbox' };
    if (!me) return null;
    var sm = /^\/stories\/([A-Za-z0-9._]+)\/(\d+)\/(?:[a-z_]+\/)?$/.exec(p);
    if (sm) return sm[1].toLowerCase() === me ? { kind: 'story', id: sm[2] } : null;
    var m = /^\/(?:([A-Za-z0-9._]+)\/)?(?:p|reel|tv)\/([A-Za-z0-9_-]+)\/liked_by\/$/.exec(p);
    if (m) return { kind: 'likers', code: m[2] };
    m = /^\/(?:([A-Za-z0-9._]+)\/)?(?:p|reel|tv)\/([A-Za-z0-9_-]+)\/$/.exec(p);
    if (m) return { kind: 'post', code: m[2], owner: m[1] ? m[1].toLowerCase() : null };
    var lp = p.toLowerCase();
    if (lp === '/' + me + '/' || lp === '/' + me + '/reels/') return { kind: 'grid' };
    return null;
  }

  function agoOf(lines) {
    for (var i = 0; i < lines.length; i++) {
      if (/^active\b/i.test(lines[i])) continue; // "Active 2h ago" is presence, not a message
      var m = AGO_END.exec(lines[i]) || AGO_ALONE.exec(lines[i]);
      if (m) {
        var unit = AGO_UNITS[m[2].toLowerCase()];
        return { sec: parseInt(m[1], 10) * unit, unit: unit };
      }
      if (/(^|[·•]\s*)(now|just now)$/i.test(lines[i])) return { sec: 0, unit: 60 };
    }
    return null;
  }

  function readInbox() {
    var st = harvestBuf.stats;
    var cands = document.querySelectorAll('a[href^="/direct/t/"], [role="listitem"], [role="button"]');
    for (var i = 0; i < cands.length; i++) {
      var el = cands[i];
      if (el.closest('nav, header, [role="navigation"], [data-instadm-tabbar], [role="dialog"]')) continue;
      var img = el.querySelector('img');
      if (!img) continue;
      var raw = el.textContent;
      var known = rowText && rowText.get(el);
      if (known && known.raw === raw && known.alt === img.getAttribute('alt')) {
        if (known.row) st.inboxRows++; // still there, nothing new to report
        continue;
      }
      if (rowText) rowText.set(el, known = { raw: raw, alt: img.getAttribute('alt'), row: false });
      var text = el.innerText || '';
      if (!text || text.length > 400) continue;
      var lines = text.split('\n').map(function (l) { return l.trim(); }).filter(Boolean);
      if (lines.length < 2) continue;
      var ago = agoOf(lines.slice(1));
      if (!ago) { st.inboxNoTime++; continue; }
      var alt = (img.getAttribute('alt') || '');
      var am = /^(.+?)'s profile picture$/i.exec(alt);
      var user = am ? cleanName(am[1]) : null;
      var link = el.matches('a[href^="/direct/t/"]') ? el : el.querySelector('a[href^="/direct/t/"]');
      var id = link && /\/direct\/t\/([A-Za-z0-9_-]+)/.exec(link.getAttribute('href') || '');
      var name = lines[0].slice(0, 80);
      var key = id ? 't:' + id[1] : (user ? 'u:' + user : 'n:' + name.toLowerCase());
      if (!harvestBuf.inbox[key]) { st.inboxRows++; if (user) st.inboxFromPicture++; }
      if (known) known.row = true;
      harvestBuf.inbox[key] = { key: key, name: name, user: user, agoSec: ago.sec, unitSec: ago.unit, at: Date.now() };
    }
  }

  function readGrid(me) {
    var st = harvestBuf.stats;
    var scope = document.querySelector('main') || document.body;
    var links = scope.querySelectorAll('a[href*="/p/"], a[href*="/reel/"], a[href*="/tv/"]');
    for (var i = 0; i < links.length; i++) {
      var href = links[i].getAttribute('href') || '';
      var m = /^\/(?:([A-Za-z0-9._]+)\/)?(p|reel|tv)\/([A-Za-z0-9_-]+)\/?$/.exec(href);
      if (!m || (m[1] && m[1].toLowerCase() !== me)) continue;
      var code = m[3];
      var img = links[i].querySelector('img[alt]');
      var dm = img && GRID_DATE.exec(img.getAttribute('alt') || '');
      var date = null;
      if (dm) {
        var mon = MONTHS.indexOf(dm[1].toLowerCase());
        if (mon >= 0) date = dm[3] + '-' + ('0' + (mon + 1)).slice(-2) + '-' + ('0' + dm[2]).slice(-2);
      }
      var prev = harvestBuf.grid[code];
      if (!prev) { st.gridItems++; if (date) st.gridDated++; }
      harvestBuf.grid[code] = { code: code, date: date || (prev && prev.date) || null, reel: m[2] !== 'p' };
    }
  }

  function numberIn(s) {
    var n = parseInt(String(s).replace(/[^\d]/g, ''), 10);
    return isNaN(n) ? null : n;
  }

  function readPost(page, me) {
    var scope = document.querySelector('main') || document.body;
    var likes = null, comments = null, views = null, owner = page.owner;
    var walker = document.createTreeWalker(scope, NodeFilter.SHOW_TEXT, null, false);
    var t, n = 0, text = '';
    while ((t = walker.nextNode()) && n++ < 4000) {
      var v = t.nodeValue.replace(/\s+/g, ' ').trim();
      if (!v || v.length > 60) continue;
      var m;
      if (likes === null && (m = /^([\d,.\s]+)\s+likes?$/i.exec(v))) likes = numberIn(m[1]);
      else if (comments === null && (m = /^view all ([\d,.\s]+) comments?$/i.exec(v))) comments = numberIn(m[1]);
      else if (views === null && (m = /^([\d,.\s]+)\s+(views|plays)$/i.exec(v))) views = numberIn(m[1]);
    }
    // "Liked by alex and 23 others": 24 likes.
    if (likes === null) {
      var others = /liked by\s+\S+\s+and\s+([\d,.]+)\s+others/i.exec(scope.textContent || '');
      if (others) likes = numberIn(others[1]) + 1;
    }
    if (!owner) {
      var first = scope.querySelector('article a[href], header a[href]');
      var om = first && /^\/([A-Za-z0-9._]{1,30})\/?$/.exec(first.getAttribute('href') || '');
      owner = om ? om[1].toLowerCase() : null;
    }
    // The likes list may open as a pop-up over the post, without its own address.
    var dialogs = document.querySelectorAll('[role="dialog"]');
    for (var d = 0; d < dialogs.length; d++) {
      var heads = dialogs[d].querySelectorAll('h1, h2, h3, h4, [role="heading"]');
      for (var h = 0; h < heads.length; h++) {
        if (/^\s*likes\s*$/i.test(heads[h].textContent || '')) { readLikers(page, me, dialogs[d]); break; }
      }
    }
    var time = scope.querySelector('time[datetime]');
    harvestBuf.post = { code: page.code, mine: owner === me, likes: likes, comments: comments, views: views,
      date: time ? (time.getAttribute('datetime') || '').slice(0, 10) : null };
  }

  function readLikers(page, me, within) {
    var dialog = within || document.querySelector('[role="dialog"]');
    var scope = dialog || document.querySelector('main') || document.body;
    var all = scope.querySelectorAll('a[href]');
    if (!harvestBuf.likers || harvestBuf.likers.code !== page.code) harvestBuf.likers = { code: page.code, names: {} };
    for (var i = 0; i < all.length; i++) {
      if (all[i].closest('nav, header, [role="navigation"], [data-instadm-tabbar]')) continue;
      var u = profileLinkName(all[i], me);
      if (u) harvestBuf.likers.names[u] = true;
    }
  }

  // Your own story: "Seen by 123" (or "123 viewers") at the bottom, and the
  // viewer list when you open it: a pop-up titled Viewers / Seen by /
  // Activity, or its own page (/stories/<you>/<id>/viewers/ and the like).
  var VIEWERS_HEAD = /^\s*(viewers?|seen by|viewed by|activity|story activity)\b/i;
  var SEEN_COUNT = /^(?:seen by|viewed by)\s+([\d,.]+)$|^([\d,.]+)\s+(?:viewers?|views)$/i;

  function viewerList() {
    var dialogs = document.querySelectorAll('[role="dialog"]');
    for (var d = dialogs.length - 1; d >= 0; d--) {
      var heads = dialogs[d].querySelectorAll('h1, h2, h3, h4, [role="heading"]');
      for (var h = 0; h < heads.length; h++) {
        if (VIEWERS_HEAD.test(heads[h].textContent || '')) return dialogs[d];
      }
    }
    if (/\/(viewers|seen_by|activity|viewer_list)\/$/i.test(location.pathname)) return document.querySelector('main') || document.body;
    return null;
  }

  function readStory(page, me) {
    var count = null;
    var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null, false);
    var t, n = 0;
    while ((t = walker.nextNode()) && n++ < 3000) {
      var v = t.nodeValue.replace(/\s+/g, ' ').trim();
      if (!v || v.length > 30) continue;
      var m = SEEN_COUNT.exec(v);
      if (m) { count = numberIn(m[1] || m[2]); break; }
    }
    var list = viewerList();
    var st = harvestBuf.story && harvestBuf.story.id === page.id ? harvestBuf.story : { id: page.id, viewers: {}, count: null, date: null, listOpen: false };
    if (count !== null) st.count = count;
    if (list) {
      st.listOpen = true;
      var links = list.querySelectorAll('a[href]');
      for (var i = 0; i < links.length; i++) {
        var u = profileLinkName(links[i], me);
        if (u) st.viewers[u] = true;
      }
    }
    var time = document.querySelector('time[datetime]');
    if (time) st.date = (time.getAttribute('datetime') || '').slice(0, 10);
    harvestBuf.story = st;
  }

  function passiveRead() {
    passiveLast = Date.now();
    var page = passivePage(passiveMe);
    if (!page) return;
    try {
      if (page.kind === 'inbox') readInbox();
      else if (page.kind === 'grid') readGrid(passiveMe);
      else if (page.kind === 'post') readPost(page, passiveMe);
      else if (page.kind === 'likers') readLikers(page, passiveMe);
      else if (page.kind === 'story') readStory(page, passiveMe);
    } catch (e) { /* never break the page */ }
  }

  // While you scroll, read in the browser's spare moments, never mid-frame.
  var idle = window.requestIdleCallback || function (f) { return setTimeout(f, 50); };
  var readQueued = false;
  document.addEventListener('scroll', function () {
    if (passiveMe === null || readQueued || Date.now() - passiveLast <= 300) return;
    readQueued = true;
    idle(function () { readQueued = false; passiveRead(); }, { timeout: 400 });
  }, { capture: true, passive: true });

  // Called by the app every few seconds: what was read since the last call.
  window.__instadm.harvest = function (me) {
    var name = cleanName(me) || '';
    if (name !== passiveMe && rowText) rowText = new WeakMap(); // another account: read it all again
    passiveMe = name;
    passiveRead();
    var b = harvestBuf;
    var out = { page: (passivePage(passiveMe) || {}).kind || null, stats: b.stats, grid: [], inbox: [], post: b.post,
      likers: b.likers ? { code: b.likers.code, names: Object.keys(b.likers.names) } : null,
      story: b.story ? { id: b.story.id, count: b.story.count, date: b.story.date, listOpen: b.story.listOpen,
        viewers: Object.keys(b.story.viewers) } : null };
    for (var k in b.inbox) out.inbox.push(b.inbox[k]);
    for (var c in b.grid) out.grid.push(b.grid[c]);
    resetHarvest();
    return JSON.stringify(out);
  };

  // ---- Hold a reel's left or right side to play it at 2x --------------------
  // Like Instagram's app: press and hold the outer third of a full-screen
  // video, and it plays at double speed until you let go. A short tap still
  // does whatever Instagram does (pause, mute); after a hold, the tap that
  // the release would otherwise make is swallowed so the reel keeps playing.
  var SPEED = 2, HOLD_MS = 300;
  var hold = null, swallowUntil = 0, speedBadge = null;

  function bigVideoAt(x, y) {
    var videos = document.getElementsByTagName('video');
    var vw = window.innerWidth, vh = window.innerHeight;
    for (var i = 0; i < videos.length; i++) {
      var r = videos[i].getBoundingClientRect();
      if (r.width < vw * 0.8 || r.height < vh * 0.4) continue;
      if (x >= r.left && x <= r.right && y >= r.top && y <= r.bottom) return { v: videos[i], r: r };
    }
    return null;
  }

  function showSpeedBadge(on) {
    if (on) {
      if (!speedBadge) {
        speedBadge = document.createElement('div');
        speedBadge.setAttribute('data-instadm-speed', '');
        speedBadge.textContent = SPEED + '× ▸▸';
        speedBadge.style.cssText = 'position:fixed;top:14px;left:50%;transform:translateX(-50%);' +
          'z-index:2147483647;pointer-events:none;padding:4px 12px;border-radius:14px;' +
          'background:rgba(0,0,0,.55);color:#fff;font:600 13px system-ui,sans-serif;';
      }
      (document.body || document.documentElement).appendChild(speedBadge);
    } else if (speedBadge && speedBadge.parentNode) {
      speedBadge.parentNode.removeChild(speedBadge);
    }
  }

  function play(v) {
    try { var pr = v.play(); if (pr && pr.catch) pr.catch(function () {}); } catch (e) { /* not playable */ }
  }
  function keepPlaying() { if (hold && hold.active && this.paused) play(this); }

  function endHold() {
    if (!hold) return;
    clearTimeout(hold.timer);
    if (hold.active) {
      hold.v.playbackRate = hold.rate;
      hold.v.removeEventListener('pause', keepPlaying);
      showSpeedBadge(false);
      swallowUntil = Date.now() + 500;
    }
    hold = null;
  }

  document.addEventListener('touchstart', function (e) {
    endHold();
    if (e.touches.length !== 1) return;
    var t = e.touches[0];
    var hit = bigVideoAt(t.clientX, t.clientY);
    if (!hit) return;
    var third = hit.r.width / 3;
    if (t.clientX > hit.r.left + third && t.clientX < hit.r.right - third) return; // middle: Instagram's own
    hold = { v: hit.v, x: t.clientX, y: t.clientY, active: false, rate: hit.v.playbackRate || 1 };
    hold.timer = setTimeout(function () {
      if (!hold) return;
      hold.active = true;
      hold.v.playbackRate = SPEED;
      hold.v.addEventListener('pause', keepPlaying);
      if (hold.v.paused) play(hold.v);
      showSpeedBadge(true);
      window.__instadm.speedHolds = (window.__instadm.speedHolds || 0) + 1;
    }, HOLD_MS);
  }, { capture: true, passive: true });

  // A finger that moves is a swipe, not a hold. Called from the reel lock's
  // touchmove handler, which runs first and may stop the event.
  function holdMoved(t) {
    if (hold && !hold.active && Math.abs(t.clientX - hold.x) + Math.abs(t.clientY - hold.y) > 12) endHold();
  }

  document.addEventListener('touchend', endHold, { capture: true, passive: true });
  document.addEventListener('touchcancel', endHold, { capture: true, passive: true });

  // Only the click (Instagram's tap-to-pause) and the long-press menu are
  // swallowed; pointer up/down still reach the page so nothing gets stuck.
  ['click', 'contextmenu'].forEach(function (type) {
    document.addEventListener(type, function (e) {
      if ((hold && hold.active) || Date.now() < swallowUntil) {
        if (e.cancelable) e.preventDefault();
        e.stopImmediatePropagation();
      }
    }, { capture: true });
  });

  // ---- Health: what worked on this page, for the app's App health screen ----
  // Counts only, since this page loaded. The app compares them tick by tick.
  window.__instadm.health = function () {
    var d = window.__instadm;
    return {
      tabLinks: document.querySelectorAll(TAB_LINKS).length,
      tabBar: document.querySelectorAll('[data-instadm-tabbar]').length,
      removed: d.hidden - d.tabBarsHidden + d.dismissed,
      reelSwipesBlocked: d.reelSwipesBlocked || 0,
      speedHolds: d.speedHolds || 0,
    };
  };

  // The follower / following counts on your profile page ("1,234 followers"),
  // so the app can refuse big lists and knows when one is complete. -1 when
  // not shown or rounded (12.5K): the app then doesn't start.
  window.__instadm.followCounts = function (me) {
    me = cleanName(me);
    function count(kind) {
      if (!me) return -1;
      var a = document.querySelector('a[href="/' + me + '/' + kind + '/"]');
      var t = a ? textOf(a) : '';
      var m = /([\d][\d,.\s]*)\s*([km])?\b/i.exec(t);
      if (!m || m[2]) return -1; // rounded counts aren't exact
      var n = parseInt(m[1].replace(/[^\d]/g, ''), 10);
      return isNaN(n) ? -1 : n;
    }
    return JSON.stringify({ followers: count('followers'), following: count('following') });
  };

  addStyle();
  function start() {
    scan();
    new MutationObserver(onMutations).observe(document.documentElement, {
      childList: true, subtree: true, characterData: true,
    });
  }
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', start);
  } else {
    start();
  }
})();
