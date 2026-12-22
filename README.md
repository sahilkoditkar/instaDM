# InstaDM

A tiny Android app that shows **only your Instagram DMs**. No feed, no Reels, no Explore.

It is Instagram's own website (`instagram.com/direct/`) inside a locked-down
WebView. Every page the site tries to open is checked first:

| Page | What happens |
|---|---|
| DMs (`/direct/...`) and login pages | Opens |
| Instagram's home page (where login lands) | Sent to your inbox |
| A post, reel, comment or story someone sends you, tapped in the chat | Opens (just that one item) |
| Your own profile and its tabs (Saved, Reels, Tagged, followers, following) | Opens; posts and reels there open one at a time |
| Someone's profile, tapped in a chat or in your own followers / following list | Opens (one hop): their posts and stories open one at a time; not their Reels tab, their lists or any other profile |
| Instagram's settings (`/accounts/...`) and Accounts Center | Opens (except the Activity feed) |
| Anything else on Instagram: feed, Reels, Explore, profiles reached any other way, the next post or story | Blocked, with a short message |
| Other websites (links people send you) | Open in your phone's browser |

The Home, Explore and Reels buttons are also hidden, so there's nothing to tap, as is
Instagram's own bottom tab bar on profile pages (the app's bar replaces it), and
"Open the app" / "Use the app" banners and pop-ups are removed (pop-ups are closed with
their own "Not now" button where they have one). That part is cosmetic, in
[`instadm-page.js`](app/src/main/assets/instadm-page.js); the pages themselves are
blocked even if Instagram changes its buttons. The banner remover only acts on boxes
pinned to the screen and never on anything containing the message box or a
conversation, so it can't hide your chats.

**Bottom bar:** Messages (with Instagram's own unread count), Insights and Profile. It's a normal Android bar below the page,
not something drawn over Instagram's site, and it only appears on the inbox, your
profile (including its Saved tab) and Insights; it hides inside a chat and while the keyboard is open.
Your Saved is the Saved tab on your profile, as in Instagram itself.

**Insights, followers:** who doesn't follow you back, who you don't follow back, mutuals, and, from
your second full check on, who stopped following you in between. Tap *Check now* and the
app opens your own followers list; **you scroll it**, and the app reads the usernames as
they appear (a bar at the top shows "120 of 480 read"). When it has them all, or you tap
*Done* at the bottom, it opens your following list and you do the same. The app never
scrolls, taps or requests anything itself, so to Instagram it's just you looking at your
own lists; there's no limit on how often you check. The screen stays on during a check,
and the check survives the screen turning off or switching apps (carry on scrolling).
Tapping someone in the list is blocked and brings you back to the list; nothing read so
far is lost. Results stay on the phone and are deleted when you log out.

A list counts as complete when the count on your profile is reached, or when you tap Done
having read at least 95% of it (deactivated accounts are counted but not listed); "who
stopped following you" is only worked out from complete lists (a check you end early doesn't
break the comparison: the next complete one is compared with the last complete one). If Instagram shows "try
again later", reading stops and nothing is saved.

**Insights, the rest.** All of it is read off pages you're already on, never by
scrolling or requesting anything, and stored only on the phone:

Insights has four parts: Overview, Followers, Posts and Stories. Long lists open on their own
page with search and *Copy all*.

- **Detours:** how often InstaDM turned you back from Reels, Explore, the feed and so on
  this week, by day. Counts only, never which page.
- **This week:** follower changes, how many people you talk to, how many friends are
  drifting, posts this week and this year.
- **Your circle and Drifting:** while you're on your inbox, InstaDM notes each chat's name
  and when it was last active ("2h", "3w"), never message text. Each time a chat moves on,
  that's a day you talked. Your circle is who you talked to on the most days in the last
  30; Drifting is chats quiet for 1 to 12 months, the ones you used to talk in most first.
  It gets more accurate over a few weeks of normal use.
- **Follower history:** every follower check after the first adds a dated line of who
  followed and unfollowed you, and one-way follows show since when they've been one-way.
- **Your posts:** scroll your profile to the bottom once and InstaDM reads each post's date
  from Instagram's own picture descriptions (posts per year and month, longest break). Open
  a post and its likes and comments are noted (top posts, best day to post); open its likes
  and scroll, and who liked it is noted (top fans, followers who haven't liked any).
- **Who views your stories:** open the viewer list on your own story ("Seen by" or
  "Activity") and scroll it, and InstaDM notes who watched and how many. Over several
  stories: who watches nearly every one, who watches most but isn't in your chats lately,
  who stopped watching, and whether views are going up or down. Only stories whose list you
  open count, and Instagram keeps that list for about two days.
- **What InstaDM has read:** at the bottom of App health: counts only, to check a reading
  against what you see.

The names are plain text you can copy; tapping them doesn't open profiles. The code is in the
[`insights`](app/src/main/java/io/github/sahilkoditkar/instadm/insights) package and the
"Insights" part of [`instadm-page.js`](app/src/main/assets/instadm-page.js).

**Saved reels:** a post or reel you tap on your profile or in your Saved opens and plays,
whichever address Instagram uses for it (`/reel/<code>/`, `/reels/<code>/`, or the newer
`/<owner>/reel/<code>/`). Only that one item: swiping up or down to the next reel does
nothing, and if Instagram still moves on to another reel, the feed, Explore or someone's
profile, the app blocks it and takes you back to your Saved.

Your username is detected from the account you're logged in as: it's read only from the
Profile button in Instagram's own (hidden) navigation, never from chats, and if that
button isn't there the app asks Instagram's own "current user" endpoint once, when you
tap Profile. It's re-checked on each tap (so switching accounts works),
forgotten when you log out, and stored only on the phone. Only if detection fails does
the app ask you to type it. Instagram's own page names (`explore`, `reels`, ...) are
never accepted as usernames, so they can't be used to unlock those pages.

**Settings:** the button at the top of Insights, or a long press on Profile:

- *Account:* your username, and Instagram's own settings (edit profile, privacy, blocked
  accounts, close friends, notifications, Accounts Center for password and security).
- *Privacy:* **App lock** (the phone's own fingerprint, face or PIN screen, when the app
  starts and after a minute away), **Hide in recent apps**, and **Check suspicious links**.
- *App:* light, dark or same as the phone; the update notice; App health.
- *Your data:* save Insights to a file and bring it back (Android's own backup is off for
  this app, since it would copy your login too), erase Insights, or log out and erase everything.

**Links to other sites** open in your browser. Instagram's redirect (`l.instagram.com`) is
undone and tracking codes (`fbclid`, `igsh`, `utm_…`) removed first. If an address looks made
to fool you (a hidden real site, look-alike letters, Instagram's name on someone else's site, a
bare number, a short link), InstaDM shows you the real site and asks. It works that out from the
address alone; nothing is looked up. See [`LinkSafety.kt`](app/src/main/java/io/github/sahilkoditkar/instadm/LinkSafety.kt).
A log-out link tapped in a chat is refused.

**Offline:** instead of the browser's error page you get a "Try again" screen, and Insights
keeps working. The app tries again by itself when you come back to it.

**Profiles, one hop:** tap someone's name or picture in a chat, or in your own followers
or following list, and their profile opens: bio, counts, story ring and posts, each post
opening on its own. From there nothing leads further: their Reels tab, their followers and
following, suggested accounts and any other profile stay blocked (a tap on one just steps
back to the profile). Back returns to the chat or list you came from.

**Stories:** tap someone's story ring in a chat, or on your own followers or following list
(searching it works too), and you can watch all of that person's current stories. When
Instagram moves on to the next person's (the endless loop), you're taken back to the chat
or list you came from. Highlights open one at a time.

**Back** works like an app, not a website ([`BackRules`](app/src/main/java/io/github/sahilkoditkar/instadm/BackRules.kt)):

1. Something open on top closes first: a reel playing over a chat or a pop-up closes with
   Instagram's own Close button, and you stay in the chat.
   A post or reel opened from a chat as a page of its own goes back to that chat, even
   when Instagram has put it in the chat's place in the history.
2. Messages (the chat list) is home: Back there closes the app, wherever you were before.
3. Tabs don't pile up: Back from Profile or Insights goes to Messages, not to the tab you
   were on before.
4. Inside a tab, Back retraces your steps: profile → settings → a setting, then back, back,
   back; a chat → a post shared in it → its comments, then back to the post, the chat and
   the list.
5. With nothing to retrace, Back goes to Messages.

**App health:** Settings → *App health* shows when each part of the app last
worked: the page script, hiding Instagram's tab bar, removing banners, finding your
username, the reel lock, 2× speed, Back closing a reel, stories, shared posts, one-hop
profiles, and each Insights reader (including story viewers). A part that was on the right page and found nothing about 12 times in a
row (half a minute) is marked *may have stopped working*, which usually means Instagram
changed its website. *Copy report* copies the list with app, Android and WebView versions,
and no names or messages, to paste when asking for a fix. Kept on the phone only.

**Update notice (optional, off by default):** Settings → *Update notice*. When
on, the app asks GitHub at most once a day for the newest release of this repository and,
if it's newer than the one installed, offers to download it. Install it over the current
app: you stay logged in. It's the app's only request to anywhere but Instagram, and it
sends nothing about you (GitHub sees an ordinary request from your phone).

**2× speed:** hold the left or right side of a full-screen reel to play it at double speed,
as in Instagram's app; let go to return to normal. A tap still does what Instagram does.

**Reels sent in DMs:** Instagram plays them in a viewer on top of the chat. You can watch
the one you opened (the same goes for reels opened from your Saved), but swiping up or
down to the next reel does nothing; close it with
the X or Back. (The viewer is recognised as a video filling most of the screen, so normal
chat scrolling, including chats with small videos in them, is untouched.)

**Polish:** no grey flash when you tap, a gentle fade when switching between the inbox and
a chat, pop-ups that ease in, and no white flash when the app opens in dark mode. Motion is
turned off if your phone's "Remove animations" setting is on.

## Permissions

Only **Internet**. No accessibility, notifications, contacts, storage, camera or microphone.
Your login stays in the app's own WebView cookies, on the phone. The app talks only to
Instagram, plus GitHub if you turn on the update notice (below). There is no server and
no analytics.

## Limits

- **No message notifications.** WebViews can't receive Instagram's web push, so you see
  new messages when you open the app.
- You can play voice notes people send you, but not record them, and calls aren't
  supported (no microphone permission, on purpose).
- Reels sent in DMs play one at a time (see above). Links that would open Instagram's
  feed, profiles, posts or the Reels tab as their own page are blocked.
- Instagram may change its website at any time; if a DM page ever gets blocked by mistake,
  the rules are in one place: [`UrlPolicy.kt`](app/src/main/java/io/github/sahilkoditkar/instadm/UrlPolicy.kt).

## Build

Requires JDK 17+ and the Android SDK (platform 36).

```bash
./gradlew testDebugUnitTest assembleRelease
```

The tests include the real screens, drawn by Robolectric; to save them as pictures:

```bash
SHOTS=/tmp/shots ./gradlew testDebugUnitTest --tests '*ScreensTest'
```

The page script has its own tests and measurements (Node and Playwright):

```bash
for t in tools/page-script-test/*.js; do node "$t"; done
```

```bash
node tools/perf/inbox.js
```

To sign the release build, create `keystore.properties` at the repo root (git-ignored):

```properties
storeFile=/path/to/your.keystore
storePassword=...
keyAlias=...
keyPassword=...
```

The APK is written to `app/build/outputs/apk/release/app-release.apk`.

Each build's version code is the minutes since 1970 at build time, so every build, on
GitHub or local, installs as an update over the one before.

**Signed builds on GitHub.** Every push runs the tests and builds a debug APK (the *Build
APK* workflow in [`.github/workflows/build-apk.yml`](.github/workflows/build-apk.yml)).
With these two repository secrets (Settings → Secrets and variables → Actions) it also
builds the release APK signed with the app's key:

| Secret | Value |
|---|---|
| `INSTADM_KEYSTORE_B64` | the keystore file, base64 on one line (`base64 -w0 your.keystore`) |
| `INSTADM_STORE_PASSWORD` | the keystore password (also the key's: PKCS12 keystores use one) |

The key's alias, `instadm`, isn't secret and is set in the workflow.

The job checks that the APK is signed with the installed app's certificate (SHA-256
`c865908a…c7c001a7c9`) and fails otherwise, since a differently signed APK can't update it.
The signed APK is the **instadm-apk** artifact of each run. Each push to `main` is also
published as a release, so the newest is always at
<https://github.com/sahilkoditkar/instaDM/releases/latest/download/InstaDM.apk>.

### Testing the page script

[`tools/page-script-test`](tools/page-script-test) loads a mock page with banners,
pop-ups, a DM header and chat messages that mention "the app", runs the script in
Chromium (Playwright) and checks that only the banners go. `reel-test.js` swipes a mock
reel viewer and a mock chat with real touch gestures and checks that only the viewer is
locked:

```bash
node tools/page-script-test/run.js
node tools/page-script-test/reel-test.js
```

`insights-browser-test.js` runs the Insights list reader in Chromium against a mock
followers page that loads more rows as the end comes into view, with the test scrolling
like a person (in a scroll box and with the whole page scrolling). It checks that the
reader never scrolls by itself, reads every name (also with fast flicks), skips
"Suggested for you", makes no requests of its own, and stops on Done, Stop, leaving the
page and a "try again later" message:

```bash
node tools/page-script-test/insights-browser-test.js
```

`passive-test.js` checks the passive readers and the 2× hold against mock inbox, profile,
post and likes pages and a full-screen reel (real touch events): times read correctly,
"Active 5m ago" ignored, no message text taken, only your own posts, likes read from the
page or a pop-up, 2× only on a hold of the outer thirds, and the release doesn't pause:

```bash
node tools/page-script-test/passive-test.js
```

`back-test.js` checks that Back closes a reel viewer or pop-up over a chat (its Close
button, else Escape) without touching the chat's own buttons, falls back to going back a
page when nothing closes it, and leaves the video alone on a reel's own page:

```bash
node tools/page-script-test/back-test.js
```


### Performance profile

[`tools/perf/profile.js`](tools/perf/profile.js) runs an Instagram-shaped stress page
(~6,600 elements, live typing, incoming messages, inline videos, a reel viewer) in
Chromium with the CPU slowed 4x, once without and once with the page script, and reports
what the script adds: CPU time, long tasks, JS memory after garbage collection, and any
network requests (expected: none).

```bash
node tools/perf/profile.js --throttle 4 --seconds 30
```
