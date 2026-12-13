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
import io.github.sahilkoditkar.instadm.insights.CheckLimits
import io.github.sahilkoditkar.instadm.insights.FollowCheck
import io.github.sahilkoditkar.instadm.insights.FollowInsights
import io.github.sahilkoditkar.instadm.insights.InsightsPanel
import io.github.sahilkoditkar.instadm.insights.Snapshot
import java.io.File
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
    private var checkCounted = false
    private val tabViews = mutableMapOf<UrlPolicy.Tab, Pair<ImageView, TextView>>()
    private var fileCallback: ValueCallback<Array<Uri>>? = null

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

        webView = createWebView()
        barBox = createBar()
        insightsPanel = InsightsPanel(this, onCheck = ::confirmCheck).apply { visibility = View.GONE }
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
                    insightsPanel.visibility == View.VISIBLE -> hideInsights()
                    webView.canGoBack() -> webView.goBack()
                    // Nothing to go back to, but not on the inbox (e.g. after
                    // being bounced back to a chat): go to the inbox first.
                    !isInbox(currentUrl) -> webView.loadUrl(UrlPolicy.INBOX)
                    else -> finish()
                }
            }
        })

        updateBar()
        if (savedInstanceState == null || webView.restoreState(savedInstanceState) == null) {
            webView.loadUrl(UrlPolicy.INBOX)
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
        val here = if (tab == UrlPolicy.Tab.PROFILE) UrlPolicy.isProfileHome(currentUrl, username)
        else UrlPolicy.tabFor(currentUrl, username) == tab
        if (here) return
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
            done(found ?: username)
        }
    }

    private fun saveUsername(u: String?) {
        if (u == null) {
            check?.stop()
            // Logged out: forget the lists read for that account too.
            File(filesDir, "insights").deleteRecursively()
        }
        username = u
        prefs().edit { if (u == null) remove(KEY_USERNAME) else putString(KEY_USERNAME, u) }
        updateBar()
    }

    /** Long-press on Profile: Instagram's settings, or fix the username. */
    private fun showMenu() {
        val name = username?.let { getString(R.string.menu_username, it) }
            ?: getString(R.string.menu_username_unset)
        AlertDialog.Builder(this)
            .setItems(arrayOf(getString(R.string.menu_settings), name)) { _, which ->
                if (which == 0) webView.loadUrl(UrlPolicy.SETTINGS) else askUsername(then = null)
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

    /** Shows the saved results for the account you're logged in as, and whether Check now may run. */
    private fun renderInsights(notice: String?) {
        val now = System.currentTimeMillis()
        val u = username
        val current = u?.let { Snapshot.fromJson(readFile(insightsFile(it, "current"))) }
        val previous = u?.let { Snapshot.fromJson(readFile(insightsFile(it, "previous"))) }
        val verdict = CheckLimits.canStart(now, prefLong(KEY_CHECK_AT), prefLong(KEY_LIMITED_AT))
        val wait = when (verdict) {
            is CheckLimits.Verdict.TooSoon -> getString(R.string.insights_too_soon, relative(verdict.nextAt))
            is CheckLimits.Verdict.PausedAfterLimit -> getString(R.string.insights_paused, relative(verdict.until))
            CheckLimits.Verdict.Ok -> null
        }
        insightsPanel.render(
            insights = current?.let { FollowInsights.from(it, previous) },
            checkedAt = current?.checkedAt,
            notice = listOfNotNull(notice, wait).joinToString("\n\n").ifEmpty { null },
            canCheck = verdict == CheckLimits.Verdict.Ok,
        )
    }

    private fun confirmCheck() {
        // Checked again here, so the limits hold whatever the screen showed.
        if (CheckLimits.canStart(System.currentTimeMillis(), prefLong(KEY_CHECK_AT), prefLong(KEY_LIMITED_AT))
            != CheckLimits.Verdict.Ok
        ) return renderInsights(null)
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
        checkCounted = false
        val run = FollowCheck(checkHost, u)
        check = run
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
            if (step != FollowCheck.Step.OPENING_PROFILE && !checkCounted) {
                // A check counts toward the once-a-day limit from the moment it
                // starts reading, whether or not it finishes.
                checkCounted = true
                prefs().edit { putLong(KEY_CHECK_AT, System.currentTimeMillis()) }
            }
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
            progressStrip.visibility = View.GONE
            val notice = when (outcome) {
                is FollowCheck.Outcome.Done -> {
                    if (u != null) {
                        insightsFile(u, "current").takeIf { it.exists() }?.renameTo(insightsFile(u, "previous"))
                        insightsFile(u, "current").writeText(outcome.snapshot.toJson())
                    }
                    null
                }
                is FollowCheck.Outcome.TooBig ->
                    if (outcome.followers < 0 || outcome.following < 0) getString(R.string.insights_no_counts)
                    else getString(R.string.insights_too_big, outcome.followers, outcome.following)
                FollowCheck.Outcome.Limited -> {
                    prefs().edit { putLong(KEY_LIMITED_AT, System.currentTimeMillis()) }
                    getString(R.string.insights_limited)
                }
                FollowCheck.Outcome.Cancelled -> getString(R.string.insights_cancelled)
                is FollowCheck.Outcome.Failed -> getString(R.string.insights_failed)
            }
            if (!isFinishing && !isDestroyed) showInsights(notice) else updateBar()
        }
    }

    /** Results live in the app's private storage, one file pair per account. */
    private fun insightsFile(user: String, which: String) = File(File(filesDir, "insights").apply { mkdirs() }, "$user-$which.json")

    private fun readFile(f: File): String? = try { if (f.exists()) f.readText() else null } catch (_: Exception) { null }

    private fun prefLong(key: String): Long? = prefs().getLong(key, 0L).takeIf { it > 0 }

    private fun relative(at: Long): CharSequence =
        android.text.format.DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS)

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

    private fun decide(url: String?) = UrlPolicy.decide(url, currentUrl, username)

    private inner class PolicyClient : WebViewClient() {

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false // iframes (captcha etc.) are not navigation
            return when (decide(request.url.toString())) {
                UrlPolicy.Decision.ALLOW -> false
                UrlPolicy.Decision.TO_INBOX -> { view.loadUrl(UrlPolicy.INBOX); true }
                UrlPolicy.Decision.BLOCK -> { showBlocked(); true }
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
                    if (UrlPolicy.isSafeReturn(url, username)) returnUrl = url
                    updateBar()
                    // On the inbox, quietly check who's logged in (no network),
                    // so the tabs already know before you tap them.
                    if (isInbox(url)) {
                        handler.removeCallbacks(refreshUsername)
                        handler.postDelayed(refreshUsername, 1_500)
                    }
                }
                UrlPolicy.Decision.BLOCK -> { showBlocked(); bounceBack(view) }
                UrlPolicy.Decision.TO_INBOX, UrlPolicy.Decision.EXTERNAL,
                UrlPolicy.Decision.IGNORE -> if (url != "about:blank") bounce(view, UrlPolicy.INBOX)
            }
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            when (decide(url)) {
                UrlPolicy.Decision.ALLOW -> if (UrlPolicy.isLogout(url)) saveUsername(null)
                UrlPolicy.Decision.BLOCK -> { view.stopLoading(); showBlocked(); bounceBack(view) }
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
    }

    override fun onPause() {
        super.onPause()
        check?.stop() // a check only runs while you can see it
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
        const val KEY_USERNAME = "username"
        const val KEY_CHECK_AT = "insights_check_at"
        const val KEY_LIMITED_AT = "insights_limited_at"
    }
}
