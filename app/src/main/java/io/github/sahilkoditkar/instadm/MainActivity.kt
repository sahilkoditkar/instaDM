package io.github.sahilkoditkar.instadm

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.widget.Button
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.github.sahilkoditkar.instadm.insights.FollowCheck
import io.github.sahilkoditkar.instadm.insights.FollowInsights
import io.github.sahilkoditkar.instadm.insights.DmHistory
import io.github.sahilkoditkar.instadm.insights.DmInsights
import io.github.sahilkoditkar.instadm.insights.InsightsPanel
import io.github.sahilkoditkar.instadm.insights.InsightsStore
import io.github.sahilkoditkar.instadm.insights.PostLog
import io.github.sahilkoditkar.instadm.insights.Timeline
import io.github.sahilkoditkar.instadm.insights.Weekly
import io.github.sahilkoditkar.instadm.insights.Snapshot
import java.io.File
import android.text.format.DateUtils
import androidx.core.content.pm.PackageInfoCompat
import io.github.sahilkoditkar.instadm.Health.Feature
import org.json.JSONObject
import org.json.JSONArray

/**
 * A WebView that only ever shows Instagram's DMs (plus, once it knows your
 * username, your own profile, including its Saved tab). [UrlPolicy] decides every
 * navigation; this class just enforces it at each point WebView exposes:
 * - link taps and server redirects  -> shouldOverrideUrlLoading
 * - in-page (single-page-app) route changes, which don't trigger a load
 *                                   -> doUpdateVisitedHistory
 * - anything that still starts loading -> onPageStarted (last line of defence)
 *
 * Below the page sits a small native tab bar (Messages, Insights, Profile).
 * It is part of the app's layout, not drawn over the website, and is shown
 * only on the inbox, your profile (Saved included, which you reach from
 * Instagram's own tab on your profile) and the Insights screen: never inside
 * a chat or while the keyboard is open. Insights is a native screen over the
 * page; see the insights package.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var root: LinearLayout
    private lateinit var barBox: LinearLayout
    private lateinit var insightsPanel: InsightsPanel
    private lateinit var progressStrip: LinearLayout
    private lateinit var progressText: TextView

    /** The follower check running now, if any (see [startCheck]). */
    private var check: FollowCheck? = null
    private var checkUser: String? = null
    private val tabViews = mutableMapOf<UrlPolicy.Tab, Pair<ImageView, TextView>>()
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    /**
     * The history entry you reached by tapping a tab (index and address), so
     * Back from it goes to Messages instead of the tab you were on before.
     * See [BackRules].
     */
    private var tabEntry: Pair<Int, String>? = null
    private var tabTapPending: UrlPolicy.Tab? = null

    /** Set after bouncing off a blocked page, so Back can't return to it. */
    private var clearHistoryWhenLoaded = false
    private var lastBlockToastAt = 0L

    /** The page on screen (last one let through), and the last safe page to return to. */
    private var currentUrl: String? = null
    private var returnUrl: String? = null

    /**
     * Your Instagram username: unlocks your own profile. Detected
     * from the logged-in account (see instadm-page.js), or typed in if that
     * fails; forgotten when you log out.
     */
    private var username: String? = null
    private val handler = Handler(Looper.getMainLooper())

    /** Bottom insets: navigation bar, and the keyboard when it's open. */
    private var navInset = 0
    private var imeInset = 0
    private var imeVisible = false

    /** The page fades in once, the first time it has something to show. */
    private var revealed = false

    /** Times of recent bounces, to stop a redirect loop instead of spinning forever. */
    private val recentBounces = ArrayDeque<Long>()

    private val pickFiles = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        fileCallback?.onReceiveValue(
            WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data),
        )
        fileCallback = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        username = UrlPolicy.normalizeUsername(prefs().getString(KEY_USERNAME, null))
        health = Health(prefs().getString(KEY_HEALTH, null))
        prefs().edit { OLD_LIMIT_KEYS.forEach(::remove) }

        webView = createWebView()
        barBox = createBar()
        insightsPanel = InsightsPanel(this, onCheck = ::confirmCheck, onOpenPost = ::openOwnPost)
            .apply { visibility = View.GONE }
        progressStrip = createProgressStrip()
        val content = FrameLayout(this).apply {
            addView(webView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(insightsPanel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.background))
            addView(
                progressStrip,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(
                barBox,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }
        setContentView(root)

        // Keep the page out from under the status and navigation bars
        // (apps targeting Android 15+ are drawn edge to edge). The bottom
        // edge depends on whether the tab bar or the keyboard is showing.
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(left = bars.left, top = bars.top, right = bars.right)
            navInset = bars.bottom
            imeInset = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime())
            updateBar()
            WindowInsetsCompat.CONSUMED
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    check != null -> check?.stop()
                    // Insights is a tab: Back goes to Messages, like any other tab.
                    insightsPanel.visibility == View.VISIBLE -> {
                        hideInsights()
                        if (!isInbox(currentUrl)) openTab(UrlPolicy.Tab.MESSAGES)
                    }
                    else -> closeOverlayOrGoBack()
                }
            }
        })

        updateBar()
        if (savedInstanceState == null || webView.restoreState(savedInstanceState) == null) {
            webView.loadUrl(UrlPolicy.INBOX)
        } else {
            savedInstanceState.getString(STATE_TAB_URL)?.let {
                tabEntry = savedInstanceState.getInt(STATE_TAB_INDEX) to it
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView = WebView(this).apply {
        // Match the app's light/dark background so there's no white flash,
        // and start invisible until the page has painted (see onPageCommitVisible).
        setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.background))
        alpha = 0f
        settings.javaScriptEnabled = true // Instagram's site needs it.
        settings.domStorageEnabled = true
        settings.setSupportMultipleWindows(false) // target=_blank stays in this policy.
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        // Instagram refuses or nags in-app browsers; present as plain Chrome.
        settings.userAgentString = settings.userAgentString
            .replace("; wv)", ")")
            .replace(Regex("Version/\\d+(\\.\\d+)* "), "")

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

        installPageScript(this)
        webViewClient = PolicyClient()
        webChromeClient = Chrome()
    }

    // ---- Bottom bar ------------------------------------------------------

    private fun createBar(): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.background))
            visibility = View.GONE
        }
        box.addView(
            View(this).apply { setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.bar_divider)) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1),
        )
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val ripple = TypedValue().also {
            theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, it, true)
        }.resourceId
        listOf(
            Triple(UrlPolicy.Tab.MESSAGES, R.drawable.ic_tab_messages, R.string.tab_messages),
            Triple(UrlPolicy.Tab.INSIGHTS, R.drawable.ic_tab_insights, R.string.tab_insights),
            Triple(UrlPolicy.Tab.PROFILE, R.drawable.ic_tab_profile, R.string.tab_profile),
        ).forEach { (tab, icon, label) ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setBackgroundResource(ripple)
                contentDescription = getString(label)
                setOnClickListener { openTab(tab) }
                if (tab == UrlPolicy.Tab.PROFILE) {
                    setOnLongClickListener { showMenu(); true }
                }
            }
            val image = ImageView(this).apply { setImageResource(icon) }
            item.addView(image, LinearLayout.LayoutParams(dp(24), dp(24)))
            val text = TextView(this).apply {
                setText(label)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            item.addView(
                text,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(2) },
            )
            row.addView(item, LinearLayout.LayoutParams(0, dp(56), 1f))
            tabViews[tab] = image to text
        }
        box.addView(row)
        return box
    }

    /** Shows or hides the bar for the current page and keyboard, and highlights the current tab. */
    private fun updateBar() {
        if (!::root.isInitialized) return
        val insightsOpen = insightsPanel.visibility == View.VISIBLE
        val tab = if (insightsOpen) UrlPolicy.Tab.INSIGHTS else UrlPolicy.tabFor(currentUrl, username)
        // Hidden while a check runs, so a tap can't wander off the list mid-read.
        val show = tab != null && !imeVisible && check == null
        barBox.visibility = if (show) View.VISIBLE else View.GONE
        barBox.updatePadding(bottom = navInset)
        root.updatePadding(
            bottom = when {
                imeVisible -> maxOf(imeInset, navInset)
                show -> 0 // the bar already sits above the navigation bar
                else -> navInset
            },
        )
        val on = ContextCompat.getColor(this, R.color.bar_fg)
        val off = ContextCompat.getColor(this, R.color.bar_fg_dim)
        tabViews.forEach { (t, views) ->
            val color = if (t == tab) on else off
            views.first.imageTintList = ColorStateList.valueOf(color)
            views.second.setTextColor(color)
            views.second.typeface = if (t == tab) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }

    private fun openTab(tab: UrlPolicy.Tab) {
        if (tab == UrlPolicy.Tab.INSIGHTS) return showInsights()
        val fromInsights = insightsPanel.visibility == View.VISIBLE
        hideInsights()
        if (fromInsights && UrlPolicy.tabFor(currentUrl, username) == tab) return
        if (tab == UrlPolicy.Tab.MESSAGES) return goTo(tab, "/direct/inbox/")
        // Check who's logged in each time (accounts can be switched); fall
        // back to the saved name, and ask only if there's neither.
        findUsername(mayFetch = true) { u ->
            if (u == null) askUsername(then = tab)
            else goTo(tab, "/$u/")
        }
    }

    private fun goTo(tab: UrlPolicy.Tab, path: String) {
        val url = "https://www.instagram.com$path"
        // Already there. (From Saved or another tab on your profile, Profile
        // still takes you back to the profile itself.)
        val here = when (tab) {
            UrlPolicy.Tab.PROFILE -> UrlPolicy.isProfileHome(currentUrl, username)
            // From Message requests, Messages (and Back) still go to the chat list.
            UrlPolicy.Tab.MESSAGES -> isInbox(currentUrl)
            else -> UrlPolicy.tabFor(currentUrl, username) == tab
        }
        if (here) return
        tabTapPending = tab
        // Instagram keeps its own (hidden) links to the inbox and your
        // profile in the page; clicking one switches instantly without
        // reloading the site. If there isn't one, load the page.
        // `path` is built from a validated username, so it is safe to embed.
        if (currentUrl != null) {
            webView.evaluateJavascript(
                "(function(){var a=document.querySelector('a[href=\"$path\"]');" +
                    "if(a){a.click();return true}return false})()",
            ) { clicked -> if (clicked != "true") webView.loadUrl(url) }
        } else {
            webView.loadUrl(url)
        }
    }

    /**
     * Asks the page for the logged-in username and saves it if found. Calls
     * [done] with it, or with the saved one if the page can't tell.
     */
    private fun findUsername(mayFetch: Boolean, attempt: Int = 0, done: (String?) -> Unit) {
        if (currentUrl == null) return done(username)
        webView.evaluateJavascript(
            "window.__instadm && window.__instadm.findUsername ? window.__instadm.findUsername($mayFetch) : null",
        ) { raw ->
            val value = try { JSONArray("[$raw]").opt(0) as? String } catch (_: Exception) { null }
            if (value == "pending" && attempt < 10) {
                handler.postDelayed({ findUsername(mayFetch, attempt + 1, done) }, 300)
                return@evaluateJavascript
            }
            val found = UrlPolicy.normalizeUsername(value)
            if (found != null && found != username) saveUsername(found)
            val now = System.currentTimeMillis()
            // Only a tap's lookup (which may also ask Instagram) counts as a miss.
            if (found != null) health.worked(Feature.USERNAME, now) else if (mayFetch) health.missed(Feature.USERNAME, now)
            done(found ?: username)
        }
    }

    private fun saveUsername(u: String?) {
        if (u == null) {
            check?.stop()
            // Logged out: forget the lists read for that account too.
            File(filesDir, "insights").deleteRecursively()
            store = null
        }
        username = u
        prefs().edit { if (u == null) remove(KEY_USERNAME) else putString(KEY_USERNAME, u) }
        updateBar()
    }

    /** Long-press on Profile: Instagram's settings, or fix the username. */
    private fun showMenu() {
        val name = username?.let { getString(R.string.menu_username, it) }
            ?: getString(R.string.menu_username_unset)
        val updates = getString(if (updatesOn()) R.string.menu_updates_on else R.string.menu_updates_off)
        AlertDialog.Builder(this)
            .setItems(arrayOf(getString(R.string.menu_settings), name, getString(R.string.menu_health), updates)) { _, which ->
                when (which) {
                    0 -> webView.loadUrl(UrlPolicy.SETTINGS)
                    1 -> askUsername(then = null)
                    2 -> showHealth()
                    else -> setUpdates(!updatesOn())
                }
            }
            .show()
    }

    private fun askUsername(then: UrlPolicy.Tab?) {
        val input = EditText(this).apply {
            hint = getString(R.string.username_hint)
            setText(username.orEmpty())
            setSelection(text.length)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val frame = FrameLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.username_title)
            .setMessage(R.string.username_message)
            .setView(frame)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            // Set here, not in the builder, so a bad entry keeps the dialog open.
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val u = UrlPolicy.normalizeUsername(input.text.toString())
                if (u == null) {
                    input.error = getString(R.string.username_invalid)
                    return@setOnClickListener
                }
                saveUsername(u)
                dialog.dismiss()
                then?.let { goTo(it, "/$u/") }
            }
        }
        dialog.show()
    }

    // ---- Insights -----------------------------------------------------------

    private fun createProgressStrip(): LinearLayout {
        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(6), dp(8), dp(6))
            setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.bar_divider))
            visibility = View.GONE
        }
        progressText = TextView(this).apply {
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.bar_fg))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        }
        strip.addView(progressText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        strip.addView(
            Button(this).apply {
                setText(R.string.insights_done)
                isAllCaps = false
                setOnClickListener { check?.finishList() }
            },
        )
        strip.addView(
            Button(this).apply {
                setText(R.string.insights_stop)
                isAllCaps = false
                setOnClickListener { check?.stop() }
            },
        )
        return strip
    }

    private fun showInsights(notice: String? = null) {
        if (check != null) return
        renderInsights(notice)
        insightsPanel.visibility = View.VISIBLE
        insightsPanel.scrollTo(0, 0)
        updateBar()
    }

    private fun hideInsights() {
        insightsPanel.visibility = View.GONE
        updateBar()
    }

    /** Shows what's saved for the account you're logged in as. */
    private fun renderInsights(notice: String?) {
        lastNotice = notice
        val now = System.currentTimeMillis()
        val st = store()
        val current = st?.current()
        val previous = st?.previous()
        val dms = st?.dms ?: DmHistory()
        val posts = st?.posts ?: PostLog()
        val timeline = st?.timeline ?: Timeline()
        insightsPanel.render(
            InsightsPanel.State(
                follow = current?.let { FollowInsights.from(it, previous) },
                checkedAt = current?.checkedAt,
                notice = notice,
                weekly = Weekly.from(now, timeline, dms, posts),
                circle = DmInsights.circle(dms, now),
                drifting = DmInsights.drifting(dms, now),
                timeline = timeline,
                posts = posts,
                stories = st?.stories ?: io.github.sahilkoditkar.instadm.insights.StoryLog(),
                dms = dms,
                followers = current?.takeIf { it.followersComplete }?.followers,
                chatsTracked = dms.threads.size,
                diagnostics = diagnostics(dms, posts, st?.stories),
                now = now,
            ),
        )
    }

    private fun confirmCheck() {
        AlertDialog.Builder(this)
            .setTitle(R.string.insights_confirm_title)
            .setMessage(R.string.insights_confirm_message)
            .setPositiveButton(R.string.insights_start) { _, _ ->
                findUsername(mayFetch = true) { u ->
                    if (u == null) askUsername(then = null) else startCheck(u)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun startCheck(u: String) {
        if (check != null) return
        checkUser = u
        val run = FollowCheck(checkHost, u)
        check = run
        // You're reading while you scroll; don't let the screen time out mid-list.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideInsights()
        progressStrip.visibility = View.VISIBLE
        updateBar()
        run.start()
    }

    private val checkHost = object : FollowCheck.Host {
        override fun evaluate(js: String, result: (String?) -> Unit) = webView.evaluateJavascript(js) { result(it) }

        override fun open(path: String) {
            // Like a tap on Instagram's own link when it's on the page; else load it.
            // `path` is built from a validated username, so it is safe to embed.
            webView.evaluateJavascript(
                "(function(){var a=document.querySelector('a[href=\"$path\"]');" +
                    "if(a){a.click();return true}return false})()",
            ) { clicked -> if (clicked != "true") webView.loadUrl("https://www.instagram.com$path") }
        }

        override fun currentPath(): String? = currentUrl?.let { Uri.parse(it).path }

        override fun onProgress(step: FollowCheck.Step, count: Int, target: Int) {
            progressText.text = when (step) {
                FollowCheck.Step.OPENING_PROFILE -> getString(R.string.insights_progress_profile)
                else -> {
                    val list = getString(
                        if (step == FollowCheck.Step.FOLLOWERS) R.string.insights_followers else R.string.insights_following,
                    )
                    if (target > 0) getString(R.string.insights_progress_list, list, count, target)
                    else getString(R.string.insights_progress_list_unknown, list, count)
                }
            }
        }

        override fun onFinished(outcome: FollowCheck.Outcome) {
            val u = checkUser
            check = null
            checkUser = null
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            progressStrip.visibility = View.GONE
            val notice = when (outcome) {
                is FollowCheck.Outcome.Done -> {
                    if (u != null && u == username) store()?.saveCheck(outcome.snapshot)
                    health.worked(Feature.FOLLOW_CHECK, System.currentTimeMillis())
                    null
                }
                FollowCheck.Outcome.NoCounts -> {
                    health.missed(Feature.FOLLOW_CHECK, System.currentTimeMillis())
                    getString(R.string.insights_no_counts)
                }
                FollowCheck.Outcome.Limited -> getString(R.string.insights_limited)
                FollowCheck.Outcome.Cancelled -> getString(R.string.insights_cancelled)
                is FollowCheck.Outcome.Failed -> {
                    health.missed(Feature.FOLLOW_CHECK, System.currentTimeMillis())
                    getString(R.string.insights_failed)
                }
            }
            if (!isFinishing && !isDestroyed) showInsights(notice) else updateBar()
        }
    }

    // ---- Passive Insights: what the page noted while you were on your inbox,
    // your profile, your posts and their likes (see instadm-page.js) --------

    private var store: InsightsStore? = null
    private var lastNotice: String? = null
    private var lastHarvestPage: String? = null
    private val harvestTotals = mutableMapOf<String, Int>()

    /** Insights storage for the account you're logged in as. */
    private fun store(): InsightsStore? {
        val u = username ?: return null
        val s = store
        if (s != null && storeUser == u) return s
        storeUser = u
        return InsightsStore(filesDir, u).also { store = it }
    }
    private var storeUser: String? = null

    private val harvestTick = object : Runnable {
        override fun run() {
            handler.postDelayed(this, HARVEST_MS)
            val url = currentUrl
            if (!UrlPolicy.isInstagram(url) || UrlPolicy.decide(url, url, username, hopProfile) != UrlPolicy.Decision.ALLOW) return
            val u = username
            val arg = if (u != null) "'$u'" else "null" // a validated username, safe to embed
            webView.evaluateJavascript(
                "(function(){var d=window.__instadm;if(!d||!d.health)return null;" +
                    "return JSON.stringify({health:d.health(),harvest:($arg&&d.harvest)?d.harvest($arg):null})})()",
            ) { raw ->
                val now = System.currentTimeMillis()
                val outer = try {
                    if (raw != null && raw.startsWith("\"")) JSONObject(JSONArray("[$raw]").getString(0)) else null
                } catch (_: Exception) { null }
                if (outer == null) {
                    health.missed(Feature.SCRIPT, now) // on Instagram, but the page script isn't there
                } else {
                    outer.optJSONObject("health")?.let { health.notePage(now, it, lastPageHealth); lastPageHealth = it }
                    val json = if (outer.isNull("harvest")) null else outer.optString("harvest")
                    if (json != null && u != null && u == username) {
                        try { health.noteHarvest(now, JSONObject(json)) } catch (_: Exception) {}
                        noteHarvestStats(json)
                        if (store()?.harvest(json) == true && insightsPanel.visibility == View.VISIBLE) renderInsights(lastNotice)
                    }
                }
                saveHealth()
            }
        }
    }

    // ---- App health: when each part last worked (see Health) ---------------

    private lateinit var health: Health
    private var lastPageHealth: JSONObject? = null

    private fun saveHealth() {
        if (health.dirty) prefs().edit { putString(KEY_HEALTH, health.toJson()) }
    }

    private val healthLabels = mapOf(
        Feature.SCRIPT to R.string.health_script,
        Feature.TAB_BAR to R.string.health_tabbar,
        Feature.BANNERS to R.string.health_banners,
        Feature.USERNAME to R.string.health_username,
        Feature.REEL_LOCK to R.string.health_reellock,
        Feature.SPEED to R.string.health_speed,
        Feature.BACK_CLOSE to R.string.health_backclose,
        Feature.STORIES to R.string.health_stories,
        Feature.SHARED_ITEMS to R.string.health_shared,
        Feature.HOP_PROFILES to R.string.health_hop,
        Feature.STORY_VIEWERS to R.string.health_storyviewers,
        Feature.INBOX_READER to R.string.health_inbox,
        Feature.GRID_READER to R.string.health_grid,
        Feature.POST_READER to R.string.health_post,
        Feature.LIKES_READER to R.string.health_likes,
        Feature.FOLLOW_CHECK to R.string.health_followcheck,
    )

    private fun ago(t: Long): CharSequence =
        DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)

    /** The App health text: versions, then one line per part. No names, no messages. */
    private fun healthReport(): String {
        val info = packageManager.getPackageInfo(packageName, 0)
        val webViewVersion = WebViewCompat.getCurrentWebViewPackage(this)?.versionName ?: "?"
        val early = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        val lines = mutableListOf(
            getString(
                R.string.health_header, info.versionName, PackageInfoCompat.getLongVersionCode(info),
                android.os.Build.VERSION.RELEASE, webViewVersion,
                getString(if (early) R.string.health_yes else R.string.health_no),
            ),
            "",
        )
        Feature.entries.forEach { f ->
            val r = health.record(f)
            val label = getString(healthLabels.getValue(f))
            lines += when (health.state(f)) {
                Health.State.SUSPECT -> "⚠ " + getString(
                    R.string.health_suspect, label,
                    if (r.worked > 0) getString(R.string.health_last_worked, ago(r.worked)) else getString(R.string.health_never_worked),
                )
                Health.State.WORKING -> "✓ " + getString(R.string.health_working, label, ago(r.worked))
                Health.State.NOT_SEEN -> "· " + getString(R.string.health_not_seen, label)
            }
        }
        if (backLog.isNotEmpty()) {
            lines += ""
            lines += getString(R.string.health_back_log)
            lines += backLog
        }
        return lines.joinToString("\n")
    }

    private fun showHealth() {
        val report = healthReport()
        AlertDialog.Builder(this)
            .setTitle(R.string.health_title)
            .setMessage(report + "\n\n" + getString(R.string.health_footer))
            .setPositiveButton(R.string.health_copy) { _, _ ->
                val cm = getSystemService(android.content.ClipboardManager::class.java)
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("InstaDM health", report))
                Toast.makeText(this, R.string.health_copied, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.health_close, null)
            .show()
    }

    // ---- Update notice (optional, off by default; see UpdateCheck) ---------

    private fun installedVersion(): Long =
        PackageInfoCompat.getLongVersionCode(packageManager.getPackageInfo(packageName, 0))

    private fun updatesOn() = prefs().getBoolean(KEY_UPDATES, false)

    private fun setUpdates(on: Boolean) {
        prefs().edit { putBoolean(KEY_UPDATES, on); remove(KEY_UPDATE_CHECKED) }
        if (on) checkForUpdate(manual = true)
        else Toast.makeText(this, R.string.update_turned_off, Toast.LENGTH_SHORT).show()
    }

    /** At most once a day on its own; [manual] checks now and says if there's nothing new. */
    private fun checkForUpdate(manual: Boolean) {
        if (!updatesOn()) return
        val now = System.currentTimeMillis()
        if (!manual && now - prefs().getLong(KEY_UPDATE_CHECKED, 0) < DateUtils.DAY_IN_MILLIS) return
        val installed = installedVersion()
        Thread {
            val json = UpdateCheck.fetch()
            val update = json?.let { UpdateCheck.newer(it, installed) }
            handler.post {
                if (isFinishing || isDestroyed) return@post
                if (json != null) prefs().edit { putLong(KEY_UPDATE_CHECKED, now) }
                when {
                    update != null && (manual || update.versionCode != prefs().getLong(KEY_UPDATE_DISMISSED, 0)) ->
                        showUpdate(update)
                    manual -> Toast.makeText(
                        this,
                        if (json == null) R.string.update_offline else R.string.update_none,
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }.start()
    }

    private fun showUpdate(update: UpdateCheck.Update) {
        AlertDialog.Builder(this)
            .setTitle(R.string.update_title)
            .setMessage(getString(R.string.update_message, update.title))
            .setPositiveButton(R.string.update_download) { _, _ -> openInBrowser(Uri.parse(update.apkUrl)) }
            .setNegativeButton(R.string.update_later) { _, _ ->
                prefs().edit { putLong(KEY_UPDATE_DISMISSED, update.versionCode) }
            }
            .show()
    }

    /** Running counts of how the page's reading went, for "What InstaDM has read". */
    private fun noteHarvestStats(json: String?) {
        val o = try { org.json.JSONObject(json ?: return) } catch (_: Exception) { return }
        o.optString("page").takeIf { it.isNotEmpty() && !o.isNull("page") }?.let { lastHarvestPage = it }
        val st = o.optJSONObject("stats") ?: return
        st.keys().forEach { k -> harvestTotals[k] = (harvestTotals[k] ?: 0) + st.optInt(k) }
    }

    /** Counts only (no names), so it can be copied and shared to debug a reading. */
    private fun diagnostics(dms: DmHistory, posts: PostLog, stories: io.github.sahilkoditkar.instadm.insights.StoryLog?): String {
        val p = posts.posts.values
        return listOf(
            "chats: ${dms.threads.size} (with username ${dms.threads.values.count { it.user != null }}, " +
                "multi-day ${dms.threads.values.count { it.days.size > 1 }})",
            "posts: ${p.size} (dated ${p.count { it.date != null }}, with likes ${p.count { it.likes != null }}, " +
                "with comments ${p.count { it.comments != null }}, likes lists ${p.count { it.likers.isNotEmpty() }})",
            "stories: ${stories?.stories?.size ?: 0} (with viewer lists ${stories?.stories?.values?.count { it.viewers.isNotEmpty() } ?: 0}, " +
                "with counts ${stories?.stories?.values?.count { it.count != null } ?: 0})",
            "this session: " + (harvestTotals.entries.sortedBy { it.key }.joinToString(", ") { "${it.key} ${it.value}" }
                .ifEmpty { "nothing read yet" }) + (lastHarvestPage?.let { "; last page $it" } ?: ""),
        ).joinToString("\n")
    }

    /** A post from Top posts: open it (one of your own, so it's allowed). */
    private fun openOwnPost(code: String) {
        if (!PostLog.CODE.matches(code)) return
        hideInsights()
        webView.loadUrl("https://www.instagram.com/p/$code/")
    }

    private val refreshUsername = Runnable { findUsername(mayFetch = false) {} }

    private fun prefs() = getSharedPreferences(PREFS, MODE_PRIVATE)

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    // ---- Page script and navigation policy ---------------------------------

    /**
     * Injects assets/instadm-page.js into Instagram's pages: hides the Home,
     * Explore and Reels buttons and removes "Open the app" banners and
     * pop-ups. Cosmetic only: if Instagram changes its page, [UrlPolicy]
     * still blocks everything outside DMs.
     */
    private fun installPageScript(view: WebView) {
        val js = assets.open("instadm-page.js").bufferedReader().use { it.readText() }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            @Suppress("DEPRECATION") // still the supported API in androidx.webkit 1.8
            WebViewCompat.addDocumentStartJavaScript(
                view,
                js,
                setOf("https://www.instagram.com", "https://instagram.com", "https://m.instagram.com"),
            )
        } else {
            pendingFallbackJs = js
        }
    }

    /** Used on old WebViews without document-start scripts: injected after each load. */
    private var pendingFallbackJs: String? = null

    private fun decide(url: String?) = UrlPolicy.decide(url, currentUrl, username, hopProfile)

    /**
     * Someone else's profile you opened from a chat or your followers or
     * following list: you can come back to it from one of its posts or
     * stories. Forgotten once you're back in your chats or on your own pages.
     */
    private var hopProfile: String? = null

    private fun noteHop(url: String?) {
        val person = UrlPolicy.profileUser(url)
        when {
            person != null && person != username -> {
                if (person != hopProfile) health.worked(Feature.HOP_PROFILES, System.currentTimeMillis())
                hopProfile = person
            }
            UrlPolicy.isDirect(url) || UrlPolicy.tabFor(url, username) == UrlPolicy.Tab.PROFILE -> hopProfile = null
        }
    }

    private inner class PolicyClient : WebViewClient() {

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false // iframes (captcha etc.) are not navigation
            return when (decide(request.url.toString())) {
                UrlPolicy.Decision.ALLOW -> false
                UrlPolicy.Decision.TO_INBOX -> { view.loadUrl(UrlPolicy.INBOX); true }
                UrlPolicy.Decision.BLOCK -> {
                    if (storyLoopEnded(request.url.toString())) bounceBack(view) else showBlocked()
                    true
                }
                UrlPolicy.Decision.EXTERNAL -> { openInBrowser(request.url); true }
                UrlPolicy.Decision.IGNORE -> true
            }
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            // Instagram is a single-page app: tapping Reels changes the URL
            // with history.pushState and never "loads" a page. Catch it here.
            when (decide(url)) {
                UrlPolicy.Decision.ALLOW -> {
                    if (UrlPolicy.isLogout(url)) saveUsername(null)
                    currentUrl = url
                    noteTabEntry(view, url)
                    noteHop(url)
                    when {
                        UrlPolicy.isStory(url) -> health.worked(Feature.STORIES, System.currentTimeMillis())
                        UrlPolicy.isSharedItem(url) -> health.worked(Feature.SHARED_ITEMS, System.currentTimeMillis())
                    }
                    if (UrlPolicy.isSafeReturn(url, username, hopProfile)) returnUrl = url
                    updateBar()
                    // On the inbox, quietly check who's logged in (no network),
                    // so the tabs already know before you tap them.
                    if (isInbox(url)) {
                        handler.removeCallbacks(refreshUsername)
                        handler.postDelayed(refreshUsername, 1_500)
                    }
                }
                UrlPolicy.Decision.BLOCK -> when {
                    // On a profile you opened, a tap on their Reels tab, their
                    // lists or another profile: just step back to the profile,
                    // keeping the way back to your chat.
                    hopProfile != null && UrlPolicy.profileUser(currentUrl) == hopProfile && view.canGoBack() -> {
                        showBlocked()
                        view.goBack()
                    }
                    else -> { if (!storyLoopEnded(url)) showBlocked(); bounceBack(view) }
                }
                UrlPolicy.Decision.TO_INBOX, UrlPolicy.Decision.EXTERNAL,
                UrlPolicy.Decision.IGNORE -> if (url != "about:blank") bounce(view, UrlPolicy.INBOX)
            }
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            lastPageHealth = null // the page's counters start again
            when (decide(url)) {
                UrlPolicy.Decision.ALLOW -> if (UrlPolicy.isLogout(url)) saveUsername(null)
                UrlPolicy.Decision.BLOCK -> { view.stopLoading(); if (!storyLoopEnded(url)) showBlocked(); bounceBack(view) }
                else -> if (url != "about:blank") { view.stopLoading(); bounce(view, UrlPolicy.INBOX) }
            }
        }

        override fun onPageCommitVisible(view: WebView, url: String?) {
            reveal(view)
        }

        override fun onPageFinished(view: WebView, url: String?) {
            reveal(view) // in case onPageCommitVisible didn't fire
            pendingFallbackJs?.let { view.evaluateJavascript(it, null) }
            if (clearHistoryWhenLoaded && decide(url) == UrlPolicy.Decision.ALLOW) {
                clearHistoryWhenLoaded = false
                view.clearHistory()
                tabEntry = null // the old positions are gone
            }
            CookieManager.getInstance().flush()
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            // The page's renderer crashed or was killed for memory. Start over
            // cleanly instead of letting the whole app crash.
            recreate()
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onShowFileChooser(
            webView: WebView,
            filePathCallback: ValueCallback<Array<Uri>>,
            fileChooserParams: FileChooserParams,
        ): Boolean {
            // Lets you attach photos to a DM, through the system picker.
            fileCallback?.onReceiveValue(null)
            fileCallback = filePathCallback
            return try {
                pickFiles.launch(fileChooserParams.createIntent())
                true
            } catch (_: ActivityNotFoundException) {
                fileCallback = null
                false
            }
        }
    }

    private fun reveal(view: WebView) {
        if (revealed) return
        revealed = true
        view.animate().alpha(1f).setDuration(220).start()
    }

    /**
     * Back: first close whatever Instagram has open on top of the page (a reel
     * playing over a chat, a pop-up), which has no page of its own in the
     * history; only if nothing was open, go back a page.
     */
    private fun closeOverlayOrGoBack() {
        // A story is its own page and Back from it already works: leave it be.
        if (UrlPolicy.isStory(currentUrl)) return goBackAPage("story")
        // On a post or reel page the video is the page, not something on top
        // of it, so only a pop-up (e.g. the likes list) is closed there.
        val dialogsOnly = UrlPolicy.isSharedItem(currentUrl)
        webView.evaluateJavascript(
            "window.__instadm && window.__instadm.closeOverlay ? window.__instadm.closeOverlay($dialogsOnly) : 'none'",
        ) { result ->
            when (result?.trim('"')) {
                "closed" -> {
                    logBack("${pageKind(currentUrl)}: closed the viewer or pop-up")
                    health.worked(Feature.BACK_CLOSE, System.currentTimeMillis())
                }
                // Escape was sent; if the viewer is still there, it didn't work.
                "escape" -> handler.postDelayed({
                    webView.evaluateJavascript("!!(window.__instadm && window.__instadm.overlayOpen($dialogsOnly))") { open ->
                        val now = System.currentTimeMillis()
                        when {
                            open != "true" -> {
                                logBack("${pageKind(currentUrl)}: Escape closed the viewer")
                                health.worked(Feature.BACK_CLOSE, now)
                            }
                            // A viewer over a chat that won't close: show the chat
                            // again rather than leave it.
                            isChat(currentUrl) -> {
                                logBack("chat: viewer wouldn't close, reloaded the chat")
                                health.missed(Feature.BACK_CLOSE, now)
                                webView.evaluateJavascript("location.reload()", null)
                            }
                            else -> {
                                health.missed(Feature.BACK_CLOSE, now)
                                goBackAPage("viewer wouldn't close")
                            }
                        }
                    }
                }, 250)
                else -> goBackAPage(if (dialogsOnly) "nothing on top" else "nothing open")
            }
        }
    }

    /** Back with nothing open on top: see [BackRules]. */
    private fun goBackAPage(why: String = "") {
        if (backToChatFromItem(why)) return
        val action = BackRules.decide(isInbox(currentUrl), onTabEntry(), webView.canGoBack())
        val list = webView.copyBackForwardList()
        val prev = if (list.currentIndex > 0) pageKind(list.getItemAtIndex(list.currentIndex - 1)?.url) else "none"
        logBack("${pageKind(currentUrl)} ($why; before it: $prev): ${action.name.lowercase()}")
        when (action) {
            BackRules.Action.CLOSE_APP -> finish()
            BackRules.Action.TO_INBOX -> goTo(UrlPolicy.Tab.MESSAGES, "/direct/inbox/")
            BackRules.Action.GO_BACK -> webView.goBack()
        }
    }

    /**
     * Back from a post or reel you opened in a chat goes to that chat. Usually
     * it's the page just before; but Instagram can put the post in the chat's
     * place in the history, and then going back a page would skip the chat
     * and land on the chat list. In that case the chat replaces the post.
     */
    private fun backToChatFromItem(why: String): Boolean {
        if (!UrlPolicy.isSharedItem(currentUrl) || UrlPolicy.isStory(currentUrl)) return false
        val chat = returnUrl?.takeIf { isChat(it) } ?: return false
        val list = webView.copyBackForwardList()
        var i = list.currentIndex - 1
        // Step over the same post's other pages (its comments, its likes).
        while (i >= 0 && UrlPolicy.isSharedItem(list.getItemAtIndex(i)?.url)) i--
        if (i >= 0 && samePage(list.getItemAtIndex(i)?.url, chat)) {
            logBack("post or reel ($why): back to the chat, ${list.currentIndex - i} back")
            webView.goBackOrForward(i - list.currentIndex)
        } else {
            val before = if (i >= 0) pageKind(list.getItemAtIndex(i)?.url) else "none"
            logBack("post or reel ($why; before it: $before): chat put back in its place")
            webView.evaluateJavascript("location.replace(${JSONObject.quote(chat)})", null)
        }
        return true
    }

    private fun isChat(url: String?) = url != null && UrlPolicy.isDirect(url) && !isInbox(url) &&
        UrlPolicy.tabFor(url, username) == null

    private fun samePage(a: String?, b: String?): Boolean {
        fun key(u: String?) = u?.let { Uri.parse(it).path?.trimEnd('/') }
        return a != null && key(a) == key(b)
    }

    // ---- What Back did lately, for the App health report (kinds of page only) ----

    private val backLog = ArrayDeque<String>()

    private fun logBack(text: String) {
        if (backLog.size >= 8) backLog.removeFirst()
        val t = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        backLog.addLast("$t $text")
    }

    /** What kind of page a URL is, without who or which: for the Back log. */
    private fun pageKind(url: String?): String = when {
        url == null -> "none"
        isInbox(url) -> "chat list"
        isChat(url) -> "chat"
        UrlPolicy.isDirect(url) -> "requests"
        UrlPolicy.isStory(url) -> "story"
        UrlPolicy.isSharedItem(url) -> "post or reel"
        UrlPolicy.tabFor(url, username) == UrlPolicy.Tab.PROFILE -> "your profile"
        UrlPolicy.profileUser(url) != null -> "a profile"
        UrlPolicy.isInstagram(url) -> "another Instagram page"
        else -> "other"
    }

    /** Remembers the entry a tab tap landed on (the tab's own page). */
    private fun noteTabEntry(view: WebView, url: String?) {
        val pending = tabTapPending ?: return
        tabTapPending = null // only the next page counts
        if (url == null || UrlPolicy.tabFor(url, username) != pending) return
        // Read the history once this update has settled into it.
        handler.post {
            val list = view.copyBackForwardList()
            if (list.currentItem?.url == url) tabEntry = list.currentIndex to url
        }
    }

    private fun onTabEntry(): Boolean {
        val entry = tabEntry ?: return false
        val list = webView.copyBackForwardList()
        return entry.first == list.currentIndex && entry.second == list.currentItem?.url
    }

    private fun isInbox(url: String?): Boolean =
        url != null && UrlPolicy.isDirect(url) && url.substringBefore('?').trimEnd('/').endsWith("/direct/inbox")

    /** Refused page: back to the chat or own page you came from, or the inbox. */
    private fun bounceBack(view: WebView) = bounce(view, returnUrl ?: UrlPolicy.INBOX)

    private fun bounce(view: WebView, target: String) {
        val now = System.currentTimeMillis()
        while (recentBounces.isNotEmpty() && now - recentBounces.first() > BOUNCE_WINDOW_MS) {
            recentBounces.removeFirst()
        }
        if (recentBounces.size >= MAX_BOUNCES) {
            // Instagram keeps sending us somewhere we won't go. Stop rather
            // than loop; the user can reopen the app to try again.
            view.stopLoading()
            Toast.makeText(this, R.string.redirect_loop, Toast.LENGTH_LONG).show()
            return
        }
        recentBounces.addLast(now)
        clearHistoryWhenLoaded = true
        view.loadUrl(target)
    }

    /**
     * Someone's stories ran out and Instagram moved on to the next person's:
     * that's the endless loop, so go back where you came from (the chat or
     * your followers list), quietly. It's the expected end, not a mistake.
     */
    private fun storyLoopEnded(url: String?) = UrlPolicy.isStory(url) && UrlPolicy.isStory(currentUrl)

    private fun showBlocked() {
        val now = System.currentTimeMillis()
        if (now - lastBlockToastAt < 2_000) return
        lastBlockToastAt = now
        Toast.makeText(this, R.string.blocked_toast, Toast.LENGTH_SHORT).show()
    }

    private fun openInBrowser(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.no_browser, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
        tabEntry?.let { outState.putInt(STATE_TAB_INDEX, it.first); outState.putString(STATE_TAB_URL, it.second) }
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(harvestTick)
        handler.postDelayed(harvestTick, HARVEST_MS)
        checkForUpdate(manual = false)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(harvestTick)
        saveHealth()
        // A check survives the app going to the background or the screen
        // turning off: you carry on scrolling where you left off.
        CookieManager.getInstance().flush() // keep you logged in
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        fileCallback?.onReceiveValue(null)
        fileCallback = null
        webView.destroy()
        super.onDestroy()
    }

    private companion object {
        const val MAX_BOUNCES = 4
        const val BOUNCE_WINDOW_MS = 10_000L
        const val PREFS = "instadm"
        const val HARVEST_MS = 2_500L
        const val KEY_USERNAME = "username"
        const val KEY_HEALTH = "health"
        const val KEY_UPDATES = "updateNotice"
        const val KEY_UPDATE_CHECKED = "updateCheckedAt"
        const val KEY_UPDATE_DISMISSED = "updateDismissed"
        const val STATE_TAB_INDEX = "tabEntryIndex"
        const val STATE_TAB_URL = "tabEntryUrl"
        /** Left over from the once-a-day limit of earlier builds; cleared on start. */
        val OLD_LIMIT_KEYS = listOf("insights_check_at", "insights_limited_at")
    }
}
