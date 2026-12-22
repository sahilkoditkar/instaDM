package io.github.sahilkoditkar.instadm

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.github.sahilkoditkar.instadm.Health.Feature
import io.github.sahilkoditkar.instadm.insights.DmHistory
import io.github.sahilkoditkar.instadm.insights.DmInsights
import io.github.sahilkoditkar.instadm.insights.FollowCheck
import io.github.sahilkoditkar.instadm.insights.FollowInsights
import io.github.sahilkoditkar.instadm.insights.InsightsPanel
import io.github.sahilkoditkar.instadm.insights.InsightsStore
import io.github.sahilkoditkar.instadm.insights.PostLog
import io.github.sahilkoditkar.instadm.insights.StoryLog
import io.github.sahilkoditkar.instadm.insights.Timeline
import io.github.sahilkoditkar.instadm.insights.Weekly
import io.github.sahilkoditkar.instadm.ui.Look
import io.github.sahilkoditkar.instadm.ui.Notice
import io.github.sahilkoditkar.instadm.ui.Page
import io.github.sahilkoditkar.instadm.ui.PageState
import io.github.sahilkoditkar.instadm.ui.PeoplePage
import io.github.sahilkoditkar.instadm.ui.RowsPage
import io.github.sahilkoditkar.instadm.ui.TabBar
import io.github.sahilkoditkar.instadm.ui.fill
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.util.concurrent.Executors
import java.util.concurrent.Future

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
 * page; see the insights package. The native parts are in the ui package and
 * are rebuilt around the same WebView when light/dark changes ([buildChrome]).
 */
class MainActivity : AppCompatActivity() {

    private lateinit var look: Look
    private lateinit var webView: WebView

    /** Everything: [main] (strip, page, bar), then full-screen [pages], then the lock [cover]. */
    private lateinit var root: FrameLayout
    private lateinit var main: LinearLayout
    private lateinit var content: FrameLayout
    private lateinit var tabBar: TabBar
    private lateinit var insightsPanel: InsightsPanel
    private lateinit var pageState: PageState
    private lateinit var notice: Notice
    private lateinit var loadBar: ProgressBar
    private lateinit var progressStrip: LinearLayout
    private lateinit var progressText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var pages: FrameLayout
    private lateinit var cover: View

    /** How to open the full-screen page now showing, to put it back after light/dark changes. */
    private var openPage: (() -> Unit)? = null

    /** The follower check running now, if any (see [startCheck]). */
    private var check: FollowCheck? = null
    private var checkUser: String? = null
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
    private var lastBlockNoticeAt = 0L

    /** The page on screen (last one let through), and the last safe page to return to. */
    private var currentUrl: String? = null
    private var returnUrl: String? = null

    /** The page that couldn't be loaded, while [pageState] says so. */
    private var failedUrl: String? = null
    private var unread = 0

    /**
     * Your Instagram username: unlocks your own profile. Detected
     * from the logged-in account (see instadm-page.js), or typed in if that
     * fails; forgotten when you log out.
     */
    private var username: String? = null

    /** The log-out page was opened; it counts once the log-in page follows it. */
    private var logoutPending = false
    private val handler = Handler(Looper.getMainLooper())

    /** Bottom insets: navigation bar, and the keyboard when it's open. */
    private var navInset = 0
    private var imeInset = 0
    private var imeVisible = false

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
        AppCompatDelegate.setDefaultNightMode(themeMode())
        super.onCreate(savedInstanceState)
        username = UrlPolicy.normalizeUsername(prefs().getString(KEY_USERNAME, null))
        health = Health(prefs().getString(KEY_HEALTH, null))
        focus = FocusLog(prefs().getString(KEY_FOCUS, null))
        lock = LockRules(prefs().getBoolean(KEY_LOCK, false))
        prefs().edit { OLD_LIMIT_KEYS.forEach(::remove) }
        loadStore() // read off the main thread, so it's ready before you open Insights

        look = Look(this)
        webView = createWebView()
        root = FrameLayout(this)
        setContentView(root)
        buildChrome()
        applyPrivacy()

        // Keep the page out from under the status and navigation bars
        // (the app is drawn edge to edge). The bottom edge depends on whether
        // the tab bar or the keyboard is showing.
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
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
                    cover.visibility == View.VISIBLE -> moveTaskToBack(true)
                    pages.childCount > 0 -> closePage()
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

        pageState.show(PageState.Show.LOADING)
        if (savedInstanceState == null || webView.restoreState(savedInstanceState) == null) {
            webView.loadUrl(UrlPolicy.INBOX)
        } else {
            savedInstanceState.getString(STATE_TAB_URL)?.let {
                tabEntry = savedInstanceState.getInt(STATE_TAB_INDEX) to it
            }
        }
        if (savedInstanceState == null) openShortcut(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openShortcut(intent)
    }

    /** From long-pressing the app's icon. Any other intent just opens the app. */
    private fun openShortcut(intent: Intent?) {
        when (intent?.action) {
            "$packageName.INSIGHTS" -> { closePage(); showInsights() }
            "$packageName.PROFILE" -> { closePage(); openTab(UrlPolicy.Tab.PROFILE) }
        }
    }

    /**
     * (Re)builds every native view around the WebView, in the current light or
     * dark colours. The page itself isn't touched: no reload, no lost draft.
     */
    private fun buildChrome() {
        enableEdgeToEdge() // status bar icons that show on this background
        val hadInsights = ::insightsPanel.isInitialized && insightsPanel.visibility == View.VISIBLE
        val part = if (::insightsPanel.isInitialized) insightsPanel.part else null
        val state = if (::pageState.isInitialized) pageState.showing else PageState.Show.NOTHING
        val covered = ::cover.isInitialized && cover.visibility == View.VISIBLE
        val stripShown = ::progressStrip.isInitialized && progressStrip.visibility == View.VISIBLE
        val reopen = openPage

        root.removeAllViews()
        (webView.parent as? ViewGroup)?.removeView(webView)
        root.setBackgroundColor(look.bg)
        webView.setBackgroundColor(look.bg)

        tabBar = TabBar(look, ::openTab, ::showSettings).apply { unread(unread) }
        insightsPanel = InsightsPanel(look, insightsActions).apply { visibility = View.GONE }
        pageState = PageState(look, ::retry)
        notice = Notice(look)
        loadBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            progressTintList = android.content.res.ColorStateList.valueOf(look.accent)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0)
            visibility = View.GONE
        }
        progressStrip = createProgressStrip().apply { visibility = if (stripShown) View.VISIBLE else View.GONE }
        content = FrameLayout(this).apply {
            addView(webView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(pageState, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(loadBar, FrameLayout.LayoutParams(MATCH_PARENT, look.dp(3), Gravity.TOP))
            addView(insightsPanel, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(notice, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        }
        main = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(progressStrip, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(content, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(tabBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        pages = FrameLayout(this)
        cover = createCover().apply { visibility = if (covered) View.VISIBLE else View.GONE }
        listOf(main, pages, cover).forEach { root.addView(it, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) }

        pageState.show(state)
        if (part != null) insightsPanel.show(part)
        if (hadInsights) showInsights(lastNotice)
        reopen?.invoke()
        updateBar()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val fresh = Look(this)
        if (fresh.bg != look.bg) { // light/dark changed while the app is open
            look = fresh
            buildChrome()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView = WebView(this).apply {
        setBackgroundColor(look.bg) // no white flash in dark mode
        settings.javaScriptEnabled = true // Instagram's site needs it.
        settings.domStorageEnabled = true
        settings.setSupportMultipleWindows(false) // target=_blank stays in this policy.
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.setGeolocationEnabled(false)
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

    /** Shows or hides the bar for the current page and keyboard, and highlights the current tab. */
    private fun updateBar() {
        if (!::cover.isInitialized) return
        val insightsOpen = insightsPanel.visibility == View.VISIBLE
        val tab = if (insightsOpen) UrlPolicy.Tab.INSIGHTS else UrlPolicy.tabFor(currentUrl, username)
        // Hidden while a check runs, so a tap can't wander off the list mid-read.
        // Shown on the "can't reach Instagram" screen: Insights works offline.
        val show = (tab != null || failedUrl != null) && !imeVisible && check == null
        tabBar.visibility = if (show) View.VISIBLE else View.GONE
        tabBar.updatePadding(bottom = navInset)
        val below = if (imeVisible) maxOf(imeInset, navInset) else navInset
        // The bar already sits above the navigation bar.
        main.updatePadding(bottom = if (show) 0 else below)
        pages.updatePadding(bottom = below)
        cover.updatePadding(bottom = navInset)
        tabBar.select(tab)
        // TalkBack reads only what you see, not the page under a native screen.
        fun reads(on: Boolean) = if (on) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        webView.importantForAccessibility = reads(!insightsOpen && pageState.showing == PageState.Show.NOTHING)
        pageState.importantForAccessibility = reads(!insightsOpen)
    }

    private fun openTab(tab: UrlPolicy.Tab) {
        if (tab == UrlPolicy.Tab.INSIGHTS) return showInsights()
        val fromInsights = insightsPanel.visibility == View.VISIBLE
        hideInsights()
        if (fromInsights && UrlPolicy.tabFor(currentUrl, username) == tab) return
        if (failedUrl != null && currentUrl == null) return retry()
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
        // Tapping the tab you're on goes to its top, as in other apps.
        if (here) return webView.evaluateJavascript("window.__instadm && window.__instadm.toTop && window.__instadm.toTop()", null)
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
            if (found != null) logoutPending = false // still logged in after all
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
            eraseInsights() // Logged out: forget the lists read for that account too.
        }
        username = u
        prefs().edit { if (u == null) remove(KEY_USERNAME) else putString(KEY_USERNAME, u) }
        loadStore()
        updateBar()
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
            setPadding(look.dp(20), look.dp(8), look.dp(20), 0)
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
                if (then != null) goTo(then, "/$u/") else openPage?.invoke()
            }
        }
        dialog.show()
    }

    // ---- Full-screen pages: Settings, App health, lists of people ----------

    /** [again] opens the same page afresh (after light/dark or a setting changes). */
    private fun showPage(page: Page, again: () -> Unit) {
        val first = pages.childCount == 0
        pages.removeAllViews()
        pages.addView(page, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        openPage = again
        // TalkBack and the keyboard stay on the page, not on what's under it.
        main.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        if (first) {
            page.alpha = 0f
            page.translationY = look.dp(24).toFloat()
            page.animate().alpha(1f).translationY(0f).setDuration(180).start()
        }
    }

    private fun closePage() {
        val back = openPage === healthAgain
        openPage = null
        hideKeyboard()
        pages.removeAllViews()
        main.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        if (back) showSettings() // App health is opened from Settings
    }

    private fun hideKeyboard() {
        getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(root.windowToken, 0)
    }

    private fun showPeople(title: String, people: List<Pair<String, String?>>) {
        showPage(PeoplePage(look, title, people, onBack = ::closePage, onCopy = { copy(it, R.string.copied) })) {
            showPeople(title, people)
        }
    }

    private fun copy(text: String, saidRes: Int) {
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("InstaDM", text))
        // Android 13 and later show their own "Copied" note.
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, saidRes, Toast.LENGTH_SHORT).show()
    }

    /** From the button on Insights, or a long press on Profile. */
    private fun showSettings() {
        val p = prefs()
        val page = RowsPage(look, getString(R.string.settings_title), ::closePage).apply {
            section(R.string.settings_account)
            action(username?.let { "@$it" } ?: getString(R.string.settings_username_unset), getString(R.string.settings_username_note)) {
                askUsername(then = null)
            }
            action(getString(R.string.settings_instagram), getString(R.string.settings_instagram_note)) {
                closePage()
                hideInsights()
                webView.loadUrl(UrlPolicy.SETTINGS)
            }
            section(R.string.settings_privacy)
            switch(getString(R.string.settings_lock), getString(R.string.settings_lock_note), p.getBoolean(KEY_LOCK, false), ::setLock)
            switch(getString(R.string.settings_recents), getString(R.string.settings_recents_note), p.getBoolean(KEY_HIDE_RECENTS, false)) {
                p.edit { putBoolean(KEY_HIDE_RECENTS, it) }
                applyPrivacy()
                true
            }
            switch(getString(R.string.settings_links), getString(R.string.settings_links_note), p.getBoolean(KEY_CHECK_LINKS, true)) {
                p.edit { putBoolean(KEY_CHECK_LINKS, it) }
                true
            }
            section(R.string.settings_app)
            action(getString(R.string.settings_theme), getString(THEMES.getValue(themeMode()))) { chooseTheme() }
            switch(getString(R.string.settings_updates), getString(R.string.settings_updates_note), updatesOn()) { setUpdates(it); true }
            action(getString(R.string.health_title), getString(R.string.settings_health_note)) { showHealth() }
            section(R.string.settings_data)
            action(getString(R.string.settings_export), getString(R.string.settings_export_note)) { export() }
            action(getString(R.string.settings_import), getString(R.string.settings_import_note)) { import() }
            action(getString(R.string.settings_erase), getString(R.string.settings_erase_note), look.warn) {
                confirmErase(R.string.settings_erase, R.string.erase_confirm) {
                    eraseInsights()
                    loadStore()
                    if (insightsPanel.visibility == View.VISIBLE) renderInsights(null)
                }
            }
            action(getString(R.string.settings_wipe), getString(R.string.settings_wipe_note), look.warn) {
                confirmErase(R.string.settings_wipe, R.string.wipe_confirm, ::wipe)
            }
            val info = packageManager.getPackageInfo(packageName, 0)
            note(getString(R.string.settings_version, info.versionName.orEmpty()))
        }
        showPage(page, ::showSettings)
    }

    private fun themeMode() = prefs().getInt(KEY_THEME, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        .takeIf { it in THEMES } ?: AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM

    private fun chooseTheme() {
        val modes = THEMES.keys.toList()
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_theme)
            .setSingleChoiceItems(modes.map { getString(THEMES.getValue(it)) }.toTypedArray(), modes.indexOf(themeMode())) { d, i ->
                d.dismiss()
                prefs().edit { putInt(KEY_THEME, modes[i]) }
                AppCompatDelegate.setDefaultNightMode(modes[i]) // comes back as onConfigurationChanged
                showSettings()
            }
            .show()
    }

    private fun confirmErase(title: Int, message: Int, erase: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setPositiveButton(R.string.erase) { _, _ -> erase(); notice.show(getString(R.string.erased)) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Everything this app keeps: Insights, settings, and the Instagram login itself. */
    private fun wipe() {
        closePage()
        hideInsights()
        saveUsername(null)
        focus = FocusLog()
        health = Health()
        prefs().edit { clear() }
        setLockRules(false)
        applyPrivacy()
        AppCompatDelegate.setDefaultNightMode(themeMode())
        WebStorage.getInstance().deleteAllData()
        webView.clearCache(true)
        webView.clearHistory()
        CookieManager.getInstance().removeAllCookies {
            CookieManager.getInstance().flush()
            clearHistoryWhenLoaded = true
            webView.loadUrl(UrlPolicy.INBOX)
        }
    }

    // ---- App lock and privacy ------------------------------------------------

    private lateinit var lock: LockRules
    private var unlocking = false

    private val unlock = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        unlocking = false
        if (result.resultCode == RESULT_OK) { lock.unlock(); showCover(false) }
    }

    /** The phone's own fingerprint / face / PIN screen, or null if the phone has no lock set. */
    private fun unlockScreen(): Intent? = getSystemService(android.app.KeyguardManager::class.java)?.let {
        @Suppress("DEPRECATION") // still works, needs no permission, and offers biometrics where set up
        it.createConfirmDeviceCredentialIntent(getString(R.string.app_name), getString(R.string.lock_prompt))
    }

    private fun askToUnlock() {
        if (unlocking) return
        val screen = unlockScreen()
        if (screen == null) { // the phone's own lock was removed: nothing left to check against
            lock.unlock()
            return showCover(false)
        }
        unlocking = true
        unlock.launch(screen)
    }

    private fun setLock(on: Boolean): Boolean {
        if (on && unlockScreen() == null) {
            notice.show(getString(R.string.lock_unavailable))
            Toast.makeText(this, R.string.lock_unavailable, Toast.LENGTH_LONG).show()
            return false
        }
        prefs().edit { putBoolean(KEY_LOCK, on) }
        setLockRules(on)
        applyPrivacy()
        return true
    }

    private fun setLockRules(on: Boolean) { lock.enabled = on; lock.unlock() }

    /** Blank in the recent-apps list, if you chose that or the app lock is on. */
    private fun applyPrivacy() {
        val hide = prefs().getBoolean(KEY_HIDE_RECENTS, false) || prefs().getBoolean(KEY_LOCK, false)
        if (Build.VERSION.SDK_INT >= 33) {
            setRecentsScreenshotEnabled(!hide)
        } else { // older Android has only this, which blocks screenshots too
            val flag = android.view.WindowManager.LayoutParams.FLAG_SECURE
            if (hide) window.addFlags(flag) else window.clearFlags(flag)
        }
    }

    private fun createCover(): View = look.column(32).apply {
        gravity = Gravity.CENTER
        setBackgroundColor(look.bg)
        isClickable = true
        addView(look.icon(R.drawable.ic_lock, look.accent), LinearLayout.LayoutParams(look.dp(48), look.dp(48)))
        addView(look.heading(getString(R.string.lock_title), 20f), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = look.dp(20) })
        addView(look.button(getString(R.string.lock_open)) { askToUnlock() }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = look.dp(24) })
    }

    private fun showCover(on: Boolean) {
        cover.visibility = if (on) View.VISIBLE else View.GONE
        val hidden = if (on) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        pages.importantForAccessibility = hidden
        main.importantForAccessibility = if (on || pages.childCount > 0) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else hidden
        if (on) hideKeyboard()
    }

    // ---- Insights -----------------------------------------------------------

    private val insightsActions = object : InsightsPanel.Actions {
        override fun check() = confirmCheck()
        override fun openPost(code: String) = openOwnPost(code)
        override fun openSettings() = showSettings()
        override fun openPeople(title: String, people: List<Pair<String, String?>>) = showPeople(title, people)
    }

    private fun createProgressStrip(): LinearLayout = look.column().apply {
        setBackgroundColor(look.surface)
        val row = look.row().apply { setPadding(look.dp(16), look.dp(6), look.dp(8), look.dp(6)) }
        progressText = look.text("", 14f)
        row.fill(progressText)
        fun small(label: Int, primary: Boolean, onClick: () -> Unit) = row.addView(
            look.button(getString(label), primary, onClick),
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = look.dp(8) },
        )
        small(R.string.insights_stop, false) { check?.stop() }
        small(R.string.insights_done, true) { check?.finishList() }
        addView(row)
        progressBar = ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
            progressTintList = android.content.res.ColorStateList.valueOf(look.accent)
        }
        addView(progressBar, LinearLayout.LayoutParams(MATCH_PARENT, look.dp(4)))
    }

    private fun showInsights(notice: String? = null) {
        if (check != null) return
        renderInsights(notice)
        insightsPanel.visibility = View.VISIBLE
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
        val st = store(wait = true)
        val current = st?.current()
        val dms = st?.dms ?: DmHistory()
        val posts = st?.posts ?: PostLog()
        val timeline = st?.timeline ?: Timeline()
        val today = LocalDate.now().toEpochDay()
        insightsPanel.render(
            InsightsPanel.State(
                follow = current?.let { FollowInsights.from(it, st.previous()) },
                checkedAt = current?.checkedAt,
                notice = notice,
                weekly = Weekly.from(now, timeline, dms, posts),
                circle = DmInsights.circle(dms, now),
                drifting = DmInsights.drifting(dms, now),
                timeline = timeline,
                posts = posts,
                stories = st?.stories ?: StoryLog(),
                dms = dms,
                followers = current?.takeIf { it.followersComplete }?.followers,
                detours = focus.lastDays(today),
                topDetour = focus.top(today),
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
        window.addFlags(FLAG_KEEP_SCREEN_ON)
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
            progressBar.isIndeterminate = target <= 0
            if (target > 0) { progressBar.max = target; progressBar.progress = count }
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
            window.clearFlags(FLAG_KEEP_SCREEN_ON)
            progressStrip.visibility = View.GONE
            val notice = when (outcome) {
                is FollowCheck.Outcome.Done -> {
                    if (u != null && u == username) store(wait = true)?.saveCheck(outcome.snapshot)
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
            if (isFinishing || isDestroyed) return
            insightsPanel.show(InsightsPanel.Part.FOLLOWERS) // where the result is
            showInsights(notice)
        }
    }

    // ---- Passive Insights: what the page noted while you were on your inbox,
    // your profile, your posts and their likes (see instadm-page.js) --------

    private var storeLoad: Future<InsightsStore>? = null
    private var storeUser: String? = null
    private var lastNotice: String? = null
    private var lastHarvestPage: String? = null
    private val harvestTotals = mutableMapOf<String, Int>()
    private val pacer = HarvestPacer()

    /** Starts reading the saved Insights of the account you're logged in as, off the main thread. */
    private fun loadStore() {
        val u = username
        if (u == storeUser && storeLoad != null) return
        storeUser = u
        val dir = filesDir
        storeLoad = u?.let { FILES.submit<InsightsStore> { InsightsStore(dir, it, FILES) } }
    }

    /** That store; null without a username or, unless you [wait], while it's still being read. */
    private fun store(wait: Boolean = false): InsightsStore? {
        val load = storeLoad ?: return null
        if (!wait && !load.isDone) return null
        return try { load.get() } catch (_: Exception) { null }
    }

    private fun eraseInsights() {
        storeLoad = null
        val dir = File(filesDir, "insights")
        FILES.execute { dir.deleteRecursively() } // after any write still waiting
    }

    private val harvestTick = Runnable { harvest() }

    private fun harvestSoon(delay: Long) {
        handler.removeCallbacks(harvestTick)
        handler.postDelayed(harvestTick, delay)
    }

    /** Collects what the page script read, then sets when to look again (see [HarvestPacer]). */
    private fun harvest() {
        val url = currentUrl
        if (!UrlPolicy.isInstagram(url) || decideHere(url) != UrlPolicy.Decision.ALLOW) {
            return harvestSoon(pacer.next(HarvestPacer.Result.NOTHING_TO_READ))
        }
        val u = username
        val store = store()
        val arg = if (u != null && store != null) "'$u'" else "null" // a validated username, safe to embed
        webView.evaluateJavascript(
            "(function(){var d=window.__instadm;if(!d||!d.health)return null;" +
                "return JSON.stringify({health:d.health(),harvest:($arg&&d.harvest)?d.harvest($arg):null})})()",
        ) { raw ->
            if (isDestroyed) return@evaluateJavascript
            val result = readHarvest(raw, u, store)
            saveHealth()
            // The first look for your username ([refreshUsername]) can be too
            // early on a slow phone or network. Without it nothing is saved.
            if (username == null && isInbox(currentUrl)) {
                findUsername(mayFetch = false) { if (it != null && resumed) { pacer.pageChanged(); harvestSoon(HarvestPacer.FAST_MS) } }
            }
            // Not while the app is in the background: onResume starts it again.
            if (resumed) harvestSoon(pacer.next(result))
        }
    }

    private fun readHarvest(raw: String?, u: String?, store: InsightsStore?): HarvestPacer.Result {
        val now = System.currentTimeMillis()
        val outer = try {
            if (raw != null && raw.startsWith("\"")) JSONObject(JSONArray("[$raw]").getString(0)) else null
        } catch (_: Exception) { null }
        if (outer == null) {
            health.missed(Feature.SCRIPT, now) // on Instagram, but the page script isn't there
            return HarvestPacer.Result.MISSED
        }
        var missed = false
        outer.optJSONObject("health")?.let { missed = health.notePage(now, it, lastPageHealth); lastPageHealth = it }
        val o = try {
            if (outer.isNull("harvest")) null else JSONObject(outer.getString("harvest"))
        } catch (_: Exception) { null }
        if (o == null || store == null || u != username) {
            return if (missed) HarvestPacer.Result.MISSED else HarvestPacer.Result.NOTHING_TO_READ
        }
        missed = health.noteHarvest(now, o) || missed
        noteHarvestStats(o)
        val changed = store.harvest(o)
        if (changed && insightsPanel.visibility == View.VISIBLE) renderInsights(lastNotice)
        return when {
            changed -> HarvestPacer.Result.NEW
            missed -> HarvestPacer.Result.MISSED
            o.isNull("page") -> HarvestPacer.Result.NOTHING_TO_READ
            else -> HarvestPacer.Result.SAME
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

    private val healthAgain: () -> Unit = { showHealth() }

    private fun showHealth() {
        val page = RowsPage(look, getString(R.string.health_title), ::closePage).apply {
            note(getString(R.string.health_footer))
            Feature.entries.sortedBy { health.state(it).ordinal.let { o -> if (o == Health.State.SUSPECT.ordinal) -1 else o } }.forEach { f ->
                val r = health.record(f)
                val (dot, said) = when (health.state(f)) {
                    Health.State.SUSPECT -> look.warn to getString(
                        R.string.health_row_suspect,
                        if (r.worked > 0) getString(R.string.health_last_worked, ago(r.worked)) else getString(R.string.health_never_worked),
                    )
                    Health.State.WORKING -> look.good to getString(R.string.health_row_working, ago(r.worked))
                    Health.State.NOT_SEEN -> look.line to getString(R.string.health_row_not_seen)
                }
                status(dot, getString(healthLabels.getValue(f)), said)
            }
            section(R.string.insights_what_was_read)
            note(diagnostics())
            action(getString(R.string.health_copy), getString(R.string.health_copy_note)) {
                copy(healthReport() + "\n\n" + diagnostics(), R.string.health_copied)
            }
        }
        showPage(page, healthAgain)
    }

    // ---- Update notice (optional, off by default; see UpdateCheck) ---------

    private fun installedVersion(): Long =
        PackageInfoCompat.getLongVersionCode(packageManager.getPackageInfo(packageName, 0))

    private fun updatesOn() = prefs().getBoolean(KEY_UPDATES, false)

    private fun setUpdates(on: Boolean) {
        prefs().edit { putBoolean(KEY_UPDATES, on); remove(KEY_UPDATE_CHECKED) }
        if (on) checkForUpdate(manual = true)
        else notice.show(getString(R.string.update_turned_off))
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
                    manual -> Toast.makeText( // over Settings, where you turned it on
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

    // ---- Moving Insights to another phone --------------------------------------

    private val saveTo = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val text = store(wait = true)?.export()
        if (uri == null || text == null) return@registerForActivityResult
        FILES.execute {
            val ok = try {
                contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
                true
            } catch (_: Exception) { false }
            say(if (ok) R.string.export_done else R.string.export_failed)
        }
    }

    private val readFrom = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val st = store(wait = true)
        if (uri == null || st == null) return@registerForActivityResult
        FILES.execute {
            val text = try {
                contentResolver.openInputStream(uri)!!.use { input ->
                    val bytes = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(64 * 1024)
                    while (bytes.size() <= MAX_IMPORT) {
                        val n = input.read(buf)
                        if (n < 0) break
                        bytes.write(buf, 0, n)
                    }
                    if (bytes.size() > MAX_IMPORT) "" else bytes.toString("UTF-8")
                }
            } catch (_: Exception) { "" }
            handler.post {
                if (isDestroyed) return@post
                val done = st.import(text)
                if (done == InsightsStore.Import.DONE && insightsPanel.visibility == View.VISIBLE) renderInsights(null)
                say(when (done) {
                    InsightsStore.Import.DONE -> R.string.import_done
                    InsightsStore.Import.OTHER_ACCOUNT -> R.string.import_other
                    InsightsStore.Import.NOT_A_BACKUP -> R.string.import_not_backup
                })
            }
        }
    }

    private fun export() {
        if (store(wait = true) == null) return say(R.string.export_no_account)
        saveTo.launch("instadm-insights-${LocalDate.now()}.json")
    }

    private fun import() {
        if (store(wait = true) == null) return say(R.string.export_no_account)
        readFrom.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
    }

    private fun say(res: Int) {
        handler.post { Toast.makeText(applicationContext, res, Toast.LENGTH_SHORT).show() }
    }

    /** Running counts of how the page's reading went, for "What InstaDM has read". */
    private fun noteHarvestStats(o: JSONObject) {
        o.optString("page").takeIf { it.isNotEmpty() && !o.isNull("page") }?.let { lastHarvestPage = it }
        val st = o.optJSONObject("stats") ?: return
        st.keys().forEach { k -> harvestTotals[k] = (harvestTotals[k] ?: 0) + st.optInt(k) }
    }

    /** Counts only (no names), so it can be copied and shared to debug a reading. */
    private fun diagnostics(): String {
        val st = store(wait = true)
        val dms = st?.dms ?: DmHistory()
        val p = (st?.posts ?: PostLog()).posts.values
        val stories = st?.stories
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

    /** Whether the page already on screen is one the app reads from. */
    private fun decideHere(url: String?) = UrlPolicy.decide(url, url, username, hopProfile)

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
                UrlPolicy.Decision.ALLOW -> {
                    // Never Instagram over plain http: ask for the https page instead.
                    val secure = UrlPolicy.httpsVersion(request.url.toString())
                    if (secure != null) view.loadUrl(secure)
                    secure != null
                }
                UrlPolicy.Decision.TO_INBOX -> { view.loadUrl(UrlPolicy.INBOX); true }
                UrlPolicy.Decision.BLOCK -> {
                    val url = request.url.toString()
                    if (storyLoopEnded(url)) bounceBack(view) else showBlocked(url)
                    true
                }
                UrlPolicy.Decision.EXTERNAL -> { openLink(request.url.toString()); true }
                UrlPolicy.Decision.IGNORE -> true
            }
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            // Instagram is a single-page app: tapping Reels changes the URL
            // with history.pushState and never "loads" a page. Catch it here.
            when (decide(url)) {
                UrlPolicy.Decision.ALLOW -> {
                    noteLogout(url)
                    if (!UrlPolicy.isSamePage(currentUrl, url)) { pacer.pageChanged(); harvestSoon(HarvestPacer.FAST_MS) }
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
                        showBlocked(url)
                        view.goBack()
                    }
                    else -> { if (!storyLoopEnded(url)) showBlocked(url); bounceBack(view) }
                }
                UrlPolicy.Decision.TO_INBOX, UrlPolicy.Decision.EXTERNAL,
                UrlPolicy.Decision.IGNORE -> if (url != "about:blank") bounce(view, UrlPolicy.INBOX)
            }
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            lastPageHealth = null // the page's counters start again
            failedUrl = null
            loadBar.progress = 0
            loadBar.visibility = if (pageState.showing == PageState.Show.NOTHING) View.VISIBLE else View.GONE
            when (decide(url)) {
                UrlPolicy.Decision.ALLOW -> noteLogout(url)
                UrlPolicy.Decision.BLOCK -> { view.stopLoading(); if (!storyLoopEnded(url)) showBlocked(url); bounceBack(view) }
                else -> if (url != "about:blank") { view.stopLoading(); bounce(view, UrlPolicy.INBOX) }
            }
        }

        override fun onPageCommitVisible(view: WebView, url: String?) {
            reveal()
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) pageFailed(request.url.toString(), offline = error.errorCode in OFFLINE_ERRORS)
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (request.isForMainFrame && response.statusCode >= 500) pageFailed(request.url.toString(), offline = false)
        }

        override fun onPageFinished(view: WebView, url: String?) {
            loadBar.visibility = View.GONE
            reveal() // in case onPageCommitVisible didn't fire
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
            // cleanly instead of letting the whole app crash. If that keeps
            // happening, stop and say so rather than flash forever.
            val now = SystemClock.elapsedRealtime()
            val again = now - lastRendererGone < 15_000
            lastRendererGone = now
            if (!again) { recreate(); return true }
            content.removeView(view)
            view.destroy()
            webView = createWebView()
            content.addView(webView, 0, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            pageFailed(currentUrl ?: UrlPolicy.INBOX, offline = false)
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, progress: Int) {
            loadBar.progress = progress
            if (progress >= 100) loadBar.visibility = View.GONE
        }

        /** Instagram's own unread count, from its page title: nothing is asked for. */
        override fun onReceivedTitle(view: WebView, title: String?) {
            if (!UrlPolicy.isInstagram(view.url)) return
            unread = Unread.fromTitle(title)
            tabBar.unread(unread)
        }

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

    /** The page has something to show: take the loading outline away. */
    private fun reveal() {
        if (failedUrl != null || pageState.showing == PageState.Show.NOTHING) return
        pageState.show(PageState.Show.NOTHING)
        updateBar()
    }

    private fun pageFailed(url: String, offline: Boolean) {
        failedUrl = url
        loadBar.visibility = View.GONE
        pageState.show(if (offline) PageState.Show.OFFLINE else PageState.Show.TROUBLE)
        updateBar()
    }

    private fun retry() {
        val url = failedUrl?.takeIf { decide(it) == UrlPolicy.Decision.ALLOW } ?: UrlPolicy.INBOX
        failedUrl = null
        pageState.show(PageState.Show.LOADING)
        updateBar()
        webView.loadUrl(url)
    }

    /**
     * Opening the log-out page isn't yet being logged out (the page can fail,
     * or be opened by mistake), and forgetting deletes your Insights. So wait
     * for the log-in page that follows a real log-out.
     */
    private fun noteLogout(url: String?) {
        if (UrlPolicy.isLogout(url)) logoutPending = true
        else if (logoutPending && UrlPolicy.isLogin(url)) { logoutPending = false; saveUsername(null) }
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

    /** Says what was refused, and counts it for the focus card on Insights. */
    private fun showBlocked(url: String?) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastBlockNoticeAt < 2_000) return // one tap can be refused at two points
        lastBlockNoticeAt = now
        val kind = UrlPolicy.detour(url)
        if (kind != UrlPolicy.Detour.LOGOUT) {
            focus.add(LocalDate.now().toEpochDay(), kind)
            prefs().edit { putString(KEY_FOCUS, focus.toJson()) }
        }
        notice.show(getString(when (kind) {
            UrlPolicy.Detour.REELS -> R.string.blocked_reels
            UrlPolicy.Detour.EXPLORE -> R.string.blocked_explore
            UrlPolicy.Detour.FEED -> R.string.blocked_feed
            UrlPolicy.Detour.STORIES -> R.string.blocked_stories
            UrlPolicy.Detour.PROFILE -> R.string.blocked_profile
            UrlPolicy.Detour.LOGOUT -> R.string.blocked_logout
            else -> R.string.blocked_other
        }))
    }

    private lateinit var focus: FocusLog

    /** A link to another site: straight to your browser, unless something about it looks off. */
    private fun openLink(url: String) {
        val link = LinkSafety.inspect(url) ?: return
        // Instagram's redirect can also lead back into Instagram: same rules as any page.
        when (decide(link.url)) {
            UrlPolicy.Decision.ALLOW -> return webView.loadUrl(link.url)
            UrlPolicy.Decision.TO_INBOX -> return webView.loadUrl(UrlPolicy.INBOX)
            UrlPolicy.Decision.BLOCK -> return showBlocked(link.url)
            else -> {}
        }
        val uri = Uri.parse(link.url)
        if (link.warnings.isEmpty() || !prefs().getBoolean(KEY_CHECK_LINKS, true)) return openInBrowser(uri)
        val reasons = link.warnings.joinToString("\n") {
            "• " + getString(when (it) {
                LinkSafety.Warning.HIDDEN_HOST -> R.string.link_hidden_host
                LinkSafety.Warning.LOOKALIKE_LETTERS -> R.string.link_lookalike
                LinkSafety.Warning.PRETENDS_INSTAGRAM -> R.string.link_pretends
                LinkSafety.Warning.IP_ADDRESS -> R.string.link_ip
                LinkSafety.Warning.SHORTENED -> R.string.link_short
            })
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.link_title)
            .setMessage(getString(R.string.link_message, link.host, reasons))
            .setPositiveButton(R.string.link_back, null)
            .setNegativeButton(R.string.link_open) { _, _ -> openInBrowser(uri) }
            .setNeutralButton(R.string.link_copy) { _, _ -> copy(link.url, R.string.copied) }
            .show()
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

    private var resumed = false

    override fun onStart() {
        super.onStart()
        webView.onResume()
        // Coming back from the unlock screen itself is handled by its result.
        if (!unlocking && lock.returned(SystemClock.elapsedRealtime())) {
            showCover(true)
            askToUnlock()
        }
        if (failedUrl != null) retry() // you may have been away turning Wi-Fi on
    }

    override fun onStop() {
        super.onStop()
        lock.left(SystemClock.elapsedRealtime())
        if (check == null) webView.onPause() // no videos or animations behind your back
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        pacer.pageChanged()
        harvestSoon(HarvestPacer.FAST_MS)
        checkForUpdate(manual = false)
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        harvest() // keep what was read since the last look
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
        const val KEY_USERNAME = "username"
        const val KEY_HEALTH = "health"
        const val KEY_UPDATES = "updateNotice"
        const val KEY_UPDATE_CHECKED = "updateCheckedAt"
        const val KEY_UPDATE_DISMISSED = "updateDismissed"
        const val KEY_FOCUS = "focus"
        const val KEY_LOCK = "appLock"
        const val KEY_HIDE_RECENTS = "hideRecents"
        const val KEY_CHECK_LINKS = "checkLinks"
        const val KEY_THEME = "theme"
        const val MAX_IMPORT = 20_000_000
        const val STATE_TAB_INDEX = "tabEntryIndex"
        const val STATE_TAB_URL = "tabEntryUrl"
        /** Left over from the once-a-day limit of earlier builds; cleared on start. */
        val OLD_LIMIT_KEYS = listOf("insights_check_at", "insights_limited_at")

        val THEMES = linkedMapOf(
            AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM to R.string.theme_system,
            AppCompatDelegate.MODE_NIGHT_NO to R.string.theme_light,
            AppCompatDelegate.MODE_NIGHT_YES to R.string.theme_dark,
        )

        val OFFLINE_ERRORS = setOf(
            WebViewClient.ERROR_HOST_LOOKUP, WebViewClient.ERROR_CONNECT, WebViewClient.ERROR_TIMEOUT, WebViewClient.ERROR_IO,
        )

        /** All Insights files are read, written and deleted here, one after another. */
        val FILES: java.util.concurrent.ExecutorService = Executors.newSingleThreadExecutor()

        /** When the page's renderer last died; kept across [recreate]. */
        var lastRendererGone = -60_000L
    }
}
